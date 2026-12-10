package org.opentick.android

import org.junit.Assert.assertEquals
import org.junit.Test
import org.opentick.android.util.MdBlock
import org.opentick.android.util.MdSpan
import org.opentick.android.util.parseInline
import org.opentick.android.util.parseMarkdown
import org.opentick.android.util.toggleCheck

class MarkdownTest {
    @Test
    fun blocks() {
        val md = "# Plan\nIntro line\nsecond line\n\n- [ ] buy milk\n- [x] call mom\n  - nested\n1. first\n> quote\n```\ncode\n```"
        assertEquals(
            listOf(
                MdBlock.Heading(1, "Plan"),
                MdBlock.Paragraph("Intro line\nsecond line"),
                MdBlock.Blank,
                MdBlock.Check(false, "buy milk", 0, 4),
                MdBlock.Check(true, "call mom", 0, 5),
                MdBlock.Bullet("-", "nested", 1),
                MdBlock.Bullet("1.", "first", 0),
                MdBlock.Quote("quote"),
                MdBlock.Code("code"),
            ),
            parseMarkdown(md),
        )
    }

    @Test
    fun tickingAChecklistItemEditsOnlyThatLine() {
        val md = "notes\n- [ ] a\n- [x] b"
        assertEquals("notes\n- [x] a\n- [x] b", toggleCheck(md, 1))
        assertEquals("notes\n- [ ] a\n- [ ] b", toggleCheck(md, 2))
        assertEquals(md, toggleCheck(md, 0))
    }

    @Test
    fun inline() {
        assertEquals(
            listOf(MdSpan("a "), MdSpan("bold", bold = true), MdSpan(" and "), MdSpan("it", italic = true), MdSpan(" "), MdSpan("x", code = true)),
            parseInline("a **bold** and *it* `x`"),
        )
        assertEquals(listOf(MdSpan("see "), MdSpan("docs", url = "https://x.org")), parseInline("see [docs](https://x.org)"))
        assertEquals(listOf(MdSpan("https://x.org/a", url = "https://x.org/a")), parseInline("https://x.org/a"))
        assertEquals(listOf(MdSpan("snake_case_name")), parseInline("snake_case_name"))
    }
}
