// Sorting and grouping of the tasks view's lists (TickTick's "Sort by" and
// "Group by"). Pure functions: the view passes in what they need to know
// about lists, labels and kanban sections, so they can be unit tested.

import type {Task} from '@/api/types'
import {addDays, anchorTime, dayDiff, getSchedule, isOverdue, parseDate, schedulePatch, minutesOfDay, moveSchedule, startOfDay, withMinutes, type SchedulePatch} from './dates'
import {compareTitles, level} from './tasks'

/** Synced per list in prefs.listSort. */
export type ListSort = 'date' | 'priority' | 'title' | 'created' | 'modified' | 'tag' | 'custom'
/**
 * Synced per list in prefs.listGroup. Missing means the list's default:
 * Today / Next 7 days sections, date sections in All and Assigned to Me when
 * sorted by date, kanban sections in a list with several of them, else flat.
 * 'section' (kanban sections) only applies to lists, not smart lists.
 */
export type ListGroup = 'none' | 'list' | 'date' | 'priority' | 'tag' | 'section'

export const LIST_SORTS: readonly ListSort[] = ['date', 'priority', 'title', 'created', 'modified', 'tag', 'custom']
export const LIST_GROUPS: readonly ListGroup[] = ['none', 'list', 'date', 'priority', 'tag', 'section']

export interface TaskGroup {
	key: string
	title: string
	tasks: Task[]
	/** Shown even without tasks, so tasks can be dropped onto it (kanban sections). */
	keepEmpty?: boolean
	/** Kanban bucket id for section groups. */
	bucket?: number
}

/** Titles of the fixed groups, translated by the caller. */
export type GroupTitleKey = 'overdue' | 'today' | 'tomorrow' | 'next7' | 'later' | 'noDate'
	| 'high' | 'medium' | 'low' | 'none' | 'noTags'

export interface GroupContext {
	now: Date
	title: (key: GroupTitleKey) => string
	/** Lists in sidebar order; tasks of unknown lists go last. */
	lists: {id: number, title: string}[]
	/** Labels in display order. */
	labels: {id: number, title: string}[]
}

export interface SortContext {
	/** Manual position of a task, for the custom sort. */
	manualPos?: (task: Task) => number
}

function time(value?: string | null): number {
	return parseDate(value)?.getTime() ?? 0
}

function dateValue(task: Task): number {
	const s = getSchedule(task)
	return s ? anchorTime(s).getTime() : Number.MAX_SAFE_INTEGER
}

function firstTagTitle(task: Task): string | null {
	const titles = (task.labels ?? []).map(l => l.title).sort((a, b) => a.localeCompare(b))
	return titles[0] ?? null
}

/** Unknown values (from newer clients) fall back to the date sort. */
export function normalizeSort(value: unknown): ListSort {
	return LIST_SORTS.includes(value as ListSort) ? value as ListSort : 'date'
}

export function normalizeGroup(value: unknown): ListGroup | undefined {
	return LIST_GROUPS.includes(value as ListGroup) ? value as ListGroup : undefined
}

/**
 * Sorts tasks. Ascending means: date earliest first, priority highest first,
 * title A-Z, created/modified newest first, tags A-Z with untagged last.
 * `desc` reverses that (except for the custom order and untagged tasks, which stay last).
 */
