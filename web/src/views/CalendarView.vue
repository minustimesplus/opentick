<script setup lang="ts">
import {computed, onBeforeUnmount, onMounted, ref, watch} from 'vue'
import {useRoute, useRouter} from 'vue-router'
import {
	AlertCircle, Archive, ArchiveRestore, CalendarDays, Check, ChevronDown, ChevronLeft, ChevronRight, Clock, CloudOff, ExternalLink, Inbox, ListTodo, MapPin, Menu,
	MoreHorizontal, PanelLeft, Pencil, Plus, Repeat, Sparkles,
} from 'lucide-vue-next'
import TimeGrid from '@/components/calendar/TimeGrid.vue'
import MonthGrid from '@/components/calendar/MonthGrid.vue'
import MiniMonth from '@/components/calendar/MiniMonth.vue'
import YearGrid from '@/components/calendar/YearGrid.vue'
import AgendaList from '@/components/calendar/AgendaList.vue'
import Popover from '@/components/Popover.vue'
import QuickAdd from '@/components/QuickAdd.vue'
import TaskCheckbox from '@/components/TaskCheckbox.vue'
import SubscriptionDialog from '@/components/SubscriptionDialog.vue'
import type {CalendarSubscription, Task} from '@/api/types'
import {useData} from '@/stores/data'
import {AGENDA_DAYS, calendarColor, eventRangeFor, useCalendars, type CalendarStatus, type CalEvent} from '@/stores/calendars'
import {useShortcuts} from '@/lib/shortcuts'
import {featureOn} from '@/lib/features'
import {prefs} from '@/lib/prefs'
import {t} from '@/lib/i18n'
import {
	addDays, addMonths, dateKey, fmtLongDate, fmtMonthYear, fmtRelativeDay, fmtTime, getSchedule, isSameDay, schedulePatch, startOfDay,
	startOfMonth, startOfWeek,
} from '@/lib/dates'
import {hasColor, projectColor, splitEmoji} from '@/lib/tasks'
import {futureOccurrences} from '@/lib/occurrences'
import {openTaskDrawer} from '@/lib/ui'
import {isMobile} from '@/lib/viewport'
import {toast} from '@/lib/toast'

const data = useData()
const calendars = useCalendars()
const route = useRoute()
const router = useRouter()

function parseKey(k: unknown): Date | null {
	if (typeof k !== 'string') return null
	const m = k.match(/^(\d{4})-(\d{2})-(\d{2})$/)
	return m ? new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3])) : null
}

// The week view starts on the first day of the anchor's week, unless it was
// scrolled sideways to stop on another day: then `lead` is that day (and the
// anchor follows it). Navigating any other way goes back to whole weeks.
const lead = ref<Date | null>(null)

const anchor = computed<Date>({
	get: () => parseKey(route.query.d) ?? startOfDay(new Date()),
	set: d => {
		lead.value = null
		router.replace({query: {...route.query, d: dateKey(d)}})
	},
})

const mode = computed({
	get: () => prefs.calendarMode,
	set: v => { prefs.calendarMode = v },
})

/** Url updates `shiftDays` started that have not landed yet. */
let shifting = 0
watch(() => route.query.d, d => {
	if (!shifting && lead.value && d !== dateKey(lead.value)) lead.value = null
})
watch(mode, () => { lead.value = null })

/** Day and week show the time grid, which scrolls sideways a page at a time. */
const timeGrid = computed(() => mode.value === 'day' || mode.value === 'week')

const range = computed(() => {
	if (mode.value === 'year') {
		const s = new Date(anchor.value.getFullYear(), 0, 1)
		return {start: s, end: new Date(s.getFullYear() + 1, 0, 1)}
	}
	if (mode.value === 'agenda') return {start: startOfDay(anchor.value), end: addDays(startOfDay(anchor.value), AGENDA_DAYS)}
	if (mode.value === 'day') return {start: startOfDay(anchor.value), end: addDays(startOfDay(anchor.value), 1)}
	if (mode.value === 'week') {
		const s = startOfWeek(anchor.value)
		return {start: s, end: addDays(s, 7)}
	}
	const s = startOfWeek(startOfMonth(anchor.value))
	return {start: s, end: addDays(s, 42)}
})

/** Whether a day gets a column in the week view. */
function shown(d: Date): boolean {
	return mode.value === 'day' || prefs.calendarShowWeekends || (d.getDay() !== 0 && d.getDay() !== 6)
}

/** `count` days with a column, starting at `from` and going in direction `dir`. */
function columnDays(from: Date, count: number, dir: 1 | -1 = 1): Date[] {
	const out: Date[] = []
	for (let d = startOfDay(from); out.length < count; d = addDays(d, dir)) {
		if (shown(d)) out.push(d)
	}
	return dir === 1 ? out : out.reverse()
}

