<script setup lang="ts">
import {ref} from 'vue'
import ContactAvatar from './ContactAvatar.vue'
import Modal from '@/components/Modal.vue'
import type {ContactListItem} from '@/api/types'
import {usePeople} from '@/stores/people'
import {contactSubtitle, fullness} from '@/lib/people'
import {t} from '@/lib/i18n'
import {toast} from '@/lib/toast'

const props = defineProps<{contacts: ContactListItem[]}>()
const emit = defineEmits<{close: [], merged: [id: number]}>()
const people = usePeople()

// The fullest one is most likely the one to keep.
const keep = ref(props.contacts.reduce((a, b) => fullness(b) > fullness(a) ? b : a).id)
const saving = ref(false)

async function merge() {
	if (saving.value) return
	saving.value = true
	const merged = await people.merge(keep.value, props.contacts.map(c => c.id).filter(id => id !== keep.value))
	saving.value = false
	if (!merged) return
	toast(t('contactsMerged', {name: merged.name}))
	emit('merged', merged.id)
	emit('close')
}
</script>

<template>
	<Modal @close="emit('close')">
		<form class="form" @submit.prevent="merge">
			<h3>{{ t('mergeContactsTitle', {n: contacts.length}) }}</h3>
			<p>{{ t('mergeContactsHint') }}</p>
			<div class="choices">
				<label v-for="c in contacts" :key="c.id" class="choice" :class="{on: keep === c.id}">
					<input v-model="keep" type="radio" name="merge-keep" :value="c.id">
					<ContactAvatar :contact="c" :size="32" />
					<span class="who">
						<span class="name">{{ c.name }}</span>
						<span class="sub">{{ [contactSubtitle(c), c.email, c.phone].filter(Boolean).join(' · ') }}</span>
					</span>
				</label>
			</div>
			<div class="actions">
				<button type="button" class="btn" @click="emit('close')">{{ t('cancel') }}</button>
				<button type="submit" class="btn primary" :aria-disabled="saving">{{ t('mergeContacts') }}</button>
			</div>
		</form>
	</Modal>
</template>

<style scoped>
.form {
	display: flex;
	flex-direction: column;
	gap: 8px;
}

h3 {
	margin: 0;
	font-size: 17px;
}

p {
	margin: 0 0 4px;
	font-size: 13px;
	line-height: 1.5;
	color: var(--text-2);
}

.choices {
	display: flex;
	flex-direction: column;
	gap: 4px;
	max-height: 50vh;
	overflow: auto;
}

.choice {
	display: flex;
	align-items: center;
	gap: 10px;
	padding: 8px 10px;
	border-radius: 8px;
	cursor: pointer;
}

.choice:hover,
.choice.on {
	background: var(--bg-hover);
}

.who {
	display: flex;
	flex-direction: column;
	min-width: 0;
}

.name {
	font-weight: 500;
}

.sub {
	overflow: hidden;
	text-overflow: ellipsis;
	white-space: nowrap;
	font-size: 12px;
	color: var(--text-3);
}

.actions {
	display: flex;
	justify-content: flex-end;
	gap: 8px;
	margin-top: 8px;
}

.btn[aria-disabled="true"] {
	opacity: 0.5;
	cursor: default;
}
</style>
