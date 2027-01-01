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

/** Narrow: laid out for a sidebar instead of a full page. */
defineProps<{narrow?: boolean}>()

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

defineExpose({add: () => { adding.value = true }})
</script>

<template>
	<div class="blocker-panel" :class="{narrow}">
		<div v-if="store.setup !== 'ready' && store.setup !== 'unknown'" class="empty-state">
			<ShieldBan :size="narrow ? 36 : 44" :stroke-width="1.5" class="big-icon" />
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
				<ShieldBan :size="narrow ? 36 : 44" :stroke-width="1.5" class="big-icon" />
				<div>{{ t('blkEmpty') }}</div>
				<div class="sub">{{ t('blkEmptyHint') }}</div>
				<button class="btn primary" @click="adding = true"><Plus :size="16" /> {{ t('blkAddList') }}</button>
			</div>
			<div v-else class="list">
				<div v-for="l in store.lists" :key="l.id" class="card" :class="{on: l.active}">
					<div class="card-main">
						<button class="text" :title="t('blkEditList')" @click="editingId = l.id">
							<span class="title">{{ l.name }}</span>
							<span class="detail">{{ contents(l) }}</span>
						</button>
						<span v-if="!narrow" class="state">
							{{ !l.active ? t('blkOff') : l.active.until ? t('blkOnUntil', {time: fmtMoment(l.active.until)}) : t('blkOn') }}
						</span>
						<button v-if="!narrow && l.active?.until" class="btn" @click="startingId = l.id">{{ t('blkExtend') }}</button>
						<SettingToggle
							:model-value="!!l.active"
							:aria-label="l.name"
							@update:model-value="toggle(l)"
						/>
					</div>
					<span v-if="l.focus || hasLock(l.locks)" class="chips">
						<span v-if="l.focus" class="chip focus">{{ t('blkChipFocus') }}</span>
						<span v-for="c in lockChips(l.locks)" :key="c" class="chip">{{ c }}</span>
					</span>
					<div v-if="narrow && l.active" class="card-foot">
						<span class="state">
							{{ l.active.until ? t('blkOnUntil', {time: fmtMoment(l.active.until)}) : t('blkOn') }}
						</span>
						<button v-if="l.active.until" class="btn small" @click="startingId = l.id">{{ t('blkExtend') }}</button>
					</div>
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
.blocker-panel {
	display: flex;
	flex-direction: column;
	flex: 1;
	min-height: 0;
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

.narrow .empty-state {
	padding: 24px 8px;
	text-align: center;
}

.narrow .lead {
	font-size: 14px;
}

.banner {
	display: flex;
	align-items: center;
	justify-content: space-between;
	flex-wrap: wrap;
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
	flex-direction: column;
	gap: 6px;
	padding: 14px 18px;
	border-radius: 12px;
	background: var(--bg-panel);
}

.narrow .card {
	padding: 12px 14px;
	border-radius: 10px;
}

.card.on {
	background: color-mix(in srgb, var(--accent) 10%, var(--bg-panel));
}

.card-main,
.card-foot {
	display: flex;
	align-items: center;
	gap: 14px;
}

.narrow .card-main {
	gap: 10px;
}

.card-foot {
	justify-content: space-between;
	gap: 8px;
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

.narrow .title {
	font-size: 14px;
}

.detail {
	overflow: hidden;
	text-overflow: ellipsis;
}

.narrow .detail {
	white-space: nowrap;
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

.btn.small {
	height: 26px;
	padding: 0 10px;
	font-size: 12px;
}

.chips {
	display: flex;
	flex-wrap: wrap;
	gap: 6px;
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
</style>
