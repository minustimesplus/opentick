<script setup lang="ts">
import {computed, ref, watch} from 'vue'
import {ListTodo, X} from 'lucide-vue-next'
import TaskChip from '@/components/TaskChip.vue'
import type {Contact, Task} from '@/api/types'
import {useData, type TaskPatch} from '@/stores/data'
import {usePeople} from '@/stores/people'
import {parsedDates, parseQuickAdd} from '@/lib/parse'
import {getSchedule, parseDate, scheduleLabel} from '@/lib/dates'
import {splitEmoji} from '@/lib/tasks'
import {t} from '@/lib/i18n'

/** The open tasks linked to a contact, and a line to add one, like "Call Anna on Friday". */
const props = defineProps<{contact: Contact}>()
const emit = defineEmits<{change: [contact: Contact | null]}>()
const data = useData()
const people = usePeople()

const draft = ref('')
watch(() => props.contact.id, () => { draft.value = '' })

const dueTime = (task: Task) => parseDate(task.due_date)?.getTime() ?? Infinity
const tasks = computed(() => props.contact.task_ids
	.flatMap(id => data.tasks.get(id) ?? [])
	.filter(task => !task.done)
	// Two without a date compare as NaN, which falls through to the id.
	.sort((a, b) => (dueTime(a) - dueTime(b)) || a.id - b.id))

const parsed = computed(() => draft.value.trim()
	? parseQuickAdd(draft.value, new Date(), data.realProjects.map(p => splitEmoji(p.title).name))
	: null)

const when = computed(() => {
	const dates = parsed.value && parsedDates(parsed.value)
	if (!dates) return ''
	return scheduleLabel(getSchedule({
		id: 0,
		title: '',
		done: false,
		project_id: 0,
		...dates,
	}))
})

async function add() {
	const p = parsed.value
	const id = props.contact.id
	if (!p?.title) return
	const text = draft.value
	const body: TaskPatch & {title: string} = {title: p.title}
	Object.assign(body, parsedDates(p, body))
	if (p.priority !== null) body.priority = p.priority
	const list = p.list && data.realProjects.find(l => splitEmoji(l.title).name.toLowerCase() === p.list!.toLowerCase())
	if (list) body.project_id = list.id
	const created = await data.createTask(body, p.labels)
	if (!created) return
	if (props.contact.id === id && draft.value === text) draft.value = ''
	emit('change', await people.linkTask(id, created.id))
}

async function unlink(taskId: number) {
	emit('change', await people.unlinkTask(props.contact.id, taskId))
}
</script>

<template>
	<section>
		<h4><ListTodo :size="15" /> {{ t('tasks') }}</h4>
		<div v-for="task in tasks" :key="task.id" class="line">
			<TaskChip :task="task" />
			<button
				class="icon-btn small"
				:title="t('contactTaskUnlink')"
				:aria-label="t('contactTaskUnlink')"
				@click="unlink(task.id)"
			>
				<X :size="13" />
			</button>
		</div>
		<form @submit.prevent="add">
			<input
				v-model="draft"
				class="input"
				:placeholder="t('contactTaskPlaceholder', {name: contact.first_name || contact.name})"
				:aria-label="t('addTask')"
			>
			<span v-if="when" class="when">{{ when }}</span>
		</form>
	</section>
</template>

<style scoped>
h4 {
	display: flex;
	align-items: center;
	gap: 7px;
	margin: 0 0 6px;
	font-size: 13px;
	font-weight: 600;
	color: var(--text-2);
}

.line {
	display: flex;
	align-items: center;
	gap: 4px;
	min-width: 0;
	margin-bottom: 6px;
}

.icon-btn.small {
	width: 24px;
	height: 24px;
}

form {
	display: flex;
	align-items: center;
	gap: 8px;
}

.input {
	flex: 1;
	min-width: 0;
}

.when {
	font-size: 12px;
	color: var(--accent);
	white-space: nowrap;
}
</style>
