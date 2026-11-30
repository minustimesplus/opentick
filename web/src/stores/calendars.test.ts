import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest'
import {createPinia, setActivePinia} from 'pinia'
import type {CalendarSubscription} from '@/api/types'

const client = vi.hoisted(() => ({
	api: vi.fn(),
	fetchAll: vi.fn(),
}))
vi.mock('@/api/client', async importOriginal => ({...await importOriginal<object>(), ...client}))

const toast = vi.hoisted(() => vi.fn())
vi.mock('@/lib/toast', () => ({toast}))

const offline = vi.hoisted(() => ({
	isOffline: vi.fn(() => false),
	reconnect: [] as ((ids: Map<number, number>) => void)[],
}))
vi.mock('@/api/offline', async importOriginal => ({
	...await importOriginal<object>(),
	isOffline: offline.isOffline,
	onReconnect: (fn: (ids: Map<number, number>) => void) => { offline.reconnect.push(fn) },
}))

const {eventRangeFor, RETRY_DELAYS, useCalendars} = await import('./calendars')
const {ApiError} = await import('@/api/client')
const {useData} = await import('./data')
const {prefs} = await import('@/lib/prefs')
const {addDays, startOfDay} = await import('@/lib/dates')

const work = {id: 1, title: 'Work', url: 'https://example.com/work.ics', hex_color: ''} as CalendarSubscription
const hidden = {id: 2, title: 'Hidden', url: 'https://example.com/hidden.ics', hex_color: ''} as CalendarSubscription

function eventsResponse(title: string) {
	return {calendar_name: 'Work', events: [{
		id: 'e1', title, description: '', location: '', url: '',
		start: '2026-11-10T09:00:00Z', end: '2026-11-10T10:00:00Z', all_day: false, recurring: false,
	}]}
}

function requestedRanges() {
	return client.api.mock.calls.map(([, path, opts]) => `${path} ${opts.query.from} ${opts.query.to}`)
}

const flush = () => new Promise(r => setTimeout(r, 0))

describe('useCalendars preload', () => {
	beforeEach(() => {
		setActivePinia(createPinia())
		vi.clearAllMocks()
		prefs.calendarMode = 'week'
		prefs.calendarHiddenSubs = [2]
		client.fetchAll.mockResolvedValue([work, hidden])
		client.api.mockResolvedValue(eventsResponse('Standup'))
	})

	afterEach(() => {
		vi.useRealTimers()
		prefs.calendarHiddenSubs = []
	})

	it('loads this week and next week of every visible subscription', async () => {
		const store = useCalendars()
		await store.preload()
		await flush()
		const today = startOfDay(new Date())
		const expected = [today, addDays(today, 7)].map(at => {
			const r = eventRangeFor('week', at)
			return `/calendar-subscriptions/1/events ${r.start.toISOString()} ${r.end.toISOString()}`
		})
		expect(requestedRanges()).toEqual(expected)
	})

	it('lets the calendar show preloaded events without another request', async () => {
		const store = useCalendars()
		await store.preload()
		await flush()
		client.api.mockClear()
		const r = eventRangeFor('week', new Date())
		const pending = store.loadEvents(r.start, r.end, [1])
		// Swapped in synchronously, before any await.
		expect(store.events.get(1)?.map(e => e.title)).toEqual(['Standup'])
		await pending
		expect(client.api).not.toHaveBeenCalled()
	})

	it('does not toast when the background load fails', async () => {
		client.fetchAll.mockRejectedValue(new Error('offline'))
		const store = useCalendars()
		await store.preload()
		expect(toast).not.toHaveBeenCalled()
		expect(client.api).not.toHaveBeenCalled()
	})

	it('shows expired events at once and replaces them when fresh ones arrive', async () => {
		vi.useFakeTimers({toFake: ['Date']})
		const store = useCalendars()
		await store.preload()
		await flush()
		const r = eventRangeFor('week', new Date())
		vi.setSystemTime(Date.now() + 10 * 60_000)
		client.api.mockResolvedValue(eventsResponse('Moved standup'))
		const pending = store.loadEvents(r.start, r.end, [1])
		expect(store.events.get(1)?.map(e => e.title)).toEqual(['Standup'])
		await pending
		expect(store.events.get(1)?.map(e => e.title)).toEqual(['Moved standup'])
	})
})

