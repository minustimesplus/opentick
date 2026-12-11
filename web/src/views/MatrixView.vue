<script setup lang="ts">
import {computed, ref} from 'vue'
import {useRouter} from 'vue-router'
import {AlignLeft, ChevronDown, ChevronRight, MoreHorizontal, Plus, Eye, EyeOff, Check, Layers, ArrowUpDown, RotateCcw, Pencil, Maximize2, ArrowDownUp} from 'lucide-vue-next'
import TaskCheckbox from '@/components/TaskCheckbox.vue'
import Popover from '@/components/Popover.vue'
import TaskCreatePopup from '@/components/TaskCreatePopup.vue'
import MatrixRuleDialog from '@/components/MatrixRuleDialog.vue'
import type {Task} from '@/api/types'
import {useData, type TaskPatch} from '@/stores/data'
import {isOverdue, scheduleLabel, getSchedule, taskDateLabel} from '@/lib/dates'
import {labelColor} from '@/lib/tasks'
import {t, type MessageKey} from '@/lib/i18n'
import {openTaskDrawer, openTaskMenu, ui} from '@/lib/ui'
import {prefs} from '@/lib/prefs'
import {isMobile} from '@/lib/viewport'
import {QUADRANTS, type MatrixGroup, type MatrixSort, type Quadrant} from '@/lib/matrix'
import {useMatrix} from '@/lib/useMatrix'
import {startTouchDrag, touchDrag} from '@/lib/touchDrag'

const data = useData()
const router = useRouter()
const m = useMatrix()

const showDone = computed({
	get: () => prefs.matrixShowDone,
	set: v => { prefs.matrixShowDone = v },
})
const listFilter = computed<number[]>({
	get: () => prefs.matrixLists,
	set: v => { prefs.matrixLists = v },
})

interface GroupOption {key: MatrixGroup, label: MessageKey}
interface SortOption {key: MatrixSort, label: MessageKey}

const groupOptions: GroupOption[] = [
	{key: 'list', label: 'groupList'},
	{key: 'date', label: 'date'},
	{key: 'priority', label: 'priority'},
	{key: 'tag', label: 'matrixGroupTag'},
	{key: 'created', label: 'matrixGroupCreated'},
	{key: 'none', label: 'none'},
]
const sortOptions: SortOption[] = [
	{key: 'date', label: 'sortDate'},
	{key: 'priority', label: 'sortPriority'},
	{key: 'title', label: 'sortTitle'},
	{key: 'created', label: 'sortCreated'},
	{key: 'modified', label: 'matrixSortModified'},
	{key: 'tag', label: 'matrixSortTag'},
	{key: 'custom', label: 'sortCustom'},
]

const groupsByQuadrant = computed(() => new Map<number, ReturnType<typeof m.groups>>(QUADRANTS.map(q => [q.id, m.groups(q.id)])))

const collapsed = ref<Record<string, boolean>>({})

// Phones show TickTick's compact 2x2 cards: no group headers, title and date only.
const sortedByQuadrant = computed(() => new Map<number, Task[]>(isMobile.value ? QUADRANTS.map(q => [q.id, m.sorted(q.id)]) : []))

function flat(qid: number): Task[] {
	return isMobile.value ? sortedByQuadrant.value.get(qid) ?? [] : (groupsByQuadrant.value.get(qid) ?? []).flatMap(g => g.tasks)
}

function rowDate(task: Task) {
	if (!isMobile.value) return taskDateLabel(task)
	return scheduleLabel(getSchedule(task))
}

function hasDescription(task: Task) {
	return !!task.description && task.description.replace(/<[^>]*>/g, '').trim() !== ''
}

// ---- drag & drop on desktop: into another quadrant applies its rules, within one reorders ----
const dropQ = ref<number | null>(null)
const dragId = ref<number | null>(null)
const dropAt = ref<{q: number, id: number, after: boolean} | null>(null)

function onDragStart(e: DragEvent, task: Task) {
	dragId.value = task.id
	e.dataTransfer?.setData('application/x-task-id', String(task.id))
	if (e.dataTransfer) e.dataTransfer.effectAllowed = 'move'
}

function onDragEnd() {
	dragId.value = null
	dropAt.value = null
	dropQ.value = null
}

