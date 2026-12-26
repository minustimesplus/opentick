package org.opentick.android.ui.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.opentick.android.ai.Block
import org.opentick.android.ai.Busy
import org.opentick.android.ai.DAY_MINUTES
import org.opentick.android.ai.MAX_LENGTH
import org.opentick.android.ai.MIN_LENGTH
import org.opentick.android.ai.PLAN_STEP
import org.opentick.android.ai.Plan
import org.opentick.android.ai.PlanView
import org.opentick.android.ai.Span
import org.opentick.android.ai.atMinute
import org.opentick.android.ai.conflicts
import org.opentick.android.ai.minutesOfDay
import org.opentick.android.data.TaskEntity
import org.opentick.android.data.filter
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.Page
import org.opentick.android.ui.calendar.calendarColor
import org.opentick.android.ui.components.OtButton
import org.opentick.android.ui.components.OtCard
import org.opentick.android.ui.components.PageHeader
import org.opentick.android.ui.settings.SelectRow
import org.opentick.android.ui.settings.SettingsCard
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.NowRed
import org.opentick.android.ui.theme.PrioHigh
import org.opentick.android.ui.theme.eventColors
import org.opentick.android.ui.theme.priorityColor
import org.opentick.android.util.formatTime
import org.opentick.android.util.toMillis
import org.opentick.android.util.today

/** Height of a minute on the timeline. */
private val MINUTE = 1.2.dp

/** A time of day given in minutes, in the phone's format. */
internal fun minuteText(minutes: Int): String = formatTime(atMinute(today(), minutes).toMillis())

internal fun lengthText(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return listOfNotNull("$h h".takeIf { h > 0 }, "$m min".takeIf { m > 0 || h == 0 }).joinToString(" ")
}

/** The day as a timeline of fixed times and planned tasks, with what didn't fit below. */
@Composable
fun PlanScreen(vm: MainViewModel) {
    val ai = vm.ai
    val p = LocalExtra.current
    val view by ai.plan.collectAsState()
    val data by vm.data.collectAsState()
    val hasKey by ai.hasKey.collectAsState()
    val subs by vm.feeds.subscriptions.collectAsState()
    val problems by vm.feeds.problems.collectAsState()
    val planHours by vm.prefs.planHours.collectAsState()
    var loading by remember { mutableStateOf(true) }
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val tasks = remember(data.tasks) { data.tasks.associateBy { it.id } }

    val all = view.busy.map { Span(it.start, it.end) } + view.plan.blocks.map { it.span }
    val start = minOf(view.hours.start, all.minOfOrNull { it.start } ?: DAY_MINUTES) / 60 * 60
    val end = minOf(DAY_MINUTES, (maxOf(view.hours.end, all.maxOfOrNull { it.end } ?: 0) + 59) / 60 * 60)

    LaunchedEffect(Unit) {
        ai.openPlan()
        loading = false
        val v = ai.plan.value
        val first = minOf(v.hours.start, v.plan.blocks.minOfOrNull { it.start } ?: DAY_MINUTES)
        scroll.scrollTo(with(density) { (MINUTE * (first - minOf(first, start))).roundToPx() })
        while (true) {
            delay(60_000)
            ai.tick()
        }
    }

    Column(Modifier.fillMaxSize().background(p.page).imePadding()) {
        PageHeader("Plan my day", onBack = vm::back) {
            IconButton(onClick = ai::planByRules) { Icon(Icons.Outlined.Refresh, "Plan again", tint = p.icon) }
            OtButton("Accept", enabled = !loading && view.plan.blocks.isNotEmpty() && !view.state.planning) { vm.acceptPlan() }
            Spacer(Modifier.width(8.dp))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(10.dp)).background(p.divider).padding(3.dp)) {
            listOf("Today", "Tomorrow").forEachIndexed { i, name ->
                val on = view.state.offset == i
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (on) p.card else Color.Transparent)
                        .clickable { vm.attempt { loading = true; try { ai.setOffset(i) } finally { loading = false } } }.padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(name, fontSize = 14.sp, color = if (on) p.text else p.textSecondary, fontWeight = if (on) FontWeight.SemiBold else null) }
            }
        }
        if (loading) {
            Text("Loading your day…", color = p.textTertiary, modifier = Modifier.padding(24.dp))
            return@Column
        }
        Column(Modifier.weight(1f).verticalScroll(scroll).navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val over = view.plannedMinutes > view.free
            Text("${lengthText(view.plannedMinutes)} planned, ${lengthText(view.free)} free", fontSize = 14.sp, color = if (over) PrioHigh else p.textSecondary)
            val missing = subs.filter { it.id in problems }.map { it.title }
            if (missing.isNotEmpty()) {
                Text("These calendars could not be updated, so the plan may overlap their events: ${missing.joinToString()}", fontSize = 13.sp, color = PrioHigh)
            }
            Timeline(vm, view, tasks, start, end)
            if (hasKey) Wish(vm, view)
            else {
                Text("This plan puts important and late tasks first. With a Gemini key you can also tell it what you want.", fontSize = 13.sp, color = p.textTertiary)
                Text("Add a Gemini key", fontSize = 13.sp, color = Accent, modifier = Modifier.clickable { vm.open(Page.AI_SETTINGS) })
            }
            Left(vm, view, tasks)
            SettingsCard {
                val times = (0 until DAY_MINUTES step 30).map { it to minuteText(it) }
                SelectRow("Plan from", planHours.start, times.filter { it.first <= planHours.end - 60 }) { vm.setPlanHours(planHours.copy(start = it)) }
                SelectRow("Until", planHours.end, times.filter { it.first >= planHours.start + 60 }) { vm.setPlanHours(planHours.copy(end = it)) }
                SelectRow("Pause between tasks", planHours.gap, listOf(0 to "None") + listOf(5, 10, 15, 30).map { it to "$it min" }) { vm.setPlanHours(planHours.copy(gap = it)) }
            }
        }
    }
}

