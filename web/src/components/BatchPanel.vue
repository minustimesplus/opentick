<script setup lang="ts">
import {computed, ref} from 'vue'
import {CalendarPlus, CalendarX, CheckCheck, Flag, FolderInput, Sun, Sunrise, Tag, Trash2, X} from 'lucide-vue-next'
import Popover from './Popover.vue'
import ListPicker from './ListPicker.vue'
import DatePicker from './DatePicker.vue'
import {useData, type TaskPatch} from '@/stores/data'
import {t} from '@/lib/i18n'
import {schedulePatch} from '@/lib/dates'
import {labelColor, level, PRIORITY_COLORS, priorityName, type Level} from '@/lib/tasks'
import {nextWeek, setTaskDay, today, tomorrow} from '@/lib/taskActions'
import {toast} from '@/lib/toast'

/** TickTick's batch edit: shown in place of the task detail while several tasks are selected. */
const props = defineProps<{ids: number[], bar?: boolean}>()
const emit = defineEmits<{clear: []}>()
const data = useData()

const tasks = computed(() => props.ids.map(id => data.tasks.get(id)).filter(x => x !== undefined))
const sub = ref<'date' | 'move' | 'tag' | null>(null)
const dateEl = ref<HTMLElement | null>(null)
const moveEl = ref<HTMLElement | null>(null)
const tagEl = ref<HTMLElement | null>(null)
const tagDraft = ref('')

/** Common priority of the selection, or null when they differ. */
const priority = computed(() => {
	const ls = new Set(tasks.value.map(x => level(x.priority)))
	return ls.size === 1 ? [...ls][0] : null
})

// One request at a time: SQLite rejects concurrent writes.
async function each(run: (id: number) => unknown) {
	for (const id of [...props.ids]) await run(id)
}

function setDay(d: Date) {
	sub.value = null
	each(id => setTaskDay(id, d))
}

function applyDate(p: TaskPatch) {
	each(id => data.updateTask(id, p))
}

function clearDate() {
	each(id => data.updateTask(id, schedulePatch(null, false)))
}

function setPriority(l: Level) {
	each(id => data.updateTask(id, {priority: l}))
}

function move(projectId: number) {
	sub.value = null
	each(id => data.tasks.get(id)?.project_id !== projectId && data.updateTask(id, {project_id: projectId}))
}

async function addTag(title: string) {
	const name = title.trim()
	tagDraft.value = ''
	sub.value = null
	if (!name) return
	try {
		const label = await data.ensureLabel(name)
		await each(id => data.addLabel(id, label))
	} catch (e) {
		toast(String((e as Error).message))
	}
}

function complete() {
	const open = tasks.value.filter(x => !x.done).map(x => x.id)
	emit('clear')
	;(async () => {
		for (const id of open) await data.toggleDone(id)
	})()
}

function remove() {
	const ids = [...props.ids]
	emit('clear')
	;(async () => {
		for (const id of ids) await data.deleteTask(id)
		toast(t('batchDeleted', {n: ids.length}), {
			label: t('undo'),
			run: async () => {
				for (const id of ids) await data.restoreTask(id)
			},
		})
	})()
}
</script>

