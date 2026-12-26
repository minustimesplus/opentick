package org.opentick.android.ui.focus

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import org.opentick.android.data.AccountMode
import org.opentick.android.data.FocusDay
import org.opentick.android.data.filter
import org.opentick.android.data.parseServerDate
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.calendar.weekStartDay
import org.opentick.android.ui.components.ConfirmDialog
import org.opentick.android.ui.components.OtButton
import org.opentick.android.ui.components.OtCard
import org.opentick.android.ui.components.PickDate
import org.opentick.android.ui.components.PickTime
import org.opentick.android.ui.components.Segments
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.PrioHigh
import org.opentick.android.util.atTimeMillis
import org.opentick.android.util.formatDay
import org.opentick.android.util.formatShortDate
import org.opentick.android.util.formatTime
import org.opentick.android.util.toLocalDate
import org.opentick.android.util.toLocalDateTime
import org.opentick.android.util.startOfWeek
import org.opentick.android.util.today

/** Today's and all focus, the last days, what took the time, and the year. */
@Composable
internal fun Overview(vm: MainViewModel) {
    val p = LocalExtra.current
    val stats by vm.focus.stats.collectAsState()
    val settings by vm.prefs.focusSettings.collectAsState()
    var days by remember { mutableIntStateOf(7) }
    val history = stats.history.orEmpty()
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Tile("${stats.todayPomos}", "Today's pomos", "${settings.goalPomos}", stats.todayPomos, settings.goalPomos, Modifier.weight(1f))
        Tile(focusMinutes(stats.todayFocusMinutes), "Today's focus", focusMinutes(settings.goalMinutes), stats.todayFocusMinutes, settings.goalMinutes, Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Tile("${stats.totalPomos}", "Total pomos", "", 0, 0, Modifier.weight(1f))
        Tile(focusMinutes(stats.totalFocusMinutes), "Total focus", "", 0, 0, Modifier.weight(1f))
    }
    OtCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Heading("Focus time")
            Segments(listOf(7 to "Last 7 days", 30 to "Last 30 days"), days) { days = it }
            val shown = history.takeLast(days)
            val max = maxOf(30, shown.maxOfOrNull { it.focusMinutes } ?: 0)
            Row(Modifier.fillMaxWidth().height(120.dp), horizontalArrangement = Arrangement.spacedBy(if (days == 7) 12.dp else 3.dp)) {
                for (d in shown) Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth().then(if (d.focusMinutes > 0) Modifier.fillMaxHeight(d.focusMinutes.toFloat() / max) else Modifier.height(2.dp))
                            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(if (d.focusMinutes > 0) Accent else p.divider),
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (days == 7) 12.dp else 3.dp)) {
                shown.forEachIndexed { i, d ->
                    val date = LocalDate.parse(d.date)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        if (days == 7 || (shown.lastIndex - i) % 5 == 0) Text(
                            if (days == 7) date.dayOfWeek.getDisplayName(java.time.format.TextStyle.NARROW, Locale.getDefault()) else "${date.dayOfMonth}",
                            fontSize = 11.sp, color = p.textTertiary, softWrap = false, modifier = Modifier.wrapContentWidth(unbounded = true),
                        )
                    }
                }
            }
        }
    }
    Ranking(vm, days)
    if (history.any { it.focusMinutes > 0 }) YearGrid(vm, history)
}

@Composable
private fun Heading(text: String) = Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = LocalExtra.current.text)

@Composable
private fun Tile(value: String, name: String, goalText: String, done: Int, goal: Int, modifier: Modifier) {
    val p = LocalExtra.current
    OtCard(modifier) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = p.text, modifier = Modifier.alignByBaseline())
                if (goal > 0) Text(" of $goalText", fontSize = 13.sp, color = p.textTertiary, modifier = Modifier.alignByBaseline())
            }
            Text(name, fontSize = 13.sp, color = p.textTertiary)
            if (goal > 0) Share(done.toFloat() / goal)
        }
    }
}

@Composable
private fun Share(share: Float) {
    Box(Modifier.padding(top = 7.dp).fillMaxWidth().height(5.dp).clip(CircleShape).background(LocalExtra.current.divider)) {
        Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(Accent))
    }
}

/** A session of the server or one that is still on the phone. */
private data class FocusRow(val task: Long, val type: String, val start: Long, val end: Long, val duration: Long, val note: String, val session: Long, val record: FocusRecord?)