/** Columns of a whole week: five without weekends. */
const weekColumns = computed(() => prefs.calendarShowWeekends ? 7 : 5)

const days = computed(() => {
	if (mode.value === 'day') return [startOfDay(anchor.value)]
	return columnDays(lead.value ?? startOfWeek(anchor.value), weekColumns.value)
})

// The time grid scrolls sideways a day at a time and renders a page of days
// on either side so they slide in while scrolling.
const daysBefore = computed(() => timeGrid.value && days.value.length ? columnDays(addDays(days.value[0], -1), days.value.length, -1) : [])
const daysAfter = computed(() => timeGrid.value && days.value.length ? columnDays(addDays(days.value[days.value.length - 1], 1), days.value.length) : [])

/** Scrolled `n` columns sideways in the time grid. */
function shiftDays(n: number) {
	if (!days.value.length) return
	const first = n > 0
		? columnDays(days.value[0], n + 1)[n]
		: columnDays(addDays(days.value[0], -1), -n, -1)[0]
	if (mode.value === 'day') {
		anchor.value = first
		return
	}
	// `lead` changes the days right away; the anchor in the url follows.
	lead.value = first
	shifting++
	router.replace({query: {...route.query, d: dateKey(first)}}).finally(() => { shifting-- })
}

watch(range, r => { data.loadDoneInRange(r.start, r.end).catch(() => {}) }, {immediate: true})

const hidden = computed(() => new Set(prefs.calendarHidden))

// The month grid scrolls continuously and renders more weeks than the anchor month.
const monthSpan = ref<{start: Date, end: Date} | null>(null)
const taskRange = computed(() => {
	if (mode.value === 'month') return monthSpan.value ?? range.value
	if (!timeGrid.value) return range.value
	const before = daysBefore.value[0] ?? days.value[0]
	const after = daysAfter.value[daysAfter.value.length - 1] ?? days.value[days.value.length - 1]
	if (!before || !after) return range.value
	return {start: before, end: addDays(after, 1)}
})

const visibleTasks = computed<Task[]>(() => {
	const {start, end} = taskRange.value
	const out: Task[] = []
	for (const task of data.allTasks) {
		if (!data.projectMap.has(task.project_id) || hidden.value.has(task.project_id)) continue
		// Completed tasks never show on the calendar; ticking one off removes it.
		if (task.done) continue
		const s = getSchedule(task)
		if (!s) continue
		if ((s.end ?? s.date) >= start && s.start < end) out.push(task)
		// Repeating tasks can opt in to showing their upcoming repeats too.
		out.push(...futureOccurrences(task, start, end))
	}
	return out
})

// ---- subscribed calendars ----
onMounted(() => {
	if (!calendars.loaded) calendars.load()
})
onBeforeUnmount(() => calendars.leave())

/** The tooltip of a subscription whose events are not current. */
function statusTitle(status: CalendarStatus): string {
	if (status.kind === 'offline') return t(status.cached ? 'calendarOfflineCached' : 'calendarOffline')
	if (status.kind === 'error') return status.reason ? t('calendarErrorRetrying', {reason: status.reason}) : t('calendarError')
	const reason = status.reason || t('calendarError')
	return status.fetchedAt
		? t('calendarStale', {reason, time: `${fmtRelativeDay(status.fetchedAt)} ${fmtTime(status.fetchedAt)}`})
		: t('calendarStaleUnknown', {reason})
}

const hiddenSubs = computed(() => new Set(prefs.calendarHiddenSubs))
const visibleSubs = computed(() => calendars.subscriptions.filter(s => !hiddenSubs.value.has(s.id)))

const eventRange = computed(() => eventRangeFor(mode.value, anchor.value))

// Keyed on the url too, so editing a subscription's address reloads it.
watch(
	() => [eventRange.value.start.getTime(), eventRange.value.end.getTime(), visibleSubs.value.map(s => `${s.id}:${s.url}`).join(',')],
	async () => {
		const ids = visibleSubs.value.map(s => s.id)
		await calendars.loadEvents(eventRange.value.start, eventRange.value.end, ids)
		// Prefetch the neighbouring ranges (the next two weeks, or the adjacent
		// months) so navigating shows events immediately.
		const neighbours = mode.value === 'year' || mode.value === 'agenda' ? []
			: mode.value === 'month'
			? [addMonths(startOfMonth(anchor.value), 1), addMonths(startOfMonth(anchor.value), -1)]
			: [addDays(anchor.value, 7), addDays(anchor.value, 14), addDays(anchor.value, -7)]
		for (const at of neighbours) {
			const r = eventRangeFor(mode.value, at)
			calendars.prefetchEvents(r.start, r.end, ids)
		}
	},
	{immediate: true},
)

