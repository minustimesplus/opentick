package org.opentick.android.ui.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.mapNotNull
import org.opentick.android.data.AccountMode
import org.opentick.android.data.ApiTask
import org.opentick.android.data.ProjectEntity
import org.opentick.android.data.TaskEntity
import org.opentick.android.data.closedTasks
import org.opentick.android.data.filter
import org.opentick.android.data.parseServerDate
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.components.OtCard
import org.opentick.android.ui.components.PageHeader
import org.opentick.android.ui.components.PickChip
import org.opentick.android.ui.components.TaskCheckbox
import org.opentick.android.ui.habits.HabitsStore.Companion.errorText
import org.opentick.android.ui.settings.SelectRow
import org.opentick.android.ui.tasks.SummaryScreen
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.util.formatLongDay
import org.opentick.android.util.splitEmoji
import org.opentick.android.util.startOfWeek
import org.opentick.android.util.toLocalDate
import org.opentick.android.util.toMillis
import org.opentick.android.util.today

// The Summary smart list: what was done (and left undone) over a period, by
// day or by list, to copy as Markdown. Ported from web SummaryView.vue.

enum class SummaryRange(val title: String) {
    TODAY("Today"), YESTERDAY("Yesterday"), THIS_WEEK("This Week"), LAST_WEEK("Last Week"), THIS_MONTH("This Month"), LAST_MONTH("Last Month");

    /** The first day, and the day after the last one. */
    fun days(today: LocalDate, weekStart: LocalDate = startOfWeek(today)): Pair<LocalDate, LocalDate> = when (this) {
        TODAY -> today to today.plusDays(1)
        YESTERDAY -> today.minusDays(1) to today
        THIS_WEEK -> weekStart to weekStart.plusDays(7)
        LAST_WEEK -> weekStart.minusDays(7) to weekStart
        THIS_MONTH -> today.withDayOfMonth(1).let { it to it.plusMonths(1) }
        LAST_MONTH -> today.withDayOfMonth(1).let { it.minusMonths(1) to it }
    }
}

enum class SummaryStatus(val title: String, val mark: String) { COMPLETED("Completed", "[x]"), WONT_DO("Won't Do", "[-]"), UNDONE("Undone", "[ ]") }

data class SummaryItem(
    /** The task on the phone; null for one only the server still has. */
    val localId: Long?,
    val title: String,
    val status: SummaryStatus,
    val priority: Int,
    /** When it was closed, or when it is planned if still open. */
    val at: Long,
    /** The list on the phone. */
    val list: ProjectEntity,
)

data class SummaryGroup(val title: String, val items: List<SummaryItem>)

/** The tasks of a period: the phone's own, and older closed ones from the server. */
fun summaryItems(tasks: List<TaskEntity>, closed: List<ApiTask>, lists: List<ProjectEntity>, from: LocalDate, to: LocalDate, statuses: Set<SummaryStatus>): List<SummaryItem> {
    val byId = lists.associateBy { it.id }
    val byServerId = lists.filter { it.serverId != null }.associateBy { it.serverId }
    val here = tasks.mapNotNull { it.serverId }.toSet()
    fun status(done: Boolean, wontDo: Boolean) = if (!done) SummaryStatus.UNDONE else if (wontDo) SummaryStatus.WONT_DO else SummaryStatus.COMPLETED
    val local = tasks.filter { !it.deleted }.mapNotNull { t ->
        val at = (if (t.done) t.doneAt else t.startDate ?: t.dueDate) ?: return@mapNotNull null
        SummaryItem(t.id, t.title, status(t.done, t.wontDo), t.priority, at, byId[t.projectId] ?: return@mapNotNull null)
    }
    val remote = closed.filter { it.id !in here && it.done }.mapNotNull { t ->
        SummaryItem(null, t.title, status(true, t.wontDo), t.priority, parseServerDate(t.doneAt) ?: return@mapNotNull null, byServerId[t.projectId] ?: return@mapNotNull null)
    }
    return (local + remote).filter { it.status in statuses && it.at.toLocalDate() >= from && it.at.toLocalDate() < to }.sortedBy { it.at }
}

