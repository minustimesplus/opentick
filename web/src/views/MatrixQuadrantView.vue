<script setup lang="ts">
import {computed, ref} from 'vue'
import {useRoute, useRouter} from 'vue-router'
import {ArrowDownUp, ArrowLeft, Check, ChevronDown, ChevronRight, Eye, EyeOff, MoreHorizontal, Pencil, Plus} from 'lucide-vue-next'
import TaskRow from '@/components/TaskRow.vue'
import Popover from '@/components/Popover.vue'
import TaskCreatePopup from '@/components/TaskCreatePopup.vue'
import MatrixRuleDialog from '@/components/MatrixRuleDialog.vue'
import type {TaskPatch} from '@/stores/data'
import {prefs} from '@/lib/prefs'
import {t, type MessageKey} from '@/lib/i18n'
import {openTaskDrawer} from '@/lib/ui'
import {isMobile} from '@/lib/viewport'
import type {MatrixGroup, MatrixSort} from '@/lib/matrix'
import {useMatrix} from '@/lib/useMatrix'

/** One Eisenhower quadrant as a full page, like opening a quadrant in TickTick's mobile app. */
const route = useRoute()
const router = useRouter()
const m = useMatrix()

const qid = computed(() => Number(route.params.quadrant))
const quadrant = computed(() => m.quadrant(qid.value))
const groups = computed(() => m.groups(qid.value))
const view = computed(() => m.view(qid.value))
const count = computed(() => groups.value.reduce((n, g) => n + g.tasks.length, 0))

const collapsed = ref<Record<string, boolean>>({})

const GROUPS: {key: MatrixGroup, label: MessageKey}[] = [
	{key: 'list', label: 'groupList'},
	{key: 'date', label: 'date'},
	{key: 'priority', label: 'priority'},
	{key: 'tag', label: 'matrixGroupTag'},
	{key: 'created', label: 'matrixGroupCreated'},
	{key: 'none', label: 'none'},
]
const SORTS: {key: MatrixSort, label: MessageKey}[] = [
	{key: 'date', label: 'sortDate'},
	{key: 'priority', label: 'sortPriority'},
	{key: 'title', label: 'sortTitle'},
	{key: 'created', label: 'sortCreated'},
	{key: 'modified', label: 'matrixSortModified'},
	{key: 'tag', label: 'matrixSortTag'},
	{key: 'custom', label: 'sortCustom'},
]

const moreEl = ref<HTMLElement | null>(null)
const menu = ref<'more' | 'groupSort' | null>(null)
const editing = ref(false)

const adding = ref<{el: HTMLElement | null, defaults: TaskPatch, labelTitle?: string} | null>(null)

function add(e: MouseEvent) {
	const {patch, labelTitle} = m.newTaskDefaults(qid.value)
	adding.value = {el: e.currentTarget as HTMLElement, defaults: patch, labelTitle}
}

function back() {
	if (window.history.state?.back) router.back()
	else router.push('/matrix')
}
</script>