function onDragOver(e: DragEvent, q: Quadrant) {
	if (!e.dataTransfer?.types.includes('application/x-task-id')) return
	e.preventDefault()
	dropQ.value = q.id
	const row = (e.target as HTMLElement).closest?.('.m-row[data-id]') as HTMLElement | null
	const id = Number(row?.dataset.id)
	if (!row || !id || id === dragId.value) {
		if (!row) dropAt.value = null
		return
	}
	const r = row.getBoundingClientRect()
	dropAt.value = {q: q.id, id, after: e.clientY > r.top + r.height / 2}
}

function onDragLeave(e: DragEvent, q: Quadrant) {
	if ((e.currentTarget as HTMLElement).contains(e.relatedTarget as Node)) return
	if (dropQ.value === q.id) dropQ.value = null
	if (dropAt.value?.q === q.id) dropAt.value = null
}

async function onDrop(e: DragEvent, q: Quadrant) {
	const target = dropAt.value?.q === q.id ? dropAt.value : null
	const id = dragId.value ?? Number(e.dataTransfer?.getData('application/x-task-id'))
	onDragEnd()
	if (!id || !data.tasks.has(id)) return
	await m.moveInto(q.id, id)
	if (target && target.id !== id) reorder(q.id, id, target.id, target.after)
}

/** Moves a task before or after another one and switches the quadrant to custom order. */
function reorder(qid: number, id: number, targetId: number, after: boolean) {
	const shown = flat(qid).map(task => task.id).filter(x => x !== id)
	let i = shown.indexOf(targetId)
	if (i < 0) return
	if (after) i++
	shown.splice(i, 0, id)
	// Keep tasks hidden by the filters where they were, after the visible ones.
	const hidden = (prefs.matrixOrder[qid] ?? []).filter(x => !shown.includes(x))
	prefs.matrixOrder = {...prefs.matrixOrder, [qid]: [...shown, ...hidden]}
	if (m.view(qid).sort !== 'custom') m.setView(qid, {sort: 'custom'})
}

// ---- touch: hold a task and drag it to another quadrant; hold + to add where it's dropped ----
function onRowPointerDown(e: PointerEvent, task: Task) {
	startTouchDrag(e, task.id, task.title, {
		onDrop: q => m.moveInto(q, task.id),
		onHold: (x, y) => { ui.ctx = {taskId: task.id, x, y} },
	})
}

function onRowContext(e: MouseEvent, task: Task) {
	// Touch long presses are handled by the drag above.
	if (isMobile.value) {
		e.preventDefault()
		return
	}
	openTaskMenu(task.id, e)
}

const fabEl = ref<HTMLElement | null>(null)

function onFabPointerDown(e: PointerEvent) {
	startTouchDrag(e, 'new', '+', {
		onDrop: q => openAdd(q, fabEl.value),
		onTap: () => openAdd(1, fabEl.value),
	})
}

// ---- add per quadrant ----
const adding = ref<{q: number, el: HTMLElement | null, defaults: TaskPatch, labelTitle?: string} | null>(null)

function openAdd(qid: number, el: HTMLElement | null) {
	const {patch, labelTitle} = m.newTaskDefaults(qid)
	adding.value = {q: qid, el, defaults: patch, labelTitle}
}

// ---- quadrant menu ----
const qMenu = ref<{q: Quadrant, el: HTMLElement} | null>(null)
const qSub = ref<'group' | 'sort' | null>(null)
const groupEl = ref<HTMLElement | null>(null)
const sortEl = ref<HTMLElement | null>(null)

function openQMenu(q: Quadrant, e: MouseEvent) {
	qSub.value = null
	qMenu.value = {q, el: e.currentTarget as HTMLElement}
}

function closeQMenu() {
	qSub.value = null
	qMenu.value = null
}

function pickGroup(g: MatrixGroup) {
	if (qMenu.value) m.setView(qMenu.value.q.id, {group: g})
	closeQMenu()
}

function pickSort(s: MatrixSort) {
	if (qMenu.value) m.setView(qMenu.value.q.id, {sort: s})
	closeQMenu()
}

function optionLabel<K extends string>(opts: {key: K, label: MessageKey}[], key: K) {
	return t(opts.find(o => o.key === key)?.label ?? opts[0].label)
}

function openQuadrant(qid: number) {
	router.push(`/matrix/${qid}`)
}

// ---- rules ----
const editing = ref<number | null>(null)

// ---- view menu ----
const moreEl = ref<HTMLElement | null>(null)
const menuOpen = ref(false)

function toggleList(id: number) {
	const cur = listFilter.value
	listFilter.value = cur.includes(id) ? cur.filter(x => x !== id) : [...cur, id]
}
</script>

