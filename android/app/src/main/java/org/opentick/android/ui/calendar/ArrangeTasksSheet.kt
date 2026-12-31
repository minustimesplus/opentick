package org.opentick.android.ui.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.opentick.android.data.TaskEntity
import org.opentick.android.ui.Data
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.Overdue
import org.opentick.android.ui.theme.parseHex
import org.opentick.android.ui.theme.priorityColor
import org.opentick.android.util.allDayMillis
import org.opentick.android.util.atTimeMillis
import org.opentick.android.util.toLocalDate
import org.opentick.android.util.today
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ArrangeLists(
    val overdue: List<TaskEntity>,
    val unscheduled: List<TaskEntity>,
) {
    val total: Int get() = overdue.size + unscheduled.size
}

data class ScheduleBlock(
    val startDate: Long?,
    val endDate: Long?,
    val dueDate: Long,
)

/**
 * Splits open tasks into Overdue (due before [today]) and Unscheduled (no due or start date),
 * optionally filtered by [query]. Pure and JVM-testable.
 */
fun arrangeTaskLists(tasks: List<TaskEntity>, today: LocalDate, query: String = ""): ArrangeLists {
    val q = query.trim().lowercase(Locale.getDefault())
    val open = tasks.filter { !it.done && (q.isEmpty() || it.title.lowercase(Locale.getDefault()).contains(q)) }
    val overdue = open
        .filter { t -> t.dueDate != null && t.dueDate.toLocalDate().isBefore(today) }
        .sortedWith(compareBy<TaskEntity> { it.dueDate }.thenByDescending { it.priority }.thenBy { it.title.lowercase(Locale.getDefault()) })
    val unscheduled = open
        .filter { it.dueDate == null && it.startDate == null }
        .sortedWith(compareByDescending<TaskEntity> { it.priority }.thenBy { it.title.lowercase(Locale.getDefault()) })
    return ArrangeLists(overdue = overdue, unscheduled = unscheduled)
}

/**
 * Builds the task date patch for scheduling onto [date], either all-day (when [startTime] or
 * [durationMinutes] is null) or as a timed calendar block clamped within [date].
 */
fun scheduleTaskBlock(date: LocalDate, startTime: LocalTime?, durationMinutes: Int?): ScheduleBlock {
    if (startTime == null || durationMinutes == null || durationMinutes <= 0) {
        return ScheduleBlock(startDate = null, endDate = null, dueDate = allDayMillis(date))
    }
    val startMin = startTime.hour * 60 + startTime.minute
    val endMin = (startMin + durationMinutes).coerceAtMost(23 * 60 + 59)
    val endTime = LocalTime.of(endMin / 60, endMin % 60)
    val startMs = atTimeMillis(date, startTime)
    val endMs = atTimeMillis(date, endTime)
    return ScheduleBlock(startDate = startMs, endDate = maxOf(endMs, startMs + 15 * 60_000L), dueDate = startMs)
}

private val sheetDateFmt = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault())
private val slotTimeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

