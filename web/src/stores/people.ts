import {defineStore} from 'pinia'
import {computed, ref, watch} from 'vue'
import {api} from '@/api/client'
import type {
	Contact,
	ContactEducation,
	ContactExperience,
	ContactField,
	ContactGroup,
	ContactImportResult,
	ContactListItem,
	ContactMembershipResult,
	ContactNote,
	ContactOverview,
	ContactTag,
} from '@/api/types'
import {useData} from '@/stores/data'
import {indexContacts, noFacets, overdueContacts, possibleDuplicates, type ContactFacets, type ContactSort} from '@/lib/people'
import {prefs} from '@/lib/prefs'
import {toast} from '@/lib/toast'
import {t} from '@/lib/i18n'
import {readLinkedinProfile, type LinkedinReadResult} from '@/lib/linkedin'

const MERGE = 'application/merge-patch+json'
const UNDO_MS = 8000

export type ExperienceInput = Pick<ContactExperience, 'company' | 'title' | 'location' | 'start_date' | 'end_date' | 'description'>
export type EducationInput = Pick<ContactEducation, 'school' | 'degree' | 'field_of_study' | 'start_year' | 'end_year'>
export type NewContactInput = Partial<Record<ContactField, string>>

export type ContactPatch = Partial<Record<ContactField, string>> & {
	locked_fields?: string[]
	last_contacted?: string
	keep_in_touch_days?: number
}

export interface GroupInput {
	name: string
	hex_color: string
	description: string
}

function message(e: unknown): string {
	return String((e as Error).message)
}

/** What POST /contacts/linkedin/profiles answers. */
interface LinkedinSaveResult {
	contact_id: number
	created: boolean
	experiences: number
	educations: number
	experiences_written: boolean
	educations_written: boolean
	photo_saved: boolean
}

/** Why a LinkedIn read failed, for a toast. */
export function linkedinFailureMessage(r: Extract<LinkedinReadResult, {ok: false}>): string {
	switch (r.kind) {
		case 'no_reader': return t('linkedinNoReader')
		case 'invalid_url': return t('linkedinInvalidUrl')
		case 'logged_out': return t('linkedinLoggedOut')
		case 'checkpoint': return t('linkedinCheckpoint')
		case 'rate_limited': return t('linkedinRateLimited')
		case 'not_found': return t('linkedinNotFound')
		case 'unreadable': return t('linkedinUnreadable')
		default: return t('linkedinFailed', {error: r.error || '?'})
	}
}

