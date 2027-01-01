import {beforeEach, describe, expect, it, vi} from 'vitest'
import {createPinia, setActivePinia} from 'pinia'
import type {Contact, ContactListItem, ContactNote} from '@/api/types'

const client = vi.hoisted(() => ({
	api: vi.fn(),
	fetchAll: vi.fn(),
}))
vi.mock('@/api/client', async importOriginal => ({...await importOriginal<object>(), ...client}))

const toast = vi.hoisted(() => vi.fn())
vi.mock('@/lib/toast', () => ({toast}))

const {usePeople} = await import('./people')

function row(id: number, patch: Partial<ContactListItem> = {}): ContactListItem {
	return {
		id,
		name: `Contact ${id}`,
		headline: '',
		company: '',
		title: '',
		location: '',
		email: '',
		phone: '',
		linkedin_url: '',
		birthday: '',
		source: 'manual',
		has_photo: false,
		tag_ids: [],
		group_ids: [],
		task_ids: [],
		last_contacted: '0001-01-01T00:00:00Z',
		keep_in_touch_days: 0,
		schools: [],
		notes_count: 0,
		has_experience: false,
		has_education: false,
		search_text: '',
		created: '2026-10-01T08:00:00Z',
		updated: '2026-10-01T08:00:00Z',
		...patch,
	}
}

function full(id: number, patch: Partial<Contact> = {}): Contact {
	return {
		...row(id),
		full_name: `Contact ${id}`,
		first_name: 'Contact',
		last_name: String(id),
		about: '',
		locked_fields: [],
		experiences: [],
		educations: [],
		notes: [],
		tags: [],
		groups: [],
		...patch,
	}
}

const note: ContactNote = {
	id: 9,
	contact_id: 1,
	body: 'Likes tea',
	created: '2026-01-02T03:04:05Z',
	updated: '2026-01-02T03:04:05Z',
}

async function loaded() {
	client.api.mockResolvedValueOnce({
		contacts: [row(1, {group_ids: [5], tag_ids: [7]}), row(2), row(3, {group_ids: [5]})],
		groups: [{id: 5, name: 'Work', hex_color: '', description: '', members: 2}],
		tags: [{id: 7, name: 'friends', hex_color: '', contacts: 1}],
	})
	const store = usePeople()
	await store.load()
	client.api.mockClear()
	return store
}

const result = (id: number, name: string) => ({
	target: {id, name, created: false},
	changed: 1,
	unchanged: 0,
	contacts: [],
	unknown_ids: [],
})

describe('usePeople', () => {
	beforeEach(() => {
		setActivePinia(createPinia())
		client.api.mockReset()
		toast.mockReset()
	})

	it('remembers why loading failed until it works', async () => {
		client.api.mockRejectedValueOnce(new Error('offline'))
		const store = usePeople()
		await store.load(true)
		expect(store.loadError).toBe('offline')
		expect(store.loaded).toBe(false)
		expect(toast).not.toHaveBeenCalled()
		client.api.mockResolvedValueOnce({contacts: null, groups: null, tags: null})
		await store.load(true)
		expect(store.loadError).toBe('')
		expect(store.loaded).toBe(true)
	})

	it('changes groups and tags in place instead of loading everything again', async () => {
		const store = await loaded()
		client.api.mockResolvedValueOnce(result(5, 'Work'))
		await store.setGroup(5, [2, 3], true)
		expect(store.contacts.map(c => c.group_ids)).toEqual([[5], [5], [5]])
		expect(store.groups[0].members).toBe(3)

		client.api.mockResolvedValueOnce(result(8, 'colleagues'))
		await store.setTag('colleagues', [1, 2], true)
		expect(store.tags.map(x => [x.name, x.contacts])).toEqual([['colleagues', 2], ['friends', 1]])

		client.api.mockResolvedValueOnce(undefined)
		await store.removeTag(8)
		expect(store.contacts.map(c => c.tag_ids)).toEqual([[7], [], []])
		expect(client.api).toHaveBeenCalledTimes(3)
	})

	it('updates the counts when contacts are deleted', async () => {
		const store = await loaded()
		client.api.mockResolvedValueOnce(undefined)
		await store.remove([1, 3])
		expect(store.groups[0].members).toBe(0)
		expect(store.tags[0].contacts).toBe(0)
		expect(client.api).toHaveBeenCalledTimes(1)
	})

	it('finds contacts by their notes after an edit', async () => {
		const store = await loaded()
		client.api.mockResolvedValueOnce(undefined).mockResolvedValueOnce(full(1, {notes: [note]}))
		await store.saveNote(1, note.body)
		expect(store.contacts[0].search_text).toContain('Likes tea')
	})

	it('puts a deleted note back with its date', async () => {
		const store = await loaded()
		client.api.mockResolvedValue(full(1))
		await store.removeNote(1, note)
		const action = toast.mock.calls[0][1] as {run: () => Promise<void>}
		client.api.mockClear()
		await action.run()
		expect(client.api).toHaveBeenCalledWith('POST', '/contacts/1/notes', {body: {body: note.body, created: note.created}})
		expect(store.revisions[1]).toBe(1)
	})

	it('puts a removed photo back, and offers no undo without a copy', async () => {
		const store = await loaded()
		client.api.mockImplementation(async (method: string, path: string) =>
			method === 'GET' && path.endsWith('/photo') ? new Blob(['x'], {type: 'image/jpeg'}) : full(1))
		await store.removePhoto(1)
		const action = toast.mock.calls[0][1] as {run: () => Promise<void>}
		await action.run()
		const upload = client.api.mock.calls.find(c => c[0] === 'POST' && c[1] === '/contacts/1/photo')
		expect(upload?.[2].body).toBeInstanceOf(FormData)

		toast.mockClear()
		client.api.mockImplementation(async (method: string, path: string) => {
			if (method === 'GET' && path.endsWith('/photo')) throw new Error('gone')
			return full(1)
		})
		await store.removePhoto(1)
		expect(toast.mock.calls[0][1]).toBeUndefined()
	})

	it('drops merged contacts and keeps the one they went into', async () => {
		const store = await loaded()
		store.selected = new Set([1, 2])
		client.api.mockResolvedValueOnce(full(1, {group_ids: [5], tag_ids: [7], phone: '123'}))
		await store.merge(1, [2])
		expect(client.api).toHaveBeenCalledWith('POST', '/contacts/1/merge', {body: {contact_ids: [2]}})
		expect(store.contacts.map(c => c.id)).toEqual([1, 3])
		expect(store.contacts[0].phone).toBe('123')
		expect([...store.selected]).toEqual([1])
	})

	it('renames a tag without losing its color', async () => {
		const store = await loaded()
		store.tags[0].hex_color = 'ff0000'
		client.api.mockResolvedValueOnce({id: 7, name: 'close friends', hex_color: 'ff0000'})
		expect(await store.renameTag(7, 'close friends')).toBe(true)
		expect(client.api).toHaveBeenCalledWith('PUT', '/contact-tags/7', {body: {name: 'close friends', hex_color: 'ff0000'}})
		expect(store.tags[0]).toMatchObject({name: 'close friends', contacts: 1})
	})
})
