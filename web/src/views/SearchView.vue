<script setup lang="ts">
import {computed, onMounted, ref, watch} from 'vue'
import {useRouter} from 'vue-router'
import {Search} from 'lucide-vue-next'
import TaskRow from '@/components/TaskRow.vue'
import ContactAvatar from '@/components/people/ContactAvatar.vue'
import {useData} from '@/stores/data'
import {usePeople} from '@/stores/people'
import {featureOn} from '@/lib/features'
import {contactSubtitle, filterContacts, findContacts, noFacets} from '@/lib/people'
import {openTaskDrawer} from '@/lib/ui'
import {t} from '@/lib/i18n'

const data = useData()
const people = usePeople()
const router = useRouter()
const q = ref('')
const input = ref<HTMLInputElement | null>(null)
const remoteIds = ref<number[]>([])

const withPeople = computed(() => featureOn('people') && !data.local)

onMounted(() => {
	input.value?.focus()
	if (withPeople.value) people.ensureLoaded()
})

const MAX_CONTACTS = 6
const contacts = computed(() => withPeople.value ? findContacts(people.indexed, q.value, MAX_CONTACTS) : [])
const contactCount = computed(() => contacts.value.length < MAX_CONTACTS
	? contacts.value.length
	: filterContacts(people.indexed, {query: q.value}).length)

function showAllContacts() {
	people.query = q.value.trim()
	people.facets = noFacets()
	router.push('/people/all')
}

let timer: number | undefined
watch(q, v => {
	clearTimeout(timer)
	remoteIds.value = []
	if (v.trim().length < 2) return
	timer = window.setTimeout(async () => {
		try {
			remoteIds.value = (await data.searchRemote(v.trim())).map(t => t.id)
		} catch {
			// local results still show
		}
	}, 300)
})

function norm(s: string) {
	return s.normalize('NFD').replace(/\p{Diacritic}/gu, '').toLowerCase()
}

const results = computed(() => {
	const needle = norm(q.value.trim())
	if (!needle) return []
	const ids = new Set(remoteIds.value)
	return data.allTasks
		.filter(task => ids.has(task.id) || norm(task.title).includes(needle) || norm(task.description ?? '').includes(needle) || task.labels?.some(l => norm(l.title).includes(needle)))
		.sort((a, b) => Number(a.done) - Number(b.done) || b.id - a.id)
})
</script>

<template>
	<div class="search-view">
		<div class="bar">
			<Search :size="18" class="ic" />
			<input ref="input" v-model="q" :placeholder="t('searchPlaceholder')">
		</div>
		<div class="results">
			<template v-if="contacts.length">
				<h2>
					{{ t('people') }}
					<button v-if="contactCount > contacts.length" class="all" @click="showAllContacts">{{ t('contactsCount', {n: contactCount}) }}</button>
				</h2>
				<button v-for="c in contacts" :key="c.id" class="contact" @click="router.push(`/people/all/${c.id}`)">
					<ContactAvatar :contact="c" :size="28" />
					<span class="name">{{ c.name }}</span>
					<span class="sub">{{ contactSubtitle(c) }}</span>
				</button>
				<h2 v-if="results.length">{{ t('tasks') }}</h2>
			</template>
			<TaskRow v-for="task in results" :key="task.id" :task="task" show-list @select="openTaskDrawer" />
			<div v-if="q.trim() && !results.length && !contacts.length" class="empty-state">{{ t('nothingFound') }}</div>
		</div>
	</div>
</template>

<style scoped>
.search-view {
	display: flex;
	flex-direction: column;
	height: 100%;
	max-width: 900px;
	margin: 0 auto;
	padding: 24px;
}

.bar {
	display: flex;
	align-items: center;
	gap: 10px;
	height: 46px;
	padding: 0 16px;
	border-radius: 10px;
	background: var(--bg-input);
	margin-bottom: 16px;
}

.ic {
	color: var(--text-3);
}

input {
	flex: 1;
	border: 0;
	outline: 0;
	background: transparent;
	font-size: 16px;
}

.results {
	flex: 1;
	overflow: auto;
}

h2 {
	display: flex;
	align-items: center;
	margin: 10px 8px 6px;
	font-size: 13px;
	font-weight: 600;
	color: var(--text-3);
}

.all {
	margin-left: auto;
	font-size: 12px;
	color: var(--accent);
}

.contact {
	display: flex;
	align-items: center;
	gap: 10px;
	width: 100%;
	height: 42px;
	padding: 0 8px;
	border-radius: 8px;
	text-align: left;
}

.contact:hover {
	background: var(--bg-hover);
}

.contact .name {
	white-space: nowrap;
}

.contact .sub {
	overflow: hidden;
	text-overflow: ellipsis;
	white-space: nowrap;
	font-size: 13px;
	color: var(--text-3);
}

.empty-state {
	height: 200px;
}

@media (max-width: 767px) {
	.search-view {
		padding: 12px 10px 0;
	}

	.bar {
		margin-bottom: 8px;
	}
}
</style>