<template>
	<div class="matrix-view">
		<header class="head">
			<h1>{{ t('matrix') }}</h1>
			<button ref="moreEl" class="icon-btn" @click="menuOpen = true"><MoreHorizontal :size="20" /></button>
		</header>

		<div class="grid" :class="{mobile: isMobile}">
			<section
				v-for="q in QUADRANTS"
				:key="q.id"
				class="quad"
				:data-quadrant="q.id"
				:class="{
					drop: dropQ === q.id || touchDrag?.over === q.id,
					active: adding?.q === q.id || qMenu?.q.id === q.id,
				}"
				:style="{'--qc': q.color}"
				@dragover="onDragOver($event, q)"
				@dragleave="onDragLeave($event, q)"
				@drop="onDrop($event, q)"
			>
				<div class="q-head">
					<button class="q-name" :title="t('matrixOpenQuadrant')" @click="openQuadrant(q.id)">
						<span class="roman">{{ q.roman }}</span>
						<span class="q-title">{{ m.title(q.id) }}</span>
					</button>
					<template v-if="!isMobile">
						<button class="q-btn" :title="t('addTask')" @click="openAdd(q.id, $event.currentTarget as HTMLElement)"><Plus :size="16" /></button>
						<button class="q-btn" @click="openQMenu(q, $event)"><MoreHorizontal :size="16" /></button>
					</template>
				</div>

				<!-- Phone: compact TickTick card; tapping empty space opens the quadrant. -->
				<div v-if="isMobile" class="q-body" @click.self="openQuadrant(q.id)">
					<div
						v-for="task in flat(q.id)"
						:key="task.id"
						class="c-row"
						:class="{done: task.done, dragging: touchDrag?.item === task.id}"
						@pointerdown="onRowPointerDown($event, task)"
						@click="openTaskDrawer(task.id)"
						@contextmenu="onRowContext($event, task)"
					>
						<TaskCheckbox :done="task.done" :wont-do="task.wont_do" :priority="task.priority" :size="15" @toggle="data.toggleDone(task.id)" />
						<div class="c-text">
							<span class="c-title">{{ task.title }}</span>
							<span v-if="rowDate(task)" class="c-date" :class="{overdue: isOverdue(task)}">{{ rowDate(task) }}</span>
						</div>
					</div>
					<div v-if="!flat(q.id).length" class="q-empty" @click="openQuadrant(q.id)">{{ t('matrixNoTasks') }}</div>
				</div>

				<div v-else class="q-body">
					<template v-for="g in groupsByQuadrant.get(q.id)" :key="g.key">
						<div v-if="g.title" class="g-head" @click="collapsed[`${q.id}:${g.key}`] = !collapsed[`${q.id}:${g.key}`]">
							<component :is="collapsed[`${q.id}:${g.key}`] ? ChevronRight : ChevronDown" :size="14" />
							<span v-if="g.emoji">{{ g.emoji }}</span>
							<span>{{ g.title }}</span>
							<span class="g-count">{{ g.tasks.length }}</span>
						</div>
						<template v-if="!g.title || !collapsed[`${q.id}:${g.key}`]">
							<div
								v-for="task in g.tasks"
								:key="task.id"
								class="m-row"
								:data-id="task.id"
								:class="{
									done: task.done,
									dragging: dragId === task.id,
									'drop-before': dropAt?.q === q.id && dropAt.id === task.id && !dropAt.after,
									'drop-after': dropAt?.q === q.id && dropAt.id === task.id && dropAt.after,
								}"
								draggable="true"
								@dragstart="onDragStart($event, task)"
								@dragend="onDragEnd"
								@click="openTaskDrawer(task.id)"
								@contextmenu="openTaskMenu(task.id, $event)"
							>
								<TaskCheckbox :done="task.done" :wont-do="task.wont_do" :priority="task.priority" @toggle="data.toggleDone(task.id)" />
								<span class="m-title">{{ task.title }}</span>
								<span v-for="l in task.labels ?? []" :key="l.id" class="m-tag" :style="{'--tc': labelColor(l.hex_color)}">{{ l.title }}</span>
								<span v-if="m.view(q.id).group !== 'list' && m.listLabel(task)" class="m-list">
									<span v-if="m.listLabel(task)!.emoji">{{ m.listLabel(task)!.emoji }}</span>{{ m.listLabel(task)!.name }}
								</span>
								<AlignLeft v-if="hasDescription(task)" :size="13" class="m-ic" />
								<span v-if="rowDate(task)" class="m-date" :class="{overdue: isOverdue(task)}">{{ rowDate(task) }}</span>
							</div>
						</template>
					</template>
					<div v-if="!groupsByQuadrant.get(q.id)?.length" class="q-empty">{{ t('matrixNoTasks') }}</div>
				</div>
			</section>
		</div>

		<button
			v-if="isMobile"
			ref="fabEl"
			class="fab"
			:title="t('matrixDragToAdd')"
			@pointerdown="onFabPointerDown"
			@contextmenu.prevent
		><Plus :size="26" /></button>

		<div v-if="touchDrag" class="drag-ghost" :style="{left: `${touchDrag.x}px`, top: `${touchDrag.y}px`}">{{ touchDrag.label }}</div>

		<TaskCreatePopup
			v-if="adding"
			:key="adding.q"
			:anchor="adding.el"
			:placement="isMobile ? 'top-start' : 'right-start'"
			:defaults="adding.defaults"
			:label-title="adding.labelTitle"
			@close="adding = null"
		/>

		<MatrixRuleDialog v-if="editing !== null" :quadrant="editing" @close="editing = null" />

		<Popover v-if="qMenu" :anchor="qMenu.el" placement="bottom-end" @close="closeQMenu">
			<div class="menu q-menu">
				<button class="menu-item" @click="editing = qMenu.q.id; closeQMenu()">
					<Pencil :size="15" /> {{ t('matrixEditQuadrant') }}
				</button>
				<button class="menu-item" @click="openQuadrant(qMenu.q.id); closeQMenu()">
					<Maximize2 :size="15" /> {{ t('matrixOpenQuadrant') }}
				</button>
				<div class="menu-sep" />
				<button ref="groupEl" class="menu-item" :class="{active: qSub === 'group'}" @click="qSub = 'group'">
					<Layers :size="15" /> {{ t('groupBy') }}
					<span class="q-menu-val">{{ optionLabel(groupOptions, m.view(qMenu.q.id).group) }}</span>
					<ChevronRight :size="14" />
				</button>
				<button ref="sortEl" class="menu-item" :class="{active: qSub === 'sort'}" @click="qSub = 'sort'">
					<ArrowUpDown :size="15" /> {{ t('sortBy') }}
					<span class="q-menu-val">{{ optionLabel(sortOptions, m.view(qMenu.q.id).sort) }}</span>
					<ChevronRight :size="14" />
				</button>
				<button
					class="menu-item"
					:disabled="m.view(qMenu.q.id).sort === 'custom'"
					@click="m.setView(qMenu.q.id, {desc: !m.view(qMenu.q.id).desc}); closeQMenu()"
				>
					<ArrowDownUp :size="15" /> {{ t('matrixDescending') }}
					<Check :size="15" class="q-menu-val" :style="{visibility: m.view(qMenu.q.id).desc ? 'visible' : 'hidden'}" />
				</button>
				<div class="menu-sep" />
				<button class="menu-item" :disabled="m.isDefaultView(qMenu.q.id)" @click="m.resetView(qMenu.q.id); closeQMenu()">
					<RotateCcw :size="15" /> {{ t('resetMatrixSort') }}
				</button>
			</div>
		</Popover>
		<Popover v-if="qMenu && qSub === 'group'" :anchor="groupEl" placement="right-start" @close="qSub = null">
			<div class="menu">
				<button v-for="o in groupOptions" :key="o.key" class="menu-item" @click="pickGroup(o.key)">
					<Check :size="15" :style="{visibility: m.view(qMenu.q.id).group === o.key ? 'visible' : 'hidden'}" /> {{ t(o.label) }}
				</button>
			</div>
		</Popover>
		<Popover v-if="qMenu && qSub === 'sort'" :anchor="sortEl" placement="right-start" @close="qSub = null">
			<div class="menu">
				<button v-for="o in sortOptions" :key="o.key" class="menu-item" @click="pickSort(o.key)">
					<Check :size="15" :style="{visibility: m.view(qMenu.q.id).sort === o.key ? 'visible' : 'hidden'}" /> {{ t(o.label) }}
				</button>
			</div>
		</Popover>

		<Popover v-if="menuOpen" :anchor="moreEl" placement="bottom-end" @close="menuOpen = false">
			<div class="menu lists-menu">
				<button class="menu-item" @click="editing = 1; menuOpen = false">
					<Pencil :size="15" /> {{ t('matrixEdit') }}
				</button>
				<button class="menu-item" @click="showDone = !showDone">
					<component :is="showDone ? EyeOff : Eye" :size="15" /> {{ showDone ? t('hideCompleted') : t('showCompleted') }}
				</button>
				<div class="menu-sep" />
				<div class="menu-label">{{ t('lists') }}</div>
				<button class="menu-item" @click="listFilter = []">
					<Check :size="15" :style="{visibility: listFilter.length ? 'hidden' : 'visible'}" /> {{ t('allLists') }}
				</button>
				<button v-for="p in data.realProjects" :key="p.id" class="menu-item" @click="toggleList(p.id)">
					<Check :size="15" :style="{visibility: listFilter.includes(p.id) ? 'visible' : 'hidden'}" />
					{{ p.id === data.inboxId ? t('inbox') : p.title }}
				</button>
			</div>
		</Popover>
	</div>
