<script setup lang="ts">
import {computed, ref, watch} from 'vue'
import {ExternalLink} from 'lucide-vue-next'
import SettingToggle from './SettingToggle.vue'
import {t} from '@/lib/i18n'
import {toast} from '@/lib/toast'
import {useAgents} from '@/stores/agents'
import {useAi} from '@/stores/ai'

const GUIDE = 'https://github.com/minustimesplus/opentick/blob/main/docs/hermes.md'

const agents = useAgents()
const ai = useAi()
const address = ref('')
const key = ref('')
const error = ref('')
const saving = ref(false)

const config = computed(() => agents.config)

/** Returns whether it worked. */
async function save(enabled: boolean, url = config.value?.hermes_url ?? '', newKey = '', watchMail?: boolean): Promise<boolean> {
	if (saving.value) return false
	saving.value = true
	error.value = await agents.saveHermes({
		url,
		enabled,
		key: newKey || undefined,
		watch_mail: watchMail,
	})
	saving.value = false
	return !error.value
}

const enabled = computed({
	get: () => !!config.value?.hermes_enabled,
	set: value => { save(value) },
})

const watchMail = computed({
	get: () => !!config.value?.hermes_watch_mail,
	set: value => { save(true, undefined, '', value) },
})

/** What a messenger needs to share the conversation. */
const session = computed(() => ai.chats.find(c => c.main)?.hermes_session ?? '')
watch(() => config.value?.hermes_enabled, on => {
	if (on) ai.loadChats().catch(() => {})
}, {immediate: true})

async function copySession() {
	try {
		await navigator.clipboard.writeText(session.value)
		toast(t('copied'))
	} catch (e) {
		toast((e as Error).message)
	}
}

async function connect() {
	if (!await save(true, address.value, key.value.trim())) return
	key.value = ''
	toast(t('hermesWorks'))
}

async function test() {
	if (await save(true)) toast(t('hermesWorks'))
}

async function remove() {
	if (confirm(t('hermesRemoveConfirm'))) await save(false, '')
}
</script>

<template>
	<template v-if="config?.hermes_available">
		<h2 class="s-title">Hermes</h2>
		<p class="note">{{ t('hermesIntro') }}</p>
		<div v-if="config.hermes_key_set" class="s-card">
			<div class="s-row">
				<span>{{ t('hermesUse') }}</span>
				<SettingToggle v-model="enabled" :disabled="saving" :aria-label="t('hermesUse')" />
			</div>
			<div v-if="config.hermes_enabled" class="s-row">
				<span>{{ t('hermesWatchMail') }}<small>{{ t('hermesWatchMailHint') }}</small></span>
				<SettingToggle v-model="watchMail" :disabled="saving" :aria-label="t('hermesWatchMail')" />
			</div>
			<div v-if="config.hermes_enabled" class="s-row">
				<span>{{ t('hermesLink') }}<small>{{ t(session ? 'hermesLinkHint' : 'hermesLinkFirst') }}</small></span>
				<button v-if="session" class="s-link copy" :title="session" @click="copySession">{{ t('hermesCopyId') }}</button>
			</div>
			<div class="s-row">
				<span>{{ t('hermesUrl') }}</span>
				<span class="s-links">
					<span class="s-value">{{ config.hermes_url }}</span>
					<button v-if="config.hermes_enabled" class="s-link" :disabled="saving" @click="test">{{ t(saving ? 'geminiChecking' : 'hermesTest') }}</button>
				</span>
			</div>
			<div class="s-row">
				<span>{{ t('hermesKey') }}</span>
				<span class="s-links">
					<span class="s-value">{{ t('hermesKeySaved') }}</span>
					<button class="s-link danger" @click="remove">{{ t('remove') }}</button>
				</span>
			</div>
		</div>
		<form v-else class="s-card" @submit.prevent="connect">
			<div class="s-row">
				<label for="hermes-url">{{ t('hermesUrl') }}</label>
				<input id="hermes-url" v-model="address" class="input" placeholder="http://hermes:8642" autocomplete="off" spellcheck="false" required>
			</div>
			<div class="s-row">
				<label for="hermes-key">{{ t('hermesKey') }}</label>
				<input id="hermes-key" v-model="key" class="input" type="password" autocomplete="off" spellcheck="false" required>
			</div>
			<div class="s-row end">
				<button class="btn" :disabled="saving || !address.trim() || !key.trim()">{{ t(saving ? 'geminiChecking' : 'hermesConnect') }}</button>
			</div>
		</form>
		<p v-if="error" class="note error" role="alert">{{ error }}</p>
		<p class="note last">
			{{ t('hermesOnePerson') }}
			<a class="s-link" :href="GUIDE" target="_blank" rel="noopener">{{ t('hermesGuide') }} <ExternalLink :size="11" /></a>
		</p>
	</template>
</template>

<style scoped>
.input {
	width: 260px;
	max-width: 60%;
	height: 28px;
}

small {
	display: block;
	font-size: 12px;
	color: var(--text-3);
}

.copy {
	flex-shrink: 0;
}

.end {
	justify-content: flex-end;
}

.btn {
	height: 28px;
}

.btn:disabled,
.s-link:disabled {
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
