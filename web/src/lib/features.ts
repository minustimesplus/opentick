import {computed, ref} from 'vue'
import type {RouteRecordNameGeneric} from 'vue-router'
import {prefs, type Feature} from './prefs'
import type {MessageKey} from './i18n'
import {desktop} from './desktop'

/** The optional views, in the order Settings and onboarding list them. */
export const OPTIONAL_FEATURES: {key: Feature, title: MessageKey, desc: MessageKey}[] = [
	{key: 'calendar', title: 'featCalendar', desc: 'featCalendarDesc'},
	{key: 'matrix', title: 'matrix', desc: 'featMatrixDesc'},
	{key: 'habit', title: 'featHabit', desc: 'featHabitDesc'},
	{key: 'pomo', title: 'featPomo', desc: 'featPomoDesc'},
	{key: 'countdown', title: 'featCountdown', desc: 'featCountdownDesc'},
	{key: 'people', title: 'people', desc: 'featPeopleDesc'},
	{key: 'search', title: 'search', desc: 'featSearchDesc'},
	{key: 'ai', title: 'featAi', desc: 'featAiDesc'},
]

/** Backdrop color of each feature's miniature (FeaturePreview). */
export const FEATURE_TINTS: Record<Feature, string> = {
	calendar: '#7d95f7',
	matrix: '#7fb2f2',
	habit: '#9fdd9c',
	pomo: '#f09a8a',
	countdown: '#8fa6f6',
	people: '#8fc7c0',
	search: '#b9a3f0',
	ai: '#8ab4f4',
}

/** Route name of each optional view and the feature that gates it. */
const routeFeatures: Record<string, Feature> = {
	matrix: 'matrix',
	matrixQuadrant: 'matrix',
	calendar: 'calendar',
	habits: 'habit',
	focus: 'pomo',
	countdowns: 'countdown',
	people: 'people',
	search: 'search',
	plan: 'ai',
	chat: 'ai',
}

/** Gemini needs the desktop app, which holds the key. The planner's own rules work everywhere. */
export const geminiAvailable = !!desktop?.gemini

/** Blocking apps and websites needs the desktop app and its helper (Linux only). */
export const blockerAvailable = !!desktop?.blocker

const HERMES_KEY = 'tt.hermes'

/** Whether the account chats with a Hermes agent. Remembered, so /chat opens before the account has loaded. */
export const hermesOn = ref(localStorage.getItem(HERMES_KEY) === '1')

export function setHermesOn(on: boolean) {
	hermesOn.value = on
	if (on) localStorage.setItem(HERMES_KEY, '1')
	else localStorage.removeItem(HERMES_KEY)
}

/** The chat needs something that answers. */
export const chatAvailable = computed(() => geminiAvailable || hermesOn.value)

export function featureOn(feature: Feature): boolean {
	return prefs.features[feature]
}

/** False when the route belongs to a feature that is turned off. */
export function routeAllowed(route: {name?: RouteRecordNameGeneric | null}): boolean {
	if (route.name === 'blocker') return blockerAvailable
	const feature = routeFeatures[String(route.name ?? '')]
	return !feature || (featureOn(feature) && (route.name !== 'chat' || chatAvailable.value))
}
