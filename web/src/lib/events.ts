/** Reads server-sent events and passes on the data of each one. Comments and other fields are skipped. */
export async function readEvents(body: ReadableStream<Uint8Array>, onData: (data: string) => void): Promise<void> {
	const reader = body.getReader()
	// Streaming, because a chunk may end in the middle of a character.
	const decoder = new TextDecoder()
	let rest = ''
	let data: string[] = []

	function takeLine(line: string) {
		if (line === '') {
			if (data.length) onData(data.join('\n'))
			data = []
		} else if (line.startsWith('data:')) {
			data.push(line.slice(5).replace(/^ /, ''))
		}
	}

	try {
		for (;;) {
			const {done, value} = await reader.read()
			// An event without its closing empty line was cut off, so it is dropped.
			if (done) return
			const lines = (rest + decoder.decode(value, {stream: true})).split('\n')
			rest = lines.pop()!
			for (const line of lines) takeLine(line.replace(/\r$/, ''))
		}
	} finally {
		reader.cancel().catch(() => {})
	}
}
