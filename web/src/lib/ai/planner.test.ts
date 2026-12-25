import {describe, expect, it} from 'vitest'
import type {Task} from '@/api/types'
import {byImportance, conflicts, freeMinutes, hoursLeft, needsPlace, patches, place, reflow, spanOn, timedTasks, type Block, type Busy, type Hours} from './planner'

const day = new Date(2026, 5, 10)
const at = (d: number, h: number, m = 0) => new Date(2026, 5, d, h, m).toISOString()
const allDay = (d: number) => new Date(2026, 5, d, 23, 59).toISOString()
const task = (id: number, more: Partial<Task> = {}): Task => ({id, title: `Task ${id}`, done: false, project_id: 1, ...more})
const hours: Hours = {start: 540, end: 1080, gap: 0}
const busy = (start: number, end: number): Busy => ({key: `${start}`, title: 'Meeting', start, end})
const item = (taskId: number, length: number, from?: number) => ({taskId, length, reason: '', from})
const block = (taskId: number, start: number, length: number, locked = false): Block => ({taskId, start, length, locked, reason: ''})

describe('which tasks to plan', () => {
	const now = new Date(2026, 5, 10, 12)
	it('takes tasks due that day without a time, and late ones', () => {
		expect(needsPlace(task(1, {due_date: allDay(10)}), day, now)).toBe(true)
		expect(needsPlace(task(2, {due_date: allDay(8)}), day, now)).toBe(true)
		expect(needsPlace(task(3, {due_date: at(10, 9)}), day, now)).toBe(true)
	})
	it('leaves out later, timed, undated, done and multi-day tasks', () => {
		expect(needsPlace(task(1, {due_date: allDay(11)}), day, now)).toBe(false)
		expect(needsPlace(task(2, {due_date: at(10, 15)}), day, now)).toBe(false)
		expect(needsPlace(task(3), day, now)).toBe(false)
		expect(needsPlace(task(4, {due_date: allDay(10), done: true}), day, now)).toBe(false)
		expect(needsPlace(task(5, {start_date: at(9, 0), due_date: allDay(9), end_date: allDay(12)}), day, now)).toBe(false)
	})
	it('keeps tasks with a time ahead as busy time', () => {
		const list = [task(1, {start_date: at(10, 14), due_date: at(10, 14), end_date: at(10, 15)}), task(2, {due_date: at(10, 9)})]
		expect(timedTasks(list, day, now)).toMatchObject([{taskId: 1, start: 840, end: 900}])
	})
	it('puts high priority first, then the oldest', () => {
		const list = [task(1, {due_date: allDay(10)}), task(2, {due_date: allDay(8)}), task(3, {due_date: allDay(10), priority: 3})]
		expect(list.sort(byImportance).map(t => t.id)).toEqual([3, 2, 1])
	})
})

describe('placing', () => {
	it('works around meetings', () => {
		const plan = place([item(1, 60), item(2, 60)], [], [busy(570, 630)], hours)
		expect(plan.blocks.map(b => [b.taskId, b.start])).toEqual([[1, 630], [2, 690]])
	})
	it('leaves out what does not fit instead of overfilling', () => {
		const plan = place([item(1, 480), item(2, 120), item(3, 60)], [], [], hours)
		expect(plan.blocks.map(b => b.taskId)).toEqual([1, 3])
		expect(plan.left).toEqual([2])
	})
	it('keeps the gap between tasks', () => {
		const plan = place([item(1, 60), item(2, 60)], [], [], {...hours, gap: 10})
		expect(plan.blocks[1].start).toBe(615)
	})
	it('tries the wanted start first, and an earlier time if nothing is free after it', () => {
		expect(place([item(1, 60, 800)], [], [], hours).blocks[0].start).toBe(810)
		expect(place([item(1, 60, 1050)], [], [], hours).blocks[0].start).toBe(540)
	})
	it('moves other blocks out of the way of a locked one', () => {
		const plan = reflow({blocks: [block(1, 540, 60), block(2, 540, 60, true)], left: []}, [], hours)
		expect(plan.blocks.map(b => [b.taskId, b.start])).toEqual([[2, 540], [1, 600]])
	})
	it('reports a hand-placed block that overlaps a meeting', () => {
		const b = block(1, 540, 60, true)
		expect(conflicts(b, {blocks: [b], left: []}, [busy(570, 600)])).toBe(true)
		expect(conflicts(b, {blocks: [b], left: []}, [busy(600, 660)])).toBe(false)
	})
})

describe('the day', () => {
	it('starts now when planning today', () => {
		expect(hoursLeft(hours, day, new Date(2026, 5, 10, 11, 5)).start).toBe(675)
		expect(hoursLeft(hours, day, new Date(2026, 5, 9, 11, 5)).start).toBe(540)
		expect(hoursLeft(hours, day, new Date(2026, 5, 10, 22)).start).toBe(1080)
	})
	it('cuts events at midnight', () => {
		expect(spanOn(day, new Date(2026, 5, 9, 22), new Date(2026, 5, 10, 1))).toEqual({start: 0, end: 60})
		expect(spanOn(day, new Date(2026, 5, 10, 23), new Date(2026, 5, 11, 1))).toEqual({start: 1380, end: 1440})
		expect(spanOn(day, new Date(2026, 5, 11), new Date(2026, 5, 12))).toBeNull()
	})
	it('counts overlapping meetings once', () => {
		expect(freeMinutes([busy(540, 660), busy(600, 720)], hours)).toBe(360)
	})
	it('writes start, end and due date', () => {
		expect(patches({blocks: [block(7, 600, 45)], left: []}, day)).toEqual([
			{taskId: 7, patch: {due_date: at(10, 10), start_date: at(10, 10), end_date: at(10, 10, 45)}},
		])
	})
})
