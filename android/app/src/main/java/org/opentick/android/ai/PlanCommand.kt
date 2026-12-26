package org.opentick.android.ai

import java.text.Normalizer

/** "plan my day": [offset] is days from today (0 or 1), [wish] what the plan should take into account. */
data class PlanCommand(val offset: Int, val wish: String = "")

// Ported from web/src/lib/ai/planCommand.ts. The commands start the sentence, so
// "how do I plan my day better?" is a question for the AI.
private val POLITE = listOf(
    "please",
    "(?:can|could|would|will) you(?: please)?",
    "help me(?: to)?",
    "s['’]il (?:te|vous) pla[iî]t",
    "(?:peux|pourrais)[- ]tu",
    "tu peux",
    "(?:pouvez|pourriez)[- ]vous",
    "aide[- ]moi [àa]",
).joinToString("|")

private val IGNORE = setOf(RegexOption.IGNORE_CASE)
private val IGNORE_ALL = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)

private val POLITE_END = Regex("""[\s,]+(?:please|for me|thanks|thank you|s['’]il (?:te|vous) pla[iî]t|pour moi|merci)$""", IGNORE)

private fun command(verb: String, tomorrow: String, today: String, day: String) = Regex(
    "^(?:(?:$POLITE),? )*$verb " +
        "(?:$day(?:,? (?:($tomorrow)|$today))?|($tomorrow)|$today)" +
        """(?![\p{L}\p{N}'’-])(.*)$""",
    IGNORE_ALL,
)

private val COMMANDS = listOf(
    command("plan", "(?:for )?tomorrow", "(?:for )?today", "(?:my|the) day"),
    command(
        "(?:planifi(?:e|er|ez)|organis(?:e|er|ez))(?:[- ]moi)?",
        "(?:de |pour )?demain", "(?:d['’]|pour )?aujourd['’]hui", "(?:ma|la) journ[ée]e",
    ),
)

// Without punctuation, only these words start a wish: "plan my day off" and
// "plan tomorrow morning" mean something the planner can't do.
private val WISH = Regex(
    """^(?:\s*[,;:.!…–—\n]|\s+-\s)[\s,;:.!…–—-]*(.+)$""" +
        """|^\s+((?:around|with|without|but|so|before|after|until|starting|from""" +
        """|autour|avec|sans|mais|avant|apr[èe]s|jusqu|[àa] partir|pour que)(?![\p{L}\p{N}]).+)$""",
    IGNORE_ALL,
)

/** Reads "plan my day" and its variants, or null when the message is for the AI. */
fun readPlanCommand(message: String): PlanCommand? {
    // Spaces and tabs only: a line break separates the wish from the command.
    val text = Normalizer.normalize(message, Normalizer.Form.NFC).replace(Regex("""[^\S\n]+"""), " ").trim()
        .replace(Regex("""[\s.!?…]+$"""), "")
        .replace(POLITE_END, "")
    for (pattern in COMMANDS) {
        val groups = pattern.find(text)?.groups ?: continue
        val offset = if (groups[1] != null || groups[2] != null) 1 else 0
        val rest = groups[3]!!.value
        if (rest.isBlank()) return PlanCommand(offset)
        val wish = WISH.find(rest)?.groups ?: return null
        return PlanCommand(offset, (wish[1] ?: wish[2])!!.value.trim())
    }
    return null
}