<template>
	<div class="batch" :class="{bar}">
		<div class="b-head">
			<span class="b-count">{{ t('batchSelected', {n: ids.length}) }}</span>
			<button class="icon-btn small" :title="t('batchClear')" @click="emit('clear')"><X :size="16" /></button>
		</div>
		<div class="b-group">
			<div v-if="!bar" class="menu-label">{{ t('date') }}</div>
			<div class="b-icons">
				<button :title="t('today')" @click="setDay(today())"><Sun :size="18" /></button>
				<button :title="t('tomorrow')" @click="setDay(tomorrow())"><Sunrise :size="18" /></button>
				<button :title="t('nextWeek')" @click="setDay(nextWeek())"><span class="plus7">+7</span></button>
				<button ref="dateEl" :title="t('date')" @click="sub = 'date'"><CalendarPlus :size="18" /></button>
				<button :title="t('clearDate')" @click="clearDate"><CalendarX :size="18" /></button>
			</div>
		</div>
		<div class="b-group">
			<div v-if="!bar" class="menu-label">{{ t('priority') }}</div>
			<div class="b-icons">
				<button v-for="l in ([3, 2, 1, 0] as Level[])" :key="l" :title="priorityName(l)" :class="{on: priority === l}" @click="setPriority(l)">
					<Flag :size="18" :color="PRIORITY_COLORS[l]" :fill="l ? PRIORITY_COLORS[l] : 'none'" />
				</button>
			</div>
		</div>
		<div class="b-actions">
			<button ref="moveEl" class="menu-item" :title="t('moveTo')" @click="sub = 'move'"><FolderInput :size="16" /> <span class="lbl">{{ t('moveTo') }}</span></button>
			<button ref="tagEl" class="menu-item" :title="t('batchAddTag')" @click="sub = 'tag'"><Tag :size="16" /> <span class="lbl">{{ t('batchAddTag') }}</span></button>
			<button class="menu-item" :title="t('batchComplete')" @click="complete"><CheckCheck :size="16" /> <span class="lbl">{{ t('batchComplete') }}</span></button>
			<button class="menu-item danger" :title="t('delete')" @click="remove"><Trash2 :size="16" /> <span class="lbl">{{ t('delete') }}</span></button>
		</div>

		<Popover v-if="sub === 'date'" :anchor="dateEl" placement="bottom-start" @close="sub = null">
			<DatePicker :task="tasks[0]" @apply="applyDate" @close="sub = null" />
		</Popover>
		<Popover v-if="sub === 'move'" :anchor="moveEl" placement="bottom-start" @close="sub = null">
			<ListPicker @select="move" />
		</Popover>
		<Popover v-if="sub === 'tag'" :anchor="tagEl" placement="bottom-start" @close="sub = null">
			<div class="menu tag-menu">
				<input v-model="tagDraft" v-focus class="input" :placeholder="t('tagNamePlaceholder')" @keydown.enter.prevent="addTag(tagDraft)">
				<div class="scroll">
					<button
						v-for="l in data.labels.filter(x => !tagDraft.trim() || x.title.toLowerCase().includes(tagDraft.trim().toLowerCase()))"
						:key="l.id"
						class="menu-item"
						@click="addTag(l.title)"
					>
						<span class="dot" :style="{background: labelColor(l.hex_color)}" /> {{ l.title }}
					</button>
				</div>
			</div>
		</Popover>
	</div>
</template>

<style scoped>
.batch {
	display: flex;
	flex-direction: column;
	gap: 14px;
	padding: 20px;
}

.b-head {
	display: flex;
	align-items: center;
	justify-content: space-between;
}

.b-count {
	font-size: 17px;
	font-weight: 600;
}

.b-icons {
	display: flex;
	gap: 6px;
	padding: 2px 0;
}

.b-icons button {
	display: flex;
	align-items: center;
	justify-content: center;
	width: 38px;
	height: 32px;
	border-radius: 6px;
	color: var(--text-2);
}

.b-icons button:hover {
	background: var(--bg-hover);
}

.b-icons button.on {
	background: var(--bg-active);
}

.plus7 {
	font-size: 13px;
	font-weight: 600;
}

.b-actions {
	display: flex;
	flex-direction: column;
	gap: 2px;
}

.tag-menu {
	width: 220px;
}

.tag-menu .input {
	width: 100%;
	margin-bottom: 4px;
}

.tag-menu .scroll {
	max-height: 260px;
	overflow: auto;
}

.dot {
	width: 8px;
	height: 8px;
	border-radius: 50%;
}

/* Compact bar over the list when the detail pane is hidden. */
.batch.bar {
	flex-direction: row;
	flex-wrap: wrap;
	align-items: center;
	gap: 6px 10px;
	padding: 8px 12px;
	background: var(--bg-elev);
	border: 1px solid var(--border);
	border-radius: 10px;
	box-shadow: var(--shadow);
}

.bar .b-head {
	gap: 4px;
}

.bar .b-count {
	font-size: 14px;
}

.bar .b-actions {
	flex-direction: row;
}

.bar .b-actions .lbl {
	display: none;
}

.bar .b-icons button {
	width: 32px;
}
</style>
