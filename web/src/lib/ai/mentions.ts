/** A task Gemini refers to. The title is its own copy, shown when the task is gone. */
export interface Mention {
	id: number
	title: string
}

/** A clickable link inside a chat message. */
export interface Link {
	href: string
	label: string
}

export type ReplyPart = string | Mention | Link

export type ReplyBlock =
	| {type: 'text', parts: ReplyPart[]}
	| {type: 'tasks', tasks: Mention[]}

// The title stays in the marker so that later turns still say which task was meant,
// even once it is completed and no longer among the open tasks sent along.
export const MENTION_RULE = [
	'In the reply, always write a task as [[id|title]], with its id and exact title from openTasks, for example [[12|Buy milk]]. The app turns this into a card the user can click, check off and edit.',
	'When you list tasks, put each one alone on its own line, without a bullet, date, list or priority: the card shows those. Never write [[...]] for events, new tasks or titles in changes.',
].join(' ')

const MENTION = /\[\[(\d+)(?:\|((?:(?!\[\[).)*?))?\]\](?!\])/
// A task alone on its line may carry a note in brackets, like its date: Hermes adds one
// for messengers, which show no card. The card shows the date, so the note is dropped.
const ALONE = new RegExp(`^\\s*(?:[-*•]\\s+|\\d+[.)]\\s+)?${MENTION.source}\\s*(?:\\([^()\\n]*\\))?\\s*[.,;]?\\s*$`)
const LINK = /\[([^\]]+)\]\(((?:https?:\/\/|mailto:)(?:[^\s()<>]+|\([^\s()<>]*\))+)\)|(https?:\/\/[^\s<>"'`]+)/gi

const mention = (id: string, title = ''): Mention => ({
	id: Number(id),
	title: title.trim(),
})

function countChar(s: string, ch: string): number {
	let n = 0
	for (let i = 0; i < s.length; i++) if (s[i] === ch) n++
	return n
}

/** Strips sentence punctuation and unmatched closing brackets from the end of a bare URL. */
function trimUrl(raw: string): string {
	let url = raw
	while (url.length > 0) {
		const last = url[url.length - 1]!
		if (/[.,;:!?'"`>»]/.test(last)) {
			url = url.slice(0, -1)
			continue
		}
		if (last === ')' && countChar(url, ')') > countChar(url, '(')) {
			url = url.slice(0, -1)
			continue
		}
		if (last === ']' && countChar(url, ']') > countChar(url, '[')) {
			url = url.slice(0, -1)
			continue
		}
		if (last === '}' && countChar(url, '}') > countChar(url, '{')) {
			url = url.slice(0, -1)
			continue
		}
		break
	}
	return url
}

/** Splits text into plain strings and safe clickable links (markdown links and bare http(s) URLs). */
export function readLinks(text: string): (string | Link)[] {
	if (!text) return []
	const parts: (string | Link)[] = []
	let from = 0
	for (const m of text.matchAll(new RegExp(LINK.source, LINK.flags))) {
		if (m[1] !== undefined && m[2] !== undefined) {
			if (m.index > from) parts.push(text.slice(from, m.index))
			parts.push({
				href: m[2],
				label: m[1],
			})
			from = m.index + m[0].length
			continue
		}
		if (m.index > 0 && /[A-Za-z0-9]/.test(text[m.index - 1]!)) continue
		const url = trimUrl(m[3]!)
		if (/^https?:\/\/$/i.test(url)) continue
		if (m.index > from) parts.push(text.slice(from, m.index))
		parts.push({
			href: url,
			label: url,
		})
		from = m.index + url.length
	}
	if (from < text.length) parts.push(text.slice(from))
	return parts
}

function inline(text: string): ReplyPart[] {
	const parts: ReplyPart[] = []
	let from = 0
	for (const m of text.matchAll(new RegExp(MENTION, 'g'))) {
		if (m.index > from) parts.push(...readLinks(text.slice(from, m.index)))
		parts.push(mention(m[1]!, m[2]))
		from = m.index + m[0].length
	}
	if (from < text.length) parts.push(...readLinks(text.slice(from)))
	return parts
}

/** Splits a reply into text with tasks in it, and runs of tasks alone on their lines. */
export function readReply(reply: string): ReplyBlock[] {
	const blocks: ReplyBlock[] = []
	let lines: string[] = []

	function endText() {
		const text = lines.join('\n').trim()
		lines = []
		if (text) {
			blocks.push({
				type: 'text',
				parts: inline(text),
			})
		}
	}

	for (const line of reply.split(/\r?\n/)) {
		const m = ALONE.exec(line)
		if (!m) {
			lines.push(line)
			continue
		}
		endText()
		const task = mention(m[1]!, m[2])
		const last = blocks.at(-1)
		if (last?.type === 'tasks') {
			last.tasks.push(task)
		} else {
			blocks.push({
				type: 'tasks',
				tasks: [task],
			})
		}
	}
	endText()
	return blocks
}
