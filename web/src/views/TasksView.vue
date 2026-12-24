<script setup lang="ts">
import {computed, nextTick, onBeforeUnmount, onMounted, ref, watch} from 'vue'
import {useRoute, useRouter} from 'vue-router'
import {Archive, ArchiveRestore, ArrowUpDown, ChevronDown, ChevronRight, Columns3, ChartGantt, ChartSpline, List, ListCollapse, Menu, MoreHorizontal, PanelLeft, Pencil, Plus, Printer, Settings2, Share2, SquareCheckBig, Trash2, Check, Tag, Filter, CalendarClock} from 'lucide-vue-next'
import ListSidebar from '@/components/ListSidebar.vue'
import TaskRow from '@/components/TaskRow.vue'
import TaskDetail from '@/components/TaskDetail.vue'
import KanbanBoard from '@/components/KanbanBoard.vue'
import TimelineView from '@/components/TimelineView.vue'
import QuickAdd from '@/components/QuickAdd.vue'
import Popover from '@/components/Popover.vue'
import FilterEditDialog from '@/components/FilterEditDialog.vue'
import ShareDialog from '@/components/ShareDialog.vue'
import TrashList from '@/components/TrashList.vue'
import SummaryView from '@/components/SummaryView.vue'
import BatchPanel from '@/components/BatchPanel.vue'
import {filterIdOf} from '@/lib/filters'
import type {Task} from '@/api/types'
import {parentId, useData, type TaskPatch} from '@/stores/data'
import {prefs} from '@/lib/prefs'
import {t} from '@/lib/i18n'
import {
	addDays, anchorTime, dateKey, dayDiff, fmtDayMonth, fmtLongDate, fmtWeekdayLong, getSchedule, isOverdue, parseDate,
	schedulePatch, startOfDay,
} from '@/lib/dates'
import {splitEmoji} from '@/lib/tasks'
import {
	dateGroups, groupTasks, normalizeGroup, normalizeSort, postponePatch, schedulePatchOf, sectionGroups, sortTasks as sortList,
	type GroupContext, type GroupTitleKey, type ListGroup, type ListSort, type TaskGroup,
} from '@/lib/listGrouping'
import {useBuckets} from '@/lib/useBuckets'
import {toast} from '@/lib/toast'
import {openTaskDrawer, ui, type DropZone} from '@/lib/ui'
import {useShortcuts} from '@/lib/shortcuts'
import {targetTaskId} from '@/lib/taskActions'
import {clamp, startResize} from '@/lib/resize'
import {isMobile} from '@/lib/viewport'

const data = useData()
const route = useRoute()
const router = useRouter()

const SIDEBAR_RANGE = [200, 480] as const
const DETAIL_RANGE = [340, 760] as const

const listKey = computed(() => String(route.params.list ?? 'today'))
const selectedId = computed(() => route.params.taskId ? Number(route.params.taskId) : null)

// Phones show the sidebar as a sheet over the list. It starts closed and
// closes once a list is picked; the desktop preference stays untouched.
const sheetOpen = ref(false)
const sidebarOpen = computed({
	get: () => isMobile.value ? sheetOpen.value : prefs.tasksSidebar,
	set: v => {
		if (isMobile.value) sheetOpen.value = v
		else prefs.tasksSidebar = v
	},
})

function onSheetClick(e: MouseEvent) {
	if ((e.target as HTMLElement).closest('.item')) sheetOpen.value = false
}

type Kind = 'all' | 'today' | 'tomorrow' | 'week' | 'assigned' | 'inbox' | 'summary' | 'project' | 'label' | 'filter'
	| 'completed' | 'wontdo' | 'archived' | 'trash'

/** Smart lists addressed by name in /tasks/:list. */
const NAMED = new Set<Kind>(['all', 'today', 'tomorrow', 'week', 'assigned', 'inbox', 'summary', 'completed', 'wontdo', 'archived', 'trash'])
/** Views of closed tasks, grouped by the day they were closed. */
const CLOSED = new Set<Kind>(['completed', 'wontdo'])
/** Views without a list of open tasks to add to. */
const READ_ONLY = new Set<Kind>(['completed', 'wontdo', 'filter', 'archived', 'trash', 'summary'])

const view = computed(() => {
	const k = listKey.value
	if (NAMED.has(k as Kind)) return {kind: k as Kind, id: 0}
	if (k.startsWith('p')) return {kind: 'project' as Kind, id: Number(k.slice(1))}
	if (k.startsWith('l')) return {kind: 'label' as Kind, id: Number(k.slice(1))}
	if (k.startsWith('f')) return {kind: 'filter' as Kind, id: -Number(k.slice(1))}
	return {kind: 'today' as Kind, id: 0}
})

const project = computed(() => {
	if (view.value.kind === 'project') return data.project(view.value.id)
	if (view.value.kind === 'inbox') return data.project(data.inboxId)
	return undefined
})
const label = computed(() => view.value.kind === 'label' ? data.labels.find(l => l.id === view.value.id) : undefined)
const savedFilter = computed(() => view.value.kind === 'filter' ? data.project(view.value.id) : undefined)

const header = computed(() => {
	switch (view.value.kind) {
		case 'all': return {emoji: null, name: t('all')}
		case 'today': return {emoji: null, name: t('today')}
		case 'tomorrow': return {emoji: null, name: t('tomorrow')}
		case 'week': return {emoji: null, name: t('next7')}
		case 'assigned': return {emoji: null, name: t('assignedToMe')}
		case 'inbox': return {emoji: null, name: t('inbox')}
		case 'summary': return {emoji: null, name: t('summary')}
		case 'completed': return {emoji: null, name: t('completed')}
		case 'wontdo': return {emoji: null, name: t('wontDo')}
		case 'archived': return {emoji: null, name: t('archivedLists')}
		case 'trash': return {emoji: null, name: t('trash')}
		case 'label': return {emoji: null, name: label.value?.title ?? ''}
		case 'filter': return {emoji: null, name: savedFilter.value?.title ?? ''}
		default: return project.value ? splitEmoji(project.value.title) : {emoji: null, name: ''}
	}
})

// ---- saved filter tasks are fetched from the server ----
const filterTaskIds = ref<number[]>([])
watch(savedFilter, async f => {
	filterTaskIds.value = []
	if (f) filterTaskIds.value = (await data.loadSavedFilterTasks(f)).map(t => t.id)
}, {immediate: true})

