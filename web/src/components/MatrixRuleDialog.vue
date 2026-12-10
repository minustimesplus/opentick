<script setup lang="ts">
import {computed, ref} from 'vue'
import Modal from './Modal.vue'
import MultiSelect from './MultiSelect.vue'
import {useData} from '@/stores/data'
import {prefs} from '@/lib/prefs'
import {t, type MessageKey} from '@/lib/i18n'
import {PRIORITY_COLORS, type Level} from '@/lib/tasks'
import {
	DATE_BUCKETS, PRESETS, presetOf, QUADRANT_IDS, QUADRANTS, ruleOf, type DateBucket, type MatrixPreset,
	type QuadrantId, type QuadrantRule,
} from '@/lib/matrix'

/**
 * TickTick's "Edit Matrix": pick a rule preset, or set each quadrant's name,
 * lists, tags, dates and priorities. Opens on the quadrant it was asked for.
 */
const props = withDefaults(defineProps<{quadrant?: number}>(), {quadrant: 1})
const emit = defineEmits<{close: []}>()
const data = useData()

const draft = ref<Record<QuadrantId, QuadrantRule>>(Object.fromEntries(QUADRANT_IDS.map(q => {
	const r = ruleOf(prefs.matrixRules, q)
	return [q, {...r, lists: [...(r.lists ?? [])], tags: [...(r.tags ?? [])], dates: [...(r.dates ?? [])], priorities: [...(r.priorities ?? [])]}]
})) as Record<QuadrantId, QuadrantRule>)
const current = ref<QuadrantId>((QUADRANT_IDS.includes(props.quadrant as QuadrantId) ? props.quadrant : 1) as QuadrantId)
const rule = computed(() => draft.value[current.value])

const preset = computed(() => presetOf(draft.value))

function applyPreset(p: MatrixPreset) {
	for (const q of QUADRANT_IDS) {
		const r = PRESETS[p][q]
		draft.value[q] = {name: draft.value[q].name, lists: [], tags: [], dates: [...(r.dates ?? [])], priorities: [...(r.priorities ?? [])]}
	}
}

function restore() {
	prefs.matrixRules = {}
	emit('close')
}

const listOptions = computed(() => data.realProjects.map(p => ({value: p.id, label: p.id === data.inboxId ? t('inbox') : p.title})))
const tagOptions = computed(() => data.labels.map(l => ({value: l.id, label: l.title})))

const lists = computed({get: () => rule.value.lists ?? [], set: v => { rule.value.lists = v }})
const tags = computed({get: () => rule.value.tags ?? [], set: v => { rule.value.tags = v }})

function toggle<T>(arr: T[] | undefined, v: T): T[] {
	const a = arr ?? []
	return a.includes(v) ? a.filter(x => x !== v) : [...a, v]
}

const PRIOS: {level: Level, label: MessageKey}[] = [
	{level: 3, label: 'high'},
	{level: 2, label: 'medium'},
	{level: 1, label: 'low'},
	{level: 0, label: 'matrixNoPriority'},
]

function clean(r: QuadrantRule): QuadrantRule {
	const out: QuadrantRule = {}
	if (r.name?.trim()) out.name = r.name.trim()
	if (r.lists?.length) out.lists = r.lists
	if (r.tags?.length) out.tags = r.tags
	if (r.dates?.length) out.dates = DATE_BUCKETS.filter(b => r.dates!.includes(b))
	if (r.priorities?.length) out.priorities = [...r.priorities].sort((a, b) => b - a)
	return out
}

function save() {
	prefs.matrixRules = Object.fromEntries(QUADRANT_IDS.map(q => [q, clean(draft.value[q])]))
	emit('close')
}

function quadrantMeta(q: QuadrantId) {
	return QUADRANTS.find(x => x.id === q)!
}
</script>

