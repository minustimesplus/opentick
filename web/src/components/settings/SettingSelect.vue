<script setup lang="ts" generic="T extends string | number | boolean">
import {computed, ref, watch} from 'vue'
import {Check, ChevronsUpDown} from 'lucide-vue-next'
import Popover from '../Popover.vue'
import {t} from '@/lib/i18n'

const props = defineProps<{
	options: {value: T, label: string}[]
	disabled?: boolean
	/** Adds a search box, for lists too long to scan. */
	searchable?: boolean
}>()

const model = defineModel<T>({required: true})

const btn = ref<HTMLElement | null>(null)
const open = ref(false)
const query = ref('')
const list = ref<HTMLElement | null>(null)
const current = computed(() => props.options.find(o => o.value === model.value)?.label ?? '')

// Values count too: Google calls gemini-4-neon "Gemini Neon", and people look for either.
const shown = computed(() => {
	const words = query.value.toLowerCase().split(/\s+/).filter(Boolean)
	return props.options.filter(o => {
		const text = `${o.label} ${o.value}`.toLowerCase()
		return words.every(word => text.includes(word))
	})
})

watch(open, () => { query.value = '' })
watch(list, el => el?.querySelector('.active')?.scrollIntoView({block: 'nearest'}))

function pick(value: T) {
	model.value = value
	open.value = false
}
</script>

<template>
	<button ref="btn" type="button" class="value" :class="{open}" :disabled="disabled" @click="open = !open">
		<span>{{ current }}</span>
		<ChevronsUpDown :size="11" :stroke-width="2" />
	</button>
	<Popover v-if="open" :anchor="btn" placement="bottom-end" :offset="4" @close="open = false">
		<div class="menu" :class="{searchable}">
			<input
				v-if="searchable"
				v-model="query"
				v-focus
				class="input search"
				:placeholder="t('search')"
				:aria-label="t('search')"
			>
			<div ref="list" class="options">
				<button
					v-for="o in shown"
					:key="String(o.value)"
					type="button"
					class="menu-item"
					:class="{active: o.value === model}"
					@click="pick(o.value)"
				>
					<span class="label">{{ o.label }}</span>
					<Check v-if="o.value === model" :size="15" class="check" />
				</button>
				<div v-if="!shown.length" class="menu-label">{{ t('nothingFound') }}</div>
			</div>
		</div>
	</Popover>
</template>

<style scoped>
.value {
	display: inline-flex;
	align-items: center;
	gap: 4px;
	height: 26px;
	margin-right: -6px;
	padding: 0 6px;
	border-radius: 5px;
	color: var(--text-2);
	font-size: 13px;
}

.value:hover,
.value.open {
	color: var(--text);
}

.value svg {
	color: var(--text-3);
}

.searchable {
	width: 300px;
}

.search {
	height: 30px;
	margin-bottom: 6px;
}

.options {
	max-height: 300px;
	overflow-y: auto;
}

.label {
	flex: 1;
	overflow: hidden;
	text-overflow: ellipsis;
}

.check {
	color: var(--accent);
}

.menu-item.active {
	color: var(--accent);
	background: none;
}

.menu-item.active:hover {
	background: var(--bg-hover);
}
</style>