// ---- layout ----
const layout = computed<'list' | 'kanban' | 'timeline'>({
	get: () => project.value ? prefs.listView[listKey.value] ?? 'list' : 'list',
	set: v => { prefs.listView[listKey.value] = v },
})

// ---- sorting ----
type SortKey = ListSort
const sortKey = computed<SortKey>({
	get: () => normalizeSort(prefs.listSort[listKey.value] ?? 'date'),
	set: v => { prefs.listSort[listKey.value] = v },
})
const sortDesc = computed({
	get: () => !!prefs.listSortDesc[listKey.value],
	set: v => {
		if (v) prefs.listSortDesc[listKey.value] = true
		else delete prefs.listSortDesc[listKey.value]
	},
})

/** Project whose manual order applies to this view, if any. */
const orderProject = computed(() => project.value?.id)

watch(orderProject, id => {
	if (id) data.loadPositions(id)
}, {immediate: true})

function manualPos(task: Task): number {
	return data.positions.get(orderProject.value ?? 0)?.get(task.id) ?? Number.MAX_SAFE_INTEGER
}

function sortTasks(list: Task[]): Task[] {
	return sortList(list, sortKey.value, sortDesc.value, {manualPos})
}

// ---- sections ----
type Section = TaskGroup

// ---- grouping ----
/** The list's Group by setting; undefined keeps its default sections. */
const groupSetting = computed<ListGroup | undefined>({
	get: () => normalizeGroup(prefs.listGroup[listKey.value]),
	set: v => {
		if (v) prefs.listGroup[listKey.value] = v
		else delete prefs.listGroup[listKey.value]
	},
})

const GROUP_TITLES: Record<GroupTitleKey, Parameters<typeof t>[0]> = {
	overdue: 'overdue', today: 'today', tomorrow: 'tomorrow', next7: 'next7', later: 'later', noDate: 'noDate',
	high: 'high', medium: 'medium', low: 'low', none: 'none', noTags: 'listGroupNoTags',
}

function groupContext(): GroupContext {
	const lists = [
		...(data.inboxId ? [{id: data.inboxId, title: t('inbox')}] : []),
		...data.listProjects.filter(p => p.id !== data.inboxId).map(p => ({id: p.id, title: p.title})),
	]
	return {now: new Date(), title: k => t(GROUP_TITLES[k]), lists, labels: data.labels}
}

// Kanban sections of a list, shown as sections in the list layout.
const sectionProject = computed(() => layout.value === 'list' && (view.value.kind === 'project' || view.value.kind === 'inbox') ? project.value : undefined)
const sectionsApi = useBuckets(() => sectionProject.value, () => !!sectionProject.value)
/** Sections tasks can be in: all but the done one, which only holds completed tasks. */
const openBuckets = computed(() => sectionsApi.buckets.value.filter(b => b.id !== sectionsApi.doneBucket.value))
/**
 * Without a Group by setting a list shows its sections once tasks are spread
 * over more than one, so untouched lists (all in To-Do) stay flat as before.
 */
const sectionMode = computed(() => {
	if (!sectionProject.value || archived.value || openBuckets.value.length < 1) return false
	if (groupSetting.value === 'section') return true
	if (groupSetting.value !== undefined || openBuckets.value.length < 2) return false
	const used = new Set(openTasks.value.map(task => sectionsApi.bucketOf(task)))
	return used.size > 1
})

/** The grouping in effect, for the check mark in the menu. */
const effectiveGroup = computed<ListGroup>(() => {
	if (sectionMode.value) return 'section'
	if (groupSetting.value) return groupSetting.value === 'section' ? 'none' : groupSetting.value
	const k = view.value.kind
	if (k === 'today' || k === 'week' || ((k === 'all' || k === 'assigned') && sortKey.value === 'date')) return 'date'
	return 'none'
})

const showCompleted = computed({
	// Completed tasks are hidden unless the list was set to show them.
	get: () => prefs.listShowCompleted[listKey.value] ?? false,
	set: v => { prefs.listShowCompleted[listKey.value] = v },
})

function matches(task: Task): boolean {
	const v = view.value
	switch (v.kind) {
		case 'all': return true
		case 'today': return data.isToday(task)
		case 'tomorrow': return data.isTomorrow(task)
		case 'week': return data.inNext7(task)
		case 'assigned': return data.isAssignedToMe(task)
		case 'inbox': return task.project_id === data.inboxId
		case 'project': return task.project_id === v.id
		case 'label': return !!task.labels?.some(l => l.id === v.id)
		case 'filter': return filterTaskIds.value.includes(task.id)
		default: return false
	}
}

const archived = computed(() => !!project.value?.is_archived)

// Archived lists are not part of the synced open tasks.
const openTasks = computed(() => sortTasks((archived.value ? data.allTasks.filter(task => !task.done) : data.openTasks).filter(matches)))

async function setArchived(value: boolean) {
	pop.value = null
	if (!project.value) return
	await data.setArchived(project.value.id, value)
	if (value) router.push('/tasks/archived')
}

async function deleteArchived(id: number, title: string) {
	if (!confirm(t('deleteListConfirm', {name: title}))) return
	await data.deleteProject(id)
}

const doneTasks = computed(() => {
	const v = view.value
	const now = new Date()
	let list = data.allTasks.filter(task => task.done)
	if (v.kind === 'today') {
		list = list.filter(task => {
			const s = getSchedule(task)
			const d = parseDate(task.done_at)
			return (s && dayDiff(s.date, now) === 0) || (d && dayDiff(d, now) === 0)
		})
	} else if (v.kind === 'tomorrow') {
		list = list.filter(task => {
			const s = getSchedule(task)
			return s && dayDiff(s.date, now) === 1
		})
	} else if (v.kind === 'week') {
		list = list.filter(task => {
			const s = getSchedule(task)
			return s && dayDiff(s.date, now) >= 0 && dayDiff(s.date, now) < 7
		})
	} else if (v.kind === 'completed') {
		list = list.filter(task => !task.wont_do)
	} else if (v.kind === 'wontdo') {
		list = list.filter(task => task.wont_do)
	} else {
		list = list.filter(matches)
	}
	return list.sort((a, b) => (parseDate(b.done_at)?.getTime() ?? 0) - (parseDate(a.done_at)?.getTime() ?? 0))
})

