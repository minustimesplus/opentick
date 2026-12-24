import {describe, expect, it} from 'vitest'
import type {Task} from '@/api/types'
import {addDays, getSchedule, startOfDay, toISO} from './dates'
import {
	comparator, conformToRule, createdBucket, dateBucket, matchesRule, PRESETS, presetOf, ruleOf, viewOf,
} from './matrix'

const NOW = new Date(2026, 11, 10, 12, 0)
const today = startOfDay(NOW)

function allDay(d: Date) {
	const e = new Date(d)
	e.setHours(23, 59, 0, 0)
	return toISO(e)
}

function task(p: Partial<Task> = {}): Task {
	return {id: 1, title: 'x', project_id: 10, priority: 0, done: false, ...p} as Task
}

describe('dateBucket', () => {
	it('sorts tasks into days', () => {
		expect(dateBucket(task(), NOW)).toBe('noDate')
		expect(dateBucket(task({due_date: allDay(addDays(today, -1))}), NOW)).toBe('overdue')
		expect(dateBucket(task({due_date: allDay(addDays(today, -1)), done: true}), NOW)).toBe('today')
		expect(dateBucket(task({due_date: allDay(today)}), NOW)).toBe('today')
		expect(dateBucket(task({due_date: allDay(addDays(today, 1))}), NOW)).toBe('tomorrow')
		expect(dateBucket(task({due_date: allDay(addDays(today, 6))}), NOW)).toBe('next7')
		expect(dateBucket(task({due_date: allDay(addDays(today, 7))}), NOW)).toBe('later')
	})
})

describe('matchesRule', () => {
	it('defaults to the Priority preset', () => {
		expect(ruleOf({}, 1)).toEqual({priorities: [3]})
		expect(matchesRule(task({priority: 3}), ruleOf({}, 1), NOW)).toBe(true)
		expect(matchesRule(task({priority: 4}), ruleOf({}, 1), NOW)).toBe(true)
		expect(matchesRule(task({priority: 2}), ruleOf({}, 1), NOW)).toBe(false)
	})

	it('needs every condition', () => {
		const rule = {lists: [10], tags: [5], dates: ['today' as const], priorities: [3, 2]}
		const ok = task({priority: 2, labels: [{id: 5, title: 'a'}] as Task['labels'], due_date: allDay(today)})
		expect(matchesRule(ok, rule, NOW)).toBe(true)
		expect(matchesRule({...ok, project_id: 11}, rule, NOW)).toBe(false)
		expect(matchesRule({...ok, labels: []}, rule, NOW)).toBe(false)
		expect(matchesRule({...ok, due_date: null}, rule, NOW)).toBe(false)
		expect(matchesRule({...ok, priority: 1}, rule, NOW)).toBe(false)
	})

	it('lets a task match several quadrants with overlapping rules', () => {
		const t = task({priority: 3})
		expect(matchesRule(t, {priorities: [3]}, NOW) && matchesRule(t, {}, NOW)).toBe(true)
	})
})

describe('presets', () => {
	it('recognises the presets', () => {
		expect(presetOf({})).toBe('priority')
		expect(presetOf(PRESETS.timePriority)).toBe('timePriority')
		expect(presetOf({...PRESETS.timePriority, 1: {...PRESETS.timePriority[1], name: 'Do'}})).toBe('timePriority')
		expect(presetOf({1: {priorities: [3], lists: [4]}})).toBeNull()
	})

	it('Time + Priority splits by urgency and importance', () => {
		const r = PRESETS.timePriority
		const urgentHigh = task({priority: 3, due_date: allDay(today)})
		const laterLow = task({priority: 1, due_date: allDay(addDays(today, 10))})
		expect(matchesRule(urgentHigh, r[1], NOW)).toBe(true)
		expect(matchesRule(urgentHigh, r[2], NOW)).toBe(false)
		expect(matchesRule(laterLow, r[4], NOW)).toBe(true)
		expect(matchesRule(task({priority: 0}), r[4], NOW)).toBe(true)
	})
})

