<script setup lang="ts">
import {computed} from 'vue'
import type {ContactFacets} from '@/lib/people'
import {facetValues} from '@/lib/people'
import {COMPLETENESS_FIELDS} from '@/lib/peopleStats'
import {COMPLETENESS_LABELS, FACET_FIELDS} from '@/lib/peopleLabels'
import {usePeople} from '@/stores/people'
import {t} from '@/lib/i18n'

/** Narrows the list by school, company and location, or to contacts that miss something. */
const facets = defineModel<ContactFacets>({required: true})
const people = usePeople()

const values = computed(() => FACET_FIELDS.map(f => ({
	...f,
	options: facetValues(people.contacts, f.key),
})))

function set(patch: Partial<ContactFacets>) {
	facets.value = {...facets.value, ...patch}
}
</script>

<template>
	<div class="menu filter-menu">
		<label v-for="f in values" :key="f.key">
			<span>{{ t(f.label) }}</span>
			<input
				class="input"
				type="search"
				:value="facets[f.key]"
				:placeholder="t('contactFilterAny')"
				:list="`people-filter-${f.key}`"
				@input="set({[f.key]: ($event.target as HTMLInputElement).value})"
			>
			<datalist :id="`people-filter-${f.key}`">
				<option v-for="v in f.options" :key="v" :value="v" />
			</datalist>
		</label>
		<label>
			<span>{{ t('contactFilterMissing') }}</span>
			<select
				class="input"
				:value="facets.missing"
				@change="set({missing: ($event.target as HTMLSelectElement).value as ContactFacets['missing']})"
			>
				<option value="">{{ t('contactFilterAny') }}</option>
				<option v-for="f in COMPLETENESS_FIELDS" :key="f" :value="f">{{ t(COMPLETENESS_LABELS[f]) }}</option>
			</select>
		</label>
	</div>
</template>

<style scoped>
.filter-menu {
	display: flex;
	flex-direction: column;
	gap: 8px;
	width: 300px;
	padding: 12px;
}

label {
	display: grid;
	grid-template-columns: 80px 1fr;
	align-items: center;
	gap: 8px;
	font-size: 13px;
	color: var(--text-2);
}

.input {
	min-width: 0;
}
</style>
