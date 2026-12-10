import {afterEach, describe, expect, it} from 'vitest'
import {mount} from '@vue/test-utils'
import MultiSelect from './MultiSelect.vue'

const options = [
	{value: 1, label: 'Work'},
	{value: 2, label: 'Home'},
	{value: 3, label: 'Errands'},
]

const mounted: {unmount: () => void}[] = []

function open(props: Record<string, unknown> = {}) {
	const w = mount(MultiSelect, {props: {options, modelValue: [], ...props}, attachTo: document.body})
	mounted.push(w)
	return w
}

function items() {
	return [...document.body.querySelectorAll<HTMLElement>('.options .menu-item')]
}

afterEach(() => {
	while (mounted.length) mounted.pop()?.unmount()
	document.body.innerHTML = ''
})

describe('MultiSelect', () => {
	it('summarises an empty selection as all', () => {
		expect(open().get('.summary').text()).toBe('All')
	})

	it('summarises the selected labels in option order', () => {
		expect(open({modelValue: [3, 1]}).get('.summary').text()).toBe('Work, Errands')
	})

	it('lists every option once opened', async () => {
		const w = open()
		await w.get('.select').trigger('click')
		expect(items().map(i => i.textContent?.trim())).toEqual(['All', 'Work', 'Home', 'Errands'])
	})

	it('adds a value to the selection', async () => {
		const w = open({modelValue: [1]})
		await w.get('.select').trigger('click')
		items()[2].click()
		expect(w.emitted('update:modelValue')).toEqual([[[1, 2]]])
	})

	it('removes a value that is already selected', async () => {
		const w = open({modelValue: [1, 2]})
		await w.get('.select').trigger('click')
		items()[1].click()
		expect(w.emitted('update:modelValue')).toEqual([[[2]]])
	})

	it('clears the selection with all', async () => {
		const w = open({modelValue: [1, 3]})
		await w.get('.select').trigger('click')
		items()[0].click()
		expect(w.emitted('update:modelValue')).toEqual([[[]]])
	})

	it('reports the selection in option order, not click order', async () => {
		const w = open({modelValue: [3]})
		await w.get('.select').trigger('click')
		items()[1].click()
		expect(w.emitted('update:modelValue')).toEqual([[[1, 3]]])
	})
})