/**
 * Compact sheet shown when tapping an empty timeline slot: lets the user either create a new
 * task at that exact time or schedule an existing unscheduled/overdue task into the slot.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SlotActionSheet(
    date: LocalDate,
    time: LocalTime,
    unscheduledCount: Int,
    onNewTask: () -> Unit,
    onScheduleExisting: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalExtra.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = p.card) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Schedule, null, tint = p.accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    "${date.format(sheetDateFmt)} · ${time.format(slotTimeFmt)}",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = p.text,
                )
            }
            Spacer(Modifier.height(14.dp))
            SlotOptionRow(
                icon = Icons.Outlined.Add,
                title = "New Task at ${time.format(slotTimeFmt)}",
                subtitle = "Create a new task scheduled for this time slot",
                tint = p.accent,
                onClick = { onDismiss(); onNewTask() },
            )
            Spacer(Modifier.height(10.dp))
            SlotOptionRow(
                icon = Icons.Outlined.EventAvailable,
                title = "Schedule Existing Task",
                subtitle = if (unscheduledCount > 0) "$unscheduledCount overdue or unscheduled tasks available" else "Pick an open task to place in this slot",
                tint = p.accent,
                onClick = { onDismiss(); onScheduleExisting() },
            )
            Spacer(Modifier.height(22.dp))
        }
    }
}

@Composable
private fun SlotOptionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    tint: Color,
    onClick: () -> Unit,
) {
    val p = LocalExtra.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = p.page,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).clip(CircleShape).background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = p.text)
                Text(subtitle, fontSize = 12.sp, color = p.textSecondary)
            }
        }
    }
}

/**
 * TickTick-style "Arrange Tasks" sheet: browse overdue and unscheduled tasks and time-block them
 * onto any calendar day or time slot with a single tap.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArrangeTasksSheet(
    data: Data,
    initialDate: LocalDate,
    initialTime: LocalTime? = null,
    onSchedule: (TaskEntity, ScheduleBlock) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalExtra.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var targetDate by remember(initialDate) { mutableStateOf(initialDate) }
    var selectedTime by remember(initialTime) { mutableStateOf(initialTime) }
    var durationMin by remember(initialTime) { mutableStateOf<Int?>(if (initialTime != null) 60 else null) }
    var query by remember { mutableStateOf("") }

    val lists = remember(data.tasks, query) { arrangeTaskLists(data.tasks, today(), query) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = p.card) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Arrange Tasks", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = p.text)
                    Text("Tap a task to schedule it onto your calendar", fontSize = 12.sp, color = p.textSecondary)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, "Close", tint = p.icon)
                }
            }

            Spacer(Modifier.height(10.dp))

            // Date selector bar
            Surface(shape = RoundedCornerShape(14.dp), color = p.page, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { targetDate = targetDate.minusDays(1) }) {
                        Icon(Icons.Outlined.ChevronLeft, "Previous day", tint = p.icon)
                    }
                    Row(
                        Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { targetDate = today() }.padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.CalendarToday, null, tint = p.accent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        val label = when (targetDate) {
                            today() -> "Today · ${targetDate.format(sheetDateFmt)}"
                            today().plusDays(1) -> "Tomorrow · ${targetDate.format(sheetDateFmt)}"
                            else -> targetDate.format(sheetDateFmt)
                        }
                        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = p.text)
                    }
                    IconButton(onClick = { targetDate = targetDate.plusDays(1) }) {
                        Icon(Icons.Outlined.ChevronRight, "Next day", tint = p.icon)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Time & duration presets
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val chipColors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = p.accent.copy(alpha = 0.16f),
                    selectedLabelColor = p.accent,
                )
                if (selectedTime != null) {
                    FilterChip(
                        selected = durationMin == null,
                        onClick = { durationMin = null },
                        label = { Text("All day") },
                        colors = chipColors,
                    )
                    for ((mins, label) in listOf(30 to "${selectedTime!!.format(slotTimeFmt)} · 30m", 60 to "${selectedTime!!.format(slotTimeFmt)} · 1h", 120 to "${selectedTime!!.format(slotTimeFmt)} · 2h")) {
                        FilterChip(
                            selected = durationMin == mins,
                            onClick = { durationMin = mins },
                            label = { Text(label) },
                            colors = chipColors,
                        )
                    }
                } else {
                    FilterChip(
                        selected = durationMin == null,
                        onClick = { selectedTime = null; durationMin = null },
                        label = { Text("All day") },
                        colors = chipColors,
                    )
                    for ((t, label) in listOf(LocalTime.of(9, 0) to "09:00 (1h)", LocalTime.of(14, 0) to "14:00 (1h)", LocalTime.of(18, 0) to "18:00 (1h)")) {
                        FilterChip(
                            selected = selectedTime == t && durationMin == 60,
                            onClick = { selectedTime = t; durationMin = 60 },
                            label = { Text(label) },
                            colors = chipColors,
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search tasks…", fontSize = 14.sp) },
                leadingIcon = { Icon(Icons.Outlined.Search, null, modifier = Modifier.size(18.dp)) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(10.dp))

            if (lists.total == 0) {
                Box(Modifier.fillMaxWidth().padding(vertical = 36.dp), contentAlignment = Alignment.Center) {
                    Text(
                        if (query.isBlank()) "All open tasks are already scheduled!" else "No matching tasks",
                        color = p.textSecondary,
                        fontSize = 14.sp,
                    )
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (lists.overdue.isNotEmpty()) {
                        item(key = "hdr_overdue") {
                            SectionLabel("Overdue", lists.overdue.size, Overdue)
                        }
                        items(lists.overdue, key = { "ov_${it.id}" }) { task ->
                            ArrangeTaskRow(
                                task = task,
                                projectName = data.projectMap[task.projectId]?.title,
                                projectColor = data.projectMap[task.projectId]?.hexColor,
                                overdue = true,
                                onSchedule = {
                                    onSchedule(task, scheduleTaskBlock(targetDate, selectedTime, durationMin))
                                },
                            )
                        }
                    }
                    if (lists.unscheduled.isNotEmpty()) {
                        item(key = "hdr_unscheduled") {
                            SectionLabel("No Date", lists.unscheduled.size, p.textSecondary)
                        }
                        items(lists.unscheduled, key = { "un_${it.id}" }) { task ->
                            ArrangeTaskRow(
                                task = task,
                                projectName = data.projectMap[task.projectId]?.title,
                                projectColor = data.projectMap[task.projectId]?.hexColor,
                                overdue = false,
                                onSchedule = {
                                    onSchedule(task, scheduleTaskBlock(targetDate, selectedTime, durationMin))
                                },
                            )
                        }
                    }
                    item(key = "pad_bottom") { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(title: String, count: Int, tint: Color) {
    Row(Modifier.padding(top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = tint)
        Spacer(Modifier.width(6.dp))
        Text("$count", fontSize = 11.sp, color = tint.copy(alpha = 0.75f))
    }
}

@Composable
private fun ArrangeTaskRow(
    task: TaskEntity,
    projectName: String?,
    projectColor: String?,
    overdue: Boolean,
    onSchedule: () -> Unit,
) {
    val p = LocalExtra.current
    val prioColor = priorityColor(task.priority, p.icon)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = p.page,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onSchedule),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(prioColor))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    task.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = p.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!projectName.isNullOrBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val dot = projectColor?.takeIf { it.isNotBlank() }?.let { parseHex(it) } ?: p.accent
                            Box(Modifier.size(6.dp).clip(CircleShape).background(dot))
                            Spacer(Modifier.width(4.dp))
                            Text(projectName, fontSize = 11.sp, color = p.textSecondary, maxLines = 1)
                        }
                    }
                    if (overdue && task.dueDate != null) {
                        Text(
                            "Due ${task.dueDate.toLocalDate().format(sheetDateFmt)}",
                            fontSize = 11.sp,
                            color = Overdue,
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(p.accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.EventAvailable, "Schedule", tint = p.accent, modifier = Modifier.size(18.dp))
            }
        }
    }
}
