<script setup lang="ts">
import {computed, nextTick, onBeforeUnmount, onMounted, ref, watch} from 'vue'
import {useRouter} from 'vue-router'
import {ArrowUp, CalendarCheck, SquarePen} from 'lucide-vue-next'
import PlanCard from '@/components/PlanCard.vue'
import TaskChip from '@/components/TaskChip.vue'
import TaskRow from '@/components/TaskRow.vue'
import {readReply} from '@/lib/ai/mentions'
import {fmtRelativeDay, fmtTime, getSchedule, type Schedule} from '@/lib/dates'
import type {Task} from '@/api/types'
import {t} from '@/lib/i18n'
import {level, priorityName} from '@/lib/tasks'
import {toast} from '@/lib/toast'
import {openSettings, openTaskDrawer, openTaskMenu, ui} from '@/lib/ui'
import {useAi, type ChatMessage, type ProposedChange} from '@/stores/ai'
import {useCalendars} from '@/stores/calendars'
import {useData} from '@/stores/data'

const ai = useAi()
const data = useData()
const calendars = useCalendars()
const router = useRouter()

const text = ref('')
const inputEl = ref<HTMLTextAreaElement | null>(null)
const listEl = ref<HTMLElement | null>(null)

const examples = computed(() => [t('planMyDay'), t('chatExample1'), t('chatExample2'), t('chatExample3')])

function toEnd() {
	nextTick(() => listEl.value?.scrollTo({top: listEl.value.scrollHeight}))
}

onMounted(() => {
	ai.loadStatus()
	inputEl.value?.focus()
	toEnd()
})
onBeforeUnmount(() => calendars.leave())
watch(() => ui.settings, () => ai.loadStatus())
watch(() => [ai.messages.length, ai.answering, ai.chatError], toEnd)

function send(value = text.value) {
	if (!value.trim() || ai.answering) return
	text.value = ''
	ai.send(value)
}

function when(s: Schedule | null): string {
	if (!s) return t('noDate')
	const time = s.allDay ? '' : ` ${fmtTime(s.start)}${s.end ? `–${fmtTime(s.end)}` : ''}`
	return fmtRelativeDay(s.date) + time
}

/** What a change does, compared with the task as it is now. */
function details(c: ProposedChange, applied: boolean): string {
	const task = c.taskId ? data.tasks.get(c.taskId) : undefined
	const parts: string[] = []
	if (c.type === 'complete') return t('chatComplete')
	if (c.type === 'create') parts.push(t('chatCreate'))
	if (c.type === 'update' && c.title && !applied) parts.push(`→ ${c.title}`)
	if (c.schedule) {
		const next = when(getSchedule(c.schedule as Task))
		parts.push(task && !applied ? `${when(getSchedule(task))} → ${next}` : next)
	}
	if (c.priority !== undefined) parts.push(`${t('priority')}: ${priorityName(level(c.priority))}`)
	return parts.join(' · ')
}

function name(c: ProposedChange): string {
	return (c.taskId ? data.tasks.get(c.taskId)?.title : c.title) ?? c.title ?? ''
}

const replies = computed(() => ai.messages.map(m => m.role === 'model' && !m.plan ? readReply(m.text) : []))

async function apply(m: ChatMessage) {
	const n = await ai.applyChanges(m)
	toast(t('chatApplied', {n}))
}
</script>

