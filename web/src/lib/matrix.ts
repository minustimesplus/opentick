// Eisenhower matrix rules, shared by the matrix and its quadrant pages.
// Android implements the same rules in ui/matrix/MatrixModel.kt; the synced
// JSON (prefs.matrixRules, prefs.matrixView) must stay identical.

import type {Label, Task} from '@/api/types'
import type {TaskPatch} from '@/stores/data'
import {addDays, getSchedule, parseDate, schedulePatch, startOfDay} from './dates'
import {level, type Level} from './tasks'
import type {MessageKey} from './i18n'

export type DateBucket = 'overdue' | 'today' | 'tomorrow' | 'next7' | 'later' | 'noDate'
export const DATE_BUCKETS: DateBucket[] = ['overdue', 'today', 'tomorrow', 'next7', 'later', 'noDate']

/**
 * Which tasks a quadrant shows. A task must meet every condition that is set;
 * an empty or missing condition matches everything. Like TickTick, a task can
 * match several quadrants.
 */
export interface QuadrantRule {
	/** Custom title; empty means the translated default. */
	name?: string
	/** Project ids. */
	lists?: number[]
	/** Label ids; the task needs at least one of them. */
	tags?: number[]
	dates?: DateBucket[]
	/** Priority levels 0-3. */
	priorities?: number[]
}

export type QuadrantId = 1 | 2 | 3 | 4

export interface Quadrant {
	id: QuadrantId
	roman: string
	title: MessageKey
	color: string
}

// Grid order, unchanged from before: I | III on top, II | IV below.
export const QUADRANTS: Quadrant[] = [
	{id: 1, roman: 'I', title: 'q1', color: 'var(--q1)'},
	{id: 3, roman: 'III', title: 'q3', color: 'var(--q3)'},
	{id: 2, roman: 'II', title: 'q2', color: 'var(--q2)'},
	{id: 4, roman: 'IV', title: 'q4', color: 'var(--q4)'},
]

export const QUADRANT_IDS: QuadrantId[] = [1, 2, 3, 4]

export type MatrixPreset = 'priority' | 'timePriority'

const URGENT: DateBucket[] = ['overdue', 'today', 'tomorrow']
const NOT_URGENT: DateBucket[] = ['next7', 'later', 'noDate']

export const PRESETS: Record<MatrixPreset, Record<QuadrantId, QuadrantRule>> = {
	priority: {
		1: {priorities: [3]},
		2: {priorities: [2]},
		3: {priorities: [1]},
		4: {priorities: [0]},
	},
	timePriority: {
		1: {priorities: [3, 2], dates: URGENT},
		2: {priorities: [3, 2], dates: NOT_URGENT},
		3: {priorities: [1, 0], dates: URGENT},
		4: {priorities: [1, 0], dates: NOT_URGENT},
	},
}

/** The rule of a quadrant: the synced one, else the Priority preset's. */
export function ruleOf(rules: Partial<Record<number, QuadrantRule>>, q: number): QuadrantRule {
	return rules[q] ?? PRESETS.priority[q as QuadrantId] ?? {}
}

/** The preset all four rules equal, ignoring names, if any. */
export function presetOf(rules: Partial<Record<number, QuadrantRule>>): MatrixPreset | null {
	const norm = (r: QuadrantRule) => JSON.stringify({
		lists: [...(r.lists ?? [])].sort(),
		tags: [...(r.tags ?? [])].sort(),
		dates: [...(r.dates ?? [])].sort(),
		priorities: [...(r.priorities ?? [])].sort(),
	})
	for (const p of Object.keys(PRESETS) as MatrixPreset[]) {
		if (QUADRANT_IDS.every(q => norm(ruleOf(rules, q)) === norm(PRESETS[p][q]))) return p
	}
	return null
}

export function dateBucket(task: Task, now = new Date()): DateBucket {
	const s = getSchedule(task)
	if (!s) return 'noDate'
	const today = startOfDay(now)
	const day = startOfDay(s.date)
	if (day < today) return task.done ? 'today' : 'overdue'
	if (day.getTime() === today.getTime()) return 'today'
	if (day.getTime() === addDays(today, 1).getTime()) return 'tomorrow'
	if (day < addDays(today, 7)) return 'next7'
	return 'later'
}

export function matchesRule(task: Task, rule: QuadrantRule, now = new Date()): boolean {
	if (rule.priorities?.length && !rule.priorities.includes(level(task.priority))) return false
	if (rule.lists?.length && !rule.lists.includes(task.project_id)) return false
	if (rule.tags?.length && !task.labels?.some(l => rule.tags!.includes(l.id))) return false
	if (rule.dates?.length && !rule.dates.includes(dateBucket(task, now))) return false
	return true
}

export interface Conform {
	patch: TaskPatch
	/** A label the task needs to get. */
	labelId?: number
}

/** Bucket picked when a task's date has to change, in order of preference. */
const DATE_TARGETS: DateBucket[] = ['today', 'tomorrow', 'next7', 'later', 'noDate']

function bucketDay(b: DateBucket, today: Date): Date | null {
	switch (b) {
		case 'today': return today
		case 'tomorrow': return addDays(today, 1)
		case 'next7': return addDays(today, 2)
		case 'later': return addDays(today, 7)
		default: return null
	}
}

/**
 * What changes a task (or a new task, given as `{}`) needs to meet a rule:
 * the highest allowed priority, the first allowed date (keeping the time of
 * day), the rule's first list and its first tag. Empty when it already matches.
 */
