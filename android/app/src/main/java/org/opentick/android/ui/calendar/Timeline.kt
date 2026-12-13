package org.opentick.android.ui.calendar

import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.opentick.android.ui.Data
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.NowRed
import org.opentick.android.ui.theme.eventColors
import org.opentick.android.util.today
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

val HOUR_HEIGHT = HOUR_DP.dp
val GUTTER = 50.dp

/** A weekday name over its day number; today in a blue circle. */
@Composable
private fun DayLabel(d: LocalDate, modifier: Modifier) {
    val p = LocalExtra.current
    val isToday = d == today()
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()), fontSize = 12.sp, color = p.weekday)
        Spacer(Modifier.height(6.dp))
        Box(Modifier.size(35.dp).clip(CircleShape).background(if (isToday) Accent else Color.Transparent), contentAlignment = Alignment.Center) {
            Text("${d.dayOfMonth}", fontSize = 15.sp, color = if (isToday) Color.White else p.text, fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Normal)
        }
    }
}

/**
 * The hour grid of the Week, 3 Day and Day views: day names, all-day chips on
 * top, then 24 hours of blocks with the current time line.
 *
 * Swiping sideways scrolls the days freely (see [DayStrip]); the day names,
 * all-day chips and hours move together. Only the visible columns, plus the one
 * sliding in, are composed; the fraction of a day scrolled is applied at layout.
 */
