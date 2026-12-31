import {defineStore} from 'pinia'
import {computed, ref, watch} from 'vue'
import {useCalendars, type CalEvent} from './calendars'
import {useData} from './data'
import {router} from '@/router'
import {api, apiEvents, ApiError, fetchAll} from '@/api/client'
import type {AgentChat, AgentChatEvent, AgentChatWithMessages} from '@/api/types'
import {addDays, dateKey, dayDiff, fmtMinutes, getSchedule, parseDate, schedulePatch, startOfDay} from '@/lib/dates'
import {desktop, type GeminiModels} from '@/lib/desktop'
import {geminiAvailable, hermesOn} from '@/lib/features'
import {group} from '@/lib/history'
import {t} from '@/lib/i18n'
import {prefs} from '@/lib/prefs'
import {notify} from '@/lib/reminderNotifier'
import {splitEmoji} from '@/lib/tasks'
import {chat, errorText, suggestPlan, type Change} from '@/lib/ai/gemini'
import {applyEvent, mayChange, newAnswer, restart, type Answer, type Approval} from '@/lib/ai/hermes'
import {readPlanCommand, type PlanCommand} from '@/lib/ai/planCommand'
import {byImportance, freeMinutes, hoursLeft, isLate, lengthOf, needsPlace, patches, place, reflow, spanOn, timedTasks, type Block, type Busy, type Item, type Plan} from '@/lib/ai/planner'

/** Also the limit of the planner's own field. */
const MAX_WISH = 500

/** Connections to a running answer that may break in a row before the chat gives up. */
const MAX_LOST = 5
/** A connection that lasted this long worked, so later losses count from zero. */
const STABLE_AFTER = 20_000

export interface ProposedChange extends Change {
	picked: boolean
}

/** A plan drafted in the chat. */
export interface PlanCard {
	day: Date
	/** Follows the planner while the card is current, then keeps the last state. */
	plan: Plan
	summary: string
	/** Why the wish in the command had no effect, or ''. */
	note: string
	accepted: boolean
}

export interface ChatMessage {
	role: 'user' | 'model'
	text: string
	changes: ProposedChange[]
	applied: boolean
	plan?: PlanCard
	/** Set on Hermes' answers, instead of text and changes. */
	answer?: Answer
}

