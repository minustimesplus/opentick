<script setup lang="ts">
import {computed, defineAsyncComponent, onBeforeUnmount, onMounted, ref, watch, watchEffect} from 'vue'
import {useRoute, useRouter} from 'vue-router'
import NavRail from './components/NavRail.vue'
import LoginView from './views/LoginView.vue'
import OAuthConsentView from './views/OAuthConsentView.vue'
import TaskDrawer from './components/TaskDrawer.vue'
import Toasts from './components/Toasts.vue'
import WindowControls from './components/WindowControls.vue'
import TaskContextMenu from './components/TaskContextMenu.vue'
import SettingsDialog from './components/settings/SettingsDialog.vue'
import AgentSendDialog from './components/AgentSendDialog.vue'
import CommandMenu from './components/CommandMenu.vue'
import FocusMiniHost from './components/focus/FocusMiniHost.vue'
import FocusDoneDialog from './components/focus/FocusDoneDialog.vue'
import FocusEndPrompt from './components/focus/FocusEndPrompt.vue'
import Modal from './components/Modal.vue'
import {useFocus} from './stores/focus'
import {useAgents} from './stores/agents'
import {useAi} from './stores/ai'
import {useBlocker} from './stores/blocker'
import {useCalendars} from './stores/calendars'
import InviteDialog from './components/collab/InviteDialog.vue'
import InviteBanner from './components/collab/InviteBanner.vue'
import {pendingInviteToken} from './lib/inviteLink'
import {useData} from './stores/data'
import {startViewSync} from './stores/viewSync'
import {prefs} from './lib/prefs'
import {locale, t} from './lib/i18n'
import {openSettings, ui} from './lib/ui'
import {dispatchKey, useShortcuts} from './lib/shortcuts'
import {redo, undo} from './lib/history'
import {clearTaskTime, nextWeek, pickTaskDate, setTaskDay, setTaskPriority, targetTaskId, today, togglePin, tomorrow, trashTask} from './lib/taskActions'
import {toast} from './lib/toast'
import {chatAvailable, featureOn, routeAllowed} from './lib/features'
import {ownWindowControls} from './lib/desktop'
import {applyDisplayPrefs, applyTheme} from './lib/theme'
import {startReminderNotifier} from './lib/reminderNotifier'
import {background, clearBackground, loadBackground} from './lib/background'
import {onboardingPending} from './lib/onboarding'
import {onReconnect, remapText} from './api/offline'

const OnboardingFlow = defineAsyncComponent(() => import('./components/onboarding/OnboardingFlow.vue'))

const data = useData()
const focus = useFocus()
const router = useRouter()
const route = useRoute()

applyTheme()
applyDisplayPrefs()
watchEffect(() => {
	document.documentElement.lang = locale.value
})

const agents = useAgents()
const ai = useAi()
useBlocker().start()
startViewSync()
const showApp = computed(() => data.authed)

// An opened invitation link waits here until the user is signed in.
const inviteToken = ref(pendingInviteToken())
watch(() => ui.inviteLink, () => {
	inviteToken.value = pendingInviteToken()
})
const showConsent = computed(() => data.authed && route.name === 'oauth-authorize')

watch(() => data.authed, authed => {
	if (authed) loadBackground()
	else clearBackground()
}, {immediate: true})

watch(() => data.authed, authed => {
	if (!authed) agents.clear()
	// A fresh sign in; startup itself is covered by refresh() on mount.
	else preloadCalendar()
})

// The sign up and sign in pages lead into the app once signed in.
watch(() => data.authed && (route.name === 'signup' || route.name === 'login'), leave => {
	if (leave) router.replace('/tasks/today')
}, {immediate: true})

// The setup wizard after signing up, once the new account has loaded.
const showOnboarding = ref(false)
watch(() => data.authed && data.loaded, ready => {
	if (ready && onboardingPending()) showOnboarding.value = true
	if (!data.authed) showOnboarding.value = false
}, {immediate: true})

// Leave a view as soon as its feature is turned off.
watch(() => routeAllowed(route), allowed => {
	if (!allowed) router.replace('/tasks/today')
})

// Like TickTick, the background shows behind the task list and the matrix,
// but not the calendar, whose grid needs a calm surface.
const showBackground = computed(() =>
	!!background.url && (route.name === 'tasks' || route.name === 'matrix'))

let timer: number | undefined

const calendars = useCalendars()
let calendarViewWarmed = false

/**
 * Loads the calendar's code and the subscribed calendars' events for the
 * first two weeks in the background, so opening the calendar after startup
 * (or after the laptop wakes) shows everything at once.
 */
