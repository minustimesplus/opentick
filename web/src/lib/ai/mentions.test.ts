import {describe, expect, it} from 'vitest'
import {readLinks, readReply} from './mentions'

const milk = {
	id: 1,
	title: 'Buy milk',
}
const taxes = {
	id: 2,
	title: 'Taxes',
}

describe('readReply', () => {
	it('keeps a reply without tasks as it is', () => {
		expect(readReply('Hello\n\nthere')).toEqual([{
			type: 'text',
			parts: ['Hello\n\nthere'],
		}])
		expect(readReply('')).toEqual([])
	})
	it('finds tasks inside a sentence', () => {
		expect(readReply('Do [[1|Buy milk]] before [[2|Taxes]].')).toEqual([{
			type: 'text',
			parts: ['Do ', milk, ' before ', taxes, '.'],
		}])
	})
	it('groups tasks alone on their lines, with or without bullets', () => {
		expect(readReply('Today:\n- [[1|Buy milk]]\n\n2. [[2|Taxes]]\nGood luck')).toEqual([
			{
				type: 'text',
				parts: ['Today:'],
			},
			{
				type: 'tasks',
				tasks: [milk, taxes],
			},
			{
				type: 'text',
				parts: ['Good luck'],
			},
		])
	})
	it('drops a note in brackets after a task alone on its line', () => {
		expect(readReply('Overdue:\n[[1|Buy milk]] (22 Dec)\n[[2|Taxes]] (6 Jan, 08:00).')).toEqual([
			{
				type: 'text',
				parts: ['Overdue:'],
			},
			{
				type: 'tasks',
				tasks: [milk, taxes],
			},
		])
	})
	it('reads two tasks on one line as text', () => {
		expect(readReply('[[1|Buy milk]] [[2|Taxes]]')).toEqual([{
			type: 'text',
			parts: [milk, ' ', taxes],
		}])
	})
	it('accepts brackets in a title and a missing title', () => {
		expect(readReply('[[1|Fix [bug]]]')).toEqual([{
			type: 'tasks',
			tasks: [{
				id: 1,
				title: 'Fix [bug]',
			}],
		}])
		expect(readReply('[[2]]')).toEqual([{
			type: 'tasks',
			tasks: [{
				id: 2,
				title: '',
			}],
		}])
	})
	it('leaves other brackets alone', () => {
		expect(readReply('See [[notes]] and [1]')).toEqual([{
			type: 'text',
			parts: ['See [[notes]] and [1]'],
		}])
	})
	it('parses links alongside task mentions without breaking mention titles', () => {
		expect(readReply('Check [[1|Docs https://example.com]] and https://portal.nousresearch.com/')).toEqual([{
			type: 'text',
			parts: [
				'Check ',
				{
					id: 1,
					title: 'Docs https://example.com',
				},
				' and ',
				{
					href: 'https://portal.nousresearch.com/',
					label: 'https://portal.nousresearch.com/',
				},
			],
		}])
	})
})

describe('readLinks', () => {
	it('finds bare http and https URLs', () => {
		expect(readLinks('Docs: https://hermes-agent.nousresearch.com/docs\nPortal: https://portal.nousresearch.com/')).toEqual([
			'Docs: ',
			{
				href: 'https://hermes-agent.nousresearch.com/docs',
				label: 'https://hermes-agent.nousresearch.com/docs',
			},
			'\nPortal: ',
			{
				href: 'https://portal.nousresearch.com/',
				label: 'https://portal.nousresearch.com/',
			},
		])
	})
	it('trims trailing punctuation while keeping balanced parentheses', () => {
		expect(readLinks('See (https://en.wikipedia.org/wiki/Foo_(bar)). And https://example.com, ok?')).toEqual([
			'See (',
			{
				href: 'https://en.wikipedia.org/wiki/Foo_(bar)',
				label: 'https://en.wikipedia.org/wiki/Foo_(bar)',
			},
			'). And ',
			{
				href: 'https://example.com',
				label: 'https://example.com',
			},
			', ok?',
		])
	})
	it('parses markdown links and ignores unsafe schemes', () => {
		expect(readLinks('Open [Nous Portal](https://portal.nousresearch.com/) or [bad](javascript:alert(1)).')).toEqual([
			'Open ',
			{
				href: 'https://portal.nousresearch.com/',
				label: 'Nous Portal',
			},
			' or [bad](javascript:alert(1)).',
		])
	})
	it('does not linkify bare schemes or URLs glued to words', () => {
		expect(readLinks('Use https:// or foohttps://example.com')).toEqual([
			'Use https:// or foohttps://example.com',
		])
	})
})
