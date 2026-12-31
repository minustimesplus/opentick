package org.opentick.android.ui.stats

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opentick.android.data.AccountMode
import org.opentick.android.data.Api
import org.opentick.android.data.ApiException
import org.opentick.android.data.ApiStatsBucket
import org.opentick.android.data.ApiStatsProject
import org.opentick.android.data.ApiStatsScore
import org.opentick.android.data.ApiUserStatistics
import org.opentick.android.data.Prefs
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.components.PageHeader
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.PrioHigh
import org.opentick.android.ui.theme.Q2
import org.opentick.android.ui.theme.Q4
import org.opentick.android.ui.theme.parseHex
import java.io.IOException
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.roundToInt

/** Mirrors pkg/models/user_statistics.go scoring constants. */
private const val RULE_COMPLETED = 10
private const val RULE_ON_TIME = 5
private const val RULE_LATE = 5
private const val RULE_OVERDUE = 2

enum class StatsPeriod(val label: String) {
    DAILY("Daily"),
    WEEKLY("Weekly"),
    MONTHLY("Monthly"),
}

fun effectiveWeekStartDay(pref: Int): DayOfWeek =
    if (pref in 1..7) DayOfWeek.of(pref) else WeekFields.of(Locale.getDefault()).firstDayOfWeek

/** Converts Prefs.weekStart (0 = locale, 1 = Mon .. 7 = Sun) to API week_start (0 = Sun .. 6 = Sat). */
fun apiWeekStart(pref: Int): Int = when (val d = effectiveWeekStartDay(pref)) {
    DayOfWeek.SUNDAY -> 0
    else -> d.value
}

class StatisticsStore(
    private val api: Api,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _stats = MutableStateFlow<ApiUserStatistics?>(null)
    val stats: StateFlow<ApiUserStatistics?> = _stats

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    fun load() {
        if (prefs.mode.value != AccountMode.SERVER) {
            _stats.value = null
            _loading.value = false
            _error.value = "Sign in to an OpenTick server to view your Statistics & Achievement Score."
            return
        }
        scope.launch {
            _loading.value = true
            _error.value = null
            try {
                val tz = ZoneId.systemDefault().id
                val ws = apiWeekStart(prefs.weekStart.value)
                _stats.value = withContext(io) { api.userStatistics(timezone = tz, weekStart = ws) }
            } catch (e: Exception) {
                _error.value = if (e is IOException && e !is ApiException) {
                    "Connect to the internet to load statistics."
                } else {
                    e.message ?: "Couldn't load statistics."
                }
            } finally {
                _loading.value = false
            }
        }
    }

    fun clear() {
        _stats.value = null
        _error.value = null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatisticsScreen(vm: MainViewModel) {
    val store = vm.statistics
    val stats by store.stats.collectAsState()
    val loading by store.loading.collectAsState()
    val error by store.error.collectAsState()
    val mode by vm.prefs.mode.collectAsState()
    val weekStart by vm.prefs.weekStart.collectAsState()
    val p = LocalExtra.current

    var period by remember { mutableStateOf(StatsPeriod.DAILY) }
    var showRules by remember { mutableStateOf(false) }

    LaunchedEffect(mode, weekStart) { store.load() }

    Column(Modifier.fillMaxSize().background(p.page)) {
        PageHeader("Statistics", onBack = vm::back)

        PullToRefreshBox(
            isRefreshing = loading && stats != null,
            onRefresh = { store.load() },
            modifier = Modifier.fillMaxSize(),
        ) {
            when {
                loading && stats == null -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Accent)
                    }
                }
                error != null && stats == null -> {
                    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Statistics unavailable", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = p.text)
                            Spacer(Modifier.height(6.dp))
                            Text(error!!, fontSize = 14.sp, color = p.textSecondary, textAlign = TextAlign.Center)
                            if (mode == AccountMode.SERVER) {
                                Spacer(Modifier.height(16.dp))
                                Button(
                                    onClick = { store.load() },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Accent),
                                ) { Text("Retry", color = Color.White) }
                            }
                        }
                    }
                }
                stats != null -> {
                    val s = stats!!
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().navigationBarsPadding(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item(key = "score") {
                            ScoreHeroCard(s.score, onShowRules = { showRules = true })
                        }
                        item(key = "kpis") {
                            KpiGrid(s)
                        }
                        item(key = "chart") {
                            CompletionsChartCard(s, period) { period = it }
                        }
                        item(key = "donut") {
                            CompletionRateCard(s)
                        }
                        item(key = "projects") {
                            ByListCard(s.projects)
                        }
                    }
                }
            }
        }
    }

    if (showRules && stats != null) {
        ScoringRulesDialog(stats!!.score) { showRules = false }
    }
}

