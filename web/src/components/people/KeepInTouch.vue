<script setup lang="ts">
import {computed} from 'vue'
import {Check, HeartHandshake} from 'lucide-vue-next'
import type {Contact} from '@/api/types'
import {usePeople, type ContactPatch} from '@/stores/people'
import {lastContacted, touchDueIn} from '@/lib/people'
import {touchLabel} from '@/lib/peopleTouch'
import {countdownDateValue} from '@/lib/countdowns'
import {dateKey} from '@/lib/dates'
import {t, type MessageKey} from '@/lib/i18n'

/** How often to be in touch with a contact, and when it last happened. */
const props = defineProps<{contact: Contact}>()
const emit = defineEmits<{change: [contact: Contact | null]}>()
const people = usePeople()

const RHYTHMS: [number, MessageKey][] = [
	[0, 'keepInTouchOff'],
	[7, 'keepInTouchWeek'],
	[14, 'keepInTouchTwoWeeks'],
	[30, 'keepInTouchMonth'],
	[90, 'keepInTouchQuarter'],
	[180, 'keepInTouchHalfYear'],
	[365, 'keepInTouchYear'],
]

const options = computed(() => {
	const days = props.contact.keep_in_touch_days
	const list = RHYTHMS.map(([value, label]) => ({
		value,
		label: t(label),
	}))
	// Set over the API to something the menu doesn't offer.
	if (!list.some(o => o.value === days)) {
		list.push({
			value: days,
			label: t('keepInTouchDays', {n: days}),
		})
		list.sort((a, b) => a.value - b.value)
	}
	return list
})

const last = computed(() => {
	const d = lastContacted(props.contact)
	return d ? dateKey(d) : ''
})
const today = computed(() => dateKey(new Date()))
const due = computed(() => touchDueIn(props.contact))

async function save(patch: ContactPatch) {
	emit('change', await people.update(props.contact.id, patch))
}

function setLast(value: string) {
	if (value === last.value) return
	const [y, m, d] = value.split('-').map(Number)
	save({last_contacted: value ? countdownDateValue(new Date(y, m - 1, d)) : '0001-01-01T00:00:00Z'})
}
</script>

<template>
	<section>
		<h4>
			<HeartHandshake :size="15" /> {{ t('keepInTouch') }}
			<span v-if="due !== null" class="due" :class="{overdue: due < 0}">{{ touchLabel(due) }}</span>
		</h4>
		<div class="line">
			<label>
				<span>{{ t('keepInTouchEvery') }}</span>
				<select
					class="input"
					:value="contact.keep_in_touch_days"
					@change="save({keep_in_touch_days: Number(($event.target as HTMLSelectElement).value)})"
				>
					<option v-for="o in options" :key="o.value" :value="o.value">{{ o.label }}</option>
				</select>
			</label>
			<label>
				<span>{{ t('keepInTouchLast') }}</span>
				<input
					class="input"
					type="date"
					:value="last"
					:max="today"
					@change="setLast(($event.target as HTMLInputElement).value)"
				>
			</label>
		</div>
		<button v-if="last !== today" class="btn" @click="setLast(today)"><Check :size="14" /> {{ t('keepInTouchNow') }}</button>
	</section>
</template>

<style scoped>
h4 {
	display: flex;
	align-items: center;
	gap: 7px;
	margin: 0 0 6px;
	font-size: 13px;
	font-weight: 600;
	color: var(--text-2);
}

.due {
	margin-left: auto;
	font-size: 12px;
	font-weight: 400;
	color: var(--text-3);
}

.due.overdue {
	color: var(--danger);
}

.line {
	display: grid;
	grid-template-columns: 1fr 1fr;
	gap: 8px;
	margin-bottom: 8px;
}

label {
	display: flex;
	flex-direction: column;
	gap: 4px;
	min-width: 0;
	font-size: 12px;
	color: var(--text-3);
}

.input {
	min-width: 0;
	color: var(--text);
}
</style>