// Pinned tasks come first, in a section of their own.
const sections = computed<Section[]>(() => {
	const base = baseSections.value
	if (CLOSED.has(view.value.kind)) return base
	const pinned = openTasks.value.filter(task => task.is_favorite)
	if (!pinned.length) return base
	const ids = new Set(pinned.map(task => task.id))
	const rest = base
		.map(sec => ({...sec, tasks: sec.tasks.filter(task => !ids.has(task.id))}))
		.filter(sec => sec.tasks.length || sec.key === 'today' || sec.keepEmpty)
	return [{key: 'pinned', title: t('pinned'), tasks: pinned}, ...rest]
})

const baseSections = computed<Section[]>(() => {
	const v = view.value
	const now = new Date()
	if (CLOSED.has(v.kind)) {
		const groups = new Map<string, Section>()
		for (const task of doneTasks.value) {
			const d = parseDate(task.done_at) ?? new Date(0)
			const key = dateKey(d)
			if (!groups.has(key)) {
				const diff = dayDiff(d, now)
				const title = diff === 0 ? t('today') : diff === -1 ? t('yesterday') : fmtLongDate(d)
				groups.set(key, {key, title, tasks: []})
			}
			groups.get(key)!.tasks.push(task)
		}
		return [...groups.values()]
	}
	if (sectionMode.value) return sectionGroups(openTasks.value, openBuckets.value, sectionsApi.bucketOf)
	const g = groupSetting.value
	if (g && g !== 'section') return groupTasks(openTasks.value, g, groupContext())
	if (g === 'section') return [{key: 'all', title: '', tasks: openTasks.value}]
	if (v.kind === 'today' || v.kind === 'week') {
		const overdue = openTasks.value.filter(task => isOverdue(task, now) && dayDiff(anchorTime(getSchedule(task)!), now) < 0)
		const rest = openTasks.value.filter(task => !overdue.includes(task))
		const out: Section[] = []
		if (overdue.length) out.push({key: 'overdue', title: t('overdue'), tasks: overdue})
		if (v.kind === 'today') {
			out.push({key: 'today', title: t('today'), tasks: rest})
		} else {
			// Tasks dated before today that aren't overdue (still running) go under today.
			const dayOf = (task: Task) => Math.max(0, dayDiff(anchorTime(getSchedule(task)!), now))
			for (let i = 0; i < 7; i++) {
				const day = addDays(startOfDay(now), i)
				const tasks = rest.filter(task => dayOf(task) === i)
				const title = i === 0 ? t('today') : i === 1 ? t('tomorrow') : `${fmtWeekdayLong(day)}`
				out.push({key: `d${i}`, title: `${title}${i > 1 ? ', ' + fmtDayMonth(day) : ''}`, tasks})
			}
			// Deadline mode brings in tasks due after the week.
			const later = rest.filter(task => dayOf(task) >= 7)
			if (later.length) out.push({key: 'later', title: t('later'), tasks: later})
		}
		return out.filter(s => s.tasks.length || (v.kind === 'today' && s.key === 'today'))
	}
	// Like TickTick, All and Assigned to Me sorted by date fall into date sections.
	if ((v.kind === 'all' || v.kind === 'assigned') && sortKey.value === 'date') return dateGroups(openTasks.value, {now, title: groupContext().title})
	return [{key: 'all', title: '', tasks: openTasks.value}]
})

// ---- overdue: Postpone ----
const canPostpone = computed(() => !READ_ONLY.has(view.value.kind) && !archived.value)

/** Moves the section's overdue tasks to today, keeping their times, with undo. */
async function postpone(sec: Section) {
	const day = startOfDay(new Date())
	const now = new Date()
	const changes = sec.tasks
		.filter(task => !task.done && isOverdue(task, now))
		.map(task => ({id: task.id, before: schedulePatchOf(task), after: postponePatch(task, day)}))
		.filter(c => c.after !== null)
	if (!changes.length) return
	// One at a time: SQLite rejects concurrent writes.
	for (const c of changes) await data.updateTask(c.id, c.after!)
	toast(t('postponedN', {n: changes.length}), {
		label: t('undo'),
		run: async () => {
			for (const c of changes) await data.updateTask(c.id, c.before)
		},
	}, 8000)
}

// ---- sections in the list layout: drop on a header, add one ----
const dropSection = ref<string | null>(null)

function onSectionOver(e: DragEvent, sec: Section) {
	const id = ui.dragTaskId
	if (sec.bucket === undefined || id === null || data.tasks.get(id)?.project_id !== sectionProject.value?.id) return
	e.preventDefault()
	if (e.dataTransfer) e.dataTransfer.dropEffect = 'move'
	dropSection.value = sec.key
}

async function onSectionDrop(e: DragEvent, sec: Section) {
	dropSection.value = null
	const task = ui.dragTaskId !== null ? data.tasks.get(ui.dragTaskId) : undefined
	if (sec.bucket === undefined || !task) return
	e.preventDefault()
	collapsed.value[sec.key] = false
	if (sectionsApi.bucketOf(task) !== sec.bucket) await sectionsApi.moveToEnd(task, sec.bucket)
}

const addingListSection = ref(false)
const listSectionDraft = ref('')

async function saveListSection() {
	const title = listSectionDraft.value.trim()
	listSectionDraft.value = ''
	addingListSection.value = false
	if (!title) return
	const b = await sectionsApi.addSection(title)
	// Show the sections right away, as TickTick does.
	if (b && groupSetting.value !== 'section') groupSetting.value = 'section'
}

const completedSection = computed(() => CLOSED.has(view.value.kind) ? null : doneTasks.value)

const completedOpen = computed({
	get: () => !prefs.collapsed[`done:${listKey.value}`],
	set: v => {
		prefs.collapsed[`done:${listKey.value}`] = !v
	},
})

watch([view, completedOpen], () => {
	const v = view.value
	if (!completedOpen.value && !CLOSED.has(v.kind)) return
	if (v.kind === 'project') data.loadDoneForProject(v.id)
	else if (v.kind === 'inbox') data.loadDoneForProject(data.inboxId)
	else if (v.kind === 'completed') data.loadClosed('completed')
	else if (v.kind === 'wontdo') data.loadClosed('wontDo')
	else if (v.kind === 'all' || v.kind === 'assigned') data.loadDone()
}, {immediate: true})

const isEmpty = computed(() => openTasks.value.length === 0)

// ---- Show Details ----
const showDetails = computed({
	get: () => !!prefs.listShowDetails[listKey.value],
	set: v => {
		if (v) prefs.listShowDetails[listKey.value] = true
		else delete prefs.listShowDetails[listKey.value]
	},
})

