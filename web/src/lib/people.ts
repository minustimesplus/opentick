import type {ContactListItem} from '@/api/types'
import {countdownDate} from './countdowns'
import {addDays, dayDiff, parseDate, startOfDay} from './dates'

const FOLD: Record<string, string> = {ß: 'ss', æ: 'ae', œ: 'oe', ø: 'o', đ: 'd', ł: 'l'}

/**
 * Lowercases text, strips accents and keeps only letters and digits, so that
 * "Sciences Po", "SciencesPo" and "sciences-po" compare equal. Mirrors
 * FoldContactText on the server.
 */
export function fold(text: string): string {
	return text
		.toLowerCase()
		.replace(/[ßæœøđł]/g, ch => FOLD[ch])
		.normalize('NFD')
		.replace(/[^\p{L}\p{N}]/gu, '')
}

export function initials(name: string): string {
	const parts = name.trim().split(/\s+/).filter(Boolean)
	if (!parts.length) return '?'
	if (parts.length === 1) return [...parts[0]].slice(0, 2).join('').toUpperCase()
	return ([...parts[0]][0] + [...parts[parts.length - 1]][0]).toUpperCase()
}

const AVATAR_COLORS = ['E03131', 'F76707', 'F59F00', '40C057', '12B886', '15AABF', '4772FA', '7048E8', 'BE4BDB', 'E64980']

/** A stable color for a name, for avatars without a photo and chips without a color. */
export function nameColor(name: string, hex?: string | null): string {
	const given = hex?.replace(/^#/, '')
	if (given) return '#' + given
	let hash = 0
	for (const ch of name) hash = (hash * 31 + ch.codePointAt(0)!) >>> 0
	return '#' + AVATAR_COLORS[hash % AVATAR_COLORS.length]
}

export type ContactSort = 'name' | 'company' | 'location' | 'recent'

/** What a contact can have or miss, in the order the stats list it. */
export type CompletenessField =
	| 'location'
	| 'company'
	| 'photo'
	| 'linkedin'
	| 'experience'
	| 'education'
	| 'email'
	| 'phone'
	| 'birthday'

/** Whether a contact has something in a field of the profile. */
export function hasField(c: ContactListItem, field: CompletenessField): boolean {
	switch (field) {
	case 'photo': return c.has_photo
	case 'linkedin': return !!c.linkedin_url.trim()
	case 'experience': return c.has_experience
	case 'education': return c.has_education
	default: return !!c[field].trim()
	}
}

/** What the list is narrowed to by the filter menu and the bars of the stats. Empty: not at all. */
export interface ContactFacets {
	school: string
	company: string
	location: string
	missing: CompletenessField | ''
}

export function noFacets(): ContactFacets {
	return {
		school: '',
		company: '',
		location: '',
		missing: '',
	}
}

export interface ContactFilter {
	query: string
	groupId?: number
	tagId?: number
	facets?: ContactFacets
}

/** A list row with its folded search text, built once per load. */
export interface IndexedContact {
	contact: ContactListItem
	haystack: string
}

export function indexContacts(
	contacts: ContactListItem[],
	tagNames: Map<number, string>,
	groupNames: Map<number, string>,
): IndexedContact[] {
	return contacts.map(contact => ({
		contact,
		haystack: fold([
			contact.name,
			contact.headline,
			contact.company,
			contact.title,
			contact.location,
			contact.email,
			contact.phone,
			contact.search_text,
			...contact.schools,
			...contact.tag_ids.map(id => tagNames.get(id) ?? ''),
			...contact.group_ids.map(id => groupNames.get(id) ?? ''),
		].join(' ')),
	}))
}

/** Every value of a field with how many contacts have it, most common first. */
export function facetValues(contacts: ContactListItem[], field: 'school' | 'company' | 'location'): string[] {
	const counts = new Map<string, number>()
	for (const c of contacts) {
		for (const v of facetsOf(c, field)) counts.set(v, (counts.get(v) ?? 0) + 1)
	}
	return [...counts].sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0])).map(([v]) => v)
}

function facetsOf(c: ContactListItem, field: 'school' | 'company' | 'location'): string[] {
	const values = field === 'school' ? c.schools : [c[field]]
	return [...new Set(values.map(v => v.trim()).filter(Boolean))]
}

