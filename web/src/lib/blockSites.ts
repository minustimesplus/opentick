/** The host of a pasted address or typed domain, or null when it is neither. */
export function siteOf(input: string): string | null {
	const text = input.trim()
	if (!text || /\s/.test(text)) return null
	let host: string
	try {
		// URL also turns international names into the form the hosts file uses.
		host = new URL(/^[a-z][a-z0-9+.-]*:\/\//i.test(text) ? text : `https://${text}`).hostname
	} catch {
		return null
	}
	host = host.toLowerCase().replace(/\.$/, '').replace(/^www\./, '')
	// Needs a dot and a top level domain, which also rules out IP addresses.
	return /^([a-z0-9_-]+\.)+[a-z][a-z0-9-]*[a-z0-9]$/.test(host) ? host : null
}

/** Reads one site per line (or separated by commas) and reports the first unreadable one. */
export function parseSites(text: string): {sites: string[], bad: string | null} {
	const sites = new Set<string>()
	for (const part of text.split(/[\n,]+/)) {
		if (!part.trim()) continue
		const site = siteOf(part)
		if (!site) return {sites: [...sites], bad: part.trim()}
		sites.add(site)
	}
	return {sites: [...sites], bad: null}
}