// ---- quick add defaults ----
const quickDefaults = computed<TaskPatch & {project_id?: number}>(() => {
	const v = view.value
	if (v.kind === 'today' || v.kind === 'week') return {...schedulePatch(startOfDay(new Date()), true)}
	if (v.kind === 'tomorrow') return {...schedulePatch(addDays(startOfDay(new Date()), 1), true)}
	if (v.kind === 'project') return {project_id: v.id}
	if (v.kind === 'inbox') return {project_id: data.inboxId}
	return {}
})
const quickLabels = computed(() => label.value ? [label.value.title] : [])
const placeholder = computed(() => READ_ONLY.has(view.value.kind) ? '' : t('addTaskTo', {list: header.value.name}))

// ---- selection ----
// The inline detail pane is hidden on narrow windows; use the drawer there.
// So does the split view shortcut, which hides the pane.
const narrow = () => window.innerWidth <= 1100
const useDrawer = () => narrow() || !prefs.tasksDetail

function select(id: number) {
	if (useDrawer()) {
		openTaskDrawer(id)
		return
	}
	router.push(`/tasks/${listKey.value}/${id}`)
}

// A link to a task (/tasks/today/42) opened on a narrow window.
watch([selectedId, () => prefs.tasksDetail], ([id]) => {
	if (!id || !useDrawer()) return
	openTaskDrawer(id)
	router.replace(`/tasks/${listKey.value}`)
}, {immediate: true})

watch(selectedId, id => { ui.selectedTaskId = id }, {immediate: true})

// ---- multi-select: Ctrl/Cmd-click toggles, Shift-click selects a range ----
const multi = ref<number[]>([])
const multiSet = computed(() => new Set(multi.value))
const anchorId = ref<number | null>(null)
const batchIds = computed(() => multi.value.filter(id => data.tasks.has(id)))
const batching = computed(() => batchIds.value.length >= 2)

/** Task ids in the order they are on screen. */
const visibleIds = computed(() => {
	const out: number[] = []
	for (const s of sections.value) {
		if (s.title && collapsed.value[s.key]) continue
		for (const r of nest(s.tasks)) out.push(r.task.id)
	}
	if (completedSection.value?.length && showCompleted.value && completedOpen.value) out.push(...completedSection.value.map(task => task.id))
	return out
})

function clearMulti() {
	multi.value = []
}

function onRowSelect(id: number, e?: MouseEvent) {
	if (e && (e.ctrlKey || e.metaKey)) {
		const set = new Set(multi.value.length ? multi.value : selectedId.value !== null ? [selectedId.value] : [])
		if (set.has(id)) set.delete(id)
		else set.add(id)
		anchorId.value = id
		if (set.size === 1) {
			multi.value = []
			select([...set][0])
		} else {
			multi.value = [...set]
		}
		return
	}
	if (e?.shiftKey) {
		const from = anchorId.value ?? selectedId.value
		const ids = visibleIds.value
		const a = from !== null ? ids.indexOf(from) : -1
		const b = ids.indexOf(id)
		if (a >= 0 && b >= 0 && a !== b) {
			multi.value = ids.slice(Math.min(a, b), Math.max(a, b) + 1)
			return
		}
	}
	multi.value = []
	anchorId.value = id
	select(id)
}

function isRowSelected(id: number) {
	return batching.value ? multiSet.value.has(id) : id === selectedId.value
}

function onEsc(e: KeyboardEvent) {
	if (e.key !== 'Escape' || !multi.value.length) return
	e.stopPropagation()
	clearMulti()
}

onMounted(() => window.addEventListener('keydown', onEsc, true))
onBeforeUnmount(() => window.removeEventListener('keydown', onEsc, true))
watch(listKey, clearMulti)
onBeforeUnmount(() => { ui.selectedTaskId = null })

/** The task Enter was pressed on: the next task added goes below it. */
const insertAfter = ref<number | null>(null)
watch(listKey, () => { insertAfter.value = null })

async function onCreated(id: number) {
	// Tasks added in Assigned to Me are assigned to you.
	if (view.value.kind === 'assigned' && data.user) data.assign(id, data.user)
	const after = insertAfter.value !== null ? data.tasks.get(insertAfter.value) : undefined
	insertAfter.value = null
	if (selectedId.value) select(id)
	if (!after) return
	// Below the task means beside it: under the same parent, and next in a manual order.
	const p = parentId(after)
	if (p !== undefined) await data.setParent(id, p)
	if (sortKey.value === 'custom' && orderProject.value) await onRowDrop(id, after.id, 'after')
}

// ---- keyboard shortcuts ----
const canAdd = computed(() => !READ_ONLY.has(view.value.kind) && !archived.value)
const listLayout = () => layout.value === 'list'

function toggleAllGroups() {
	const titled = sections.value.filter(sec => sec.title)
	if (!titled.length) return false
	const open = titled.some(sec => collapsed.value[sec.key])
	for (const sec of titled) collapsed.value[sec.key] = !open
}

function toggleAllSubtasks() {
	const listed = new Set(openTasks.value.map(task => task.id))
	const parents = new Set<number>()
	for (const task of openTasks.value) {
		const p = parentId(task)
		if (p !== undefined && listed.has(p)) parents.add(p)
	}
	if (!parents.size) return false
	const expand = [...parents].some(id => prefs.collapsed[`t${id}`])
	for (const id of parents) prefs.collapsed[`t${id}`] = !expand
}

useShortcuts({
	addBelow: {
		when: () => canAdd.value && listLayout() && targetTaskId() !== null,
		run: () => {
			insertAfter.value = targetTaskId()
			ui.focusQuickAdd++
		},
	},
	addSubtask: {
		when: () => targetTaskId() !== null,
		run: () => {
			const id = targetTaskId()!
			if (ui.drawerTaskId !== id && selectedId.value !== id) select(id)
			ui.subtaskAdd = {taskId: id, n: Date.now()}
		},
	},
	toggleGroups: {when: listLayout, run: toggleAllGroups},
	toggleSubtasks: {when: listLayout, run: toggleAllSubtasks},
	listView: {when: () => !!project.value, run: () => { layout.value = 'list' }},
	kanbanView: {when: () => !!project.value, run: () => { layout.value = 'kanban' }},
	timelineView: {when: () => !!project.value, run: () => { layout.value = 'timeline' }},
	splitView: () => { prefs.tasksDetail = !prefs.tasksDetail },
})

const collapsed = ref<Record<string, boolean>>({})

// ---- subtasks nest under their parent when both are listed ----
interface Row {
	task: Task
	depth: number
	childCount: number
}