// Events of the other weeks the grid renders (a scrolled week spans two, and
// the days on either side slide in while scrolling), from the prefetch cache.
const neighbourEvents = computed(() => {
	if (!timeGrid.value) return []
	const ids = visibleSubs.value.map(s => s.id)
	const seen = new Set([eventRange.value.start.getTime()])
	const ranges: {start: Date, end: Date}[] = []
	for (const d of [...daysBefore.value, ...days.value, ...daysAfter.value]) {
		const r = eventRangeFor(mode.value, d)
		if (seen.has(r.start.getTime())) continue
		seen.add(r.start.getTime())
		ranges.push(r)
	}
	return ranges.map(r => calendars.cachedEvents(r.start, r.end, ids))
})

const visibleEvents = computed<CalEvent[]>(() => {
	const seen = new Set<string>()
	return visibleSubs.value.flatMap(sub => {
		const color = calendarColor(sub)
		const lists = [calendars.events.get(sub.id) ?? [], ...neighbourEvents.value.map(m => m.get(sub.id) ?? [])]
		return lists.flat()
			.filter(e => {
				// An event spanning two weeks is in both weeks' lists.
				if (seen.has(e.key)) return false
				seen.add(e.key)
				return prefs.calendarShowArchived || !e.archived
			})
			.map(e => ({...e, color}))
	})
})

function toggleSub(id: number) {
	prefs.calendarHiddenSubs = hiddenSubs.value.has(id)
		? prefs.calendarHiddenSubs.filter(x => x !== id)
		: [...prefs.calendarHiddenSubs, id]
}

const subDialog = ref<{subscription: CalendarSubscription | null} | null>(null)

function openSubscribe() {
	pop.value = null
	subDialog.value = {subscription: null}
}

// ---- event details ----
const openedEvent = ref<{event: CalEvent, x: number, y: number} | null>(null)

function openEvent(event: CalEvent, e: MouseEvent) {
	openedEvent.value = {event, x: e.clientX, y: e.clientY}
}

async function toggleArchived(event: CalEvent) {
	const archived = !event.archived
	openedEvent.value = null
	if (await calendars.setArchived(event, archived) && archived) {
		toast(t('eventArchivedToast'), {label: t('undo'), run: () => { calendars.setArchived(event, false) }})
	}
}

function eventWhen(e: CalEvent): string {
	if (e.allDay) {
		const last = addDays(e.end, -1)
		return isSameDay(e.start, last) || last < e.start
			? `${fmtLongDate(e.start)} · ${t('allDay')}`
			: `${fmtLongDate(e.start)} – ${fmtLongDate(last)}`
	}
	if (isSameDay(e.start, e.end) || e.end <= e.start) {
		return `${fmtLongDate(e.start)} · ${fmtTime(e.start)}${e.end > e.start ? ' – ' + fmtTime(e.end) : ''}`
	}
	return `${fmtLongDate(e.start)} ${fmtTime(e.start)} – ${fmtLongDate(e.end)} ${fmtTime(e.end)}`
}

function safeLink(url: string): string | null {
	return /^https?:\/\//i.test(url.trim()) ? url.trim() : null
}

const title = computed(() => {
	if (mode.value === 'year') return String(anchor.value.getFullYear())
	return fmtMonthYear(mode.value === 'month' || mode.value === 'agenda' ? anchor.value : days.value[0] ?? anchor.value)
})

function step(dir: number) {
	if (mode.value === 'year') anchor.value = new Date(anchor.value.getFullYear() + dir, anchor.value.getMonth(), 1)
	else if (mode.value === 'agenda') anchor.value = addDays(anchor.value, AGENDA_DAYS * dir)
	else if (mode.value === 'day') anchor.value = addDays(anchor.value, dir)
	else if (mode.value === 'week') anchor.value = addDays(anchor.value, 7 * dir)
	else anchor.value = addMonths(startOfMonth(anchor.value), dir)
}

function goToday() {
	anchor.value = startOfDay(new Date())
}

function onMonthScrolled(d: Date) {
	if (d.getFullYear() !== anchor.value.getFullYear() || d.getMonth() !== anchor.value.getMonth()) anchor.value = d
}

function openDay(d: Date) {
	mode.value = 'day'
	anchor.value = d
}

// ---- sidebar ----
// Phones show it as a sheet over the grid that starts closed; the desktop
// preference stays untouched.
const sheetOpen = ref(false)
const sidebarOpen = computed({
	get: () => isMobile.value ? sheetOpen.value : prefs.calendarSidebar,
	set: v => {
		if (isMobile.value) sheetOpen.value = v
		else prefs.calendarSidebar = v
	},
})