<template>
	<div v-if="quadrant" class="quadrant-view" :style="{'--qc': quadrant.color}">
		<header class="head">
			<button class="icon-btn" :title="t('back')" @click="back"><ArrowLeft :size="20" /></button>
			<span class="roman">{{ quadrant.roman }}</span>
			<h1>{{ m.title(qid) }}</h1>
			<span class="count">{{ count }}</span>
			<div class="spacer" />
			<button v-if="!isMobile" class="icon-btn" :title="t('addTask')" @click="add"><Plus :size="19" /></button>
			<button ref="moreEl" class="icon-btn" @click="menu = 'more'"><MoreHorizontal :size="19" /></button>
		</header>

		<div class="content">
			<template v-for="g in groups" :key="g.key">
				<div v-if="g.title" class="sec-head" @click="collapsed[g.key] = !collapsed[g.key]">
					<component :is="collapsed[g.key] ? ChevronRight : ChevronDown" :size="14" />
					<span v-if="g.emoji">{{ g.emoji }}</span>
					<span>{{ g.title }}</span>
					<span class="sec-count">{{ g.tasks.length }}</span>
				</div>
				<template v-if="!g.title || !collapsed[g.key]">
					<TaskRow
						v-for="task in g.tasks"
						:key="task.id"
						:task="task"
						:show-list="view.group !== 'list'"
						@select="openTaskDrawer"
					/>
				</template>
			</template>
			<div v-if="!groups.length" class="empty">{{ t('matrixNoTasks') }}</div>
		</div>

		<button v-if="isMobile" class="fab" :title="t('addTask')" @click="add"><Plus :size="26" /></button>

		<TaskCreatePopup
			v-if="adding"
			:anchor="adding.el"
			:placement="isMobile ? 'top-start' : 'bottom-end'"
			:defaults="adding.defaults"
			:label-title="adding.labelTitle"
			@close="adding = null"
		/>

		<MatrixRuleDialog v-if="editing" :quadrant="qid" @close="editing = false" />

		<Popover v-if="menu === 'more'" :anchor="moreEl" placement="bottom-end" @close="menu = null">
			<div class="menu">
				<button class="menu-item" @click="editing = true; menu = null"><Pencil :size="15" /> {{ t('matrixEdit') }}</button>
				<button class="menu-item" @click="prefs.matrixShowDone = !prefs.matrixShowDone; menu = null">
					<component :is="prefs.matrixShowDone ? EyeOff : Eye" :size="15" />
					{{ prefs.matrixShowDone ? t('hideCompleted') : t('showCompleted') }}
				</button>
				<button class="menu-item" @click="menu = 'groupSort'"><ArrowDownUp :size="15" /> {{ t('matrixGroupSort') }}</button>
			</div>
		</Popover>
		<Popover v-if="menu === 'groupSort'" :anchor="moreEl" placement="bottom-end" @close="menu = null">
			<div class="menu group-sort">
				<div class="gs-label">{{ t('groupBy') }}</div>
				<div class="chips">
					<button v-for="o in GROUPS" :key="o.key" class="chip" :class="{on: view.group === o.key}" @click="m.setView(qid, {group: o.key})">{{ t(o.label) }}</button>
				</div>
				<div class="gs-label">
					{{ t('sortBy') }}
					<button
						v-if="view.sort !== 'custom'"
						class="dir"
						:class="{on: view.desc}"
						@click="m.setView(qid, {desc: !view.desc})"
					><Check v-if="view.desc" :size="13" /> {{ t('matrixDescending') }}</button>
				</div>
				<div class="chips">
					<button v-for="o in SORTS" :key="o.key" class="chip" :class="{on: view.sort === o.key}" @click="m.setView(qid, {sort: o.key})">{{ t(o.label) }}</button>
				</div>
			</div>
		</Popover>
	</div>
</template>

<style scoped>
.quadrant-view {
	display: flex;
	flex-direction: column;
	height: 100%;
	position: relative;
}

.head {
	display: flex;
	align-items: center;
	gap: 8px;
	height: 64px;
	padding: 0 16px;
	flex-shrink: 0;
}

h1 {
	margin: 0;
	font-size: 22px;
	font-weight: 700;
	color: var(--qc);
	overflow: hidden;
	text-overflow: ellipsis;
	white-space: nowrap;
}

.count {
	color: var(--text-3);
	font-size: 14px;
}

.spacer {
	flex: 1;
}

.roman {
	display: inline-flex;
	align-items: center;
	justify-content: center;
	min-width: 22px;
	height: 22px;
	padding: 0 4px;
	border-radius: 11px;
	background: var(--qc);
	color: #fff;
	font: 700 11px Georgia, serif;
	flex-shrink: 0;
}

.content {
	flex: 1;
	overflow: auto;
	padding: 0 16px 96px;
	max-width: 960px;
	width: 100%;
	margin: 0 auto;
	display: flex;
	flex-direction: column;
}

.sec-head {
	display: flex;
	align-items: center;
	gap: 6px;
	min-height: 34px;
	padding-left: 6px;
	font-weight: 600;
	cursor: pointer;
	user-select: none;
}

.sec-count {
	color: var(--text-3);
	font-weight: 400;
	font-size: 12px;
}

.empty {
	margin: auto;
	color: var(--text-3);
}

.fab {
	position: absolute;
	right: 22px;
	bottom: 22px;
	width: 56px;
	height: 56px;
	border-radius: 50%;
	background: var(--accent);
	color: #fff;
	display: flex;
	align-items: center;
	justify-content: center;
	box-shadow: 0 4px 14px rgb(0 0 0 / 0.2);
}

.group-sort {
	width: 300px;
	padding: 12px;
	display: flex;
	flex-direction: column;
	gap: 8px;
}

.gs-label {
	display: flex;
	align-items: center;
	justify-content: space-between;
	font-size: 12px;
	color: var(--text-3);
}

.dir {
	display: inline-flex;
	align-items: center;
	gap: 3px;
	font-size: 12px;
	color: var(--text-3);
}

.dir.on {
	color: var(--accent);
}

.chips {
	display: grid;
	grid-template-columns: repeat(3, 1fr);
	gap: 6px;
}

.chip {
	height: 30px;
	border-radius: 15px;
	background: var(--bg-hover);
	font-size: 12.5px;
	overflow: hidden;
	text-overflow: ellipsis;
	white-space: nowrap;
	padding: 0 6px;
}

.chip.on {
	background: var(--accent);
	color: #fff;
}

@media (max-width: 767px) {
	.head {
		height: 56px;
		padding: 0 8px;
	}

	h1 {
		font-size: 19px;
	}

	.content {
		padding: 0 8px 96px;
	}
}
</style>
