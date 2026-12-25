<script setup lang="ts">
import {computed, nextTick, onBeforeUnmount, onMounted, ref, watch} from 'vue'
import {useRouter} from 'vue-router'
import {CalendarArrowUp, Lock, LockOpen, MessageSquare, Plus, RefreshCw, Sparkles, X} from 'lucide-vue-next'
import SettingSelect from '@/components/settings/SettingSelect.vue'
import {conflicts, MAX_LENGTH, MIN_LENGTH, STEP, type Block} from '@/lib/ai/planner'
import {fmtLongDate, fmtMinutes} from '@/lib/dates'
import {chatAvailable, geminiAvailable} from '@/lib/features'
import {undo} from '@/lib/history'
import {t} from '@/lib/i18n'
import {prefs} from '@/lib/prefs'
import {level, PRIORITY_COLORS} from '@/lib/tasks'
import {toast} from '@/lib/toast'
import {openSettings, openTaskDrawer, ui} from '@/lib/ui'
import {isMobile} from '@/lib/viewport'
import {useAi} from '@/stores/ai'
import {useCalendars} from '@/stores/calendars'
import {useData} from '@/stores/data'

const ai = useAi()
const data = useData()
const calendars = useCalendars()
const router = useRouter()

/** Pixels per minute on the timeline. */
const SCALE = 1.2

const loading = ref(true)
const accepting = ref(false)
const gridEl = ref<HTMLElement | null>(null)
const bodyEl = ref<HTMLElement | null>(null)

const nowTimer = window.setInterval(() => {
	ai.now = new Date()
}, 60_000)

onMounted(async () => {
	ai.loadStatus()
	await ai.openPlan()
	loading.value = false
	await nextTick()
	const first = Math.min(prefs.planStart, ...ai.plan.blocks.map(b => b.start))
	// On phones the timeline scrolls together with the options below it.
	const scroller = isMobile.value ? bodyEl.value : gridEl.value
	scroller?.scrollTo({top: (first - range.value.start) * SCALE - 12})
})
// The settings dialog may have saved or removed the key.
watch(() => ui.settings, () => ai.loadStatus())

onBeforeUnmount(() => {
	clearInterval(nowTimer)
	endDrag()
	calendars.leave()
})

const time = (minutes: number) => fmtMinutes(minutes, ai.day)
const length = (minutes: number) => {
	const h = Math.floor(minutes / 60)
	const m = minutes % 60
	return [h ? t('planHours', {n: h}) : '', m || !h ? t('minutesShort', {n: m}) : ''].filter(Boolean).join(' ')
}

const task = (id: number) => data.tasks.get(id)

const range = computed(() => {
	const all = [...ai.busy, ...ai.plan.blocks.map(b => ({start: b.start, end: b.start + b.length}))]
	const start = Math.min(prefs.planStart, ...all.map(b => b.start))
	const end = Math.max(prefs.planEnd, ...all.map(b => b.end))
	return {start: Math.floor(start / 60) * 60, end: Math.min(1440, Math.ceil(end / 60) * 60)}
})
const hourLines = computed(() => {
	const out = []
	for (let m = range.value.start; m <= range.value.end; m += 60) out.push(m)
	return out
})
const box = (start: number, len: number) => ({top: `${(start - range.value.start) * SCALE}px`, height: `${Math.max(len * SCALE - 2, 16)}px`})
const nowLine = computed(() => {
	const m = ai.now.getHours() * 60 + ai.now.getMinutes()
	return ai.offset === 0 && m >= range.value.start && m <= range.value.end ? (m - range.value.start) * SCALE : null
})