function preloadCalendar() {
	if (!featureOn('calendar')) return
	if (!calendarViewWarmed) {
		calendarViewWarmed = true
		import('./views/CalendarView.vue').catch(() => { calendarViewWarmed = false })
	}
	calendars.preload().catch(() => {})
}

function refresh() {
	if (data.authed && !data.loading) data.loadAll().catch(() => {})
	if (data.authed) {
		agents.load()
		ai.checkChats().catch(() => {})
		preloadCalendar()
	}
}

watch(() => agents.enabled, on => {
	if (on && data.authed) agents.load()
})

// ---- keyboard shortcuts (lib/shortcuts.ts) ----

function onKey(e: KeyboardEvent) {
	// Dialogs (settings, the setup wizard, consent, modals) keep the keyboard to themselves.
	const blocked = !!ui.settings || ui.commandMenu || showConsent.value || showOnboarding.value
		|| !data.authed || !!document.querySelector('.overlay')
	dispatchKey(e, blocked)
}

function go(path: string) {
	return () => {
		if (!routeAllowed(router.resolve(path))) return false
		router.push(path)
	}
}

const hasTarget = () => targetTaskId() !== null
/** A shortcut that acts on the task under the cursor or the open one. */
function onTask(fn: (id: number) => void) {
	return {when: hasTarget, run: () => fn(targetTaskId()!)}
}

useShortcuts({
	save: () => {
		// Fields save when they lose focus; keep the caret where it was.
		const el = document.activeElement as HTMLElement | null
		if (!el || el === document.body) return
		el.blur()
		el.focus()
	},
	sync: () => { ui.sync++ },
	undo: () => {
		undo().then(done => toast(t(done ? 'undoneToast' : 'nothingToUndo')))
	},
	redo: () => {
		redo().then(done => toast(t(done ? 'redoneToast' : 'nothingToRedo')))
	},
	print: () => { window.print() },
	commandMenu: () => { ui.commandMenu = true },
	shortcuts: () => openSettings('shortcuts'),
	addTask: () => { ui.focusQuickAdd++ },
	complete: onTask(id => data.toggleDone(id)),
	pin: onTask(togglePin),
	delete: onTask(trashTask),
	setDate: onTask(pickTaskDate),
	clearTime: onTask(clearTaskTime),
	setToday: onTask(id => setTaskDay(id, today())),
	setTomorrow: onTask(id => setTaskDay(id, tomorrow())),
	setNextWeek: onTask(id => setTaskDay(id, nextWeek())),
	priority0: onTask(id => setTaskPriority(id, 0)),
	priority1: onTask(id => setTaskPriority(id, 1)),
	priority2: onTask(id => setTaskPriority(id, 2)),
	priority3: onTask(id => setTaskPriority(id, 3)),
	goCalendar: go('/calendar'),
	goMatrix: go('/matrix'),
	goAi: () => {
		if (!featureOn('ai')) return false
		router.push(chatAvailable.value ? '/chat' : '/plan')
	},
	goSearch: go('/search'),
	goSettings: () => openSettings(),
	goAll: go('/tasks/all'),
	goToday: go('/tasks/today'),
	goTomorrow: go('/tasks/tomorrow'),
	goNext7: go('/tasks/week'),
	goAssigned: go('/tasks/assigned'),
	goInbox: go('/tasks/inbox'),
	goCompleted: go('/tasks/completed'),
	goWontDo: go('/tasks/wontdo'),
	goSummary: go('/tasks/summary'),
	goTrash: go('/tasks/trash'),
	goHabits: go('/habits'),
	goFocus: go('/focus'),
	goCountdowns: go('/countdowns'),
	goPeople: go('/people'),
	toggleFocus: () => {
		if (!featureOn('pomo')) return false
		focus.toggle()
	},
})

// The hovered row is gone once the view changes.
watch(() => route.fullPath, () => { ui.hoverTaskId = null })

// A task or list created offline that is open right now has a server id now.
onReconnect(ids => {
	const path = remapText(route.fullPath, ids)
	if (path !== route.fullPath) router.replace(path)
})

let stopReminders: (() => void) | null = null

onMounted(() => {
	stopReminders = startReminderNotifier()
	if (data.authed) refresh()
	timer = window.setInterval(refresh, 60_000)
	window.addEventListener('focus', refresh)
	window.addEventListener('keydown', onKey)
})

