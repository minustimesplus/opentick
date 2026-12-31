<script setup lang="ts">
import {computed, onMounted, ref} from 'vue'
import Modal from '@/components/Modal.vue'
import SettingToggle from '@/components/settings/SettingToggle.vue'
import {desktop, type BlockedApp, type BlockList} from '@/lib/desktop'
import {blockerError, hasLock} from '@/lib/blocker'
import {parseSites} from '@/lib/blockSites'
import {t, type MessageKey} from '@/lib/i18n'
import {useBlocker} from '@/stores/blocker'

const props = defineProps<{list?: BlockList | null}>()
const emit = defineEmits<{close: []}>()
const store = useBlocker()

const PRESETS: {label: MessageKey, sites: string[]}[] = [
	{
		label: 'blkPresetSocial',
		sites: ['instagram.com', 'tiktok.com', 'x.com', 'facebook.com', 'reddit.com', 'snapchat.com', 'threads.net', 'bsky.app'],
	},
	{
		label: 'blkPresetVideo',
		sites: ['youtube.com', 'netflix.com', 'twitch.tv', 'primevideo.com', 'disneyplus.com'],
	},
]

const l = props.list
const name = ref(l?.name ?? '')
const sites = ref(l?.sites.join('\n') ?? '')
const chosen = ref<BlockedApp[]>(l ? [...l.apps] : [])
const withFocus = ref(l?.focus ?? false)
const timer = ref(l?.locks.timer ?? false)
const restart = ref(l?.locks.restart ?? false)
const delay = ref(!!l?.locks.delay_minutes)
const delayMinutes = ref(l?.locks.delay_minutes || 2)
const text = ref(!!l?.locks.random_text)
const textLength = ref(l?.locks.random_text || 40)
const usePassword = ref(l?.locks.has_password ?? false)
const password = ref('')
const saving = ref(false)
const error = ref('')

/** On and locked: the helper only takes additions, so the rest is shown but fixed. */
const locked = computed(() => !!l?.active && hasLock(l.locks))

const installed = ref<(BlockedApp & {icon: string | null})[] | null>(null)
const query = ref('')
const idOf = (a: BlockedApp) => JSON.stringify(a.rules)
const chosenIds = computed(() => new Set(chosen.value.map(idOf)))
const fixedIds = new Set(locked.value ? l!.apps.map(idOf) : [])

onMounted(async () => {
	installed.value = await desktop?.blocker?.apps() ?? []
})

const rows = computed(() => {
	const all = installed.value ?? []
	const known = new Set(all.map(idOf))
	const saved = (l?.apps ?? []).filter(a => !known.has(idOf(a))).map(a => ({...a, icon: null}))
	const q = query.value.trim().toLowerCase()
	const first = new Set((l?.apps ?? []).map(idOf))
	return [...saved, ...all]
		.filter(a => a.name.toLowerCase().includes(q))
		.sort((a, b) => Number(first.has(idOf(b))) - Number(first.has(idOf(a))))
})

function toggleApp(app: BlockedApp) {
	const id = idOf(app)
	if (fixedIds.has(id)) return
	chosen.value = chosenIds.value.has(id)
		? chosen.value.filter(a => idOf(a) !== id)
		: [...chosen.value, {name: app.name, rules: app.rules}]
}

function addPreset(preset: string[]) {
	const {sites: current} = parseSites(sites.value)
	const missing = preset.filter(s => !current.includes(s))
	sites.value = [sites.value.trim(), ...missing].filter(Boolean).join('\n')
}

async function save() {
	if (saving.value) return
	error.value = ''
	const parsed = parseSites(sites.value)
	if (parsed.bad) {
		error.value = t('blkBadSite', {site: parsed.bad})
		return
	}
	const keepsPassword = l?.locks.has_password && !password.value
	if (usePassword.value && !keepsPassword && password.value.length < 4) {
		error.value = t('blkErrPasswordLength')
		return
	}
	saving.value = true
	const code = await store.save({
		id: l?.id ?? '',
		name: name.value.trim(),
		sites: parsed.sites,
		apps: chosen.value.map(a => ({
			name: a.name,
			rules: a.rules.map(r => ({
				kind: r.kind,
				value: r.value,
			})),
		})),
		focus: withFocus.value,
		locks: {
			timer: timer.value,
			restart: restart.value,
			delay_minutes: delay.value ? Math.round(delayMinutes.value) || 1 : 0,
			random_text: text.value ? Math.round(textLength.value) || 1 : 0,
			has_password: usePassword.value,
			password: usePassword.value ? password.value : '',
		},
	})
	saving.value = false
	if (code) error.value = blockerError(code)
	else emit('close')
}