<template>
	<Modal :width="620" @close="emit('close')">
		<form class="form" @submit.prevent="save">
			<h3>{{ t('matrixEdit') }}</h3>

			<div class="lbl">{{ t('matrixRuleExamples') }}</div>
			<div class="presets">
				<button type="button" class="preset" :class="{on: preset === 'priority'}" @click="applyPreset('priority')">
					<b>{{ t('matrixPresetPriority') }}</b>
					<span>{{ t('matrixPresetPriorityHint') }}</span>
				</button>
				<button type="button" class="preset" :class="{on: preset === 'timePriority'}" @click="applyPreset('timePriority')">
					<b>{{ t('matrixPresetTimePriority') }}</b>
					<span>{{ t('matrixPresetTimePriorityHint') }}</span>
				</button>
			</div>

			<div class="tabs">
				<button
					v-for="q in QUADRANT_IDS"
					:key="q"
					type="button"
					class="tab"
					:class="{on: current === q}"
					:style="{'--qc': quadrantMeta(q).color}"
					@click="current = q"
				>
					<span class="roman">{{ quadrantMeta(q).roman }}</span>
					<span class="tab-name">{{ draft[q].name?.trim() || t(quadrantMeta(q).title) }}</span>
				</button>
			</div>

			<div class="grid">
				<label class="row-lbl">{{ t('matrixQuadrantName') }}</label>
				<input v-model="rule.name" class="input" :placeholder="t(quadrantMeta(current).title)">

				<label class="row-lbl">{{ t('lists') }}</label>
				<MultiSelect v-model="lists" :options="listOptions" />

				<label class="row-lbl">{{ t('tags') }}</label>
				<MultiSelect v-model="tags" :options="tagOptions" />

				<label class="row-lbl">{{ t('date') }}</label>
				<div class="chips">
					<button type="button" class="chip" :class="{on: !rule.dates?.length}" @click="rule.dates = []">{{ t('matrixAnyDate') }}</button>
					<button
						v-for="b in DATE_BUCKETS"
						:key="b"
						type="button"
						class="chip"
						:class="{on: rule.dates?.includes(b)}"
						@click="rule.dates = toggle<DateBucket>(rule.dates, b)"
					>{{ t(b) }}</button>
				</div>

				<label class="row-lbl">{{ t('priority') }}</label>
				<div class="chips">
					<button type="button" class="chip" :class="{on: !rule.priorities?.length}" @click="rule.priorities = []">{{ t('matrixAnyPriority') }}</button>
					<button
						v-for="p in PRIOS"
						:key="p.level"
						type="button"
						class="chip"
						:class="{on: rule.priorities?.includes(p.level)}"
						@click="rule.priorities = toggle(rule.priorities, p.level)"
					><span class="dot" :style="{background: PRIORITY_COLORS[p.level]}" />{{ t(p.label) }}</button>
				</div>
			</div>
			<p class="hint">{{ t('matrixRuleHint') }}</p>

			<div class="actions">
				<button type="button" class="link" @click="restore">{{ t('matrixRestoreDefaults') }}</button>
				<span class="spacer" />
				<button type="button" class="btn" @click="emit('close')">{{ t('cancel') }}</button>
				<button type="submit" class="btn primary">{{ t('save') }}</button>
			</div>
		</form>
	</Modal>
</template>

<style scoped>
.form {
	display: flex;
	flex-direction: column;
	gap: 10px;
	min-width: min(560px, 100%);
}

h3 {
	margin: 0 0 4px;
	font-size: 17px;
	text-align: center;
}

.lbl {
	font-size: 12px;
	color: var(--text-3);
}

.presets {
	display: grid;
	grid-template-columns: 1fr 1fr;
	gap: 8px;
}

.preset {
	display: flex;
	flex-direction: column;
	align-items: flex-start;
	gap: 2px;
	padding: 8px 10px;
	border: 1px solid var(--border-strong);
	border-radius: 8px;
	text-align: left;
	font-size: 13px;
}

.preset span {
	color: var(--text-3);
	font-size: 12px;
}

.preset.on {
	border-color: var(--accent);
	background: color-mix(in srgb, var(--accent) 8%, transparent);
}

.tabs {
	display: grid;
	grid-template-columns: repeat(4, minmax(0, 1fr));
	gap: 6px;
	margin-top: 6px;
}

.tab {
	display: flex;
	align-items: center;
	gap: 6px;
	padding: 6px 8px;
	border-radius: 8px;
	border: 1px solid var(--border);
	color: var(--qc);
	font-size: 13px;
	min-width: 0;
}

.tab.on {
	border-color: var(--qc);
	background: color-mix(in srgb, var(--qc) 10%, transparent);
}

.tab-name {
	overflow: hidden;
	text-overflow: ellipsis;
	white-space: nowrap;
}

.roman {
	display: inline-flex;
	align-items: center;
	justify-content: center;
	min-width: 18px;
	height: 18px;
	padding: 0 3px;
	border-radius: 9px;
	background: var(--qc);
	color: #fff;
	font: 700 10px Georgia, serif;
	flex-shrink: 0;
}

.grid {
	display: grid;
	grid-template-columns: 80px minmax(0, 1fr);
	align-items: center;
	gap: 10px 12px;
	margin-top: 6px;
}

.row-lbl {
	font-size: 13px;
	color: var(--text-2);
}

.chips {
	display: flex;
	flex-wrap: wrap;
	gap: 6px;
}

.chip {
	display: inline-flex;
	align-items: center;
	gap: 5px;
	height: 28px;
	padding: 0 10px;
	border-radius: 14px;
	border: 1px solid var(--border-strong);
	font-size: 12.5px;
}

.chip.on {
	border-color: var(--accent);
	color: var(--accent);
	background: color-mix(in srgb, var(--accent) 10%, transparent);
}

.dot {
	width: 8px;
	height: 8px;
	border-radius: 50%;
}

.hint {
	margin: 0;
	font-size: 12px;
	color: var(--text-3);
}

.actions {
	display: flex;
	align-items: center;
	gap: 8px;
	margin-top: 8px;
}

.spacer {
	flex: 1;
}

.link {
	color: var(--accent);
	font-size: 13px;
}

@media (max-width: 767px) {
	.presets, .tabs {
		grid-template-columns: 1fr 1fr;
	}

	.grid {
		grid-template-columns: 1fr;
		gap: 6px;
	}
}
</style>
