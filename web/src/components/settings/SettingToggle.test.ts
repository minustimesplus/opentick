import {describe, expect, it} from 'vitest'
import {mount} from '@vue/test-utils'
import SettingToggle from './SettingToggle.vue'

describe('SettingToggle', () => {
	it('reads as a switch, off by default', () => {
		const w = mount(SettingToggle, {props: {modelValue: false}})
		expect(w.get('button').attributes('role')).toBe('switch')
		expect(w.get('button').attributes('aria-checked')).toBe('false')
		expect(w.get('button').classes()).not.toContain('on')
	})

	it('shows an on toggle', () => {
		const w = mount(SettingToggle, {props: {modelValue: true}})
		expect(w.get('button').attributes('aria-checked')).toBe('true')
		expect(w.get('button').classes()).toContain('on')
	})

	it('asks the parent for the opposite value and follows it back', async () => {
		const w = mount(SettingToggle, {
			props: {
				modelValue: false,
				'onUpdate:modelValue': (value: boolean) => w.setProps({modelValue: value}),
			},
		})
		await w.get('button').trigger('click')
		expect(w.emitted('update:modelValue')).toEqual([[true]])
		expect(w.get('button').attributes('aria-checked')).toBe('true')

		await w.get('button').trigger('click')
		expect(w.emitted('update:modelValue')).toEqual([[true], [false]])
		expect(w.get('button').attributes('aria-checked')).toBe('false')
	})

	it('does nothing while disabled', async () => {
		const w = mount(SettingToggle, {props: {modelValue: false, disabled: true}})
		expect(w.get('button').attributes('disabled')).toBeDefined()
		await w.get('button').trigger('click')
		expect(w.emitted('update:modelValue')).toBeUndefined()
	})
})
