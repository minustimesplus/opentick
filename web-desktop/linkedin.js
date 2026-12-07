// Reads LinkedIn profiles for the People view, the way the browser extension
// does (browser-extension/), but inside the desktop app: the user signs in to
// LinkedIn once in a window of the app, and profiles are read in a hidden
// window with that session, by the extension's own extract.js.
//
// Results go back to the page, which saves them through
// POST /api/v2/contacts/linkedin/profiles like the extension does. Reads run
// one at a time, only when the user asks for one, and stop at rate limits,
// security checks and the login page: those are never worked around.

const {app, BrowserWindow, session} = require('electron')
const fs = require('fs')
const path = require('path')

const PARTITION = 'persist:linkedin'
const FEED = 'https://www.linkedin.com/feed/'
const LOGIN = 'https://www.linkedin.com/login'
const LOAD_TIMEOUT = 45 * 1000
const READ_TIMEOUT = 90 * 1000
const DOM_TIMEOUT = 15 * 1000
// The reading window stays a little while, so refreshing several people in a
// row doesn't load LinkedIn again for each one.
const IDLE_CLOSE = 2 * 60 * 1000

let extractSource = null
let readerWindow = null
let idleTimer = null
let loginWindow = null
let chain = Promise.resolve()

// Packaged builds carry extract.js as a resource (package.json extraResources);
// a checkout reads it from the extension folder next to web-desktop/.
function extractScript() {
	if (extractSource) return extractSource
	const candidates = [
		path.join(process.resourcesPath || '', 'linkedin-extract.js'),
		path.join(__dirname, '..', 'browser-extension', 'extract.js'),
	]
	for (const file of candidates) {
		try {
			extractSource = fs.readFileSync(file, 'utf8')
			return extractSource
		} catch {
			// Try the next location
		}
	}
	throw new Error('The LinkedIn reader is missing from this build')
}

let sessionReady = false
function linkedinSession() {
	const ses = session.fromPartition(PARTITION)
	if (!sessionReady) {
		// LinkedIn gets the plain Chrome user agent this Electron is built on.
		ses.setUserAgent(app.userAgentFallback.replace(/\s(Electron|opentick|OpenTick)\/\S+/g, ''))
		sessionReady = true
	}
	return ses
}

async function isConnected() {
	const cookies = await linkedinSession().cookies.get({name: 'li_at'})
	return cookies.some(c => c.value && /(^|\.)linkedin\.com$/i.test(c.domain || ''))
}

