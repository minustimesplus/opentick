const {contextBridge, ipcRenderer} = require('electron')

// Consumed by web/src/lib/desktop.ts.
contextBridge.exposeInMainWorld('ttDesktop', {
	getServerUrl: () => ipcRenderer.invoke('server:get'),
	setServerUrl: url => ipcRenderer.invoke('server:set', url),
	onUpdateReady: callback => {
		ipcRenderer.removeAllListeners('update:ready')
		ipcRenderer.on('update:ready', (_event, version) => callback(version))
	},
	signInWithBrowser: () => ipcRenderer.invoke('auth:browser-sign-in'),
	cancelBrowserSignIn: () => ipcRenderer.send('auth:cancel-browser-sign-in'),
	installUpdate: () => ipcRenderer.invoke('update:install'),
	checkForUpdates: () => ipcRenderer.invoke('update:check'),
	setTheme: theme => ipcRenderer.send('theme:set', theme),
	getWindowInfo: () => ipcRenderer.invoke('window:info'),
	onMaximizedChange: callback => {
		ipcRenderer.removeAllListeners('window:maximized')
		ipcRenderer.on('window:maximized', (_event, maximized) => callback(maximized))
	},
	minimizeWindow: () => ipcRenderer.send('window:minimize'),
	toggleMaximizeWindow: () => ipcRenderer.send('window:toggle-maximize'),
	closeWindow: () => ipcRenderer.send('window:close'),
	focusWindow: () => ipcRenderer.send('window:focus'),
	// The focus timer's mini window (web/src/lib/focusPopout.ts).
	dragFocusMini: phase => ipcRenderer.send('focus-mini:drag', phase),
	setFocusMiniOpacity: opacity => ipcRenderer.send('focus-mini:opacity', opacity),
	// Reads LinkedIn profiles with the app's own LinkedIn sign in (linkedin.js).
	linkedin: {
		status: () => ipcRenderer.invoke('linkedin:status'),
		connect: () => ipcRenderer.invoke('linkedin:connect'),
		disconnect: () => ipcRenderer.invoke('linkedin:disconnect'),
		read: url => ipcRenderer.invoke('linkedin:read', url),
	},
	// Gemini with the user's own API key, which stays in the main process (gemini.js).
	gemini: {
		status: () => ipcRenderer.invoke('gemini:status'),
		setKey: key => ipcRenderer.invoke('gemini:set-key', key),
		clearKey: () => ipcRenderer.invoke('gemini:clear-key'),
		models: () => ipcRenderer.invoke('gemini:models'),
		generate: request => ipcRenderer.invoke('gemini:generate', request),
	},
	// The app and website blocker (blocker.js), Linux only.
	...(process.platform === 'linux' ? {
		blocker: {
			setup: () => ipcRenderer.invoke('blocker:setup'),
			install: () => ipcRenderer.invoke('blocker:install'),
			uninstall: () => ipcRenderer.invoke('blocker:uninstall'),
			apps: () => ipcRenderer.invoke('blocker:apps'),
			request: body => ipcRenderer.invoke('blocker:request', body),
		},
	} : {}),
	// Files for the offline copy of the account (web/src/api/offline).
	offlineStore: {
		read: name => ipcRenderer.invoke('offline:read', name),
		write: (name, text) => ipcRenderer.invoke('offline:write', name, text),
		writeSync: (name, text) => ipcRenderer.sendSync('offline:write-sync', name, text),
		clear: () => ipcRenderer.invoke('offline:clear'),
	},
})
