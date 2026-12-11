import {computed, reactive, ref, watch} from 'vue'
import {api} from '@/api/client'
import type {Project, Task} from '@/api/types'
import {useData} from '@/stores/data'
import {toast} from './toast'

/** A kanban column of a list, shown as a section in the list layout too. */
export interface Bucket {
	id: number
	title: string
	position: number
	count?: number
	tasks?: Task[] | null
}

export const BUCKET_STEP = 65536

/**
 * The kanban sections of a list and where its tasks sit in them, shared by the
 * kanban board and the list layout's sections. `enabled` turns loading off
 * while nothing needs the sections.
 */
export function useBuckets(project: () => Project | undefined, enabled: () => boolean = () => true) {
	const data = useData()

	const view = computed(() => project()?.views?.find(v => v.view_kind === 'kanban'))
	const base = computed(() => `/projects/${project()?.id}/views/${view.value?.id}`)

	const buckets = ref<Bucket[]>([])
	/** Bucket and kanban position of each task, as last loaded or changed here. */
	const placement = reactive(new Map<number, {bucket: number, position: number}>())
	const loading = ref(false)
	const defaultBucket = ref(0)
	const doneBucket = ref(0)

	async function load() {
		const v = view.value
		if (!v || !enabled()) {
			buckets.value = []
			placement.clear()
			return
		}
		const url = base.value
		loading.value = true
		try {
			const detail = await api<{default_bucket_id?: number, done_bucket_id?: number}>('GET', url)
			// Pages apply to the tasks inside each bucket; keep going while a bucket has more.
			const byId = new Map<number, Bucket>()
			for (let page = 1; page <= 20; page++) {
				const res = await api<{items?: Bucket[] | null}>('GET', `${url}/buckets/tasks`, {query: {page, expand: 'comment_count'}})
				const items = res.items ?? []
				for (const b of items) {
					const have = byId.get(b.id)
					if (have) have.tasks = [...(have.tasks ?? []), ...(b.tasks ?? [])]
					else byId.set(b.id, {...b, tasks: [...(b.tasks ?? [])]})
				}
				if (!items.some(b => (b.tasks?.length ?? 0) > 0 && (byId.get(b.id)!.tasks!.length < (b.count ?? 0)))) break
			}
			// The list changed while this was loading.
			if (url !== base.value) return
			defaultBucket.value = detail.default_bucket_id ?? 0
			doneBucket.value = detail.done_bucket_id ?? 0
			buckets.value = [...byId.values()].sort((a, b) => a.position - b.position)
			placement.clear()
			for (const b of buckets.value) {
				for (const task of b.tasks ?? []) {
					placement.set(task.id, {bucket: b.id, position: task.position ?? 0})
					if (!data.tasks.has(task.id)) data.tasks.set(task.id, task)
				}
			}
		} catch (e) {
			toast(String((e as Error).message))
		} finally {
			loading.value = false
		}
	}

	watch([() => project()?.id, view, enabled], load, {immediate: true})
	// A full sync may have changed tasks elsewhere.
	watch(() => data.loading, (now, before) => {
		if (before && !now) load()
	})

	function bucketOf(task: Task): number {
		const p = placement.get(task.id)
		if (task.done && doneBucket.value) return doneBucket.value
		if (p && !(p.bucket === doneBucket.value && !task.done)) return p.bucket
		return defaultBucket.value || buckets.value[0]?.id || 0
	}

	function posOf(task: Task): number {
		return placement.get(task.id)?.position ?? Number.MAX_SAFE_INTEGER
	}

	async function moveTo(task: Task, bucket: number, position: number) {
		const before = placement.get(task.id)
		placement.set(task.id, {bucket, position})
		try {
			if (bucketOf(task) !== bucket || before?.bucket !== bucket) {
				await api('PUT', `${base.value}/buckets/${bucket}/tasks`, {body: {task_id: task.id}})
				// Entering or leaving the done bucket changes the task's done state on the server.
				const done = bucket === doneBucket.value
				if (doneBucket.value && done !== task.done) data.patchLocal(task.id, {done, done_at: done ? new Date().toISOString() : null})
			}
			await api('PUT', `/tasks/${task.id}/position`, {body: {position, project_view_id: view.value!.id}})
		} catch (e) {
			if (before) placement.set(task.id, before)
			else placement.delete(task.id)
			toast(String((e as Error).message))
		}
	}

	/** Moves a task to the end of a section. */
	async function moveToEnd(task: Task, bucket: number) {
		let last = 0
		for (const [id, p] of placement) {
			if (p.bucket === bucket && id !== task.id && p.position > last) last = p.position
		}
		await moveTo(task, bucket, last + BUCKET_STEP)
	}

	async function addSection(title: string): Promise<Bucket | null> {
		const last = buckets.value[buckets.value.length - 1]
		try {
			const b = await api<Bucket>('POST', `${base.value}/buckets`, {body: {title, position: (last?.position ?? 0) + BUCKET_STEP}})
			buckets.value = [...buckets.value, {...b, tasks: []}]
			return b
		} catch (e) {
			toast(String((e as Error).message))
			return null
		}
	}

	async function renameSection(b: Bucket, title: string) {
		const before = b.title
		b.title = title
		try {
			await api('PUT', `${base.value}/buckets/${b.id}`, {body: {title, position: b.position}})
		} catch (e) {
			b.title = before
			toast(String((e as Error).message))
		}
	}

	async function removeSection(b: Bucket) {
		try {
			await api('DELETE', `${base.value}/buckets/${b.id}`)
			await load()
		} catch (e) {
			toast(String((e as Error).message))
		}
	}

	return {view, buckets, placement, loading, defaultBucket, doneBucket, load, bucketOf, posOf, moveTo, moveToEnd, addSection, renameSection, removeSection}
}
