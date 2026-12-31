<script setup lang="ts">
import {computed, onBeforeUnmount, onMounted, ref} from 'vue'
import {Plus, ShieldBan} from 'lucide-vue-next'
import BlockListDialog from '@/components/blocker/BlockListDialog.vue'
import BlockStartDialog from '@/components/blocker/BlockStartDialog.vue'
import BlockUnlockDialog from '@/components/blocker/BlockUnlockDialog.vue'
import SettingToggle from '@/components/settings/SettingToggle.vue'
import type {BlockList} from '@/lib/desktop'
import {blockerError, contents, fmtMoment, hasLock, lockChips} from '@/lib/blocker'
import {t} from '@/lib/i18n'
import {toast} from '@/lib/toast'
import {useBlocker} from '@/stores/blocker'

const store = useBlocker()

onMounted(() => {
	store.watching = true
})
onBeforeUnmount(() => {
	store.watching = false
})

const adding = ref(false)
const editingId = ref<string | null>(null)
const startingId = ref<string | null>(null)
const unlockingId = ref<string | null>(null)
// By id, so open dialogs follow the live status.
const byId = (id: string | null) => store.lists.find(l => l.id === id) ?? null
const editing = computed(() => byId(editingId.value))
const starting = computed(() => byId(startingId.value))
const unlocking = computed(() => byId(unlockingId.value))

async function toggle(l: BlockList) {
	if (!l.active) {
		if (typeof Notification !== 'undefined' && Notification.permission === 'default') Notification.requestPermission()
		startingId.value = l.id
	} else if (hasLock(l.locks)) {
		unlockingId.value = l.id
	} else {
		const code = await store.turnOff(l.id)
		if (code) toast(blockerError(code))
	}
}

async function install() {
	const message = await store.install()
	if (message) toast(t('blkInstallFailed', {message}), undefined, 8000)
}

async function uninstall() {
	if (!confirm(t('blkUninstallConfirm'))) return
	const message = await store.uninstall()
	if (message) toast(t('blkInstallFailed', {message}), undefined, 8000)
}
</script>

<template>
	<div class="blocker-view">
		<header class="head">
			<h1>{{ t('blocker') }}</h1>
			<button v-if="store.setup === 'ready'" class="icon-btn" :title="t('blkAddList')" @click="adding = true"><Plus :size="20" /></button>
		</header>

		<div v-if="store.setup !== 'ready' && store.setup !== 'unknown'" class="empty-state">
			<ShieldBan :size="44" :stroke-width="1.5" class="big-icon" />
			<div class="lead">{{ t('blkIntro') }}</div>
			<div class="sub">
				{{ t(store.setup === 'needsDeb' ? 'blkNeedsDeb' : store.setup === 'unreachable' ? 'blkUnreachable' : 'blkInstallHint') }}
			</div>
			<button v-if="store.setup !== 'needsDeb'" class="btn primary" @click="install">
				{{ t(store.installing ? 'blkInstalling' : store.setup === 'unreachable' ? 'blkRepair' : 'blkInstall') }}
			</button>
		</div>

		<template v-else-if="store.setup === 'ready'">
			<div v-if="store.updateAvailable" class="banner">
				<span>{{ t('blkUpdateHint') }}</span>
				<button class="btn" @click="install">{{ t(store.installing ? 'blkInstalling' : 'blkUpdate') }}</button>
			</div>
			<div v-if="store.status && !store.status.guarded" class="banner">{{ t('blkNotGuarded') }}</div>

			<div v-if="!store.lists.length" class="empty-state">
				<ShieldBan :size="44" :stroke-width="1.5" class="big-icon" />
				<div>{{ t('blkEmpty') }}</div>
				<div class="sub">{{ t('blkEmptyHint') }}</div>
				<button class="btn primary" @click="adding = true"><Plus :size="16" /> {{ t('blkAddList') }}</button>
			</div>
			<div v-else class="list">
				<div v-for="l in store.lists" :key="l.id" class="card" :class="{on: l.active}">
					<button class="text" :title="t('blkEditList')" @click="editingId = l.id">
						<span class="title">{{ l.name }}</span>
						<span class="detail">{{ contents(l) }}</span>
						<span v-if="l.focus || hasLock(l.locks)" class="chips">
							<span v-if="l.focus" class="chip focus">{{ t('blkChipFocus') }}</span>
							<span v-for="c in lockChips(l.locks)" :key="c" class="chip">{{ c }}</span>
						</span>
					</button>
					<button v-if="l.active?.until" class="btn" @click="startingId = l.id">{{ t('blkExtend') }}</button>
					<span class="state">
						{{ !l.active ? t('blkOff') : l.active.until ? t('blkOnUntil', {time: fmtMoment(l.active.until)}) : t('blkOn') }}
					</span>
					<SettingToggle
						:model-value="!!l.active"
						:aria-label="l.name"
						@update:model-value="toggle(l)"
					/>
				</div>
			</div>
			<button class="uninstall" @click="uninstall">{{ t('blkUninstall') }}</button>
		</template>

		<BlockListDialog v-if="adding" @close="adding = false" />
		<BlockListDialog v-if="editing" :key="editing.id" :list="editing" @close="editingId = null" />
		<BlockStartDialog v-if="starting" :key="starting.id" :list="starting" @close="startingId = null" />
		<BlockUnlockDialog v-if="unlocking" :key="unlocking.id" :list="unlocking" @close="unlockingId = null" />
	</div>