export const usePeople = defineStore('people', () => {
	const data = useData()
	const contacts = ref<ContactListItem[]>([])
	const groups = ref<ContactGroup[]>([])
	const tags = ref<ContactTag[]>([])
	const loaded = ref(false)
	const loading = ref(false)
	/** Why the contacts could not be loaded, until they are. */
	const loadError = ref('')
	/** Bumped per contact when its photo changes, so cached images are refetched. */
	const photoVersions = ref<Record<number, number>>({})
	/** Bumped per contact when it changed behind an open detail pane (a LinkedIn refresh). */
	const revisions = ref<Record<number, number>>({})
	/** Contacts whose LinkedIn profile is being read. */
	const linkedinBusy = ref<Set<number>>(new Set())

	// What the People view showed, kept here so leaving for another view and
	// coming back via the rail restores it.
	const query = ref('')
	const facets = ref<ContactFacets>(noFacets())
	const sort = computed<ContactSort>({
		get: () => prefs.peopleSort,
		set: v => { prefs.peopleSort = v },
	})
	/** Notes being written, per contact, so they neither get lost nor end up on somebody else. */
	const noteDrafts = ref<Record<number, string>>({})
	const selected = ref<Set<number>>(new Set())
	const listScroll = ref({list: '', top: 0})
	const detailScroll = ref({id: 0, top: 0})
	const globe = ref({
		lon0: 10,
		lat0: 30,
		zoom: 1,
		placed: false,
		place: '',
	})

	const tagNames = computed(() => new Map(tags.value.map(t => [t.id, t.name])))
	const groupNames = computed(() => new Map(groups.value.map(g => [g.id, g.name])))
	const indexed = computed(() => indexContacts(contacts.value, tagNames.value, groupNames.value))

	const overdue = computed(() => overdueContacts(contacts.value))
	const duplicates = computed(() => possibleDuplicates(contacts.value, prefs.peopleNotDuplicates))

	watch(() => data.authed, authed => {
		if (!authed) {
			contacts.value = []
			groups.value = []
			tags.value = []
			loaded.value = false
			loadError.value = ''
			query.value = ''
			facets.value = noFacets()
			noteDrafts.value = {}
			selected.value = new Set()
			listScroll.value = {list: '', top: 0}
			detailScroll.value = {id: 0, top: 0}
			globe.value.placed = false
			globe.value.place = ''
		}
	})

	/** With quiet, a failure shows only where the contacts would have been. */
	async function load(quiet = false) {
		loading.value = true
		try {
			const overview = await api<ContactOverview>('GET', '/contacts/overview')
			contacts.value = overview.contacts ?? []
			groups.value = overview.groups ?? []
			tags.value = overview.tags ?? []
			loaded.value = true
			loadError.value = ''
		} catch (e) {
			loadError.value = message(e)
			if (!quiet) toast(message(e))
		} finally {
			loading.value = false
		}
	}

	/** Loads the contacts for a view that only shows some of them, once and without complaining. */
	async function ensureLoaded() {
		if (!loaded.value && !loading.value && !data.local) await load(true)
	}

	/** Member counts follow from the rows, which hold every contact. */
	function recount() {
		const members = new Map<number, number>()
		const tagged = new Map<number, number>()
		for (const c of contacts.value) {
			for (const id of c.group_ids) members.set(id, (members.get(id) ?? 0) + 1)
			for (const id of c.tag_ids) tagged.set(id, (tagged.get(id) ?? 0) + 1)
		}
		groups.value = groups.value.map(g => ({...g, members: members.get(g.id) ?? 0}))
		tags.value = tags.value.map(x => ({...x, contacts: tagged.get(x.id) ?? 0}))
	}

	/** Adds an id to, or takes it from, the groups or tags of some rows. */
	function changeRows(key: 'group_ids' | 'tag_ids', id: number, on: boolean, ids?: number[]) {
		const targets = ids && new Set(ids)
		contacts.value = contacts.value.map(c => {
			if ((targets && !targets.has(c.id)) || c[key].includes(id) === on) return c
			return {...c, [key]: on ? [...c[key], id] : c[key].filter(x => x !== id)}
		})
		recount()
	}

	function byName<T extends {name: string}>(list: T[]): T[] {
		return [...list].sort((a, b) => a.name.localeCompare(b.name, undefined, {sensitivity: 'base'}))
	}

	function bump(versions: typeof revisions, id: number) {
		versions.value = {...versions.value, [id]: (versions.value[id] ?? 0) + 1}
	}

	async function read(id: number): Promise<Contact | null> {
		try {
			return await api<Contact>('GET', `/contacts/${id}`)
		} catch (e) {
			toast(message(e))
			return null
		}
	}

	/** Copies what the list shows from a full contact into its row. */
	function applyToRow(c: Contact) {
		const row: ContactListItem = {
			id: c.id,
			name: c.name,
			headline: c.headline,
			company: c.company,
			title: c.title,
			location: c.location,
			email: c.email,
			phone: c.phone,
			linkedin_url: c.linkedin_url,
			birthday: c.birthday,
			source: c.source,
			has_photo: c.has_photo,
			tag_ids: c.tag_ids ?? [],
			group_ids: c.group_ids ?? [],
			task_ids: c.task_ids ?? [],
			last_contacted: c.last_contacted,
			keep_in_touch_days: c.keep_in_touch_days,
			schools: [...new Set((c.educations ?? []).map(e => e.school).filter(Boolean))],
			notes_count: c.notes?.length ?? 0,
			has_experience: !!c.experiences?.length,
			has_education: !!c.educations?.length,
			search_text: [
				c.about,
				...(c.educations ?? []).flatMap(e => [e.degree, e.field_of_study]),
				...(c.experiences ?? []).flatMap(e => [e.company, e.title]),
				...(c.notes ?? []).map(n => n.body),
			].filter(Boolean).join(' '),
			created: c.created,
			updated: c.updated,
		}
		const i = contacts.value.findIndex(x => x.id === c.id)
		if (i >= 0) contacts.value.splice(i, 1, row)
		else contacts.value.push(row)
		recount()
	}

	/** Throws the ApiError, so the dialog can offer to add a duplicate anyway (409). */
	async function create(input: NewContactInput, allowDuplicate = false): Promise<Contact> {
		const c = await api<Contact>('POST', '/contacts', {
			body: input,
			query: {allow_duplicate: allowDuplicate || undefined},
		})
		applyToRow(c)
		return c
	}

	async function update(id: number, patch: ContactPatch): Promise<Contact | null> {
		try {
			const c = await api<Contact>('PATCH', `/contacts/${id}`, {body: patch, contentType: MERGE})
			applyToRow(c)
			return c
		} catch (e) {
			toast(message(e))
			return null
		}
	}

	async function remove(ids: number[]): Promise<boolean> {
		try {
			if (ids.length === 1) await api('DELETE', `/contacts/${ids[0]}`)
			else await api('POST', '/contacts/bulk/delete', {body: {contact_ids: ids}})
			const gone = new Set(ids)
			contacts.value = contacts.value.filter(c => !gone.has(c.id))
			recount()
			return true
		} catch (e) {
			toast(message(e))
			return false
		}
	}

	async function setGroup(group: string | number, ids: number[], on: boolean, createGroup = false): Promise<ContactMembershipResult | null> {
		try {
			const res = await api<ContactMembershipResult>('POST', `/contacts/bulk/${on ? 'add-to-group' : 'remove-from-group'}`, {
				body: {group: String(group), contact_ids: ids, create: createGroup || undefined},
			})
			if (!groups.value.some(g => g.id === res.target.id)) {
				groups.value = byName([...groups.value, {
					id: res.target.id,
					name: res.target.name,
					hex_color: '',
					description: '',
					members: 0,
				}])
			}
			changeRows('group_ids', res.target.id, on, ids)
			return res
		} catch (e) {
			toast(message(e))
			return null
		}
	}

	async function setTag(tag: string | number, ids: number[], on: boolean): Promise<ContactMembershipResult | null> {
		try {
			const res = await api<ContactMembershipResult>('POST', `/contacts/bulk/${on ? 'tag' : 'untag'}`, {
				body: {tag: String(tag), contact_ids: ids},
			})
			if (!tags.value.some(x => x.id === res.target.id)) {
				tags.value = byName([...tags.value, {
					id: res.target.id,
					name: res.target.name,
					hex_color: '',
					contacts: 0,
				}])
			}
			changeRows('tag_ids', res.target.id, on, ids)
			return res
		} catch (e) {
			toast(message(e))
			return null
		}
	}

	async function saveGroup(input: GroupInput, id?: number): Promise<ContactGroup | null> {
		try {
			const g = id
				? await api<ContactGroup>('PUT', `/contact-groups/${id}`, {body: input})
				: await api<ContactGroup>('POST', '/contact-groups', {body: input})
			groups.value = byName([...groups.value.filter(x => x.id !== g.id), g])
			recount()
			return g
		} catch (e) {
			toast(message(e))
			return null
		}
	}

	async function removeGroup(id: number): Promise<boolean> {
		try {
			await api('DELETE', `/contact-groups/${id}`)
			groups.value = groups.value.filter(g => g.id !== id)
			changeRows('group_ids', id, false)
			return true
		} catch (e) {
			toast(message(e))
			return false
		}
	}

	/** The tag keeps its color. Fails when another tag has the name. */
	async function renameTag(id: number, name: string): Promise<boolean> {
		const tag = tags.value.find(x => x.id === id)
		try {
			const saved = await api<ContactTag>('PUT', `/contact-tags/${id}`, {body: {name, hex_color: tag?.hex_color ?? ''}})
			tags.value = byName(tags.value.map(x => x.id === id ? {...x, name: saved.name} : x))
			return true
		} catch (e) {
			toast(message(e))
			return false
		}
	}

	async function removeTag(id: number): Promise<boolean> {
		try {
			await api('DELETE', `/contact-tags/${id}`)
			tags.value = tags.value.filter(x => x.id !== id)
			changeRows('tag_ids', id, false)
			return true
		} catch (e) {
			toast(message(e))
			return false
		}
	}

	/** Runs a change to a contact's history, notes or photo, then returns the contact as it is now. */
	async function changeEntry(id: number, method: string, path: string, body?: unknown): Promise<Contact | null> {
		try {
			await api(method, `/contacts/${id}/${path}`, {body})
			const c = await api<Contact>('GET', `/contacts/${id}`)
			applyToRow(c)
			return c
		} catch (e) {
			toast(message(e))
			return null
		}
	}

	const saveExperience = (id: number, input: ExperienceInput, entry?: number) =>
		changeEntry(id, entry ? 'PUT' : 'POST', entry ? `experiences/${entry}` : 'experiences', input)
	const removeExperience = (id: number, entry: number) => changeEntry(id, 'DELETE', `experiences/${entry}`)
	const saveEducation = (id: number, input: EducationInput, entry?: number) =>
		changeEntry(id, entry ? 'PUT' : 'POST', entry ? `educations/${entry}` : 'educations', input)
	const removeEducation = (id: number, entry: number) => changeEntry(id, 'DELETE', `educations/${entry}`)
	const saveNote = (id: number, body: string, note?: ContactNote) =>
		changeEntry(id, note ? 'PUT' : 'POST', note ? `notes/${note.id}` : 'notes', {body})

	/** Puts something back from a toast, which may outlive the pane it was removed in. */
	async function restore(id: number, run: () => Promise<Contact | null>) {
		if (await run()) bump(revisions, id)
	}

	async function removeNote(id: number, note: ContactNote): Promise<Contact | null> {
		const c = await changeEntry(id, 'DELETE', `notes/${note.id}`)
		if (c) {
			toast(t('contactNoteDeleted'), {
				label: t('undo'),
				run: () => restore(id, () => changeEntry(id, 'POST', 'notes', {body: note.body, created: note.created})),
			}, UNDO_MS)
		}
		return c
	}

	const linkTask = (id: number, task: number) => changeEntry(id, 'POST', 'tasks', {task_id: task})
	const unlinkTask = (id: number, task: number) => changeEntry(id, 'DELETE', `tasks/${task}`)

	async function setPhoto(id: number, file: File | null): Promise<Contact | null> {
		let body: FormData | undefined
		if (file) {
			body = new FormData()
			body.append('photo', file)
		}
		const c = await changeEntry(id, file ? 'POST' : 'DELETE', 'photo', body)
		if (c) bump(photoVersions, id)
		return c
	}

	async function removePhoto(id: number): Promise<Contact | null> {
		// Kept for the undo, as the server deletes the file.
		const photo = await api<Blob>('GET', `/contacts/${id}/photo`, {blob: true}).catch(() => null)
		const c = await setPhoto(id, null)
		if (c) {
			toast(t('contactPhotoRemoved'), photo ? {
				label: t('undo'),
				run: () => restore(id, () => setPhoto(id, new File([photo], 'photo.jpg', {type: photo.type || 'image/jpeg'}))),
			} : undefined, UNDO_MS)
		}
		return c
	}

	/** Merges contacts into the one to keep, and returns it. */
	async function merge(keep: number, others: number[]): Promise<Contact | null> {
		try {
			const c = await api<Contact>('POST', `/contacts/${keep}/merge`, {body: {contact_ids: others}})
			const gone = new Set(others)
			contacts.value = contacts.value.filter(x => !gone.has(x.id))
			selected.value = new Set([...selected.value].filter(id => !gone.has(id)))
			applyToRow(c)
			bump(photoVersions, keep)
			bump(revisions, keep)
			return c
		} catch (e) {
			toast(message(e))
			return null
		}
	}

	/**
	 * Reads the contact's LinkedIn profile (desktop app or browser extension)
	 * and merges it in, like the extension's saves: fields edited by hand stay.
	 * Says what went wrong in a toast; returns whether it worked.
	 */
	async function refreshFromLinkedin(id: number, url: string, opts: {quiet?: boolean} = {}): Promise<boolean> {
		if (linkedinBusy.value.has(id)) return false
		linkedinBusy.value = new Set([...linkedinBusy.value, id])
		try {
			const r = await readLinkedinProfile(url)
			if (!r.ok) {
				toast(linkedinFailureMessage(r), undefined, 7000)
				return false
			}
			const res = await api<LinkedinSaveResult>('POST', '/contacts/linkedin/profiles', {
				body: {...r.body, linkedin_url: url, create: false},
			})
			const c = await api<Contact>('GET', `/contacts/${res.contact_id || id}`)
			applyToRow(c)
			if (res.photo_saved) bump(photoVersions, c.id)
			bump(revisions, c.id)
			if (!opts.quiet) toast(t('linkedinRefreshed', {name: c.name}))
			return true
		} catch (e) {
			toast(message(e))
			return false
		} finally {
			const next = new Set(linkedinBusy.value)
			next.delete(id)
			linkedinBusy.value = next
		}
	}

	const importLinkedinCsv = (csv: string) => importFile('linkedin-csv', {csv})
	const importVcard = (vcard: string) => importFile('vcard', {vcard})

	async function exportVcard(): Promise<Blob | null> {
		try {
			return await api<Blob>('GET', '/contacts/export/vcard', {blob: true})
		} catch (e) {
			toast(message(e))
			return null
		}
	}

	async function importFile(kind: string, body: Record<string, string>): Promise<ContactImportResult | null> {
		try {
			const res = await api<ContactImportResult>('POST', `/contacts/import/${kind}`, {body})
			await load()
			return res
		} catch (e) {
			toast(message(e))
			return null
		}
	}

	return {
		contacts,
		groups,
		tags,
		loaded,
		loading,
		loadError,
		overdue,
		duplicates,
		photoVersions,
		revisions,
		linkedinBusy,
		query,
		facets,
		noteDrafts,
		sort,
		selected,
		listScroll,
		detailScroll,
		globe,
		indexed,
		tagNames,
		groupNames,
		load,
		ensureLoaded,
		read,
		create,
		update,
		remove,
		setGroup,
		setTag,
		saveGroup,
		removeGroup,
		renameTag,
		removeTag,
		merge,
		linkTask,
		unlinkTask,
		saveExperience,
		removeExperience,
		saveEducation,
		removeEducation,
		saveNote,
		removeNote,
		setPhoto,
		removePhoto,
		importLinkedinCsv,
		importVcard,
		exportVcard,
		refreshFromLinkedin,
	}
})
