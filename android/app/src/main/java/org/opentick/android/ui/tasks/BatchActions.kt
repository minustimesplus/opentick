package org.opentick.android.ui.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.opentick.android.data.ProjectEntity
import org.opentick.android.ui.components.ListIcon
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.PrioHigh
import org.opentick.android.ui.theme.PrioLow
import org.opentick.android.ui.theme.PrioMedium
import org.opentick.android.ui.theme.parseHex
import org.opentick.android.util.allDayMillis
import org.opentick.android.util.splitEmoji
import org.opentick.android.util.today

/** Presets for creating saved filters on mobile without memorizing Vikunja filter syntax. */
enum class FilterPreset(val label: String, val query: String) {
    HIGH_PRIORITY("High Priority", "done = false && priority >= 3"),
    OVERDUE("Overdue", "done = false && due_date < now/d"),
    THIS_WEEK("Due This Week", "done = false && due_date >= now/d && due_date <= now/d+7d"),
    NO_DATE("No Due Date", "done = false && due_date = null"),
    FAVORITES("Pinned / Favorite", "done = false && is_favorite = true");
}

/** Pure selection toggle helper for multi-select batch mode. */
fun toggleSelection(current: Set<Long>, id: Long): Set<Long> =
    if (id in current) current - id else current + id

@Composable
fun BatchSelectionHeader(
    selectedCount: Int,
    totalCount: Int,
    onClose: () -> Unit,
    onSelectAllToggle: () -> Unit,
) {
    val p = LocalExtra.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(64.dp)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose) {
            Icon(Icons.Outlined.Close, "Exit selection", tint = p.icon)
        }
        Spacer(Modifier.width(6.dp))
        Text(
            "$selectedCount selected",
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = p.text,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onSelectAllToggle) {
            Text(
                if (selectedCount >= totalCount && totalCount > 0) "Clear" else "Select All",
                color = p.accent,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatchActionBar(
    selectedCount: Int,
    projects: List<ProjectEntity>,
    onComplete: () -> Unit,
    onDueDate: (Long?) -> Unit,
    onPriority: (Int) -> Unit,
    onMove: (Long) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalExtra.current
    var pickingDate by remember { mutableStateOf(false) }
    var pickingPriority by remember { mutableStateOf(false) }
    var pickingList by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    val enabled = selectedCount > 0

    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        shape = RoundedCornerShape(18.dp),
        color = p.card,
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            BatchIconAction(Icons.Outlined.CheckCircle, "Done", enabled, p.accent) { onComplete() }
            BatchIconAction(Icons.Outlined.CalendarToday, "Date", enabled, p.icon) { pickingDate = true }
            BatchIconAction(Icons.Outlined.Flag, "Priority", enabled, p.icon) { pickingPriority = true }
            BatchIconAction(Icons.AutoMirrored.Outlined.DriveFileMove, "Move", enabled, p.icon) { pickingList = true }
            BatchIconAction(Icons.Outlined.Delete, "Delete", enabled, PrioHigh) { confirmingDelete = true }
        }
    }

    if (pickingDate) {
        ModalBottomSheet(
            onDismissRequest = { pickingDate = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = p.card,
        ) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                Text("Set Due Date ($selectedCount)", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = p.text)
                Spacer(Modifier.height(10.dp))
                val t = today()
                val opts = listOf(
                    "Today" to allDayMillis(t),
                    "Tomorrow" to allDayMillis(t.plusDays(1)),
                    "Next Week" to allDayMillis(t.plusDays(7)),
                    "No Date" to null,
                )
                for ((label, ms) in opts) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                            pickingDate = false
                            onDueDate(ms)
                        }.padding(horizontal = 12.dp, vertical = 13.dp),
                    ) {
                        Text(label, fontSize = 15.sp, color = p.text)
                    }
                }
            }
        }
    }

    if (pickingPriority) {
        ModalBottomSheet(
            onDismissRequest = { pickingPriority = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = p.card,
        ) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                Text("Set Priority ($selectedCount)", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = p.text)
                Spacer(Modifier.height(10.dp))
                val opts = listOf(
                    Triple(3, "High", PrioHigh),
                    Triple(2, "Medium", PrioMedium),
                    Triple(1, "Low", PrioLow),
                    Triple(0, "None", p.prioNone),
                )
                for ((prio, label, col) in opts) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                            pickingPriority = false
                            onPriority(prio)
                        }.padding(horizontal = 12.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.Flag, null, tint = col, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(label, fontSize = 15.sp, color = p.text)
                    }
                }
            }
        }
    }

    if (pickingList) {
        ModalBottomSheet(
            onDismissRequest = { pickingList = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = p.card,
        ) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                Text("Move to List ($selectedCount)", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = p.text)
                Spacer(Modifier.height(10.dp))
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp)) {
                    items(projects, key = { it.id }) { proj ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                                pickingList = false
                                onMove(proj.id)
                            }.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ListIcon(
                                proj.title,
                                size = 20.dp,
                                tint = if (proj.hexColor.isNotBlank()) parseHex(proj.hexColor, p.accent) else p.icon,
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(splitEmoji(proj.title).second, fontSize = 15.sp, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }

    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Delete $selectedCount ${if (selectedCount == 1) "task" else "tasks"}?") },
            text = { Text("Selected tasks will be moved to Trash.") },
            confirmButton = {
                TextButton(onClick = { confirmingDelete = false; onDelete() }) {
                    Text("Delete", color = PrioHigh)
                }
            },
            dismissButton = { TextButton(onClick = { confirmingDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun BatchIconAction(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    tint: Color,
    onClick: () -> Unit,
) {
    val p = LocalExtra.current
    val col = if (enabled) tint else p.textTertiary.copy(alpha = 0.5f)
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, label, tint = col, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 11.sp, color = col)
    }
}
