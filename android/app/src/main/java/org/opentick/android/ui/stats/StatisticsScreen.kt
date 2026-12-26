package org.opentick.android.ui.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.IOException
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import org.opentick.android.data.StatsBucket
import org.opentick.android.data.StatsScore
import org.opentick.android.data.SyncState
import org.opentick.android.data.UserStatistics
import org.opentick.android.data.statistics
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.calendar.weekStartDay
import org.opentick.android.ui.components.OtCard
import org.opentick.android.ui.components.PageHeader
import org.opentick.android.ui.components.Segments
import org.opentick.android.ui.habits.HabitsStore.Companion.errorText
import org.opentick.android.ui.matrix.level
import org.opentick.android.ui.tasks.EmptyState
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.Green
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.PrioHigh
import org.opentick.android.ui.theme.Yellow
import org.opentick.android.ui.theme.parseHex
import org.opentick.android.util.zone

/** The achievement score, completions over time, punctuality and top lists, computed by the server. */
@Composable
fun StatisticsScreen(vm: MainViewModel) {
    val p = LocalExtra.current
    val sync by vm.syncState.collectAsState()
    val weekStart by vm.prefs.weekStart.collectAsState()
    var stats by remember { mutableStateOf<UserStatistics?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    // A sync, or completing a task elsewhere, changes the numbers.
    LaunchedEffect(weekStart, sync is SyncState.Running) {
        if (sync is SyncState.Running) return@LaunchedEffect
        try {
            val start = weekStartDay(weekStart).value % 7
            stats = vm.server { it.statistics(zone.id, start) }
            error = null
        } catch (e: IOException) {
            error = errorText(e)
        }
    }
    Column(Modifier.fillMaxSize().background(p.page)) {
        PageHeader("Statistics", onBack = vm::back)
        val s = stats
        when {
            s != null -> Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) { Report(s) }
            error != null -> EmptyState("Couldn't load statistics", error!!)
            else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Accent) }
        }
    }
}

private fun number(n: Int) = NumberFormat.getIntegerInstance().format(n)

@Composable
private fun Report(s: UserStatistics) {
    val p = LocalExtra.current
    ScoreCard(s.score)
    val rate = s.completionRate
    val percent = if (rate.onTime + rate.late > 0) "${(rate.rate * 100).roundToInt()}%" else "–"
    for (pair in listOf(
        listOf(Triple(number(s.totalCompleted), "Completed", p.text), Triple(number(s.completedToday), "Completed today", p.text)),
        listOf(Triple(percent, "On-time rate", p.text), Triple(number(s.openOverdue), "Overdue", if (s.openOverdue > 0) PrioHigh else p.text)),
    )) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for ((value, name, color) in pair) OtCard(Modifier.weight(1f)) {
            Column(Modifier.padding(16.dp)) {
                Text(value, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = color)
                Text(name, fontSize = 13.sp, color = p.textTertiary)
            }
        }
    }
    Completions(s)
    OtCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CardTitle("Completion Rate")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Donut(rate.onTime, rate.late, percent)
                Column(Modifier.padding(start = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Legend(Green, "On time", rate.onTime)
                    Legend(Yellow, "Late", rate.late)
                    Legend(p.count, "No due date", rate.noDueDate)
                }
            }
        }
    }
    OtCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CardTitle("Completed by List")
            val projects = s.projects.orEmpty().take(8)
            if (projects.isEmpty()) Text("Complete some tasks to see your statistics", fontSize = 13.sp, color = p.textTertiary)
            val max = projects.maxOfOrNull { it.count } ?: 1
            for (l in projects) Column {
                Row {
                    Text(l.title.ifEmpty { "#${l.projectId}" }, fontSize = 14.sp, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(number(l.count), fontSize = 14.sp, color = p.textTertiary)
                }
                Bar(l.count.toFloat() / max, parseHex(l.hexColor))
            }
        }
    }
}

@Composable
private fun CardTitle(text: String) = Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = LocalExtra.current.text)

@Composable
private fun Bar(fraction: Float, color: Color) {
    Box(Modifier.padding(top = 5.dp).fillMaxWidth().height(6.dp).clip(CircleShape).background(LocalExtra.current.page)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(color))
    }
}

