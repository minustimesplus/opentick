export interface PlanCommand {
	/** Days from today: 0 or 1. */
	offset: 0 | 1
	/** What the plan should take into account, or ''. */
	wish: string
}

// The commands start the sentence, so "how do I plan my day better?" is a question for the AI.
const POLITE = [
	'please',
	'(?:can|could|would|will) you(?: please)?',
	'help me(?: to)?',
	"s['’]il (?:te|vous) pla[iî]t",
	'(?:peux|pourrais)[- ]tu',
	'tu peux',
	'(?:pouvez|pourriez)[- ]vous',
	'aide[- ]moi [àa]',
].join('|')
const POLITE_END = /[\s,]+(?:please|for me|thanks|thank you|s['’]il (?:te|vous) pla[iî]t|pour moi|merci)$/iu
const VERB = {
	en: 'plan',
	fr: '(?:planifi(?:e|er|ez)|organis(?:e|er|ez))(?:[- ]moi)?',
}
const TOMORROW = {
	en: '(?:for )?tomorrow',
	fr: '(?:de |pour )?demain',
}
const TODAY = {
	en: '(?:for )?today',
	fr: "(?:d['’]|pour )?aujourd['’]hui",
}
const DAY = {
	en: '(?:my|the) day',
	fr: '(?:ma|la) journ[ée]e',
}

const command = (lang: 'en' | 'fr') => new RegExp(
	`^(?:(?:${POLITE}),? )*${VERB[lang]} `
	+ `(?:${DAY[lang]}(?:,? (?:(?<dayTomorrow>${TOMORROW[lang]})|${TODAY[lang]}))?|(?<tomorrow>${TOMORROW[lang]})|${TODAY[lang]})`
	+ "(?![\\p{L}\\p{N}'’-])(?<rest>.*)$",
	'isu',
)
const COMMANDS = [command('en'), command('fr')]

// Without punctuation, only these words start a wish: "plan my day off" and
// "plan tomorrow morning" mean something the planner can't do.
const WISH = new RegExp(
	'^(?:\\s*[,;:.!…–—\\n]|\\s+-\\s)[\\s,;:.!…–—-]*(?<after>.+)$'
	+ '|^\\s+(?<joined>(?:around|with|without|but|so|before|after|until|starting|from'
	+ '|autour|avec|sans|mais|avant|apr[èe]s|jusqu|[àa] partir|pour que)(?![\\p{L}\\p{N}]).+)$',
	'isu',
)

/** Reads "plan my day" and its variants, or null when the message is for the AI. */
export function readPlanCommand(message: string): PlanCommand | null {
	// Spaces and tabs only: a line break separates the wish from the command.
	const text = message.normalize('NFC').replace(/[^\S\n]+/g, ' ').trim()
		.replace(/[\s.!?…]+$/u, '')
		.replace(POLITE_END, '')
	for (const pattern of COMMANDS) {
		const groups = pattern.exec(text)?.groups
		if (!groups) continue
		const offset = groups.dayTomorrow || groups.tomorrow ? 1 : 0
		if (!groups.rest!.trim()) {
			return {
				offset,
				wish: '',
			}
		}
		const wish = WISH.exec(groups.rest!)?.groups
		if (!wish) return null
		return {
			offset,
			wish: (wish.after ?? wish.joined)!.trim(),
		}
	}
	return null
}