fun summaryGroups(items: List<SummaryItem>, byList: Boolean): List<SummaryGroup> =
    if (byList) items.groupBy { it.list }.map { SummaryGroup(it.key.title, it.value) }.sortedBy { it.title.lowercase() }
    else items.groupBy { it.at.toLocalDate() }.map { SummaryGroup(formatLongDay(it.key), it.value) }

fun summaryMarkdown(range: SummaryRange, groups: List<SummaryGroup>, byList: Boolean): String = buildString {
    append("# Summary · ${range.title}\n")
    for (g in groups) {
        append("\n## ${g.title}\n")
        for (i in g.items) append("- ${i.status.mark} ${i.title}${if (byList) "" else " (${splitEmoji(i.list.title).second})"}\n")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SummaryScreen(vm: MainViewModel) {
    val p = LocalExtra.current
    val data by vm.data.collectAsState()
    val clipboard = LocalClipboardManager.current
    var range by rememberSaveable { mutableStateOf(SummaryRange.THIS_WEEK) }
    var byList by rememberSaveable { mutableStateOf(false) }
    var statuses by remember { mutableStateOf(setOf(SummaryStatus.COMPLETED, SummaryStatus.WONT_DO)) }
    var closed by remember { mutableStateOf<List<ApiTask>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    val (from, to) = range.days(today())
    LaunchedEffect(from, to) {
        // The phone keeps only what was closed lately.
        if (vm.prefs.mode.value != AccountMode.SERVER) return@LaunchedEffect
        loading = true
        try {
            closed = vm.server { it.closedTasks(from.atStartOfDay().toMillis(), to.atStartOfDay().toMillis()) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            vm.message.value = errorText(e)
        } finally {
            loading = false
        }
    }
    val groups = remember(data, closed, range, byList, statuses) { summaryGroups(summaryItems(data.tasks, closed, data.projects, from, to, statuses), byList) }

    Column(Modifier.fillMaxSize().background(p.page)) {
        PageHeader("Summary", onBack = vm::back, actions = {
            IconButton(enabled = groups.isNotEmpty(), onClick = {
                clipboard.setText(AnnotatedString(summaryMarkdown(range, groups, byList)))
                vm.message.value = "Copied"
            }) { Icon(Icons.Outlined.ContentCopy, "Copy as Markdown", tint = if (groups.isEmpty()) p.divider else p.icon) }
        })
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                OtCard {
                    SelectRow("Period", range, SummaryRange.entries.map { it to it.title }) { range = it }
                    SelectRow("Group by", byList, listOf(false to "Date", true to "List")) { byList = it }
                    FlowRow(Modifier.padding(horizontal = 18.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (s in SummaryStatus.entries) PickChip(s.title, s in statuses) { statuses = if (s in statuses) statuses - s else statuses + s }
                    }
                }
            }
            items(groups) { g ->
                OtCard {
                    Text(g.title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = p.text, modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 6.dp))
                    for (i in g.items) Row(
                        Modifier.fillMaxWidth().clickable(enabled = i.localId != null) { vm.openTaskId.value = i.localId }.padding(start = 8.dp, end = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TaskCheckbox(i.status != SummaryStatus.UNDONE, i.priority, { data.tasks.firstOrNull { it.id == i.localId }?.let { vm.toggleDone(it) } }, wontDo = i.status == SummaryStatus.WONT_DO)
                        Text(i.title.ifBlank { "Untitled" }, fontSize = 15.sp, color = if (i.status == SummaryStatus.UNDONE) p.text else p.textSecondary, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
                        if (!byList) Text(splitEmoji(i.list.title).second, fontSize = 12.sp, color = p.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 110.dp).padding(start = 8.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            if (groups.isEmpty()) item {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                    if (loading) CircularProgressIndicator(color = Accent) else Text("Nothing to summarize in this period.", fontSize = 14.sp, color = p.textTertiary)
                }
            }
        }
    }
}