const planButton = computed(() => featureOn('ai'))
/** Whether the plan button floats over the grid and not over the arrange panel. */
const planOverGrid = computed(() => planButton.value && (isMobile.value || !arrangeOpen.value))

function pickDay(d: Date) {
	anchor.value = d
	sheetOpen.value = false
}

// ---- list visibility ----
const allLists = computed(() => data.realProjects)
const allVisible = computed(() => prefs.calendarHidden.length === 0)

function toggleList(id: number) {
	prefs.calendarHidden = hidden.value.has(id) ? prefs.calendarHidden.filter(x => x !== id) : [...prefs.calendarHidden, id]
}

function toggleAll() {
	prefs.calendarHidden = allVisible.value ? allLists.value.map(p => p.id) : []
}

function toggleSection(key: string) {
	prefs.collapsed[key] = !prefs.collapsed[key]
}

function listName(id: number) {
	const p = data.project(id)
	if (!p) return {emoji: null, name: ''}
	if (p.id === data.inboxId) return {emoji: null, name: t('inbox'), inbox: true}
	return splitEmoji(p.title)
}

// ---- arrange panel: unscheduled tasks to drag on the grid ----
const arrangeOpen = ref(false)
const unscheduled = computed(() => data.openTasks
	.filter(task => !getSchedule(task) && !hidden.value.has(task.project_id))
	.sort((a, b) => (b.priority ?? 0) - (a.priority ?? 0) || a.id - b.id))

function onArrangeDragStart(e: DragEvent, task: Task) {
	e.dataTransfer?.setData('application/x-task-id', String(task.id))
	if (e.dataTransfer) e.dataTransfer.effectAllowed = 'move'
}

function onArrangeDrop(e: DragEvent) {
	const id = Number(e.dataTransfer?.getData('application/x-task-id'))
	if (id) data.updateTask(id, schedulePatch(null, false))
}

// ---- header popovers ----
const modeEl = ref<HTMLElement | null>(null)
const moreEl = ref<HTMLElement | null>(null)
const addEl = ref<HTMLElement | null>(null)
const titleEl = ref<HTMLElement | null>(null)
const pop = ref<'mode' | 'more' | 'add' | 'date' | null>(null)
const modes = [
	{key: 'day', label: 'day'},
	{key: 'week', label: 'week'},
	{key: 'month', label: 'month'},
	{key: 'year', label: 'year'},
	{key: 'agenda', label: 'agenda'},
] as const

useShortcuts({
	dayView: () => { mode.value = 'day' },
	weekView: () => { mode.value = 'week' },
	monthView: () => { mode.value = 'month' },
	yearView: () => { mode.value = 'year' },
	agendaView: () => { mode.value = 'agenda' },
	backToToday: goToday,
	goToDate: () => { pop.value = 'date' },
})

function goToDate(d: Date) {
	pop.value = null
	anchor.value = d
}

const addDefaults = computed(() => {
	const now = new Date()
	const day = now >= range.value.start && now < range.value.end ? now : range.value.start
	return {...schedulePatch(startOfDay(day), true), project_id: data.calendarListId}
})
</script>

