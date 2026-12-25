// Talks to the Gemini API for "Plan my day" and the chat (web/src/lib/ai).
//
// The user's API key never reaches the page: it is encrypted with the system's
// keychain (safeStorage), and requests are made from here. Without a keychain
// the key is only kept in memory, until the app quits.

const {app, safeStorage} = require('electron')
const fs = require('fs')
const path = require('path')

const API = 'https://generativelanguage.googleapis.com/v1beta/'
const TIMEOUT = 90 * 1000
const MODEL = /^[a-z0-9][a-z0-9.-]*$/

const keyPath = () => path.join(app.getPath('userData'), 'gemini.key')

let memoryKey = ''

/** Linux without a keyring "encrypts" with a fixed password, which protects nothing. */
function canPersist() {
	return safeStorage.isEncryptionAvailable()
		&& (process.platform !== 'linux' || safeStorage.getSelectedStorageBackend() !== 'basic_text')
}

function readKey() {
	if (memoryKey || !canPersist()) return memoryKey
	try {
		memoryKey = safeStorage.decryptString(fs.readFileSync(keyPath()))
	} catch {
		// No key saved, or saved under another keychain.
	}
	return memoryKey
}

function status() {
	return {hasKey: !!readKey(), persistent: canPersist()}
}

function clearKey() {
	memoryKey = ''
	fs.rmSync(keyPath(), {force: true})
	return status()
}

async function request(url, key, body) {
	let res
	try {
		res = await fetch(API + url, {
			method: body ? 'POST' : 'GET',
			headers: {'x-goog-api-key': key, ...(body ? {'Content-Type': 'application/json'} : {})},
			body: body && JSON.stringify(body),
			signal: AbortSignal.timeout(TIMEOUT),
		})
	} catch (e) {
		return {error: e.name === 'TimeoutError' ? 'timeout' : 'network'}
	}
	const data = await res.json().catch(() => null)
	if (res.ok && data) return {data}
	const reasons = (data?.error?.details ?? []).map(d => d.reason)
	const message = data?.error?.message || `HTTP ${res.status}`
	if (reasons.includes('API_KEY_INVALID') || res.status === 401 || res.status === 403) return {error: 'badKey', message}
	if (res.status === 429) return {error: 'quota', message}
	return {error: 'failed', message}
}

async function listModels(key) {
	const models = []
	let page = ''
	do {
		const {data, error, message} = await request(`models?pageSize=1000${page && `&pageToken=${encodeURIComponent(page)}`}`, key)
		if (error) return {error, message}
		for (const m of data.models ?? []) {
			const id = String(m.name).replace(/^models\//, '')
			if (MODEL.test(id) && m.supportedGenerationMethods?.includes('generateContent')) models.push({id, name: m.displayName || id})
		}
		page = data.nextPageToken || ''
	} while (page)
	return {models}
}

/** Saves a key once Google accepted it. */
async function setKey(input) {
	const key = String(input ?? '').trim()
	if (!key || /[^\x21-\x7e]/.test(key)) return {error: 'badKey'}
	const res = await listModels(key)
	if (res.error) return res
	if (canPersist()) fs.writeFileSync(keyPath(), safeStorage.encryptString(key), {mode: 0o600})
	memoryKey = key
	return res
}

/** Asks for one JSON answer that follows `schema`. */
async function generate({model, system, messages, schema}) {
	const key = readKey()
	if (!key) return {error: 'noKey'}
	if (!MODEL.test(model)) return {error: 'failed', message: 'Unknown model'}
	const {data, error, message} = await request(`models/${model}:generateContent`, key, {
		store: false,
		systemInstruction: {parts: [{text: system}]},
		contents: messages.map(m => ({role: m.role, parts: [{text: m.text}]})),
		generationConfig: {responseMimeType: 'application/json', responseJsonSchema: schema},
	})
	if (error) return {error, message}
	const candidate = data.candidates?.[0]
	const text = (candidate?.content?.parts ?? []).filter(p => !p.thought).map(p => p.text ?? '').join('')
	if (candidate?.finishReason === 'STOP' && text) return {text}
	if (data.promptFeedback?.blockReason || candidate?.finishReason !== 'MAX_TOKENS') return {error: 'blocked'}
	return {error: 'failed', message: 'The answer was cut off'}
}

function register(ipcMain) {
	ipcMain.handle('gemini:status', () => status())
	ipcMain.handle('gemini:set-key', (_event, key) => setKey(key))
	ipcMain.handle('gemini:clear-key', () => clearKey())
	ipcMain.handle('gemini:models', () => {
		const key = readKey()
		return key ? listModels(key) : {error: 'noKey'}
	})
	ipcMain.handle('gemini:generate', (_event, input) => generate(input))
}

module.exports = {register}
