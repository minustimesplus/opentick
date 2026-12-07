<script setup lang="ts">
import {computed, reactive} from 'vue'
import {CircleQuestionMark, ChevronDown} from 'lucide-vue-next'
import SettingCheckbox from './SettingCheckbox.vue'
import SettingSelect from './SettingSelect.vue'
import SettingToggle from './SettingToggle.vue'
import {useData} from '@/stores/data'
import {prefs} from '@/lib/prefs'
import {t, type MessageKey} from '@/lib/i18n'

const data = useData()

// Not wired up yet: none of these change how tasks are added.
const state = reactive({
	dateRecognition: true,
	removeDateText: true,
	tagRecognition: true,
	removeTagText: true,
	urlParsing: true,
	defaultDate: 'tomorrow',
	dateMode: 'date',
	duration: 120,
	reminderTimed: 'none',
	reminderAllDay: 'none',
	priority: 'medium',
	tag: 'none',
	addTo: 'top',
	overdue: 'top',
	miniCalendar: false,
})

const opts = (keys: [string, MessageKey][]) => keys.map(([value, key]) => ({value, label: t(key)}))

const languages = computed(() => [
	{value: 'auto' as const, label: t('languageAuto')},
	{value: 'en' as const, label: 'English'},
	{value: 'fr' as const, label: 'Français'},
])

const dates = computed(() => opts([
	['none', 'none'], ['today', 'today'], ['tomorrow', 'tomorrow'], ['dayAfter', 'dayAfterTomorrow'], ['nextWeek', 'nextWeek'],
]))
const dateModes = computed(() => opts([['date', 'date'], ['duration', 'duration']]))
const durations = computed(() => [10, 15, 30, 45, 60, 90, 120, 150, 180, 1440].map(min => ({value: min, label: durationLabel(min)})))
const timedReminders = computed(() => opts([
	['none', 'none'], ['onTime', 'remOnTime'], ['5m', 'remBefore5m'], ['30m', 'remBefore30m'], ['1h', 'remBefore1h'], ['1d', 'remBefore1d'], ['end', 'reminderAtEnd'],
]))
const allDayReminders = computed(() => opts([
	['none', 'none'], ['0d', 'remDay9'], ['1d', 'remDayBefore9'], ['2d', 'reminder2dAt9'], ['3d', 'reminder3dAt9'], ['1w', 'reminder1wAt9'],
]))
const priorities = computed(() => opts([['none', 'none'], ['low', 'low'], ['medium', 'medium'], ['high', 'high']]))
const tags = computed(() => opts([['none', 'none']]))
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
const positions = computed(() => opts([['top', 'topOfList'], ['bottom', 'bottomOfList']]))

function durationLabel(min: number) {
	if (min === 1440) return t('durationDay')
	const h = Math.floor(min / 60)
	const m = min % 60
	if (!h) return t('durationMins', {n: m})
	const hours = h === 1 ? t('durationHour') : t('durationHours', {n: h})
	return m ? `${hours} ${t('durationMins', {n: m})}` : hours
}
</script>