<template>
	<div class="cal-view" :class="{'plan-over-grid': planOverGrid}">
		<div v-if="sidebarOpen && isMobile" class="sheet-backdrop" @click="sheetOpen = false" />
		<aside v-if="sidebarOpen" class="cal-side" :class="{sheet: isMobile}">
			<MiniMonth :selected="anchor" :tasks="data.openTasks" :range-start="range.start" :range-end="mode === 'month' ? range.start : range.end" @pick="pickDay" />
			<div class="side-sep" />
			<button class="side-row strong" @click="toggleAll">
				<span class="name">{{ t('all') }}</span>
				<span class="box" :class="{on: allVisible}"><Check v-if="allVisible" :size="12" /></span>
			</button>
			<div class="side-head collapsible" role="button" tabindex="0" :aria-expanded="!prefs.collapsed.calLists" @click="toggleSection('calLists')" @keydown.enter="toggleSection('calLists')">
				<span class="head-label">{{ t('lists') }}</span>
				<component :is="prefs.collapsed.calLists ? ChevronRight : ChevronDown" :size="14" class="chev" />
			</div>
			<template v-if="!prefs.collapsed.calLists">
			<button v-for="p in allLists" :key="p.id" class="side-row" @click="toggleList(p.id)">
				<Inbox v-if="'inbox' in listName(p.id)" :size="15" class="ic" />
				<span v-else-if="listName(p.id).emoji" class="ic">{{ listName(p.id).emoji }}</span>
				<Menu v-else :size="15" class="ic" />
				<span class="name">{{ listName(p.id).name }}</span>
				<span v-if="hasColor(p)" class="cdot" :style="{background: projectColor(p)}" />
				<span class="box" :class="{on: !hidden.has(p.id)}"><Check v-if="!hidden.has(p.id)" :size="12" /></span>
			</button>
			</template>
			<div class="side-head with-action collapsible" role="button" tabindex="0" :aria-expanded="!prefs.collapsed.calCalendars" @click="toggleSection('calCalendars')" @keydown.enter.self="toggleSection('calCalendars')">
				<span class="head-label">{{ t('calendars') }}</span>
				<button class="side-add" :title="t('subscribeCalendar')" @click.stop="openSubscribe"><Plus :size="15" /></button>
				<component :is="prefs.collapsed.calCalendars ? ChevronRight : ChevronDown" :size="14" class="chev" />
			</div>
			<template v-if="!prefs.collapsed.calCalendars">
			<div v-for="sub in calendars.subscriptions" :key="'s' + sub.id" class="side-row sub-row" role="button" tabindex="0" @click="toggleSub(sub.id)" @keydown.enter="toggleSub(sub.id)">
				<CalendarDays :size="15" class="ic" />
				<span class="name" :title="sub.title">{{ sub.title }}</span>
				<span v-if="calendars.problems.get(sub.id)" class="sub-error" :class="calendars.problems.get(sub.id)!.kind" :title="statusTitle(calendars.problems.get(sub.id)!)">
					<CloudOff v-if="calendars.problems.get(sub.id)!.kind === 'offline'" :size="15" />
					<Clock v-else-if="calendars.problems.get(sub.id)!.kind === 'stale'" :size="15" />
					<AlertCircle v-else :size="15" />
				</span>
				<button class="sub-edit" :title="t('editCalendar')" @click.stop="subDialog = {subscription: sub}"><Pencil :size="13" /></button>
				<span class="cdot" :style="{background: calendarColor(sub)}" />
				<span class="box" :class="{on: !hiddenSubs.has(sub.id)}"><Check v-if="!hiddenSubs.has(sub.id)" :size="12" /></span>
			</div>
			<button v-if="!calendars.subscriptions.length" class="side-row add-sub" @click="openSubscribe">
				<Plus :size="15" class="ic" />
				<span class="name">{{ t('subscribeCalendar') }}</span>
			</button>
			</template>
		</aside>

		<section class="cal-main">
			<header class="head">
				<button class="icon-btn" @click="sidebarOpen = !sidebarOpen"><PanelLeft :size="19" /></button>
				<h1 ref="titleEl" class="title-btn" :title="t('scGoToDate')" @click="pop = 'date'">{{ title }}</h1>
				<div class="spacer" />
				<button ref="addEl" class="hbtn square add" :title="t('addTask')" @click="pop = 'add'"><Plus :size="18" /></button>
				<button ref="modeEl" class="hbtn" @click="pop = 'mode'">{{ t(mode) }} <ChevronDown :size="14" /></button>
				<div class="nav-group">
					<button class="nav" @click="step(-1)"><ChevronLeft :size="16" /></button>
					<button class="nav today" @click="goToday">{{ t('today') }}</button>
					<button class="nav" @click="step(1)"><ChevronRight :size="16" /></button>
				</div>
				<button v-if="!isMobile" class="icon-btn" :class="{active: arrangeOpen}" :title="t('arrange')" @click="arrangeOpen = !arrangeOpen"><ListTodo :size="19" /></button>
				<button ref="moreEl" class="icon-btn" @click="pop = 'more'"><MoreHorizontal :size="19" /></button>
			</header>

			<div class="cal-body">
				<YearGrid
					v-if="mode === 'year'"
					:year="anchor.getFullYear()"
					:tasks="visibleTasks"
					:events="visibleEvents"
					@day="openDay"
				/>
				<AgendaList
					v-else-if="mode === 'agenda'"
					:start="anchor"
					:tasks="visibleTasks"
					:events="visibleEvents"
					@open-task="openTaskDrawer"
					@open-event="openEvent"
				/>
				<TimeGrid
					v-else-if="timeGrid"
					:days="days"
					:before="daysBefore"
					:after="daysAfter"
					:tasks="visibleTasks"
					:events="visibleEvents"
					@open-event="openEvent"
					:week-pull="mode === 'week'"
					@shift="shiftDays"
				/>
				<MonthGrid
					v-else
					:month="anchor"
					:tasks="visibleTasks"
					:events="visibleEvents"
					@day="openDay"
					@month="onMonthScrolled"
					@range="r => monthSpan = r"
					@open-event="openEvent"
				/>
			</div>
		</section>

		<aside v-if="arrangeOpen && !isMobile" class="arrange" :class="{'with-plan': planButton}" @dragover.prevent @drop.prevent="onArrangeDrop">
			<div class="ar-head">{{ t('unscheduled') }} <span class="muted">{{ unscheduled.length }}</span></div>
			<div class="ar-hint">{{ t('dragHint') }}</div>
			<div class="ar-list">
				<div
					v-for="task in unscheduled"
					:key="task.id"
					class="ar-row"
					draggable="true"
					@dragstart="onArrangeDragStart($event, task)"
					@click="openTaskDrawer(task.id)"
				>
					<TaskCheckbox :done="task.done" :wont-do="task.wont_do" :priority="task.priority" @toggle="data.toggleDone(task.id)" />
					<div class="ar-text">
						<div class="ar-title">{{ task.title }}</div>
						<div class="ar-list-name">{{ listName(task.project_id).emoji }} {{ listName(task.project_id).name }}</div>
					</div>
				</div>
			</div>
		</aside>

		<RouterLink v-if="planButton" to="/plan" class="plan-btn" :title="t('planMyDay')" :aria-label="t('planMyDay')">
			<Sparkles :size="18" />
		</RouterLink>

		<Popover v-if="pop === 'date'" :anchor="titleEl" placement="bottom-start" @close="pop = null">
			<div class="go-date">
				<MiniMonth :selected="anchor" :tasks="data.openTasks" :range-start="range.start" :range-end="range.start" @pick="goToDate" />
			</div>
		</Popover>
		<Popover v-if="pop === 'mode'" :anchor="modeEl" placement="bottom-end" @close="pop = null">
			<div class="menu">
				<button v-for="m in modes" :key="m.key" class="menu-item" @click="mode = m.key; pop = null">
					<Check :size="15" :style="{visibility: mode === m.key ? 'visible' : 'hidden'}" /> {{ t(m.label) }}
				</button>
			</div>
		</Popover>
		<Popover v-if="pop === 'more'" :anchor="moreEl" placement="bottom-end" @close="pop = null">
			<div class="menu">
				<button class="menu-item" @click="prefs.calendarShowWeekends = !prefs.calendarShowWeekends">
					<Check :size="15" :style="{visibility: prefs.calendarShowWeekends ? 'visible' : 'hidden'}" /> {{ t('showWeekends') }}
				</button>
				<button v-if="calendars.subscriptions.length" class="menu-item" @click="prefs.calendarShowArchived = !prefs.calendarShowArchived">
					<Check :size="15" :style="{visibility: prefs.calendarShowArchived ? 'visible' : 'hidden'}" /> {{ t('showArchivedEvents') }}
				</button>
				<button class="menu-item" @click="openSubscribe">
					<CalendarDays :size="15" /> {{ t('subscribeCalendar') }}
				</button>
			</div>
		</Popover>
		<Popover v-if="pop === 'add'" :anchor="addEl" placement="bottom-end" @close="pop = null">
			<div class="add-pop">
				<QuickAdd :defaults="addDefaults" @created="pop = null" />
			</div>
		</Popover>
		<Popover v-if="openedEvent" :anchor="{x: openedEvent.x, y: openedEvent.y}" @close="openedEvent = null">
			<div class="evp">
				<div class="evp-cal">
					<span class="cdot" :style="{background: openedEvent.event.color}" />
					{{ calendars.subscription(openedEvent.event.subscriptionId)?.title }}
				</div>
				<div class="evp-title" :class="{archived: openedEvent.event.archived}">{{ openedEvent.event.title }}</div>
				<div class="evp-when">
					{{ eventWhen(openedEvent.event) }}
					<span v-if="openedEvent.event.recurring" class="evp-rec" :title="t('recurringEvent')"><Repeat :size="13" /></span>
				</div>
				<div v-if="openedEvent.event.location" class="evp-row"><MapPin :size="14" /> <span>{{ openedEvent.event.location }}</span></div>
				<div v-if="openedEvent.event.description" class="evp-desc">{{ openedEvent.event.description }}</div>
				<a v-if="safeLink(openedEvent.event.url)" class="evp-link" :href="safeLink(openedEvent.event.url)!" target="_blank" rel="noopener noreferrer">
					<ExternalLink :size="13" /> {{ t('openLink') }}
				</a>
				<div class="evp-actions">
					<button class="btn" @click="toggleArchived(openedEvent.event)">
						<component :is="openedEvent.event.archived ? ArchiveRestore : Archive" :size="14" />
						{{ openedEvent.event.archived ? t('unarchive') : t('archive') }}
					</button>
				</div>
			</div>
		</Popover>
		<SubscriptionDialog v-if="subDialog" :subscription="subDialog.subscription" @close="subDialog = null" />
	</div>
