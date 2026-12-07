import {ref} from 'vue'
import {desktop} from '@/lib/desktop'

// Reading LinkedIn profiles for the People view. LinkedIn only shows full
// profiles to a signed-in member, so the read happens with the user's own
// LinkedIn session, in one of two places:
//   - the desktop app, which has its own LinkedIn sign in (web-desktop/linkedin.js);
//   - the OpenTick browser extension (browser-extension/bridge.js), which
//     answers this page once it is connected to this server.
// Both return the body of POST /contacts/linkedin/profiles; the caller saves it.

/** Why a read failed. The block kinds come from browser-extension/extract.js. */
export type LinkedinFailure =
	| 'no_reader'
	| 'invalid_url'
	| 'logged_out'
	| 'checkpoint'
	| 'rate_limited'
	| 'not_found'
	| 'unreadable'
	| 'extension'
	| 'error'

export type LinkedinReadResult =
	| {ok: true, body: Record<string, unknown>}
	| {ok: false, kind?: LinkedinFailure | null, error?: string}

export type LinkedinReader = 'desktop' | 'extension'

const EXTENSION_TIMEOUT = 3 * 60 * 1000
const PING_TIMEOUT = 400

/** The extension's version when it answers this page, else null. */
export const extensionVersion = ref<string | null>(null)
/** Whether the desktop app is signed in to LinkedIn; null until known or outside the app. */
export const desktopConnected = ref<boolean | null>(null)

let nextId = 0

function ask<T>(type: string, extra: Record<string, unknown>, answer: string, timeout: number): Promise<T | null> {
	const id = `otk-${Date.now().toString(36)}-${nextId++}`
	return new Promise(resolve => {
		const timer = setTimeout(() => done(null), timeout)
		function done(value: T | null) {
			clearTimeout(timer)
			window.removeEventListener('message', onMessage)
			resolve(value)
		}
		function onMessage(event: MessageEvent) {
			if (event.source !== window || event.origin !== location.origin) return
			const msg = event.data
			if (msg && msg.source === 'opentick-extension' && msg.id === id && msg.type === answer) done(msg as T)
		}
		window.addEventListener('message', onMessage)
		window.postMessage({source: 'opentick-web', type, id, ...extra}, location.origin)
	})
}

/** Looks for the extension; cheap, so it runs before each read. */
export async function detectExtension(): Promise<string | null> {
	const marked = document.documentElement.dataset.opentickLinkedin
	const pong = await ask<{version: string}>('linkedin-ping', {}, 'linkedin-pong', PING_TIMEOUT)
	extensionVersion.value = pong?.version ?? (marked || null)
	return extensionVersion.value
}

export async function refreshDesktopStatus(): Promise<boolean | null> {
	if (!desktop?.linkedin) return null
	desktopConnected.value = (await desktop.linkedin.status()).connected
	return desktopConnected.value
}

/** Opens LinkedIn's sign in in the desktop app. */
export async function connectDesktop(): Promise<boolean> {
	if (!desktop?.linkedin) return false
	desktopConnected.value = (await desktop.linkedin.connect()).connected
	return desktopConnected.value
}

export async function disconnectDesktop(): Promise<void> {
	if (!desktop?.linkedin) return
	desktopConnected.value = (await desktop.linkedin.disconnect()).connected
}

/** Where reads would go right now: the desktop app first, then the extension. */
export async function availableReader(): Promise<LinkedinReader | null> {
	if (desktop?.linkedin) return 'desktop'
	return (await detectExtension()) ? 'extension' : null
}

/**
 * Reads the profile behind a LinkedIn URL. In the desktop app a missing
 * LinkedIn sign in opens it first, then reads.
 */
export async function readLinkedinProfile(url: string): Promise<LinkedinReadResult> {
	if (desktop?.linkedin) {
		let r = await desktop.linkedin.read(url)
		if (!r.ok && r.kind === 'logged_out' && await connectDesktop()) r = await desktop.linkedin.read(url)
		if (!r.ok && r.kind === 'logged_out') desktopConnected.value = false
		return r
	}
	if (!await detectExtension()) return {ok: false, kind: 'no_reader'}
	const answer = await ask<{result: LinkedinReadResult}>('linkedin-read', {url}, 'linkedin-result', EXTENSION_TIMEOUT)
	return answer?.result ?? {ok: false, kind: 'extension', error: 'The extension did not answer'}
}

export function isLinkedinProfileUrl(text: string): boolean {
	return /linkedin\.com\/in\/[^/?#\s]+/i.test(text)
}

/**
 * A stand-in name from a profile URL until the profile is read:
 * linkedin.com/in/jane-doe-4b2a1c → "Jane Doe". Empty when the slug has no
 * readable name in it.
 */
export function nameFromLinkedinUrl(url: string): string {
	const m = url.match(/linkedin\.com\/in\/([^/?#\s]+)/i)
	if (!m) return ''
	let slug = m[1]
	try {
		slug = decodeURIComponent(slug)
	} catch {
		// Keep it as it is
	}
	const words = slug.split(/[-_]+/).filter(Boolean)
	// LinkedIn appends an id with digits to taken names; it isn't part of the name.
	while (words.length > 1 && /\d/.test(words[words.length - 1])) words.pop()
	if (words.some(w => /\d/.test(w))) return ''
	return words.map(w => w.charAt(0).toLocaleUpperCase() + w.slice(1)).join(' ')
}
