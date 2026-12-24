package org.opentick.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.opentick.android.data.ApiReminder
import org.opentick.android.ui.calendar.weekStartDay
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.util.MonthMode
import org.opentick.android.util.RepeatFields
import org.opentick.android.util.RepeatFreq
import org.opentick.android.util.RepeatPreset
import org.opentick.android.util.RepeatSpec
import org.opentick.android.util.describeRepeat
import org.opentick.android.util.formatLongDay
import org.opentick.android.util.nthLabel
import org.opentick.android.util.presetLabel
import org.opentick.android.util.presetSpec
import org.opentick.android.util.unitLabel
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * Reminders and repeat for the date sheet of a task (web DatePicker.vue).
 * [onApply] gets the new due date, the reminders and the repeat fields (null
 * when the repeat was left as it was, so legacy repeats survive a date change).
 */
class DateDetail(
    val reminders: List<ApiReminder>,
    val repeat: RepeatSpec?,
    /** What a picked reminder is relative to (util.reminderRelation): an event's start or end, else the due date. */
    val reminderRelativeTo: String = "due_date",
    /** The task's deadline mode as it applies (its own, else the setting); null hides the row. */
    val deadlineMode: Boolean? = null,
    /** Saves the deadline mode picked for the task. */
    val onDeadlineMode: (Boolean) -> Unit = {},
    val onApply: (due: Long?, reminders: List<ApiReminder>, repeat: RepeatFields?) -> Unit,
)

/** A row that opens a dropdown of choices, styled like the sheet's other rows. */
@Composable
internal fun <T> ChoiceRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    value: String,
    active: Boolean,
    choices: List<Pair<T, String>>,
    onChoice: (T) -> Unit,
) {
    val p = LocalExtra.current
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = 24.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.material3.Icon(icon, null, tint = p.textSecondary, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(16.dp))
            Text(title, Modifier.weight(1f), fontSize = 16.sp, color = p.text)
            Text(value, fontSize = 14.sp, color = if (active) Accent else p.textTertiary, maxLines = 1, modifier = Modifier.padding(start = 12.dp))
        }
        DropdownMenu(open, { open = false }, shape = RoundedCornerShape(16.dp), containerColor = p.card, modifier = Modifier.padding(horizontal = 8.dp)) {
            for ((v, label) in choices) DropdownMenuItem(text = { Text(label) }, onClick = { open = false; onChoice(v) })
        }
    }
}

/** What the Repeat row offers: the presets for this date, and Custom. */
internal fun repeatChoices(anchor: LocalDate): List<Pair<RepeatPreset?, String>> =
    RepeatPreset.entries.map { it to presetLabel(it, anchor) } + (null to "Custom…")

/**
 * The custom repeat editor (web RepeatEditor.vue): every n days/weeks/months/years,
 * weekdays or the monthly mode, after completion, and when it ends.
 */