</template>

<style scoped>
.cal-view {
	position: relative;
	display: flex;
	height: 100%;
}

.cal-side {
	width: 300px;
	flex-shrink: 0;
	padding: 16px 12px;
	border-right: 1px solid var(--border);
	overflow: auto;
}

/* The grids add this below their content, so it can scroll clear of the button. */
.plan-over-grid {
	--calendar-foot: 64px;
}

/* Below the phone sheet and its backdrop (20). */
.plan-btn {
	position: absolute;
	bottom: 12px;
	right: 20px;
	z-index: 10;
	display: flex;
	align-items: center;
	justify-content: center;
	width: 36px;
	height: 36px;
	border: 1px solid var(--border-strong);
	border-radius: 50%;
	background: var(--bg-elev);
	color: var(--accent);
	box-shadow: 0 2px 8px rgba(0, 0, 0, 0.16);
}

.plan-btn:hover {
	background: var(--bg-hover);
}

.plan-btn:focus-visible {
	outline: 2px solid var(--accent);
	outline-offset: 2px;
}

.side-sep {
	height: 1px;
	background: var(--border);
	margin: 8px 4px 10px;
}

.side-head {
	padding: 10px 8px 4px;
	font-size: 13px;
	color: var(--text-3);
}

.side-head.with-action {
	padding-top: 16px;
}

