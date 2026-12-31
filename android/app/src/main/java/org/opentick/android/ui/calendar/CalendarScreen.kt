package org.opentick.android.ui.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.EventNote
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.ViewColumn
import androidx.compose.material.icons.outlined.ViewDay
import androidx.compose.material.icons.outlined.ViewWeek
import androidx.compose.material.icons.outlined.Window
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.components.OtFab
import org.opentick.android.ui.components.PageHeader
import org.opentick.android.ui.components.QuickAddSheet
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.util.atTimeMillis
import org.opentick.android.util.today
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

private const val PAGES = 20_000
private const val MIDDLE = PAGES / 2

fun viewIcon(v: CalView): ImageVector = when (v) {
    CalView.LIST -> Icons.Outlined.ViewAgenda
    CalView.YEAR -> Icons.Outlined.GridOn
    CalView.MONTH -> Icons.Outlined.Window
    CalView.WEEK -> Icons.Outlined.ViewWeek
    CalView.THREE_DAY -> Icons.Outlined.ViewColumn
    CalView.DAY -> Icons.Outlined.ViewDay
}

/** TickTick's calendar tab: Week by default, five more views from the view menu. */
@Composable
fun CalendarScreen(vm: MainViewModel) {
    val data by vm.data.collectAsState()
    val viewName by vm.prefs.calendarView.collectAsState()
    val weekPref by vm.prefs.weekStart.collectAsState()
    val showCompleted by vm.prefs.showCompleted.collectAsState()
    val events by vm.feeds.events.collectAsState()
    val hiddenCalendars by vm.prefs.hiddenCalendars.collectAsState()
    val mode by vm.prefs.mode.collectAsState()
    val expandNight by vm.prefs.calendarExpandNight.collectAsState()
    val view = runCatching { CalView.valueOf(viewName) }.getOrDefault(CalView.WEEK)
    val first = weekStartDay(weekPref)
    val p = LocalExtra.current
    val scope = rememberCoroutineScope()

    // The day each view is anchored on; pages count from it.
    var anchor by rememberSaveable { mutableStateOf(today()) }
    var viewMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var addAt by remember { mutableStateOf<Pair<LocalDate, LocalTime?>?>(null) }
    var slotChoice by remember { mutableStateOf<Pair<LocalDate, LocalTime>?>(null) }
    var arrangeAt by remember { mutableStateOf<Pair<LocalDate, LocalTime?>?>(null) }
    var openEvent by remember { mutableStateOf<ExtEvent?>(null) }
    var calendarsSheet by remember { mutableStateOf(false) }
    val onItem: (CalItem) -> Unit = { item -> item.task?.let { vm.openTaskId.value = it.id } ?: item.event?.let { openEvent = it } }
    // Month and Year page a month or year at a time.
    val pager = rememberPagerState(initialPage = MIDDLE) { PAGES }
    LaunchedEffect(view, anchor) { pager.scrollToPage(MIDDLE) }
    fun monthOf(page: Int) = YearMonth.from(anchor).plusMonths((page - MIDDLE).toLong())
    val page = pager.currentPage

    // Week, 3 Day and Day scroll day by day; the Week view starts on a week and
    // locks back onto weeks when a swipe ends close to one. Going to today
    // restarts it even when the anchor is today already.
    var restart by remember { mutableIntStateOf(0) }
    val timeline = view == CalView.WEEK || view == CalView.THREE_DAY || view == CalView.DAY
    val strip = remember(view, anchor, first, restart) {
        when (view) {
            CalView.WEEK -> DayStrip(startOfWeek(anchor, first), 7, weekPull = true)
            CalView.THREE_DAY -> DayStrip(anchor, 3, weekPull = false)
            else -> DayStrip(anchor, 1, weekPull = false)
        }
    }
    val stripFirst = if (timeline) strip.firstIndex else 0
    fun goToday() {
        anchor = today()
        restart++
        scope.launch { pager.scrollToPage(MIDDLE) }
    }

    // Load subscribed calendars' events for what's on screen and the days next to it.
    LaunchedEffect(view, anchor, page, first, hiddenCalendars, mode, strip, stripFirst) {
        val months = when (view) {
            CalView.WEEK, CalView.THREE_DAY, CalView.DAY ->
                CalendarFeeds.monthsOf((stripFirst - strip.columns..stripFirst + 2 * strip.columns).map { strip.dayAt(it) })
            CalView.MONTH -> (-1L..1L).map { monthOf(page).plusMonths(it) }.toSet()
            CalView.LIST -> CalendarFeeds.monthsOf((0L until AGENDA_DAYS).map { today().plusDays(it) })
            CalView.YEAR -> emptySet()
        }
        vm.feeds.show(months)
    }
    val title = when (view) {
        CalView.YEAR -> "${anchor.year + (page - MIDDLE)}"
        CalView.MONTH -> monthTitle(monthOf(page))
        CalView.LIST -> monthTitle(YearMonth.now())
        else -> monthTitle(YearMonth.from(strip.leading))
    }

    // Scroll the hours so the current time sits in the upper part, like TickTick.
    val density = LocalDensity.current
    val scroll = rememberScrollState(with(density) { initialTimelineScrollDp(!expandNight).dp.roundToPx() })
    LaunchedEffect(expandNight) {
        // Keep the current time in view when the night hours fold or unfold.
        scroll.scrollTo(with(density) { initialTimelineScrollDp(!expandNight).dp.roundToPx() })
    }

    fun setView(v: CalView, date: LocalDate = if (timeline) strip.leading else anchor) {
        anchor = date
        vm.prefs.setCalendarView(v.name)
    }

    Box(Modifier.fillMaxSize().background(p.page)) {
        Column(Modifier.fillMaxSize()) {
            PageHeader(title, actions = {
                IconButton(onClick = { arrangeAt = (if (view == CalView.DAY) strip.leading else anchor) to null }) {
                    Icon(Icons.Outlined.EventAvailable, "Arrange tasks", tint = p.icon, modifier = Modifier.size(25.dp))
                }
                IconButton(onClick = { goToday() }) {
                    Icon(Icons.Outlined.CalendarMonth, "Go to today", tint = p.icon, modifier = Modifier.size(27.dp))
                }
                Box {
                    IconButton(onClick = { viewMenu = true }) { Icon(viewIcon(view), "Calendar view", tint = p.icon, modifier = Modifier.size(28.dp)) }
                    DropdownMenu(
                        viewMenu, { viewMenu = false },
                        shape = RoundedCornerShape(24.dp), containerColor = p.card, shadowElevation = 10.dp,
                        offset = DpOffset(56.dp, (-48).dp),
                        modifier = Modifier.width(236.dp),
                    ) {
                        for (v in CalView.entries) {
                            val selected = v == view
                            DropdownMenuItem(
                                text = { Text(v.title, fontSize = 16.sp, color = if (selected) Accent else p.text) },
                                leadingIcon = { Icon(viewIcon(v), null, tint = if (selected) Accent else p.icon, modifier = Modifier.size(24.dp)) },
                                trailingIcon = { if (selected) Icon(Icons.Outlined.Check, null, tint = Accent) },
                                onClick = { viewMenu = false; setView(v) },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 24.dp),
                                modifier = Modifier.height(44.dp),
                            )
                        }
                    }
                }
                Box {
                    IconButton(onClick = { moreMenu = true }) { Icon(Icons.Outlined.MoreVert, "More", tint = p.icon, modifier = Modifier.size(26.dp)) }
                    DropdownMenu(moreMenu, { moreMenu = false }, shape = RoundedCornerShape(20.dp), containerColor = p.card) {
                        DropdownMenuItem(
                            text = { Text(if (showCompleted) "Hide Completed" else "Show Completed") },
                            leadingIcon = { Icon(Icons.Outlined.CheckCircle, null) },
                            onClick = { vm.prefs.setShowCompleted(!showCompleted); moreMenu = false },
                        )
                        if (mode == org.opentick.android.data.AccountMode.SERVER) DropdownMenuItem(
                            text = { Text("Subscribed Calendars") },
                            leadingIcon = { Icon(Icons.Outlined.EventNote, null) },
                            onClick = { calendarsSheet = true; moreMenu = false },
                        )
                        DropdownMenuItem(
                            text = { Text("Today") },
                            leadingIcon = { Icon(Icons.Outlined.Today, null) },
                            onClick = { goToday(); moreMenu = false },
                        )
                    }
                }
            })
            Box(Modifier.weight(1f)) {
                when (view) {
                    CalView.WEEK, CalView.THREE_DAY, CalView.DAY -> Timeline(
                        strip, data, showCompleted, events, scroll,
                        onItem = onItem,
                        onSlot = { d, t -> slotChoice = d to t },
                        onDay = { d -> if (view != CalView.DAY) setView(CalView.DAY, d) },
                        nightCollapsed = !expandNight,
                        onNightCollapsed = { vm.prefs.setCalendarExpandNight(!it) },
                    )
                    CalView.MONTH -> HorizontalPager(pager, key = { it }) { pg ->
                        MonthGrid(monthOf(pg), first, data, showCompleted, events, onDay = { d -> setView(CalView.DAY, d) }, onItem = onItem)
                    }
                    CalView.YEAR -> HorizontalPager(pager, key = { it }) { pg ->
                        YearGrid(anchor.year + (pg - MIDDLE), first, data) { m -> setView(CalView.MONTH, m.atDay(1)) }
                    }
                    CalView.LIST -> AgendaList(data, showCompleted, events, onToggle = { id -> data.tasks.firstOrNull { it.id == id }?.let(vm::toggleDone) }, onTask = { vm.openTaskId.value = it }, onEvent = { openEvent = it }, onLongTask = { vm.actionsTaskId.value = it })
                }
            }
        }
        OtFab({ addAt = (if (view == CalView.DAY) strip.leading else today()) to null }, Modifier.align(Alignment.BottomEnd).padding(end = 22.dp, bottom = 22.dp))
    }

    openEvent?.let { EventSheet(it) { openEvent = null } }
    if (calendarsSheet) {
        CalendarsSheet(vm.feeds, hiddenCalendars, onToggle = { id, hide -> vm.prefs.setCalendarHidden(id, hide) }, onDismiss = { calendarsSheet = false })
    }

    slotChoice?.let { (date, time) ->
        val count = remember(data.tasks) { arrangeTaskLists(data.tasks, today()).total }
        SlotActionSheet(
            date = date,
            time = time,
            unscheduledCount = count,
            onNewTask = { addAt = date to time },
            onScheduleExisting = { arrangeAt = date to time },
            onDismiss = { slotChoice = null },
        )
    }

    arrangeAt?.let { (date, time) ->
        ArrangeTasksSheet(
            data = data,
            initialDate = date,
            initialTime = time,
            onSchedule = { task, block ->
                vm.update(task.id) {
                    it.copy(
                        startDate = block.startDate,
                        endDate = block.endDate,
                        dueDate = block.dueDate,
                    )
                }
                vm.message.value = "Scheduled \"${task.title}\""
            },
            onDismiss = { arrangeAt = null },
        )
    }

    addAt?.let { (date, time) ->
        QuickAddSheet(
            projects = data.projects, labels = data.labels, defaultProject = null, defaultDate = date, defaultLabel = null,
            defaultDue = time?.let { atTimeMillis(date, it) },
            onAdd = { vm.quickAdd(it.text, it.projectId, it.due, it.datePicked, it.priority, it.labels, it.description) },
            onDismiss = { addAt = null },
        )
    }
}

private fun monthTitle(m: YearMonth): String {
    val name = m.month.getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault()).replaceFirstChar { it.uppercase() }
    return if (m.year == today().year) name else "$name ${m.year}"
}
