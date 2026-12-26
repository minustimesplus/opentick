<script setup lang="ts">
import {computed, ref} from 'vue'
import Modal from '@/components/Modal.vue'
import type {ContactTag} from '@/api/types'
import {usePeople} from '@/stores/people'
import {t} from '@/lib/i18n'

const props = defineProps<{tag: ContactTag}>()
const emit = defineEmits<{close: []}>()
const people = usePeople()

const name = ref(props.tag.name)
const saving = ref(false)
const valid = computed(() => !!name.value.trim())

async function save() {
	if (!valid.value || saving.value) return
	saving.value = true
	const saved = await people.renameTag(props.tag.id, name.value.trim())
	saving.value = false
	if (saved) emit('close')
}
</script>

<template>
	<Modal @close="emit('close')">
		<form class="form" @submit.prevent="save">
			<h3>{{ t('renameTag') }}</h3>
			<input v-model="name" v-focus class="input" :placeholder="t('tagNamePlaceholder')" maxlength="250" required>
			<div class="actions">
				<button type="button" class="btn" @click="emit('close')">{{ t('cancel') }}</button>
				<button type="submit" class="btn primary" :aria-disabled="saving || !valid">{{ t('save') }}</button>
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
	margin: 0 0 6px;
	font-size: 17px;
}

.actions {
	display: flex;
	justify-content: flex-end;
	gap: 8px;
	margin-top: 10px;
}

.btn[aria-disabled="true"] {
	opacity: 0.5;
	cursor: default;
}
</style>