@Composable
private fun ScoreHeroCard(score: ApiStatsScore, onShowRules: () -> Unit) {
    val p = LocalExtra.current
    val span = (score.nextLevelScore - score.levelScore).coerceAtLeast(1L)
    val rawProgress = ((score.score - score.levelScore).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    val progress by animateFloatAsState(targetValue = rawProgress, animationSpec = tween(500), label = "scoreProgress")
    val formattedScore = remember(score.score) { NumberFormat.getIntegerInstance(Locale.getDefault()).format(score.score) }
    val toNext = (score.nextLevelScore - score.score).coerceAtLeast(0L)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(p.card)
            .background(
                Brush.linearGradient(
                    colors = listOf(Accent.copy(alpha = if (p.dark) 0.22f else 0.12f), Color.Transparent),
                ),
            )
            .padding(18.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Column {
                Text("Achievement Score", fontSize = 12.sp, color = p.textTertiary)
                Spacer(Modifier.height(2.dp))
                Text(
                    formattedScore,
                    style = TextStyle(
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Bold,
                        color = p.text,
                        fontFeatureSettings = "tnum",
                    ),
                )
            }
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Accent)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            ) {
                Text("Lv ${score.level}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }

        Spacer(Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(p.divider),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(progress)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Accent),
            )
        }

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "$toNext pts to Lv ${score.level + 1}",
                fontSize = 12.sp,
                color = p.textTertiary,
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onShowRules)
                    .padding(horizontal = 6.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Outlined.Info, null, tint = Accent, modifier = Modifier.size(14.dp))
                Text("How scoring works", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Accent)
            }
        }
    }
}

@Composable
private fun KpiGrid(stats: ApiUserStatistics) {
    val hasRated = stats.completionRate.onTime + stats.completionRate.late > 0
    val ratePct = "${(stats.completionRate.rate * 100.0).roundToInt()}%"
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            KpiTile(stats.totalCompleted.toString(), "Total completed", Modifier.weight(1f))
            KpiTile(stats.completedToday.toString(), "Completed today", Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            KpiTile(if (hasRated) ratePct else "–", "On-time rate", Modifier.weight(1f))
            KpiTile(
                stats.openOverdue.toString(),
                "Overdue",
                Modifier.weight(1f),
                valueColor = if (stats.openOverdue > 0) PrioHigh else null,
            )
        }
    }
}

@Composable
private fun KpiTile(value: String, label: String, modifier: Modifier = Modifier, valueColor: Color? = null) {
    val p = LocalExtra.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(p.card)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(
            value,
            style = TextStyle(
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = valueColor ?: p.text,
                fontFeatureSettings = "tnum",
            ),
        )
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 12.sp, color = p.textTertiary)
    }
}

