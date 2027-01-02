<script setup lang="ts">
import {computed} from 'vue'
import SettingSelect from './SettingSelect.vue'
import SettingToggle from './SettingToggle.vue'
import {useData} from '@/stores/data'
import {prefs} from '@/lib/prefs'
import {isLocal} from '@/lib/localMode'
import {t} from '@/lib/i18n'

const data = useData()

const languages = computed(() => [
	{value: 'auto' as const, label: t('languageAuto')},
	{value: 'en' as const, label: 'English'},
	{value: 'fr' as const, label: 'Français'},
])

const lists = computed(() => [
	{value: 0, label: t('inbox')},
	...data.realProjects.map(p => ({value: p.id, label: p.title})),
])
const calendarLists = computed(() => [
	{value: 0, label: t('calendarDefaultListAuto')},
	...lists.value,
])

// 0 in the selects stands for "no list picked" (null in prefs); a list that was since archived or deleted shows as unset.
const defaultList = computed({
	get: () => data.realProjects.some(p => p.id === prefs.defaultListId) ? prefs.defaultListId! : 0,
	set: (id: number) => { prefs.defaultListId = id || null },
})
const calendarList = computed({
	get: () => data.realProjects.some(p => p.id === prefs.calendarDefaultListId) ? prefs.calendarDefaultListId! : 0,
	set: (id: number) => { prefs.calendarDefaultListId = id || null },
})
</script>

<template>
	<div class="s-card">
		<div class="s-row">
			<span>{{ t('language') }}</span>
			<SettingSelect v-model="prefs.language" :options="languages" />
		</div>
	</div>

	<h2 class="s-title">{{ t('newTasks') }}</h2>
	<div class="s-card">
		<div class="s-row">
			<span>{{ t('defaultListSetting') }}</span>
			<SettingSelect v-model="defaultList" :options="lists" />
		</div>
		<div class="s-row">
			<span>{{ t('calendarDefaultList') }}</span>
			<SettingSelect v-model="calendarList" :options="calendarLists" />
		</div>
		<div class="s-desc">{{ t('calendarDefaultListDesc') }}</div>
	</div>

	<template v-if="!isLocal()">
		<h2 class="s-title">{{ t('voiceInput') }}</h2>
		<div class="s-card">
			<div class="s-row">
				<span>{{ t('voiceAi') }}</span>
				<SettingToggle v-model="prefs.voiceAi" />
			</div>
			<div v-if="prefs.voiceAi" class="s-row">
				<span>{{ t('voiceSendAi') }}</span>
				<SettingToggle v-model="prefs.voiceSendAi" />
			</div>
			<div class="s-row">
				<span>{{ t('voiceTasks') }}</span>
				<SettingToggle v-model="prefs.voiceTasks" />
			</div>
			<div v-if="prefs.voiceTasks" class="s-row">
				<span>{{ t('voiceSendTasks') }}</span>
				<SettingToggle v-model="prefs.voiceSendTasks" />
			</div>
			<div v-if="prefs.voiceAi || prefs.voiceTasks" class="s-desc">{{ t('voiceSendDesc') }}</div>
		</div>
	</template>
</template>