/** All known sessions, newest first, with local task ids. */
@Composable
private fun rememberRows(vm: MainViewModel): List<FocusRow> {
    val s by vm.focus.state.collectAsState()
    val sessions by vm.focus.sessions.collectAsState()
    val data by vm.data.collectAsState()
    return remember(s.pending, sessions, data) {
        val local = data.tasks.filter { it.serverId != null }.associate { it.serverId to it.id }
        val saved = sessions.mapNotNull { x ->
            val start = parseServerDate(x.startTime) ?: return@mapNotNull null
            // A linked task the phone doesn't know keeps its own row in the ranking.
            val task = if (x.taskId == 0L) 0L else local[x.taskId] ?: -x.taskId
            FocusRow(task, x.type, start, parseServerDate(x.endTime) ?: start, x.duration, x.note, x.id, null)
        }
        (saved + s.pending.map { FocusRow(it.taskId, it.type, it.start, it.end, it.duration, it.note, 0, it) }).sortedByDescending { it.start }
    }
}

@Composable
private fun Ranking(vm: MainViewModel, days: Int) {
    val p = LocalExtra.current
    val data by vm.data.collectAsState()
    val rows = rememberRows(vm)
    val from = today().minusDays(days - 1L)
    val ranking = rows.filter { it.start.toLocalDate() >= from }.groupBy { it.task }.mapValues { (_, l) -> (l.sumOf { it.duration } / 60).toInt() }
        .filterValues { it > 0 }.entries.sortedByDescending { it.value }.take(8)
    OtCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Heading("Focus ranking")
            if (ranking.isEmpty()) Text("No focus time in this period.", fontSize = 13.sp, color = p.textTertiary)
            for ((task, minutes) in ranking) Column {
                Row {
                    val title = if (task == 0L) "No task" else data.tasks.find { it.id == task }?.title ?: "…"
                    Text(title, fontSize = 14.sp, color = if (task == 0L) p.textTertiary else p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).clickable(enabled = task > 0) { vm.openTaskId.value = task })
                    Text(focusMinutes(minutes), fontSize = 14.sp, color = p.textTertiary)
                }
                Share(minutes.toFloat() / ranking.first().value)
            }
        }
    }
}

/** One cell per day, a column per week, scrolled to today. */
@Composable
private fun YearGrid(vm: MainViewModel, history: List<FocusDay>) {
    val p = LocalExtra.current
    val weekStart by vm.prefs.weekStart.collectAsState()
    val lead = remember(history, weekStart) { LocalDate.parse(history.first().date).let { ChronoUnit.DAYS.between(startOfWeek(it, weekStartDay(weekStart)), it).toInt() } }
    val weeks = (List<FocusDay?>(lead) { null } + history).chunked(7)
    OtCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Heading("Year grid")
            val scroll = rememberScrollState(Int.MAX_VALUE)
            Row(Modifier.horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for (week in weeks) Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (d in week) {
                        val m = d?.focusMinutes ?: 0
                        val level = if (m <= 0) 0 else if (m < 30) 0.3f else if (m < 60) 0.5f else if (m < 120) 0.75f else 1f
                        Box(Modifier.size(11.dp).clip(RoundedCornerShape(3.dp)).background(if (d == null) Color.Transparent else if (m <= 0) p.divider else Accent.copy(alpha = level.toFloat())))
                    }
                }
            }
        }
    }
}

