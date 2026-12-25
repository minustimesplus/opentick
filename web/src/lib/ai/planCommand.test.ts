import {describe, expect, it} from 'vitest'
import {readPlanCommand} from './planCommand'

const plan = (offset: 0 | 1, wish = '') => ({
	offset,
	wish,
})

describe('readPlanCommand', () => {
	it.each([
		'plan my day',
		'Plan my day.',
		'  PLAN   MY DAY!! ',
		'Plan my day?',
		'plan today',
		'plan my day for today',
		'Please plan my day',
		'plan my day, please',
		'Can you plan my day for me?',
		'Planifier ma journée',
		'planifie ma journée !',
		'Planifiez ma journee',
		'planifie-moi ma journe\u0301e',
		'Organise ma journée',
		'Planifie aujourd’hui',
		'Planifie ma journée d\'aujourd\'hui',
		'Peux-tu planifier ma journée, s\'il te plaît ?',
	])('plans today: %s', text => {
		expect(readPlanCommand(text)).toEqual(plan(0))
	})

	it.each([
		'plan tomorrow',
		'Plan tomorrow!',
		'plan my day tomorrow',
		'plan my day, tomorrow',
		'plan my day for tomorrow',
		'planifier demain',
		'Planifie ma journée de demain.',
		'planifie ma journée pour demain',
	])('plans tomorrow: %s', text => {
		expect(readPlanCommand(text)).toEqual(plan(1))
	})

	it.each([
		['plan my day, gym at 6', plan(0, 'gym at 6')],
		['Plan my day: Gym at 6!', plan(0, 'Gym at 6')],
		['plan my day - gym at 6', plan(0, 'gym at 6')],
		['plan my day. I leave at 4', plan(0, 'I leave at 4')],
		['plan my day\ngym at 6\ncall Mum', plan(0, 'gym at 6\ncall Mum')],
		['plan my day around the gym', plan(0, 'around the gym')],
		['plan tomorrow, deep work first', plan(1, 'deep work first')],
		['planifie ma journée, sport à 18 h', plan(0, 'sport à 18 h')],
		['Planifie demain : départ à 16 h', plan(1, 'départ à 16 h')],
		['planifie ma journée sans réunion après 16 h', plan(0, 'sans réunion après 16 h')],
	])('keeps the text after it as the wish: %s', (text, expected) => {
		expect(readPlanCommand(text)).toEqual(expected)
	})

	it.each([
		'',
		'plan',
		'How do I plan my day better?',
		'how should I plan tomorrow?',
		'Should you plan my day?',
		'Did you plan my day?',
		'plan my day better',
		'plan my days',
		'plan my daycare visit',
		'plan my day off',
		'plan my day-to-day tasks',
		'plan my day trip to Paris',
		'plan tomorrow\'s meeting',
		'plan tomorrow morning',
		'plan my week',
		'my plan: my day',
		'Comment planifier ma journée ?',
		'planifie ma journée de travail',
		'planifie ma semaine',
		'planifie la réunion de demain',
	])('leaves to the AI: %s', text => {
		expect(readPlanCommand(text)).toBeNull()
	})
})
