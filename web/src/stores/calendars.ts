import {defineStore} from 'pinia'
import {reactive, ref, shallowRef, watch} from 'vue'
import {api, ApiError, fetchAll, NetworkError} from '@/api/client'
import {isOffline, onReconnect} from '@/api/offline'
import type {CalendarSubscription, CalendarSubscriptionEvents} from '@/api/types'
import {useData} from '@/stores/data'
import {toast} from '@/lib/toast'
import {prefs, type CalendarMode} from '@/lib/prefs'
import {addDays, startOfDay, startOfMonth, startOfWeek} from '@/lib/dates'

const MERGE = 'application/merge-patch+json'
/** The server caches feeds for 15 minutes; this only avoids refetching while navigating. */
const CLIENT_TTL = 5 * 60_000
/** Events that are not current (an old copy, or answered offline) are asked for again sooner. */
const STALE_TTL = 60_000
/** Gaps between automatic retries of calendars that failed to load; the last one repeats. */
export const RETRY_DELAYS = [5_000, 15_000, 60_000]

export const DEFAULT_CALENDAR_COLOR = '12B886'

/** A read-only event occurrence from a subscribed calendar. */
export interface CalEvent {
	key: string
	/** The occurrence id in the feed: its UID plus start. */
	id: string
	subscriptionId: number
	title: string
	description: string
	location: string
	url: string
	start: Date
	/** Exclusive end. All-day events end at midnight after their last day. */
	end: Date
	allDay: boolean
	recurring: boolean
	/** Archived (dealt with) by the user; the feed itself is unchanged. */
	archived: boolean
	color: string
}

/**
 * Why a subscription's events are not current:
 * - offline: the server can't be reached; `cached` when older events are shown.
 * - stale: the server could not refresh the feed and sent its last good copy.
 * - error: the feed could not be loaded at all.
 */
export type CalendarStatus =
	| {kind: 'offline', cached: boolean}
	| {kind: 'stale', reason: string, fetchedAt: Date | null}
	| {kind: 'error', reason: string}