describe('conformToRule', () => {
	it('is empty when the task matches', () => {
		expect(conformToRule(task({priority: 3}), {priorities: [3]}, NOW)).toEqual({patch: {}})
	})

	it('raises to the highest allowed priority', () => {
		expect(conformToRule(task({priority: 0}), {priorities: [3, 2]}, NOW).patch).toEqual({priority: 3})
		expect(conformToRule(task({priority: 3}), {priorities: [1, 0]}, NOW).patch).toEqual({priority: 1})
	})

	it('moves the date to the first allowed day, keeping the time', () => {
		const at = new Date(addDays(today, 10))
		at.setHours(9, 30)
		const t = task({due_date: toISO(at)})
		const {patch} = conformToRule(t, {dates: ['overdue', 'today', 'tomorrow']}, NOW)
		const s = getSchedule({...t, ...patch} as Task)!
		expect(s.date.getDate()).toBe(today.getDate())
		expect(s.date.getHours()).toBe(9)
		expect(s.date.getMinutes()).toBe(30)
	})

	it('gives an undated task an all-day date, and clears it for No Date', () => {
		const {patch} = conformToRule(task(), {dates: ['tomorrow']}, NOW)
		expect(dateBucket({...task(), ...patch} as Task, NOW)).toBe('tomorrow')
		expect(getSchedule({...task(), ...patch} as Task)!.allDay).toBe(true)
		const cleared = conformToRule(task({due_date: allDay(today)}), {dates: ['noDate']}, NOW).patch
		expect(cleared).toEqual({due_date: null, start_date: null, end_date: null})
	})

	it('moves the list and adds a tag', () => {
		expect(conformToRule(task(), {lists: [20, 21], tags: [7]}, NOW)).toEqual({patch: {project_id: 20}, labelId: 7})
	})

	it('fills a new task from the rule', () => {
		const {patch} = conformToRule({}, PRESETS.timePriority[1], NOW)
		expect(patch.priority).toBe(3)
		expect(dateBucket(patch as Task, NOW)).toBe('today')
	})
})

describe('views', () => {
	it('defaults to list and date, and drops unknown values', () => {
		expect(viewOf({}, 1)).toEqual({group: 'list', sort: 'date'})
		expect(viewOf({1: {group: 'bogus' as never, sort: 'title', desc: true}}, 1)).toEqual({group: 'list', sort: 'title', desc: true})
	})

	it('sorts and reverses', () => {
		const a = task({id: 1, title: 'b', updated: '2026-12-01T00:00:00Z'})
		const b = task({id: 2, title: 'a', updated: '2026-12-05T00:00:00Z'})
		expect([a, b].sort(comparator({group: 'none', sort: 'title'})).map(x => x.id)).toEqual([2, 1])
		expect([a, b].sort(comparator({group: 'none', sort: 'title', desc: true})).map(x => x.id)).toEqual([1, 2])
		expect([a, b].sort(comparator({group: 'none', sort: 'modified'})).map(x => x.id)).toEqual([2, 1])
	})

	it('sorts by first tag with untagged last', () => {
		const x = task({id: 1, labels: [{id: 2, title: 'zeta'}] as Task['labels']})
		const y = task({id: 2, labels: [{id: 1, title: 'alpha'}] as Task['labels']})
		const z = task({id: 3})
		expect([z, x, y].sort(comparator({group: 'none', sort: 'tag'})).map(t => t.id)).toEqual([2, 1, 3])
	})

	it('buckets by creation time', () => {
		expect(createdBucket(task({created: toISO(NOW)!}), NOW)).toBe('today')
		expect(createdBucket(task({created: toISO(addDays(NOW, -1))!}), NOW)).toBe('yesterday')
		expect(createdBucket(task({created: toISO(addDays(NOW, -4))!}), NOW)).toBe('thisWeek')
		expect(createdBucket(task({created: toISO(addDays(NOW, -30))!}), NOW)).toBe('earlier')
	})
})
