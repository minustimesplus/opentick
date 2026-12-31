package org.opentick.android.ui.tasks

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.opentick.android.data.SyncState
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.components.PageHeader
import org.opentick.android.ui.components.TaskRow
import org.opentick.android.ui.stats.effectiveWeekStartDay
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.parseHex
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SummaryScreen(vm: MainViewModel, snackbar: SnackbarHostState, onMenu: () -> Unit) {
    val data by vm.data.collectAsState()
    val sync by vm.syncState.collectAsState()
    val weekStartPref by vm.prefs.weekStart.collectAsState()
    val p = LocalExtra.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var range by rememberSaveable { mutableStateOf(SummaryRange.TODAY) }
    var groupBy by rememberSaveable { mutableStateOf(SummaryGroupBy.DATE) }
    var includeCompleted by rememberSaveable { mutableStateOf(true) }
    var includeWontDo by rememberSaveable { mutableStateOf(false) }
    var includeUndone by rememberSaveable { mutableStateOf(true) }

    val statuses = remember(includeCompleted, includeWontDo, includeUndone) {
        buildSet {
            if (includeCompleted) add(SummaryStatus.COMPLETED)
            if (includeWontDo) add(SummaryStatus.WONT_DO)
            if (includeUndone) add(SummaryStatus.UNDONE)
        }
    }
    val today = remember { LocalDate.now() }
    val weekStart = remember(weekStartPref) { effectiveWeekStartDay(weekStartPref) }
    val (start, end) = remember(range, today, weekStart) { summaryRangeBounds(range, today, weekStart) }
    val entries = remember(data.tasks, start, end, statuses) { summaryEntries(data.tasks, start, end, statuses) }
    val groups = remember(entries, groupBy, data) { groupSummaryEntries(entries, groupBy, data) }

    fun copyMarkdown() {
        val md = formatSummaryMarkdown(range, start, end, groups, groupBy, data)
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("OpenTick Summary", md))
        scope.launch { snackbar.showSnackbar("Copied summary as Markdown") }
    }

    Column(Modifier.fillMaxSize().background(p.page)) {
        PageHeader(
            "Summary",
            onMenu = onMenu,
            actions = {
                IconButton(onClick = { groupBy = if (groupBy == SummaryGroupBy.DATE) SummaryGroupBy.LIST else SummaryGroupBy.DATE }) {
                    Icon(Icons.Outlined.ViewAgenda, "Toggle grouping", tint = p.icon, modifier = Modifier.size(23.dp))
                }
                IconButton(onClick = ::copyMarkdown) {
                    Icon(Icons.Outlined.ContentCopy, "Copy as Markdown", tint = p.icon, modifier = Modifier.size(22.dp))
                }
            },
        )

        // Range pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (r in SummaryRange.entries) {
                val on = r == range
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (on) Accent else p.card)
                        .clickable { range = r }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(
                        r.label,
                        fontSize = 13.sp,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (on) Color.White else p.textSecondary,
                    )
                }
            }
        }

        // Date range subtitle + status filter chips + group pill
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SummaryToggleChip("Completed", includeCompleted) { includeCompleted = !includeCompleted }
            SummaryToggleChip("Won't Do", includeWontDo) { includeWontDo = !includeWontDo }
            SummaryToggleChip("Undone", includeUndone) { includeUndone = !includeUndone }
            Spacer(Modifier.width(4.dp))
            Text(
                "${formatSummaryRangeDates(start, end)} · ${entries.size}",
                fontSize = 12.sp,
                color = p.textTertiary,
            )
        }

        PullToRefreshBox(
            isRefreshing = sync is SyncState.Running,
            onRefresh = { vm.sync() },
            modifier = Modifier.fillMaxSize(),
        ) {
            if (groups.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No tasks in this summary", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = p.text)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Try another date range or toggle the status filters above.",
                            fontSize = 14.sp,
                            color = p.textSecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(groups, key = { it.key }) { g ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(p.card),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp, top = 14.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (g.emoji != null) {
                                    Text(g.emoji, fontSize = 15.sp, modifier = Modifier.padding(end = 8.dp))
                                } else if (!g.hexColor.isNullOrBlank()) {
                                    Box(
                                        Modifier
                                            .padding(end = 8.dp)
                                            .size(9.dp)
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(parseHex(g.hexColor, Accent)),
                                    )
                                }
                                Text(
                                    g.title,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = p.text,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(g.entries.size.toString(), fontSize = 13.sp, color = p.count)
                            }
                            g.entries.forEachIndexed { idx, entry ->
                                if (idx > 0) HorizontalDivider(Modifier.padding(start = 52.dp), color = p.divider)
                                val proj = data.projectMap[entry.task.projectId]
                                val labels = entry.task.labelIdList.mapNotNull { data.labelMap[it] }
                                TaskRow(
                                    task = entry.task,
                                    project = proj,
                                    labels = labels,
                                    showProject = groupBy == SummaryGroupBy.DATE,
                                    onToggle = { vm.toggleDone(entry.task) },
                                    onClick = { vm.openTaskId.value = entry.task.id },
                                    onDelete = { vm.delete(entry.task) },
                                    onLongClick = { vm.actionsTaskId.value = entry.task.id },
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

@Composable
private fun SummaryToggleChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val p = LocalExtra.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) Accent.copy(alpha = 0.14f) else p.card)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) Accent else p.textSecondary,
        )
    }
}