/** Meetings that overlap share the width. */
const busyBoxes = computed(() => {
	const ends: number[] = []
	const placed = ai.busy.map(b => {
		let lane = ends.findIndex(end => end <= b.start)
		if (lane < 0) lane = ends.length
		ends[lane] = b.end
		return {b, lane}
	})
	const lanes = Math.max(1, ends.length)
	return placed.map(({b, lane}) => ({
		...b,
		style: {...box(b.start, b.end - b.start), left: `${lane / lanes * 100}%`, width: `calc(${100 / lanes}% - 4px)`, '--c': b.color || 'var(--accent)'},
	}))
})

const timeOptions = (from: number, to: number) => {
	const out = []
	for (let m = from; m <= to; m += 30) out.push({value: m, label: time(m)})
	return out
}
const startOptions = computed(() => timeOptions(0, prefs.planEnd - 60))
const endOptions = computed(() => timeOptions(prefs.planStart + 60, 1410))
const gapOptions = computed(() => [0, 5, 10, 15, 30].map(n => ({value: n, label: n ? t('minutesShort', {n}) : t('none')})))
watch(() => [prefs.planStart, prefs.planEnd, prefs.planGap], () => ai.planByRules())

const unavailable = computed(() => calendars.subscriptions.filter(s => calendars.problems.has(s.id)).map(s => s.title))

// ---- dragging blocks ----

const drag = ref<{id: number, mode: 'move' | 'resize', start: number, length: number} | null>(null)
let origin: {y: number, start: number, length: number, moved: boolean} | null = null

const shownBlocks = computed(() => ai.plan.blocks.map(b => drag.value?.id === b.taskId ? {...b, start: drag.value.start, length: drag.value.length} : b))

function onDown(e: PointerEvent, b: Block, mode: 'move' | 'resize') {
	if (e.button !== 0) return
	e.preventDefault()
	;(e.currentTarget as HTMLElement).closest<HTMLElement>('.block')?.focus()
	origin = {y: e.clientY, start: b.start, length: b.length, moved: false}
	drag.value = {id: b.taskId, mode, start: b.start, length: b.length}
	window.addEventListener('pointermove', onMove)
	window.addEventListener('pointerup', onUp)
	window.addEventListener('pointercancel', endDrag)
}

function onMove(e: PointerEvent) {
	if (!origin || !drag.value) return
	if (Math.abs(e.clientY - origin.y) > 4) origin.moved = true
	const delta = Math.round((e.clientY - origin.y) / SCALE / STEP) * STEP
	if (drag.value.mode === 'move') drag.value.start = limitStart(origin.start + delta, origin.length)
	else drag.value.length = limitLength(origin.start, origin.length + delta)
}

function onUp() {
	const d = drag.value
	const o = origin
	endDrag()
	if (!d || !o) return
	if (!o.moved) {
		if (d.mode === 'move') openTaskDrawer(d.id)
	} else if (d.start !== o.start || d.length !== o.length) {
		ai.change(d.id, {start: d.start, length: d.length})
	}
}

function endDrag() {
	origin = null
	drag.value = null
	window.removeEventListener('pointermove', onMove)
	window.removeEventListener('pointerup', onUp)
	window.removeEventListener('pointercancel', endDrag)
}

const limitStart = (start: number, len: number) => Math.min(1440 - len, Math.max(0, start))
const limitLength = (start: number, len: number) => Math.min(MAX_LENGTH, 1440 - start, Math.max(MIN_LENGTH, len))

function onBlockKey(e: KeyboardEvent, b: Block) {
	if (e.target !== e.currentTarget) return
	const step = e.key === 'ArrowDown' ? STEP : e.key === 'ArrowUp' ? -STEP : 0
	if (step && e.shiftKey) ai.change(b.taskId, {length: limitLength(b.start, b.length + step)})
	else if (step) ai.change(b.taskId, {start: limitStart(b.start + step, b.length)})
	else if (e.key === 'Enter') openTaskDrawer(b.taskId)
	else if (e.key === 'Delete' || e.key === 'Backspace') ai.takeOut(b.taskId)
	else return
	e.preventDefault()
	e.stopPropagation()
}

