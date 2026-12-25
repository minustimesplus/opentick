<script setup lang="ts">
import {computed, ref} from 'vue'
import {useRouter} from 'vue-router'
import {CalendarCheck} from 'lucide-vue-next'
import {fmtLongDate, fmtMinutes, fmtRelativeDay} from '@/lib/dates'
import {undo} from '@/lib/history'
import {t} from '@/lib/i18n'
import {toast} from '@/lib/toast'
import {openTaskDrawer} from '@/lib/ui'
import {useAi, type PlanCard} from '@/stores/ai'
import {useData} from '@/stores/data'

/** The day's draft as an answer in the chat. */
const props = defineProps<{card: PlanCard}>()

const ai = useAi()
const data = useData()
const router = useRouter()

const current = computed(() => ai.currentCard === props.card)
const blocks = computed(() => props.card.plan.blocks.filter(b => data.tasks.has(b.taskId)))
const left = computed(() => props.card.plan.left.filter(id => data.tasks.has(id)))
const time = (minutes: number) => fmtMinutes(minutes, props.card.day)

async function accept() {
	const n = await ai.acceptPlan()
	if (!n) return
	toast(t('planAccepted', {n}), {
		label: t('undo'),
		run: () => { undo() },
	}, 8000)
}

function open() {
	ai.showCardDay(props.card)
	router.push('/plan')
}
</script>

<template>
	<section class="plan-card" :aria-label="t('planMyDay')">
		<h2>{{ fmtRelativeDay(card.day) }} <span class="muted">{{ fmtLongDate(card.day) }}</span></h2>
		<p v-if="card.summary">{{ card.summary }}</p>
		<ul v-if="blocks.length">
			<li v-for="b in blocks" :key="b.taskId">
				<span class="time">{{ time(b.start) }}–{{ time(b.start + b.length) }}</span>
				<button type="button" class="task" @click="openTaskDrawer(b.taskId)">{{ data.tasks.get(b.taskId)?.title }}</button>
				<span v-if="b.reason" class="muted reason">{{ b.reason }}</span>
			</li>
		</ul>
		<p v-else class="muted">{{ t(left.length ? 'planNoRoomAny' : 'planNothing') }}</p>
		<template v-if="left.length">
			<h3>{{ t('planLeft') }} <span class="muted">{{ left.length }}</span></h3>
			<ul class="left">
				<li v-for="id in left" :key="id">
					<button type="button" class="task" @click="openTaskDrawer(id)">{{ data.tasks.get(id)?.title }}</button>
				</li>
			</ul>
		</template>
		<p v-if="card.note" class="muted" role="status">{{ card.note }}</p>
		<div class="actions">
			<span v-if="card.accepted" class="muted">{{ t('chatWasApplied') }}</span>
			<button v-else-if="current && blocks.length" type="button" class="btn primary" :disabled="ai.planning" @click="accept">{{ t('planAccept') }}</button>
			<button type="button" class="btn" @click="open"><CalendarCheck :size="14" /> {{ t('planOpen') }}</button>
		</div>
	</section>
</template>

<style scoped>
.plan-card {
	display: flex;
	flex-direction: column;
	gap: 8px;
	width: 100%;
	padding: 12px 14px;
	border: 1px solid var(--border-strong);
	border-radius: 10px;
}

h2,
h3,
p,
ul {
	margin: 0;
}

h2 {
	font-size: 14px;
	font-weight: 600;
}

h3 {
	margin-top: 4px;
	font-size: 13px;
	font-weight: 600;
}

h2 .muted,
h3 .muted {
	font-weight: 400;
}

p {
	font-size: 13px;
	line-height: 1.45;
}

.muted {
	color: var(--text-3);
}

ul {
	padding: 0;
	list-style: none;
}

li {
	display: flex;
	align-items: baseline;
	gap: 12px;
	padding: 6px 0;
	border-bottom: 1px solid var(--border);
}

li:last-child {
	border-bottom: 0;
}

.left li {
	padding: 3px 0;
	border-bottom: 0;
}

.time {
	flex-shrink: 0;
	color: var(--text-2);
	font-size: 12px;
	font-variant-numeric: tabular-nums;
}

.task {
	min-width: 0;
	overflow-wrap: anywhere;
	text-align: left;
}

.task:hover {
	color: var(--accent);
}

.left .task {
	color: var(--text-2);
}

.reason {
	flex-shrink: 0;
	max-width: 40%;
	margin-left: auto;
	font-size: 12px;
	text-align: right;
}

.actions {
	display: flex;
	flex-wrap: wrap;
	align-items: center;
	gap: 8px;
	margin-top: 4px;
}

.btn:disabled {
	opacity: 0.45;
	cursor: default;
}
</style>
