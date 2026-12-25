import {describe, expect, it} from 'vitest'
import type {Task} from '@/api/types'
import {readChat, readPlan} from './gemini'

const at = (d: number, h: number, m = 0) => new Date(2026, 5, d, h, m).toISOString()
const now = new Date(2026, 5, 10, 12)
const timed: Task = {id: 1, title: 'Slides', done: false, project_id: 1, start_date: at(10, 14), due_date: at(10, 14), end_date: at(10, 16)}
const untimed: Task = {id: 2, title: 'Taxes', done: false, project_id: 1, due_date: at(10, 23, 59)}
const tasks = new Map([[1, timed], [2, untimed]])
const change = (c: object) => readChat({reply: '', changes: [c]}, tasks, now).changes[0]

describe('readPlan', () => {
	it('drops unknown and repeated tasks and tames lengths', () => {
		const {items} = readPlan({summary: 'ok', blocks: [
			{taskId: 1, start: '09:30', minutes: 50, reason: 'Fresh'},
			{taskId: 1, start: '10:30', minutes: 50, reason: ''},
			{taskId: 99, start: '10:30', minutes: 50, reason: ''},
			{taskId: 2, start: 'soon', minutes: 9999, reason: ''},
		]}, new Set([1, 2]))
		expect(items).toEqual([
			{taskId: 1, length: 45, from: 570, reason: 'Fresh'},
			{taskId: 2, length: 480, from: undefined, reason: ''},
		])
	})
	it('survives an answer of another shape', () => {
		expect(readPlan(null, new Set())).toEqual({summary: '', items: []})
		expect(readPlan({blocks: 'no'}, new Set())).toEqual({summary: '', items: []})
	})
})

describe('readChat', () => {
	it('keeps time and length when a task moves to another day', () => {
		expect(change({type: 'update', taskId: 1, date: '2026-06-11'}).schedule).toEqual({start_date: at(11, 14), due_date: at(11, 14), end_date: at(11, 16)})
	})
	it('keeps a task without a time all day', () => {
		expect(change({type: 'update', taskId: 2, date: '2026-06-11'}).schedule?.end_date).toBeNull()
	})
	it('gives a task a time and length on its own day', () => {
		expect(change({type: 'update', taskId: 2, time: '09:00', minutes: 30}).schedule).toEqual({start_date: at(10, 9), due_date: at(10, 9), end_date: at(10, 9, 30)})
	})
	it('removes a date', () => {
		expect(change({type: 'update', taskId: 1, date: 'none'}).schedule).toEqual({start_date: null, due_date: null, end_date: null})
	})
	it('ignores unknown tasks, impossible dates and changes that change nothing', () => {
		expect(change({type: 'complete', taskId: 5})).toBeUndefined()
		expect(change({type: 'delete', taskId: 1})).toBeUndefined()
		expect(change({type: 'update', taskId: 1, date: '2026-02-31'})).toBeUndefined()
		expect(change({type: 'update', taskId: 1, title: 'Slides'})).toBeUndefined()
		expect(change({type: 'create', title: ' '})).toBeUndefined()
	})
	it('creates a task without touching an existing one', () => {
		expect(change({type: 'create', taskId: 1, title: 'Buy milk', priority: 'high'})).toEqual({type: 'create', title: 'Buy milk', priority: 3})
	})
})