function nest(list: Task[]): Row[] {
	const ids = new Set(list.map(task => task.id))
	const kids = new Map<number, Task[]>()
	const roots: Task[] = []
	for (const task of list) {
		const p = parentId(task)
		if (p !== undefined && ids.has(p) && p !== task.id) {
			if (!kids.has(p)) kids.set(p, [])
			kids.get(p)!.push(task)
		} else {
			roots.push(task)
		}
	}
	const out: Row[] = []
	const seen = new Set<number>()
	const walk = (task: Task, depth: number) => {
		if (seen.has(task.id)) return
		seen.add(task.id)
		const children = kids.get(task.id) ?? []
		out.push({task, depth, childCount: children.length})
		if (prefs.collapsed[`t${task.id}`]) return
		children.forEach(c => walk(c, depth + 1))
	}
	roots.forEach(task => walk(task, 0))
	return out
}

function toggleChildren(id: number) {
	prefs.collapsed[`t${id}`] = !prefs.collapsed[`t${id}`]
}

// ---- drag and drop between rows ----
const STEP = 65536

function isAncestor(ancestor: number, id: number): boolean {
	for (let cur = data.tasks.get(id), hops = 0; cur && hops < 50; hops++) {
		const p = parentId(cur)
		if (p === undefined) return false
		if (p === ancestor) return true
		cur = data.tasks.get(p)
	}
	return false
}

/** Gives `list` evenly spaced positions in its current order. */
async function renumber(list: Task[]) {
	const pid = orderProject.value
	if (!pid) return
	// One at a time: SQLite rejects concurrent writes.
	for (const [i, task] of list.entries()) {
		if (manualPos(task) !== (i + 1) * STEP) await data.setPosition(pid, task.id, (i + 1) * STEP)
	}
}

async function onRowDrop(dragged: number, target: number, zone: DropZone) {
	const d = data.tasks.get(dragged)
	const tg = data.tasks.get(target)
	if (!d || !tg || dragged === target || isAncestor(dragged, target)) return
	if (zone === 'inside') {
		if (d.project_id !== tg.project_id) await data.updateTask(dragged, {project_id: tg.project_id})
		await data.setParent(dragged, target)
		prefs.collapsed[`t${target}`] = false
		return
	}
	// Dropped beside a task of another section: move it into that section too.
	if (sectionMode.value && sectionsApi.bucketOf(d) !== sectionsApi.bucketOf(tg)) await sectionsApi.moveToEnd(d, sectionsApi.bucketOf(tg))
	const pid = orderProject.value
	if (!pid) return
	const newParent = parentId(tg) ?? null
	if ((parentId(d) ?? null) !== newParent) await data.setParent(dragged, newParent)
	if (sortKey.value !== 'custom') {
		// Dragging turns the order on screen into the manual order.
		await renumber(nest(openTasks.value).map(r => r.task))
		sortKey.value = 'custom'
	}
	let siblings = openTasks.value.filter(task => task.id !== dragged && (parentId(task) ?? null) === newParent)
	const positions = siblings.map(manualPos)
	if (positions.some((p, i) => p === Number.MAX_SAFE_INTEGER || (i > 0 && p <= positions[i - 1]))) {
		await renumber(siblings)
		siblings = openTasks.value.filter(task => task.id !== dragged && (parentId(task) ?? null) === newParent)
	}
	const idx = siblings.findIndex(task => task.id === target)
	if (idx < 0) return
	const at = manualPos(siblings[idx])
	let pos: number
	if (zone === 'before') {
		pos = idx > 0 ? (manualPos(siblings[idx - 1]) + at) / 2 : at / 2
	} else {
		pos = idx < siblings.length - 1 ? (at + manualPos(siblings[idx + 1])) / 2 : at + STEP
	}
	await data.setPosition(pid, dragged, pos)
}

// ---- header menus ----
const sortEl = ref<HTMLElement | null>(null)
const moreEl = ref<HTMLElement | null>(null)
const pop = ref<'sort' | 'more' | null>(null)

const editingFilter = ref(false)
const sharing = ref(false)

// Lists other people can see get a highlighted Share entry.
watch(() => view.value.kind === 'project' ? view.value.id : null, id => {
	if (id) data.loadMembers(id)
}, {immediate: true})
const shared = computed(() => view.value.kind === 'project' && data.isShared(view.value.id))

const kanbanEl = ref<InstanceType<typeof KanbanBoard> | null>(null)

function addSection() {
	pop.value = null
	if (layout.value === 'kanban') kanbanEl.value?.startAddSection()
	else addingListSection.value = true
}
const canAddSection = computed(() => !archived.value && (layout.value === 'kanban' || (layout.value === 'list' && !!sectionsApi.view.value)))

async function deleteFilter() {
	pop.value = null
	const f = savedFilter.value
	if (!f || !confirm(t('deleteFilterConfirm', {name: f.title}))) return
	await data.deleteFilter(filterIdOf(f.id))
	router.push('/tasks/today')
}

// ---- inline title editing ----
// The list's name in the header is its raw title, emoji included: the
// leading emoji is the list's icon everywhere, so editing it here changes
// the icon in the sidebar too.
const titleEditable = computed(() => view.value.kind === 'project' && !!project.value && !archived.value)
const titleEditing = ref(false)
const titleDraft = ref('')
const titleInput = ref<HTMLInputElement | null>(null)

async function startTitleEdit() {
	if (!titleEditable.value || !project.value) return
	titleDraft.value = project.value.title
	titleEditing.value = true
	await nextTick()
	titleInput.value?.focus()
}

function saveTitle() {
	if (!titleEditing.value) return
	titleEditing.value = false
	const p = project.value
	const {emoji, name} = splitEmoji(titleDraft.value.trim())
	if (!p || !name.trim()) return
	const title = emoji && name !== titleDraft.value.trim() ? `${emoji} ${name.trim()}` : name.trim()
	if (title !== p.title) data.updateProject(p.id, {title})
}

function cancelTitleEdit() {
	titleEditing.value = false
}

watch(() => project.value?.id, cancelTitleEdit)

function printList() {
	// Let the menu close before the print dialog freezes the page.
	nextTick(() => window.print())
}

const sorts: {key: SortKey, label: Parameters<typeof t>[0]}[] = [
	{key: 'date', label: 'sortDate'},
	{key: 'priority', label: 'sortPriority'},
	{key: 'title', label: 'sortTitle'},
	{key: 'created', label: 'sortCreated'},
	{key: 'modified', label: 'listSortModified'},
	{key: 'tag', label: 'listSortTag'},
	{key: 'custom', label: 'sortCustom'},
]