@Composable
private fun CompletionsChartCard(
    stats: ApiUserStatistics,
    period: StatsPeriod,
    onPeriod: (StatsPeriod) -> Unit,
) {
    val p = LocalExtra.current
    val series = when (period) {
        StatsPeriod.DAILY -> stats.daily
        StatsPeriod.WEEKLY -> stats.weekly
        StatsPeriod.MONTHLY -> stats.monthly
    }
    val maxCount = remember(series) { (series.maxOfOrNull { it.count } ?: 0L).coerceAtLeast(1L) }
    val totalCount = remember(series) { series.sumOf { it.count } }
    var selectedIdx by remember(period, series) { mutableIntStateOf(-1) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(p.card)
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Completions", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = p.text)
            Row(
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(p.page).padding(2.dp),
            ) {
                for (per in StatsPeriod.entries) {
                    val on = per == period
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (on) p.card else Color.Transparent)
                            .clickable { onPeriod(per) }
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                    ) {
                        Text(
                            per.label,
                            fontSize = 12.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (on) p.text else p.textSecondary,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        val subtitle = if (selectedIdx in series.indices) {
            formatBucketTooltip(series[selectedIdx], period)
        } else {
            "$totalCount ${if (totalCount == 1L) "task" else "tasks"}"
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                subtitle,
                fontSize = 12.sp,
                fontWeight = if (selectedIdx in series.indices) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selectedIdx in series.indices) Accent else p.textTertiary,
            )
            Text("max $maxCount", fontSize = 11.sp, color = p.textTertiary)
        }

        Spacer(Modifier.height(12.dp))

        if (series.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(150.dp), contentAlignment = Alignment.Center) {
                Text("No completion data yet", fontSize = 13.sp, color = p.textTertiary)
            }
        } else {
            val zeroColor = p.divider
            val baselineColor = p.divider
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(156.dp)
                    .pointerInput(series) {
                        detectTapGestures { offset ->
                            val idx = ((offset.x / size.width) * series.size).toInt().coerceIn(0, series.lastIndex)
                            selectedIdx = if (selectedIdx == idx) -1 else idx
                        }
                    },
            ) {
                val n = series.size
                val gap = if (n > 20) 2.dp.toPx() else 4.dp.toPx()
                val barW = ((size.width - gap * (n - 1)) / n).coerceAtLeast(2f)
                val chartH = size.height - 2.dp.toPx()
                val corner = CornerRadius(3.dp.toPx(), 3.dp.toPx())

                for (i in series.indices) {
                    val b = series[i]
                    val x = i * (barW + gap)
                    val isSel = i == selectedIdx
                    if (b.count <= 0L) {
                        val h = 2.dp.toPx()
                        drawRoundRect(
                            color = if (isSel) Accent else zeroColor,
                            topLeft = Offset(x, chartH - h),
                            size = Size(barW, h),
                            cornerRadius = corner,
                        )
                    } else {
                        val h = ((b.count.toFloat() / maxCount.toFloat()) * chartH).coerceAtLeast(4.dp.toPx())
                        drawRoundRect(
                            color = if (selectedIdx >= 0 && !isSel) Accent.copy(alpha = 0.45f) else Accent,
                            topLeft = Offset(x, chartH - h),
                            size = Size(barW, h),
                            cornerRadius = corner,
                        )
                    }
                }
                drawLine(
                    color = baselineColor,
                    start = Offset(0f, chartH),
                    end = Offset(size.width, chartH),
                    strokeWidth = 1.dp.toPx(),
                )
            }

            // X-axis labels (every 5th for daily, 2nd for weekly, every for monthly)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth()) {
                val every = when (period) {
                    StatsPeriod.DAILY -> 5
                    StatsPeriod.WEEKLY -> 2
                    StatsPeriod.MONTHLY -> 1
                }
                for (i in series.indices) {
                    val show = (series.size - 1 - i) % every == 0
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        if (show) {
                            Text(
                                formatBucketAxisLabel(series[i], period),
                                fontSize = 10.sp,
                                color = p.textTertiary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

private val monthShortFmt = DateTimeFormatter.ofPattern("MMM", Locale.getDefault())
private val monthYearFmt = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())
private val dayMonthShortFmt = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())

private fun parseBucketDate(date: String): LocalDate? = runCatching { LocalDate.parse(date.take(10)) }.getOrNull()

private fun formatBucketAxisLabel(b: ApiStatsBucket, period: StatsPeriod): String {
    val d = parseBucketDate(b.date) ?: return ""
    return when (period) {
        StatsPeriod.MONTHLY -> d.format(monthShortFmt).take(3)
        StatsPeriod.DAILY -> d.dayOfMonth.toString()
        StatsPeriod.WEEKLY -> "${d.monthValue}/${d.dayOfMonth}"
    }
}

private fun formatBucketTooltip(b: ApiStatsBucket, period: StatsPeriod): String {
    val d = parseBucketDate(b.date)
    val whenStr = when {
        d == null -> b.date
        period == StatsPeriod.MONTHLY -> d.format(monthYearFmt)
        else -> d.format(dayMonthShortFmt)
    }
    val unit = if (b.count == 1L) "task" else "tasks"
    return "$whenStr: ${b.count} $unit"
}

@Composable
private fun CompletionRateCard(stats: ApiUserStatistics) {
    val p = LocalExtra.current
    val r = stats.completionRate
    val rated = r.onTime + r.late
    val pct = if (rated > 0) "${(r.rate * 100.0).roundToInt()}%" else "–"
    val onTimeSweep = if (rated > 0) (r.onTime.toFloat() / rated.toFloat()) * 360f else 0f
    val lateSweep = if (rated > 0) 360f - onTimeSweep else 0f

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(p.card)
            .padding(16.dp),
    ) {
        Text("Completion Rate", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = p.text)
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            Box(Modifier.size(116.dp), contentAlignment = Alignment.Center) {
                val track = p.divider
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = Stroke(width = 12.dp.toPx(), cap = StrokeCap.Butt)
                    val inset = 6.dp.toPx()
                    val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
                    val topLeft = Offset(inset, inset)
                    drawArc(color = track, startAngle = 0f, sweepAngle = 360f, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)
                    if (lateSweep > 0f) {
                        drawArc(color = Q2, startAngle = -90f + onTimeSweep, sweepAngle = lateSweep, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)
                    }
                    if (onTimeSweep > 0f) {
                        drawArc(color = Q4, startAngle = -90f, sweepAngle = onTimeSweep, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)
                    }
                }
                Text(
                    pct,
                    style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = p.text, fontFeatureSettings = "tnum"),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LegendRow(Q4, "On time", r.onTime)
                LegendRow(Q2, "Late", r.late)
                LegendRow(p.textTertiary, "No due date", r.noDueDate)
            }
        }
    }
}