@Composable
internal fun Records(vm: MainViewModel, onAdd: () -> Unit) {
    val p = LocalExtra.current
    val data by vm.data.collectAsState()
    val error by vm.focus.error.collectAsState()
    val rows = rememberRows(vm)
    var open by remember { mutableStateOf<FocusRow?>(null) }
    var shown by remember { mutableIntStateOf(20) }
    OtCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Heading("Focus record") }
                IconButton(onAdd, Modifier.size(32.dp)) { Icon(Icons.Rounded.Add, "Add focus record", tint = p.icon) }
            }
            error?.let { Text(it, fontSize = 13.sp, color = PrioHigh) }
            if (rows.isEmpty()) Text("No focus sessions yet. Start a pomo to begin.", fontSize = 13.sp, color = p.textTertiary)
            for ((date, list) in rows.take(shown).groupBy { it.start.toLocalDate() }) {
                Text(formatDay(date), fontSize = 13.sp, color = p.textTertiary, modifier = Modifier.padding(top = 6.dp))
                for (r in list) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { open = r }.padding(vertical = 5.dp)) {
                    Icon(if (r.type == "pomo") Icons.Outlined.Timer else Icons.Outlined.HourglassEmpty, null, tint = Accent, modifier = Modifier.size(18.dp).offset(y = 2.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text("${formatTime(r.start)} – ${formatTime(r.end)}", fontSize = 14.sp, color = p.text)
                        data.tasks.find { it.id == r.task }?.let { Text(it.title, fontSize = 13.sp, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        if (r.note.isNotEmpty()) Text(r.note, fontSize = 13.sp, color = p.textTertiary)
                    }
                    Text(focusMinutes((r.duration / 60).toInt()), fontSize = 14.sp, color = p.textTertiary)
                }
            }
            if (rows.size > shown) TextButton(onClick = { shown += 50 }) { Text("Show more", color = Accent) }
        }
    }
    open?.let { r ->
        var note by remember(r) { mutableStateOf(r.note) }
        var deleting by remember(r) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { open = null }, containerColor = p.card,
            title = { Text("${formatTime(r.start)} – ${formatTime(r.end)}") },
            // A record that isn't saved yet can only be deleted.
            text = { if (r.record == null) OutlinedTextField(note, { note = it.take(2000) }, label = { Text("What did you work on?") }) else Text(if (vm.prefs.mode.value == AccountMode.SERVER) "Not saved on the server yet." else r.note) },
            confirmButton = {
                TextButton(onClick = { deleting = true }) { Text("Delete", color = PrioHigh) }
                TextButton(onClick = { if (r.record == null && note.trim() != r.note) vm.focus.setSessionNote(r.session, note); open = null }) { Text("OK", color = Accent) }
            },
        )
        if (deleting) ConfirmDialog("Delete record?", "Delete this focus record?", "Delete", { deleting = false }) {
            if (r.record != null) vm.focus.removePending(r.record) else vm.focus.removeSession(r.session)
            open = null
        }
    }
}

/** Records a session that wasn't timed in the app. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddRecordSheet(vm: MainViewModel, onDismiss: () -> Unit) {
    val p = LocalExtra.current
    val data by vm.data.collectAsState()
    val began = remember { (System.currentTimeMillis() - 25 * 60_000).toLocalDateTime() }
    var type by remember { mutableStateOf("pomo") }
    var task by remember { mutableLongStateOf(0) }
    var day by remember { mutableStateOf(began.toLocalDate()) }
    var start by remember { mutableStateOf(began.toLocalTime()) }
    var end by remember { mutableStateOf(LocalTime.now()) }
    var note by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf("") }
    val from = atTimeMillis(day, start)
    // An end before the start runs past midnight.
    val to = atTimeMillis(if (end <= start) day.plusDays(1) else day, end)
    val valid = to <= System.currentTimeMillis() + 60_000
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = p.card) {
        Column(Modifier.navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Add focus record", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = p.text)
            Segments(listOf("pomo" to "Pomo", "stopwatch" to "Stopwatch"), type) { type = it }
            Field("Task", data.tasks.find { it.id == task }?.title ?: "No task") { picking = "task" }
            Field("Date", formatShortDate(day)) { picking = "day" }
            Field("Start", formatTime(from)) { picking = "start" }
            Field("End", formatTime(to)) { picking = "end" }
            OutlinedTextField(note, { note = it.take(2000) }, label = { Text("Focus note") }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (valid) focusMinutes(((to - from) / 60_000).toInt()) else "The end must be after the start and not in the future.", fontSize = 13.sp, color = if (valid) p.textTertiary else PrioHigh, modifier = Modifier.weight(1f))
                OtButton("Save", enabled = valid) { vm.focus.addRecord(task, type, from, to, note); onDismiss() }
            }
        }
    }
    when (picking) {
        "task" -> TaskPicker(vm, task, { picking = "" }) { task = it }
        "day" -> PickDate(day, { picking = "" }) { day = it }
        "start" -> PickTime(start, { picking = "" }) { start = it }
        "end" -> PickTime(end, { picking = "" }) { end = it }
    }
}

@Composable
private fun Field(name: String, value: String, onClick: () -> Unit) {
    val p = LocalExtra.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.page).clickable(onClick = onClick).padding(14.dp)) {
        Text(name, color = p.text, modifier = Modifier.padding(end = 16.dp))
        Text(value, color = Accent, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}
