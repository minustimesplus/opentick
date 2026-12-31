// The app and website blocker: talks to the root helper from blocker/, which
// does all blocking and enforces the locks. This side only passes requests on,
// installs the helper and lists the programs that can be blocked.

const {app} = require('electron')
const {execFile} = require('child_process')
const fs = require('fs')
const net = require('net')
const os = require('os')
const path = require('path')

const SOCKET = '/run/opentick-blocker/control.sock'
const OPS = new Set(['status', 'save', 'delete', 'on', 'off', 'request_unlock', 'focus_start', 'focus_stop'])
const REQUEST_TIMEOUT = 10 * 1000
const MAX_RESPONSE = 8 * 1024 * 1024

const helperPath = () => app.isPackaged
	? path.join(process.resourcesPath, 'opentick-blockerd')
	: path.join(__dirname, 'opentick-blockerd')

function request(body) {
	return new Promise(resolve => {
		const socket = net.createConnection(SOCKET)
		const chunks = []
		let size = 0
		const fail = error => {
			socket.destroy()
			resolve({error})
		}
		socket.setTimeout(REQUEST_TIMEOUT, () => fail('unreachable'))
		socket.on('error', () => fail('unreachable'))
		socket.on('connect', () => socket.write(JSON.stringify(body) + '\n'))
		socket.on('data', chunk => {
			chunks.push(chunk)
			size += chunk.length
			if (size > MAX_RESPONSE) fail('unreachable')
		})
		socket.on('end', () => {
			try {
				resolve(JSON.parse(Buffer.concat(chunks).toString('utf8')))
			} catch {
				resolve({error: 'unreachable'})
			}
		})
	})
}

// pkexec runs this file as root, so nobody but root may be able to change it
// or swap it out. That holds for the .deb in /opt, not for an AppImage.
function onlyRootCanWrite(file) {
	try {
		for (let current = fs.realpathSync(file); ; current = path.dirname(current)) {
			const stat = fs.statSync(current)
			if (stat.uid !== 0 || (stat.mode & 0o002) !== 0) return false
			if ((stat.mode & 0o020) !== 0 && stat.gid !== 0) return false
			if (current === path.dirname(current)) return true
		}
	} catch {
		return false
	}
}

function run(file, args) {
	return new Promise(resolve => {
		execFile(file, args, {timeout: 5 * 60 * 1000}, (error, stdout, stderr) => {
			resolve({code: error ? error.code ?? 1 : 0, stdout, stderr})
		})
	})
}

let bundled = null
async function bundledVersion() {
	if (bundled === null) {
		const {code, stdout} = await run(helperPath(), ['version'])
		bundled = code === 0 ? Number(stdout) || 0 : 0
	}
	return bundled
}

async function setup() {
	return {
		installed: fs.existsSync('/usr/lib/opentick-blocker/opentick-blockerd'),
		installable: onlyRootCanWrite(helperPath()),
		version: await bundledVersion(),
	}
}

async function elevate(command) {
	const helper = helperPath()
	if (!onlyRootCanWrite(helper)) return {error: 'needs_deb'}
	const {code, stderr} = await run('/usr/bin/pkexec', [fs.realpathSync(helper), command])
	// 126: the password prompt was dismissed, 127: not authorized.
	if (code === 126 || code === 127) return {error: 'cancelled'}
	if (code !== 0) return {error: 'failed', message: String(stderr).trim().slice(0, 500)}
	return {}
}

// ─── Programs ────────────────────────────────────────────────────────

const INTERPRETER = /^(sh|bash|dash|zsh|env|python[\d.]*|perl|ruby|node|java|gjs|cjs|mono|wine(64)?|electron\d*)$/

// The helper refuses these (protectedNames and protectedFamily in blocker/rules.go).
const NEVER = /^(pkexec|sudo|su|opentick|systemd|polkit|cinnamon|gnome-shell|gnome-session|xdg-|plasma|kwin)/

