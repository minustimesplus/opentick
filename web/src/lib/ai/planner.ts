import type {Task} from '@/api/types'
import {addDays, dayDiff, getSchedule, isOverdue, isSameDay, minutesOfDay, parseDate, schedulePatch, startOfDay, withMinutes, type SchedulePatch} from '@/lib/dates'

/**
 * "Plan my day": fits a day's tasks into the time its calendar leaves free.
 * Everything here is a proposal; the tasks change when the plan is accepted
 * (patches()). All times are minutes since midnight of the planned day.
 */

export const STEP = 15
export const MIN_LENGTH = 15
export const MAX_LENGTH = 480
const DEFAULT_LENGTH = 30
const HIGH_PRIORITY_LENGTH = 60
const DAY = 24 * 60

export interface Span {
	start: number
	end: number
}

/** Something already in the calendar, which the plan works around. */
export interface Busy extends Span {
	key: string
	title: string
	color?: string
	/** Set when it is one of the user's tasks. */
	taskId?: number
}

export interface Block {
	taskId: number
	start: number
	length: number
	/** Placed by hand: replanning leaves it where it is. */
	locked: boolean
	reason: string
}

export interface Plan {
	blocks: Block[]
	/** Tasks for this day that are not in the plan. */
	left: number[]
}

export interface Hours extends Span {
	/** Minutes kept free between two tasks. */
	gap: number
}

/** A task as something to place, in order of importance. */
export interface Item {
	taskId: number
	length: number
	reason: string
	/** Start to try first; the first free time otherwise. */
	from?: number
}

export function roundUp(minutes: number): number {
	return Math.ceil(minutes / STEP) * STEP
}

export function clampLength(minutes: number): number {
	const rounded = Math.round(minutes / STEP) * STEP
	return Math.min(MAX_LENGTH, Math.max(MIN_LENGTH, rounded || DEFAULT_LENGTH))
}

export function lengthOf(task: Task): number {
	const s = getSchedule(task)
	if (s?.end && !s.allDay) return clampLength((s.end.getTime() - s.start.getTime()) / 60000)
	return (task.priority ?? 0) >= 3 ? HIGH_PRIORITY_LENGTH : DEFAULT_LENGTH
}

/** The part of `start`–`end` that falls on `day`, or null. */
export function spanOn(day: Date, start: Date, end: Date): Span | null {
	const from = startOfDay(day)
	const to = addDays(from, 1)
	if (start >= to || end <= from) return null
	return {start: start <= from ? 0 : minutesOfDay(start), end: end >= to ? DAY : minutesOfDay(end)}
}

/** Tasks that already have a time on this day keep it. */
export function timedTasks(tasks: Task[], day: Date, now: Date): Busy[] {
	const out: Busy[] = []
	for (const task of tasks) {
		const s = getSchedule(task)
		if (task.done || !s || s.allDay || needsPlace(task, day, now)) continue
		const span = spanOn(day, s.start, s.end ?? new Date(s.start.getTime() + lengthOf(task) * 60000))
		if (span) out.push({...span, key: `t${task.id}`, title: task.title, taskId: task.id})
	}
	return out
}

/** Whether a task should get a time on `day`: due that day without a time, or late. */
export function needsPlace(task: Task, day: Date, now: Date): boolean {
	const s = getSchedule(task)
	if (task.done || !s) return false
	// Giving a task that spans several days one time slot would lose its range.
	if (s.end && dayDiff(s.end, s.start) > 0) return false
	if (!s.allDay) {
		const end = s.end ?? s.start
		return end < now && isOverdue(task, now)
	}
	return dayDiff(s.date, day) <= 0
}

/** Most important first: priority, then the oldest date. */
export function byImportance(a: Task, b: Task): number {
	return (b.priority ?? 0) - (a.priority ?? 0)
		|| (getSchedule(a)?.date.getTime() ?? Infinity) - (getSchedule(b)?.date.getTime() ?? Infinity)
		|| a.id - b.id
}

function overlaps(a: Span, b: Span): boolean {
	return a.start < b.end && b.start < a.end
}

/** First start at or after `from` where `length` minutes fit, or null. */
function firstFree(length: number, from: number, until: number, taken: Span[]): number | null {
	let start = roundUp(from)
	while (start + length <= until) {
		const hit = taken.find(t => overlaps({start, end: start + length}, t))
		if (!hit) return start
		start = roundUp(hit.end)
	}
	return null
}

/**
 * Places `items` in order around `busy` and the locked blocks. What doesn't fit
 * in the day's hours is left out instead of overfilling it.
 */
export function place(items: Item[], locked: Block[], busy: Busy[], hours: Hours): Plan {
	const pad = (b: Block): Span => ({start: b.start - hours.gap, end: b.start + b.length + hours.gap})
	const taken: Span[] = [...busy, ...locked.map(pad)]
	const blocks = [...locked]
	const left: number[] = []
	for (const item of items) {
		const start = firstFree(item.length, Math.max(hours.start, item.from ?? hours.start), hours.end, taken)
			?? firstFree(item.length, hours.start, hours.end, taken)
		if (start === null) {
			left.push(item.taskId)
			continue
		}
		const block = {taskId: item.taskId, start, length: item.length, locked: false, reason: item.reason}
		blocks.push(block)
		taken.push(pad(block))
	}
	return {blocks: blocks.sort((a, b) => a.start - b.start), left}
}

/** Moves the blocks that aren't locked out of the way after a change by hand. */
export function reflow(plan: Plan, busy: Busy[], hours: Hours): Plan {
	const items = plan.blocks.filter(b => !b.locked).map(b => ({...b, from: b.start}))
	const next = place(items, plan.blocks.filter(b => b.locked), busy, hours)
	return {blocks: next.blocks, left: [...plan.left, ...next.left]}
}

/** Whether a block runs into something else, which only happens when it was placed by hand. */
export function conflicts(block: Block, plan: Plan, busy: Busy[]): boolean {
	const span = {start: block.start, end: block.start + block.length}
	return busy.some(b => overlaps(span, b))
		|| plan.blocks.some(b => b.taskId !== block.taskId && overlaps(span, {start: b.start, end: b.start + b.length}))
}

/** The hours still ahead on `day`. */
export function hoursLeft(hours: Hours, day: Date, now: Date): Hours {
	if (!isSameDay(day, now)) return hours
	return {...hours, start: Math.min(hours.end, Math.max(hours.start, roundUp(minutesOfDay(now))))}
}

/** Free minutes in the day's hours, before any task is planned. */
export function freeMinutes(busy: Busy[], hours: Hours): number {
	let free = 0
	let at = hours.start
	for (const b of [...busy].sort((a, c) => a.start - c.start)) {
		free += Math.max(0, Math.min(b.start, hours.end) - at)
		at = Math.max(at, b.end)
	}
	return free + Math.max(0, hours.end - at)
}

/** What accepting the plan writes to each task. */
export function patches(plan: Plan, day: Date): {taskId: number, patch: SchedulePatch}[] {
	return plan.blocks.map(b => ({
		taskId: b.taskId,
		patch: schedulePatch(withMinutes(day, b.start), false, withMinutes(day, b.start + b.length)),
	}))
}

export function isLate(task: Task, now: Date): boolean {
	const date = parseDate(task.due_date) ?? parseDate(task.start_date)
	return !!date && dayDiff(date, now) < 0
}