@Composable
private fun Timeline(vm: MainViewModel, view: PlanView, tasks: Map<Long, TaskEntity>, start: Int, end: Int) {
    val p = LocalExtra.current
    Box(Modifier.fillMaxWidth().height(MINUTE * (end - start) + 20.dp).clip(RoundedCornerShape(16.dp)).background(p.card).padding(vertical = 10.dp)) {
        for (m in start..end step 60) Row(Modifier.fillMaxWidth().offset(y = MINUTE * (m - start) - 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(minuteText(m), fontSize = 10.sp, lineHeight = 14.sp, color = p.textTertiary, textAlign = TextAlign.End, modifier = Modifier.width(50.dp).padding(end = 6.dp))
            HorizontalDivider(color = p.gridLine)
        }
        BoxWithConstraints(Modifier.fillMaxSize().padding(start = 54.dp, end = 8.dp)) {
            val lanes = lanesOf(view.busy)
            val count = (lanes.maxOrNull() ?: 0) + 1
            view.busy.forEachIndexed { i, b ->
                val (fill, text) = eventColors(b.hexColor?.let { calendarColor(it) } ?: Accent, p.dark)
                Box(
                    Modifier.offset(x = maxWidth / count * lanes[i], y = MINUTE * (b.start - start)).width(maxWidth / count - 3.dp)
                        .height((MINUTE * (b.end - b.start) - 2.dp).coerceAtLeast(16.dp)).clip(RoundedCornerShape(6.dp)).background(fill)
                        .then(if (b.taskId != null) Modifier.clickable { vm.openTaskId.value = b.taskId } else Modifier).padding(horizontal = 6.dp),
                ) { Text(b.title, fontSize = 12.sp, lineHeight = 15.sp, color = text, overflow = TextOverflow.Ellipsis) }
            }
            for (b in view.plan.blocks) key(b.taskId) { PlanBlock(vm, view, b, tasks[b.taskId], start) }
            val now = minutesOfDay(view.state.now)
            if (view.state.offset == 0 && now in start..end) Box(Modifier.offset(y = MINUTE * (now - start)).fillMaxWidth().height(1.5.dp).background(NowRed))
        }
    }
}

/** Events that overlap share the width: the column of each, in order of their start. */
internal fun lanesOf(busy: List<Busy>): List<Int> {
    val ends = mutableListOf<Int>()
    return busy.map { b ->
        val lane = ends.indexOfFirst { it <= b.start }.let { if (it < 0) ends.size else it }
        if (lane == ends.size) ends += b.end else ends[lane] = b.end
        lane
    }
}

/** A planned task: hold and drag to move it, drag its bottom edge to change its length. */
@Composable
private fun PlanBlock(vm: MainViewModel, view: PlanView, block: Block, task: TaskEntity?, from: Int) {
    val p = LocalExtra.current
    val haptics = LocalHapticFeedback.current
    val perMinute = with(LocalDensity.current) { MINUTE.toPx() }
    var moved by remember { mutableFloatStateOf(0f) }
    var stretched by remember { mutableFloatStateOf(0f) }
    val current by rememberUpdatedState(block)
    fun steps(px: Float) = (px / perMinute / PLAN_STEP).roundToInt() * PLAN_STEP
    fun startAt(px: Float) = (current.start + steps(px)).coerceIn(0, DAY_MINUTES - current.length)
    fun lengthAt(px: Float) = (current.length + steps(px)).coerceIn(MIN_LENGTH, minOf(MAX_LENGTH, DAY_MINUTES - current.start))
    val start = startAt(moved)
    val length = lengthAt(stretched)
    val color = priorityColor(task?.priority ?: 0, Accent)
    val clash = conflicts(block, view.plan, view.busy)
    Box(
        Modifier.offset(y = MINUTE * (start - from)).fillMaxWidth().height((MINUTE * length - 2.dp).coerceAtLeast(18.dp))
            .shadow(if (moved != 0f) 6.dp else 0.dp, RoundedCornerShape(8.dp)).clip(RoundedCornerShape(8.dp)).background(p.card)
            .background(color.copy(alpha = 0.16f)).border(if (clash) 1.5.dp else 1.dp, if (clash) PrioHigh else color.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .pointerInput(block.taskId) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                    onDragEnd = {
                        val to = startAt(moved)
                        moved = 0f
                        if (to != current.start) vm.ai.change(current.taskId) { it.copy(start = to) }
                    },
                    onDragCancel = { moved = 0f },
                ) { change, amount -> change.consume(); moved += amount.y }
            }
            .clickable { vm.openTaskId.value = block.taskId },
    ) {
        Row(Modifier.fillMaxSize().padding(start = 8.dp), verticalAlignment = if (length < 45) Alignment.CenterVertically else Alignment.Top) {
            Column(Modifier.weight(1f).padding(top = if (length < 45) 0.dp else 4.dp)) {
                Text(task?.title.orEmpty(), fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = p.text, maxLines = if (length < 60) 1 else 2, overflow = TextOverflow.Ellipsis)
                if (length >= 30) Text(
                    "${minuteText(start)} – ${minuteText(start + length)}" + if (block.reason.isNotEmpty()) " · ${block.reason}" else "",
                    fontSize = 11.sp, lineHeight = 13.sp, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Tool(if (block.locked) Icons.Outlined.Lock else Icons.Outlined.LockOpen, if (block.locked) "Unlock this time" else "Lock this time", if (block.locked) color else p.count) {
                vm.ai.change(block.taskId) { it.copy(locked = !block.locked) }
            }
            Tool(Icons.Rounded.Close, "Take out of the plan", p.count) { vm.ai.takeOut(block.taskId) }
        }
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth(0.4f).height(if (length < 30) 6.dp else 14.dp).pointerInput(block.taskId) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        val to = lengthAt(stretched)
                        stretched = 0f
                        if (to != current.length) vm.ai.change(current.taskId) { it.copy(length = to) }
                    },
                    onDragCancel = { stretched = 0f },
                ) { change, amount -> change.consume(); stretched += amount }
            },
            contentAlignment = Alignment.BottomCenter,
        ) { Box(Modifier.padding(bottom = 2.dp).size(28.dp, 3.dp).clip(CircleShape).background(color.copy(alpha = 0.7f))) }
    }
}