export function sortTasks(list: Task[], key: ListSort, desc = false, ctx: SortContext = {}): Task[] {
	const pos = ctx.manualPos ?? (() => Number.MAX_SAFE_INTEGER)
	const dir = desc && key !== 'custom' ? -1 : 1
	const by: Record<ListSort, (a: Task, b: Task) => number> = {
		custom: (a, b) => pos(a) - pos(b) || a.id - b.id,
		date: (a, b) => {
			const da = dateValue(a)
			const db = dateValue(b)
			// Undated tasks stay at the end either way.
			if (da !== db && (da === Number.MAX_SAFE_INTEGER || db === Number.MAX_SAFE_INTEGER)) return da === Number.MAX_SAFE_INTEGER ? 1 : -1
			return dir * (da - db) || level(b.priority) - level(a.priority) || a.id - b.id
		},
		priority: (a, b) => dir * (level(b.priority) - level(a.priority)) || dateValue(a) - dateValue(b) || a.id - b.id,
		title: (a, b) => dir * compareTitles(a, b) || a.id - b.id,
		created: (a, b) => dir * (time(b.created) - time(a.created)) || a.id - b.id,
		modified: (a, b) => dir * (time(b.updated) - time(a.updated)) || a.id - b.id,
		tag: (a, b) => {
			const ta = firstTagTitle(a)
			const tb = firstTagTitle(b)
			if (ta === null || tb === null) return (ta === null ? 1 : 0) - (tb === null ? 1 : 0) || dateValue(a) - dateValue(b) || a.id - b.id
			return dir * ta.localeCompare(tb) || dateValue(a) - dateValue(b) || a.id - b.id
		},
	}
	return [...list].sort(by[key])
}

/** Overdue / Today / Tomorrow / Next 7 Days / Later / No Date, skipping empty ones. */
export function dateGroups(list: Task[], ctx: Pick<GroupContext, 'now' | 'title'>): TaskGroup[] {
	const buckets: {key: GroupTitleKey, test: (diff: number) => boolean}[] = [
		{key: 'overdue', test: d => d < 0},
		{key: 'today', test: d => d === 0},
		{key: 'tomorrow', test: d => d === 1},
		{key: 'next7', test: d => d > 1 && d < 7},
		{key: 'later', test: d => d >= 7},
	]
	const out: TaskGroup[] = buckets.map(b => ({key: b.key as string, title: ctx.title(b.key), tasks: []}))
	const noDate: TaskGroup = {key: 'nodate', title: ctx.title('noDate'), tasks: []}
	for (const task of list) {
		const s = getSchedule(task)
		if (!s) {
			noDate.tasks.push(task)
			continue
		}
		// Overdue means past its due time, not just an earlier start.
		const diff = isOverdue(task, ctx.now) ? Math.min(-1, dayDiff(anchorTime(s), ctx.now)) : Math.max(0, dayDiff(anchorTime(s), ctx.now))
		out[buckets.findIndex(b => b.test(diff))].tasks.push(task)
	}
	return [...out, noDate].filter(g => g.tasks.length)
}

/** High / Medium / Low / None. */
export function priorityGroups(list: Task[], ctx: Pick<GroupContext, 'title'>): TaskGroup[] {
	const names: Record<number, GroupTitleKey> = {3: 'high', 2: 'medium', 1: 'low', 0: 'none'}
	return [3, 2, 1, 0]
		.map(l => ({key: `prio:${l}`, title: ctx.title(names[l]), tasks: list.filter(task => level(task.priority) === l)}))
		.filter(g => g.tasks.length)
}

/** One group per list, in sidebar order. */
export function listGroups(list: Task[], ctx: Pick<GroupContext, 'lists'>): TaskGroup[] {
	const order = new Map(ctx.lists.map((l, i) => [l.id, i]))
	const groups = new Map<number, TaskGroup>()
	for (const task of list) {
		let g = groups.get(task.project_id)
		if (!g) {
			const title = ctx.lists.find(l => l.id === task.project_id)?.title ?? ''
			g = {key: `list:${task.project_id}`, title, tasks: []}
			groups.set(task.project_id, g)
		}
		g.tasks.push(task)
	}
	const rank = (id: number) => order.get(id) ?? Number.MAX_SAFE_INTEGER
	return [...groups.entries()].sort(([a], [b]) => rank(a) - rank(b) || a - b).map(([, g]) => g)
}

