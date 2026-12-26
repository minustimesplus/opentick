package org.opentick.android.ui.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.EventBusy
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.outlined.WbTwilight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.opentick.android.data.TaskEntity
import org.opentick.android.ui.Data
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.components.DueDateSheet
import org.opentick.android.ui.components.IconAction
import org.opentick.android.ui.components.LabelMenu
import org.opentick.android.ui.components.PRIORITIES
import org.opentick.android.ui.components.ProjectMenu
import org.opentick.android.ui.tasks.movedToDay
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.PrioHigh
import org.opentick.android.ui.theme.priorityColor
import org.opentick.android.util.startOfWeek
import org.opentick.android.util.today

/** Edits several picked tasks at once, like the web's batch panel. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BatchBar(vm: MainViewModel, data: Data, ids: Set<Long>, shown: List<TaskEntity>, modifier: Modifier = Modifier) {
    val p = LocalExtra.current
    val tasks = data.tasks.filter { it.id in ids }
    var pickDate by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var tagging by remember { mutableStateOf(false) }
    val t0 = today()
    val any = tasks.isNotEmpty()
    fun each(edit: (TaskEntity) -> TaskEntity) = tasks.forEach { vm.update(it.id, edit) }
    fun done() { vm.picked.value = null }
    val priority = tasks.map { minOf(it.priority, 3) }.distinct().singleOrNull()

    Column(modifier.fillMaxWidth().shadow(12.dp, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)).background(p.card).padding(top = 6.dp, bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${tasks.size} selected", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = p.text, modifier = Modifier.weight(1f))
            TextButton({ vm.picked.value = shown.map { it.id }.toSet() }) { Text("Select all", color = Accent) }
            IconButton(::done) { Icon(Icons.Outlined.Close, "Stop selecting", tint = p.icon) }
        }
        if (!any) return@Column
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            IconAction(Icons.Outlined.WbSunny, "Today") { each { it.movedToDay(t0) } }
            IconAction(Icons.Outlined.WbTwilight, "Tomorrow") { each { it.movedToDay(t0.plusDays(1)) } }
            IconAction(null, "Next week", text = "+7") { each { it.movedToDay(startOfWeek(t0).plusDays(7)) } }
            IconAction(Icons.Outlined.CalendarMonth, "Pick date") { pickDate = true }
            IconAction(Icons.Outlined.EventBusy, "Clear") { each { it.movedTo(null) } }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            for ((value, name) in PRIORITIES) IconAction(Icons.Filled.Flag, name, tint = priorityColor(value, p.prioNone), selected = priority == value) { each { it.copy(priority = value) } }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Box {
                IconAction(Icons.AutoMirrored.Outlined.DriveFileMove, "Move to") { moving = true }
                ProjectMenu(moving, data.projects, null, { pid -> each { it.copy(projectId = pid) } }, { moving = false })
            }
            Box {
                IconAction(Icons.Outlined.Sell, "Add tag") { tagging = true }
                LabelMenu(tagging, data.labels, emptyList(), { titles ->
                    tagging = false
                    vm.tagAll(tasks.map { it.id }, titles)
                }, { tagging = false })
            }
            IconAction(Icons.Outlined.DoneAll, "Complete") {
                vm.completeAll(tasks.filter { !it.done })
                done()
            }
            IconAction(Icons.Outlined.Delete, "Delete", tint = PrioHigh) {
                vm.deleteAll(tasks)
                done()
            }
        }
    }
    if (pickDate) DueDateSheet(tasks.firstOrNull()?.dueDate, { d -> each { it.movedTo(d) }; pickDate = false }, { pickDate = false })
}
