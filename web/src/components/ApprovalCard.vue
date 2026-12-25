<script setup lang="ts">
import {computed, ref} from 'vue'
import type {Approval} from '@/lib/ai/hermes'
import {fmtRelativeDay, fmtTime} from '@/lib/dates'
import {t} from '@/lib/i18n'
import {level, priorityName, splitEmoji} from '@/lib/tasks'
import {toast} from '@/lib/toast'
import {useAi} from '@/stores/ai'
import {useData} from '@/stores/data'

const props = defineProps<{approval: Approval}>()

const ai = useAi()
const data = useData()
const busy = ref(false)

const title = computed(() => {
	const {tool} = props.approval
	if (tool === 'tasks_create') return t('chatAsksCreate')
	if (tool === 'tasks_update') return t('chatAsksUpdate')
	return tool ? t('chatAsks', {tool: tool.replaceAll('_', ' ')}) : ''
})

function show(key: string, value: unknown): string {
	const {tool} = props.approval
	if (/^(project|project_id|projectid)$/.test(key) && data.projectMap.has(Number(value))) {
		return splitEmoji(data.projectMap.get(Number(value))!.title).name
	}
	if (tool === 'tasks_update' && /^(id|task|task_id|projecttask)$/.test(key) && data.tasks.has(Number(value))) {
		return data.tasks.get(Number(value))!.title
	}
	if (key === 'priority' && typeof value === 'number') return priorityName(level(value))
	if (typeof value === 'string') {
		const date = /^[1-9]\d{3}-\d\d-\d\dT[\d:.]+(Z|[+-]\d\d:\d\d)$/.test(value) ? new Date(value) : null
		return date && !Number.isNaN(date.getTime()) ? `${fmtRelativeDay(date)} ${fmtTime(date)}` : value
	}
	return JSON.stringify(value)
}

/** Every argument, also unknown ones: the user has to see all they allow. */
const rows = computed(() => Object.entries(props.approval.arguments ?? {}).map(([key, value]) => ({
	key,
	label: key.replaceAll('_', ' '),
	value: show(key, value),
})))

const outcome = computed(() => ({
	waiting: '',
	approved: t('chatApproved'),
	denied: t('chatDenied'),
	closed: t('chatAskClosed'),
})[props.approval.state])

async function decide(approve: boolean) {
	if (busy.value) return
	busy.value = true
	const error = await ai.decide(props.approval, approve)
	busy.value = false
	if (error) toast(error)
}
</script>

<template>
	<section class="approval" :aria-label="title">
		<h3 v-if="title">{{ title }}</h3>
		<dl v-if="approval.arguments">
			<template v-for="r in rows" :key="r.key">
				<dt>{{ r.label }}</dt>
				<dd>{{ r.value }}</dd>
			</template>
		</dl>
		<pre v-else>{{ approval.detail }}</pre>
		<div class="actions">
			<span v-if="outcome" class="outcome" role="status">{{ outcome }}</span>
			<template v-else>
				<button class="btn primary" @click="decide(true)">{{ t('chatApprove') }}</button>
				<button class="btn" @click="decide(false)">{{ t('chatDeny') }}</button>
			</template>
		</div>
	</section>
</template>

<style scoped>
.approval {
	width: 100%;
	padding: 12px 14px;
	border: 1px solid var(--border-strong);
	border-radius: 10px;
}

h3 {
	margin: 0 0 8px;
	font-size: 13px;
	font-weight: 600;
}

dl {
	display: grid;
	grid-template-columns: max-content minmax(0, 1fr);
	gap: 4px 14px;
	margin: 0;
}

dt {
	color: var(--text-3);
}

dt::first-letter {
	text-transform: uppercase;
}

dd,
pre {
	margin: 0;
	white-space: pre-wrap;
	overflow-wrap: anywhere;
}

pre {
	font-size: 12px;
}

.actions {
	display: flex;
	gap: 8px;
	margin-top: 12px;
}

.outcome {
	color: var(--text-3);
	font-size: 12px;
}
</style>