@Composable
private fun Tool(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Box(Modifier.size(34.dp, 28.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center) { Icon(icon, label, tint = tint, modifier = Modifier.size(16.dp)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Wish(vm: MainViewModel, view: PlanView) {
    val p = LocalExtra.current
    val s = view.state
    OtCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                s.wish, vm.ai::setWish, minLines = 2, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Anything to consider? “Leave by 4pm”") },
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (w in listOf("Low energy today", "Deep work first", "Only the essentials")) Text(
                    w, fontSize = 13.sp, color = p.text,
                    modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(p.selected).clickable(enabled = !s.planning) { vm.ai.setWish(w); vm.ai.askGemini() }.padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
            OtButton(if (s.planning) "Thinking…" else "Plan with Gemini", enabled = !s.planning, icon = Icons.Outlined.AutoAwesome) { vm.ai.askGemini() }
            if (s.error.isNotEmpty()) Text(s.error, fontSize = 13.sp, color = PrioHigh)
            if (s.summary.isNotEmpty()) Text(s.summary, fontSize = 14.sp, color = p.text)
        }
    }
}

@Composable
private fun Left(vm: MainViewModel, view: PlanView, tasks: Map<Long, TaskEntity>) {
    val p = LocalExtra.current
    var query by remember { mutableStateOf("") }
    fun add(id: Long) {
        query = ""
        if (!vm.ai.putIn(id)) vm.message.value = "No free time left for this task"
    }
    OtCard {
        Column(Modifier.padding(vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Not in the plan" + if (view.plan.left.isNotEmpty()) " · ${view.plan.left.size}" else "", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = p.text, modifier = Modifier.weight(1f))
                if (view.state.offset == 0 && view.plan.left.isNotEmpty()) TextButton(onClick = { vm.postponeLeft() }) { Text("Move to tomorrow", color = Accent) }
            }
            for (id in view.plan.left) tasks[id]?.let { t -> AddRow(t.title, { vm.openTaskId.value = id }) { add(id) } }
            if (view.plan.left.isEmpty()) {
                Text(if (view.plan.blocks.isNotEmpty()) "Everything due fits in the day." else "Nothing left to plan for this day.", fontSize = 13.sp, color = p.textTertiary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("Add another task…") }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
            val q = query.trim()
            if (q.isNotEmpty()) {
                val planned = view.plan.blocks.map { it.taskId } + view.plan.left + view.busy.mapNotNull { it.taskId }
                for (t in tasks.values.filter { !it.done && it.id !in planned && it.title.contains(q, ignoreCase = true) }.take(6)) AddRow(t.title, { add(t.id) }) { add(t.id) }
            }
        }
    }
}

@Composable
private fun AddRow(title: String, onClick: () -> Unit, onAdd: () -> Unit) {
    val p = LocalExtra.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 15.sp, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        IconButton(onClick = onAdd) { Icon(Icons.Rounded.Add, "Add to the plan: $title", tint = Accent) }
    }
}