const groups = computed(() => {
	const all: {key: ListGroup, label: Parameters<typeof t>[0]}[] = [
		{key: 'none', label: 'listGroupNone'},
		{key: 'list', label: 'listGroupList'},
		{key: 'date', label: 'listGroupDate'},
		{key: 'priority', label: 'listGroupPriority'},
		{key: 'tag', label: 'listGroupTag'},
		{key: 'section', label: 'listGroupSection'},
	]
	return all.filter(g => g.key !== 'section' || !!sectionProject.value)
})

function setGroup(g: ListGroup) {
	groupSetting.value = g
	pop.value = null
}
</script>

<template>
	<div class="tasks-view">
		<template v-if="isMobile">
			<template v-if="sheetOpen">
				<div class="sheet-backdrop" @click="sheetOpen = false" />
				<ListSidebar class="sheet" @click="onSheetClick" />
			</template>
		</template>
		<template v-else-if="prefs.tasksSidebar">
			<ListSidebar :style="{width: clamp(prefs.sidebarWidth, SIDEBAR_RANGE) + 'px'}" />
			<div class="resizer" @pointerdown="startResize($event, 'sidebarWidth', SIDEBAR_RANGE, 1)" />
		</template>

		<section class="list-pane">
			<header class="head">
				<button class="icon-btn" @click="sidebarOpen = !sidebarOpen"><PanelLeft :size="19" /></button>
				<input
					v-if="titleEditing"
					ref="titleInput"
					v-model="titleDraft"
					class="title-input"
					:size="Math.max(titleDraft.length, 4)"
					@keydown.enter.prevent="($event.target as HTMLInputElement).blur()"
					@keydown.esc.stop="cancelTitleEdit"
					@blur="saveTitle"
				>
				<h1 v-else :class="{editable: titleEditable}" @click="startTitleEdit">
					<Tag v-if="view.kind === 'label'" :size="19" class="h-ic" />
					<Filter v-else-if="view.kind === 'filter'" :size="19" class="h-ic" />
					<span v-else-if="header.emoji" class="h-emoji">{{ header.emoji }}</span>
					{{ header.name }}
				</h1>
				<div class="spacer" />
				<button v-if="layout === 'list' && (!READ_ONLY.has(view.kind) || view.kind === 'filter')" ref="sortEl" class="icon-btn" :title="t('sortBy')" @click="pop = 'sort'"><ArrowUpDown :size="18" /></button>
				<button v-if="view.kind !== 'archived' && view.kind !== 'trash' && view.kind !== 'summary'" ref="moreEl" class="icon-btn" @click="pop = 'more'"><MoreHorizontal :size="18" /></button>
			</header>

			<KanbanBoard
				v-if="layout === 'kanban' && project"
				ref="kanbanEl"
				class="kanban"
				:project="project"
				:selected-id="selectedId"
				:show-completed="showCompleted"
				@select="select"
			/>
			<TimelineView
				v-else-if="layout === 'timeline' && project"
				class="timeline"
				:project="project"
				:selected-id="selectedId"
				:show-completed="showCompleted"
				@select="select"
			/>
			<div v-else class="content">
				<QuickAdd
					v-if="!READ_ONLY.has(view.kind) && !archived"
					:key="listKey"
					class="qa"
					:placeholder="placeholder"
					:defaults="quickDefaults"
					:default-labels="quickLabels"
					@created="onCreated"
				/>

				<div v-if="archived" class="archived-banner">
					<Archive :size="15" /> {{ t('listArchived') }}
					<button class="btn" @click="setArchived(false)"><ArchiveRestore :size="15" /> {{ t('unarchive') }}</button>
				</div>
				<TrashList v-if="view.kind === 'trash'" />
				<SummaryView v-else-if="view.kind === 'summary'" @select="select" />
				<div v-else-if="view.kind === 'archived'" class="archived-lists">
					<div v-for="p in data.archivedProjects" :key="p.id" class="archived-row" @click="router.push(`/tasks/p${p.id}`)">
						<span v-if="splitEmoji(p.title).emoji">{{ splitEmoji(p.title).emoji }}</span>
						<Menu v-else :size="17" class="muted" />
						<span class="a-name">{{ splitEmoji(p.title).name }}</span>
						<button class="icon-btn" :title="t('unarchive')" @click.stop="data.setArchived(p.id, false)"><ArchiveRestore :size="16" /></button>
						<button class="icon-btn" :title="t('delete')" @click.stop="deleteArchived(p.id, p.title)"><Trash2 :size="16" /></button>
					</div>
					<div v-if="!data.archivedProjects.length" class="empty-state">{{ t('noArchivedLists') }}</div>
				</div>
				<div v-else class="sections">
					<template v-for="s in sections" :key="s.key">
						<div
							v-if="s.title"
							class="sec-head"
							:class="{'drop-target': dropSection === s.key}"
							@click="collapsed[s.key] = !collapsed[s.key]"
							@dragover="onSectionOver($event, s)"
							@dragleave="dropSection === s.key && (dropSection = null)"
							@drop="onSectionDrop($event, s)"
						>
							<component :is="collapsed[s.key] ? ChevronRight : ChevronDown" :size="14" />
							<span :class="{overdue: s.key === 'overdue'}">{{ s.title }}</span>
							<span class="sec-count">{{ s.tasks.length }}</span>
							<button
								v-if="s.key === 'overdue' && canPostpone"
								class="postpone"
								:title="t('postponeHint')"
								@click.stop="postpone(s)"
							><CalendarClock :size="14" /> {{ t('postpone') }}</button>
						</div>
						<template v-if="!collapsed[s.key]">
							<TaskRow
								v-for="r in nest(s.tasks)"
								:key="r.task.id"
								:task="r.task"
								:depth="r.depth"
								:child-count="r.childCount"
								:expanded="!prefs.collapsed[`t${r.task.id}`]"
								:selected="isRowSelected(r.task.id)"
								:show-list="view.kind !== 'project' && view.kind !== 'inbox'"
								:details="showDetails"
								droppable
								:reorderable="!!orderProject"
								@select="onRowSelect"
								@toggle="toggleChildren"
								@drop="onRowDrop"
							/>
						</template>
					</template>

					<div v-if="addingListSection" class="sec-add">
						<input
							v-model="listSectionDraft"
							v-focus
							class="input"
							:placeholder="t('sectionName')"
							@keydown.enter.prevent="saveListSection"
							@keydown.esc.stop="addingListSection = false; listSectionDraft = ''"
							@blur="saveListSection"
						>
					</div>

					<div v-if="view.kind === 'wontdo' && !doneTasks.length" class="empty-state">
						<div class="sub">{{ t('noWontDoTasks') }}</div>
					</div>
					<div v-else-if="view.kind === 'assigned' && isEmpty && !(showCompleted && completedSection?.length)" class="empty-state">
						<div class="sub">{{ t('noAssignedTasks') }}</div>
					</div>
					<div v-else-if="isEmpty && !CLOSED.has(view.kind) && !archived && !(showCompleted && completedSection?.length)" class="empty-state">
						<svg width="150" height="120" viewBox="0 0 150 120" fill="none">
							<path d="M30 70c-6-26 18-48 44-46 30 2 50 18 48 42-2 26-30 40-58 36-18-3-30-14-34-32z" fill="var(--bg-hover)" />
							<path d="M58 66l12 12 26-28" stroke="var(--accent)" stroke-width="7" stroke-linecap="round" stroke-linejoin="round" />
							<circle cx="104" cy="30" r="4" fill="var(--accent)" />
							<circle cx="40" cy="44" r="2.5" fill="var(--text-3)" />
							<circle cx="116" cy="82" r="2.5" fill="var(--text-3)" />
						</svg>
						<div>{{ t('allDoneTitle') }}</div>
						<div class="sub">{{ t('allDoneSub') }}</div>
					</div>

					<template v-if="completedSection && completedSection.length && showCompleted">
						<div class="sec-head" @click="completedOpen = !completedOpen">
							<component :is="completedOpen ? ChevronDown : ChevronRight" :size="14" />
							<span>{{ t('completed') }}</span>
							<span class="sec-count">{{ completedSection.length }}</span>
						</div>
						<template v-if="completedOpen">
							<TaskRow
								v-for="task in completedSection"
								:key="task.id"
								:task="task"
								:selected="isRowSelected(task.id)"
								:show-list="view.kind !== 'project' && view.kind !== 'inbox'"
								:details="showDetails"
								@select="onRowSelect"
							/>
						</template>
					</template>
				</div>
				<BatchPanel
					v-if="batching && layout === 'list'"
					class="batch-float"
					:class="{'with-pane': prefs.tasksDetail}"
					:ids="batchIds"
					bar
					@clear="clearMulti"
				/>
			</div>
		</section>

		<template v-if="(layout === 'list' || selectedId) && prefs.tasksDetail">
		<div class="resizer detail-resizer" @pointerdown="startResize($event, 'detailWidth', DETAIL_RANGE, -1)" />
		<section class="detail-pane" :style="{width: clamp(prefs.detailWidth, DETAIL_RANGE) + 'px'}">
			<BatchPanel v-if="batching && layout === 'list'" :ids="batchIds" @clear="clearMulti" />
			<TaskDetail v-else-if="selectedId && data.tasks.has(selectedId)" :key="selectedId" :task-id="selectedId" @deleted="router.push(`/tasks/${listKey}`)" @open="select" />
			<div v-else class="empty-state detail-empty">
				<svg width="200" height="150" viewBox="0 0 200 150" fill="none" stroke="var(--text-4)" stroke-width="2">
					<rect x="40" y="40" width="90" height="70" rx="6" transform="rotate(-12 85 75)" />
					<path d="M62 62l8 8 16-16" stroke="var(--text-3)" />
					<rect x="100" y="60" width="70" height="80" rx="6" />
					<path d="M112 80h44M112 94h44M112 108h30" />
					<circle cx="60" cy="125" r="12" />
				</svg>
				<div class="sub">{{ t('noTaskSelected') }}</div>
			</div>
		</section>
		</template>

		<Popover v-if="pop === 'sort'" :anchor="sortEl" placement="bottom-end" @close="pop = null">
			<div class="menu">
				<template v-if="!CLOSED.has(view.kind)">
					<div class="menu-label">{{ t('groupBy') }}</div>
					<button v-for="g in groups" :key="g.key" class="menu-item" @click="setGroup(g.key)">
						<Check :size="15" :style="{visibility: effectiveGroup === g.key ? 'visible' : 'hidden'}" /> {{ t(g.label) }}
					</button>
					<div class="menu-sep" />
				</template>
				<div class="menu-label">{{ t('sortBy') }}</div>
				<button v-for="s in sorts" :key="s.key" class="menu-item" @click="sortKey = s.key; pop = null">
					<Check :size="15" :style="{visibility: sortKey === s.key ? 'visible' : 'hidden'}" /> {{ t(s.label) }}
				</button>
				<div class="menu-sep" />
				<button class="menu-item" :disabled="sortKey === 'custom'" @click="sortDesc = !sortDesc; pop = null">
					<Check :size="15" :style="{visibility: sortDesc && sortKey !== 'custom' ? 'visible' : 'hidden'}" /> {{ t('listSortReverse') }}
				</button>
			</div>
		</Popover>
		<Popover v-if="pop === 'more'" :anchor="moreEl" placement="bottom-end" @close="pop = null">
			<div class="menu">
				<template v-if="project">
					<div class="menu-label">{{ t('view') }}</div>
					<div class="view-switch">
						<button :class="{on: layout === 'list'}" :title="t('viewList')" @click="layout = 'list'; pop = null"><List :size="18" /></button>
						<button :class="{on: layout === 'kanban'}" :title="t('viewKanban')" @click="layout = 'kanban'; pop = null"><Columns3 :size="18" /></button>
						<button :class="{on: layout === 'timeline'}" :title="t('viewTimeline')" @click="layout = 'timeline'; pop = null"><ChartGantt :size="18" /></button>
					</div>
					<div class="menu-sep" />
				</template>
				<button class="menu-item" @click="showCompleted = !showCompleted; pop = null">
					<SquareCheckBig :size="15" /> {{ showCompleted ? t('hideCompleted') : t('showCompleted') }}
				</button>
				<button class="menu-item" :disabled="layout !== 'list'" @click="showDetails = !showDetails; pop = null">
					<ListCollapse :size="15" /> {{ showDetails ? t('hideDetails') : t('showDetails') }}
				</button>
				<button class="menu-item" disabled :title="t('comingSoon')"><Settings2 :size="15" /> {{ t('viewOptions') }}</button>
				<template v-if="view.kind === 'project' && project">
					<div class="menu-sep" />
					<button
						class="menu-item"
						:disabled="!canAddSection"
						@click="addSection"
					><Plus :size="15" /> {{ t('addSection') }}</button>
					<button v-if="!archived" class="menu-item" :class="{accent: shared}" @click="sharing = true; pop = null"><Share2 :size="15" /> {{ t('share') }}</button>
					<button class="menu-item" disabled :title="t('comingSoon')"><ChartSpline :size="15" /> {{ t('listActivities') }}</button>
					<button class="menu-item" @click="pop = null; printList()"><Printer :size="15" /> {{ t('print') }}</button>
				</template>
				<template v-if="view.kind === 'filter' && savedFilter">
					<div class="menu-sep" />
					<button class="menu-item" @click="editingFilter = true; pop = null"><Pencil :size="15" /> {{ t('editFilter') }}</button>
					<button class="menu-item danger" @click="deleteFilter"><Trash2 :size="15" /> {{ t('delete') }}</button>
				</template>
			</div>
		</Popover>
		<ShareDialog v-if="sharing && project" :project="project" @close="sharing = false" />
		<FilterEditDialog v-if="editingFilter && savedFilter" :filter="savedFilter" @close="editingFilter = false" />
	</div>
