import {afterEach, describe, expect, it, vi} from 'vitest'
import {mount} from '@vue/test-utils'
import Toasts from './Toasts.vue'
import {dismiss, toast, toasts} from '@/lib/toast'

afterEach(() => {
	toasts.value = []
	vi.useRealTimers()
})

describe('Toasts', () => {
	it('shows nothing without a message', () => {
		const w = mount(Toasts)
		expect(w.findAll('.toast')).toHaveLength(0)
	})

	it('shows messages in the order they were raised', async () => {
		const w = mount(Toasts)
		toast('Saved')
		toast('Deleted')
		await w.vm.$nextTick()
		expect(w.findAll('.toast').map(t => t.text())).toEqual(['Saved', 'Deleted'])
	})

	it('runs an action and dismisses the toast', async () => {
		const w = mount(Toasts)
		const run = vi.fn()
		toast('Task deleted', {label: 'Undo', run})
		await w.vm.$nextTick()

		await w.get('.toast .action').trigger('click')
		expect(run).toHaveBeenCalledOnce()
		expect(w.findAll('.toast')).toHaveLength(0)
	})

	it('has no action button without an action', async () => {
		const w = mount(Toasts)
		toast('Saved')
		await w.vm.$nextTick()
		expect(w.find('.action').exists()).toBe(false)
	})

	it('goes away on its own', async () => {
		vi.useFakeTimers()
		const w = mount(Toasts)
		toast('Saved', undefined, 1000)
		await w.vm.$nextTick()
		expect(w.findAll('.toast')).toHaveLength(1)

		vi.advanceTimersByTime(1001)
		await w.vm.$nextTick()
		expect(w.findAll('.toast')).toHaveLength(0)
	})

	it('dismisses one toast without touching the others', async () => {
		const w = mount(Toasts)
		toast('Saved')
		toast('Deleted')
		await w.vm.$nextTick()

		dismiss(toasts.value[0].id)
		await w.vm.$nextTick()
		expect(w.findAll('.toast').map(t => t.text())).toEqual(['Deleted'])
	})
})