/** Matches a picked value exactly, and anything typed as a part of the value. */
function facetTest(indexed: IndexedContact[], field: 'school' | 'company' | 'location', wanted: string) {
	const value = wanted.trim()
	if (indexed.some(({contact}) => facetsOf(contact, field).includes(value))) {
		return (c: ContactListItem) => facetsOf(c, field).includes(value)
	}
	const folded = fold(value)
	return (c: ContactListItem) => facetsOf(c, field).some(v => fold(v).includes(folded))
}

/** Every word of the query has to appear somewhere on the contact. */
export function filterContacts(indexed: IndexedContact[], filter: ContactFilter): ContactListItem[] {
	const words = filter.query.split(/\s+/).map(fold).filter(Boolean)
	const tests: ((c: ContactListItem) => boolean)[] = []
	const facets = filter.facets
	if (facets) {
		for (const field of ['school', 'company', 'location'] as const) {
			if (facets[field].trim()) tests.push(facetTest(indexed, field, facets[field]))
		}
		const missing = facets.missing
		if (missing) tests.push(c => !hasField(c, missing))
	}
	const out: ContactListItem[] = []
	for (const {contact, haystack} of indexed) {
		if (!tests.every(test => test(contact))) continue
		if (filter.groupId !== undefined && !contact.group_ids.includes(filter.groupId)) continue
		if (filter.tagId !== undefined && !contact.tag_ids.includes(filter.tagId)) continue
		if (words.every(w => haystack.includes(w))) out.push(contact)
	}
	return out
}

function compareText(a: string, b: string): number {
	// Contacts without the sorted field go last.
	if (!a || !b) return a ? -1 : b ? 1 : 0
	return a.localeCompare(b, undefined, {sensitivity: 'base'})
}

export function sortContacts(contacts: ContactListItem[], sort: ContactSort): ContactListItem[] {
	const byName = (a: ContactListItem, b: ContactListItem) => compareText(a.name, b.name)
	const sorted = [...contacts]
	switch (sort) {
	case 'company': return sorted.sort((a, b) => compareText(a.company, b.company) || byName(a, b))
	case 'location': return sorted.sort((a, b) => compareText(a.location, b.location) || byName(a, b))
	case 'recent': return sorted.sort((a, b) => b.updated.localeCompare(a.updated) || byName(a, b))
	default: return sorted.sort(byName)
	}
}

/** "Consultant · BCG", or whichever of the two there is. */
export function contactSubtitle(c: Pick<ContactListItem, 'title' | 'company' | 'headline'>): string {
	return [c.title, c.company].filter(Boolean).join(' · ') || c.headline
}

/**
 * Shortens text to at most `max` characters (0 or less: no limit), cutting at
 * the last word break when there is one reasonably close, and adding an ellipsis.
 * Returns null when the text already fits.
 */
export function truncateText(text: string, max: number): string | null {
	if (max <= 0 || text.length <= max) return null
	const cut = text.slice(0, max)
	const space = cut.search(/\s\S*$/)
	return (space > max * 0.6 ? cut.slice(0, space) : cut).trimEnd() + '…'
}

/** The contacts a global search offers: people whose name matches come first. */
export function findContacts(indexed: IndexedContact[], query: string, limit: number): ContactListItem[] {
	const q = fold(query)
	if (!q) return []
	const rank = (c: ContactListItem) => {
		const name = fold(c.name)
		return name.startsWith(q) ? 0 : name.includes(q) ? 1 : 2
	}
	return sortContacts(filterContacts(indexed, {query}), 'name')
		.map(c => ({c, rank: rank(c)}))
		.sort((a, b) => a.rank - b.rank)
		.slice(0, limit)
		.map(x => x.c)
}

// ---------- keep in touch ----------

type TouchFields = Pick<ContactListItem, 'last_contacted' | 'keep_in_touch_days' | 'created'>

/** The day the user last was in touch, or null when never set. */
export function lastContacted(c: Pick<ContactListItem, 'last_contacted'>): Date | null {
	return parseDate(c.last_contacted) ? countdownDate(c.last_contacted) : null
}

/**
 * Days until it is time to get in touch again: 0 today, negative when overdue,
 * null when the contact has no rhythm. Without a last time, the clock starts
 * when the contact was added.
 */
