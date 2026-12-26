import {describe, expect, it} from 'vitest'
import {renderMarkdown} from './markdown'
import {embeddedAttachmentIds} from './attachmentImages'

describe('renderMarkdown images', () => {
	it('renders attachment images without a src, for the editor to resolve', () => {
		expect(renderMarkdown('![image.png](attachment:12)')).toBe('<p><img class="md-img" data-attachment="12" alt="image.png"></p>')
	})

	it('renders http images and keeps emphasis out of the attributes', () => {
		expect(renderMarkdown('![my_shot_1](https://x.test/a_b_c.png)')).toBe('<p><img class="md-img" src="https://x.test/a_b_c.png" alt="my_shot_1"></p>')
	})

	it('does not load images from other schemes', () => {
		expect(renderMarkdown('![x](javascript:alert(1))')).not.toContain('<img')
	})

	it('shows an upload placeholder', () => {
		expect(renderMarkdown('![Uploading a.png…](uploading:1-1)')).toBe('<p><span class="md-img-uploading">Uploading a.png…</span></p>')
	})

	it('still renders links', () => {
		expect(renderMarkdown('[a](https://x.test)')).toContain('<a href="https://x.test"')
	})
})

describe('renderMarkdown links', () => {
	const render = (src: string) => {
		const el = document.createElement('div')
		el.innerHTML = renderMarkdown(src)
		return el
	}

	it.each([
		'[a](https://x/(https://y/onmouseover=alert(1)//)',
		'[a](https://x/(https://y/onmouseover=window.pwned=1//)',
		'[a](https://a![onclick=alert(1)](https://b))',
		'[a](https://x/`onclick=alert(1)`)',
		'![a](https://x/(https://y/onerror=alert(1)//)',
		'![`x`](https://x/a.png)',
		'https://x/"onclick=alert(1)',
		'[a](https://x/"onclick=alert(1))',
		'[a](https://x/\u00000\u0000onclick=alert(1))',
		'`"onclick=alert(1) x="` [a](https://x/\u00000\u0000)',
	])('never turns text into attributes: %s', src => {
		const allowed = ['href', 'target', 'rel', 'class', 'src', 'alt']
		for (const el of render(src).querySelectorAll('*')) {
			expect(el.getAttributeNames().filter(name => !allowed.includes(name))).toEqual([])
		}
	})

	it('does not link other schemes', () => {
		expect(render('[a](javascript:alert)').querySelector('a')).toBeNull()
	})

	it('keeps formatting in the link text and out of the address', () => {
		const a = render('[**b** `c`](https://x.test/a_b_c)').querySelector('a')!
		expect(a.getAttribute('href')).toBe('https://x.test/a_b_c')
		expect(a.innerHTML).toBe('<strong>b</strong> <code>c</code>')
	})

	it('links bare addresses, also with underscores', () => {
		const a = render('see (https://x.test/_a_?b=1&c=2)').querySelector('a')!
		expect(a.getAttribute('href')).toBe('https://x.test/_a_?b=1&c=2')
		expect(a.textContent).toBe('https://x.test/_a_?b=1&c=2')
	})
})

describe('embeddedAttachmentIds', () => {
	it('collects attachment image ids', () => {
		expect([...embeddedAttachmentIds('a ![x](attachment:3)\n![](attachment:7) [l](attachment:9)')]).toEqual([3, 7])
	})
})
