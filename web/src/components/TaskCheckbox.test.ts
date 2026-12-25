import {describe, expect, it} from 'vitest'
import {mount} from '@vue/test-utils'
import TaskCheckbox from './TaskCheckbox.vue'

describe('TaskCheckbox', () => {
	it('reads as an unchecked checkbox for an open task', () => {
		const w = mount(TaskCheckbox, {props: {done: false}})
		const box = w.get('button')
		expect(box.attributes('role')).toBe('checkbox')
		expect(box.attributes('aria-checked')).toBe('false')
		expect(box.classes()).not.toContain('done')
		expect(w.find('svg').exists()).toBe(false)
	})

	it('ticks a completed task', () => {
		const w = mount(TaskCheckbox, {props: {done: true}})
		expect(w.get('button').attributes('aria-checked')).toBe('true')
		expect(w.get('button').classes()).toContain('done')
		expect(w.find('svg path').attributes('d')).toBe('M4 8.2l2.6 2.6L12 5.4')
	})

	it('crosses a task marked as wont do', () => {
		const w = mount(TaskCheckbox, {props: {done: true, wontDo: true}})
		expect(w.get('button').classes()).toContain('wont-do')
		expect(w.find('svg path').attributes('d')).toBe('M5 5l6 6M11 5l-6 6')
	})

	it('colors the box by priority', () => {
		expect(mount(TaskCheckbox, {props: {done: false, priority: 0}}).get('button').attributes('style')).toContain('var(--prio-none)')
		expect(mount(TaskCheckbox, {props: {done: false, priority: 2}}).get('button').attributes('style')).toContain('var(--prio-medium)')
		expect(mount(TaskCheckbox, {props: {done: false, priority: 5}}).get('button').attributes('style')).toContain('var(--prio-high)')
	})

	it('takes the surrounding color on colored rows', () => {
		expect(mount(TaskCheckbox, {props: {done: false, priority: 5, onColor: true}}).get('button').attributes('style')).toContain('currentColor')
	})

	it('only reports the toggle, without bubbling the click to the row', async () => {
		const parent = mount({
			components: {TaskCheckbox},
			data: () => ({clicks: 0}),
			template: '<div @click="clicks++"><TaskCheckbox :done="false" @toggle="clicks += 10" /></div>',
		})
		await parent.get('button').trigger('click')
		expect(parent.vm.clicks).toBe(10)
	})
})
