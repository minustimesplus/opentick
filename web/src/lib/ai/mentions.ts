/** A task Gemini refers to. The title is its own copy, shown when the task is gone. */
export interface Mention {
	id: number
	title: string
}

export type ReplyBlock =
	| {type: 'text', parts: (string | Mention)[]}
	| {type: 'tasks', tasks: Mention[]}

// The title stays in the marker so that later turns still say which task was meant,
// even once it is completed and no longer among the open tasks sent along.
export const MENTION_RULE = [
	'In the reply, always write a task as [[id|title]], with its id and exact title from openTasks, for example [[12|Buy milk]]. The app turns this into a card the user can click, check off and edit.',
	'When you list tasks, put each one alone on its own line, without a bullet, date, list or priority: the card shows those. Never write [[...]] for events, new tasks or titles in changes.',
].join(' ')

const MENTION = /\[\[(\d+)(?:\|((?:(?!\[\[).)*?))?\]\](?!\])/
const ALONE = new RegExp(`^\\s*(?:[-*•]\\s+|\\d+[.)]\\s+)?${MENTION.source}\\s*[.,;]?\\s*$`)

const mention = (id: string, title = ''): Mention => ({
	id: Number(id),
	title: title.trim(),
})

function inline(text: string): (string | Mention)[] {
	const parts: (string | Mention)[] = []
	let from = 0
	for (const m of text.matchAll(new RegExp(MENTION, 'g'))) {
		if (m.index > from) parts.push(text.slice(from, m.index))
		parts.push(mention(m[1]!, m[2]))
		from = m.index + m[0].length
	}
	if (from < text.length) parts.push(text.slice(from))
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
