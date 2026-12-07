import {describe, expect, it} from 'vitest'
import {isLinkedinProfileUrl, nameFromLinkedinUrl} from './linkedin'

describe('nameFromLinkedinUrl', () => {
	it('drops the id LinkedIn appends', () => {
		expect(nameFromLinkedinUrl('https://www.linkedin.com/in/jane-doe-4b2a1c/')).toBe('Jane Doe')
		expect(nameFromLinkedinUrl('linkedin.com/in/max-mustermann-123456789?trk=x')).toBe('Max Mustermann')
	})

	it('keeps plain slugs and accents', () => {
		expect(nameFromLinkedinUrl('https://www.linkedin.com/in/jean-fran%C3%A7ois-dupont')).toBe('Jean François Dupont')
		expect(nameFromLinkedinUrl('https://linkedin.com/in/jdoe')).toBe('Jdoe')
	})

	it('gives up on slugs without a name', () => {
		expect(nameFromLinkedinUrl('https://www.linkedin.com/in/ACoAAB12345')).toBe('')
		expect(nameFromLinkedinUrl('https://example.com/jane')).toBe('')
	})
})

describe('isLinkedinProfileUrl', () => {
	it('matches profile URLs only', () => {
		expect(isLinkedinProfileUrl('https://www.linkedin.com/in/jane-doe')).toBe(true)
		expect(isLinkedinProfileUrl('www.linkedin.com/in/jane-doe/')).toBe(true)
		expect(isLinkedinProfileUrl('https://www.linkedin.com/company/acme')).toBe(false)
		expect(isLinkedinProfileUrl('Jane Doe')).toBe(false)
	})
})
