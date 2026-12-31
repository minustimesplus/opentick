import {afterEach, beforeEach, expect, it, vi} from 'vitest'
import {nextTick, reactive} from 'vue'
import {createPinia, setActivePinia} from 'pinia'
import type {BlockerRequest} from '@/lib/desktop'
import {useBlocker} from './blocker'

const {focus, request} = vi.hoisted(() => ({
	focus: {current: null as unknown as Record<string, unknown> & {state: Record<string, unknown>}},
	request: vi.fn(),
}))
vi.mock('@/stores/focus', () => ({useFocus: () => focus.current}))
vi.mock('@/lib/desktop', () => ({
	desktop: {
		blocker: {
			request,
			setup: async () => ({
				installed: true,
				installable: true,
				version: 1,
			}),
		},
	},
}))

const MIN = 60_000
let linked = true

beforeEach(() => {
	vi.useFakeTimers({now: new Date('2026-12-31T12:00:00Z')})
	setActivePinia(createPinia())
	linked = true
	focus.current = reactive({
		state: {
			phase: 'idle',
			running: false,
			segmentStart: null,
		},
		phaseLength: 25 * MIN,
		remaining: 25 * MIN,
	})
	request.mockReset()
	request.mockImplementation(async () => ({
		status: {
			version: 1,
			lists: [{
				id: 'a',
				focus: linked,
				active: null,
			}],
			events: [],
		},
	}))
})
afterEach(() => vi.useRealTimers())

const sent = () => request.mock.calls.map(([body]) => body as BlockerRequest).filter(r => r.op.startsWith('focus_'))

async function run(state: Record<string, unknown>) {
	request.mockClear()
	Object.assign(focus.current.state, state)
	await nextTick()
}

it('blocks until the pomo is due to end, and stops for a pause', async () => {
	useBlocker().start()
	await vi.advanceTimersByTimeAsync(10)
	await run({
		phase: 'focus',
		running: true,
		segmentStart: Date.now(),
	})
	expect(sent()).toEqual([{
		op: 'focus_start',
		until: new Date(Date.now() + 25 * MIN).toISOString(),
	}])
	await run({
		running: false,
		segmentStart: null,
	})
	expect(sent()).toEqual([{op: 'focus_stop'}])
})

it('stops for the break', async () => {
	useBlocker().start()
	await vi.advanceTimersByTimeAsync(10)
	await run({
		phase: 'focus',
		running: true,
	})
	await run({phase: 'break'})
	expect(sent()).toEqual([{op: 'focus_stop'}])
})

it('keeps renewing the block while a stopwatch runs', async () => {
	useBlocker().start()
	await vi.advanceTimersByTimeAsync(10)
	focus.current.phaseLength = null
	focus.current.remaining = null
	await run({
		phase: 'focus',
		running: true,
	})
	expect(sent()).toHaveLength(1)
	await vi.advanceTimersByTimeAsync(3 * MIN)
	expect(sent().length).toBeGreaterThanOrEqual(3)
})

it('leaves the helper alone when no list follows the timer', async () => {
	linked = false
	useBlocker().start()
	await vi.advanceTimersByTimeAsync(10)
	await run({
		phase: 'focus',
		running: true,
	})
	expect(sent()).toEqual([])
})