// ---- side panel ----

const wishes = computed(() => [t('planWishEnergy'), t('planWishDeep'), t('planWishShort')])

function useWish(text: string) {
	ai.wish = text
	ai.planWithGemini()
}

function add(id: number) {
	query.value = ''
	if (!ai.putIn(id)) toast(t('planNoRoom'))
}

const query = ref('')
const found = computed(() => {
	const q = query.value.trim().toLowerCase()
	if (!q) return []
	const planned = new Set([...ai.plan.blocks.map(b => b.taskId), ...ai.plan.left, ...ai.busy.map(b => b.taskId)])
	return data.openTasks.filter(x => !planned.has(x.id) && x.title.toLowerCase().includes(q)).slice(0, 6)
})

const undoAction = {label: t('undo'), run: () => { undo() }}

async function accept() {
	accepting.value = true
	try {
		const n = await ai.acceptPlan()
		if (n) toast(t('planAccepted', {n}), undoAction, 8000)
	} finally {
		accepting.value = false
	}
}

async function postpone() {
	const n = await ai.postponeLeft()
	if (n) toast(t('planPostponed', {n}), undoAction, 8000)
}
</script>

<template>
	<div class="plan">
		<header class="head">
			<div class="title">
				<h1>{{ t('planMyDay') }}</h1>
				<span class="muted">{{ fmtLongDate(ai.day) }}</span>
			</div>
			<div class="seg">
				<button :class="{on: ai.offset === 0}" :aria-pressed="ai.offset === 0" @click="ai.setOffset(0)">{{ t('today') }}</button>
				<button :class="{on: ai.offset === 1}" :aria-pressed="ai.offset === 1" @click="ai.setOffset(1)">{{ t('tomorrow') }}</button>
			</div>
			<span class="spacer" />
			<button v-if="chatAvailable" class="icon-btn" :title="t('aiChat')" :aria-label="t('aiChat')" @click="router.push('/chat')"><MessageSquare :size="17" /></button>
			<button class="btn" :title="t('planAgainHint')" @click="ai.planByRules()"><RefreshCw :size="14" /> {{ t('planAgain') }}</button>
			<button class="btn primary" :disabled="!ai.plan.blocks.length || accepting || ai.planning" @click="accept">{{ t('planAccept') }}</button>
		</header>

		<div v-if="loading" class="loading muted">{{ t('planLoading') }}</div>
		<div v-else ref="bodyEl" class="body">
			<div ref="gridEl" class="timeline">
				<div class="grid" :style="{height: `${(range.end - range.start) * SCALE}px`}">
					<div v-for="m in hourLines" :key="m" class="hour" :style="{top: `${(m - range.start) * SCALE}px`}"><span>{{ time(m) }}</span></div>
					<div class="off" :style="{top: 0, height: `${(prefs.planStart - range.start) * SCALE}px`}" />
					<div class="off" :style="{top: `${(prefs.planEnd - range.start) * SCALE}px`, bottom: 0}" />
					<div class="lane">
						<component
							:is="b.taskId ? 'button' : 'div'"
							v-for="b in busyBoxes"
							:key="b.key"
							class="busy"
							:style="b.style"
							:title="`${time(b.start)}–${time(b.end)} ${b.title}`"
							@click="b.taskId && openTaskDrawer(b.taskId)"
						>
							<b>{{ b.title }}</b> <span>{{ time(b.start) }}–{{ time(b.end) }}</span>
						</component>
						<div
							v-for="b in shownBlocks"
							:key="b.taskId"
							class="block"
							:class="{dragging: drag?.id === b.taskId, small: b.length < 45, conflict: conflicts(b, ai.plan, ai.busy)}"
							:style="{...box(b.start, b.length), '--p': PRIORITY_COLORS[level(task(b.taskId)?.priority)]}"
							tabindex="0"
							role="group"
							:aria-label="`${task(b.taskId)?.title}, ${time(b.start)}–${time(b.start + b.length)}`"
							:title="t('planBlockHint')"
							@pointerdown="onDown($event, b, 'move')"
							@keydown="onBlockKey($event, b)"
						>
							<div class="text">
								<div class="name">{{ task(b.taskId)?.title }}</div>
								<div class="meta">{{ time(b.start) }}–{{ time(b.start + b.length) }}<template v-if="b.reason"> · {{ b.reason }}</template></div>
							</div>
							<button class="tool" :class="{set: b.locked}" :title="t(b.locked ? 'planUnlock' : 'planLock')" :aria-label="t(b.locked ? 'planUnlock' : 'planLock')" @pointerdown.stop @click="ai.change(b.taskId, {locked: !b.locked})">
								<Lock v-if="b.locked" :size="13" /><LockOpen v-else :size="13" />
							</button>
							<button class="tool" :title="t('planTakeOut')" :aria-label="t('planTakeOut')" @pointerdown.stop @click="ai.takeOut(b.taskId)"><X :size="14" /></button>
							<div class="resize" @pointerdown.stop="onDown($event, b, 'resize')" />
						</div>
						<div v-if="nowLine !== null" class="now" :style="{top: `${nowLine}px`}" />
					</div>
				</div>
			</div>

			<aside class="side">
				<p class="load" :class="{over: ai.plannedMinutes > ai.free}">
					{{ t('planLoad', {planned: length(ai.plannedMinutes), free: length(ai.free)}) }}
				</p>
				<p v-if="unavailable.length" class="warn">{{ t('planCalendarMissing', {names: unavailable.join(', ')}) }}</p>

				<section v-if="ai.hasKey" class="ask">
					<form @submit.prevent="ai.planWithGemini()">
						<textarea v-model="ai.wish" class="input" rows="2" maxlength="500" :placeholder="t('planWishPlaceholder')" :aria-label="t('planWishPlaceholder')" @keydown.enter.exact.prevent="ai.planWithGemini()" />
						<button class="btn primary" :disabled="ai.planning"><Sparkles :size="14" /> {{ t(ai.planning ? 'planThinking' : 'planWithGemini') }}</button>
					</form>
					<div class="chips">
						<button v-for="w in wishes" :key="w" class="chip" :disabled="ai.planning" @click="useWish(w)">{{ w }}</button>
					</div>
					<p v-if="ai.planError" class="warn" role="alert">{{ ai.planError }}</p>
					<p v-if="ai.summary" class="summary" role="status">{{ ai.summary }}</p>
				</section>
				<p v-else-if="!geminiAvailable" class="muted hint">{{ t('planByRules') }}</p>
				<p v-else class="muted hint">
					{{ t('planNoKey') }}
					<button class="link" @click="openSettings('aiFeatures')">{{ t('aiAddKey') }}</button>
				</p>

				<section>
					<div class="sec-head">
						<h2>{{ t('planLeft') }} <span class="muted">{{ ai.plan.left.length || '' }}</span></h2>
						<button v-if="ai.offset === 0 && ai.plan.left.length" class="link" @click="postpone"><CalendarArrowUp :size="13" /> {{ t('planPostpone') }}</button>
					</div>
					<div v-for="id in ai.plan.left" :key="id" class="left-row">
						<button class="left-name" @click="openTaskDrawer(id)">{{ task(id)?.title }}</button>
						<button class="icon-btn small" :title="t('planPutIn')" :aria-label="`${t('planPutIn')}: ${task(id)?.title}`" @click="add(id)"><Plus :size="15" /></button>
					</div>
					<p v-if="!ai.plan.left.length" class="muted hint">{{ t(ai.plan.blocks.length ? 'planAllIn' : 'planNothing') }}</p>
					<input v-model="query" class="input" :placeholder="t('planAddOther')" :aria-label="t('planAddOther')">
					<div v-for="x in found" :key="x.id" class="left-row">
						<button class="left-name" @click="add(x.id)">{{ x.title }}</button>
						<button class="icon-btn small" :title="t('planPutIn')" :aria-label="`${t('planPutIn')}: ${x.title}`" @click="add(x.id)"><Plus :size="15" /></button>
					</div>
				</section>

				<section class="opts">
					<div><span>{{ t('planFrom') }}</span><SettingSelect v-model="prefs.planStart" :options="startOptions" /></div>
					<div><span>{{ t('planTo') }}</span><SettingSelect v-model="prefs.planEnd" :options="endOptions" /></div>
					<div><span>{{ t('planPause') }}</span><SettingSelect v-model="prefs.planGap" :options="gapOptions" /></div>
				</section>
			</aside>
		</div>
	</div>