@Composable
private fun ScoreCard(s: StatsScore) {
    val p = LocalExtra.current
    var rules by remember { mutableStateOf(false) }
    OtCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Achievement Score", fontSize = 13.sp, color = p.textTertiary)
                    Text(number(s.score), fontSize = 30.sp, fontWeight = FontWeight.Bold, color = p.text)
                }
                Text("Lv.${s.level}", fontWeight = FontWeight.Bold, color = Accent, modifier = Modifier.clip(CircleShape).background(Accent.copy(alpha = 0.12f)).padding(horizontal = 12.dp, vertical = 5.dp))
            }
            val span = s.nextLevelScore - s.levelScore
            Bar(if (span > 0) (s.score - s.levelScore).toFloat() / span else 0f, Accent)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${number(s.nextLevelScore - s.score)} points to level ${s.level + 1}", fontSize = 13.sp, color = p.textTertiary, modifier = Modifier.weight(1f))
                Text(if (rules) "Hide" else "How it works", fontSize = 13.sp, color = Accent, modifier = Modifier.clickable { rules = !rules }.padding(vertical = 6.dp))
            }
            // Mirrors the score formula in pkg/models/user_statistics.go.
            if (rules) for ((rule, points) in listOf(
                "+10 per completed task" to "+${number(s.completionPoints)}",
                "+5 more when completed on time" to "+${number(s.onTimePoints)}",
                "−5 when completed after the due date" to "−${number(s.latePenalty)}",
                "−2 per open overdue task" to "−${number(s.overduePenalty)}",
            )) Row {
                Text(rule, fontSize = 13.sp, color = p.textSecondary, modifier = Modifier.weight(1f))
                Text(points, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = p.text)
            }
        }
    }
}

@Composable
private fun Completions(s: UserStatistics) {
    val p = LocalExtra.current
    var period by remember { mutableIntStateOf(0) }
    val series = listOf(s.daily, s.weekly, s.monthly)[period].orEmpty()
    var picked by remember(period) { mutableStateOf<StatsBucket?>(null) }
    val max = maxOf(1, series.maxOfOrNull { it.count } ?: 0)
    fun label(b: StatsBucket): String {
        val d = LocalDate.parse(b.date)
        return when (period) {
            0 -> "${d.dayOfMonth}"
            1 -> d.format(DateTimeFormatter.ofPattern("d/M"))
            else -> d.month.getDisplayName(java.time.format.TextStyle.SHORT, Locale.getDefault())
        }
    }
    OtCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CardTitle("Completed Tasks")
            Segments(listOf(0 to "Daily", 1 to "Weekly", 2 to "Monthly"), period) { period = it }
            Text(picked?.let { "${label(it)}: ${it.count}" } ?: "${number(series.sumOf { it.count })} tasks", fontSize = 13.sp, color = p.textTertiary)
            Row(Modifier.fillMaxWidth().height(150.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for (b in series) Box(Modifier.weight(1f).fillMaxHeight().clickable { picked = if (picked == b) null else b }, contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth().then(if (b.count > 0) Modifier.fillMaxHeight(b.count.toFloat() / max) else Modifier.height(2.dp))
                            .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)).background(if (b.count == 0) p.divider else if (picked == null || picked == b) Accent else Accent.copy(alpha = 0.4f)),
                    )
                }
            }
            // The bars are too narrow to label each one.
            val every = listOf(5, 2, 1)[period]
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                series.forEachIndexed { i, b ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        if ((series.lastIndex - i) % every == 0) Text(label(b), fontSize = 10.sp, color = p.textTertiary, softWrap = false, overflow = TextOverflow.Visible, modifier = Modifier.wrapContentWidth(unbounded = true))
                    }
                }
            }
        }
    }
}

@Composable
private fun Legend(color: Color, name: String, count: Int) {
    val p = LocalExtra.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Text(name, fontSize = 14.sp, color = p.text, modifier = Modifier.weight(1f).padding(start = 8.dp))
        Text(number(count), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = p.text)
    }
}

@Composable
private fun Donut(onTime: Int, late: Int, text: String) {
    val p = LocalExtra.current
    Box(Modifier.size(112.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(7.dp)) {
            val stroke = Stroke(13.dp.toPx())
            val total = onTime + late
            if (total == 0) drawArc(p.divider, 0f, 360f, false, style = stroke)
            else {
                val sweep = 360f * onTime / total
                drawArc(Green, -90f, sweep, false, style = stroke)
                drawArc(Yellow, -90f + sweep, 360f - sweep, false, style = stroke)
            }
        }
        Text(text, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = p.text)
    }
}