/** One group per tag, by label order; a task with several tags goes under its first one. "No Tags" last. */
export function tagGroups(list: Task[], ctx: Pick<GroupContext, 'labels' | 'title'>): TaskGroup[] {
	const order = new Map(ctx.labels.map((l, i) => [l.id, i]))
	const rank = (id: number) => order.get(id) ?? Number.MAX_SAFE_INTEGER
	const groups = new Map<number, TaskGroup>()
	const untagged: TaskGroup = {key: 'tag:none', title: ctx.title('noTags'), tasks: []}
	for (const task of list) {
		const first = [...(task.labels ?? [])].sort((a, b) => rank(a.id) - rank(b.id) || a.title.localeCompare(b.title))[0]
		if (!first) {
			untagged.tasks.push(task)
			continue
		}
		let g = groups.get(first.id)
		if (!g) {
			g = {key: `tag:${first.id}`, title: ctx.labels.find(l => l.id === first.id)?.title ?? first.title, tasks: []}
			groups.set(first.id, g)
		}
		g.tasks.push(task)
	}
	const tagged = [...groups.entries()].sort(([a], [b]) => rank(a) - rank(b) || a - b).map(([, g]) => g)
	return untagged.tasks.length ? [...tagged, untagged] : tagged
}

/** One group per kanban section, in board order, kept even when empty. */
export function sectionGroups(list: Task[], buckets: {id: number, title: string}[], bucketOf: (task: Task) => number): TaskGroup[] {
	const groups = buckets.map(b => ({key: `sec:${b.id}`, title: b.title, tasks: [] as Task[], keepEmpty: true, bucket: b.id}))
	for (const task of list) {
		const g = groups.find(x => x.bucket === bucketOf(task)) ?? groups[0]
		g?.tasks.push(task)
	}
	return groups
}

export function groupTasks(list: Task[], group: Exclude<ListGroup, 'section'>, ctx: GroupContext): TaskGroup[] {
	switch (group) {
		case 'date': return dateGroups(list, ctx)
		case 'priority': return priorityGroups(list, ctx)
		case 'list': return listGroups(list, ctx)
		case 'tag': return tagGroups(list, ctx)
		default: return [{key: 'all', title: '', tasks: list}]
	}
}

/** Patch that moves an overdue task to `day`, keeping its time of day and duration. */
export function postponePatch(task: Task, day: Date): SchedulePatch | null {
	const s = getSchedule(task)
	if (!s) return null
	if (s.allDay) {
		const span = s.end ? dayDiff(s.end, s.start) : 0
		return schedulePatch(startOfDay(day), true, span > 0 ? addDays(startOfDay(day), span) : null)
	}
	return moveSchedule(s, withMinutes(startOfDay(day), minutesOfDay(s.start)), false)
}

/** The schedule fields of a task as they are, to undo a postpone. */
export function schedulePatchOf(task: Task): SchedulePatch {
	return {due_date: task.due_date ?? null, start_date: task.start_date ?? null, end_date: task.end_date ?? null}
}

const CHECK_LINE = /^\s*[-*+]\s+\[( |x|X)\]\s+/

/** Done and total items of the markdown checklist (`- [ ]` lines) in a description. */
export function checklistProgress(description?: string): {done: number, total: number} {
	let done = 0
	let total = 0
	for (const line of (description ?? '').split('\n')) {
		const m = CHECK_LINE.exec(line)
		if (!m) continue
		total++
		if (m[1] !== ' ') done++
	}
	return {done, total}
}

/** Plain-text preview of a description for "Show Details": no markdown, HTML or checklist lines. */
export function descriptionPreview(description?: string): string {
	return (description ?? '')
		.replace(/<[^>]*>/g, ' ')
		.split('\n')
		.filter(line => !CHECK_LINE.test(line))
		.map(line => line
			.replace(/^\s{0,3}(#{1,6}\s+|>\s?|[-*+]\s+|\d+[.)]\s+)/, '')
			.replace(/!\[[^\]]*\]\([^)]*\)/g, '')
			.replace(/\[([^\]]*)\]\([^)]*\)/g, '$1')
			.replace(/[*_~`]+/g, '')
			.replace(/&nbsp;/g, ' ')
			.trim())
		.filter(Boolean)
		.join(' ')
		.replace(/\s+/g, ' ')
		.trim()
}
