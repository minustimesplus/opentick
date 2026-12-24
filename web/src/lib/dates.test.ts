import {describe, expect, it} from 'vitest'
import type {Task} from '@/api/types'
import {anchorTime, deadlineOpenOn, getSchedule, isDeadlineMode} from './dates'

const now = new Date(2026, 11, 22, 12, 0)

function dated(due: Date, extra: Partial<Task> = {}): Task {
	return {id: 1, title: 'T', done: false, project_id: 1, due_date: due.toISOString(), ...extra}
}

describe('anchorTime', () => {
	const event = dated(new Date(2026, 11, 22, 8, 41), {
		start_date: new Date(2026, 11, 22, 6, 36).toISOString(),
		end_date: new Date(2026, 11, 22, 8, 41).toISOString(),
	})

	it('is the start of an event, even when its due date is the end', () => {
		expect(anchorTime(getSchedule(event)!, false)).toEqual(new Date(2026, 11, 22, 6, 36))
	})

	it('is the end with "Use end time for events"', () => {
		expect(anchorTime(getSchedule(event)!, true)).toEqual(new Date(2026, 11, 22, 8, 41))
	})

	it('is the due date of a task without a range', () => {
		const t = dated(new Date(2026, 11, 23, 10, 0))
		expect(anchorTime(getSchedule(t)!, true)).toEqual(new Date(2026, 11, 23, 10, 0))
	})
})

describe('deadline mode', () => {
	const inFourDays = dated(new Date(2026, 11, 26, 23, 59))

	it('follows the setting unless the task overrides it', () => {
		expect(isDeadlineMode({}, true)).toBe(true)
		expect(isDeadlineMode({deadline_mode: null}, false)).toBe(false)
		expect(isDeadlineMode({deadline_mode: false}, true)).toBe(false)
		expect(isDeadlineMode({deadline_mode: true}, false)).toBe(true)
	})

	it('keeps a task open on every day up to its deadline', () => {
		const t = {...inFourDays, deadline_mode: true}
		expect(deadlineOpenOn(t, now)).toBe(true)
		expect(deadlineOpenOn(t, new Date(2026, 11, 26))).toBe(true)
		expect(deadlineOpenOn(t, new Date(2026, 11, 27))).toBe(false)
	})

	it('leaves out undated, done and non-deadline tasks', () => {
		expect(deadlineOpenOn({id: 2, title: 'x', done: false, project_id: 1, deadline_mode: true}, now)).toBe(false)
		expect(deadlineOpenOn({...inFourDays, deadline_mode: true, done: true}, now)).toBe(false)
		expect(deadlineOpenOn({...inFourDays, deadline_mode: false}, now)).toBe(false)
	})
})
