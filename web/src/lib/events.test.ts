import {describe, expect, it} from 'vitest'
import {readEvents} from './events'

async function read(chunks: (string | Uint8Array)[]): Promise<string[]> {
	const encoder = new TextEncoder()
	const out: string[] = []
	const body = new ReadableStream<Uint8Array>({
		start(controller) {
			for (const c of chunks) controller.enqueue(typeof c === 'string' ? encoder.encode(c) : c)
			controller.close()
		},
	})
	await readEvents(body, data => out.push(data))
	return out
}

describe('readEvents', () => {
	it('reads events and skips comments and ids', async () => {
		expect(await read([': open\n\nid: 0\ndata: {"a":1}\n\n: ping\n\ndata: {"b":2}\n\n'])).toEqual(['{"a":1}', '{"b":2}'])
	})

	it('puts events together that arrive in pieces', async () => {
		expect(await read(['da', 'ta: on', 'e\n', '\ndata: two\r\n\r', '\n'])).toEqual(['one', 'two'])
	})

	it('keeps characters whole that are split between chunks', async () => {
		const bytes = new TextEncoder().encode('data: Käse 🧀\n\n')
		expect(await read([...bytes].map(b => new Uint8Array([b])))).toEqual(['Käse 🧀'])
	})

	it('drops an event that was cut off', async () => {
		expect(await read(['data: whole\n\ndata: cut'])).toEqual(['whole'])
	})
})
