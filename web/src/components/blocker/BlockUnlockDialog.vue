<script setup lang="ts">
import {computed, ref, watch} from 'vue'
import {Check, Hourglass, KeyRound, Lock, RotateCcw, TextCursorInput} from 'lucide-vue-next'
import Modal from '@/components/Modal.vue'
import type {BlockList} from '@/lib/desktop'
import {blockerError, fmtMoment} from '@/lib/blocker'
import {t} from '@/lib/i18n'
import {useBlocker} from '@/stores/blocker'
import {fmtClock} from '@/stores/focus'

const props = defineProps<{list: BlockList}>()
const emit = defineEmits<{close: []}>()
const store = useBlocker()

const password = ref('')
const text = ref('')
const busy = ref(false)
const error = ref('')

const locks = computed(() => props.list.locks)
const active = computed(() => props.list.active)
// Ended by itself while this was open.
watch(active, a => {
	if (!a) emit('close')
})

const waitLeft = computed(() => {
	const ready = active.value?.unlock_ready
	return ready ? Math.max(0, Math.ceil((new Date(ready).getTime() - store.now) / 1000)) : null
})
const retryAt = computed(() => {
	const at = active.value?.retry_at
	return at && new Date(at).getTime() > store.now ? at : null
})
const ready = computed(() => !locks.value.timer
	&& (!locks.value.restart || active.value?.restarted)
	&& (!locks.value.delay_minutes || waitLeft.value === 0)
	&& (!locks.value.random_text || text.value === active.value?.challenge)
	&& (!locks.value.has_password || (!!password.value && !retryAt.value)))

async function wait() {
	const code = await store.requestUnlock(props.list.id)
	if (code) error.value = blockerError(code)
}

async function turnOff() {
	if (busy.value || !ready.value) return
	busy.value = true
	error.value = ''
	const code = await store.turnOff(props.list.id, password.value, text.value)
	busy.value = false
	if (!code) {
		emit('close')
		return
	}
	password.value = ''
	// The time it can be tried again is shown on its own.
	if (code !== 'throttled') error.value = blockerError(code)
}
</script>

<template>
	<Modal :width="440" @close="emit('close')">
		<form class="form" @submit.prevent="turnOff">
			<h3>{{ t('blkTurnOffTitle', {name: list.name}) }}</h3>
			<template v-if="active">
				<div v-if="locks.timer" class="step">
					<Lock :size="18" />
					<div>{{ t('blkStepTimer', {time: active.until ? fmtMoment(active.until) : ''}) }}</div>
				</div>
				<template v-else>
					<div v-if="locks.restart" class="step" :class="{done: active.restarted}">
						<component :is="active.restarted ? Check : RotateCcw" :size="18" />
						<div>{{ active.restarted ? t('blkStepRestartDone') : t('blkStepRestart') }}</div>
					</div>
					<div v-if="locks.delay_minutes" class="step" :class="{done: waitLeft === 0}">
						<component :is="waitLeft === 0 ? Check : Hourglass" :size="18" />
						<div v-if="waitLeft === null" class="col">
							{{ t('blkStepDelay', {n: locks.delay_minutes}) }}
							<button type="button" class="btn" @click="wait">{{ t('blkStepDelayStart') }}</button>
						</div>
						<div v-else>{{ waitLeft ? t('blkStepDelayLeft', {time: fmtClock(waitLeft)}) : t('blkStepDelayDone') }}</div>
					</div>
					<div v-if="locks.random_text" class="step" :class="{done: text === active.challenge}">
						<component :is="text === active.challenge ? Check : TextCursorInput" :size="18" />
						<div class="col">
							<label for="blk-text">{{ t('blkStepText') }}</label>
							<code class="challenge">{{ active.challenge }}</code>
							<textarea
								id="blk-text"
								v-model="text"
								class="input typed"
								spellcheck="false"
								autocomplete="off"
								@paste.prevent
								@drop.prevent
								@keydown.enter.prevent="turnOff"
							/>
						</div>
					</div>
					<div v-if="locks.has_password" class="step">
						<KeyRound :size="18" />
						<div class="col">
							<label for="blk-pw">{{ t('blkStepPassword') }}</label>
							<input id="blk-pw" v-model="password" class="input" type="password" autocomplete="off" maxlength="200">
							<div v-if="retryAt" class="error">{{ t('blkErrThrottled', {time: fmtMoment(retryAt)}) }}</div>
						</div>
					</div>
				</template>
			</template>
			<p v-if="error" class="error" role="alert">{{ error }}</p>
			<div class="actions">
				<button type="button" class="btn" @click="emit('close')">{{ t('close') }}</button>
				<button v-if="!locks.timer" type="submit" class="btn primary" :disabled="!ready">{{ t('blkTurnOff') }}</button>
			</div>
		</form>
	</Modal>
</template>

<style scoped>
.form {
	display: flex;
	flex-direction: column;
	gap: 14px;
}

h3 {
	margin: 0;
	font-size: 17px;
}

.step {
	display: grid;
	grid-template-columns: 18px 1fr;
	gap: 12px;
	font-variant-numeric: tabular-nums;
}

.step > svg {
	margin-top: 1px;
	color: var(--text-3);
}

.step.done > svg {
	color: var(--accent);
}

.col {
	display: flex;
	flex-direction: column;
	align-items: flex-start;
	gap: 8px;
	min-width: 0;
}

.challenge {
	padding: 8px 10px;
	border-radius: 6px;
	background: var(--bg-input);
	font-size: 15px;
	line-height: 1.6;
	letter-spacing: 1px;
	word-break: break-all;
	user-select: none;
}

.typed {
	height: 72px;
	padding: 8px 10px;
	font-family: monospace;
	font-size: 15px;
	resize: none;
}

.error {
	margin: 0;
	font-size: 13px;
	color: var(--danger);
}

.actions {
	display: flex;
	justify-content: flex-end;
	gap: 8px;
}

.btn.primary:disabled {
	opacity: 0.5;
}
</style>
