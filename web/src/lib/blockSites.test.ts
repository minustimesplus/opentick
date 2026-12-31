import {describe, expect, it} from 'vitest'
import {parseSites, siteOf} from './blockSites'

describe('siteOf', () => {
	it.each([
		['reddit.com', 'reddit.com'],
		['https://www.YouTube.com/watch?v=1', 'youtube.com'],
		['old.reddit.com/r/all', 'old.reddit.com'],
		['bücher.example', 'xn--bcher-kva.example'],
	])('reads %s', (input, site) => {
		expect(siteOf(input)).toBe(site)
	})

	it.each(['', 'reddit', 'localhost', '192.168.1.1', '[::1]', 'two words.com', 'javascript:alert(1)'])('refuses "%s"', input => {
		expect(siteOf(input)).toBeNull()
	})
})

describe('parseSites', () => {
	it('drops duplicates and blank lines', () => {
		expect(parseSites('reddit.com\n\nwww.reddit.com, x.com\n')).toEqual({
			sites: ['reddit.com', 'x.com'],
			bad: null,
		})
	})

	it('names the first unreadable line', () => {
		expect(parseSites('reddit.com\nnope').bad).toBe('nope')
	})
})
