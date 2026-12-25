import {describe, expect, it} from 'vitest'
import type {AgentChatEvent} from '@/api/types'
import {applyEvent, mayChange, newAnswer, restart, shownText} from './hermes'

const approval: AgentChatEvent = {
	type: 'approval',
	id: 'p1',
	tool: 'tasks_create',
	arguments: {title: 'Buy milk'},
}

function answerOf(...events: AgentChatEvent[]) {
	const answer = newAnswer()
	for (const e of events) applyEvent(answer, e)
	return answer
}

describe('applyEvent', () => {
	it('collects the text and ends with the whole answer', () => {
		const answer = answerOf({type: 'text', text: 'Let me see. '}, {type: 'text', text: 'Two'})
		expect(answer.text).toBe('Let me see. Two')
		applyEvent(answer, {type: 'done', text: 'Two tasks.'})
		expect(answer).toMatchObject({
			text: 'Two tasks.',
			end: 'done',
		})
	})

	it('shows a tool only while it runs', () => {
		const answer = answerOf({type: 'tool', tool: 'tasks_list', state: 'started'})
		expect(answer.tool).toBe('tasks_list')
		applyEvent(answer, {type: 'tool', tool: 'tasks_list', state: 'done'})
		expect(answer.tool).toBe('')
	})

	it('closes requests nobody answered', () => {
		expect(answerOf(approval).approvals[0]!.state).toBe('waiting')
		expect(answerOf(approval, {type: 'approval_settled', id: 'p1'}).approvals[0]!.state).toBe('closed')
		expect(answerOf(approval, {type: 'stopped'}).approvals[0]!.state).toBe('closed')
	})

	it('keeps the decision when the answer is repeated after a lost connection', () => {
		const answer = answerOf({type: 'text', text: 'Sure. '}, approval)
		answer.approvals[0]!.state = 'approved'
		restart(answer)
		for (const e of [{type: 'text', text: 'Sure. '}, approval, {type: 'approval_settled', id: 'p1'}] as AgentChatEvent[]) {
			applyEvent(answer, e)
		}
		expect(answer.text).toBe('Sure. ')
		expect(answer.approvals).toHaveLength(1)
		expect(answer.approvals[0]!.state).toBe('approved')
	})
})

describe('shownText', () => {
	it('hides a task until it is complete', () => {
		for (const text of ['Start with [', 'Start with [[', 'Start with [[12|Buy mi', 'Start with [[12|Buy milk]']) {
			expect(shownText(answerOf({type: 'text', text}))).toBe('Start with ')
		}
		expect(shownText(answerOf({type: 'text', text: 'Start with [[12|Buy milk]]'}))).toBe('Start with [[12|Buy milk]]')
	})

	it('shows everything once the answer is complete', () => {
		expect(shownText(answerOf({type: 'done', text: 'An array: [['}))).toBe('An array: [[')
	})
})

describe('mayChange', () => {
	const done = (tool: string) => mayChange({
		type: 'tool',
		tool,
		state: 'done',
	})
	it('tells reading from changing', () => {
		expect(['tasks_create', 'tasks_update', 'do_action'].every(done)).toBe(true)
		expect(['tasks_list', 'tasks_read', 'get_contact', 'web_search', 'find_action'].some(done)).toBe(false)
		expect(mayChange({type: 'tool', tool: 'tasks_create', state: 'failed'})).toBe(false)
	})
})
