<script setup lang="ts">
import {nextTick, onBeforeUnmount, ref} from 'vue'
import {Check, Mic, X} from 'lucide-vue-next'
import {api, ApiError} from '@/api/client'
import {isLocal} from '@/lib/localMode'
import {t} from '@/lib/i18n'

const props = defineProps<{target: HTMLInputElement | HTMLTextAreaElement | null}>()
const emit = defineEmits<{edit: [], done: []}>()
const dialog = ref<HTMLDialogElement>()
const phase = ref<'starting' | 'recording' | 'ready' | 'sending' | 'error'>('starting')
const seconds = ref(0)
const levels = ref<number[]>([])
const error = ref('')
let controller: AbortController | undefined
let recorder: MediaRecorder | undefined
let context: AudioContext | undefined
let timer: number | undefined
let pending: (() => Promise<void>) | undefined

function release() {
	clearInterval(timer)
	if (recorder && recorder.state !== 'inactive') recorder.stop()
	recorder?.stream.getTracks().forEach(track => track.stop())
	recorder = undefined
	void context?.close()
	context = undefined
}

function cancel() {
	pending = undefined
	controller?.abort()
	release()
	dialog.value?.close()
}
onBeforeUnmount(cancel)

function fail(message: string) {
	pending = undefined
	controller?.abort()
	release()
	error.value = message
	phase.value = 'error'
}

async function start() {
	if (!props.target) return
	const field = props.target
	const original = field.value
	const start = field.selectionStart ?? original.length
	const end = field.selectionEnd ?? start
	controller = new AbortController()
	const {signal} = controller
	phase.value = 'starting'
	seconds.value = 0
	levels.value = Array(30).fill(0)
	dialog.value?.showModal()
	try {
		const stream = await navigator.mediaDevices.getUserMedia({audio: true})
		if (signal.aborted) {
			stream.getTracks().forEach(track => track.stop())
			return
		}
		try {
			recorder = new MediaRecorder(stream, {mimeType: 'audio/webm;codecs=opus', audioBitsPerSecond: 64000})
		} catch (e) {
			stream.getTracks().forEach(track => track.stop())
			throw e
		}
		context = new AudioContext()
		const analyser = context.createAnalyser()
		context.createMediaStreamSource(stream).connect(analyser)
		const samples = new Float32Array(512)
		const chunks: Blob[] = []
		recorder.ondataavailable = e => chunks.push(e.data)
		recorder.onerror = () => { if (!signal.aborted) fail(t('voiceMicError')) }
		recorder.onstop = () => {
			if (signal.aborted) return
			if (phase.value !== 'sending' && phase.value !== 'ready') return fail(t('voiceMicError'))
			if (phase.value === 'sending') void submit()
			else pending = submit
		}
		async function submit() {
			try {
				const {text} = await api<{text: string}>('POST', '/voice/transcribe', {
					body: new Blob(chunks, {type: 'application/octet-stream'}), signal,
				})
				if (signal.aborted) return
				const insert = (/\S$/.test(original.slice(0, start)) ? ' ' : '') + text +
					(/^\S/.test(original.slice(end)) ? ' ' : '')
				if (field.value !== original || (field.maxLength >= 0 && original.length - (end - start) + insert.length > field.maxLength)) {
					return fail(t('voiceConflict') + ' ' + text)
				}
				dialog.value?.close()
				emit('edit')
				await nextTick()
				if (signal.aborted) return
				field.focus()
				field.setRangeText(insert, start, end, 'end')
				field.dispatchEvent(new Event('input', {bubbles: true}))
				emit('done')
			} catch (e) {
				if (!signal.aborted) fail(e instanceof ApiError ? e.message : t('voiceError'))
			}
		}
		recorder.start()
		phase.value = 'recording'
		const began = performance.now()
		timer = window.setInterval(() => {
			analyser.getFloatTimeDomainData(samples)
			levels.value = [...levels.value.slice(1), Math.min(1, Math.max(...samples) * 5)]
			seconds.value = Math.floor((performance.now() - began) / 1000)
			if (seconds.value >= 300) {
				phase.value = 'ready'
				release()
			}
		}, 80)
	} catch {
		if (!signal.aborted) fail(t('voiceMicError'))
	}
}

function finish() {
	phase.value = 'sending'
	release()
	void pending?.()
	pending = undefined
}
</script>

<template>
	<span v-if="!isLocal()" class="voice">
		<button type="button" class="icon-btn" :title="t('dictate')" :aria-label="t('dictate')" @mousedown.prevent @click.stop="start"><Mic :size="17" /></button>
		<dialog ref="dialog" :aria-label="t('dictate')" @cancel.prevent="cancel" @keydown.stop @click.stop>
			<div class="controls">
				<button type="button" class="icon-btn" :aria-label="t('cancel')" @click="cancel"><X :size="18" /></button>
				<template v-if="phase === 'recording' || phase === 'ready'">
					<div class="wave"><i v-for="(level, i) in levels" :key="i" :style="{height: (3 + level * 28) + 'px'}" /></div>
					<span>{{ Math.floor(seconds / 60) }}:{{ String(seconds % 60).padStart(2, '0') }}</span>
					<button type="button" class="icon-btn" :aria-label="t('voiceFinish')" :title="t('voiceFinish')" @click="finish"><Check :size="20" /></button>
				</template>
				<span v-else role="status">{{ phase === 'error' ? error : phase === 'sending' ? t('voiceSending') : t('voiceStarting') }}</span>
			</div>
			<small v-if="phase === 'recording' || phase === 'ready'">{{ t('voicePrivacy') }}</small>
		</dialog>
	</span>
</template>

<style scoped>
.voice { display: inline-flex; flex: none; color: var(--text-3); }
dialog { margin: auto; padding: 16px; max-width: min(420px, 90vw); border-radius: 14px; border: 1px solid var(--border); background: var(--bg-input); color: var(--text); font-size: 14px; white-space: normal; user-select: text; }
dialog::backdrop { background: rgb(0 0 0 / 28%); }
.controls, .wave { display: flex; align-items: center; gap: 10px; font-variant-numeric: tabular-nums; }
.wave { height: 32px; gap: 2px; }
.wave i { width: 3px; border-radius: 2px; background: var(--accent); }
small { display: block; text-align: center; margin-top: 8px; color: var(--text-2); }
</style>
