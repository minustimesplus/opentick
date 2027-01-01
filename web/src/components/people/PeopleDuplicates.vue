<script setup lang="ts">
import {ref} from 'vue'
import ContactAvatar from './ContactAvatar.vue'
import MergeDialog from './MergeDialog.vue'
import type {ContactListItem} from '@/api/types'
import {usePeople} from '@/stores/people'
import {contactSubtitle, duplicateKey} from '@/lib/people'
import {t} from '@/lib/i18n'
import {prefs} from '@/lib/prefs'

defineProps<{openId?: number}>()
const emit = defineEmits<{open: [id: number]}>()
const people = usePeople()

const merging = ref<ContactListItem[] | null>(null)

function dismiss(group: ContactListItem[]) {
	prefs.peopleNotDuplicates = [...prefs.peopleNotDuplicates, duplicateKey(group)]
}
</script>

<template>
	<div v-if="people.loaded && !people.duplicates.length" class="empty-state">
		<div>{{ t('peopleDuplicatesNone') }}</div>
	</div>
	<div v-else class="duplicates">
		<p>{{ t('peopleDuplicatesHint') }}</p>
		<section v-for="group in people.duplicates" :key="duplicateKey(group)" class="card">
			<button
				v-for="c in group"
				:key="c.id"
				class="row"
				:class="{active: c.id === openId}"
				@click="emit('open', c.id)"
			>
				<ContactAvatar :contact="c" :size="34" />
				<span class="who">
					<span class="name">{{ c.name }}</span>
					<span class="sub">{{ [contactSubtitle(c), c.email].filter(Boolean).join(' · ') }}</span>
				</span>
			</button>
			<div class="actions">
				<button class="btn" @click="dismiss(group)">{{ t('peopleNotDuplicates') }}</button>
				<button class="btn primary" @click="merging = group">{{ t('mergeContacts') }}</button>
			</div>
		</section>
	</div>
	<!-- Outside the list, which goes away with the last pair, before the dialog could report back. -->
	<MergeDialog v-if="merging" :contacts="merging" @close="merging = null" @merged="emit('open', $event)" />
</template>

<style scoped>
.duplicates {
	flex: 1;
	min-height: 0;
	overflow: auto;
	padding: 0 8px 24px;
}

p {
	margin: 0 0 12px;
	font-size: 13px;
	color: var(--text-3);
}

.card {
	margin-bottom: 12px;
	padding: 8px;
	border-radius: 12px;
	background: var(--bg-panel);
}

.row {
	display: flex;
	align-items: center;
	gap: 12px;
	width: 100%;
	padding: 8px;
	border-radius: 8px;
	text-align: left;
}

.row:hover,
.row.active {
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
	font-size: 13px;
	color: var(--text-3);
}

.actions {
	display: flex;
	justify-content: flex-end;
	gap: 8px;
	padding: 8px;
}
</style>
