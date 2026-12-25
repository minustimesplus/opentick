import type {AgentChatEvent} from '@/api/types'

export interface Approval {
	id: string
	tool: string
	/** What the tool would be called with; missing when only `detail` is known. */
	arguments?: Record<string, unknown>
	/** The request in Hermes' words. */
	detail: string
	/** `closed` means it was answered elsewhere or expired. */
	state: 'waiting' | 'approved' | 'denied' | 'closed'
}

/** An answer as it comes in. */
export interface Answer {
	text: string
	/** The tool running right now, or ''. */
	tool: string
	approvals: Approval[]
	/** How it ended, or '' while it is being written. */
	end: '' | 'done' | 'stopped' | 'error'
}

export function newAnswer(): Answer {
	return {
		text: '',
		tool: '',
		approvals: [],
		end: '',
	}
}

/** The server repeats an answer from its start on every connection. What the user approved is kept. */
export function restart(answer: Answer) {
	answer.text = ''
	answer.tool = ''
}

export function applyEvent(answer: Answer, e: AgentChatEvent) {
	switch (e.type) {
		case 'text':
			answer.text += e.text ?? ''
			answer.tool = ''
			break
		case 'tool':
			answer.tool = e.state === 'started' ? e.tool ?? '' : ''
			break
		case 'approval':
			if (answer.approvals.some(a => a.id === e.id)) break
			answer.approvals.push({
				id: e.id ?? '',
				tool: e.tool ?? '',
				arguments: e.arguments,
				detail: e.detail ?? '',
				state: 'waiting',
			})
			break
		case 'approval_settled': {
			const approval = answer.approvals.find(a => a.id === e.id)
			if (approval?.state === 'waiting') approval.state = 'closed'
			break
		}
		case 'done':
			// The whole answer, without what was said between the steps.
			answer.text = e.text || answer.text
			finish(answer, 'done')
			break
		case 'stopped':
		case 'error':
			finish(answer, e.type)
			break
	}
}

function finish(answer: Answer, end: Answer['end']) {
	answer.end = end
	answer.tool = ''
	for (const a of answer.approvals) {
		if (a.state === 'waiting') a.state = 'closed'
	}
}

/** The text so far, without a [[task]] whose end has not arrived yet. */
export function shownText(answer: Answer): string {
	const text = answer.text.trimStart()
	return answer.end ? text : text.replace(/\[(?:\[(?:(?!\]\]).)*)?$/, '')
}

/** Whether a finished step may have changed tasks. Unknown tools count, since looking again is harmless. */
export function mayChange(e: AgentChatEvent): boolean {
	return e.type === 'tool' && e.state === 'done' && !/(^|_)(list|read|get|search|find|extract|view)(_|$)/.test(e.tool ?? '')
}