</template>

<style scoped>
.matrix-view {
	display: flex;
	flex-direction: column;
	height: 100%;
	padding: 0 24px 24px;
	position: relative;
}

.head {
	display: flex;
	align-items: center;
	justify-content: space-between;
	height: 72px;
	padding: 0 14px;
	flex-shrink: 0;
}

h1 {
	margin: 0;
	font-size: 22px;
	font-weight: 700;
}

.grid {
	flex: 1;
	min-height: 0;
	display: grid;
	grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
	grid-template-rows: minmax(0, 1fr) minmax(0, 1fr);
	gap: 16px;
}

.quad {
	display: flex;
	flex-direction: column;
	min-height: 0;
	/* Like TickTick: white cards set off by a hairline and a faint shadow. */
	background: var(--bg-elev);
	border-radius: 12px;
	padding: 14px 10px 10px 14px;
	border: 1px solid color-mix(in srgb, var(--border) 45%, var(--bg-elev));
	box-shadow: 0 0 6px rgb(0 0 0 / 0.03);
}

.quad.drop {
	border-color: var(--qc);
	box-shadow: 0 0 0 1px var(--qc);
}

.q-head {
	display: flex;
	align-items: center;
	gap: 8px;
	height: 28px;
	margin-bottom: 8px;
	font-size: 15px;
	font-weight: 500;
	color: var(--qc);
}

