package org.opentick.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.util.MdBlock
import org.opentick.android.util.parseInline
import org.opentick.android.util.parseMarkdown

@Composable
private fun inline(text: String): AnnotatedString {
    val p = LocalExtra.current
    return remember(text, p) {
        buildAnnotatedString {
            for (s in parseInline(text)) {
                val style = SpanStyle(
                    fontWeight = if (s.bold) FontWeight.Bold else null,
                    fontStyle = if (s.italic) FontStyle.Italic else null,
                    textDecoration = if (s.strike) TextDecoration.LineThrough else null,
                    fontFamily = if (s.code) FontFamily.Monospace else null,
                    background = if (s.code) p.page else androidx.compose.ui.graphics.Color.Unspecified,
                )
                if (s.url != null) {
                    withLink(LinkAnnotation.Url(s.url, TextLinkStyles(SpanStyle(color = Accent, textDecoration = TextDecoration.Underline)))) {
                        withStyle(style) { append(s.text) }
                    }
                } else {
                    withStyle(style) { append(s.text) }
                }
            }
        }
    }
}

/**
 * Markdown as the web shows it. Checklist items can be ticked off right here
 * ([onToggleCheck] gets the item's line); links open in the browser.
 */
@Composable
fun MarkdownText(src: String, modifier: Modifier = Modifier, fontSize: Int = 15, onToggleCheck: ((Int) -> Unit)? = null) {
    val p = LocalExtra.current
    val blocks = remember(src) { parseMarkdown(src) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (b in blocks) when (b) {
            is MdBlock.Heading -> Text(
                inline(b.text), fontWeight = FontWeight.Bold, color = p.text,
                fontSize = (fontSize + (4 - b.level.coerceAtMost(3)) * 2).sp, modifier = Modifier.padding(top = 4.dp),
            )
            is MdBlock.Paragraph -> Text(inline(b.text), fontSize = fontSize.sp, color = p.text, lineHeight = (fontSize + 7).sp)
            is MdBlock.Check -> Row(Modifier.padding(start = (b.indent * 18).dp), verticalAlignment = Alignment.CenterVertically) {
                TaskCheckbox(b.checked, 0, { onToggleCheck?.invoke(b.line) }, boxSize = 15.dp, touch = 14.dp)
                Text(
                    inline(b.text), fontSize = fontSize.sp, color = if (b.checked) p.textTertiary else p.text,
                    textDecoration = if (b.checked) TextDecoration.LineThrough else null,
                )
            }
            is MdBlock.Bullet -> Row(Modifier.padding(start = (8 + b.indent * 18).dp)) {
                Text(if (b.marker.first().isDigit()) b.marker else "•", fontSize = fontSize.sp, color = p.textSecondary, modifier = Modifier.width(20.dp))
                Text(inline(b.text), fontSize = fontSize.sp, color = p.text, lineHeight = (fontSize + 7).sp)
            }
            is MdBlock.Quote -> Row {
                Box(Modifier.width(3.dp).height(20.dp).background(p.divider))
                Spacer(Modifier.width(8.dp))
                Text(inline(b.text), fontSize = fontSize.sp, color = p.textSecondary, fontStyle = FontStyle.Italic)
            }
            is MdBlock.Code -> Text(
                b.text, fontSize = (fontSize - 2).sp, fontFamily = FontFamily.Monospace, color = p.text,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(p.page).padding(10.dp),
            )
            MdBlock.Blank -> Spacer(Modifier.height(6.dp))
        }
    }
}
