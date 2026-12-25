import {describe, expect, it} from 'vitest'
import {parsedDates, parseQuickAdd} from './parse'
import {schedulePatch} from './dates'

const now = new Date(2026, 10, 20, 9, 0)

describe('parseQuickAdd', () => {
	it('reads @username as an assignee', () => {
		const p = parseQuickAdd('Review draft @alice', now)
		expect(p.assignees).toEqual(['alice'])
		expect(p.title).toBe('Review draft')
	})

	it('keeps @ followed by a digit as a time', () => {
		const p = parseQuickAdd('Call @3pm', now)
		expect(p.assignees).toEqual([])
		expect(p.date?.getHours()).toBe(15)
	})

	it('reads a date picked after *', () => {
		const p = parseQuickAdd('Pay rent *tomorrow', now)
		expect(p.title).toBe('Pay rent')
		expect(p.date?.getDate()).toBe(21)
	})
})

// `now` is a Friday, 9:00.
describe('repeats in quick add', () => {
	const read = (text: string) => {
		const p = parseQuickAdd(text, now)
		const d = p.date
		return [p.title, parsedDates(p).repeat_rule, d && `${d.getMonth() + 1}-${d.getDate()}`]
	}

	it.each([
		['Water plants every monday', 'FREQ=WEEKLY;BYDAY=MO', '11-23'],
		['Water plants tous les lundis', 'FREQ=WEEKLY;BYDAY=MO', '11-23'],
		['Water plants every day', 'FREQ=DAILY', '11-20'],
		['Water plants chaque jour', 'FREQ=DAILY', '11-20'],
		['Water plants every 2 weeks', 'FREQ=WEEKLY;INTERVAL=2', '11-20'],
		['Water plants toutes les deux semaines', 'FREQ=WEEKLY;INTERVAL=2', '11-20'],
		['Water plants every other tuesday', 'FREQ=WEEKLY;INTERVAL=2;BYDAY=TU', '11-24'],
		['Water plants every mon, wed and fri', 'FREQ=WEEKLY;BYDAY=MO,WE,FR', '11-20'],
		['Water plants every 2 weeks on monday and thursday', 'FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TH', '11-23'],
		['Water plants every weekday', 'FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR', '11-20'],
		['Water plants every weekend', 'FREQ=WEEKLY;BYDAY=SA,SU', '11-21'],
		['Water plants every 15th', 'FREQ=MONTHLY', '12-15'],
		['Water plants every month on the 1st', 'FREQ=MONTHLY', '12-1'],
		['Water plants tous les 15 du mois', 'FREQ=MONTHLY', '12-15'],
		['Water plants tous les 15 jours', 'FREQ=DAILY;INTERVAL=15', '11-20'],
		['Water plants tous les ans', 'FREQ=YEARLY', '11-20'],
		['Water plants every monday tomorrow', 'FREQ=WEEKLY;BYDAY=MO', '11-23'],
	])('%s', (text, rule, day) => {
		expect(read(text)).toEqual(['Water plants', rule, day])
	})

	it('starts at the next one when the time has passed today', () => {
		expect(read('Standup every friday at 8am')).toEqual(['Standup', 'FREQ=WEEKLY;BYDAY=FR', '11-27'])
		expect(read('Standup every friday at 10am')).toEqual(['Standup', 'FREQ=WEEKLY;BYDAY=FR', '11-20'])
	})

	it('leaves other uses of the words alone', () => {
		for (const text of ['Thank everyone', 'Check every time', 'Read every monthly report']) {
			expect(read(text)).toEqual([text, undefined, null])
		}
	})

	it('keeps a date chosen outside the text', () => {
		const chosen = schedulePatch(new Date(2026, 10, 25, 14, 0), false)
		expect(parsedDates(parseQuickAdd('Run every day', now), chosen)).toEqual({repeat_rule: 'FREQ=DAILY', repeat_after: 0, repeat_mode: 0})
		expect(new Date(parsedDates(parseQuickAdd('Run every monday', now), chosen).due_date!)).toEqual(new Date(2026, 10, 30, 14, 0))
	})
})