</template>

<style scoped>
.plan {
	display: flex;
	flex-direction: column;
	height: 100%;
}

.head {
	display: flex;
	align-items: center;
	gap: 10px;
	padding: 14px 20px 12px;
	border-bottom: 1px solid var(--border);
}

.title {
	display: flex;
	align-items: baseline;
	gap: 10px;
	min-width: 0;
	white-space: nowrap;
}

h1 {
	margin: 0;
	font-size: 18px;
	font-weight: 600;
}

h2 {
	margin: 0;
	font-size: 13px;
	font-weight: 600;
}

.muted {
	color: var(--text-3);
}

.spacer {
	flex: 1;
}

.seg {
	display: flex;
	margin-left: 6px;
	padding: 2px;
	border-radius: 7px;
	background: var(--bg-input);
}

.seg button {
	height: 26px;
	padding: 0 12px;
	border-radius: 5px;
	color: var(--text-2);
	font-size: 13px;
}

.seg .on {
	background: var(--bg-elev);
	color: var(--text);
}

.btn:disabled,
.chip:disabled {
	opacity: 0.5;
	cursor: default;
}

.loading {
	margin: auto;
}

.body {
	display: flex;
	flex: 1;
	min-height: 0;
}

.timeline {
	flex: 1;
	min-width: 0;
	overflow-y: auto;
	padding: 14px 20px 20px;
}

