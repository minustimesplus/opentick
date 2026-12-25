<script setup lang="ts">
import {computed, onMounted, ref} from 'vue'
import {ExternalLink} from 'lucide-vue-next'
import SettingSelect from './SettingSelect.vue'
import {DEFAULT_MODEL} from '@/lib/ai/gemini'
import {t} from '@/lib/i18n'
import {prefs} from '@/lib/prefs'
import {toast} from '@/lib/toast'
import {useAi} from '@/stores/ai'

const ai = useAi()
const key = ref('')
const error = ref('')
const saving = ref(false)

onMounted(async () => {
	await ai.loadStatus()
	if (ai.hasKey && !ai.models.length) error.value = await ai.loadModels()
})

const model = computed({
	get: () => prefs.aiModel || DEFAULT_MODEL,
	set: value => { prefs.aiModel = value },
})

const options = computed(() => {
	const list = ai.models.map(m => ({value: m.id, label: m.name}))
	// Without the list (offline), or if Google retired the model, still show what is set.
	if (!list.some(o => o.value === model.value)) list.unshift({value: model.value, label: model.value})
	return list
})

async function save() {
	if (saving.value) return
	saving.value = true
	error.value = await ai.saveKey(key.value)
	saving.value = false
	if (error.value) return
	key.value = ''
	toast(t('saved'))
}

async function remove() {
	error.value = ''
	await ai.clearKey()
}
</script>

<template>
	<h2 class="s-title">Gemini</h2>
	<div class="s-card">
		<div v-if="ai.hasKey" class="s-row">
			<span>{{ t('geminiKey') }}</span>
			<span class="s-links">
				<span class="s-value">{{ t('geminiKeySaved') }}</span>
				<button class="s-link danger" @click="remove">{{ t('remove') }}</button>
			</span>
		</div>
		<form v-else class="s-row" @submit.prevent="save">
			<label for="gemini-key">{{ t('geminiKey') }}</label>
			<span class="key">
				<input id="gemini-key" v-model="key" class="input" type="password" autocomplete="off" spellcheck="false" required>
				<button class="btn" :disabled="saving || !key.trim()">{{ t(saving ? 'geminiChecking' : 'save') }}</button>
			</span>
		</form>
		<div v-if="ai.hasKey" class="s-row">
			<span>{{ t('geminiModel') }}</span>
			<SettingSelect v-model="model" :options="options" searchable />
		</div>
	</div>
	<p v-if="error" class="note error" role="alert">{{ error }}</p>
	<p v-if="!ai.persistent" class="note">{{ t('geminiNoKeychain') }}</p>
	<p class="note last">
		{{ t('geminiPrivacy') }}
		<a class="s-link" href="https://aistudio.google.com/apikey" target="_blank" rel="noopener">{{ t('geminiGetKey') }} <ExternalLink :size="11" /></a>
		·
		<a class="s-link" href="https://ai.google.dev/gemini-api/terms" target="_blank" rel="noopener">{{ t('geminiTerms') }} <ExternalLink :size="11" /></a>
	</p>
</template>

<style scoped>
.key {
	display: flex;
	gap: 8px;
}

.key .input {
	width: 240px;
	height: 28px;
}

.key .btn {
	height: 28px;
}

.btn:disabled {
	opacity: 0.5;
	cursor: default;
}

.note {
	margin: 0 15px 12px;
	font-size: 12px;
	line-height: 1.5;
	color: var(--text-3);
}

.note a {
	font-size: 12px;
}

.note.last {
	margin-bottom: 26px;
}

.note.error {
	color: var(--danger);
}
</style>