export function conformToRule(task: Partial<Task>, rule: QuadrantRule, now = new Date()): Conform {
	const patch: TaskPatch = {}
	const out: Conform = {patch}
	const prio = level(task.priority ?? 0)
	if (rule.priorities?.length && !rule.priorities.includes(prio)) {
		patch.priority = Math.max(...rule.priorities.map(p => level(p))) as Level
	}
	const full = task as Task
	if (rule.dates?.length && !rule.dates.includes(dateBucket(full, now))) {
		const target = DATE_TARGETS.find(b => rule.dates!.includes(b))
		if (target) {
			const day = bucketDay(target, startOfDay(now))
			const s = task.due_date || task.start_date ? getSchedule(full) : null
			if (!day) {
				Object.assign(patch, schedulePatch(null, false))
			} else if (s && !s.allDay) {
				const at = new Date(day)
				at.setHours(s.start.getHours(), s.start.getMinutes(), 0, 0)
				const end = s.end ? new Date(at.getTime() + (s.end.getTime() - s.start.getTime())) : null
				Object.assign(patch, schedulePatch(at, false, end))
			} else {
				Object.assign(patch, schedulePatch(day, true))
			}
		}
	}
	if (rule.lists?.length && (task.project_id === undefined || !rule.lists.includes(task.project_id))) {
		patch.project_id = rule.lists[0]
	}
	if (rule.tags?.length && !task.labels?.some(l => rule.tags!.includes(l.id))) {
		out.labelId = rule.tags[0]
	}
	return out
}

// ---- grouping and sorting inside a quadrant ----

export type MatrixGroup = 'list' | 'date' | 'priority' | 'tag' | 'created' | 'none'
export type MatrixSort = 'date' | 'priority' | 'title' | 'created' | 'modified' | 'tag' | 'custom'

export interface MatrixQuadrantView {
	group: MatrixGroup
	sort: MatrixSort
	/** Reverses the sort; not used for custom order. */
	desc?: boolean
}

export const DEFAULT_VIEW: MatrixQuadrantView = {group: 'list', sort: 'date'}

export const GROUPS: MatrixGroup[] = ['list', 'date', 'priority', 'tag', 'created', 'none']
export const SORTS: MatrixSort[] = ['date', 'priority', 'title', 'created', 'modified', 'tag', 'custom']

/** A quadrant's view, with values a newer app version wrote falling back to the default. */
export function viewOf(views: Partial<Record<number, Partial<MatrixQuadrantView>>>, q: number): MatrixQuadrantView {
	const v = views[q] ?? {}
	return {
		group: GROUPS.includes(v.group as MatrixGroup) ? v.group! : DEFAULT_VIEW.group,
		sort: SORTS.includes(v.sort as MatrixSort) ? v.sort! : DEFAULT_VIEW.sort,
		...(v.desc ? {desc: true} : {}),
	}
}

export type CreatedBucket = 'today' | 'yesterday' | 'thisWeek' | 'earlier'
export const CREATED_BUCKETS: CreatedBucket[] = ['today', 'yesterday', 'thisWeek', 'earlier']

export function createdBucket(task: Task, now = new Date()): CreatedBucket {
	const d = parseDate(task.created)
	if (!d) return 'earlier'
	const today = startOfDay(now)
	if (d >= today) return 'today'
	if (d >= addDays(today, -1)) return 'yesterday'
	if (d >= addDays(today, -6)) return 'thisWeek'
	return 'earlier'
}

/** The label a task is grouped and sorted under: its first tag in label order. */
export function firstTag(task: Task, labelOrder: Map<number, number>): Label | null {
	const tags = [...(task.labels ?? [])].sort((a, b) => (labelOrder.get(a.id) ?? 1e9) - (labelOrder.get(b.id) ?? 1e9))
	return tags[0] ?? null
}

export interface SortContext {
	order?: number[]
	labelOrder?: Map<number, number>
}

function time(v?: string | null) {
	return parseDate(v)?.getTime() ?? 0
}

function dateKey(task: Task) {
	const s = getSchedule(task)
	return s ? s.date.getTime() : Number.MAX_SAFE_INTEGER
}

export function comparator(view: MatrixQuadrantView, ctx: SortContext = {}): (a: Task, b: Task) => number {
	const byDate = (a: Task, b: Task) => dateKey(a) - dateKey(b) || a.id - b.id
	let cmp: (a: Task, b: Task) => number
	switch (view.sort) {
		case 'priority':
			cmp = (a, b) => level(b.priority) - level(a.priority) || byDate(a, b)
			break
		case 'title':
			cmp = (a, b) => a.title.localeCompare(b.title) || a.id - b.id
			break
		case 'created':
			cmp = (a, b) => time(b.created) - time(a.created) || b.id - a.id
			break
		case 'modified':
			cmp = (a, b) => time(b.updated) - time(a.updated) || b.id - a.id
			break
		case 'tag': {
			const labelOrder = ctx.labelOrder ?? new Map()
			const name = (t: Task) => firstTag(t, labelOrder)?.title ?? null
			cmp = (a, b) => {
				const x = name(a)
				const y = name(b)
				if (x === y) return byDate(a, b)
				if (x === null) return 1
				if (y === null) return -1
				return x.localeCompare(y)
			}
			break
		}
		case 'custom': {
			const order = new Map((ctx.order ?? []).map((id, i) => [id, i]))
			// Tasks not placed yet (new ones) go on top, newest first.
			return (a, b) => (order.get(a.id) ?? -1 - a.id) - (order.get(b.id) ?? -1 - b.id)
		}
		default:
			cmp = byDate
	}
	return view.desc ? (a, b) => cmp(b, a) : cmp
}