.q-name {
	flex: 1;
	min-width: 0;
	display: flex;
	align-items: center;
	gap: 8px;
	color: inherit;
	font: inherit;
	text-align: left;
}

.roman {
	display: inline-flex;
	align-items: center;
	justify-content: center;
	min-width: 20px;
	height: 20px;
	padding: 0 4px;
	border-radius: 10px;
	background: var(--qc);
	color: #fff;
	font-size: 10px;
	font-weight: 700;
	font-family: Georgia, serif;
	flex-shrink: 0;
}

.q-title {
	overflow: hidden;
	text-overflow: ellipsis;
	white-space: nowrap;
}

.q-btn {
	display: none;
	color: var(--text-3);
	border-radius: 5px;
	padding: 3px;
}

.quad:hover .q-btn,
.quad.active .q-btn {
	display: flex;
}

/* Touch screens can't hover, so the buttons always show. */
@media (hover: none) {
	.q-btn {
		display: flex;
	}
}

.q-btn:hover {
	background: var(--bg-hover);
	color: var(--text);
}

.q-menu {
	min-width: 240px;
}

.q-menu-val {
	margin-left: auto;
	color: var(--text-3);
}

.q-body {
	flex: 1;
	overflow: auto;
	padding-right: 4px;
	display: flex;
	flex-direction: column;
}

.g-head {
	display: flex;
	align-items: center;
	gap: 6px;
	min-height: 32px;
	padding-left: 12px;
	font-weight: 600;
	color: var(--text);
	cursor: pointer;
	user-select: none;
}

.g-count {
	color: var(--text-3);
	font-weight: 400;
	font-size: 12px;
}

.m-row {
	display: flex;
	align-items: center;
	gap: 10px;
	min-height: 46px;
	padding: 0 12px 0 30px;
	border-radius: 6px;
	cursor: default;
	position: relative;
	flex-shrink: 0;
}

.m-row.dragging {
	opacity: 0.4;
}

/* Where a dragged task will land. */
.m-row.drop-before::before,
.m-row.drop-after::before {
	content: "";
	position: absolute;
	left: 30px;
	right: 12px;
	height: 2px;
	border-radius: 1px;
	background: var(--accent);
	z-index: 1;
}