describe('useCalendars recovery', () => {
	const r = eventRangeFor('week', new Date())

	beforeEach(() => {
		setActivePinia(createPinia())
		vi.clearAllMocks()
		offline.isOffline.mockReturnValue(false)
		offline.reconnect.length = 0
		prefs.calendarHiddenSubs = []
		client.fetchAll.mockResolvedValue([work])
		client.api.mockResolvedValue(eventsResponse('Standup'))
	})

	afterEach(() => {
		vi.useRealTimers()
	})

	it('retries a calendar that failed to load and clears its error', async () => {
		vi.useFakeTimers()
		const store = useCalendars()
		await store.load()
		client.api.mockRejectedValueOnce(new ApiError(502, 'the calendar server responded with 503'))
		await store.loadEvents(r.start, r.end, [1])
		expect(store.problems.get(1)).toEqual({kind: 'error', reason: 'the calendar server responded with 503'})
		expect(store.events.get(1)).toEqual([])

		await vi.advanceTimersByTimeAsync(RETRY_DELAYS[0])
		expect(store.problems.has(1)).toBe(false)
		expect(store.events.get(1)?.map(e => e.title)).toEqual(['Standup'])
		expect(client.api).toHaveBeenCalledTimes(2)

		// Nothing left to retry.
		await vi.advanceTimersByTimeAsync(5 * 60_000)
		expect(client.api).toHaveBeenCalledTimes(2)
	})

	it('waits longer between each retry', async () => {
		vi.useFakeTimers()
		const store = useCalendars()
		await store.load()
		client.api.mockRejectedValue(new ApiError(502, 'down'))
		await store.loadEvents(r.start, r.end, [1])
		for (const [i, delay] of RETRY_DELAYS.entries()) {
			await vi.advanceTimersByTimeAsync(delay - 1)
			expect(client.api).toHaveBeenCalledTimes(i + 1)
			await vi.advanceTimersByTimeAsync(1)
			expect(client.api).toHaveBeenCalledTimes(i + 2)
		}
		store.leave()
		await vi.advanceTimersByTimeAsync(10 * 60_000)
		expect(client.api).toHaveBeenCalledTimes(RETRY_DELAYS.length + 1)
	})

	it('shows the server\'s last good copy and marks it stale', async () => {
		vi.useFakeTimers()
		const store = useCalendars()
		await store.load()
		client.api.mockResolvedValueOnce({...eventsResponse('Old standup'), stale: true, stale_reason: 'timed out', fetched_at: '2026-11-29T08:00:00Z'})
		await store.loadEvents(r.start, r.end, [1])
		expect(store.events.get(1)?.map(e => e.title)).toEqual(['Old standup'])
		expect(store.problems.get(1)).toEqual({kind: 'stale', reason: 'timed out', fetchedAt: new Date('2026-11-29T08:00:00Z')})

		// The server keeps refreshing it: no quick retries, a check a minute later.
		await vi.advanceTimersByTimeAsync(RETRY_DELAYS[1])
		expect(client.api).toHaveBeenCalledTimes(1)
		await vi.advanceTimersByTimeAsync(60_000 - RETRY_DELAYS[1])
		expect(client.api).toHaveBeenCalledTimes(2)
		expect(store.problems.has(1)).toBe(false)
		expect(store.events.get(1)?.map(e => e.title)).toEqual(['Standup'])
	})

	it('keeps the subscriptions when the offline answer is empty', async () => {
		const store = useCalendars()
		await store.load()
		offline.isOffline.mockReturnValue(true)
		client.fetchAll.mockResolvedValue([])
		await store.load()
		expect(store.subscriptions.map(s => s.id)).toEqual([1])
	})

	it('reloads the subscriptions and failed events when back online', async () => {
		offline.isOffline.mockReturnValue(true)
		client.fetchAll.mockResolvedValue([])
		const store = useCalendars()
		useData().authed = true
		await store.load()
		expect(store.subscriptions).toEqual([])

		offline.isOffline.mockReturnValue(false)
		client.fetchAll.mockResolvedValue([work])
		await store.load()
		client.api.mockRejectedValueOnce(new ApiError(503, 'offline'))
		offline.isOffline.mockReturnValueOnce(true)
		await store.loadEvents(r.start, r.end, [1])
		expect(store.problems.get(1)).toEqual({kind: 'offline', cached: false})

		offline.reconnect.forEach(fn => fn(new Map()))
		await flush()
		await flush()
		expect(store.problems.has(1)).toBe(false)
		expect(store.events.get(1)?.map(e => e.title)).toEqual(['Standup'])
		store.leave()
	})
})