<template>
	<div class="s-card">
		<div class="s-row">
			<span>{{ t('language') }}</span>
			<SettingSelect v-model="prefs.language" :options="languages" />
		</div>
	</div>

	<h2 class="s-title">{{ t('smartRecognition') }} <span class="s-soon">{{ t('comingSoon') }}</span></h2>
	<div class="s-card soon">
		<div class="s-row">
			<span>{{ t('dateRecognition') }}</span>
			<SettingToggle v-model="state.dateRecognition" disabled />
		</div>
		<div class="s-desc">{{ t('dateRecognitionDesc') }}</div>
		<label class="s-check">
			<SettingCheckbox v-model="state.removeDateText" disabled />
			{{ t('removeDateText') }}
		</label>
		<div class="s-row">
			<span>{{ t('tagRecognition') }}</span>
			<SettingToggle v-model="state.tagRecognition" disabled />
		</div>
		<div class="s-desc">{{ t('tagRecognitionDesc') }}</div>
		<label class="s-check">
			<SettingCheckbox v-model="state.removeTagText" disabled />
			{{ t('removeTagText') }}
		</label>
		<div class="s-row">
			<span>{{ t('urlParsing') }}</span>
			<SettingToggle v-model="state.urlParsing" disabled />
		</div>
		<div class="s-desc">{{ t('urlParsingDesc') }}</div>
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

	<h2 class="s-title">{{ t('taskDefault') }} <CircleQuestionMark :size="13" /> <span class="s-soon">{{ t('comingSoon') }}</span></h2>
	<div class="s-card soon">
		<div class="s-row">
			<span>{{ t('defaultDate') }}</span>
			<SettingSelect v-model="state.defaultDate" :options="dates" disabled />
		</div>
		<div class="s-row">
			<span>{{ t('defaultDateMode') }}</span>
			<SettingSelect v-model="state.dateMode" :options="dateModes" disabled />
		</div>
		<div class="s-row">
			<span>{{ t('defaultDuration') }}</span>
			<SettingSelect v-model="state.duration" :options="durations" disabled />
		</div>
		<div class="s-row">
			<span>{{ t('defaultReminderTimed') }}</span>
			<SettingSelect v-model="state.reminderTimed" :options="timedReminders" disabled />
		</div>
		<div class="s-row">
			<span>{{ t('defaultReminderAllDay') }}</span>
			<SettingSelect v-model="state.reminderAllDay" :options="allDayReminders" disabled />
		</div>
	</div>
	<div class="s-card soon">
		<div class="s-row">
			<span>{{ t('defaultPriority') }}</span>
			<SettingSelect v-model="state.priority" :options="priorities" disabled />
		</div>
		<div class="s-row">
			<span>{{ t('defaultTag') }}</span>
			<SettingSelect v-model="state.tag" :options="tags" disabled />
		</div>
	</div>
	<div class="s-card soon">
		<div class="s-row">
			<span>{{ t('defaultAddTo') }}</span>
			<SettingSelect v-model="state.addTo" :options="positions" disabled />
		</div>
		<div class="s-row">
			<span>{{ t('overdueShowsAt') }}</span>
			<SettingSelect v-model="state.overdue" :options="positions" disabled />
		</div>
	</div>
	<button class="s-link reset soon" disabled>{{ t('resetDefault') }}</button>

	<h2 class="s-title">{{ t('miniCalendar') }} <CircleQuestionMark :size="13" /> <span class="s-soon">{{ t('comingSoon') }}</span></h2>
	<div class="s-card soon">
		<div class="s-row">
			<span>{{ t('showMiniCalendar') }}</span>
			<SettingToggle v-model="state.miniCalendar" disabled />
		</div>
	</div>

	<h2 class="s-title template-title">{{ t('taskTemplate') }} <ChevronDown :size="13" /> <span class="s-soon">{{ t('comingSoon') }}</span></h2>
	<div class="templates soon">
		<div class="template">
			<div class="template-name">{{ t('tplBeforeWork') }}</div>
			<div v-for="key in (['tplReflect', 'tplEmails', 'tplToday', 'tplTop3'] as const)" :key="key" class="template-item">
				<span class="box" /><span class="item-text">{{ t(key) }}</span>
			</div>
		</div>
		<div class="template">
			<div class="template-name">{{ t('tplDailyRecord') }}</div>
			<p class="template-note">{{ t('tplDailyRecordNote') }}</p>
		</div>
		<div class="template">
			<div class="template-name">{{ t('tplPacking') }}</div>
			<div v-for="key in (['tplPassport', 'tplCharger', 'tplUmbrella'] as const)" :key="key" class="template-item">
				<span class="box" /><span class="item-text">{{ t(key) }}</span>
			</div>
		</div>
	</div>
</template>

<style scoped>
.reset {
	display: block;
	margin: 4px 0 0 15px;
}

.template-title {
	font-size: 15px;
}

.templates {
	display: grid;
	grid-template-columns: repeat(3, minmax(0, 1fr));
	gap: 10px;
}

.template {
	height: 92px;
	overflow: hidden;
	padding: 9px 10px;
	border-radius: 8px;
	background: var(--settings-card);
	font-size: 11px;
}

.template-name {
	margin-bottom: 5px;
	font-weight: 700;
}

.template-item {
	display: flex;
	align-items: center;
	gap: 5px;
	margin-bottom: 3px;
	overflow: hidden;
	white-space: nowrap;
	text-overflow: ellipsis;
}

.item-text {
	overflow: hidden;
	text-overflow: ellipsis;
}

.box {
	width: 9px;
	height: 9px;
	flex-shrink: 0;
	border: 1px solid var(--text-4);
	border-radius: 2px;
}

.template-note {
	margin: 0;
	white-space: pre-line;
	color: var(--text-3);
}
</style>
