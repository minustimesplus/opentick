import {describe, expect, it} from 'vitest'
import {mount} from '@vue/test-utils'
import DatePicker from './DatePicker.vue'
import type {Task} from '@/api/types'
import {addDays, dateKey, endOfDay, toISO} from '@/lib/dates'

function task(p: Partial<Task> = {}): Task {
	return {id: 1, title: 'x', done: false, project_id: 1, ...p} as Task
}

function patchOf(w: ReturnType<typeof mount>) {
	const applied = w.emitted('apply')
	expect(applied).toBeTruthy()
	return applied![applied!.length - 1][0] as Record<string, unknown>
}

describe('DatePicker', () => {
	it('applies today as an all-day due date', async () => {
		const w = mount(DatePicker)
		await w.findAll('.quick button')[0].trigger('click')

		const patch = patchOf(w)
		expect(patch.due_date).toBe(toISO(endOfDay(new Date())))
		expect(patch.start_date).toBeNull()
		expect(patch.end_date).toBeNull()
		expect(w.emitted('close')).toHaveLength(1)
	})

	it('applies tomorrow from the quick buttons', async () => {
		const w = mount(DatePicker)
		await w.findAll('.quick button')[1].trigger('click')

		expect(patchOf(w).due_date).toBe(toISO(endOfDay(addDays(new Date(), 1))))
	})

	it('applies a day picked in the calendar', async () => {
		const w = mount(DatePicker)
		const day = w.findAll('.day').find(b => !b.classes('other'))!
		const picked = Number(day.text())
		await day.trigger('click')
		expect(w.findAll('.day.sel').map(b => Number(b.text()))).toContain(picked)

		await w.get('.btn.primary').trigger('click')
		const patch = patchOf(w)
		expect(dateKey(new Date(String(patch.due_date)))).toBe(dateKey(new Date(new Date().getFullYear(), new Date().getMonth(), picked)))
	})

	it('keeps the time when one is set', async () => {
		const w = mount(DatePicker)
		await w.findAll('.quick button')[0].trigger('click')
		await w.get('input.time').setValue('09:30')
		await w.get('.btn.primary').trigger('click')

		const due = new Date(String(patchOf(w).due_date))
		expect(due.getHours()).toBe(9)
		expect(due.getMinutes()).toBe(30)
	})

	it('adds the chosen reminder before the due date', async () => {
		const w = mount(DatePicker)
		await w.findAll('.quick button')[0].trigger('click')
		await w.get('input.time').setValue('09:30')
		await w.findAll('select.sel')[0].setValue('m5')
		await w.get('.btn.primary').trigger('click')

		expect(patchOf(w).reminders).toEqual([{relative_to: 'due_date', relative_period: -300}])
	})

	it('offers day-based reminders for all-day tasks', async () => {
		const w = mount(DatePicker)
		await w.findAll('.quick button')[0].trigger('click')

		const values = w.findAll('select.sel')[0].findAll('option').map(o => (o.element as HTMLOptionElement).value)
		expect(values).toEqual(['none', 'day9', 'dayBefore9'])
	})

	it('clears the schedule and its reminders', async () => {
		const w = mount(DatePicker, {
			props: {
				task: task({due_date: '2026-03-04T10:00:00Z', reminders: [{relative_to: 'due_date', relative_period: -300}]}),
			},
		})
		await w.get('.btn').trigger('click')

		const patch = patchOf(w)
		expect(patch).toMatchObject({due_date: null, start_date: null, end_date: null, reminders: []})
	})

	it('preselects the task date and reminder', () => {
		const due = new Date(2026, 2, 4, 10, 0)
		const w = mount(DatePicker, {
			props: {task: task({due_date: due.toISOString(), reminders: [{relative_to: 'due_date', relative_period: -1800}]})},
		})
		expect(w.findAll('.day.sel').map(b => Number(b.text()))).toEqual([4])
		expect((w.findAll('select.sel')[0].element as HTMLSelectElement).value).toBe('m30')
	})
})