@Composable
private fun LegendRow(color: Color, label: String, count: Long) {
    val p = LocalExtra.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(8.dp))
        Text(label, fontSize = 13.sp, color = p.textSecondary, modifier = Modifier.weight(1f))
        Text(
            count.toString(),
            style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = p.text, fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun ByListCard(projects: List<ApiStatsProject>) {
    val p = LocalExtra.current
    val top = remember(projects) { projects.take(8) }
    val maxCount = remember(top) { (top.maxOfOrNull { it.count } ?: 0L).coerceAtLeast(1L) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(p.card)
            .padding(16.dp),
    ) {
        Text("By List", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = p.text)
        Spacer(Modifier.height(10.dp))
        if (top.isEmpty()) {
            Text("No completed tasks yet.", fontSize = 13.sp, color = p.textTertiary, modifier = Modifier.padding(vertical = 8.dp))
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (proj in top) {
                    val col = if (proj.hexColor.isNotBlank()) parseHex(proj.hexColor, Accent) else Accent
                    val frac = (proj.count.toFloat() / maxCount.toFloat()).coerceIn(0f, 1f)
                    Column {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                proj.title.ifBlank { "#${proj.projectId}" },
                                fontSize = 13.sp,
                                color = p.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                proj.count.toString(),
                                style = TextStyle(fontSize = 13.sp, color = p.textTertiary, fontFeatureSettings = "tnum"),
                            )
                        }
                        Spacer(Modifier.height(5.dp))
                        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(p.divider)) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(frac).clip(RoundedCornerShape(3.dp)).background(col))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScoringRulesDialog(score: ApiStatsScore, onDismiss: () -> Unit) {
    val p = LocalExtra.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("How scoring works") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                RuleRow("Completed task (+$RULE_COMPLETED)", "+${score.completionPoints}", Q4)
                RuleRow("On-time bonus (+$RULE_ON_TIME)", "+${score.onTimePoints}", Q4)
                RuleRow("Late completion (−$RULE_LATE)", "−${score.latePenalty}", Q2)
                RuleRow("Open overdue task (−$RULE_OVERDUE)", "−${score.overduePenalty}", PrioHigh)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Your score never drops below 0. Reaching Level ${score.level + 1} requires ${score.nextLevelScore} points.",
                    fontSize = 12.sp,
                    color = p.textTertiary,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done", color = Accent) } },
    )
}

@Composable
private fun RuleRow(label: String, value: String, valueColor: Color) {
    val p = LocalExtra.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 13.sp, color = p.text)
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = valueColor)
    }
}