function applicationDirs() {
	const home = os.homedir()
	const dirs = [
		process.env.XDG_DATA_HOME || path.join(home, '.local/share'),
		path.join(home, '.local/share/flatpak/exports/share'),
		...(process.env.XDG_DATA_DIRS || '').split(':'),
		'/var/lib/flatpak/exports/share',
		'/var/lib/snapd/desktop',
		'/usr/local/share',
		'/usr/share',
	]
	return [...new Set(dirs.filter(dir => path.isAbsolute(dir)).map(dir => path.normalize(dir).replace(/\/$/, '')))]
}

function parseDesktopFile(text) {
	const entry = {}
	let inside = false
	for (const line of text.split('\n')) {
		if (line.startsWith('[')) inside = line.trim() === '[Desktop Entry]'
		else if (inside) {
			const at = line.indexOf('=')
			if (at > 0) entry[line.slice(0, at).trim()] ??= line.slice(at + 1).trim()
		}
	}
	return entry
}

function splitExec(exec) {
	const words = exec.match(/"(?:[^"\\]|\\.)*"|\S+/g) || []
	return words.map(word => word.startsWith('"') ? word.slice(1, -1).replace(/\\(.)/g, '$1') : word)
}

function findProgram(name) {
	const candidates = path.isAbsolute(name)
		? [name]
		: ['/usr/local/bin', '/usr/bin', '/bin', '/usr/games', '/snap/bin', path.join(os.homedir(), '.local/bin')].map(dir => path.join(dir, name))
	return candidates.find(file => {
		try {
			fs.accessSync(file, fs.constants.X_OK)
			return fs.statSync(file).isFile()
		} catch {
			return false
		}
	})
}

function isElf(file) {
	try {
		const fd = fs.openSync(file, 'r')
		try {
			const head = Buffer.alloc(4)
			fs.readSync(fd, head, 0, 4, 0)
			return head.equals(Buffer.from('\x7fELF', 'latin1'))
		} finally {
			fs.closeSync(fd)
		}
	} catch {
		return false
	}
}

// Programs in a folder of their own are blocked as a whole, helpers included.
function ownFolder(file) {
	const match = /^(\/opt\/[^/]+|\/usr\/(?:lib|lib64|share|games)\/[^/]+|\/usr\/local\/(?:lib|share)\/[^/]+)\//.exec(file)
	return match && !/^\/usr\/lib\/(systemd|polkit-1|dbus-1\.0|[^/]+-linux-gnu)$/.test(match[1]) ? match[1] : null
}

// Launchers that download the real program into the home folder.
const HOME_FOLDERS = {
	discord: ['.config/discord'],
	'discord-ptb': ['.config/discordptb'],
	'discord-canary': ['.config/discordcanary'],
	steam: ['.local/share/Steam', '.steam/debian-installation'],
}

function rulesFor(file) {
	const rules = (HOME_FOLDERS[path.basename(file)] || []).map(dir => ({kind: 'dir', value: path.join(os.homedir(), dir)}))
	const add = target => {
		const folder = ownFolder(target)
		const rule = folder ? {kind: 'dir', value: folder} : {kind: 'exe', value: target}
		if (!rules.some(other => other.kind === rule.kind && other.value === rule.value)) rules.push(rule)
	}
	const real = fs.realpathSync(file)
	add(real)
	// Launch scripts end in the program that really runs.
	if (!isElf(real) && fs.statSync(real).size < 64 * 1024) {
		for (const [mentioned] of fs.readFileSync(real, 'utf8').matchAll(/\/(?:opt|usr)\/[\w.+@/-]+/g)) {
			const target = findProgram(mentioned)
			if (!target || INTERPRETER.test(path.basename(target)) || !isElf(target)) continue
			const resolved = fs.realpathSync(target)
			// Tools in the shared folders are used by scripts, not started by them.
			if (ownFolder(resolved)) add(resolved)
		}
	}
	return rules.slice(0, 10)
}

