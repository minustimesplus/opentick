<script setup lang="ts">
import {computed} from 'vue'
import TaskCheckbox from './TaskCheckbox.vue'
import type {Task} from '@/api/types'
import {isOverdue, taskDateLabel} from '@/lib/dates'
import {openTaskDrawer, openTaskMenu, ui} from '@/lib/ui'
import {useData} from '@/stores/data'

/** A task inside a sentence: check it off, click for its details, right-click for the menu. */
const props = defineProps<{task: Task}>()
const data = useData()
const date = computed(() => taskDateLabel(props.task))
</script>

<template>
	<span
		class="chip"
		:class="{done: task.done}"
		:data-task-id="task.id"
		@mouseenter="ui.hoverTaskId = task.id"
		@mouseleave="ui.hoverTaskId === task.id && (ui.hoverTaskId = null)"
		@contextmenu="openTaskMenu(task.id, $event)"
	>
		<TaskCheckbox
			:done="task.done"
			:wont-do="task.wont_do"
			:priority="task.priority"
			:size="13"
			:aria-label="task.title"
			@toggle="data.toggleDone(task.id)"
		/>
		<button type="button" class="open" @click="openTaskDrawer(task.id)">
			<span class="title">{{ task.title || '—' }}</span>
			<span v-if="date" class="date" :class="{overdue: isOverdue(task)}">{{ date }}</span>
		</button>
	</span>
</template>

<style scoped>
.chip {
	display: inline-flex;
	align-items: center;
	gap: 6px;
	max-width: 100%;
	padding: 0 7px;
	border: 1px solid var(--border-strong);
	border-radius: 6px;
	background: var(--bg-elev);
	vertical-align: middle;
	white-space: nowrap;
}

@media (hover: hover) {
	.chip:hover {
		background: var(--bg-hover);
	}
}

.open {
	display: inline-flex;
	align-items: baseline;
	gap: 6px;
	min-width: 0;
}

.title {
	overflow: hidden;
	text-overflow: ellipsis;
}

.date {
	color: var(--accent);
	font-size: 12px;
}

.date.overdue {
	color: var(--danger);
}

.done .title,
.done .date {
	color: var(--text-3);
}

.done .title {
	text-decoration: var(--done-decoration, line-through);
}
</style>