.side-head.collapsible {
	display: flex;
	align-items: center;
	gap: 4px;
	border-radius: 6px;
	cursor: pointer;
	user-select: none;
}

.side-head.collapsible:hover {
	background: var(--bg-hover);
}

.side-head .head-label {
	flex: 1;
}

.side-head .chev {
	color: var(--text-4);
}

.side-add {
	display: inline-flex;
	padding: 2px;
	border-radius: 4px;
	color: var(--text-3);
}

.side-add:hover {
	background: var(--bg-hover);
	color: var(--text);
}

.sub-row {
	cursor: pointer;
}

.sub-edit {
	display: none;
	padding: 2px;
	color: var(--text-3);
}

.sub-row:hover .sub-edit,
.sub-row:focus-within .sub-edit {
	display: inline-flex;
}

.sub-edit:hover {
	color: var(--text);
}

.sub-error {
	display: inline-flex;
	color: var(--danger);
	flex-shrink: 0;
}

.sub-error.offline,
.sub-error.stale {
	color: var(--text-3);
}

.evp-rec {
	display: inline-flex;
}

.add-sub {
	color: var(--text-3);
}

.side-row {
	display: flex;
	align-items: center;
	gap: 10px;
	width: 100%;
	height: 36px;
	padding: 0 8px;
	border-radius: 6px;
	text-align: left;
}

.side-row:hover {
	background: var(--bg-hover);
}

.side-row.strong {
	font-weight: 600;
}

.side-row .ic {
	width: 16px;
	display: inline-flex;
	justify-content: center;
	color: var(--text-2);
}

.side-row .name {
	flex: 1;
	overflow: hidden;
	text-overflow: ellipsis;
	white-space: nowrap;
}

.cdot {
	width: 8px;
	height: 8px;
	border-radius: 50%;
}

.box {
	display: inline-flex;
	align-items: center;
	justify-content: center;
	width: 16px;
	height: 16px;
	border-radius: 4px;
	border: 1.5px solid var(--text-4);
	color: #fff;
}

.box.on {
	background: var(--accent);
	border-color: var(--accent);
}

.cal-main {
	flex: 1;
	min-width: 0;
	display: flex;
	flex-direction: column;
}

.head {
	display: flex;
	align-items: center;
	gap: 8px;
	height: 64px;
	padding: 0 14px;
	flex-shrink: 0;
}

h1 {
	margin: 0 0 0 4px;
	font-size: 22px;
	font-weight: 700;
	white-space: nowrap;
}

.title-btn {
	cursor: pointer;
}

.go-date {
	width: 260px;
	padding: 8px;
}

.spacer {
	flex: 1;
}

.hbtn {
	display: inline-flex;
	align-items: center;
	gap: 4px;
	height: 34px;
	padding: 0 14px;
	border-radius: 7px;
	border: 1px solid var(--border-strong);
	font-size: 14px;
}

.hbtn.square {
	width: 34px;
	padding: 0;
	justify-content: center;
}

.hbtn:hover {
	background: var(--bg-hover);
}

.nav-group {
	display: flex;
	height: 34px;
	border-radius: 7px;
	border: 1px solid var(--border-strong);
	overflow: hidden;
}