</template>

<style scoped>
.blocker-view {
	display: flex;
	flex-direction: column;
	height: 100%;
	max-width: 900px;
	margin: 0 auto;
	padding: 0 24px 24px;
}

.head {
	display: flex;
	align-items: center;
	height: 72px;
	padding: 0 4px;
	flex-shrink: 0;
}

h1 {
	flex: 1;
	margin: 0;
	font-size: 22px;
	font-weight: 700;
}

.big-icon {
	color: var(--text-3);
	margin-bottom: 6px;
}

.lead {
	font-size: 15px;
}

.empty-state .sub {
	max-width: 440px;
	line-height: 1.5;
}

.empty-state .btn {
	margin-top: 10px;
}

.banner {
	display: flex;
	align-items: center;
	justify-content: space-between;
	gap: 12px;
	margin-bottom: 10px;
	padding: 10px 14px;
	border-radius: 10px;
	font-size: 13px;
	background: var(--accent-soft);
}

.list {
	flex: 1;
	overflow: auto;
	display: flex;
	flex-direction: column;
	gap: 10px;
}

.uninstall {
	align-self: center;
	margin-top: 10px;
	padding: 4px 8px;
	font-size: 12px;
	color: var(--text-3);
}

.uninstall:hover {
	color: var(--text);
}

.card {
	display: flex;
	align-items: center;
	gap: 14px;
	padding: 14px 18px;
	border-radius: 12px;
	background: var(--bg-panel);
}

.card.on {
	background: color-mix(in srgb, var(--accent) 10%, var(--bg-panel));
}

.text {
	display: flex;
	flex-direction: column;
	gap: 4px;
	flex: 1;
	min-width: 0;
	text-align: left;
}

.title {
	overflow: hidden;
	text-overflow: ellipsis;
	white-space: nowrap;
	font-size: 15px;
	font-weight: 600;
}

.detail,
.state {
	font-size: 12px;
	color: var(--text-3);
}

.state {
	white-space: nowrap;
	font-variant-numeric: tabular-nums;
}

.on .state {
	color: var(--accent);
}

.chips {
	display: flex;
	flex-wrap: wrap;
	gap: 6px;
	margin-top: 3px;
}

.chip {
	padding: 2px 8px;
	border-radius: 5px;
	font-size: 11px;
	background: var(--bg-active);
	color: var(--text-2);
}

.chip.focus {
	background: var(--accent-soft);
	color: var(--accent);
}

@media (max-width: 767px) {
	.blocker-view {
		padding: 0 10px 10px;
	}

	.head {
		height: 56px;
	}
}
</style>