</template>

<style scoped>
.tasks-view {
	display: flex;
	height: 100%;
}

.list-pane {
	flex: 1;
	min-width: 360px;
	display: flex;
	flex-direction: column;
	border-right: 1px solid var(--border);
}

.head {
	display: flex;
	align-items: center;
	gap: 8px;
	height: 64px;
	padding: 0 20px 0 14px;
	flex-shrink: 0;
}

h1 {
	display: flex;
	align-items: center;
	gap: 8px;
	margin: 0;
	font-size: 22px;
	font-weight: 700;
	white-space: nowrap;
	overflow: hidden;
	text-overflow: ellipsis;
}

/* h1 and the input share padding and border width so the text doesn't move
   when one replaces the other. */
h1.editable,
.title-input {
	min-width: 0;
	padding: 2px 8px;
	border: 1.5px solid transparent;
	border-radius: 8px;
}

h1.editable {
	cursor: text;
}

h1.editable:hover {
	background: var(--bg-hover);
}

.title-input {
	max-width: 100%;
	height: auto;
	font: inherit;
	font-size: 22px;
	font-weight: 700;
	color: var(--text);
	background: transparent;
	border-color: var(--accent);
	outline: none;
}

.h-ic {
	color: var(--text-2);
}

.h-emoji {
	font-size: 20px;
}

