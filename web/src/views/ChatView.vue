<script setup lang="ts">
import VoiceInput from '@/components/VoiceInput.vue'
import {computed, nextTick, onBeforeUnmount, onMounted, ref, watch} from 'vue'
import {useRoute, useRouter} from 'vue-router'
import {ArrowUp, CalendarCheck, History, Square, SquarePen, Trash2, X} from 'lucide-vue-next'
import ApprovalCard from '@/components/ApprovalCard.vue'
import PlanCard from '@/components/PlanCard.vue'
import Popover from '@/components/Popover.vue'
import SettingSelect from '@/components/settings/SettingSelect.vue'
import TaskChip from '@/components/TaskChip.vue'
import TaskRow from '@/components/TaskRow.vue'
import {shownText} from '@/lib/ai/hermes'
import {readReply} from '@/lib/ai/mentions'
import {fmtRelativeDay, fmtTime, getSchedule, type Schedule} from '@/lib/dates'
import {prefs} from '@/lib/prefs'
import type {AgentChat, Task} from '@/api/types'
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
const route = useRoute()

const text = ref('')
const inputEl = ref<HTMLTextAreaElement | null>(null)
const listEl = ref<HTMLElement | null>(null)

const examples = computed(() => [t('planMyDay'), t('chatExample1'), t('chatExample2'),
	// Hermes sees no calendar, and Gemini can't search the web.
	t(ai.backend === 'hermes' ? 'chatExampleHermes' : 'chatExample3'),
])

const partners = [
	{
		value: 'hermes' as const,
		label: 'Hermes',
	},
	{
		value: 'gemini' as const,
		label: 'Gemini',
	},
]
const partner = computed({
	get: () => ai.backend,
	set: value => { prefs.aiChatWith = value },
})

const pastBtn = ref<HTMLElement | null>(null)
const pastOpen = ref(false)

async function togglePast() {
	pastOpen.value = !pastOpen.value
	if (!pastOpen.value) return
	try {
		await ai.loadChats()
	} catch (e) {
		toast((e as Error).message)
	}
}

function openPast(id: number) {
	pastOpen.value = false
	ai.openChat(id)
}

async function removePast(past: AgentChat) {
	if (!confirm(t('chatDeleteConfirm', {name: past.main ? t('chatMain') : past.title}))) return
	try {
		await ai.deleteChat(past.id)
	} catch (e) {
		toast((e as Error).message)
	}
}

async function stop() {
	const error = await ai.stopAnswer()
	if (error) toast(error)
}

const status = computed(() => {
	const answer = ai.messages.at(-1)?.answer
	const tool = answer?.tool
	if (!tool) return answer?.text ? '' : t('planThinking')
	if (answer.approvals.some(a => a.state === 'waiting')) return ''
	if (/^(tasks|projects|labels|task_comments)_/.test(tool)) return t('chatToolTasks')
	return tool.startsWith('web_') ? t('chatToolWeb') : t('chatToolOther', {tool: tool.replaceAll('_', ' ')})
})

function toEnd() {
	nextTick(() => listEl.value?.scrollTo({top: listEl.value.scrollHeight}))
}

onMounted(() => {
	ai.loadStatus()
	inputEl.value?.focus()
	toEnd()
})

/** The task the next message is about, see askAbout in the store. */
const about = computed(() => ai.backend === 'hermes' ? data.tasks.get(Number(route.query.task)) : undefined)
const dropAbout = () => router.replace({query: {}})

