<script setup lang="ts">
import {computed, ref} from 'vue'
import {AlarmClock, CalendarPlus, ChevronLeft, ChevronRight, Clock, Flag, Moon, Repeat, Sun, Sunrise, X} from 'lucide-vue-next'
import type {Reminder, Task} from '@/api/types'
import {
	addDays, addMonths, dateKey, fmtMonthYear, fmtWeekdayNarrow, getSchedule, isSameDay, minutesOfDay,
	isDeadlineMode, schedulePatch, startOfDay, startOfMonth, startOfWeek, withMinutes,
} from '@/lib/dates'
import {t, type MessageKey} from '@/lib/i18n'
import {prefs} from '@/lib/prefs'
import {leadLabel} from '@/lib/reminderNotifier'
import {describeRepeat, matchPreset, parseRepeat, PRESETS, presetLabel, presetSpec, repeatPatch, type RepeatPreset, type RepeatSpec} from '@/lib/repeat'
import type {TaskPatch} from '@/stores/data'
import RepeatEditor from './RepeatEditor.vue'

const props = defineProps<{task?: Task | null}>()
const emit = defineEmits<{apply: [TaskPatch], close: []}>()

const s = props.task ? getSchedule(props.task) : null
const today = startOfDay(new Date())

const tab = ref<'date' | 'duration'>(s?.end && !s.allDay ? 'duration' : 'date')
const day = ref<Date | null>(s ? startOfDay(s.date) : null)
const month = ref<Date>(startOfMonth(s?.date ?? today))
const toHHMM = (d: Date) => `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
const time = ref(s && !s.allDay && !s.end ? toHHMM(s.date) : '')
const startTime = ref(s && !s.allDay ? toHHMM(s.start) : nextHalfHour())
const endTime = ref(s?.end && !s.allDay ? toHHMM(s.end) : addHour(startTime.value))
const endDay = ref<Date | null>(s?.end ? startOfDay(s.end) : null)

function nextHalfHour() {
	const now = new Date()
	const m = Math.ceil((minutesOfDay(now) + 1) / 30) * 30
	return `${String(Math.floor(m / 60) % 24).padStart(2, '0')}:${String(m % 60).padStart(2, '0')}`
}

function addHour(hhmm: string) {
	const [h, m] = hhmm.split(':').map(Number)
	return `${String(Math.min(23, h + 1)).padStart(2, '0')}:${String(m).padStart(2, '0')}`
}

function parseHHMM(v: string): number | null {
	const m = v.match(/^(\d{1,2}):(\d{2})$/)
	return m ? parseInt(m[1], 10) * 60 + parseInt(m[2], 10) : null
}

// ---- reminders ----
type RemKey = 'none' | 'ontime' | 'm5' | 'm30' | 'h1' | 'd1' | 'day9' | 'dayBefore9'
const ALL_DAY_9 = -(14 * 3600 + 59 * 60)
const REM: Record<RemKey, {period: number, label: MessageKey}> = {
	none: {period: NaN, label: 'remNone'},
	ontime: {period: 0, label: 'remOnTime'},
	m5: {period: -300, label: 'remBefore5m'},
	m30: {period: -1800, label: 'remBefore30m'},
	h1: {period: -3600, label: 'remBefore1h'},
	d1: {period: -86400, label: 'remBefore1d'},
	day9: {period: ALL_DAY_9, label: 'remDay9'},
	dayBefore9: {period: ALL_DAY_9 - 86400, label: 'remDayBefore9'},
}

const isAllDay = computed(() => tab.value === 'date' && !time.value)
const remOptions = computed<RemKey[]>(() => isAllDay.value ? ['none', 'day9', 'dayBefore9'] : ['none', 'ontime', 'm5', 'm30', 'h1', 'd1'])

function initialReminder(): RemKey {
	const r = props.task?.reminders?.[0]
	if (!r || !['due_date', 'start_date', 'end_date'].includes(r.relative_to ?? '')) return 'none'
	const found = (Object.keys(REM) as RemKey[]).find(k => REM[k].period === r.relative_period)
	return found ?? 'none'
}
const reminder = ref<RemKey>(initialReminder())

/** Without a reminder of its own the task uses Settings > Notifications > Default reminder. */
function remLabel(k: RemKey): string {
	if (k !== 'none') return t(REM[k].label)
	return t('remDefault', {when: isAllDay.value ? t('remDay9') : leadLabel(prefs.reminderLeadMinutes)})
}

// Deadline mode: shown as it applies to the task; saved only when it differs from Settings.
const deadline = ref(isDeadlineMode(props.task ?? {}))
const extraReminders: Reminder[] = (props.task?.reminders ?? []).slice(1)

// ---- repeat ----
const repeatSpec = ref<RepeatSpec | null>(parseRepeat(props.task))
// Untouched repeats are left as stored, so legacy repeat_after values survive a date change.
const repeatDirty = ref(false)
const editingRepeat = ref(false)
const anchorDay = computed(() => day.value ?? today)
const repeatChoice = computed<RepeatPreset | 'custom' | 'edit'>({
	get: () => matchPreset(repeatSpec.value) ?? 'custom',
	set: v => {
		if (v === 'edit') {
			editingRepeat.value = true
		} else if (v !== 'custom') {
			repeatSpec.value = presetSpec(v)
			repeatDirty.value = true
		}
	},
})

// Whether calendars show all upcoming repeats, not just the next one.
const showOccurrences = ref(!!props.task?.show_future_occurrences)

function saveRepeat(spec: RepeatSpec) {
	repeatSpec.value = spec
	repeatDirty.value = true
	editingRepeat.value = false
}

// ---- calendar grid ----
const weeks = computed(() => {
	const first = startOfWeek(month.value)
	return Array.from({length: 6}, (_, w) => Array.from({length: 7}, (_, d) => addDays(first, w * 7 + d)))
})
const weekdayLabels = computed(() => weeks.value[0].map(d => fmtWeekdayNarrow(d)))

function pick(d: Date) {
	day.value = d
	endDay.value = null
	if (d.getMonth() !== month.value.getMonth()) month.value = startOfMonth(d)
}

function quick(kind: 'today' | 'tomorrow' | 'week' | 'month' | 'tonight') {
	if (kind === 'today') day.value = today
	if (kind === 'tomorrow') day.value = addDays(today, 1)
	if (kind === 'week') day.value = addDays(startOfWeek(today, 1), 7)
	if (kind === 'month') day.value = addMonths(today, 1)
	if (kind === 'tonight') {
		day.value = today
		tab.value = 'date'
		time.value = '20:00'
	}
	month.value = startOfMonth(day.value!)
	if (kind !== 'tonight') apply()
}

function buildPatch(): TaskPatch {
	const d = day.value
	let sched
	if (!d) {
		sched = schedulePatch(null, false)
	} else if (tab.value === 'duration') {
		const sm = parseHHMM(startTime.value) ?? 9 * 60
		let em = parseHHMM(endTime.value) ?? sm + 60
		const start = withMinutes(d, sm)
		let end = withMinutes(endDay.value ?? d, em)
		if (end <= start) {
			em = sm + 60
			end = withMinutes(d, em)
		}
		sched = schedulePatch(start, false, end)
	} else if (time.value) {
		sched = schedulePatch(withMinutes(d, parseHHMM(time.value) ?? 0), false)
	} else {
		sched = schedulePatch(d, true)
	}
	const rem = REM[reminder.value]
	let reminders: Reminder[] = extraReminders
	if (d && reminder.value !== 'none' && remOptions.value.includes(reminder.value)) {
		// An event reminds relative to its start (or its end with "Use end time for events"):
		// its due date may be the end, as CalDAV and other apps store it.
		const relativeTo = tab.value === 'duration' ? (prefs.showEndTime ? 'end_date' : 'start_date') : 'due_date'
		reminders = [{relative_to: relativeTo, relative_period: rem.period}, ...extraReminders]
	} else if (!d) {
		reminders = []
	}
	const spec = repeatSpec.value
	// An nth-weekday rule is pinned to the date, so it follows a date change.
	const rebuild = repeatDirty.value || (spec && !spec.raw && spec.freq === 'MONTHLY' && spec.monthMode === 'nth')
	const rep = !d ? repeatPatch(null, today) : rebuild ? repeatPatch(spec, d) : {}
	const occ = showOccurrences.value && !!d && !!spec
	const occPatch = occ !== !!props.task?.show_future_occurrences ? {show_future_occurrences: occ} : {}
	const dl = deadline.value === prefs.deadlineMode ? null : deadline.value
	const dlPatch = dl !== (props.task?.deadline_mode ?? null) ? {deadline_mode: dl} : {}
	return {...sched, reminders, ...rep, ...occPatch, ...dlPatch}
}

function apply() {
	emit('apply', buildPatch())
	emit('close')
}

function clear() {
	emit('apply', {
		...schedulePatch(null, false), reminders: [], ...repeatPatch(null, today),
		...(props.task?.show_future_occurrences ? {show_future_occurrences: false} : {}),
	})
	emit('close')
}
</script>

<template>
	<div v-if="editingRepeat" class="dp">
		<RepeatEditor :spec="repeatSpec" :anchor="anchorDay" @save="saveRepeat" @cancel="editingRepeat = false" />
	</div>
	<div v-else class="dp" @keydown.enter.prevent="apply">
		<div class="tabs">
			<button :class="{on: tab === 'date'}" @click="tab = 'date'">{{ t('date') }}</button>
			<button :class="{on: tab === 'duration'}" @click="tab = 'duration'">{{ t('duration') }}</button>
		</div>

		<div class="quick">
			<button :title="t('today')" @click="quick('today')"><Sun :size="18" /></button>
			<button :title="t('tomorrow')" @click="quick('tomorrow')"><Sunrise :size="18" /></button>
			<button :title="t('nextWeek')" @click="quick('week')"><span class="plus7">+7</span></button>
			<button :title="t('nextMonth')" @click="quick('month')"><CalendarPlus :size="18" /></button>
			<button title="20:00" @click="quick('tonight')"><Moon :size="18" /></button>
		</div>

		<div class="cal-head">
			<span class="month">{{ fmtMonthYear(month) }}</span>
			<div>
				<button class="icon-btn sm" @click="month = addMonths(month, -1)"><ChevronLeft :size="16" /></button>
				<button class="icon-btn sm" @click="month = startOfMonth(today)">•</button>
				<button class="icon-btn sm" @click="month = addMonths(month, 1)"><ChevronRight :size="16" /></button>
			</div>
		</div>
		<div class="grid">
			<span v-for="(w, i) in weekdayLabels" :key="'w' + i" class="wd">{{ w }}</span>
			<template v-for="week in weeks" :key="dateKey(week[0])">
				<button
					v-for="d in week"
					:key="dateKey(d)"
					class="day"
					:class="{other: d.getMonth() !== month.getMonth(), today: isSameDay(d, today), sel: isSameDay(d, day)}"
					@click="pick(d)"
					@dblclick="pick(d); apply()"
				>{{ d.getDate() }}</button>
			</template>
		</div>

		<div class="rows">
			<template v-if="tab === 'date'">
				<label class="row">
					<Clock :size="16" />
					<span class="row-label">{{ t('time') }}</span>
					<input v-model="time" type="time" class="time" step="300">
					<button v-if="time" class="x" @click.prevent="time = ''"><X :size="14" /></button>
				</label>
			</template>
			<template v-else>
				<label class="row">
					<Clock :size="16" />
					<span class="row-label">{{ t('start') }}</span>
					<input v-model="startTime" type="time" class="time" step="300" @change="parseHHMM(endTime)! <= parseHHMM(startTime)! && (endTime = addHour(startTime))">
				</label>
				<label class="row">
					<span style="width:16px" />
					<span class="row-label">{{ t('end') }}</span>
					<input v-model="endTime" type="time" class="time" step="300">
				</label>
			</template>
			<label class="row">
				<AlarmClock :size="16" />
				<span class="row-label">{{ t('reminder') }}</span>
				<select v-model="reminder" class="sel">
					<option v-for="k in remOptions" :key="k" :value="k">{{ remLabel(k) }}</option>
				</select>
			</label>
			<label class="row">
				<Repeat :size="16" />
				<span class="row-label">{{ t('repeat') }}</span>
				<select v-model="repeatChoice" class="sel" :title="describeRepeat(repeatSpec, anchorDay)">
					<option v-for="p in PRESETS" :key="p" :value="p">{{ presetLabel(p, anchorDay) }}</option>
					<option v-if="repeatChoice === 'custom'" value="custom">{{ describeRepeat(repeatSpec, anchorDay) }}</option>
					<option value="edit">{{ t('repCustomEdit') }}</option>
				</select>
			</label>
			<label v-if="repeatSpec" class="row occ-row" :title="t('repShowOccurrencesHint')">
				<input v-model="showOccurrences" type="checkbox" class="occ-check">
				<span class="row-label">{{ t('repShowOccurrences') }}</span>
			</label>
			<label v-if="day" class="row occ-row" :title="t('deadlineModeTaskHint')">
				<input v-model="deadline" type="checkbox" class="occ-check">
				<Flag :size="14" class="dl-icon" />
				<span class="row-label">{{ t('deadlineMode') }}</span>
			</label>
		</div>

		<div class="actions">
			<button class="btn" @click="clear">{{ t('clear') }}</button>
			<button class="btn primary" @click="apply">{{ t('ok') }}</button>
		</div>
	</div>
</template>

<style scoped>
.dp {
	width: 272px;
	padding: 12px;
	background: var(--bg-elev);
	border-radius: 10px;
	box-shadow: var(--shadow);
	user-select: none;
}

.tabs {
	display: flex;
	padding: 3px;
	border-radius: 7px;
	background: var(--bg-input);
}

.tabs button {
	flex: 1;
	height: 26px;
	border-radius: 5px;
	color: var(--text-3);
	font-size: 13px;
}

.tabs button.on {
	background: var(--bg-active);
	color: var(--text);
}

.quick {
	display: flex;
	justify-content: space-around;
	margin: 10px 0 4px;
}

.quick button {
	display: flex;
	align-items: center;
	justify-content: center;
	width: 36px;
	height: 32px;
	border-radius: 6px;
	color: var(--text-2);
}

.quick button:hover {
	background: var(--bg-hover);
	color: var(--accent);
}

.plus7 {
	font-size: 12px;
	font-weight: 700;
	border: 1.5px solid currentColor;
	border-radius: 4px;
	padding: 0 2px;
}

.cal-head {
	display: flex;
	align-items: center;
	justify-content: space-between;
	margin: 6px 2px;
}

.month {
	font-weight: 600;
	text-transform: capitalize;
}

.icon-btn.sm {
	width: 24px;
	height: 24px;
}

.grid {
	display: grid;
	grid-template-columns: repeat(7, 1fr);
	row-gap: 2px;
	text-align: center;
}

.wd {
	font-size: 11px;
	color: var(--text-3);
	padding: 4px 0;
	text-transform: uppercase;
}

.day {
	height: 30px;
	width: 30px;
	margin: 0 auto;
	border-radius: 50%;
	font-size: 13px;
}

.day:hover {
	background: var(--bg-hover);
}

.day.other {
	color: var(--text-4);
}

.day.today {
	color: var(--accent);
	font-weight: 700;
}

.day.sel {
	background: var(--accent);
	color: #fff;
}

.rows {
	margin-top: 8px;
	border-top: 1px solid var(--border);
	padding-top: 6px;
}

.row {
	display: flex;
	align-items: center;
	gap: 10px;
	height: 34px;
	color: var(--text-2);
}

.row-label {
	flex: 1;
}

.occ-row {
	height: 28px;
	font-size: 13px;
}

.dl-icon {
	color: var(--text-3);
}

.occ-check {
	width: 16px;
	margin: 0;
	accent-color: var(--accent);
}

.time,
.sel {
	height: 28px;
	padding: 0 6px;
	border-radius: 5px;
	border: 1px solid var(--border-strong);
	background: var(--bg-input);
	color: var(--text);
	outline: none;
	max-width: 150px;
}

.x {
	color: var(--text-3);
	display: flex;
}

.actions {
	display: flex;
	justify-content: flex-end;
	gap: 8px;
	margin-top: 10px;
}

.actions .btn {
	height: 30px;
	padding: 0 18px;
}
</style>
