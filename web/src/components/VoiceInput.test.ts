import {afterEach, expect, it, vi} from 'vitest'
import {flushPromises, mount} from '@vue/test-utils'
import {api} from '@/api/client'
import VoiceInput from './VoiceInput.vue'

vi.mock('@/api/client', () => ({api: vi.fn()}))

afterEach(() => {
	vi.restoreAllMocks()
	vi.unstubAllGlobals()
	vi.clearAllMocks()
	document.body.replaceChildren()
})

async function record() {
	const stop = vi.fn()
	vi.stubGlobal('navigator', {language: 'en', mediaDevices: {getUserMedia: async () => ({getTracks: () => [{stop}]})}})
	vi.stubGlobal('AudioContext', class {
		createAnalyser() { return {getFloatTimeDomainData() {}} }
		createMediaStreamSource() { return {connect() {}} }
		close() {}
	})
	vi.stubGlobal('MediaRecorder', class {
		state = 'inactive'
		stream: MediaStream
		constructor(stream: MediaStream) { this.stream = stream }
		onstop = () => {}
		start() { this.state = 'recording' }
		stop() { queueMicrotask(() => this.onstop()) }
	})
	const target = document.createElement('textarea')
	document.body.append(target)
	target.value = 'first old last'
	target.setSelectionRange(6, 9)
	const wrapper = mount(VoiceInput, {props: {target}, attachTo: document.body})
	await wrapper.get('button').trigger('click')
	await flushPromises()
	return {wrapper, target, stop}
}

it('inserts the transcript at the selection and sends an input event', async () => {
	vi.mocked(api).mockResolvedValue({text: 'new'})
	const {wrapper, target, stop} = await record()
	const edited = vi.fn()
	target.addEventListener('input', edited)
	await wrapper.findAll('dialog button')[1].trigger('click')
	await flushPromises()
	expect(stop).toHaveBeenCalledOnce()
	expect(api).toHaveBeenCalledWith('POST', '/voice/transcribe', expect.objectContaining({body: expect.any(Blob)}))
	expect(target.value).toBe('first new last')
	expect(edited).toHaveBeenCalledOnce()
	expect(wrapper.emitted('done')).toHaveLength(1)
	wrapper.unmount()
})

it('discards a cancelled recording without uploading', async () => {
	const {wrapper, target, stop} = await record()
	await wrapper.get('dialog button').trigger('click')
	await flushPromises()
	expect(stop).toHaveBeenCalledOnce()
	expect(api).not.toHaveBeenCalled()
	expect(target.value).toBe('first old last')
	expect(wrapper.emitted('done')).toBeUndefined()
	wrapper.unmount()
})