@Composable
fun RepeatEditorDialog(spec: RepeatSpec?, anchor: LocalDate, onSave: (RepeatSpec) -> Unit, onDismiss: () -> Unit) {
    val p = LocalExtra.current
    val start = spec?.takeIf { it.raw == null } ?: RepeatSpec(spec?.freq ?: RepeatFreq.WEEKLY, afterCompletion = spec?.afterCompletion ?: false)
    var freq by remember { mutableStateOf(start.freq) }
    var interval by remember { mutableStateOf(start.interval.toString()) }
    var weekdays by remember { mutableStateOf(start.weekdays.ifEmpty { setOf(anchor.dayOfWeek.value) }) }
    var monthMode by remember { mutableStateOf(start.monthMode) }
    var afterCompletion by remember { mutableStateOf(start.afterCompletion) }
    var endKind by remember { mutableStateOf(if (start.count != null) 2 else if (start.until != null) 1 else 0) }
    var until by remember { mutableStateOf(start.until ?: anchor.plusMonths(1)) }
    var count by remember { mutableStateOf((start.count ?: 10).toString()) }
    var pickUntil by remember { mutableStateOf(false) }

    fun result() = RepeatSpec(
        freq = freq,
        interval = interval.toIntOrNull()?.coerceIn(1, 999) ?: 1,
        weekdays = if (freq == RepeatFreq.WEEKLY) weekdays else emptySet(),
        monthMode = if (freq == RepeatFreq.MONTHLY) monthMode else MonthMode.DAY,
        afterCompletion = afterCompletion,
        until = if (endKind == 1) until else null,
        count = if (endKind == 2) count.toIntOrNull()?.coerceIn(1, 99999) ?: 1 else null,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.card,
        title = { Text("Custom repeat") },
        confirmButton = { TextButton(onClick = { onSave(result()) }) { Text("OK", color = Accent, fontWeight = FontWeight.SemiBold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = p.textSecondary) } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Every", color = p.text)
                    Spacer(Modifier.width(10.dp))
                    OutlinedTextField(
                        interval, { v -> interval = v.filter { it.isDigit() }.take(3) },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(72.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    var unitMenu by remember { mutableStateOf(false) }
                    Box {
                        Text(
                            unitLabel(freq, interval.toIntOrNull() ?: 1), color = Accent, fontSize = 16.sp,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { unitMenu = true }.padding(8.dp),
                        )
                        DropdownMenu(unitMenu, { unitMenu = false }, containerColor = p.card) {
                            for (f in RepeatFreq.entries) DropdownMenuItem(text = { Text(unitLabel(f, interval.toIntOrNull() ?: 1)) }, onClick = { freq = f; unitMenu = false })
                        }
                    }
                }
                if (!afterCompletion && freq == RepeatFreq.WEEKLY) {
                    // Weekday chips in the user's week order.
                    val first = weekStartDay(0)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (i in 0 until 7) {
                            val d = first.plus(i.toLong())
                            val on = d.value in weekdays
                            Box(
                                Modifier.size(34.dp).clip(CircleShape).background(if (on) Accent else p.page)
                                    .clickable { weekdays = if (on) (weekdays - d.value).ifEmpty { weekdays } else weekdays + d.value },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(d.getDisplayName(TextStyle.NARROW, Locale.getDefault()), color = if (on) Color.White else p.text, fontSize = 13.sp)
                            }
                        }
                    }
                }
                if (!afterCompletion && freq == RepeatFreq.MONTHLY) {
                    for ((mode, label) in listOf(MonthMode.DAY to "On day ${anchor.dayOfMonth}", MonthMode.NTH to nthLabel(anchor), MonthMode.LAST to "On the last day")) {
                        Row(Modifier.fillMaxWidth().clickable { monthMode = mode }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(monthMode == mode, { monthMode = mode })
                            Text(label, color = p.text)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().clickable { afterCompletion = !afterCompletion }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(afterCompletion, { afterCompletion = it })
                    Text("Repeat after completion", color = p.text)
                }
                if (afterCompletion) Text("The next date counts from the day you complete the task.", fontSize = 12.sp, color = p.textTertiary)
                Text("Ends", fontSize = 13.sp, color = p.textTertiary, modifier = Modifier.padding(top = 4.dp))
                for ((k, label) in listOf(0 to "Never", 1 to "On ${formatLongDay(until)}", 2 to "After")) {
                    Row(Modifier.fillMaxWidth().clickable { endKind = k; if (k == 1) pickUntil = true }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(endKind == k, { endKind = k; if (k == 1) pickUntil = true })
                        Text(label, color = p.text)
                        if (k == 2) {
                            Spacer(Modifier.width(8.dp))
                            OutlinedTextField(
                                count, { v -> count = v.filter { it.isDigit() }.take(5); endKind = 2 },
                                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.width(84.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("times", color = p.text)
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(describeRepeat(result(), anchor), fontSize = 13.sp, color = Accent)
            }
        },
    )

    if (pickUntil) {
        var month by remember { mutableStateOf(java.time.YearMonth.from(until)) }
        AlertDialog(
            onDismissRequest = { pickUntil = false },
            containerColor = p.card,
            confirmButton = { TextButton(onClick = { pickUntil = false }) { Text("OK", color = Accent) } },
            text = { MonthPicker(month, until, { month = it }) { until = it; pickUntil = false } },
        )
    }
}

/** The label of the repeat row. */
internal fun repeatValue(spec: RepeatSpec?, anchor: LocalDate): String = describeRepeat(spec, anchor)

/** The preset spec for a choice, keeping "after completion" off as the presets are. */
internal fun choiceSpec(choice: RepeatPreset): RepeatSpec? = presetSpec(choice)
