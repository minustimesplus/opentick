import {ref} from 'vue'
import type {LinkedinReadResult} from '@/lib/linkedin'

export type DesktopUpdateCheck =
	| {status: 'latest' | 'downloading' | 'ready', version: string}
	| {status: 'unsupported'}
	| {status: 'error', message: string}

export type GeminiError = 'noKey' | 'badKey' | 'quota' | 'blocked' | 'network' | 'timeout' | 'failed'
export interface GeminiMessage {
	role: 'user' | 'model'
	text: string
}
export interface GeminiModels {
	models?: {id: string, name: string}[]
	error?: GeminiError
	message?: string
}

export interface BlockRule {
	kind: 'exe' | 'dir' | 'flatpak'
	value: string
}

export interface BlockedApp {
	name: string
	rules: BlockRule[]
}

export interface BlockLocks {
	timer: boolean
	restart: boolean
	delay_minutes: number
	random_text: number
	has_password: boolean
}

export interface BlockList {
	id: string
	name: string
	sites: string[]
	apps: BlockedApp[]
	/** Turned on by the focus timer. */
	focus: boolean
	locks: BlockLocks
	active: {
		source: 'manual' | 'focus'
		started: string
		until: string | null
		/** When a requested unlock can be used. */
		unlock_ready: string | null
		/** The computer was restarted since the block was turned on. */
		restarted: boolean
		challenge?: string
		/** Too many wrong passwords: no more tries before this. */
		retry_at: string | null
	} | null
}

export interface BlockerStatus {
	version: number
	now: string
	lists: BlockList[]
	events: {seq: number, time: string, kind: 'closing' | 'closed' | 'denied', app: string}[]
	guarded: boolean
}

export type BlockListInput = Omit<BlockList, 'active' | 'locks'> & {locks: BlockLocks & {password: string}}

export type BlockerRequest =
	| {op: 'status' | 'focus_stop'}
	| {op: 'save', list: BlockListInput}
	| {op: 'delete' | 'request_unlock', id: string}
	| {op: 'on', id: string, minutes: number}
	| {op: 'off', id: string, password: string, text: string}
	| {op: 'focus_start', until: string}

// Bridge exposed by the Electron preload script (web-desktop/preload.js).
// Undefined when the app runs in a regular browser.
interface DesktopBridge {
	getServerUrl(): Promise<string>
	setServerUrl(url: string): Promise<string>
	/**
	 * Signs in through the system browser (OAuth with a loopback redirect) and
	 * resolves with an access token. error is 'cancelled' when the user backed
	 * out. Missing in builds before browser sign in.
	 */
	signInWithBrowser?(): Promise<{token?: string, error?: string}>
	cancelBrowserSignIn?(): void
	onUpdateReady(callback: (version: string) => void): void
	installUpdate(): Promise<void>
	/** Manual update check (Settings → About). Missing in older builds. */
	checkForUpdates?(): Promise<DesktopUpdateCheck>
	/**
	 * Recolors the window background to the frame color (#rrggbb). Builds before
	 * color series only understand 'dark' and 'light' and ignore anything else.
	 * Missing in builds before frameless windows.
	 */
	setTheme?(theme: string): void
	// Window controls drawn by the page (WindowControls.vue). Missing in older builds.
	getWindowInfo?(): Promise<{platform: string, maximized: boolean}>
	onMaximizedChange?(callback: (maximized: boolean) => void): void
	minimizeWindow?(): void
	toggleMaximizeWindow?(): void
	closeWindow?(): void
	/** Raises and focuses the window, e.g. when a notification is clicked. Missing in older builds. */
	focusWindow?(): void
	/** Moves the focus timer's mini window with the cursor: 'start', then 'move' per pointer move, then 'end'. Missing in older builds. */
	dragFocusMini?(phase: 'start' | 'move' | 'end'): void
	/** Sets the mini window's opacity (0.1..1); Linux ignores it. Missing in older builds. */
	setFocusMiniOpacity?(opacity: number): void
	/**
	 * Reads LinkedIn profiles with the app's own LinkedIn sign in
	 * (web-desktop/linkedin.js). Missing in older builds.
	 */
	linkedin?: {
		status(): Promise<{connected: boolean}>
		/** Opens LinkedIn's sign in in a window; resolves when it is closed. */
		connect(): Promise<{connected: boolean}>
		disconnect(): Promise<{connected: boolean}>
		read(url: string): Promise<LinkedinReadResult>
	}
	/**
	 * The Gemini API with the user's own key (web-desktop/gemini.js). The key
	 * can be set but never read back. Missing in older builds.
	 */
	gemini?: {
		/** `persistent` is false when the system has no keychain: the key is then forgotten on quit. */
		status(): Promise<{hasKey: boolean, persistent: boolean}>
		/** Checks the key with Google, saves it and returns the models it can use. */
		setKey(key: string): Promise<GeminiModels>
		clearKey(): Promise<{hasKey: boolean, persistent: boolean}>
		models(): Promise<GeminiModels>
		/** One answer as JSON text that follows `schema`. */
		generate(request: {model: string, system: string, messages: GeminiMessage[], schema: object}): Promise<{text?: string, error?: GeminiError, message?: string}>
	}
	/**
	 * The app and website blocker (web-desktop/blocker.js). Its root helper
	 * keeps the lists and enforces the locks. Linux only; missing in older builds.
	 */
	blocker?: {
		/** `version` is the helper that comes with this app, `installable` whether the app can install it. */
		setup(): Promise<{installed: boolean, installable: boolean, version: number}>
		install(): Promise<{error?: 'needs_deb' | 'cancelled' | 'failed', message?: string}>
		uninstall(): Promise<{error?: 'needs_deb' | 'cancelled' | 'failed', message?: string}>
		apps(): Promise<(BlockedApp & {icon: string | null})[]>
		request(body: BlockerRequest): Promise<{error?: string, id?: string, status?: BlockerStatus}>
	}
	/**
	 * Files for the offline copy of the account (src/api/offline), kept in the
	 * app's user data folder. Missing in builds before offline mode.
	 */
	offlineStore?: {
		read(name: string): Promise<string | null>
		write(name: string, text: string): Promise<void>
		/** Blocks until written; for saving while the page unloads. */
		writeSync(name: string, text: string): void
		clear(): Promise<void>
	}
}

declare global {
	interface Window {
		ttDesktop?: DesktopBridge
	}
}

export const desktop = window.ttDesktop

// Lets styles reserve room for the window controls drawn over the page.
if (desktop) document.documentElement.classList.add('desktop')

/** Whether the page draws its own minimize/maximize/close buttons (not on macOS). */
export const ownWindowControls = ref(false)
export const windowMaximized = ref(false)

desktop?.getWindowInfo?.().then(info => {
	ownWindowControls.value = info.platform !== 'darwin'
	windowMaximized.value = info.maximized
})
desktop?.onMaximizedChange?.(maximized => {
	windowMaximized.value = maximized
})

/** Version of a downloaded update waiting to be installed, if any. */
export const updateReady = ref<string | null>(null)
export const installingUpdate = ref(false)

desktop?.onUpdateReady(version => {
	updateReady.value = version
})

export async function installUpdate() {
	if (!desktop || installingUpdate.value) return
	installingUpdate.value = true
	try {
		await desktop.installUpdate()
	} finally {
		// Only reached when the install was cancelled (e.g. password prompt dismissed).
		installingUpdate.value = false
	}
}