function programOf(entry) {
	if (entry['X-Flatpak']) return [{kind: 'flatpak', value: entry['X-Flatpak'].replace(/;$/, '')}]
	const words = splitExec(entry.Exec || '')
	if (path.basename(words[0] || '') === 'env') words.shift()
	while (words.length && /^\w+=/.test(words[0])) words.shift()
	if (!words.length) return null
	// Web apps are the browser itself: blocking one would block the browser.
	if (words.some(word => /^--app(-id)?=/.test(word))) return null
	const base = path.basename(words[0])
	if (base === 'flatpak') {
		const id = words.slice(2).find(word => !word.startsWith('-'))
		return id ? [{kind: 'flatpak', value: id}] : null
	}
	if (words[0].startsWith('/snap/bin/')) return [{kind: 'dir', value: '/snap/' + base.split('.')[0]}]
	const file = findProgram(INTERPRETER.test(base) ? words.slice(1).find(word => path.isAbsolute(word)) || '' : words[0])
	if (!file || NEVER.test(path.basename(file)) || fs.realpathSync(file).startsWith('/usr/sbin/')) return null
	if (fs.realpathSync(file) === '/usr/bin/snap') return [{kind: 'dir', value: '/snap/' + base.split('.')[0]}]
	return rulesFor(file)
}

const ICON_TYPES = {'.png': 'image/png', '.svg': 'image/svg+xml'}

function iconOf(name) {
	if (!name) return null
	const candidates = path.isAbsolute(name)
		? [name]
		: applicationDirs().flatMap(dir => [
			...['64x64', '48x48', '128x128', 'scalable', '256x256', '512x512', '32x32'].flatMap(size => [
				path.join(dir, 'icons/hicolor', size, 'apps', name + '.png'),
				path.join(dir, 'icons/hicolor', size, 'apps', name + '.svg'),
			]),
			path.join(dir, 'pixmaps', name + '.png'),
			path.join(dir, 'pixmaps', name + '.svg'),
		])
	for (const file of candidates) {
		const type = ICON_TYPES[path.extname(file).toLowerCase()]
		try {
			if (type && fs.statSync(file).size < 256 * 1024) return `data:${type};base64,${fs.readFileSync(file).toString('base64')}`
		} catch {
			// not in this size
		}
	}
	return null
}

function listApps() {
	const seen = new Set()
	const apps = []
	for (const dir of applicationDirs()) {
		let files = []
		try {
			files = fs.readdirSync(path.join(dir, 'applications')).filter(file => file.endsWith('.desktop'))
		} catch {
			continue
		}
		for (const file of files) {
			// The first folder wins, as in the menu.
			if (seen.has(file)) continue
			seen.add(file)
			try {
				const entry = parseDesktopFile(fs.readFileSync(path.join(dir, 'applications', file), 'utf8'))
				if (entry.Type !== 'Application' || entry.NoDisplay === 'true' || entry.Hidden === 'true' || !entry.Name) continue
				const rules = programOf(entry)
				if (!rules?.length || rules.some(rule => rule.value.startsWith('/opt/OpenTick'))) continue
				if (apps.some(other => JSON.stringify(other.rules) === JSON.stringify(rules))) continue
				apps.push({name: entry.Name, rules, icon: iconOf(entry.Icon)})
			} catch {
				// unreadable entry
			}
		}
	}
	return apps.sort((a, b) => a.name.localeCompare(b.name))
}

function register(ipcMain) {
	ipcMain.handle('blocker:setup', () => setup())
	ipcMain.handle('blocker:install', () => elevate('install'))
	ipcMain.handle('blocker:uninstall', () => elevate('uninstall'))
	ipcMain.handle('blocker:apps', () => listApps())
	ipcMain.handle('blocker:request', (_event, body) => {
		if (!body || !OPS.has(body.op)) return {error: 'bad_request'}
		return request(body)
	})
}

module.exports = {register, listApps}