<template>
	<div class="chat">
		<header class="head">
			<h1>{{ t('aiChat') }}</h1>
			<span class="spacer" />
			<button class="btn" @click="router.push('/plan')"><CalendarCheck :size="14" /> {{ t('planMyDay') }}</button>
			<button class="icon-btn" :disabled="!ai.messages.length" :title="t('chatNew')" :aria-label="t('chatNew')" @click="ai.clearChat()"><SquarePen :size="17" /></button>
		</header>

		<div ref="listEl" class="list">
			<div class="col">
				<div v-if="!ai.hasKey && !ai.messages.length" class="empty">
					<h2>{{ t('chatNeedsKey') }}</h2>
					<p>{{ t('chatNeedsKeyHint') }}</p>
					<button class="btn primary" @click="openSettings('aiFeatures')">{{ t('aiAddKey') }}</button>
					<button class="example" @click="send(t('planMyDay'))">{{ t('planMyDay') }}</button>
				</div>
				<div v-else-if="!ai.messages.length" class="empty">
					<h2>{{ t('chatHello') }}</h2>
					<p>{{ t('chatHelloHint') }}</p>
					<button v-for="e in examples" :key="e" class="example" @click="send(e)">{{ e }}</button>
				</div>

				<div v-for="(m, i) in ai.messages" :key="i" class="msg" :class="m.role">
					<p v-if="m.role === 'user'">{{ m.text }}</p>
					<template v-for="(b, k) in replies[i]" :key="k">
						<p v-if="b.type === 'text'"><template v-for="(part, n) in b.parts" :key="n"><template
							v-if="typeof part === 'string'"
						>{{ part }}</template><TaskChip
							v-else-if="data.tasks.has(part.id)"
							:task="data.tasks.get(part.id)!"
						/><template v-else>{{ part.title }}</template></template></p>
						<div v-else class="tasks">
							<template v-for="(task, n) in b.tasks" :key="n">
								<TaskRow
									v-if="data.tasks.has(task.id)"
									:task="data.tasks.get(task.id)!"
									compact
									show-list
									@select="openTaskDrawer"
								/>
								<p v-else-if="task.title" class="gone">{{ task.title }}</p>
							</template>
						</div>
					</template>
					<PlanCard v-if="m.plan" :card="m.plan" />
					<div v-if="m.changes.length" class="changes">
						<label v-for="(c, j) in m.changes" :key="j" class="change">
							<input v-model="c.picked" type="checkbox" :disabled="m.applied">
							<span>
								<button
									v-if="c.taskId && data.tasks.has(c.taskId)"
									type="button"
									class="name open"
									@click="openTaskDrawer(c.taskId)"
									@contextmenu="openTaskMenu(c.taskId, $event)"
								>{{ name(c) }}</button>
								<span v-else class="name">{{ name(c) }}</span>
								<span class="detail">{{ details(c, m.applied) }}</span>
							</span>
						</label>
						<div class="actions">
							<span v-if="m.applied" class="detail">{{ t('chatWasApplied') }}</span>
							<button v-else class="btn primary" :disabled="!m.changes.some(c => c.picked)" @click="apply(m)">{{ t('chatApply') }}</button>
						</div>
					</div>
				</div>
				<p v-if="ai.answering" class="detail" role="status">{{ t('planThinking') }}</p>
				<p v-if="ai.chatError" class="error" role="alert">{{ ai.chatError }} <button v-if="!ai.hasKey" class="link" @click="openSettings('aiFeatures')">{{ t('aiAddKey') }}</button>
					<button v-else class="link" @click="ai.retry()">{{ t('chatRetry') }}</button></p>
			</div>
		</div>

		<form class="col compose" @submit.prevent="send()">
			<textarea
				ref="inputEl"
				v-model="text"
				rows="2"
				maxlength="4000"
				:placeholder="t('chatPlaceholder')"
				:aria-label="t('chatPlaceholder')"
				@keydown.enter.exact="!$event.isComposing && ($event.preventDefault(), send())"
			/>
			<button class="send" :disabled="!text.trim() || ai.answering" :title="t('chatSend')" :aria-label="t('chatSend')"><ArrowUp :size="17" /></button>
		</form>
	</div>
</template>

<style scoped>
.chat {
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

h1 {
	margin: 0;
	font-size: 18px;
	font-weight: 600;
}

.spacer {
	flex: 1;
}

.icon-btn:disabled,
.btn:disabled,
.send:disabled {
	opacity: 0.45;
	cursor: default;
}

.list {
	flex: 1;
	overflow-y: auto;
	padding: 20px;
}

.col {
	width: 100%;
	max-width: 680px;
	margin: 0 auto;
}

.empty {
	display: flex;
	flex-direction: column;
	align-items: flex-start;
	gap: 8px;
	padding-top: 12vh;
}

.empty h2 {
	margin: 0;
	font-size: 17px;
	font-weight: 600;
}

.empty p {
	margin: 0 0 8px;
	color: var(--text-2);
}

.example {
	padding: 8px 12px;
	border: 1px solid var(--border-strong);
	border-radius: 8px;
	text-align: left;
}

.example:hover {
	background: var(--bg-hover);
}

.msg {
	display: flex;
	flex-direction: column;
	align-items: flex-start;
	gap: 10px;
	margin-bottom: 18px;
}

.msg p {
	margin: 0;
	line-height: 1.5;
	white-space: pre-wrap;
	overflow-wrap: anywhere;
}

.msg.user {
	align-items: flex-end;
}

.msg.user p {
	max-width: 80%;
	padding: 8px 12px;
	border-radius: 12px;
	background: var(--accent-soft);
}

.tasks {
	width: 100%;
	padding: 4px;
	border: 1px solid var(--border-strong);
	border-radius: 10px;
}

.tasks > :last-child::after {
	display: none;
}

.msg .gone {
	padding: 9px 12px 9px 44px;
	color: var(--text-3);
}

.changes {
	width: 100%;
	padding: 6px 14px 12px;
	border: 1px solid var(--border-strong);
	border-radius: 10px;
}

.change {
	display: flex;
	align-items: flex-start;
	gap: 10px;
	padding: 8px 0;
	border-bottom: 1px solid var(--border);
}

.change input {
	margin: 3px 0 0;
	accent-color: var(--accent);
}

.name,
.detail {
	display: block;
}

.name.open {
	text-align: left;
}

.name.open:hover {
	color: var(--accent);
}

.detail {
	color: var(--text-3);
	font-size: 12px;
}

.actions {
	margin-top: 10px;
}

.error {
	color: var(--danger);
}

.link {
	color: var(--accent);
}

.compose {
	display: flex;
	align-items: flex-end;
	gap: 8px;
	width: calc(100% - 40px);
	margin-bottom: 18px;
	padding: 8px 8px 8px 12px;
	border: 1px solid var(--border-strong);
	border-radius: 12px;
	background: var(--bg-input);
}

.compose:focus-within {
	border-color: var(--accent);
}

.compose textarea {
	flex: 1;
	border: 0;
	outline: 0;
	background: none;
	resize: none;
}

.send {
	display: flex;
	padding: 6px;
	border-radius: 8px;
	background: var(--accent);
	color: #fff;
}
</style>