.grid {
	position: relative;
}

.hour {
	position: absolute;
	left: 0;
	right: 0;
	border-top: 1px solid var(--grid-line);
}

.hour span {
	position: absolute;
	top: -8px;
	padding-right: 8px;
	background: var(--bg);
	color: var(--text-3);
	font-size: 11px;
}

.off {
	position: absolute;
	left: 60px;
	right: 0;
	background: var(--bg-hover);
	opacity: 0.45;
	pointer-events: none;
}

.lane {
	position: absolute;
	inset: 0 0 0 60px;
}

.busy {
	position: absolute;
	overflow: hidden;
	padding: 2px 8px;
	border-radius: 5px;
	background: color-mix(in srgb, var(--c) 16%, var(--bg));
	color: var(--text-2);
	font-size: 12px;
	line-height: 16px;
	text-align: left;
	white-space: nowrap;
	text-overflow: ellipsis;
}

.busy b {
	font-weight: 500;
}

.busy span {
	color: var(--text-3);
}

.block {
	position: absolute;
	left: 0;
	right: 4px;
	display: flex;
	align-items: flex-start;
	gap: 2px;
	overflow: hidden;
	padding: 4px 6px 4px 12px;
	border: 1px solid var(--accent);
	border-radius: 6px;
	background: color-mix(in srgb, var(--accent) 14%, var(--bg-elev));
	cursor: grab;
	touch-action: none;
	user-select: none;
}

.block::before {
	content: '';
	position: absolute;
	inset: 4px auto 4px 4px;
	width: 3px;
	border-radius: 2px;
	background: var(--p);
}

.block:focus-visible {
	outline: 2px solid var(--accent);
	outline-offset: 1px;
}