@Composable
fun Timeline(
    strip: DayStrip,
    data: Data,
    showCompleted: Boolean,
    events: List<ExtEvent>,
    scroll: ScrollState,
    onItem: (CalItem) -> Unit,
    onSlot: (LocalDate, LocalTime) -> Unit,
    onDay: (LocalDate) -> Unit,
    nightCollapsed: Boolean = false,
    onNightCollapsed: (Boolean) -> Unit = {},
) {
    val scale = remember(nightCollapsed) { HourScale(nightCollapsed) }
    val p = LocalExtra.current
    val is24 = android.text.format.DateFormat.is24HourFormat(LocalContext.current)
    val items = remember(data, showCompleted, events) { HashMap<LocalDate, List<CalItem>>() }
    val itemsFor = { d: LocalDate -> items.getOrPut(d) { itemsOn(d, data, showCompleted, events) } }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); now = System.currentTimeMillis() } }
    val density = LocalDensity.current
    val decay = rememberSplineBasedDecay<Float>()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val colW = (maxWidth - GUTTER) / strip.columns
        val colPx = with(density) { colW.toPx() }.coerceAtLeast(1f)
        // The visible columns and the one sliding in at the end.
        val first = strip.firstIndex
        val days = (0..strip.columns).map { strip.dayAt(first + it) }
        val shown = days.subList(0, strip.columns)
        // Lays the columns out side by side and slides them by the fraction scrolled.
        val slide = Modifier
            .wrapContentWidth(Alignment.Start, unbounded = true)
            .width(colW * days.size)
            .offset { IntOffset(-((strip.pos - first) * colPx).roundToInt(), 0) }
        val drag = rememberDraggableState { delta -> strip.dragBy(-delta / colPx) }

        Column(
            Modifier.fillMaxSize().draggable(
                drag, Orientation.Horizontal,
                startDragImmediately = strip.settling,
                onDragStarted = { strip.startDrag() },
                onDragStopped = { v -> strip.settle(strip.pos - decay.calculateTargetValue(0f, v) / colPx, -v / colPx) },
            ),
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp)) {
                Spacer(Modifier.width(GUTTER))
                Box(Modifier.weight(1f).clipToBounds()) {
                    Row(slide) {
                        for (d in days) DayLabel(d, Modifier.width(colW).clickable { onDay(d) })
                    }
                }
            }
            // All-day strip.
            val rows = shown.maxOfOrNull { d -> itemsFor(d).count { it.startMin == null } }?.coerceAtMost(3) ?: 0
            Row(Modifier.fillMaxWidth()) {
                Spacer(Modifier.width(GUTTER))
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(topStart = 12.dp)).background(p.gridBg)
                        .heightIn(min = if (rows == 0) 12.dp else 0.dp).padding(vertical = if (rows == 0) 0.dp else 5.dp),
                ) {
                    Row(slide) {
                        for (d in days) {
                            val list = itemsFor(d).filter { it.startMin == null }
                            Column(Modifier.width(colW).padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                // `rows` counts the visible days only, so the day sliding in can have
                                // more chips than rows, even when rows is 0.
                                val visible = if (list.size > rows) list.take((rows - 1).coerceAtLeast(0)) else list
                                for (it in visible) {
                                    val (bg, fg) = eventColors(it.color, p.dark)
                                    Text(
                                        it.title, fontSize = 12.sp, color = fg, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
                                        textDecoration = if (it.done) TextDecoration.LineThrough else null,
                                        modifier = Modifier.fillMaxWidth().height(19.dp).clip(RoundedCornerShape(4.dp)).background(bg)
                                            .clickable { onItem(it) }.padding(horizontal = 4.dp).alpha(if (it.done) 0.6f else 1f),
                                    )
                                }
                                if (list.size > rows && rows > 0) {
                                    Text("+${list.size - visible.size}", fontSize = 11.sp, color = p.textSecondary, modifier = Modifier.height(19.dp).clickable { onDay(d) }.padding(horizontal = 4.dp))
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth()) {
                Spacer(Modifier.width(GUTTER))
                HorizontalDivider(color = p.gridLine)
            }
            // Hours. When collapsed, 0–6 and 21–24 are a band each; tap one to show all hours.
            val hourLabel = { h: Int ->
                when {
                    h == 24 || h == 0 -> "00"
                    is24 -> "$h"
                    else -> "${if (h % 12 == 0) 12 else h % 12} ${if (h < 12) "AM" else "PM"}"
                }
            }
            val bands = if (nightCollapsed) listOf(0 to DAY_START_MIN / 60, DAY_END_MIN / 60 to 24) else emptyList()
            Row(Modifier.fillMaxSize().verticalScroll(scroll)) {
                Box(Modifier.width(GUTTER).height(scale.totalDp.dp + 12.dp)) {
                    val labels = if (nightCollapsed) scale.hourLines else scale.hourLines + 24
                    for (h in labels) {
                        Text(
                            hourLabel(h), fontSize = if (is24) 12.sp else 10.sp, color = p.textTertiary, maxLines = 1,
                            modifier = Modifier.fillMaxWidth().offset(y = scale.y(h * 60).dp - 8.dp).padding(end = 6.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                    for ((from, to) in bands) {
                        val top = scale.y(from * 60)
                        Box(
                            Modifier.fillMaxWidth().offset(y = top.dp).height((scale.y(to * 60) - top).dp)
                                .clickable(onClickLabel = "Show all hours") { onNightCollapsed(false) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (is24) "%02d\n- %02d".format(from, to % 24) else "${hourLabel(from)}\n- ${hourLabel(to)}", fontSize = 10.sp, lineHeight = 12.sp, color = p.textTertiary,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(end = 6.dp),
                            )
                        }
                    }
                    if (!nightCollapsed) {
                        Text(
                            "⌃", fontSize = 14.sp, color = p.textTertiary, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().height(24.dp).clickable(onClickLabel = "Collapse night hours") { onNightCollapsed(true) }
                                .padding(end = 6.dp, top = 2.dp),
                        )
                    }
                }
                val dpPx = with(density) { 1.dp.toPx() }
                val todayShown = today() in days
                Box(Modifier.weight(1f).height(scale.totalDp.dp).background(p.gridBg).clipToBounds()) {
                    // What runs across every day: the night bands, hour lines and a faint current time line.
                    Canvas(Modifier.fillMaxSize()) {
                        if (now < 0) return@Canvas // redraws the time line every minute
                        for ((from, to) in bands) {
                            val top = scale.y(from * 60) * dpPx
                            drawRect(p.gridLine.copy(alpha = 0.5f), Offset(0f, top), androidx.compose.ui.geometry.Size(size.width, scale.y(to * 60) * dpPx - top))
                        }
                        for (h in scale.hourLines) drawLine(p.gridLine, Offset(0f, scale.y(h * 60) * dpPx), Offset(size.width, scale.y(h * 60) * dpPx), 1f)
                        if (todayShown) {
                            val t = LocalTime.now()
                            val y = scale.y(t.hour * 60 + t.minute) * dpPx
                            drawLine(NowRed.copy(alpha = 0.35f), Offset(0f, y), Offset(size.width, y), 2f)
                        }
                    }
                    Box(slide.fillMaxHeight()) {
                        for ((i, d) in days.withIndex()) {
                            Box(Modifier.offset(x = colW * i).width(colW).fillMaxHeight()) {
                                Canvas(
                                    Modifier.fillMaxSize().pointerInput(d, scale) {
                                        detectTapGestures { pos ->
                                            val minutes = scale.minAt(pos.y / dpPx) / 30 * 30
                                            onSlot(d, LocalTime.of((minutes / 60).coerceAtMost(23), minutes % 60))
                                        }
                                    },
                                ) {
                                    if (now < 0) return@Canvas
                                    drawLine(p.gridLine, Offset(0f, 0f), Offset(0f, size.height), 1f)
                                    if (d == today()) {
                                        val t = LocalTime.now()
                                        val y = scale.y(t.hour * 60 + t.minute) * dpPx
                                        drawLine(NowRed, Offset(0f, y), Offset(size.width, y), 4f)
                                        drawCircle(NowRed, 4.dp.toPx(), Offset(0f, y))
                                    }
                                }
                                val timed = itemsFor(d).filter { it.startMin != null }
                                val lanes = layoutLanes(timed)
                                for (it in timed) {
                                    val (lane, count) = lanes[it] ?: (0 to 1)
                                    val w = colW / count
                                    val top = scale.y(it.startMin!!)
                                    // Blocks inside a folded band would be slivers; keep them tappable.
                                    val h = (scale.y(it.endMin!!) - top).coerceAtLeast(MIN_BLOCK_DP)
                                    TimelineBlock(it, Modifier.offset(x = w * lane, y = top.dp).width(w).height(h.dp).padding(horizontal = 2.dp, vertical = 1.dp)) { onItem(it) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Smallest height of a block, so short ones and ones in a folded band stay tappable. */
private const val MIN_BLOCK_DP = 16f

/**
 * Where the hours start scrolled: with all hours shown, so the current time sits in the
 * upper part, like TickTick; with the night folded nearly everything fits, so the top.
 */
fun initialTimelineScrollDp(collapsed: Boolean, now: LocalTime = LocalTime.now()): Float =
    if (collapsed) 0f else HourScale(false).y((now.hour - 4).coerceIn(0, 16) * 60)

@Composable
private fun TimelineBlock(item: CalItem, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalExtra.current
    val (bg, fg) = eventColors(item.color, p.dark)
    val time = fun(m: Int) = "%02d:%02d".format(m / 60 % 24, m % 60)
    Column(
        modifier.clip(RoundedCornerShape(4.dp)).background(bg).clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 3.dp).alpha(if (item.done) 0.55f else 1f),
    ) {
        Text(
            item.title, fontSize = 10.sp, lineHeight = 12.sp, color = fg, overflow = TextOverflow.Clip,
            textDecoration = if (item.done) TextDecoration.LineThrough else null,
        )
        val range = if (item.hasEnd) "${time(item.startMin!!)}-${time(item.endMin!!)}" else time(item.startMin!!)
        Text(range, fontSize = 9.sp, lineHeight = 11.sp, color = fg.copy(alpha = 0.75f), maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
    }
}