watch(() => ai.backend, () => ai.openMainChat(), {immediate: true})
const SYNC_EVERY = 4000
const syncTimer = window.setInterval(() => {
	if (!document.hidden && ai.backend === 'hermes') ai.syncChat().catch(() => {})
}, SYNC_EVERY)
onBeforeUnmount(() => {
	window.clearInterval(syncTimer)
	calendars.leave()
})
watch(() => ui.settings, () => ai.loadStatus())
watch(() => [ai.messages.length, ai.answering, ai.chatError], toEnd)
// While an answer grows, only follow it if the user has not scrolled up to read.
watch(() => {
	const answer = ai.messages.at(-1)?.answer
	return `${answer?.text.length} ${answer?.approvals.length}`
}, () => {
	const el = listEl.value
	if (el && el.scrollHeight - el.scrollTop - el.clientHeight < 80) toEnd()
}, {flush: 'pre'})

function send(value = text.value) {
	if (!value.trim() || ai.answering) return
	text.value = ''
	if (about.value) {
		value = `[[${about.value.id}|${about.value.title}]]\n${value}`
		dropAbout()
	}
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

const replies = computed(() => ai.messages.map(m => !m.plan
	? readReply(m.answer ? shownText(m.answer) : m.text)
	: []))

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
			<label v-if="ai.canChoose" class="partner">{{ t('chatWith') }} <SettingSelect v-model="partner" :options="partners" /></label>
			<button class="btn" @click="router.push('/plan')"><CalendarCheck :size="14" /> {{ t('planMyDay') }}</button>
			<button
				v-if="ai.backend === 'hermes'"
				ref="pastBtn"
				class="icon-btn"
				:title="t('chatPast')"
				:aria-label="t('chatPast')"
				:aria-expanded="pastOpen"
				@click="togglePast"
			><History :size="17" /></button>
			<Popover v-if="pastOpen" :anchor="pastBtn" placement="bottom-end" @close="pastOpen = false">
				<div class="menu past">
					<p v-if="!ai.chats.length" class="detail">{{ t('chatPastNone') }}</p>
					<div v-for="c in ai.chats" :key="c.id" class="past-row" :class="{active: c.id === ai.chatId}">
						<button class="past-open" @click="openPast(c.id)">
							<span class="past-title" :class="{unread: c.unread}">{{ c.main ? t('chatMain') : c.title }}</span>
							<span class="detail">{{ fmtRelativeDay(new Date(c.updated)) }}</span>
						</button>
						<button class="icon-btn" :title="t('delete')" :aria-label="t('delete')" @click="removePast(c)"><Trash2 :size="14" /></button>
					</div>
				</div>
			</Popover>
			<button v-if="ai.backend !== 'hermes'" class="icon-btn" :disabled="!ai.messages.length" :title="t('chatNew')" :aria-label="t('chatNew')" @click="ai.clearChat()"><SquarePen :size="17" /></button>
		</header>

		<div ref="listEl" class="list">
			<div class="col">
				<div v-if="!ai.canChat && !ai.messages.length" class="empty">
					<h2>{{ t('chatNeedsKey') }}</h2>
					<p>{{ t('chatNeedsKeyHint') }}</p>
					<button class="btn primary" @click="openSettings('aiFeatures')">{{ t('aiAddKey') }}</button>
					<button class="example" @click="send(t('planMyDay'))">{{ t('planMyDay') }}</button>
				</div>
				<div v-else-if="!ai.messages.length && !ai.answering && !ai.chatError" class="empty">
					<template v-if="ai.unread.length">
						<h2>{{ t('chatUnread') }}</h2>
						<button v-for="c in ai.unread" :key="c.id" class="example" @click="ai.openChat(c.id)">{{ c.title }}</button>
					</template>
					<h2>{{ t('chatHello') }}</h2>
					<p>{{ t(ai.backend === 'hermes' ? 'chatHelloHermes' : 'chatHelloHint') }}</p>
					<button v-for="e in examples" :key="e" class="example" @click="send(e)">{{ e }}</button>
				</div>

				<div v-for="(m, i) in ai.messages" :key="i" class="msg" :class="m.role">
					<ApprovalCard v-for="a in m.answer?.approvals" :key="a.id" :approval="a" />
					<template v-for="(b, k) in replies[i]" :key="k">
						<p v-if="b.type === 'text'"><template v-for="(part, n) in b.parts" :key="n"><template
							v-if="typeof part === 'string'"
						>{{ part }}</template><a
							v-else-if="'href' in part"
							:href="part.href"
							target="_blank"
							rel="noopener noreferrer"
						>{{ part.label }}</a><TaskChip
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
					<p v-if="m.answer?.end === 'stopped'" class="detail">{{ t('chatStopped') }}</p>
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
				<p v-if="ai.answering && status" class="detail" role="status">{{ status }}</p>
				<p v-if="ai.chatError" class="error" role="alert">{{ ai.chatError }} <button v-if="!ai.canChat" class="link" @click="openSettings('aiFeatures')">{{ t('aiAddKey') }}</button>
					<button v-else-if="ai.messages.length" class="link" @click="ai.retry()">{{ t('chatRetry') }}</button></p>
			</div>
		</div>

		<div v-if="about" class="col about">
			<TaskChip :task="about" />
			<button class="icon-btn" :title="t('remove')" :aria-label="t('remove')" @click="dropAbout"><X :size="14" /></button>
		</div>
		<form class="col compose" @submit.prevent="send()">
			<textarea
				ref="inputEl"
				v-model="text"
				rows="1"
				maxlength="4000"
				:placeholder="t('chatPlaceholder')"
				:aria-label="t('chatPlaceholder')"
				@keydown.enter.exact="!$event.isComposing && ($event.preventDefault(), send())"
			/>
			<VoiceInput v-if="prefs.voiceAi" :target="inputEl" @done="prefs.voiceSendAi && send()" />
			<button
				v-if="ai.answering && ai.runId"
				type="button"
				class="send"
				:disabled="ai.stopping"
				:title="t('chatStop')"
				:aria-label="t('chatStop')"
				@click="stop"
			><Square :size="17" fill="currentColor" /></button>
			<button v-else class="send" :disabled="!text.trim() || ai.answering" :title="t('chatSend')" :aria-label="t('chatSend')"><ArrowUp :size="17" /></button>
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

.partner {
	display: flex;
	align-items: center;
	gap: 6px;
	font-size: 13px;
	color: var(--text-2);
	white-space: nowrap;
}

.past {
	width: min(320px, calc(100vw - 40px));
	max-height: 60vh;
	overflow-y: auto;
}

.past > .detail {
	margin: 0;
	padding: 8px;
}

.past-row {
	display: flex;
	align-items: center;
	gap: 4px;
	padding-right: 4px;
	border-radius: 6px;
}

.past-row:hover,
.past-row.active {
	background: var(--bg-hover);
}

.past-row .icon-btn {
	flex-shrink: 0;
	width: 26px;
	height: 26px;
}

.past-open {
	flex: 1;
	min-width: 0;
	padding: 6px 8px;
	text-align: left;
}

.past-title {
	display: block;
	overflow: hidden;
	text-overflow: ellipsis;
	white-space: nowrap;
}

.past-title.unread {
	font-weight: 600;
}

@media (max-width: 640px) {
	.partner {
		font-size: 0;
	}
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

.msg a {
	color: var(--accent);
	text-decoration: underline;
	text-underline-offset: 2px;
}

.msg a:hover {
	opacity: 0.85;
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

.about {
	display: flex;
	align-items: center;
	gap: 4px;
	width: calc(100% - 40px);
	margin-bottom: 8px;
}

.compose {
	display: flex;
	align-items: flex-end;
	gap: 6px;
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
	/* One line, as tall as the buttons, that grows with the text. */
	field-sizing: content;
	max-height: 200px;
	padding: 5px 0;
	line-height: 22px;
}

.send {
	display: flex;
	align-items: center;
	justify-content: center;
	flex: none;
	width: 32px;
	height: 32px;
	border-radius: 50%;
	background: var(--accent);
	color: #fff;
}
</style>
