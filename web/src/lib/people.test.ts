import {describe, expect, it} from 'vitest'
import type {ContactListItem} from '@/api/types'
import {
	birthdays, contactSubtitle, duplicateKey, facetValues, filterContacts, findContacts, fold, indexContacts, initials,
	nameColor, nextBirthday, noFacets, overdueContacts, possibleDuplicates, sortContacts, touchDueIn, truncateText,
} from './people'

function contact(patch: Partial<ContactListItem>): ContactListItem {
	return {
		id: 1,
		name: '',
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

const ada = contact({id: 1, name: 'Ada Lovelace', company: 'Analytical Engines', location: 'London', group_ids: [1]})
const grace = contact({id: 2, name: 'Grace Hopper', company: 'US Navy', schools: ['Yale University'], tag_ids: [7], updated: '2026-11-01T08:00:00Z'})
const jean = contact({id: 3, name: 'Jean Dupont', headline: 'Étudiant à SciencesPo', search_text: 'Master Affaires européennes'})

describe('fold', () => {
	it('ignores case, accents, spaces and punctuation', () => {
		expect(fold('Sciences Po')).toBe('sciencespo')
		expect(fold('sciences-po')).toBe('sciencespo')
		expect(fold('Étudiant à SciencesPo')).toBe('etudiantasciencespo')
		expect(fold('Straße')).toBe('strasse')
		expect(fold('Łódź')).toBe('lodz')
	})
})

describe('initials', () => {
	it('takes the first and last name', () => {
		expect(initials('Ada Lovelace')).toBe('AL')
		expect(initials('Jean de la Fontaine')).toBe('JF')
		expect(initials('Cher')).toBe('CH')
		expect(initials('  ')).toBe('?')
	})
})

describe('nameColor', () => {
	it('prefers a given color and is stable otherwise', () => {
		expect(nameColor('Pioneers', '4772fa')).toBe('#4772fa')
		expect(nameColor('Pioneers', '#4772fa')).toBe('#4772fa')
		expect(nameColor('Pioneers')).toBe(nameColor('Pioneers'))
		expect(nameColor('Pioneers')).toMatch(/^#[0-9A-F]{6}$/)
	})
})

describe('filterContacts', () => {
	const indexed = indexContacts([ada, grace, jean], new Map([[7, 'friends']]), new Map([[1, 'Pioneers']]))
	const ids = (query: string, rest = {}) => filterContacts(indexed, {query, ...rest}).map(c => c.id)

	it('needs every word, anywhere on the contact', () => {
		expect(ids('')).toEqual([1, 2, 3])
		expect(ids('ada engines')).toEqual([1])
		expect(ids('ada navy')).toEqual([])
	})

	it('finds schools, tags, groups and history whatever the spelling', () => {
		expect(ids('yale')).toEqual([2])
		expect(ids('FRIENDS')).toEqual([2])
		expect(ids('pioneers')).toEqual([1])
		expect(ids('sciences po')).toEqual([3])
		expect(ids('europeennes')).toEqual([3])
	})

	it('narrows to a group or tag', () => {
		expect(ids('', {groupId: 1})).toEqual([1])
		expect(ids('', {tagId: 7})).toEqual([2])
		expect(ids('grace', {groupId: 1})).toEqual([])
	})
})

describe('sortContacts', () => {
	it('sorts by name, and puts contacts without the field last', () => {
		expect(sortContacts([jean, grace, ada], 'name').map(c => c.id)).toEqual([1, 2, 3])
		expect(sortContacts([jean, grace, ada], 'company').map(c => c.id)).toEqual([1, 2, 3])
		expect(sortContacts([jean, grace, ada], 'location').map(c => c.id)).toEqual([1, 2, 3])
		expect(sortContacts([jean, ada, grace], 'recent').map(c => c.id)).toEqual([2, 1, 3])
	})
})

describe('contactSubtitle', () => {
	it('falls back to the headline', () => {
		expect(contactSubtitle({title: 'Consultant', company: 'BCG', headline: 'x'})).toBe('Consultant · BCG')
		expect(contactSubtitle({title: '', company: 'BCG', headline: 'x'})).toBe('BCG')
		expect(contactSubtitle({title: '', company: '', headline: 'Student'})).toBe('Student')
	})
})

describe('truncateText', () => {
	it('leaves text that fits, and any text without a limit', () => {
		expect(truncateText('short', 10)).toBeNull()
		expect(truncateText('exactly10!', 10)).toBeNull()
		expect(truncateText('a long text', 0)).toBeNull()
	})

	it('cuts at a word break with an ellipsis', () => {
		expect(truncateText('The quick brown fox jumps', 18)).toBe('The quick brown…')
	})

	it('cuts mid-word when no break is close', () => {
		expect(truncateText('Supercalifragilistic expialidocious', 10)).toBe('Supercalif…')
	})
})

describe('facets', () => {
	const bcg = contact({id: 1, name: 'A', company: 'BCG', schools: ['Yale University', 'Yale University'], email: 'a@b.c'})
	const bcgX = contact({id: 2, name: 'B', company: 'BCG X', location: 'Paris, France'})
	const other = contact({id: 3, name: 'C', company: 'BCG', has_photo: true})
	const indexed = indexContacts([bcg, bcgX, other], new Map(), new Map())
	const ids = (facets: object) => filterContacts(indexed, {query: '', facets: {...noFacets(), ...facets}}).map(c => c.id)

	it('takes a picked value exactly and typed text as a part', () => {
		expect(ids({company: 'BCG'})).toEqual([1, 3])
		expect(ids({company: 'bcg'})).toEqual([1, 2, 3])
		expect(ids({location: 'paris'})).toEqual([2])
		expect(ids({school: 'yale'})).toEqual([1])
	})

	it('combines, and finds what is missing', () => {
		expect(ids({missing: 'photo'})).toEqual([1, 2])
		expect(ids({missing: 'email', company: 'BCG'})).toEqual([3])
		expect(ids({})).toEqual([1, 2, 3])
	})

	it('lists values by how common they are', () => {
		expect(facetValues([bcgX, bcg, other], 'company')).toEqual(['BCG', 'BCG X'])
		expect(facetValues([bcg], 'school')).toEqual(['Yale University'])
	})
})

describe('findContacts', () => {
	it('puts name matches first and respects the limit', () => {
		const list = [
			contact({id: 1, name: 'Zoe', company: 'Anna Ltd'}),
			contact({id: 2, name: 'Joanna Doe'}),
			contact({id: 3, name: 'Anna Smith'}),
		]
		const indexed = indexContacts(list, new Map(), new Map())
		expect(findContacts(indexed, 'anna', 5).map(c => c.id)).toEqual([3, 2, 1])
		expect(findContacts(indexed, 'anna', 1).map(c => c.id)).toEqual([3])
		expect(findContacts(indexed, ' ', 5)).toEqual([])
	})
})

describe('keep in touch', () => {
	const now = new Date(2026, 11, 26, 15)
	const at = (last_contacted: string, keep_in_touch_days: number) => contact({last_contacted, keep_in_touch_days})

	it('counts from the last contact, else from when they were added', () => {
		expect(touchDueIn(at('2026-12-20T00:00:00Z', 7), now)).toBe(1)
		expect(touchDueIn(at('2026-12-19T00:00:00Z', 7), now)).toBe(0)
		expect(touchDueIn(at('2026-12-01T00:00:00Z', 7), now)).toBe(-18)
		expect(touchDueIn(contact({keep_in_touch_days: 90, created: '2026-12-26T12:00:00Z'}), now)).toBe(90)
		expect(touchDueIn(at('2020-01-01T00:00:00Z', 0), now)).toBeNull()
	})

	it('lists who is due, the longest overdue first', () => {
		const list = [
			{...at('2026-12-19T00:00:00Z', 7), id: 1},
			{...at('2026-12-01T00:00:00Z', 7), id: 2},
			{...at('2026-12-25T00:00:00Z', 7), id: 3},
			{...at('2020-01-01T00:00:00Z', 0), id: 4},
		]
		expect(overdueContacts(list, now).map(c => c.id)).toEqual([2, 1])
	})
})

describe('birthdays', () => {
	const now = new Date(2026, 11, 26, 15)

	it('finds the next one, with the age when the year is known', () => {
		expect(nextBirthday('1990-12-26', now)).toMatchObject({days: 0, age: 36})
		expect(nextBirthday('1990-12-25', now)).toMatchObject({days: 364, age: 37})
		expect(nextBirthday('01-02', now)).toMatchObject({days: 7, age: null})
		expect(nextBirthday('02-29', now)!.date).toEqual(new Date(2027, 1, 28))
		expect(nextBirthday('', now)).toBeNull()
		expect(nextBirthday('soon', now)).toBeNull()
	})

	it('sorts the soonest first and skips unknown ones', () => {
		const list = [
			contact({id: 1, birthday: '1990-12-25'}),
			contact({id: 2, birthday: ''}),
			contact({id: 3, birthday: '12-31'}),
		]
		expect(birthdays(list, now).map(b => b.contact.id)).toEqual([3, 1])
	})
})

describe('possibleDuplicates', () => {
	const list = [
		contact({id: 1, name: 'Anna Smith'}),
		contact({id: 2, name: 'anna  smíth', email: 'anna@x.org'}),
		contact({id: 3, name: 'A. S.', email: 'Anna@x.org'}),
		contact({id: 4, name: 'Bob'}),
		contact({id: 5, name: 'Bob'}),
		contact({id: 6, name: 'Cy Lee', linkedin_url: 'https://www.linkedin.com/in/cy'}),
	]

	it('groups shared names, emails and profiles, but not lone first names', () => {
		expect(possibleDuplicates(list).map(g => g.map(c => c.id))).toEqual([[1, 2, 3]])
	})

	it('leaves out what the user said is not one', () => {
		expect(possibleDuplicates(list, [duplicateKey([list[2], list[0], list[1]])])).toEqual([])
	})
})
