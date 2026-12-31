<script setup lang="ts">
import {computed, ref} from 'vue'
import Modal from '@/components/Modal.vue'
import type {BlockList} from '@/lib/desktop'
import {blockerError, fmtMoment, lockChips} from '@/lib/blocker'
import {t} from '@/lib/i18n'
import {useBlocker} from '@/stores/blocker'

const props = defineProps<{list: BlockList}>()
const emit = defineEmits<{close: []}>()
const store = useBlocker()

const CHOICES = [25, 60, 120, 240, 480]
const extending = !!props.list.active
const minutes = ref<number | null>(60)
const custom = ref(false)
const customMinutes = ref(90)
const busy = ref(false)
const error = ref('')

// The helper refuses an endless block that only its end could unlock.
const endless = computed(() => !props.list.locks.timer)
const chosen = computed(() => custom.value ? Math.round(customMinutes.value) || 0 : minutes.value ?? 0)
const end = computed(() => chosen.value ? new Date(store.now + chosen.value * 60_000).toISOString() : null)
const longer = computed(() => !extending || !end.value || end.value > (props.list.active?.until ?? ''))

function label(n: number) {
	return n < 60 ? `${n} ${t('minutesUnit')}` : t('blkHours', {n: n / 60})
}

function pick(n: number | null) {
	minutes.value = n
	custom.value = false
}

async function start() {
	if (busy.value || !longer.value || (custom.value && chosen.value < 1)) return
	busy.value = true
	const code = await store.turnOn(props.list.id, chosen.value)
	busy.value = false
	if (code) error.value = blockerError(code)
	else emit('close')
}
</script>

<template>
	<Modal :width="420" @close="emit('close')">
		<form class="form" @submit.prevent="start">
			<h3>{{ extending ? t('blkExtend') : t('blkTurnOnTitle', {name: list.name}) }}</h3>
			<div class="muted">{{ t('blkForHowLong') }}</div>
			<div class="choices" role="radiogroup">
				<button
					v-for="n in CHOICES"
					:key="n"
					type="button"
					role="radio"
					class="choice"
					:class="{on: !custom && minutes === n}"
					:aria-checked="!custom && minutes === n"
					@click="pick(n)"
				>
					{{ label(n) }}
				</button>
				<button type="button" role="radio" class="choice" :class="{on: custom}" :aria-checked="custom" @click="custom = true">{{ t('blkCustom') }}</button>
				<button
					v-if="endless"
					type="button"
					role="radio"
					class="choice wide"
					:class="{on: !custom && minutes === null}"
					:aria-checked="!custom && minutes === null"
					@click="pick(null)"
				>
					{{ t('blkUntilOff') }}
				</button>
			</div>
			<label v-if="custom" class="custom">
				<input v-model.number="customMinutes" v-focus class="input" type="number" min="1" max="43200" required>
				{{ t('minutesUnit') }}
			</label>
			<div v-if="end" class="until">{{ t('blkOnUntil', {time: fmtMoment(end)}) }}</div>
			<div v-if="lockChips(list.locks).length" class="muted small">{{ t('blkLocks') }}: {{ lockChips(list.locks).join(' + ') }}</div>
			<div v-if="!extending && list.apps.length" class="muted small">{{ t('blkSaveWork') }}</div>
			<p v-if="error" class="error" role="alert">{{ error }}</p>
			<div class="actions">
				<button type="button" class="btn" @click="emit('close')">{{ t('cancel') }}</button>
				<button type="submit" class="btn primary" :disabled="!longer">{{ extending ? t('blkExtend') : t('blkTurnOn') }}</button>
			</div>
		</form>
	</Modal>
</template>

<style scoped>
.form {
	display: flex;
	flex-direction: column;
	gap: 10px;
}

h3 {
	margin: 0;
	font-size: 17px;
}

.choices {
	display: grid;
	grid-template-columns: repeat(3, 1fr);
	gap: 8px;
}

.choice {
	height: 36px;
	border-radius: 8px;
	background: var(--bg-input);
	color: var(--text-2);
}

.choice:hover {
	background: var(--bg-hover);
}

.choice.on {
	background: var(--accent-soft);
	color: var(--accent);
	font-weight: 600;
}

.wide {
	grid-column: 1 / -1;
}

.custom {
	display: flex;
	align-items: center;
	gap: 8px;
}

.custom .input {
	width: 100px;
}

.until {
	font-weight: 600;
}

.small {
	font-size: 12px;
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
	margin-top: 6px;
}
</style>
