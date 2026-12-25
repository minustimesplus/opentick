import {defineStore} from 'pinia'
import {computed, ref, watch} from 'vue'
import {useCalendars, type CalEvent} from './calendars'
import {useData} from './data'
import {addDays, dateKey, getSchedule, parseDate, schedulePatch, startOfDay} from '@/lib/dates'
import {desktop, type GeminiModels} from '@/lib/desktop'
import {aiAvailable} from '@/lib/features'
import {group} from '@/lib/history'
import {t} from '@/lib/i18n'
import {prefs} from '@/lib/prefs'
import {splitEmoji} from '@/lib/tasks'
import {chat, errorText, suggestPlan, type Change} from '@/lib/ai/gemini'
import {byImportance, freeMinutes, hoursLeft, isLate, lengthOf, needsPlace, patches, place, reflow, spanOn, timedTasks, type Block, type Busy, type Item, type Plan} from '@/lib/ai/planner'

export interface ProposedChange extends Change {
	picked: boolean
}

export interface ChatMessage {
	role: 'user' | 'model'
	text: string
	changes: ProposedChange[]
	applied: boolean
}

/** Plan my day and the chat of the desktop app. Both only propose; the user applies. */
export const useAi = defineStore('ai', () => {
	const data = useData()
	const calendars = useCalendars()

	// ---- Gemini key ----

	const hasKey = ref(false)
	const persistent = ref(true)
	const models = ref<{id: string, name: string}[]>([])

	async function loadStatus() {
		if (!aiAvailable) return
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
		summary.value = ''
		planError.value = ''
		// Lengths set by hand survive planning again.
		const lengths = new Map(plan.value.blocks.map(b => [b.taskId, b.length]))
		fill(candidates.value.map(task => ({taskId: task.id, length: lengths.get(task.id) ?? lengthOf(task), reason: reasonFor(task.id)})))
	}

	async function planWithGemini() {
		if (planning.value) return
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
			if (dateKey(day.value) !== key) return
			fill(res.items)
			summary.value = res.summary
		} catch (e) {
			planError.value = (e as Error).message
		} finally {
			planning.value = false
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
		const results = await group(() => Promise.all(todo.map(p => data.updateTask(p.taskId, p.patch))))
		const saved = new Set(results.flatMap(r => r ? [r.id] : []))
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

	async function answer() {
		answering.value = true
		chatError.value = ''
		const mine = conversation
		try {
			const at = new Date()
			await loadEvents(startOfDay(at), 7)
			// Soonest first, so the limit on tasks cuts the far and undated ones.
			const tasks = [...data.openTasks].sort((a, b) => (getSchedule(a)?.date.getTime() ?? Infinity) - (getSchedule(b)?.date.getTime() ?? Infinity) || byImportance(a, b))
			const res = await chat(messages.value.map(m => ({role: m.role, text: m.text})), {now: at, tasks, events: visibleEvents(), listName})
			if (mine !== conversation) return
			messages.value.push({role: 'model', text: res.reply, changes: res.changes.map(c => ({...c, picked: true})), applied: false})
		} catch (e) {
			if (mine === conversation) chatError.value = (e as Error).message
		} finally {
			if (mine === conversation) answering.value = false
		}
	}

	async function send(text: string) {
		const value = text.trim()
		if (!value || answering.value) return
		messages.value.push({role: 'user', text: value, changes: [], applied: false})
		await answer()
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
		messages.value = []
		chatError.value = ''
		answering.value = false
	}

	// Another account must not see this one's plan or conversation.
	watch(() => data.user?.id, () => {
		clearChat()
		resetPlan()
		wish.value = ''
	})

	return {
		hasKey, persistent, models, loadStatus, saveKey, loadModels, clearKey,
		now, offset, day, plan, busy, wish, summary, planError, planning, free, plannedMinutes,
		openPlan, setOffset, planByRules, planWithGemini, change, takeOut, putIn, acceptPlan, postponeLeft,
		messages, answering, chatError, send, retry: answer, applyChanges, clearChat,
	}
})