onBeforeUnmount(() => {
	stopReminders?.()
	clearInterval(timer)
	window.removeEventListener('focus', refresh)
	window.removeEventListener('keydown', onKey)
})
</script>

<template>
	<OAuthConsentView v-if="showConsent" />
	<div v-else-if="showApp" class="shell">
		<NavRail />
		<main class="main" :class="{'has-bg': showBackground}">
			<div
				v-if="showBackground"
				class="main-bg"
				:class="{blur: prefs.backgroundBlur}"
				:style="{backgroundImage: `url(${background.url})`}"
			/>
			<RouterView v-if="data.loaded" />
			<div v-else class="boot">
				<div class="spinner" />
			</div>
		</main>
		<TaskDrawer v-if="ui.drawerTaskId !== null" :key="ui.drawerTaskId" :task-id="ui.drawerTaskId" />
		<TaskContextMenu v-if="ui.ctx" :key="ui.ctx.taskId + ':' + ui.ctx.x + ':' + ui.ctx.y" />
		<SettingsDialog v-if="ui.settings" />
		<CommandMenu v-if="ui.commandMenu" @close="ui.commandMenu = false" />
		<AgentSendDialog
			v-if="ui.agentSend"
			:key="ui.agentSend.taskId"
			:task-id="ui.agentSend.taskId"
			:agent="ui.agentSend.agent"
			@close="ui.agentSend = null"
		/>
		<OnboardingFlow v-if="showOnboarding" @close="showOnboarding = false" />
		<InviteDialog v-if="inviteToken && data.loaded && !showOnboarding" :token="inviteToken" @close="inviteToken = pendingInviteToken()" />
		<FocusMiniHost v-if="data.loaded" />
		<FocusDoneDialog v-if="focus.state.prompt && prefs.features.pomo && data.loaded" />
		<Modal v-if="focus.ending" :width="400" @close="focus.ending = null">
			<FocusEndPrompt :kind="focus.ending" @close="focus.ending = null" />
		</Modal>
	</div>
	<template v-else>
		<InviteBanner v-if="inviteToken" :token="inviteToken" />
		<LoginView />
	</template>
	<WindowControls v-if="ownWindowControls" />
	<Toasts />
</template>

<style scoped>
.shell {
	display: flex;
	height: 100%;
	padding: 6px 6px 6px 0;
}

/* Desktop app: no title bar, so a 24px strip of frame above the panel holds
   the window controls (TickTick's proportions). The nav rail runs up into it. */
:global(html.desktop .shell) {
	padding: 0 4px 4px 0;
}

:global(html.desktop .main) {
	margin-top: 24px;
}

.main {
	flex: 1;
	min-width: 0;
	background: var(--bg);
	border-radius: 10px;
	overflow: hidden;
	position: relative;
	border: 1px solid var(--border-strong);
}

/* Panes turn translucent so the image layer below shows through. The
   variables cascade into every view; teleported popovers keep solid colors. */
.main.has-bg {
	isolation: isolate;
	--bg: var(--glass);
	--bg-panel: var(--glass);
	--bg-input: var(--glass);
	--bg-hover: rgba(128, 128, 128, 0.16);
	--bg-active: color-mix(in srgb, var(--accent) 22%, transparent);
	--border: rgba(128, 128, 128, 0.2);
}

.main-bg {
	position: absolute;
	inset: 0;
	z-index: -1;
	background-position: center;
	background-size: cover;
}

/* A veil keeps text readable on busy photos, even where no pane covers it. */
.main-bg::after {
	content: '';
	position: absolute;
	inset: 0;
	background: var(--glass);
	opacity: 0.5;
}

.main-bg.blur {
	/* Scale up so the blur doesn't fade the edges to transparent. */
	inset: -40px;
	filter: blur(18px);
}

/* Phones: the nav rail becomes a tab bar below the panel (column-reverse, as
   it is the first child), and the panel fills the screen edge to edge. */
@media (max-width: 767px) {
	.shell {
		flex-direction: column-reverse;
		padding: env(safe-area-inset-top) 0 0;
	}

	.main {
		border: 0;
		border-bottom: 1px solid var(--border);
		border-radius: 0;
	}
}

.boot {
	display: flex;
	align-items: center;
	justify-content: center;
	height: 100%;
}

.spinner {
	width: 28px;
	height: 28px;
	border: 3px solid var(--border-strong);
	border-top-color: var(--accent);
	border-radius: 50%;
	animation: spin 0.8s linear infinite;
}

@keyframes spin {
	to {
		transform: rotate(360deg);
	}
}
</style>