.nav {
	display: flex;
	align-items: center;
	justify-content: center;
	min-width: 34px;
	padding: 0 6px;
}

.nav.today {
	padding: 0 14px;
	border-left: 1px solid var(--border-strong);
	border-right: 1px solid var(--border-strong);
}

.nav:hover {
	background: var(--bg-hover);
}

.icon-btn.active {
	color: var(--accent);
}

.cal-body {
	flex: 1;
	min-height: 0;
}

.arrange {
	width: 280px;
	flex-shrink: 0;
	display: flex;
	flex-direction: column;
	border-left: 1px solid var(--border);
}

.ar-head {
	display: flex;
	gap: 8px;
	padding: 20px 16px 4px;
	font-weight: 600;
}

.ar-hint {
	padding: 0 16px 10px;
	font-size: 12px;
	color: var(--text-3);
}

.ar-list {
	flex: 1;
	overflow: auto;
	padding: 0 8px 12px;
}

/* Room for the plan button, so it never covers the last row. */
.arrange.with-plan .ar-list {
	padding-bottom: 60px;
}

.ar-row {
	display: flex;
	align-items: flex-start;
	gap: 10px;
	padding: 9px 8px;
	border-radius: 6px;
	cursor: grab;
}

.ar-row:hover {
	background: var(--bg-hover);
}

.ar-row :deep(.cb) {
	margin-top: 2px;
}

.ar-text {
	min-width: 0;
}

.ar-title {
	overflow: hidden;
	text-overflow: ellipsis;
	white-space: nowrap;
}

.ar-list-name {
	font-size: 12px;
	color: var(--text-3);
}

.evp {
	width: min(320px, calc(100vw - 16px));
	padding: 14px 16px;
	background: var(--bg-elev);
	border-radius: 10px;
	box-shadow: var(--shadow);
	display: flex;
	flex-direction: column;
	gap: 8px;
	user-select: text;
}

.evp-cal {
	display: flex;
	align-items: center;
	gap: 8px;
	font-size: 12px;
	color: var(--text-3);
}

.evp-title {
	font-size: 16px;
	font-weight: 600;
	overflow-wrap: anywhere;
}

.evp-when {
	display: flex;
	align-items: center;
	gap: 6px;
	font-size: 13px;
	color: var(--text-2);
}

.evp-row {
	display: flex;
	align-items: flex-start;
	gap: 6px;
	font-size: 13px;
	color: var(--text-2);
	overflow-wrap: anywhere;
}

.evp-row svg {
	flex-shrink: 0;
	margin-top: 2px;
}

.evp-desc {
	max-height: 200px;
	overflow: auto;
	font-size: 13px;
	line-height: 1.45;
	white-space: pre-wrap;
	overflow-wrap: anywhere;
	color: var(--text-2);
	border-top: 1px solid var(--border);
	padding-top: 8px;
}

.evp-link {
	display: inline-flex;
	align-items: center;
	gap: 6px;
	font-size: 13px;
	color: var(--accent);
}

.evp-title.archived {
	color: var(--text-3);
	text-decoration: line-through;
}

.evp-actions {
	display: flex;
	justify-content: flex-end;
	padding-top: 6px;
	border-top: 1px solid var(--border);
}

.evp-actions .btn {
	display: inline-flex;
	align-items: center;
	gap: 6px;
}

.add-pop {
	width: min(380px, calc(100vw - 16px));
	padding: 8px;
	background: var(--bg-elev);
	border-radius: 10px;
	box-shadow: var(--shadow);
}

.sheet-backdrop {
	position: absolute;
	inset: 0;
	z-index: 20;
	background: rgba(0, 0, 0, 0.4);
	animation: fade 0.18s ease-out;
}

.cal-side.sheet {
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

/* Phones: the toolbar wraps under the title. The spacer becomes the line
   break, and the more button stays on the title row. */
@media (max-width: 767px) {
	.head {
		flex-wrap: wrap;
		row-gap: 6px;
		height: auto;
		padding: 8px 8px 8px 6px;
	}

	h1 {
		flex: 1;
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		font-size: 20px;
	}

	.spacer {
		order: 1;
		flex-basis: 100%;
		height: 0;
	}

	.hbtn,
	.nav-group {
		order: 2;
		height: 38px;
	}

	.hbtn.square {
		width: 38px;
	}

	.add {
		margin-left: 6px;
	}

	.nav-group {
		margin-left: auto;
	}

	.nav {
		min-width: 40px;
	}

	.side-row {
		height: 42px;
	}

	.plan-btn {
		right: 12px;
		width: 44px;
		height: 44px;
	}
}

@media (hover: none) {
	.sub-edit {
		display: inline-flex;
	}
}
</style>
