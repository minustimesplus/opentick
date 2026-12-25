import {describe, expect, it} from 'vitest'
import {readReply} from './mentions'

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
})
