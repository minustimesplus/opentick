import {defineStore} from 'pinia'
import {computed, ref, watch} from 'vue'
import {desktop, type BlockerRequest, type BlockerStatus, type BlockListInput} from '@/lib/desktop'
import {t} from '@/lib/i18n'
import {prefs} from '@/lib/prefs'
import {useFocus} from '@/stores/focus'

const POLL_ACTIVE_MS = 2_000
const POLL_IDLE_MS = 15_000
/**
 * A stopwatch has no end, so its blocks are renewed a little ahead: they end
 * soon after the app is gone instead of never.
 */
const STOPWATCH_LEASE_MS = 15 * 60_000
const LEASE_RENEW_MS = 60_000

export type BlockerSetup = 'unknown' | 'missing' | 'needsDeb' | 'unreachable' | 'ready'

/**
 * The app and website blocker. The root helper (blocker/) owns the lists and
 * the locks; this store mirrors its status and tells it about focus sessions.
 */
export const useBlocker = defineStore('blocker', () => {
	const bridge = desktop?.blocker
	const focus = useFocus()
	const setup = ref<BlockerSetup>('unknown')
	const updateAvailable = ref(false)
	const status = ref<BlockerStatus | null>(null)
	const now = ref(Date.now())
	const installing = ref(false)
	/** Set while the Blocker view is open, for a livelier status. */
	const watching = ref(false)

	const lists = computed(() => status.value?.lists ?? [])
	const activeLists = computed(() => lists.value.filter(l => l.active))
	const linkedIds = computed(() => lists.value.filter(l => l.focus).map(l => l.id).join())

	let lastEvent: number | null = null
	let timer: number | undefined
	let started = false

	function take(next: BlockerStatus) {
		status.value = next
		now.value = Date.now()
		const latest = next.events.at(-1)?.seq ?? 0
		// Nothing from before the app was opened, or from before the helper restarted.
		if (lastEvent !== null && latest > lastEvent) {
			for (const e of next.events) {
				if (e.seq > lastEvent) announce(e.kind, e.app)
			}
		}
		lastEvent = latest
	}

	function announce(kind: BlockerStatus['events'][number]['kind'], app: string) {
		if (typeof Notification === 'undefined' || Notification.permission !== 'granted') return
		const [title, body] = {
			closing: [t('blkClosing', {app}), t('blkClosingBody')],
			closed: [t('blkClosed', {app}), t('blkDeniedBody')],
			denied: [t('blkDenied', {app}), t('blkDeniedBody')],
		}[kind]
		new Notification(title, {
			body,
			tag: `blocker-${app}`,
		})
	}

	/** Sends one request; resolves with an error code or null. */
	async function request(body: BlockerRequest): Promise<string | null> {
		if (!bridge) return 'unreachable'
		const res = await bridge.request(body)
		if (res.status) {
			setup.value = 'ready'
			take(res.status)
		} else if (res.error === 'unreachable') {
			status.value = null
			lastEvent = null
		}
		return res.error ?? null
	}

	async function refresh() {
		if (!bridge) return
		if (await request({op: 'status'}) !== 'unreachable') return
		const s = await bridge.setup()
		if (s.installed) setup.value = 'unreachable'
		else setup.value = s.installable ? 'missing' : 'needsDeb'
	}

	async function checkVersion() {
		if (!bridge) return
		const s = await bridge.setup()
		updateAvailable.value = !!status.value && s.installable && s.version > status.value.version
	}

	async function poll() {
		clearTimeout(timer)
		try {
			await refresh()
		} finally {
			clearTimeout(timer)
			timer = window.setTimeout(poll, watching.value || activeLists.value.length ? POLL_ACTIVE_MS : POLL_IDLE_MS)
		}
	}
	watch(watching, on => {
		if (on && started) poll()
	})

	async function changeHelper(action: 'install' | 'uninstall') {
		if (!bridge || installing.value) return null
		installing.value = true
		try {
			const res = await bridge[action]()
			// The service needs a moment until it answers.
			for (let i = 0; !res.error && i < 10; i++) {
				await refresh()
				if ((setup.value === 'ready') === (action === 'install')) break
				await new Promise(resolve => setTimeout(resolve, 300))
			}
			await checkVersion()
			return res.error && res.error !== 'cancelled' ? res.message || res.error : null
		} finally {
			installing.value = false
		}
	}

	// ─── Focus sessions ──────────────────────────────────────────────

	const focusing = computed(() => prefs.features.pomo && focus.state.phase === 'focus' && focus.state.running)

	function syncFocus() {
		if (setup.value !== 'ready' || !linkedIds.value) return
		if (!focusing.value) {
			request({op: 'focus_stop'})
			return
		}
		const left = focus.remaining ?? STOPWATCH_LEASE_MS
		if (left > 0) {
			request({
				op: 'focus_start',
				until: new Date(Date.now() + left).toISOString(),
			})
		}
	}

	function start() {
		if (!bridge || started) return
		started = true
		poll().then(checkVersion)
		watch([focusing, () => focus.phaseLength, () => focus.state.segmentStart, linkedIds, setup], syncFocus, {immediate: true})
		window.setInterval(() => {
			if (focusing.value && focus.remaining === null) syncFocus()
		}, LEASE_RENEW_MS)
		window.setInterval(() => {
			if (watching.value) now.value = Date.now()
		}, 1000)
	}

	return {
		setup,
		updateAvailable,
		status,
		now,
		installing,
		watching,
		lists,
		activeLists,
		start,
		refresh,
		install: () => changeHelper('install'),
		uninstall: () => changeHelper('uninstall'),
		save: (list: BlockListInput) => request({op: 'save', list}),
		remove: (id: string) => request({op: 'delete', id}),
		turnOn: (id: string, minutes: number) => request({op: 'on', id, minutes}),
		turnOff: (id: string, password = '', text = '') => request({op: 'off', id, password, text}),
		requestUnlock: (id: string) => request({op: 'request_unlock', id}),
	}
})