async function remove() {
	if (!l || !confirm(t('blkDeleteConfirm', {name: l.name}))) return
	const code = await store.remove(l.id)
	if (code) error.value = blockerError(code)
	else emit('close')
}
</script>

<template>
	<Modal :width="620" @close="emit('close')">
		<form class="form" @submit.prevent="save" @input="error = ''">
			<h3>{{ list ? t('blkEditList') : t('blkAddList') }}</h3>
			<div class="body">
				<p v-if="locked" class="note">{{ t('blkLockedEdit') }}</p>
				<label class="lbl" for="blk-name">{{ t('name') }}</label>
				<input id="blk-name" v-model="name" v-focus class="input" required maxlength="60" :placeholder="t('blkNamePlaceholder')">

				<div class="columns">
					<div class="column">
						<div class="lbl-row">
							<label class="lbl" for="blk-sites">{{ t('blkSites') }}</label>
							<button v-for="p in PRESETS" :key="p.label" type="button" class="preset" @click="addPreset(p.sites)">+ {{ t(p.label) }}</button>
						</div>
						<textarea id="blk-sites" v-model="sites" class="input area" spellcheck="false" placeholder="youtube.com&#10;reddit.com" />
						<span class="hint">{{ t('blkSitesHint') }}</span>
					</div>
					<div class="column">
						<div class="lbl-row">
							<span class="lbl">{{ t('blkApps') }}<template v-if="chosen.length"> ({{ chosen.length }})</template></span>
						</div>
						<input v-model="query" class="input" :placeholder="t('blkFindApp')" :aria-label="t('blkFindApp')" @keydown.enter.prevent>
						<div class="apps">
							<div v-if="!installed" class="hint pad">{{ t('loading') }}</div>
							<div v-else-if="!rows.length" class="hint pad">{{ t('blkNoApps') }}</div>
							<label v-for="a in rows" :key="idOf(a)" class="app" :title="a.rules.map(r => r.value).join('\n')">
								<input
									type="checkbox"
									:checked="chosenIds.has(idOf(a))"
									:disabled="fixedIds.has(idOf(a))"
									@change="toggleApp(a)"
								>
								<img v-if="a.icon" :src="a.icon" alt="" class="app-icon">
								<span v-else class="app-icon none">{{ a.name[0] }}</span>
								<span class="app-name">{{ a.name }}</span>
							</label>
						</div>
					</div>
				</div>

				<div class="row main-row">
					<div class="grow">
						<div>{{ t('blkWithFocus') }}</div>
						<div class="hint">{{ t('blkWithFocusHint') }}</div>
					</div>
					<SettingToggle v-model="withFocus" :disabled="locked" :aria-label="t('blkWithFocus')" />
				</div>

				<div class="section">
					<div>{{ t('blkLocks') }}</div>
					<div class="hint">{{ t('blkLocksHint') }}</div>
				</div>
				<fieldset class="locks" :disabled="locked">
					<div class="row">
						<label class="grow"><input v-model="delay" type="checkbox"> {{ t('blkLockDelay') }}</label>
						<template v-if="delay">
							<input v-model.number="delayMinutes" type="number" min="1" max="1440" required class="input num" :aria-label="t('blkLockDelay')">
							<span class="unit">{{ t('minutesUnit') }}</span>
						</template>
					</div>
					<div class="row">
						<label class="grow"><input v-model="text" type="checkbox"> {{ t('blkLockText') }}</label>
						<template v-if="text">
							<input v-model.number="textLength" type="number" min="1" max="500" required class="input num" :aria-label="t('blkLockText')">
							<span class="unit">{{ t('blkCharacters') }}</span>
						</template>
					</div>
					<div class="row">
						<label class="grow"><input v-model="usePassword" type="checkbox"> {{ t('blkLockPassword') }}</label>
						<input
							v-if="usePassword"
							v-model="password"
							type="password"
							maxlength="200"
							autocomplete="new-password"
							class="input pw"
							:placeholder="list?.locks.has_password ? t('blkKeepPassword') : ''"
							:aria-label="t('blkLockPassword')"
						>
					</div>
					<div v-if="usePassword" class="hint indent">{{ t('blkLockPasswordHint') }}</div>
					<div class="row">
						<label class="grow"><input v-model="restart" type="checkbox"> {{ t('blkLockRestart') }}</label>
					</div>
					<div class="row">
						<label class="grow"><input v-model="timer" type="checkbox"> {{ t('blkLockTimer') }}</label>
						<span v-if="timer" class="unit">{{ t('blkLockTimerHint') }}</span>
					</div>
				</fieldset>
			</div>
			<p v-if="error" class="error" role="alert">{{ error }}</p>
			<div class="actions">
				<button v-if="list && !locked" type="button" class="btn danger" @click="remove">{{ t('delete') }}</button>
				<div class="grow" />
				<button type="button" class="btn" @click="emit('close')">{{ t('cancel') }}</button>
				<button type="submit" class="btn primary" :disabled="!name.trim()">{{ t('save') }}</button>
			</div>
		</form>
	</Modal>
