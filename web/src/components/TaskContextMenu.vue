<script setup lang="ts">
import {computed, ref} from 'vue'
import {ArrowUpToLine, Ban, Bot, CalendarPlus, ChevronRight, Copy, Flag, FolderInput, RotateCcw, Sun, Sunrise, Timer, Trash2, CalendarX, Watch} from 'lucide-vue-next'
import Popover from './Popover.vue'
import ListPicker from './ListPicker.vue'
import DatePicker from './DatePicker.vue'
import {useAi} from '@/stores/ai'
import {useData} from '@/stores/data'
import {useFocus} from '@/stores/focus'
import type {FocusSessionType} from '@/api/types'
import {featureOn, hermesOn} from '@/lib/features'
import {AGENTS, agentName, useAgents} from '@/stores/agents'
import {openAgentSend, ui} from '@/lib/ui'
import {t} from '@/lib/i18n'
import {schedulePatch} from '@/lib/dates'
import {level, PRIORITY_COLORS, priorityName, type Level} from '@/lib/tasks'
import {nextWeek, setTaskDay, today, togglePin, tomorrow, trashTask} from '@/lib/taskActions'

const data = useData()
const agents = useAgents()
const ai = useAi()
const task = computed(() => ui.ctx ? data.tasks.get(ui.ctx.taskId) : undefined)
const anchor = computed(() => ui.ctx ? {x: ui.ctx.x, y: ui.ctx.y} : null)
const moveEl = ref<HTMLElement | null>(null)
const focusEl = ref<HTMLElement | null>(null)
const sub = ref<'move' | 'date' | 'focus' | null>(ui.ctx?.date ? 'date' : null)
const focus = useFocus()

function startFocus(mode: FocusSessionType) {
	const tk = task.value
	close()
	if (tk) focus.startForTask(tk.id, mode)
}

function close() {
	ui.ctx = null
	sub.value = null
}

function setDay(d: Date) {
	if (task.value) setTaskDay(task.value.id, d)
	close()
}

function pin() {
	if (task.value) togglePin(task.value.id)
	close()
}

function setPriority(l: Level) {
	if (task.value) data.updateTask(task.value.id, {priority: l})
	close()
}

function move(projectId: number) {
	if (task.value) data.updateTask(task.value.id, {project_id: projectId})
	close()
}

async function duplicate() {
	if (task.value) await data.duplicateTask(task.value.id)
	close()
}

function toggleWontDo() {
	if (task.value) data.toggleWontDo(task.value.id)
	close()
}

function askHermes() {
	if (task.value) ai.askAbout(task.value.id)
	close()
}

function sendToAgent(agent: typeof AGENTS[number]) {
	const tk = task.value
	close()
	if (tk) openAgentSend(tk.id, agent)
}

function remove() {
	const tk = task.value
	if (!tk) return
	close()
	trashTask(tk.id)
}
</script>

<template>
	<Popover v-if="task && anchor && sub !== 'date'" :anchor="anchor" placement="bottom-start" @close="close">
		<div class="menu ctx">
			<div class="menu-label">{{ t('date') }}</div>
			<div class="icons">
				<button :title="t('today')" @click="setDay(today())"><Sun :size="18" /></button>
				<button :title="t('tomorrow')" @click="setDay(tomorrow())"><Sunrise :size="18" /></button>
				<button :title="t('nextWeek')" @click="setDay(nextWeek())"><span class="plus7">+7</span></button>
				<button :title="t('date')" @click="sub = 'date'"><CalendarPlus :size="18" /></button>
				<button :title="t('clearDate')" @click="data.updateTask(task.id, schedulePatch(null, false)); close()"><CalendarX :size="18" /></button>
			</div>
			<div class="menu-label">{{ t('priority') }}</div>
			<div class="icons">
				<button v-for="l in ([3, 2, 1, 0] as Level[])" :key="l" :title="priorityName(l)" :class="{on: level(task.priority) === l}" @click="setPriority(l)">
					<Flag :size="18" :color="PRIORITY_COLORS[l]" :fill="l ? PRIORITY_COLORS[l] : 'none'" />
				</button>
			</div>
			<div class="menu-sep" />
			<button class="menu-item" @click="pin"><ArrowUpToLine :size="16" /> {{ task.is_favorite ? t('unpin') : t('pin') }}</button>
			<button ref="moveEl" class="menu-item" @click="sub = 'move'"><FolderInput :size="16" /> {{ t('moveTo') }} <ChevronRight :size="14" class="end" /></button>
			<button v-if="featureOn('pomo') && !task.done" ref="focusEl" class="menu-item" @click="sub = 'focus'"><Timer :size="16" /> {{ t('startFocus') }} <ChevronRight :size="14" class="end" /></button>
			<button class="menu-item" @click="toggleWontDo">
				<template v-if="task.done && task.wont_do"><RotateCcw :size="16" /> {{ t('reopen') }}</template>
				<template v-else><Ban :size="16" /> {{ t('wontDo') }}</template>
			</button>
			<button class="menu-item" @click="duplicate"><Copy :size="16" /> {{ t('duplicate') }}</button>
			<template v-if="agents.enabled">
				<div class="menu-sep" />
				<button v-if="hermesOn" class="menu-item" @click="askHermes"><Bot :size="16" /> {{ t('chatAskHermes') }}</button>
				<button v-for="a in AGENTS" :key="a" class="menu-item" @click="sendToAgent(a)"><Bot :size="16" /> {{ t('agentSendTo', {agent: agentName(a)}) }}</button>
				<div class="menu-sep" />
			</template>
			<button class="menu-item danger" @click="remove"><Trash2 :size="16" /> {{ t('delete') }}</button>
		</div>
	</Popover>
	<Popover v-if="task && sub === 'move'" :anchor="moveEl" placement="right-start" @close="sub = null">
		<ListPicker :value="task.project_id" @select="move" />
	</Popover>
	<Popover v-if="task && sub === 'focus'" :anchor="focusEl" placement="right-start" @close="sub = null">
		<div class="menu">
			<button class="menu-item" @click="startFocus('pomo')"><Timer :size="16" /> {{ t('startPomo') }}</button>
			<button class="menu-item" @click="startFocus('stopwatch')"><Watch :size="16" /> {{ t('startStopwatch') }}</button>
		</div>
	</Popover>
	<Popover v-if="task && sub === 'date' && anchor" :anchor="anchor" placement="bottom-start" @close="close">
		<DatePicker :task="task" @apply="p => data.updateTask(task!.id, p)" @close="close" />
	</Popover>
</template>

<style scoped>
.ctx {
	width: 220px;
}

.icons {
	display: flex;
	justify-content: space-between;
	padding: 2px 4px 6px;
}

.icons button {
	display: flex;
	align-items: center;
	justify-content: center;
	width: 34px;
	height: 30px;
	border-radius: 6px;
	color: var(--text-2);
}

.icons button:hover,
.icons button.on {
	background: var(--bg-hover);
}

.plus7 {
	font-size: 11px;
	font-weight: 700;
	border: 1.5px solid currentColor;
	border-radius: 4px;
	padding: 0 2px;
}

.end {
	margin-left: auto;
	color: var(--text-3);
}
</style>