export function calendarColor(sub?: CalendarSubscription | null): string {
	return '#' + (sub?.hex_color?.replace(/^#/, '') || DEFAULT_CALENDAR_COLOR)
}

function hostnameOf(url: string): string {
	try {
		return new URL(url.trim().replace(/^webcals?:/i, 'https:')).hostname.replace(/^www\./, '')
	} catch {
		return url
	}
}

/** Days the agenda lists from its anchor day. */
export const AGENDA_DAYS = 30

const timezone = Intl.DateTimeFormat().resolvedOptions().timeZone

/**
 * The window of events the calendar loads for a view anchored at `at`.
 * The scrolling month grid can show a few weeks before and after the anchor
 * month (whose month is the one of its third row), so it loads a wider window.
 * Day and week views load whole weeks, so stepping through days stays in cache.
 */
export function eventRangeFor(mode: CalendarMode, at: Date): {start: Date, end: Date} {
	if (mode === 'year') {
		const s = new Date(at.getFullYear(), 0, 1)
		return {start: startOfWeek(s), end: addDays(new Date(at.getFullYear() + 1, 0, 1), 7)}
	}
	if (mode === 'agenda') {
		const s = startOfDay(at)
		return {start: s, end: addDays(s, AGENDA_DAYS)}
	}
	if (mode === 'month') {
		const s = startOfWeek(startOfMonth(at))
		return {start: addDays(s, -21), end: addDays(s, 70)}
	}
	const s = startOfWeek(at)
	return {start: s, end: addDays(s, 7)}
}

export const useCalendars = defineStore('calendars', () => {
	const data = useData()
	const subscriptions = ref<CalendarSubscription[]>([])
	const loaded = ref(false)
	/** Why a subscription's shown events are not current, by subscription id. */
	const problems = reactive(new Map<number, CalendarStatus>())
	/** Events of the most recently requested range, by subscription id. */
	const events = shallowRef(new Map<number, CalEvent[]>())
	const cache = new Map<string, {at: number, ttl: number, events: CalEvent[], status: CalendarStatus | null}>()
	/** Bumped whenever the cache changes, so `cachedEvents` callers recompute. */
	const cacheVersion = ref(0)
	/** Subscriptions created without a name: they take the feed's own name once known. */
	const autoNamed = new Set<number>()
	let latestRequest = 0
	/** The range the calendar shows, so it can be loaded again when something failed. */
	let shown: {start: Date, end: Date, ids: number[]} | null = null
	let retryTimer: ReturnType<typeof setTimeout> | undefined
	let retryStep = 0

	function reset() {
		stopRetrying()
		subscriptions.value = []
		loaded.value = false
		problems.clear()
		events.value = new Map()
		cache.clear()
		cacheVersion.value++
		inflight.clear()
		autoNamed.clear()
	}

	watch(() => data.authed, authed => {
		if (!authed) reset()
	})

	// Back online (desktop app): what was answered offline may be incomplete.
	onReconnect(() => {
		if (!data.authed) return
		load(true).then(() => refreshShown(true)).catch(() => {})
	})

	// Coming back to the app (e.g. after the laptop slept): retry right away.
	window.addEventListener('focus', () => {
		if (data.authed) refreshShown(true)
	})

	let loading: Promise<void> | null = null

	/**
	 * Loads the subscriptions. Quiet loads (background preloads) don't toast errors.
	 * Called again on every refresh, so subscriptions added elsewhere show up.
	 */
	function load(quiet = false): Promise<void> {
		loading ??= fetchAll<CalendarSubscription>('/calendar-subscriptions')
			.then(subs => {
				// Offline, the desktop app answers from what it kept, or with an
				// empty list when it kept nothing: don't let that hide the calendars.
				if (isOffline() && !subs.length && subscriptions.value.length) return
				if (JSON.stringify(subs) !== JSON.stringify(subscriptions.value)) subscriptions.value = subs
				loaded.value = true
			})
			.catch(e => {
				if (!quiet) toast(String((e as Error).message))
			})
			.finally(() => { loading = null })
		return loading
	}

	function subscription(id: number) {
		return subscriptions.value.find(s => s.id === id)
	}

	function cacheKey(sub: CalendarSubscription, start: Date, end: Date) {
		return `${sub.id}|${sub.url}|${start.toISOString()}|${end.toISOString()}`
	}

	function cached(sub: CalendarSubscription, start: Date, end: Date): Loaded | undefined {
		const hit = cache.get(cacheKey(sub, start, end))
		return hit && Date.now() - hit.at < hit.ttl ? hit : undefined
	}

	/** Cached events regardless of age, shown while a fresh copy loads. */
	function stale(sub: CalendarSubscription, start: Date, end: Date): CalEvent[] | undefined {
		return cache.get(cacheKey(sub, start, end))?.events
	}

	interface Loaded {events: CalEvent[], status: CalendarStatus | null}

	/** Requests in flight by cache key, so a prefetch and a navigation share one request. */
	const inflight = new Map<string, Promise<Loaded>>()

	/** `force` skips the client cache (not a request already in flight). */
	function fetchEvents(sub: CalendarSubscription, start: Date, end: Date, force = false): Promise<Loaded> {
		const hit = force ? undefined : cached(sub, start, end)
		if (hit) return Promise.resolve(hit)
		const key = cacheKey(sub, start, end)
		let pending = inflight.get(key)
		if (!pending) {
			pending = requestEvents(sub, start, end, key).finally(() => inflight.delete(key))
			inflight.set(key, pending)
		}
		return pending
	}

	async function requestEvents(sub: CalendarSubscription, start: Date, end: Date, key: string): Promise<Loaded> {
		const res = await api<CalendarSubscriptionEvents>('GET', `/calendar-subscriptions/${sub.id}/events`, {
			query: {from: start.toISOString(), to: end.toISOString(), timezone},
		})
		// The desktop app answered from what it kept the last time it was online.
		const status: CalendarStatus | null = isOffline() ? {kind: 'offline', cached: true}
			: res?.stale ? {kind: 'stale', reason: res.stale_reason ?? '', fetchedAt: res.fetched_at ? new Date(res.fetched_at) : null}
			: null
		const list = (res?.events ?? []).map(e => ({
			key: `${sub.id}:${e.id}`,
			id: e.id,
			subscriptionId: sub.id,
			title: e.title,
			description: e.description,
			location: e.location,
			url: e.url,
			start: new Date(e.start),
			end: new Date(e.end),
			allDay: e.all_day,
			recurring: e.recurring,
			archived: !!e.archived,
			color: '',
		}))
		cache.set(key, {at: Date.now(), ttl: status ? STALE_TTL : CLIENT_TTL, events: list, status})
		cacheVersion.value++
		if (!status && autoNamed.has(sub.id) && res?.calendar_name) {
			autoNamed.delete(sub.id)
			update(sub.id, {title: res.calendar_name})
		}
		return {events: list, status}
	}

	function failure(e: unknown, cached: boolean): CalendarStatus {
		if (e instanceof NetworkError && !e.delivered) return {kind: 'offline', cached}
		if (e instanceof ApiError && e.status === 503 && isOffline()) return {kind: 'offline', cached}
		return {kind: 'error', reason: String((e as Error)?.message ?? e)}
	}

	function setStatus(id: number, status: CalendarStatus | null) {
		if (status) problems.set(id, status)
		else problems.delete(id)
	}

	function stopRetrying() {
		clearTimeout(retryTimer)
		retryTimer = undefined
		retryStep = 0
	}

	/**
	 * Loads the shown range again while some of it failed or is not current.
	 * What never loaded (or can't reach the server) is retried soon, waiting
	 * longer each time. An old copy is only checked once a minute: the server
	 * keeps refreshing the feed in the background and has the news first.
	 */
	function scheduleRetry() {
		clearTimeout(retryTimer)
		const kinds = (shown?.ids ?? []).map(id => problems.get(id)?.kind).filter(Boolean)
		if (!kinds.length) {
			stopRetrying()
			return
		}
		const urgent = kinds.some(kind => kind !== 'stale')
		const delay = urgent ? RETRY_DELAYS[Math.min(retryStep, RETRY_DELAYS.length - 1)] : STALE_TTL
		if (urgent) retryStep++
		retryTimer = setTimeout(() => {
			retryTimer = undefined
			if (shown) loadEvents(shown.start, shown.end, shown.ids, true)
		}, delay)
	}

	/**
	 * Loads the shown range again if anything in it failed or expired. `now`
	 * (on reconnect, window focus) skips the wait of a pending retry.
	 */
	function refreshShown(now = false) {
		if (!shown) return
		const {start, end, ids} = shown
		const subs = subscriptions.value.filter(s => ids.includes(s.id))
		const due = subs.some(s => problems.has(s.id) || !cached(s, start, end))
		if (!due) return
		if (now) retryStep = 0
		if (now || !retryTimer) loadEvents(start, end, ids, true)
	}

	/**
	 * Loads the events of the given subscriptions overlapping [start, end), the
	 * range the calendar shows. Failed calendars are retried on their own.
	 */
	async function loadEvents(start: Date, end: Date, ids: number[], retry = false) {
		const request = ++latestRequest
		if (!retry) retryStep = 0
		shown = {start, end, ids}
		const subs = subscriptions.value.filter(s => ids.includes(s.id))
		// A retry asks again for what is not current, even if cached a moment ago.
		const force = (id: number) => retry && problems.has(id)
		// Everything already cached (e.g. prefetched): swap synchronously so the
		// grid never renders a frame without its events.
		const hits = subs.map(sub => [sub.id, force(sub.id) ? undefined : cached(sub, start, end)] as const)
		if (hits.every(([, hit]) => hit)) {
			for (const [id, hit] of hits) setStatus(id, hit!.status)
			events.value = new Map(hits.map(([id, hit]) => [id, hit!.events]))
			scheduleRetry()
			return
		}
		// Everything cached but some of it expired: show the old events right
		// away and swap in the fresh ones once they arrive.
		const old = subs.map(sub => [sub.id, stale(sub, start, end)] as const)
		if (old.every(([, list]) => list)) events.value = new Map(old as [number, CalEvent[]][])
		const results = await Promise.all(subs.map(async sub => {
			try {
				const hit = await fetchEvents(sub, start, end, force(sub.id))
				return [sub.id, hit.events, hit.status] as const
			} catch (e) {
				const old = stale(sub, start, end)
				return [sub.id, old ?? [] as CalEvent[], failure(e, !!old)] as const
			}
		}))
		// Navigating quickly fires overlapping requests; only the latest may land.
		if (request !== latestRequest) return
		for (const [id, , status] of results) setStatus(id, status)
		events.value = new Map(results.map(([id, list]) => [id, list]))
		scheduleRetry()
	}

	/** The calendar closed: stop retrying in the background. */
	function leave() {
		shown = null
		stopRetrying()
	}

	/**
	 * Already-loaded events (however old) of a range, by subscription id, without
	 * requesting anything. Reactive: recomputes once a prefetch lands. The
	 * horizontally scrolling time grid uses it to fill the neighbouring days.
	 */
	function cachedEvents(start: Date, end: Date, ids: number[]): Map<number, CalEvent[]> {
		void cacheVersion.value
		const out = new Map<number, CalEvent[]>()
		for (const sub of subscriptions.value) {
			if (!ids.includes(sub.id)) continue
			const list = stale(sub, start, end)
			if (list) out.set(sub.id, list)
		}
		return out
	}

	/** Warms the cache for a range the user is likely to navigate to next. */
	function prefetchEvents(start: Date, end: Date, ids: number[]) {
		for (const sub of subscriptions.value) {
			if (ids.includes(sub.id)) fetchEvents(sub, start, end).catch(() => {})
		}
	}

	/**
	 * Warms the cache for the first two weeks the calendar shows when opened
	 * on today, so switching to it right after startup shows events at once.
	 * Cheap to call repeatedly: fresh ranges are served from the cache.
	 */
	async function preload() {
		await load(true)
		if (!loaded.value) return
		// The calendar is open: load again what failed or expired meanwhile.
		refreshShown()
		const hidden = new Set(prefs.calendarHiddenSubs)
		const ids = subscriptions.value.filter(s => !hidden.has(s.id)).map(s => s.id)
		if (!ids.length) return
		const today = startOfDay(new Date())
		const anchors = prefs.calendarMode === 'month' ? [today] : [today, addDays(today, 7)]
		for (const at of anchors) {
			const r = eventRangeFor(prefs.calendarMode, at)
			prefetchEvents(r.start, r.end, ids)
		}
	}

	/** Sets an occurrence's archived flag in the shown events and every cached range. */
	function applyArchived(subscriptionId: number, key: string, archived: boolean) {
		const patch = (list: CalEvent[]) => list.map(e => e.key === key ? {...e, archived} : e)
		for (const [k, hit] of cache) {
			if (k.startsWith(`${subscriptionId}|`) && hit.events.some(e => e.key === key)) hit.events = patch(hit.events)
		}
		cacheVersion.value++
		const shown = events.value.get(subscriptionId)
		if (shown?.some(e => e.key === key)) {
			const next = new Map(events.value)
			next.set(subscriptionId, patch(shown))
			events.value = next
		}
	}

	/** Archives (or restores) one occurrence of a subscribed calendar's event. */
	async function setArchived(event: Pick<CalEvent, 'key' | 'id' | 'subscriptionId'>, archived: boolean): Promise<boolean> {
		applyArchived(event.subscriptionId, event.key, archived)
		try {
			await api('PUT', `/calendar-subscriptions/${event.subscriptionId}/events/archive`, {body: {event_id: event.id, archived}})
			return true
		} catch (e) {
			applyArchived(event.subscriptionId, event.key, !archived)
			toast(String((e as Error).message))
			return false
		}
	}

	async function create(input: {title: string, url: string, hex_color: string}): Promise<CalendarSubscription | null> {
		const title = input.title.trim() || hostnameOf(input.url)
		try {
			const sub = await api<CalendarSubscription>('POST', '/calendar-subscriptions', {body: {...input, title}})
			subscriptions.value = [...subscriptions.value, sub]
			if (!input.title.trim()) autoNamed.add(sub.id)
			return sub
		} catch (e) {
			toast(String((e as Error).message))
			return null
		}
	}

	async function update(id: number, patch: Partial<CalendarSubscription>): Promise<boolean> {
		try {
			const updated = await api<CalendarSubscription>('PATCH', `/calendar-subscriptions/${id}`, {body: patch, contentType: MERGE})
			subscriptions.value = subscriptions.value.map(s => s.id === id ? updated : s)
			return true
		} catch (e) {
			toast(String((e as Error).message))
			return false
		}
	}

	async function remove(id: number) {
		try {
			await api('DELETE', `/calendar-subscriptions/${id}`)
			subscriptions.value = subscriptions.value.filter(s => s.id !== id)
			problems.delete(id)
			const next = new Map(events.value)
			next.delete(id)
			events.value = next
		} catch (e) {
			toast(String((e as Error).message))
		}
	}

	return {subscriptions, loaded, problems, events, load, subscription, loadEvents, leave, prefetchEvents, cachedEvents, preload, setArchived, create, update, remove}
})