</template>

<style scoped>
.form {
	display: flex;
	flex-direction: column;
	max-height: calc(100vh - 100px);
}

h3 {
	margin: 0 0 10px;
	font-size: 17px;
}

.body {
	display: flex;
	flex-direction: column;
	gap: 8px;
	overflow: auto;
	margin: 0 -20px;
	padding: 0 20px 2px;
}

/* Scroll instead of squeezing the rows. */
.body > * {
	flex-shrink: 0;
}

.lbl {
	font-size: 12px;
	color: var(--text-3);
}

.lbl-row {
	display: flex;
	align-items: center;
	gap: 6px;
	min-height: 22px;
}

.lbl-row .lbl {
	flex: 1;
}

.preset {
	padding: 2px 7px;
	border-radius: 5px;
	font-size: 12px;
	color: var(--accent);
}

.preset:hover {
	background: var(--accent-soft);
}

.columns {
	display: grid;
	grid-template-columns: 1fr 1fr;
	gap: 16px;
	margin-top: 4px;
}

.column {
	display: flex;
	flex-direction: column;
	gap: 6px;
	min-width: 0;
}

.area {
	height: 206px;
	padding: 8px 10px;
	line-height: 1.5;
	resize: none;
}

.apps {
	height: 166px;
	overflow: auto;
	border: 1px solid var(--border-strong);
	border-radius: 6px;
	padding: 4px;
}

.app {
	display: flex;
	align-items: center;
	gap: 8px;
	height: 30px;
	padding: 0 6px;
	border-radius: 5px;
}

.app:hover {
	background: var(--bg-hover);
}

.app-icon {
	flex-shrink: 0;
	width: 18px;
	height: 18px;
	object-fit: contain;
}

.app-icon.none {
	display: flex;
	align-items: center;
	justify-content: center;
	border-radius: 4px;
	font-size: 11px;
	background: var(--bg-active);
	color: var(--text-3);
}

.app-name {
	overflow: hidden;
	text-overflow: ellipsis;
	white-space: nowrap;
}

.hint,
.unit {
	font-size: 12px;
	color: var(--text-3);
}

.pad {
	padding: 8px;
}

.indent {
	margin: -2px 0 4px 22px;
}

.row {
	display: flex;
	align-items: center;
	gap: 10px;
	min-height: 34px;
}

.row label {
	display: flex;
	align-items: center;
	gap: 9px;
}

.main-row {
	margin-top: 8px;
	padding: 10px 0;
	border-top: 1px solid var(--border);
	border-bottom: 1px solid var(--border);
}

.section {
	margin-top: 4px;
}

.locks {
	margin: 0;
	padding: 0;
	border: 0;
}

.locks:disabled {
	opacity: 0.6;
}

.grow {
	flex: 1;
}

.num {
	width: 72px;
}

.pw {
	width: 200px;
}

.note {
	margin: 0;
	padding: 8px 12px;
	border-radius: 8px;
	font-size: 13px;
	background: var(--accent-soft);
}

.error {
	margin: 10px 0 0;
	font-size: 13px;
	color: var(--danger);
}

.actions {
	display: flex;
	align-items: center;
	gap: 8px;
	margin-top: 14px;
}

.btn.danger {
	color: var(--danger);
}

@media (max-width: 560px) {
	.columns {
		grid-template-columns: 1fr;
	}
}
</style>