function vanityFromUrl(url) {
	const m = String(url || '').match(/linkedin\.com\/in\/([^/?#]+)/i)
	if (!m) return null
	try {
		return decodeURIComponent(m[1])
	} catch {
		return m[1]
	}
}

function blockReason(url) {
	let u
	try {
		u = new URL(String(url || ''))
	} catch {
		return null
	}
	if (!/(^|\.)linkedin\.com$/i.test(u.hostname)) return null
	const p = u.pathname.toLowerCase()
	if (/^\/(checkpoint|captcha)(\/|$)/.test(p) || p.includes('/challenge') || p.startsWith('/uas/consumer-captcha')) return 'checkpoint'
	if (/^\/(login|uas\/login|authwall|signup)(\/|$)/.test(p) || p.startsWith('/uas/login')) return 'logged_out'
	return null
}

function withTimeout(promise, ms, what) {
	let timer
	return Promise.race([
		promise,
		new Promise((_, reject) => {
			timer = setTimeout(() => reject(new Error(`${what} timed out`)), ms)
		}),
	]).finally(() => clearTimeout(timer))
}

/** One read at a time: LinkedIn sees a person clicking, not a batch. */
function serialized(fn) {
	const run = chain.then(fn, fn)
	chain = run.catch(() => {})
	return run
}

function closeReader() {
	clearTimeout(idleTimer)
	if (readerWindow && !readerWindow.isDestroyed()) readerWindow.destroy()
	readerWindow = null
}

function getReader() {
	clearTimeout(idleTimer)
	if (readerWindow && !readerWindow.isDestroyed()) return readerWindow
	readerWindow = new BrowserWindow({
		show: false,
		width: 1280,
		height: 900,
		webPreferences: {
			partition: PARTITION,
			contextIsolation: true,
			nodeIntegration: false,
			sandbox: true,
			// Hidden windows are throttled otherwise, which stalls the read.
			backgroundThrottling: false,
		},
	})
	readerWindow.webContents.setAudioMuted(true)
	readerWindow.webContents.setWindowOpenHandler(() => ({action: 'deny'}))
	readerWindow.on('closed', () => {
		readerWindow = null
	})
	return readerWindow
}

async function load(win, url) {
	await withTimeout(win.loadURL(url), LOAD_TIMEOUT, 'Loading LinkedIn').catch(err => {
		// A redirect (e.g. to the login page) aborts the first load; what counts is where it ended up.
		if (!/ERR_ABORTED|\(-3\)/.test(String(err.message))) throw err
	})
	return win.webContents.getURL()
}

function run(win, expression, ms, what) {
	return withTimeout(win.webContents.executeJavaScript(`${extractScript()}\n;${expression}`, true), ms, what)
}

// The same body as core.js profilePayload / domPayload, without "create",
// which the page sets.
function profileBody(url, data) {
	return {
		linkedin_url: url,
		extension_version: `desktop-${app.getVersion()}`,
		method: data.method || '',
		complete: true,
		profile: data.profile || {},
		experiences: data.experiences || [],
		educations: data.educations || [],
	}
}

function domBody(url, experience, education) {
	return {
		linkedin_url: url,
		extension_version: `desktop-${app.getVersion()}`,
		method: 'dom',
		complete: false,
		experience_items: experience || [],
		education_items: education || [],
	}
}

const BLOCK_ERRORS = {
	logged_out: 'Not signed in to LinkedIn',
	checkpoint: 'LinkedIn wants a security check',
	rate_limited: 'LinkedIn is rate limiting this account',
}

async function readProfile(url) {
	const vanity = vanityFromUrl(url)
	if (!vanity) return {ok: false, kind: 'invalid_url', error: 'Not a LinkedIn profile URL (linkedin.com/in/…)'}
	if (!(await isConnected())) return {ok: false, kind: 'logged_out', error: BLOCK_ERRORS.logged_out}
	const profileUrl = `https://www.linkedin.com/in/${vanity}`

	const win = getReader()
	try {
		// The read runs from a LinkedIn page, so its requests carry the session.
		let at = win.webContents.getURL()
		if (!/^https:\/\/www\.linkedin\.com\//.test(at) || blockReason(at)) at = await load(win, FEED)
		let blocked = blockReason(at)
		if (blocked) return {ok: false, kind: blocked, error: BLOCK_ERRORS[blocked]}

		const r = await run(win, `globalThis.OpenTickExtract.readProfile(${JSON.stringify(vanity)})`, READ_TIMEOUT, 'Reading the profile')
		if (r && r.ok) return {ok: true, body: profileBody(profileUrl, r.data)}
		if (!r || r.kind !== 'unreadable') {
			return {ok: false, kind: (r && r.kind) || 'error', error: (r && r.error) || 'No result from LinkedIn'}
		}

		// LinkedIn's API gave nothing usable: read the rendered "Show all" pages.
		const items = {}
		for (const section of ['experience', 'education']) {
			at = await load(win, `${profileUrl}/details/${section}/`)
			blocked = blockReason(at)
			if (blocked) return {ok: false, kind: blocked, error: BLOCK_ERRORS[blocked]}
			items[section] = await run(win, `globalThis.OpenTickExtract.waitForDomItems(${DOM_TIMEOUT})`, DOM_TIMEOUT + 10 * 1000, 'Reading the profile page')
		}
		load(win, FEED).catch(() => {})
		if (!items.experience?.length && !items.education?.length) {
			return {ok: false, kind: 'unreadable', error: r.error || 'Nothing readable on the profile'}
		}
		const body = domBody(profileUrl, items.experience, items.education)
		const title = win.webContents.getTitle().replace(/^\(\d+\+?\)\s*/, '').split('|').map(s => s.trim())
			.find(s => s && !/^(experience|education|linkedin)$/i.test(s))
		if (title) body.profile = {full_name: title}
		return {ok: true, body}
	} catch (err) {
		closeReader()
		return {ok: false, kind: 'error', error: err.message || String(err)}
	} finally {
		clearTimeout(idleTimer)
		idleTimer = setTimeout(closeReader, IDLE_CLOSE)
	}
}

/**
 * Opens LinkedIn's sign in in a window of the app. Resolves with whether the
 * session is signed in once the user reaches LinkedIn behind the login, or
 * closes the window.
 */
function connect(parent) {
	if (loginWindow && !loginWindow.isDestroyed()) {
		loginWindow.focus()
		return new Promise(resolve => loginWindow.once('closed', () => isConnected().then(resolve)))
	}
	return new Promise(resolve => {
		loginWindow = new BrowserWindow({
			width: 520,
			height: 760,
			parent: parent || undefined,
			title: 'Sign in to LinkedIn',
			autoHideMenuBar: true,
			webPreferences: {
				partition: PARTITION,
				contextIsolation: true,
				nodeIntegration: false,
				sandbox: true,
			},
		})
		linkedinSession()
		const win = loginWindow
		// Sign in with Google/Apple opens a popup; it shares this session.
		win.webContents.setWindowOpenHandler(({url}) => /^https:\/\//.test(url)
			? {action: 'allow', overrideBrowserWindowOptions: {parent: win, autoHideMenuBar: true, webPreferences: {partition: PARTITION, sandbox: true}}}
			: {action: 'deny'})
		const check = async () => {
			if (win.isDestroyed()) return
			const url = win.webContents.getURL()
			if (/^https:\/\/www\.linkedin\.com\//.test(url) && !blockReason(url) && await isConnected()) {
				win.close()
			}
		}
		win.webContents.on('did-navigate', check)
		win.webContents.on('did-navigate-in-page', check)
		win.on('closed', () => {
			if (loginWindow === win) loginWindow = null
			isConnected().then(resolve, () => resolve(false))
		})
		win.loadURL(LOGIN).catch(() => {})
	})
}

async function disconnect() {
	closeReader()
	const ses = linkedinSession()
	await ses.clearStorageData()
	await ses.clearCache()
}

function register(ipcMain, getMainWindow) {
	ipcMain.handle('linkedin:status', async () => ({connected: await isConnected()}))
	ipcMain.handle('linkedin:connect', async () => ({connected: await connect(getMainWindow())}))
	ipcMain.handle('linkedin:disconnect', async () => {
		await disconnect()
		return {connected: false}
	})
	ipcMain.handle('linkedin:read', (_event, url) => serialized(() => readProfile(url)))
}

module.exports = {register}