export function touchDueIn(c: TouchFields, now = new Date()): number | null {
	if (!c.keep_in_touch_days) return null
	const from = lastContacted(c) ?? parseDate(c.created)
	return from ? dayDiff(addDays(startOfDay(from), c.keep_in_touch_days), now) : null
}

/** Contacts it is time to get in touch with, the longest overdue first. */
export function overdueContacts(contacts: ContactListItem[], now = new Date()): ContactListItem[] {
	return contacts
		.map(c => ({c, due: touchDueIn(c, now)}))
		.filter((x): x is {c: ContactListItem, due: number} => x.due !== null && x.due <= 0)
		.sort((a, b) => a.due - b.due || a.c.name.localeCompare(b.c.name))
		.map(x => x.c)
}

// ---------- birthdays ----------

export interface Birthday {
	contact: ContactListItem
	/** The next time it comes around, today included. */
	date: Date
	days: number
	/** The age they turn, null when the year is unknown. */
	age: number | null
}

/** The next birthday for "YYYY-MM-DD" or "MM-DD"; Feb 29 falls on Feb 28 in other years. */
export function nextBirthday(birthday: string, now = new Date()): Omit<Birthday, 'contact'> | null {
	const m = birthday.match(/^(?:(\d{4})-)?(\d{2})-(\d{2})$/)
	if (!m) return null
	const month = Number(m[2]) - 1
	const today = startOfDay(now)
	const inYear = (y: number) => new Date(y, month, Math.min(Number(m[3]), new Date(y, month + 1, 0).getDate()))
	let date = inYear(today.getFullYear())
	if (date < today) date = inYear(today.getFullYear() + 1)
	const age = m[1] ? date.getFullYear() - Number(m[1]) : null
	return {
		date,
		days: dayDiff(date, today),
		age: age !== null && age > 0 ? age : null,
	}
}

/** Every known birthday, the next one first. */
export function birthdays(contacts: ContactListItem[], now = new Date()): Birthday[] {
	return contacts
		.flatMap(contact => {
			const next = nextBirthday(contact.birthday, now)
			return next ? [{contact, ...next}] : []
		})
		.sort((a, b) => a.days - b.days || a.contact.name.localeCompare(b.contact.name))
}

// ---------- duplicates ----------

/** Identifies a set of contacts, to remember that they are different people. */
export function duplicateKey(contacts: Pick<ContactListItem, 'id'>[]): string {
	return contacts.map(c => c.id).sort((a, b) => a - b).join('-')
}

/** Contacts that share a name, an email or a LinkedIn profile, grouped. */
export function possibleDuplicates(contacts: ContactListItem[], dismissed: string[] = []): ContactListItem[][] {
	// Union by any shared key, so A~B by name and B~C by email become one group.
	const parent = new Map(contacts.map(c => [c.id, c.id]))
	const root = (id: number): number => {
		let r = id
		while (parent.get(r) !== r) r = parent.get(r)!
		parent.set(id, r)
		return r
	}
	const seen = new Map<string, number>()
	for (const c of contacts) {
		const keys = [
			c.name.trim().includes(' ') && `n:${fold(c.name)}`,
			c.email.trim() && `e:${c.email.trim().toLowerCase()}`,
			c.linkedin_url.trim() && `l:${c.linkedin_url.trim().toLowerCase().replace(/\/+$/, '')}`,
		]
		for (const key of keys) {
			if (!key) continue
			const other = seen.get(key)
			if (other === undefined) seen.set(key, c.id)
			else parent.set(root(c.id), root(other))
		}
	}
	const groups = new Map<number, ContactListItem[]>()
	for (const c of contacts) {
		const r = root(c.id)
		groups.set(r, [...(groups.get(r) ?? []), c])
	}
	return [...groups.values()]
		.filter(g => g.length > 1 && !dismissed.includes(duplicateKey(g)))
		.sort((a, b) => a[0].name.localeCompare(b[0].name))
}

/** How much a contact says, to suggest which duplicate to keep. */
export function fullness(c: ContactListItem): number {
	const fields = [
		c.headline,
		c.company,
		c.title,
		c.location,
		c.email,
		c.phone,
		c.linkedin_url,
		c.birthday,
		c.has_photo,
		c.has_experience,
		c.has_education,
		c.notes_count,
	]
	return fields.filter(Boolean).length + c.tag_ids.length + c.group_ids.length
}
