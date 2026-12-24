import {describe, expect, it} from 'vitest'
import type {Task} from '@/api/types'
import {
	checklistProgress, dateGroups, descriptionPreview, groupTasks, listGroups, normalizeGroup, normalizeSort,
	postponePatch, priorityGroups, sectionGroups, sortTasks, tagGroups, type GroupContext,
} from './listGrouping'
import {endOfDay, getSchedule, toISO} from './dates'

const now = new Date(2026, 5, 10, 12, 0)
const day = (n: number, h = 23, m = 59) => new Date(2026, 5, 10 + n, h, m)

let nextId = 1
function task(p: Partial<Task> = {}): Task {
	return {id: nextId++, title: `t${nextId}`, done: false, project_id: 1, ...p}
}

const ctx: GroupContext = {
	now,
	title: k => k,
	lists: [{id: 2, title: 'Work'}, {id: 1, title: 'Home'}],
	labels: [{id: 20, title: 'urgent'}, {id: 10, title: 'alpha'}],
}

describe('sortTasks', () => {
	it('sorts by modified time, newest first, and reverses', () => {
		const a = task({updated: '2026-06-01T10:00:00Z'})
		const b = task({updated: '2026-06-03T10:00:00Z'})
		const c = task({updated: '2026-06-02T10:00:00Z'})
		expect(sortTasks([a, b, c], 'modified').map(x => x.id)).toEqual([b.id, c.id, a.id])
		expect(sortTasks([a, b, c], 'modified', true).map(x => x.id)).toEqual([a.id, c.id, b.id])
	})

	it('sorts by first tag title with untagged tasks last, also when reversed', () => {
		const none = task()
		const z = task({labels: [{id: 1, title: 'zeta'}]})
		const a = task({labels: [{id: 2, title: 'zz'}, {id: 3, title: 'alpha'}]})
		expect(sortTasks([none, z, a], 'tag').map(x => x.id)).toEqual([a.id, z.id, none.id])
		expect(sortTasks([none, z, a], 'tag', true).map(x => x.id)).toEqual([z.id, a.id, none.id])
	})

	it('keeps undated tasks last in the date sort, either direction', () => {
		const undated = task()
		const early = task({due_date: toISO(day(1))})
		const late = task({due_date: toISO(day(3))})
		expect(sortTasks([undated, late, early], 'date').map(x => x.id)).toEqual([early.id, late.id, undated.id])
		expect(sortTasks([undated, early, late], 'date', true).map(x => x.id)).toEqual([late.id, early.id, undated.id])
	})

	it('ignores desc for the custom order', () => {
		const a = task()
		const b = task()
		const pos = new Map([[a.id, 2], [b.id, 1]])
		expect(sortTasks([a, b], 'custom', true, {manualPos: x => pos.get(x.id)!}).map(x => x.id)).toEqual([b.id, a.id])
	})

	it('falls back to defaults for unknown values', () => {
		expect(normalizeSort('bogus')).toBe('date')
		expect(normalizeSort('tag')).toBe('tag')
		expect(normalizeGroup('bogus')).toBeUndefined()
		expect(normalizeGroup('priority')).toBe('priority')
	})
})

describe('grouping', () => {
	it('groups by date bucket, skipping empty ones', () => {
		const overdue = task({due_date: toISO(day(-2))})
		const today = task({due_date: toISO(day(0))})
		const later = task({due_date: toISO(day(9))})
		const none = task()
		const groups = dateGroups([overdue, today, later, none], ctx)
		expect(groups.map(g => [g.key, g.tasks.map(x => x.id)])).toEqual([
			['overdue', [overdue.id]], ['today', [today.id]], ['later', [later.id]], ['nodate', [none.id]],
		])
	})

	it('groups by priority, high first', () => {
		const hi = task({priority: 3})
		const no = task()
		const low = task({priority: 1})
		expect(priorityGroups([no, low, hi], ctx).map(g => g.title)).toEqual(['high', 'low', 'none'])
	})

	it('groups by list in sidebar order, keeping the task order inside', () => {
		const h1 = task({project_id: 1})
		const w = task({project_id: 2})
		const h2 = task({project_id: 1})
		const g = listGroups([h1, w, h2], ctx)
		expect(g.map(x => x.title)).toEqual(['Work', 'Home'])
		expect(g[1].tasks.map(x => x.id)).toEqual([h1.id, h2.id])
	})

	it('groups by first tag in label order, untagged last', () => {
		const both = task({labels: [{id: 10, title: 'alpha'}, {id: 20, title: 'urgent'}]})
		const alpha = task({labels: [{id: 10, title: 'alpha'}]})
		const none = task()
		const g = tagGroups([none, alpha, both], ctx)
		expect(g.map(x => [x.title, x.tasks.map(y => y.id)])).toEqual([
			['urgent', [both.id]], ['alpha', [alpha.id]], ['noTags', [none.id]],
		])
	})

	it('puts tasks into kanban sections and keeps empty sections', () => {
		const a = task()
		const b = task()
		const g = sectionGroups([a, b], [{id: 1, title: 'To do'}, {id: 2, title: 'Doing'}, {id: 3, title: 'Done'}], x => x.id === a.id ? 2 : 99)
		expect(g.map(x => x.tasks.map(y => y.id))).toEqual([[b.id], [a.id], []])
		expect(g.every(x => x.keepEmpty)).toBe(true)
	})

	it('none is a single untitled group', () => {
		const a = task()
		expect(groupTasks([a], 'none', ctx)).toEqual([{key: 'all', title: '', tasks: [a]}])
	})
})

describe('postponePatch', () => {
	it('moves an all-day task to the day', () => {
		const p = postponePatch(task({due_date: toISO(day(-3))}), now)!
		expect(p.due_date).toBe(toISO(endOfDay(now)))
	})

	it('keeps the time of day and duration of a timed task', () => {
		const t0 = task({due_date: toISO(day(-2, 9, 30)), start_date: toISO(day(-2, 9, 30)), end_date: toISO(day(-2, 10, 45))})
		const s = getSchedule({...t0, ...postponePatch(t0, now)!})!
		expect([s.start.getDate(), s.start.getHours(), s.start.getMinutes()]).toEqual([10, 9, 30])
		expect([s.end!.getHours(), s.end!.getMinutes()]).toEqual([10, 45])
	})

	it('returns null for undated tasks', () => {
		expect(postponePatch(task(), now)).toBeNull()
	})
})

describe('details', () => {
	it('counts checklist items and leaves them out of the preview', () => {
		const md = '# Plan\nBuy **milk** and [bread](http://x)\n- [x] one\n- [ ] two\n* [X] three'
		expect(checklistProgress(md)).toEqual({done: 2, total: 3})
		expect(descriptionPreview(md)).toBe('Plan Buy milk and bread')
	})
})
