// Checks for requests to the app's own loopback server. Every web page open in
// any browser on this computer can send requests to it.

/** The decoded path of a request target, or null when it is malformed. */
function requestPath(target) {
	try {
		return decodeURIComponent(new URL(target, 'http://x').pathname)
	} catch {
		return null
	}
}

/**
 * Whether the Host header names this server. A page whose domain was pointed at
 * 127.0.0.1 (DNS rebinding) sends its own domain, and must not reach the proxy.
 */
function isLoopbackHost(host, port) {
	return host === `127.0.0.1:${port}` || host === `localhost:${port}`
}

module.exports = {isLoopbackHost, requestPath}
