import {describe, expect, it} from 'vitest'
import type {Task} from '@/api/types'
import {defaultReminderAt, remindersBetween, timeToday} from './reminderNotifier'

function task(reminders: Task['reminders']): Task {
	return {id: 1, title: 'T', done: false, project_id: 1, reminders}
}

describe('remindersBetween', () => {
	const at = Date.parse('2026-11-20T09:00:00Z')

	it('returns reminders in the half-open window (from, to]', () => {
		const t = task([{reminder: '2026-11-20T09:00:00Z'}])
		expect(remindersBetween(t, at - 15_000, at)).toEqual([at])
		expect(remindersBetween(t, at, at + 15_000)).toEqual([])
	})

	it('skips empty and unparsable reminders', () => {
		const t = task([{reminder: null}, {reminder: 'nope'}, {}])
		expect(remindersBetween(t, 0, Number.MAX_SAFE_INTEGER)).toEqual([])
	})

	it('handles tasks without reminders', () => {
		expect(remindersBetween(task(null), 0, at)).toEqual([])
	})
})

describe('timeToday', () => {
	const now = new Date(2026, 10, 20, 14, 30)

	it('parses HH:MM and H:MM as local time today', () => {
		expect(timeToday('08:00', now)).toEqual(new Date(2026, 10, 20, 8, 0))
		expect(timeToday('9:30', now)).toEqual(new Date(2026, 10, 20, 9, 30))
	})

	it('rejects anything else', () => {
		expect(timeToday('', now)).toBeNull()
		expect(timeToday('8am', now)).toBeNull()
	})
})

describe('defaultReminderAt', () => {
	// An event like a train ride whose due date is its end, as CalDAV and other apps store it.
	const event: Task = {
		id: 2, title: 'Train', done: false, project_id: 1, reminders: null,
		start_date: new Date(2026, 11, 22, 6, 36).toISOString(),
		end_date: new Date(2026, 11, 22, 8, 41).toISOString(),
		due_date: new Date(2026, 11, 22, 8, 41).toISOString(),
	}

	it('notifies at the start of an event by default', () => {
		expect(defaultReminderAt(event, 0, false)).toBe(new Date(2026, 11, 22, 6, 36).getTime())
	})

	it('notifies the set number of minutes earlier', () => {
		expect(defaultReminderAt(event, 10, false)).toBe(new Date(2026, 11, 22, 6, 26).getTime())
	})

	it('notifies at the end with "Use end time for events"', () => {
		expect(defaultReminderAt(event, 10, true)).toBe(new Date(2026, 11, 22, 8, 31).getTime())
	})

	it('notifies all-day tasks at 9:00 on the day', () => {
		const t: Task = {...event, start_date: null, end_date: null, due_date: new Date(2026, 11, 22, 23, 59).toISOString()}
		expect(defaultReminderAt(t, 10, false)).toBe(new Date(2026, 11, 22, 9, 0).getTime())
	})

	it('leaves tasks with their own reminders and undated tasks alone', () => {
		expect(defaultReminderAt({...event, reminders: [{relative_to: 'start_date', relative_period: 0}]}, 10, false)).toBeNull()
		expect(defaultReminderAt({id: 3, title: 'x', done: false, project_id: 1}, 10, false)).toBeNull()
	})
})