/** Plan my day and the chat. Both only propose; the user applies. */
export const useAi = defineStore('ai', () => {
	const data = useData()
	const calendars = useCalendars()

	// ---- Gemini key ----

	const hasKey = ref(false)
	const persistent = ref(true)
	const models = ref<{id: string, name: string}[]>([])

	async function loadStatus() {
		if (!geminiAvailable) return
		const s = await desktop!.gemini!.status()
		hasKey.value = s.hasKey
		persistent.value = s.persistent
	}

	function takeModels(res: GeminiModels): string {
		if (res.error) return errorText(res.error, res.message)
		models.value = res.models ?? []
		return ''
	}

	/** Returns what went wrong, or ''. */
	async function saveKey(key: string): Promise<string> {
		const error = takeModels(await desktop!.gemini!.setKey(key))
		await loadStatus()
		return error
	}

	async function loadModels(): Promise<string> {
		return takeModels(await desktop!.gemini!.models())
	}

	async function clearKey() {
		await desktop!.gemini!.clearKey()
		models.value = []
		await loadStatus()
	}

	const listName = (id: number) => splitEmoji(data.projectMap.get(id)?.title ?? '').name

	function visibleEvents(): CalEvent[] {
		return [...calendars.events.values()].flat().filter(e => !e.archived)
	}

	async function loadEvents(from: Date, days: number) {
		await calendars.load()
		const hidden = new Set(prefs.calendarHiddenSubs)
		await calendars.loadEvents(from, addDays(from, days), calendars.subscriptions.filter(s => !hidden.has(s.id)).map(s => s.id))
	}

	// ---- plan my day ----

	const now = ref(new Date())
	/** Days from today: 0 or 1. */
	const offset = ref(0)
	const day = computed(() => addDays(startOfDay(now.value), offset.value))
	const blocks = ref<Block[]>([])
	/** Tasks the user added to the plan that aren't due that day. */
	const added = ref<number[]>([])
	/** Tasks the user took out, so planning again doesn't bring them back. */
	const skipped = ref<number[]>([])
	const wish = ref('')
	const summary = ref('')
	const planError = ref('')
	const planning = ref(false)
	let plannedDay = ''
	let planRun = 0

	const hours = computed(() => ({start: prefs.planStart, end: prefs.planEnd, gap: prefs.planGap}))
	const candidates = computed(() => data.openTasks
		.filter(task => needsPlace(task, day.value, now.value) || added.value.includes(task.id))
		.sort(byImportance))

	const busy = computed<Busy[]>(() => [
		...visibleEvents().filter(e => !e.allDay).flatMap(e => {
			const span = spanOn(day.value, e.start, e.end)
			return span ? [{...span, key: `e${e.key}`, title: e.title, color: e.color}] : []
		}),
		...timedTasks(data.openTasks.filter(task => !added.value.includes(task.id)), day.value, now.value),
	].sort((a, b) => a.start - b.start))

	// Tasks completed, deleted or given a time elsewhere leave the plan.
	const plan = computed<Plan>(() => {
		const open = new Set(candidates.value.map(c => c.id))
		const kept = blocks.value.filter(b => open.has(b.taskId))
		const planned = new Set(kept.map(b => b.taskId))
		return {blocks: kept, left: candidates.value.filter(c => !planned.has(c.id)).map(c => c.id)}
	})

	const free = computed(() => freeMinutes(busy.value, hoursLeft(hours.value, day.value, now.value)))
	const plannedMinutes = computed(() => plan.value.blocks.reduce((sum, b) => sum + b.length, 0))

	function reasonFor(taskId: number): string {
		const task = data.tasks.get(taskId)
		if (!task) return ''
		if (isLate(task, now.value)) return t('planReasonLate')
		if ((task.priority ?? 0) >= 3) return t('planReasonHigh')
		return parseDate(task.due_date) ? t('planReasonDue') : ''
	}

	function fill(items: Item[]) {
		const locked = plan.value.blocks.filter(b => b.locked)
		const taken = new Set([...locked.map(b => b.taskId), ...skipped.value])
		blocks.value = place(items.filter(i => !taken.has(i.taskId)), locked, busy.value, hoursLeft(hours.value, day.value, now.value)).blocks
		plannedDay = dateKey(day.value)
	}

	/** Plans by the built-in rules: important and late tasks first. */
	function planByRules() {
		// An answer still on its way would replace this newer plan.
		planRun++
		planning.value = false
		summary.value = ''
		planError.value = ''
		// Lengths set by hand survive planning again.
		const lengths = new Map(plan.value.blocks.map(b => [b.taskId, b.length]))
		fill(candidates.value.map(task => ({taskId: task.id, length: lengths.get(task.id) ?? lengthOf(task), reason: reasonFor(task.id)})))
	}

	/** Returns whether the plan now follows Gemini's answer. */
	async function planWithGemini(): Promise<boolean> {
		if (planning.value) return false
		const run = ++planRun
		planning.value = true
		planError.value = ''
		const key = dateKey(day.value)
		try {
			const locked = plan.value.blocks.filter(b => b.locked)
			const fixed = locked.map(b => ({key: `b${b.taskId}`, title: data.tasks.get(b.taskId)?.title ?? '', start: b.start, end: b.start + b.length}))
			const out = new Set([...locked.map(b => b.taskId), ...skipped.value])
			const res = await suggestPlan({
				day: day.value,
				tasks: candidates.value.filter(c => !out.has(c.id)),
				busy: [...busy.value, ...fixed],
				hours: hoursLeft(hours.value, day.value, now.value),
				wish: wish.value.trim(),
				listName,
			})
			// Switched to the other day while waiting: the answer is for the wrong one.
			if (run !== planRun || dateKey(day.value) !== key) return false
			fill(res.items)
			summary.value = res.summary
			return true
		} catch (e) {
			if (run === planRun) planError.value = (e as Error).message
			return false
		} finally {
			if (run === planRun) planning.value = false
		}
	}

	/** Loads the day's events and drafts a plan unless one is already open. */
	async function openPlan() {
		now.value = new Date()
		const key = dateKey(day.value)
		if (plannedDay && plannedDay !== key) resetPlan()
		await loadEvents(day.value, 1)
		if (dateKey(day.value) === key && plannedDay !== key) planByRules()
	}

	function resetPlan() {
		planRun++
		planning.value = false
		blocks.value = []
		added.value = []
		skipped.value = []
		summary.value = ''
		planError.value = ''
		plannedDay = ''
	}

	async function setOffset(value: number) {
		if (offset.value === value) return
		offset.value = value
		resetPlan()
		await openPlan()
	}

	/** Changes a block by hand: it stays put from now on and the others make room. */
	function change(taskId: number, patch: Partial<Pick<Block, 'start' | 'length' | 'locked'>>) {
		const next = plan.value.blocks.map(b => b.taskId === taskId ? {...b, locked: true, ...patch} : b)
		blocks.value = reflow({blocks: next, left: []}, busy.value, hoursLeft(hours.value, day.value, now.value)).blocks
	}

	function takeOut(taskId: number) {
		blocks.value = plan.value.blocks.filter(b => b.taskId !== taskId)
		skipped.value = [...skipped.value, taskId]
	}

	/** Puts a task in the first free time; false when nothing is free. */
	function putIn(taskId: number): boolean {
		const task = data.tasks.get(taskId)
		if (!task) return false
		if (!candidates.value.some(c => c.id === taskId)) added.value = [...added.value, taskId]
		skipped.value = skipped.value.filter(id => id !== taskId)
		const all = plan.value.blocks
		const res = place([{taskId, length: lengthOf(task), reason: reasonFor(taskId)}], all, busy.value, hoursLeft(hours.value, day.value, now.value))
		blocks.value = res.blocks
		return !res.left.length
	}

	/** Writes the plan to the tasks, as one undo step. Returns how many were saved. */
	async function acceptPlan(): Promise<number> {
		const todo = patches(plan.value, day.value)
		// Before the tasks change, so the card keeps the plan as it was accepted.
		const card = currentCard.value
		if (card) card.accepted = true
		const results = await group(() => Promise.all(todo.map(p => data.updateTask(p.taskId, p.patch))))
		const saved = new Set(results.flatMap(r => r ? [r.id] : []))
		if (card && saved.size < todo.length) card.accepted = false
		blocks.value = blocks.value.filter(b => !saved.has(b.taskId))
		added.value = added.value.filter(id => !saved.has(id))
		summary.value = ''
		return saved.size
	}

	/** Moves what isn't in today's plan to tomorrow, without a time. */
	async function postponeLeft(): Promise<number> {
		const tomorrow = addDays(startOfDay(now.value), 1)
		const results = await group(() => Promise.all(plan.value.left.map(id => data.updateTask(id, schedulePatch(tomorrow, true)))))
		return results.filter(Boolean).length
	}

	// ---- chat ----

	const messages = ref<ChatMessage[]>([])
	const answering = ref(false)
	const chatError = ref('')
	let conversation = 0

	const backend = computed<'hermes' | 'gemini'>(() =>
		hermesOn.value && (prefs.aiChatWith !== 'gemini' || !hasKey.value) ? 'hermes' : 'gemini')
	/** Whether something is set up that can answer. */
	const canChat = computed(() => hermesOn.value || hasKey.value)
	const canChoose = computed(() => hermesOn.value && hasKey.value)
	// Neither knows what was said to the other.
	watch(backend, clearChat)

	/** The card that shows the planner's draft; older ones and other days are history. */
	const currentCard = computed(() => {
		const card = messages.value.filter(m => m.plan).at(-1)?.plan
		return card && !card.accepted && dateKey(card.day) === dateKey(day.value) ? card : undefined
	})
	watch([currentCard, plan, summary], () => {
		if (!currentCard.value) return
		currentCard.value.plan = plan.value
		currentCard.value.summary = summary.value
	})

	/** Drafts the day in the planner and answers with a card of it. */
	async function planInChat(command: PlanCommand) {
		answering.value = true
		chatError.value = ''
		const mine = conversation
		try {
			offset.value = command.offset
			wish.value = command.wish.slice(0, MAX_WISH)
			await openPlan()
			if (mine !== conversation) return
			planByRules()
			messages.value.push({
				role: 'model',
				text: '',
				changes: [],
				applied: false,
				plan: {
					day: day.value,
					plan: plan.value,
					summary: '',
					note: command.wish && !hasKey.value ? t('planWishNeedsKey') : '',
					accepted: false,
				},
			})
			if (!command.wish || !hasKey.value) return
			const card = messages.value.at(-1)!.plan!
			if (!await planWithGemini()) card.note = [t('planWishUnused'), planError.value].filter(Boolean).join(' ')
		} catch (e) {
			if (mine === conversation) chatError.value = (e as Error).message
		} finally {
			if (mine === conversation) answering.value = false
		}
	}

	/** A plan card in words, so Gemini knows what was proposed. */
	function describePlan(card: PlanCard): string {
		const mention = (id: number) => `[[${id}|${data.tasks.get(id)?.title ?? ''}]]`
		return [
			`${card.accepted ? 'Accepted' : 'Proposed'} plan for ${dateKey(card.day)}:`,
			...card.plan.blocks.map(b => `${fmtMinutes(b.start, card.day)}–${fmtMinutes(b.start + b.length, card.day)} ${mention(b.taskId)}`),
			...(card.plan.left.length ? ['Not in the plan:', ...card.plan.left.map(mention)] : []),
		].join('\n')
	}

	/** Shows the day of a card in the planner, if it can still be planned. */
	function showCardDay(card: PlanCard) {
		const days = dayDiff(card.day, new Date())
		if (days === 0 || days === 1) offset.value = days
	}

	async function answer() {
		answering.value = true
		chatError.value = ''
		const mine = conversation
		try {
			const at = new Date()
			await loadEvents(startOfDay(at), 7)
			// Soonest first, so the limit on tasks cuts the far and undated ones.
			const tasks = [...data.openTasks].sort((a, b) => (getSchedule(a)?.date.getTime() ?? Infinity) - (getSchedule(b)?.date.getTime() ?? Infinity) || byImportance(a, b))
			const res = await chat(messages.value.map(m => ({
				role: m.role,
				text: m.plan ? describePlan(m.plan) : m.text,
			})), {now: at, tasks, events: visibleEvents(), listName})
			if (mine !== conversation) return
			messages.value.push({role: 'model', text: res.reply, changes: res.changes.map(c => ({...c, picked: true})), applied: false})
		} catch (e) {
			if (mine === conversation) chatError.value = (e as Error).message
		} finally {
			if (mine === conversation) answering.value = false
		}
	}

	// ---- Hermes ----

	/** The conversation in Hermes, or 0 until the lasting one is opened or has its first message. */
	const chatId = ref(0)
	/** The run writing the last answer, or '' when there is none to follow or stop. */
	const runId = ref('')
	const stopping = ref(false)
	const chats = ref<AgentChat[]>([])
	/** Whether the chats were loaded before, so old unread ones are no news. */
	let checked = false
	let following: AbortController | null = null
	/** The last message in Hermes that is shown, or -1 when that has to be found out after an answer. */
	let lastShown = 0

	const runPath = (id: string) => `/agents/chat/runs/${encodeURIComponent(id)}`

	async function answerWithHermes(text: string) {
		answering.value = true
		chatError.value = ''
		const mine = conversation
		try {
			// After a lost connection the answer may still be on its way: sending again would do things twice.
			if (!runId.value) {
				const run = await api<AgentChat>('POST', '/agents/chat/runs', {
					body: {
						message: text,
						session_id: chatId.value || undefined,
						timezone: Intl.DateTimeFormat().resolvedOptions().timeZone,
					},
				})
				if (mine !== conversation) return
				chatId.value = run.id
				runId.value = run.run_id
				addAnswer()
			}
			await follow(messages.value.at(-1)!.answer!, runId.value)
		} catch (e) {
			if (mine === conversation) chatError.value = (e as Error).message
		} finally {
			if (mine === conversation) {
				lastShown = -1
				answering.value = false
				stopping.value = false
			}
		}
	}

	type PastMessage = AgentChatWithMessages['messages'][number]

	const fromHermes = (m: PastMessage): ChatMessage => ({
		role: m.role === 'user' ? 'user' : 'model',
		text: m.text,
		changes: [],
		applied: false,
	})

	/** Shows what was written elsewhere since: in a messenger, on another device or by Hermes on its own. */
	async function syncChat() {
		if (!chatId.value || answering.value || chatError.value) return
		const mine = conversation
		const shown = messages.value.length
		const past = await api<AgentChatWithMessages>('GET', `/agents/chat/sessions/${chatId.value}`)
		if (mine !== conversation || answering.value || messages.value.length !== shown) return
		if (past.running) return openChat(past.id)
		const last = past.messages.at(-1)?.id ?? 0
		if (last === lastShown) return
		let from = past.messages.findIndex(m => m.id === lastShown) + 1
		if (lastShown === -1) {
			// Everything up to the user's last message here is shown, with the answer to it.
			const asked = messages.value.filter(m => m.role === 'user').at(-1)?.text
			from = past.messages.map(m => m.role === 'user' ? m.text : null).lastIndexOf(asked ?? '') + 1
			while (from && past.messages[from]?.role === 'assistant') from++
		}
		lastShown = last
		// Not found: the conversation was compressed, so it is shown anew.
		if (!from) messages.value = past.messages.map(fromHermes)
		else if (from < past.messages.length) messages.value.push(...past.messages.slice(from).map(fromHermes))
		else return
		data.loadAll().catch(() => {})
	}

	function addAnswer() {
		messages.value.push({
			role: 'model',
			text: '',
			changes: [],
			applied: false,
			answer: newAnswer(),
		})
	}

	/** Shows an answer while it is written, through lost connections. */
	async function follow(answer: Answer, id: string) {
		const abort = new AbortController()
		following = abort
		for (let lost = 0; ;) {
			const start = Date.now()
			let first = true
			try {
				await apiEvents<AgentChatEvent>(`${runPath(id)}/events`, e => {
					if (abort.signal.aborted) return
					if (first) restart(answer)
					first = false
					applyEvent(answer, e)
					if (mayChange(e)) data.loadAll().catch(() => {})
				}, abort.signal)
			} catch (e) {
				if (abort.signal.aborted) return
				// The server refused: trying again won't help.
				if (e instanceof ApiError && e.status < 500) {
					runId.value = ''
					throw e
				}
			}
			if (abort.signal.aborted) return
			if (answer.end) {
				runId.value = ''
				if (answer.end === 'error') throw new Error(t('chatHermesFailed'))
				return
			}
			lost = Date.now() - start > STABLE_AFTER ? 1 : lost + 1
			if (lost > MAX_LOST) throw new Error(t('chatHermesLost'))
			await new Promise(resolve => setTimeout(resolve, 500 * 2 ** lost))
			if (abort.signal.aborted) return
		}
	}

	/** Allows or denies one change. Returns what went wrong, or ''. */
	async function decide(approval: Approval, approve: boolean): Promise<string> {
		if (approval.state !== 'waiting') return ''
		// Before the request, so the event that closes the card finds the decision.
		approval.state = approve ? 'approved' : 'denied'
		try {
			await api('POST', `${runPath(runId.value)}/approval`, {
				body: {
					id: approval.id,
					approve,
				},
			})
			return ''
		} catch (e) {
			approval.state = e instanceof ApiError && e.status === 409 ? 'closed' : 'waiting'
			return (e as Error).message
		}
	}

	/** Returns what went wrong, or ''. The answer ends with an event of its own. */
	async function stopAnswer(): Promise<string> {
		if (!runId.value || stopping.value) return ''
		stopping.value = true
		try {
			await api('POST', `${runPath(runId.value)}/stop`)
			return ''
		} catch (e) {
			stopping.value = false
			return (e as Error).message
		}
	}

	async function loadChats() {
		const all = await fetchAll<AgentChat>('/agents/chat/sessions', {}, 2)
		chats.value = all.sort((a, b) => Number(!!b.main) - Number(!!a.main))
	}

	const unread = computed(() => chats.value.filter(c => c.unread))

	/** Looks for chats Hermes started, and tells the user about new ones. */
	async function checkChats() {
		if (!hermesOn.value) return
		const known = new Set(unread.value.map(c => c.id))
		const first = !checked
		await loadChats()
		checked = true
		if (first) return
		for (const c of unread.value) {
			if (!known.has(c.id)) notify('Hermes', {body: c.main ? t('chatUnread') : c.title, tag: `chat-${c.id}`}, () => {
				openChat(c.id)
				router.push('/chat').catch(() => {})
			})
		}
	}

	/** Goes on with the lasting conversation, unless one is open. */
	async function openMainChat() {
		if (backend.value !== 'hermes' || chatId.value || messages.value.length || answering.value) return
		const mine = conversation
		answering.value = true
		try {
			await loadChats()
		} catch (e) {
			if (mine === conversation) chatError.value = (e as Error).message
		} finally {
			if (mine === conversation) answering.value = false
		}
		const main = chats.value.find(c => c.main)
		if (main && mine === conversation) await openChat(main.id)
	}

	/** Opens the chat with a task attached to the next message. */
	function askAbout(taskId: number) {
		prefs.aiChatWith = 'hermes'
		router.push({
			path: '/chat',
			query: {
				task: taskId,
			},
		}).catch(() => {})
	}

	async function openChat(id: number) {
		clearChat()
		const mine = conversation
		answering.value = true
		try {
			const past = await api<AgentChatWithMessages>('GET', `/agents/chat/sessions/${id}`)
			if (mine !== conversation) return
			chatId.value = past.id
			const listed = chats.value.find(c => c.id === id)
			if (listed) listed.unread = false
			messages.value = past.messages.map(fromHermes)
			lastShown = past.messages.at(-1)?.id ?? 0
			if (!past.running) return
			runId.value = past.run_id
			addAnswer()
			await answerWithHermes('')
		} catch (e) {
			if (mine === conversation) chatError.value = (e as Error).message
		} finally {
			if (mine === conversation) answering.value = false
		}
	}

	async function deleteChat(id: number) {
		await api('DELETE', `/agents/chat/sessions/${id}`)
		chats.value = chats.value.filter(c => c.id !== id)
		if (chatId.value === id) clearChat()
	}

	async function send(text: string) {
		const value = text.trim()
		if (!value || answering.value) return
		// A new message gives up on an answer whose connection was lost.
		runId.value = ''
		messages.value.push({role: 'user', text: value, changes: [], applied: false})
		await respond()
	}

	/** Answers the last message: a plan command by the planner, anything else by Hermes or Gemini. */
	async function respond() {
		const text = messages.value.filter(m => m.role === 'user').at(-1)?.text ?? ''
		const command = readPlanCommand(text)
		if (command) await planInChat(command)
		else if (backend.value === 'hermes') await answerWithHermes(text)
		else if (hasKey.value) await answer()
		else chatError.value = errorText('noKey')
	}

	/** Applies the picked changes of an answer. Returns how many were saved. */
	async function applyChanges(message: ChatMessage): Promise<number> {
		if (message.applied) return 0
		message.applied = true
		const picked = message.changes.filter(c => c.picked)
		const patchOf = (c: Change) => ({
			...(c.title ? {title: c.title} : {}),
			...(c.priority !== undefined ? {priority: c.priority} : {}),
			...c.schedule,
		})
		const updates = group(() => picked.filter(c => c.type === 'update').map(c => data.updateTask(c.taskId!, patchOf(c))))
		let saved = (await Promise.all(updates)).filter(Boolean).length
		for (const c of picked) {
			if (c.type === 'create') {
				const created = await data.createTask({...patchOf(c), title: c.title!})
				if (created) {
					c.taskId = created.id
					saved++
				}
			}
			if (c.type === 'complete' && data.tasks.get(c.taskId!)?.done === false) {
				await data.toggleDone(c.taskId!)
				saved++
			}
		}
		return saved
	}

	function clearChat() {
		conversation++
		// Hermes goes on with an answer that was started; it is in the past conversations.
		following?.abort()
		following = null
		chatId.value = 0
		lastShown = 0
		runId.value = ''
		stopping.value = false
		messages.value = []
		chatError.value = ''
		answering.value = false
	}

	// Another account must not see this one's plan or conversation.
	watch(() => data.user?.id, () => {
		clearChat()
		chats.value = []
		checked = false
		resetPlan()
		wish.value = ''
	})

	return {
		hasKey, persistent, models, loadStatus, saveKey, loadModels, clearKey,
		now, offset, day, plan, busy, wish, summary, planError, planning, free, plannedMinutes,
		openPlan, setOffset, planByRules, planWithGemini, change, takeOut, putIn, acceptPlan, postponeLeft,
		messages, answering, chatError, send, retry: respond, currentCard,
		backend, canChat, canChoose, chatId, runId, stopping, chats, unread, decide, stopAnswer, loadChats, checkChats, openChat, openMainChat, askAbout, syncChat, deleteChat,
		showCardDay, applyChanges, clearChat,
	}
})