.block.dragging {
	z-index: 2;
	cursor: grabbing;
	box-shadow: var(--shadow);
}

.block.conflict {
	border-color: var(--danger);
}

.text {
	flex: 1;
	min-width: 0;
	line-height: 17px;
}

.name,
.meta {
	overflow: hidden;
	text-overflow: ellipsis;
	white-space: nowrap;
}

.name {
	font-size: 13px;
}

.meta {
	color: var(--text-3);
	font-size: 11px;
}

.small .text {
	display: flex;
	gap: 8px;
}

.small .name {
	flex-shrink: 1;
}

.small {
	padding-top: 0;
	padding-bottom: 0;
	align-items: center;
}

.tool {
	display: flex;
	flex-shrink: 0;
	padding: 2px;
	border-radius: 4px;
	color: var(--text-3);
	opacity: 0;
}

.tool.set,
.block:hover .tool,
.block:focus-within .tool {
	opacity: 1;
}

.tool:hover {
	color: var(--text);
}

.resize {
	position: absolute;
	inset: auto 0 0;
	height: 6px;
	cursor: ns-resize;
}

.now {
	position: absolute;
	left: -6px;
	right: 0;
	border-top: 2px solid var(--now);
	pointer-events: none;
}

.side {
	display: flex;
	flex-direction: column;
	gap: 18px;
	width: 320px;
	flex-shrink: 0;
	overflow-y: auto;
	padding: 16px 18px;
	border-left: 1px solid var(--border);
}

.side p {
	margin: 0;
	font-size: 13px;
	line-height: 1.45;
}

.load.over,
.side .warn {
	color: var(--danger);
}

.ask form {
	display: flex;
	flex-direction: column;
	gap: 8px;
}

textarea.input {
	height: auto;
	padding: 8px 10px;
	resize: none;
}

.ask .btn {
	justify-content: center;
}

.chips {
	display: flex;
	flex-wrap: wrap;
	gap: 6px;
	margin-top: 8px;
}

.chip {
	padding: 3px 10px;
	border: 1px solid var(--border-strong);
	border-radius: 12px;
	color: var(--text-2);
	font-size: 12px;
}

.chip:hover:not(:disabled) {
	background: var(--bg-hover);
}

.side .summary,
.ask .warn {
	margin-top: 10px;
}

.link {
	display: inline-flex;
	align-items: center;
	gap: 4px;
	color: var(--accent);
	font-size: 12px;
}

.sec-head {
	display: flex;
	align-items: center;
	justify-content: space-between;
	margin-bottom: 6px;
}

.left-row {
	display: flex;
	align-items: center;
	gap: 4px;
	min-height: 32px;
}

.left-name {
	flex: 1;
	min-width: 0;
	overflow: hidden;
	text-align: left;
	text-overflow: ellipsis;
	white-space: nowrap;
	font-size: 13px;
}

.icon-btn.small {
	width: 26px;
	height: 26px;
}

section > .input {
	margin-top: 8px;
}

.opts {
	margin-top: auto;
	padding-top: 10px;
	border-top: 1px solid var(--border);
	font-size: 13px;
}

.opts > div {
	display: flex;
	align-items: center;
	justify-content: space-between;
	min-height: 30px;
}

@media (max-width: 900px) {
	.side {
		width: 250px;
	}

	.title .muted {
		display: none;
	}
}

/* Phones: the options move under the timeline and the toolbar wraps. */
@media (max-width: 767px) {
	.head {
		flex-wrap: wrap;
		padding: 10px 12px;
	}

	.body {
		display: block;
		overflow-y: auto;
	}

	.timeline {
		overflow: visible;
		padding: 14px 12px 20px;
	}

	.side {
		width: auto;
		overflow: visible;
		border-top: 1px solid var(--border);
		border-left: 0;
	}
}

@media (hover: none) {
	.tool {
		opacity: 1;
	}
}
</style>