.m-row.drop-before::before {
	top: -1px;
}

.m-row.drop-after::before {
	bottom: -1px;
}

.m-row::after {
	content: "";
	position: absolute;
	left: 58px;
	right: 12px;
	bottom: 0;
	height: 1px;
	background: var(--border);
}

@media (hover: hover) {
	.m-row:hover {
		background: var(--bg-hover);
	}
}

.m-title {
	flex: 1;
	min-width: 0;
	overflow: hidden;
	text-overflow: ellipsis;
	white-space: nowrap;
	font-size: 15px;
}

.done .m-title,
.done .c-title {
	color: var(--text-3);
	text-decoration: var(--done-decoration, line-through);
}

.m-tag {
	padding: 1px 8px;
	border-radius: 10px;
	font-size: 12px;
	white-space: nowrap;
	color: color-mix(in srgb, var(--tc) 60%, var(--text));
	background: color-mix(in srgb, var(--tc) 30%, transparent);
}

.m-list {
	display: inline-flex;
	gap: 3px;
	font-size: 13px;
	color: var(--text-3);
	white-space: nowrap;
	max-width: 160px;
	overflow: hidden;
}

.m-ic {
	color: var(--text-3);
	flex-shrink: 0;
}

.m-date {
	font-size: 13px;
	color: var(--accent);
	white-space: nowrap;
}

.m-date.overdue,
.c-date.overdue {
	color: var(--danger);
}

/* An empty quadrant says so in its middle, like TickTick. */
.q-empty {
	margin: auto;
	padding: 12px;
	color: var(--text-3);
	font-size: 14px;
}

.lists-menu {
	max-height: 70vh;
	overflow: auto;
}

/* ---- phone: TickTick's 2x2 cards ---- */
.grid.mobile {
	gap: 10px;
}

.grid.mobile .quad {
	padding: 10px 6px 6px 8px;
	border-radius: 14px;
}

.grid.mobile .q-head {
	height: 22px;
	margin-bottom: 4px;
	font-size: 13px;
}

.grid.mobile .roman {
	min-width: 16px;
	height: 16px;
	font-size: 8px;
}

.grid.mobile .q-body {
	padding-right: 0;
}

.c-row {
	display: flex;
	align-items: flex-start;
	gap: 8px;
	padding: 5px 2px;
	flex-shrink: 0;
	-webkit-touch-callout: none;
	user-select: none;
	touch-action: pan-y;
}

.c-row.dragging {
	opacity: 0.4;
}

.c-row :deep(.checkbox),
.c-row > :first-child {
	margin-top: 2px;
	flex-shrink: 0;
}

.c-text {
	display: flex;
	flex-direction: column;
	min-width: 0;
}

.c-title {
	font-size: 14px;
	line-height: 1.3;
	display: -webkit-box;
	-webkit-line-clamp: 2;
	-webkit-box-orient: vertical;
	overflow: hidden;
	word-break: break-word;
}

.c-date {
	font-size: 11.5px;
	color: var(--accent);
	margin-top: 1px;
}

.fab {
	position: absolute;
	right: 22px;
	bottom: 22px;
	width: 56px;
	height: 56px;
	border-radius: 50%;
	background: var(--accent);
	color: #fff;
	display: flex;
	align-items: center;
	justify-content: center;
	box-shadow: 0 4px 14px rgb(0 0 0 / 0.2);
	touch-action: none;
	-webkit-touch-callout: none;
	user-select: none;
	z-index: 5;
}

.drag-ghost {
	position: fixed;
	z-index: 1000;
	transform: translate(-50%, -130%);
	max-width: 200px;
	padding: 6px 12px;
	border-radius: 8px;
	background: var(--bg-elev);
	box-shadow: 0 6px 20px rgb(0 0 0 / 0.2);
	font-size: 14px;
	white-space: nowrap;
	overflow: hidden;
	text-overflow: ellipsis;
	pointer-events: none;
}

@media (max-width: 900px) and (min-width: 768px) {
	.grid {
		grid-template-columns: minmax(0, 1fr);
		grid-template-rows: none;
		overflow: auto;
	}

	.quad {
		min-height: 300px;
	}
}

@media (max-width: 767px) {
	.matrix-view {
		padding: 0 10px 10px;
	}

	.head {
		height: 56px;
		padding: 0 4px 0 8px;
	}

	h1 {
		font-size: 20px;
	}
}
</style>
