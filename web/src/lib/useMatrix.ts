// The Eisenhower matrix as the views use it: which tasks each quadrant shows,
// grouped and sorted by its settings, and what dropping or adding a task in
// a quadrant changes. Shared by MatrixView and MatrixQuadrantView.

import type {Task} from '@/api/types'
import {useData, type TaskPatch} from '@/stores/data'
import {prefs} from './prefs'
import {t} from './i18n'
import {toast} from './toast'
import {level, priorityName, splitEmoji} from './tasks'
import {
	comparator, conformToRule, createdBucket, CREATED_BUCKETS, DATE_BUCKETS, dateBucket, firstTag, matchesRule,
	QUADRANTS, ruleOf, viewOf, type MatrixQuadrantView, type Quadrant, type QuadrantRule,
} from './matrix'
import {parseDate} from './dates'

export interface MatrixTaskGroup {
	key: string
	title: string
	emoji?: string | null
	tasks: Task[]
}

export function useMatrix() {
	const data = useData()

	function quadrant(id: number): Quadrant | undefined {
		return QUADRANTS.find(q => q.id === id)
	}

	function rule(id: number): QuadrantRule {
		return ruleOf(prefs.matrixRules, id)
	}

	function title(id: number): string {
		const name = prefs.matrixRules[id]?.name?.trim()
		if (name) return name
		const q = quadrant(id)
		return q ? t(q.title) : ''
	}

	function view(id: number): MatrixQuadrantView {
		return viewOf(prefs.matrixView, id)
	}

	function setView(id: number, patch: Partial<MatrixQuadrantView>) {
		const next = {...view(id), ...patch}
		if (!next.desc) delete next.desc
		prefs.matrixView = {...prefs.matrixView, [id]: next}
	}

	function resetView(id: number) {
		const {[id]: _v, ...views} = prefs.matrixView
		const {[id]: _o, ...orders} = prefs.matrixOrder
		prefs.matrixView = views
		prefs.matrixOrder = orders
	}

	function isDefaultView(id: number) {
		const v = view(id)
		return v.group === 'list' && v.sort === 'date' && !v.desc && !prefs.matrixOrder[id]
	}

	function isRecentDone(task: Task) {
		const d = parseDate(task.done_at)
		return !!d && Date.now() - d.getTime() < 7 * 86400_000
	}

	/** The tasks of a quadrant, unsorted. */
	function tasksOf(id: number, showDone = prefs.matrixShowDone): Task[] {
		const r = rule(id)
		const scope = prefs.matrixLists
		const now = new Date()
		return data.allTasks.filter(task =>
			(!task.done || (showDone && isRecentDone(task)))
			&& data.projectMap.has(task.project_id)
			&& (!scope.length || scope.includes(task.project_id))
			&& matchesRule(task, r, now))
	}

	function listLabel(task: Task) {
		const p = data.project(task.project_id)
		if (!p) return null
		if (p.id === data.inboxId) return {emoji: null, name: t('inbox')}
		return splitEmoji(p.title)
	}

	/** A quadrant's tasks in groups; one untitled group when it isn't grouped. */
	function groups(id: number, showDone = prefs.matrixShowDone): MatrixTaskGroup[] {
		const v = view(id)
		const now = new Date()
		const labelOrder = new Map(data.labels.map((l, i) => [l.id, i]))
		const map = new Map<string, MatrixTaskGroup>()
		const add = (key: string, make: () => Omit<MatrixTaskGroup, 'key' | 'tasks'>, task: Task) => {
			if (!map.has(key)) map.set(key, {key, ...make(), tasks: []})
			map.get(key)!.tasks.push(task)
		}
		for (const task of tasksOf(id, showDone)) {
			switch (v.group) {
				case 'priority': {
					const p = level(task.priority)
					add(`p${p}`, () => ({title: priorityName(p)}), task)
					break
				}
				case 'list': {
					const l = listLabel(task)
					add(`l${task.project_id}`, () => ({title: l?.name ?? '', emoji: l?.emoji}), task)
					break
				}
				case 'date': {
					const b = dateBucket(task, now)
					add(`d${b}`, () => ({title: t(b)}), task)
					break
				}
				case 'tag': {
					const tag = firstTag(task, labelOrder)
					add(tag ? `t${tag.id}` : 'tnone', () => ({title: tag?.title ?? t('matrixNoTags')}), task)
					break
				}
				case 'created': {
					const b = createdBucket(task, now)
					add(`c${b}`, () => ({title: t(b === 'earlier' ? 'matrixEarlier' : b)}), task)
					break
				}
				default:
					add('all', () => ({title: ''}), task)
			}
		}
		const projectIndex = new Map(data.realProjects.map((p, i) => [p.id, i]))
		const rank = (g: MatrixTaskGroup): number => {
			const k = g.key.slice(1)
			switch (v.group) {
				case 'priority': return -Number(k)
				case 'list': return projectIndex.get(Number(k)) ?? 0
				case 'date': return DATE_BUCKETS.indexOf(k as never)
				case 'tag': return k === 'none' ? Number.MAX_SAFE_INTEGER : labelOrder.get(Number(k)) ?? 0
				case 'created': return CREATED_BUCKETS.indexOf(k as never)
				default: return 0
			}
		}
		const cmp = comparator(v, {order: prefs.matrixOrder[id], labelOrder})
		return [...map.values()]
			.sort((a, b) => rank(a) - rank(b))
			.map(g => ({...g, tasks: g.tasks.sort((a, b) => Number(a.done) - Number(b.done) || cmp(a, b))}))
	}

	/** A quadrant's tasks in one sorted list, ignoring its grouping (the phone's compact cards). */
	function sorted(id: number, showDone = prefs.matrixShowDone): Task[] {
		const labelOrder = new Map(data.labels.map((l, i) => [l.id, i]))
		const cmp = comparator(view(id), {order: prefs.matrixOrder[id], labelOrder})
		return tasksOf(id, showDone).sort((a, b) => Number(a.done) - Number(b.done) || cmp(a, b))
	}

	/** Changes a task so it meets a quadrant's rule; returns whether anything changed. */
	async function moveInto(id: number, taskId: number): Promise<boolean> {
		const task = data.tasks.get(taskId)
		if (!task) return false
		const r = rule(id)
		const {patch, labelId} = conformToRule(task, r)
		const changed = Object.keys(patch).length > 0 || labelId !== undefined
		if (Object.keys(patch).length) await data.updateTask(taskId, patch)
		const label = labelId !== undefined ? data.labels.find(l => l.id === labelId) : undefined
		if (label) await data.addLabel(taskId, label)
		const after = data.tasks.get(taskId)
		if (after && !matchesRule(after, r)) toast(t('matrixDropMismatch', {name: title(id)}))
		return changed
	}

	/** Fields a task added in a quadrant starts with. */
	function newTaskDefaults(id: number): {patch: TaskPatch, labelTitle?: string} {
		const base: Partial<Task> = {priority: 0}
		const scope = prefs.matrixLists
		if (scope.length === 1) base.project_id = scope[0]
		const {patch, labelId} = conformToRule(base, rule(id))
		if (base.project_id && !patch.project_id) patch.project_id = base.project_id
		const labelTitle = labelId !== undefined ? data.labels.find(l => l.id === labelId)?.title : undefined
		return {patch, labelTitle}
	}

	return {quadrant, rule, title, view, setView, resetView, isDefaultView, tasksOf, groups, sorted, listLabel, moveInto, newTaskDefaults}
}
