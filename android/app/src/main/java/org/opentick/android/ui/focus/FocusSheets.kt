package org.opentick.android.ui.focus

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.opentick.android.data.ApiFocusDay
import org.opentick.android.data.ApiFocusSession
import org.opentick.android.data.TaskEntity
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.components.PageHeader
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.PrioHigh
import org.opentick.android.ui.theme.Q4Green
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhiteNoiseSheet(
    selected: FocusSound,
    volume: Float,
    onSelect: (FocusSound) -> Unit,
    onVolume: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalExtra.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.card,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text("White Noise", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = p.text)
            Spacer(Modifier.height(4.dp))
            Text("Plays automatically while your focus timer is running.", fontSize = 13.sp, color = p.textTertiary)
            Spacer(Modifier.height(12.dp))

            for (s in FocusSound.entries) {
                val on = s == selected
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (on) Accent.copy(alpha = 0.12f) else Color.Transparent)
                        .clickable { onSelect(s) }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(s.emoji, fontSize = 18.sp)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        s.label,
                        fontSize = 15.sp,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (on) Accent else p.text,
                        modifier = Modifier.weight(1f),
                    )
                    if (on) Icon(Icons.Rounded.Check, null, tint = Accent, modifier = Modifier.size(19.dp))
                }
            }

            if (selected != FocusSound.NONE) {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Volume", fontSize = 13.sp, color = p.textSecondary, modifier = Modifier.width(64.dp))
                    Slider(
                        value = volume,
                        onValueChange = onVolume,
                        valueRange = 0.05f..1f,
                        colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent),
                        modifier = Modifier.weight(1f),
                    )
                    Text("${(volume * 100).toInt()}%", fontSize = 12.sp, color = p.textTertiary, modifier = Modifier.width(38.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskPickerSheet(
    tasks: List<TaskEntity>,
    selectedId: Long,
    onPick: (TaskEntity) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalExtra.current
    var query by remember { mutableStateOf("") }
    val filtered = remember(tasks, query) {
        val q = query.trim().lowercase()
        tasks.filter { q.isEmpty() || it.title.lowercase().contains(q) }.take(50)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.card,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Focus on Task", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = p.text, modifier = Modifier.weight(1f))
                if (selectedId != 0L) {
                    TextButton(onClick = onClear) { Text("Clear", color = p.textSecondary) }
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                leadingIcon = { Icon(Icons.Outlined.Search, null, tint = p.textTertiary) },
                placeholder = { Text("Search open tasks…") },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            if (filtered.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                    Text("No matching open tasks", fontSize = 14.sp, color = p.textTertiary)
                }
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(filtered, key = { it.id }) { task ->
                        val on = task.id == selectedId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (on) Accent.copy(alpha = 0.12f) else Color.Transparent)
                                .clickable { onPick(task) }
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                task.title,
                                fontSize = 15.sp,
                                color = if (on) Accent else p.text,
                                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (on) Icon(Icons.Rounded.Check, null, tint = Accent, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusStatsScreen(vm: MainViewModel) {
    val store = vm.focus
    val stats by store.stats.collectAsState()
    val sessions by store.sessions.collectAsState()
    val historyDays by store.historyDays.collectAsState()
    val loading by store.loading.collectAsState()
    val error by store.error.collectAsState()
    val data by vm.data.collectAsState()
    val p = LocalExtra.current

    var addingRecord by remember { mutableStateOf(false) }
    var editingNote by remember { mutableStateOf<ApiFocusSession?>(null) }
    var deleting by remember { mutableStateOf<ApiFocusSession?>(null) }

    LaunchedEffect(Unit) { store.load(historyDays) }

    val taskTitleByServerId = remember(data.tasks) {
        data.tasks.mapNotNull { t -> t.serverId?.let { it to t.title } }.toMap()
    }
    val zone = remember { ZoneId.systemDefault() }
    val grouped = remember(sessions, zone) {
        sessions.groupBy { s ->
            runCatching { Instant.parse(s.startTime).atZone(zone).toLocalDate() }.getOrNull() ?: LocalDate.now(zone)
        }.entries.sortedByDescending { it.key }
    }

    Column(Modifier.fillMaxSize().background(p.page)) {
        PageHeader(
            "Focus Records",
            onBack = vm::back,
            actions = {
                IconButton(onClick = { addingRecord = true }) {
                    Icon(Icons.Rounded.Add, "Add focus record", tint = p.icon, modifier = Modifier.size(26.dp))
                }
            },
        )

        PullToRefreshBox(
            isRefreshing = loading,
            onRefresh = { store.load(historyDays) },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().navigationBarsPadding(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (error != null) {
                    item(key = "err") {
                        Text(error!!, fontSize = 13.sp, color = PrioHigh, modifier = Modifier.padding(horizontal = 4.dp))
                    }
                }

                // 2x2 overview tiles
                item(key = "overview") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FocusMetricTile((stats?.todayPomos ?: 0L).toString(), "Today's Pomos", Modifier.weight(1f))
                            FocusMetricTile(formatFocusMinutes(stats?.todayFocusMinutes ?: 0L), "Today's Focus", Modifier.weight(1f), Accent)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FocusMetricTile((stats?.totalPomos ?: 0L).toString(), "Total Pomos", Modifier.weight(1f))
                            FocusMetricTile(formatFocusMinutes(stats?.totalFocusMinutes ?: 0L), "Total Focus", Modifier.weight(1f))
                        }
                    }
                }

                // 7d / 30d history bar chart
                item(key = "chart") {
                    FocusHistoryChartCard(
                        days = stats?.history.orEmpty(),
                        rangeDays = historyDays,
                        onRange = { store.load(it) },
                    )
                }

                // Records header
                item(key = "records-title") {
                    Text(
                        "Recent Records",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.textSecondary,
                        modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                    )
                }

                if (grouped.isEmpty()) {
                    item(key = "empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(p.card)
                                .padding(vertical = 28.dp, horizontal = 20.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("No focus sessions recorded yet.", fontSize = 14.sp, color = p.textTertiary)
                        }
                    }
                } else {
                    for ((day, list) in grouped) {
                        item(key = "day-$day") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(p.card),
                            ) {
                                Text(
                                    day.format(focusDayHeaderFmt),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = p.textTertiary,
                                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
                                )
                                list.forEachIndexed { idx, rec ->
                                    if (idx > 0) HorizontalDivider(Modifier.padding(start = 16.dp), color = p.divider)
                                    FocusRecordRow(
                                        rec = rec,
                                        taskTitle = if (rec.taskId > 0) taskTitleByServerId[rec.taskId] else null,
                                        zone = zone,
                                        onEditNote = { editingNote = rec },
                                        onDelete = { deleting = rec },
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    if (addingRecord) {
        AddFocusRecordSheet(
            onDismiss = { addingRecord = false },
            onSave = { mode, minutes, note, done ->
                val endMs = System.currentTimeMillis()
                val startMs = endMs - minutes * 60_000L
                store.recordSession(
                    CompletedFocusSession(
                        mode = mode,
                        taskServerId = 0L,
                        startTimeMs = startMs,
                        endTimeMs = endMs,
                        durationSeconds = minutes * 60L,
                        note = note.trim(),
                    ),
                ) { ok ->
                    done()
                    if (ok) addingRecord = false
                }
            },
        )
    }

    editingNote?.let { rec ->
        var draft by remember(rec.id) { mutableStateOf(rec.note) }
        AlertDialog(
            onDismissRequest = { editingNote = null },
            title = { Text("Focus Note") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= 2000) draft = it },
                    placeholder = { Text("What did you work on?") },
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    store.updateNote(rec.id, draft.trim())
                    editingNote = null
                }) { Text("Save", color = Accent) }
            },
            dismissButton = { TextButton(onClick = { editingNote = null }) { Text("Cancel") } },
        )
    }

    deleting?.let { rec ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete focus record?") },
            text = { Text("Remove this ${formatFocusMinutes(rec.duration / 60)} session from your history?") },
            confirmButton = {
                TextButton(onClick = {
                    store.deleteSession(rec.id)
                    deleting = null
                }) { Text("Delete", color = PrioHigh) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

private val focusDayHeaderFmt = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault())
private val focusTimeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())

@Composable
private fun FocusMetricTile(value: String, label: String, modifier: Modifier = Modifier, valueColor: Color? = null) {
    val p = LocalExtra.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(p.card)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(
            value,
            style = TextStyle(fontSize = 23.sp, fontWeight = FontWeight.Bold, color = valueColor ?: p.text, fontFeatureSettings = "tnum"),
        )
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 12.sp, color = p.textTertiary)
    }
}

@Composable
private fun FocusHistoryChartCard(
    days: List<ApiFocusDay>,
    rangeDays: Int,
    onRange: (Int) -> Unit,
) {
    val p = LocalExtra.current
    val maxMin = remember(days) { (days.maxOfOrNull { it.focusMinutes } ?: 0L).coerceAtLeast(30L) }
    var selectedIdx by remember(days) { mutableIntStateOf(-1) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(p.card)
            .padding(16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Focus Trend", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = p.text)
            Row(Modifier.clip(RoundedCornerShape(8.dp)).background(p.page).padding(2.dp)) {
                for (d in listOf(7, 30)) {
                    val on = rangeDays == d
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (on) p.card else Color.Transparent)
                            .clickable { onRange(d) }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("${d}d", fontSize = 12.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on) p.text else p.textSecondary)
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        val subtitle = if (selectedIdx in days.indices) {
            val b = days[selectedIdx]
            "${b.date}: ${formatFocusMinutes(b.focusMinutes)} · ${b.pomos} pomos"
        } else {
            val sum = days.sumOf { it.focusMinutes }
            "${formatFocusMinutes(sum)} in last $rangeDays days"
        }
        Text(subtitle, fontSize = 12.sp, color = if (selectedIdx in days.indices) Accent else p.textTertiary)
        Spacer(Modifier.height(12.dp))

        if (days.isNotEmpty()) {
            val zeroColor = p.divider
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(132.dp)
                    .pointerInput(days) {
                        detectTapGestures { offset ->
                            val idx = ((offset.x / size.width) * days.size).toInt().coerceIn(0, days.lastIndex)
                            selectedIdx = if (selectedIdx == idx) -1 else idx
                        }
                    },
            ) {
                val n = days.size
                val gap = if (n > 14) 2.dp.toPx() else 6.dp.toPx()
                val barW = ((size.width - gap * (n - 1)) / n).coerceAtLeast(2f)
                val chartH = size.height - 2.dp.toPx()
                val corner = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                for (i in days.indices) {
                    val b = days[i]
                    val x = i * (barW + gap)
                    val isSel = i == selectedIdx
                    if (b.focusMinutes <= 0L) {
                        val h = 2.dp.toPx()
                        drawRoundRect(if (isSel) Accent else zeroColor, Offset(x, chartH - h), Size(barW, h), corner)
                    } else {
                        val h = ((b.focusMinutes.toFloat() / maxMin.toFloat()) * chartH).coerceAtLeast(4.dp.toPx())
                        drawRoundRect(
                            if (selectedIdx >= 0 && !isSel) Accent.copy(alpha = 0.45f) else Accent,
                            Offset(x, chartH - h),
                            Size(barW, h),
                            corner,
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth()) {
                val every = if (days.size <= 7) 1 else 5
                for (i in days.indices) {
                    val show = (days.size - 1 - i) % every == 0
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        if (show) {
                            val d = runCatching { LocalDate.parse(days[i].date) }.getOrNull()
                            val lbl = if (d == null) "" else if (days.size <= 7) d.dayOfWeek.name.take(1) else d.dayOfMonth.toString()
                            Text(lbl, fontSize = 10.sp, color = p.textTertiary, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FocusRecordRow(
    rec: ApiFocusSession,
    taskTitle: String?,
    zone: ZoneId,
    onEditNote: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = LocalExtra.current
    val range = remember(rec.startTime, rec.endTime, zone) {
        val s = runCatching { Instant.parse(rec.startTime).atZone(zone).format(focusTimeFmt) }.getOrDefault("")
        val e = runCatching { Instant.parse(rec.endTime).atZone(zone).format(focusTimeFmt) }.getOrDefault("")
        if (s.isNotBlank() && e.isNotBlank()) "$s – $e" else s
    }
    val isPomo = rec.type == FocusMode.POMO.key
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(10.dp).clip(CircleShape).background(if (isPomo) Accent else Q4Green),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    formatFocusMinutes(rec.duration / 60),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = p.text,
                )
                Text(if (isPomo) "Pomo" else "Stopwatch", fontSize = 12.sp, color = if (isPomo) Accent else Q4Green)
                if (range.isNotBlank()) Text(range, fontSize = 12.sp, color = p.textTertiary)
            }
            if (!taskTitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(taskTitle, fontSize = 13.sp, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (rec.note.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(rec.note, fontSize = 12.sp, color = p.textTertiary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(onClick = onEditNote, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Outlined.Edit, "Edit note", tint = p.textTertiary, modifier = Modifier.size(18.dp))
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Outlined.Delete, "Delete record", tint = p.textTertiary, modifier = Modifier.size(18.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddFocusRecordSheet(
    onDismiss: () -> Unit,
    onSave: (mode: FocusMode, minutes: Int, note: String, done: () -> Unit) -> Unit,
) {
    val p = LocalExtra.current
    var mode by remember { mutableStateOf(FocusMode.POMO) }
    var minutes by remember { mutableIntStateOf(25) }
    var note by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.card,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Add Focus Record", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = p.text)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.page).padding(3.dp)) {
                for (m in FocusMode.entries) {
                    val on = mode == m
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (on) p.card else Color.Transparent)
                            .clickable { mode = m }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(m.label, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on) p.text else p.textSecondary)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Duration", fontSize = 15.sp, color = p.text, modifier = Modifier.weight(1f))
                TextButton(onClick = { minutes = (minutes - 5).coerceIn(5, 180) }) { Text("−", fontSize = 18.sp, color = Accent) }
                Text("$minutes min", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = p.text)
                TextButton(onClick = { minutes = (minutes + 5).coerceIn(5, 180) }) { Text("+", fontSize = 18.sp, color = Accent) }
            }
            OutlinedTextField(
                value = note,
                onValueChange = { if (it.length <= 2000) note = it },
                placeholder = { Text("Note (optional)") },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(enabled = !saving, onClick = onDismiss) { Text("Cancel", color = p.textSecondary) }
                Spacer(Modifier.width(8.dp))
                Button(
                    enabled = !saving,
                    onClick = {
                        saving = true
                        onSave(mode, minutes, note) { saving = false }
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent),
                ) {
                    Text(if (saving) "Saving…" else "Save", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
