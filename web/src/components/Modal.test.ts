import {afterEach, describe, expect, it} from 'vitest'
import {mount} from '@vue/test-utils'
import Modal from './Modal.vue'

const mounted: {unmount: () => void}[] = []

function open(props: Record<string, unknown> = {}) {
	const w = mount(Modal, {props, slots: {default: '<p class="inside">content</p>'}, attachTo: document.body})
	mounted.push(w)
	return w
}

afterEach(() => {
	while (mounted.length) {
		mounted.pop()?.unmount()
		document.body.innerHTML = ''
	}
})

describe('Modal', () => {
	it('renders its content in a dialog on top of the page', () => {
		open()
		expect(document.body.querySelector('.inside')?.textContent).toBe('content')
		expect(document.body.querySelector('.overlay')).not.toBeNull()
	})

	it('closes on Escape', async () => {
		const w = open()
		window.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape'}))
		await w.vm.$nextTick()
		expect(w.emitted('close')).toHaveLength(1)
	})

	it('ignores other keys', async () => {
		const w = open()
		window.dispatchEvent(new KeyboardEvent('keydown', {key: 'a'}))
		await w.vm.$nextTick()
		expect(w.emitted('close')).toBeUndefined()
	})

	it('closes when the backdrop is pressed', async () => {
		const w = open()
		document.body.querySelector('.overlay')!.dispatchEvent(new MouseEvent('mousedown', {bubbles: true}))
		await w.vm.$nextTick()
		expect(w.emitted('close')).toHaveLength(1)
	})

	it('stays open when its content is pressed', async () => {
		const w = open()
		document.body.querySelector('.inside')!.dispatchEvent(new MouseEvent('mousedown', {bubbles: true}))
		await w.vm.$nextTick()
		expect(w.emitted('close')).toBeUndefined()
	})

	it('stops listening for Escape once unmounted', () => {
		const w = open()
		w.unmount()
		mounted.pop()
		window.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape'}))
		expect(w.emitted('close')).toBeUndefined()
	})
})