.spacer {
	flex: 1;
}

.content {
	flex: 1;
	overflow: auto;
	padding: 0 20px 40px;
}

.qa {
	margin-bottom: 12px;
}

.archived-banner {
	display: flex;
	align-items: center;
	gap: 8px;
	margin-bottom: 10px;
	padding: 8px 12px;
	border-radius: 8px;
	font-size: 13px;
	color: var(--text-2);
	background: var(--bg-hover);
}

.archived-banner .btn {
	margin-left: auto;
	height: 28px;
}

.archived-row {
	display: flex;
	align-items: center;
	gap: 12px;
	height: 44px;
	padding: 0 8px 0 16px;
	border-radius: 6px;
	border-bottom: 1px solid var(--border);
}

.archived-row:hover {
	background: var(--bg-hover);
}

.a-name {
	flex: 1;
	font-size: 15px;
}

.kanban,
.timeline {
	flex: 1;
	min-height: 0;
}

.view-switch {
	display: flex;
	gap: 4px;
	padding: 2px 6px 6px;
}

.view-switch button {
	display: flex;
	align-items: center;
	justify-content: center;
	width: 40px;
	height: 30px;
	border-radius: 6px;
	color: var(--text-3);
}

.view-switch button:hover {
	background: var(--bg-hover);
}

.view-switch button.on {
	color: var(--accent);
	background: color-mix(in srgb, var(--accent) 14%, transparent);
}

.sections {
	min-height: calc(100% - 60px);
}

.sec-head {
	display: flex;
	align-items: center;
	gap: 6px;
	height: 38px;
	padding: 0 4px;
	margin-top: 6px;
	font-size: 13px;
	font-weight: 600;
	color: var(--text-2);
	cursor: pointer;
	user-select: none;
}

.sec-head .overdue {
	color: var(--danger);
}

.sec-count {
	color: var(--text-3);
	font-weight: 400;
}

.sec-head.drop-target {
	border-radius: 6px;
	box-shadow: inset 0 0 0 2px var(--accent);
}

.postpone {
	display: inline-flex;
	align-items: center;
	gap: 4px;
	margin-left: auto;
	padding: 3px 8px;
	border-radius: 6px;
	font-size: 12.5px;
	font-weight: 500;
	color: var(--accent);
}

.postpone:hover {
	background: var(--bg-hover);
}

.sec-add {
	padding: 8px 4px;
}

.sec-add .input {
	width: 100%;
}

.content {
	position: relative;
}

.batch-float {
	position: sticky;
	bottom: 12px;
	z-index: 5;
	margin-top: 12px;
}

@media (min-width: 1101px) {
	.batch-float.with-pane {
		display: none;
	}
}

.empty-state {
	height: 60vh;
}

.detail-pane {
	flex: none;
	position: relative;
}

.detail-empty {
	height: 100%;
	padding: 40px;
}

@media (max-width: 1100px) {
	.detail-resizer {
		display: none;
	}

	.detail-pane {
		display: none;
	}
}

.sheet-backdrop {
	position: absolute;
	inset: 0;
	z-index: 20;
	background: rgba(0, 0, 0, 0.4);
	animation: fade 0.18s ease-out;
}

.tasks-view .sheet {
	position: absolute;
	top: 0;
	bottom: 0;
	left: 0;
	z-index: 21;
	width: min(300px, 85vw);
	background: var(--bg-elev);
	box-shadow: var(--shadow);
	animation: slide-in 0.18s ease-out;
}

@keyframes fade {
	from {
		opacity: 0;
	}
}

@keyframes slide-in {
	from {
		transform: translateX(-100%);
	}
}

@media (max-width: 767px) {
	.tasks-view {
		position: relative;
	}

	.list-pane {
		min-width: 0;
		border-right: 0;
	}

	.head {
		height: 56px;
		padding: 0 8px 0 6px;
		gap: 4px;
	}

	h1 {
		font-size: 20px;
	}

	.content {
		padding: 0 10px 24px;
	}

	.empty-state {
		height: 50vh;
	}
}
</style>
