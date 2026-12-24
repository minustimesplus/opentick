package org.opentick.android.ui.matrix

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.opentick.android.data.DateBucket
import org.opentick.android.data.MatrixGroup
import org.opentick.android.data.MatrixPresets
import org.opentick.android.data.MatrixSort
import org.opentick.android.data.ProjectEntity
import org.opentick.android.data.QuadrantRule
import org.opentick.android.data.TaskEntity
import org.opentick.android.data.Views
import org.opentick.android.data.viewKey
import org.opentick.android.ui.Data
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.Snack
import org.opentick.android.ui.Tab
import org.opentick.android.ui.components.OtFab
import org.opentick.android.ui.components.PageHeader
import org.opentick.android.ui.components.QuickAddSheet
import org.opentick.android.ui.components.RomanBadge
import org.opentick.android.ui.components.TaskCheckbox
import org.opentick.android.ui.components.TaskRow
import org.opentick.android.ui.components.dueColor
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.Q1
import org.opentick.android.ui.theme.Q2
import org.opentick.android.ui.theme.Q3
import org.opentick.android.ui.theme.Q4
import org.opentick.android.ui.theme.parseHex
import org.opentick.android.util.formatSchedule
import org.opentick.android.util.toLocalDate
import org.opentick.android.util.today
import kotlin.math.roundToInt

private fun colorOf(q: Quadrant) = when (q.id) { 1 -> Q1; 2 -> Q2; 3 -> Q3; else -> Q4 }

private fun quadrantOf(id: Int) = QUADRANTS.first { it.id == id }

/** A task (or the + button) being dragged onto a quadrant. Positions are in root coordinates. */
@Stable
private class MatrixDrag {
    var task by mutableStateOf<TaskEntity?>(null)
    var from by mutableStateOf<Int?>(null)
    var fab by mutableStateOf(false)
    var pos by mutableStateOf(Offset.Zero)
    var moved by mutableStateOf(0f)
    val cards = mutableStateMapOf<Int, Rect>()
    val active: Boolean get() = task != null || fab
    /** The quadrant card under the finger. */
    val target: Int? get() = if (active) cards.entries.firstOrNull { it.value.contains(pos) }?.key else null

    fun start(t: TaskEntity?, quadrant: Int?, at: Offset) { task = t; from = quadrant; fab = t == null; pos = at; moved = 0f }
    fun move(by: Offset) { pos += by; moved += by.getDistance() }
    fun reset() { task = null; from = null; fab = false; moved = 0f }
}

/** Long press then drag; [onEnd] gets whether the finger moved at all. */
private fun Modifier.longPressDrag(key: Any, coords: () -> LayoutCoordinates?, drag: MatrixDrag, onStart: (Offset) -> Unit, onEnd: (moved: Boolean) -> Unit): Modifier =
    pointerInput(key) {
        val slop = viewConfiguration.touchSlop
        detectDragGesturesAfterLongPress(
            onDragStart = { off -> coords()?.takeIf { it.isAttached }?.let { onStart(it.localToRoot(off)) } },
            onDrag = { change, amount -> change.consume(); drag.move(amount) },
            onDragEnd = { onEnd(drag.moved > slop) },
            onDragCancel = { drag.reset() },
        )
    }

/**
 * The Eisenhower matrix. Which lists it shows, each quadrant's rule, completed
 * tasks and each quadrant's grouping and sorting are synced with the web and desktop apps.
 */
@Composable
fun MatrixScreen(vm: MainViewModel) {
    val data by vm.data.collectAsState()
    val views by vm.views.collectAsState()
    var adding by remember { mutableStateOf<Quadrant?>(null) }
    // Quick add from the matrix widget's +: into the first quadrant, like the + here.
    val quickAdd by vm.quickAddTab.collectAsState()
    LaunchedEffect(quickAdd) { if (quickAdd == Tab.MATRIX) { adding = quadrantOf(1); vm.quickAddTab.value = null } }
    var menu by remember { mutableStateOf(false) }
    // 0: the whole matrix, 1-4: that quadrant's rule.
    var editing by remember { mutableStateOf<Int?>(null) }
    var groupSort by remember { mutableStateOf<Int?>(null) }
    var page by rememberSaveable { mutableStateOf<Int?>(null) }
    val drag = remember { MatrixDrag() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val haptic = LocalHapticFeedback.current
    val p = LocalExtra.current
    val today = today()

    fun drop(t: TaskEntity, q: Quadrant) {
        val rule = views.matrixRule(q.id)
        val patch = conformToRule(t, rule, data, today)
        if (!patch.isEmpty) vm.update(t.id) { patch.applyTo(it) }
        if (!matchesRule(patch.applyTo(t), rule, data, today)) {
            vm.message.value = "\"${t.title}\" doesn't fit all rules of ${quadrantTitle(q, views)}"
        }
    }

    val pageQ = page?.let(::quadrantOf)
    if (pageQ != null) {
        BackHandler { page = null }
        QuadrantPage(pageQ, vm, data, views, onBack = { page = null }, onEdit = { editing = pageQ.id }, onGroupSort = { groupSort = pageQ.id }, onAdd = { adding = pageQ })
    } else Box(Modifier.fillMaxSize().background(p.page).onGloballyPositioned { origin = it.positionInRoot() }) {
        Column(Modifier.fillMaxSize()) {
            PageHeader("Eisenhower Matrix", actions = {
                IconButton(onClick = { editing = 0 }) { Icon(Icons.Outlined.Edit, "Edit matrix", tint = p.icon, modifier = Modifier.size(24.dp)) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More", tint = p.icon, modifier = Modifier.size(26.dp)) }
                    DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(20.dp), containerColor = p.card) {
                        DropdownMenuItem(
                            text = { Text(if (views.matrixShowDone) "Hide Completed" else "Show Completed") },
                            leadingIcon = { Icon(Icons.Outlined.CheckCircle, null) },
                            onClick = { vm.updateViews { it.withMatrixShowDone(!it.matrixShowDone) }; menu = false },
                        )
                        DropdownMenuItem(
                            text = { Text("Edit Matrix") },
                            leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                            onClick = { editing = 0; menu = false },
                        )
                    }
                }
            })
            Column(Modifier.fillMaxSize().padding(start = 11.dp, end = 11.dp, top = 4.dp, bottom = 11.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                for (row in QUADRANT_ROWS) {
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                        for (q in row) {
                            QuadrantCard(
                                q, matrixFlat(q, data, views, today), views, vm, drag,
                                highlighted = drag.target == q.id && drag.from != q.id,
                                onOpen = { page = q.id },
                                onAdd = { adding = q },
                                onEdit = { editing = q.id },
                                onGroupSort = { groupSort = q.id },
                                onDrop = { t -> drag.target?.takeIf { it != q.id }?.let { drop(t, quadrantOf(it)) } },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
        DraggableFab(
            drag,
            onTap = { adding = quadrantOf(1) },
            onDragStart = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
            onDrop = { target -> adding = quadrantOf(target ?: 1) },
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 22.dp, bottom = 22.dp),
        )
        if (drag.active) DragGhost(drag, origin)
    }
    adding?.let { q ->
        // New tasks start empty and get what the quadrant's rule asks for.
        val patch = conformToRule(TaskEntity(projectId = 0, title = ""), views.matrixRule(q.id), data, today)
        // With exactly one list picked, new tasks go there, like on the web.
        val only = views.matrixLists.singleOrNull()?.let { key -> data.projects.firstOrNull { it.viewKey() == key }?.id }
        QuickAddSheet(
            projects = data.projects, labels = data.labels,
            defaultProject = patch.projectId ?: only,
            defaultDate = patch.date?.due?.toLocalDate(),
            defaultLabel = patch.labelId?.let { data.labelMap[it]?.title },
            defaultPriority = patch.priority ?: 0,
            onAdd = { vm.quickAdd(it.text, it.projectId, it.due, it.datePicked, it.priority, it.labels, it.description) },
            onDismiss = { adding = null },
        )
    }
    editing?.let { MatrixEditSheet(vm, views, data, it.takeIf { q -> q > 0 }) { editing = null } }
    groupSort?.let { GroupSortSheet(quadrantOf(it), views, vm) { groupSort = null } }
}

/** The floating title of the task being dragged. */
@Composable
private fun DragGhost(drag: MatrixDrag, origin: Offset) {
    val p = LocalExtra.current
    val density = LocalDensity.current
    val shift = with(density) { Offset(24.dp.toPx(), 28.dp.toPx()) }
    val color = drag.target?.let { colorOf(quadrantOf(it)) } ?: Accent
    Box(
        Modifier
            .offset { IntOffset((drag.pos.x - origin.x - shift.x).roundToInt(), (drag.pos.y - origin.y - shift.y).roundToInt()) }
            .widthIn(max = 220.dp)
            .shadow(8.dp, RoundedCornerShape(12.dp))
            .clip(RoundedCornerShape(12.dp))
            .background(p.card)
            .border(1.5.dp, color, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        if (drag.fab) Icon(Icons.Filled.Add, null, tint = color, modifier = Modifier.size(22.dp))
        else Text(drag.task?.title.orEmpty(), fontSize = 13.sp, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** TickTick's round + button; tap adds to quadrant I, long press and drag onto a quadrant adds there. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DraggableFab(drag: MatrixDrag, onTap: () -> Unit, onDragStart: () -> Unit, onDrop: (Int?) -> Unit, modifier: Modifier) {
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val drop by rememberUpdatedState(onDrop)
    Box(
        modifier
            .size(60.dp)
            .alpha(if (drag.fab) 0.4f else 1f)
            .shadow(14.dp, CircleShape, ambientColor = Accent, spotColor = Accent)
            .clip(CircleShape)
            .background(Accent)
            .onGloballyPositioned { coords = it }
            .clickable(onClick = onTap)
            .longPressDrag(
                "fab", { coords }, drag,
                onStart = { at -> drag.start(null, null, at); onDragStart() },
                onEnd = { moved -> val target = if (moved) drag.target else null; drag.reset(); drop(target) },
            ),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Filled.Add, "Add task", tint = Color.White, modifier = Modifier.size(32.dp)) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuadrantCard(
    q: Quadrant,
    tasks: List<TaskEntity>,
    views: Views,
    vm: MainViewModel,
    drag: MatrixDrag,
    highlighted: Boolean,
    onOpen: () -> Unit,
    onAdd: () -> Unit,
    onEdit: () -> Unit,
    onGroupSort: () -> Unit,
    onDrop: (TaskEntity) -> Unit,
    modifier: Modifier,
) {
    val p = LocalExtra.current
    val color = colorOf(q)
    var menu by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier.fillMaxHeight().clip(shape).background(p.card)
            .then(if (highlighted) Modifier.background(color.copy(alpha = 0.08f)).border(2.dp, color, shape) else Modifier)
            .onGloballyPositioned { drag.cards[q.id] = it.boundsInRoot() }
            // A tap on the header or on empty space opens the quadrant.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onOpen),
    ) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 11.dp, end = 2.dp, top = 6.dp, bottom = 0.dp), verticalAlignment = Alignment.CenterVertically) {
            RomanBadge(q.roman, color)
            Spacer(Modifier.width(5.dp))
            Text(quadrantTitle(q, views), color = color, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Box(Modifier.size(30.dp).clip(CircleShape).clickable(onClick = onAdd), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Add, "Add to quadrant ${q.roman}", tint = p.textTertiary, modifier = Modifier.size(18.dp))
            }
            Box {
                Box(Modifier.size(30.dp).clip(CircleShape).clickable { menu = true }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.MoreHoriz, "Quadrant ${q.roman} options", tint = p.textTertiary, modifier = Modifier.size(18.dp))
                }
                QuadrantMenu(menu, q, views, vm, { menu = false }, onEdit, onGroupSort)
            }
        }
        if (tasks.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No Tasks", color = p.textTertiary, fontSize = 13.sp)
            }
        } else LazyColumn(contentPadding = PaddingValues(bottom = 8.dp)) {
            items(tasks, key = { "t${it.id}" }) { t ->
                val task by rememberUpdatedState(t)
                val dropTo by rememberUpdatedState(onDrop)
                var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
                Row(
                    Modifier.fillMaxWidth()
                        .alpha(if (drag.task?.id == t.id && drag.from == q.id) 0.35f else 1f)
                        .onGloballyPositioned { coords = it }
                        .combinedClickable(onClick = { vm.openTaskId.value = t.id })
                        .longPressDrag(
                            t.id, { coords }, drag,
                            onStart = { at -> drag.start(task, q.id, at); haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                            // Long press without moving: the task's actions, as before.
                            onEnd = { moved -> if (moved) dropTo(task) else vm.actionsTaskId.value = task.id; drag.reset() },
                        )
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    TaskCheckbox(t.done, t.priority, { vm.toggleDone(t) }, Modifier.padding(start = 3.dp), wontDo = t.wontDo, boxSize = 17.dp, touch = 14.dp)
                    Column(Modifier.weight(1f).padding(top = 6.dp, bottom = 5.dp)) {
                        Text(t.title, fontSize = 13.sp, lineHeight = 16.sp, color = if (t.done) p.textTertiary else p.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        formatSchedule(t.dueDate, t.startDate, t.endDate)?.let { label ->
                            Text(label, fontSize = 10.sp, lineHeight = 13.sp, color = dueColor(t), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** A quadrant's "…" menu, on its card and on its page. */
@Composable
private fun QuadrantMenu(expanded: Boolean, q: Quadrant, views: Views, vm: MainViewModel, onDismiss: () -> Unit, onEdit: () -> Unit, onGroupSort: () -> Unit) {
    val p = LocalExtra.current
    DropdownMenu(expanded, onDismiss, shape = RoundedCornerShape(20.dp), containerColor = p.card) {
        DropdownMenuItem(
            text = { Text("Edit Quadrant") },
            leadingIcon = { Icon(Icons.Outlined.Edit, null) },
            onClick = { onDismiss(); onEdit() },
        )
        DropdownMenuItem(
            text = { Text(if (views.matrixShowDone) "Hide Completed" else "Show Completed") },
            leadingIcon = { Icon(Icons.Outlined.CheckCircle, null) },
            onClick = { vm.updateViews { it.withMatrixShowDone(!it.matrixShowDone) }; onDismiss() },
        )
        DropdownMenuItem(
            text = { Text("Group & Sort") },
            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Sort, null) },
            onClick = { onDismiss(); onGroupSort() },
        )
        if (!views.isDefault(q.id)) DropdownMenuItem(
            text = { Text("Reset to default order") },
            leadingIcon = { Icon(Icons.Outlined.RestartAlt, null) },
            onClick = { vm.updateViews { it.resetQuadrant(q.id) }; onDismiss() },
        )
    }
}

/** One quadrant full screen, like TickTick mobile: its tasks in grouped cards, a menu and a + that adds into it. */
@Composable
private fun QuadrantPage(q: Quadrant, vm: MainViewModel, data: Data, views: Views, onBack: () -> Unit, onEdit: () -> Unit, onGroupSort: () -> Unit, onAdd: () -> Unit) {
    val p = LocalExtra.current
    val color = colorOf(q)
    var menu by remember { mutableStateOf(false) }
    val collapsed = remember { mutableStateMapOf<String, Boolean>() }
    val groups = matrixGroups(q, data, views, today())
    val byList = views.quadrant(q.id).group == MatrixGroup.LIST
    Box(Modifier.fillMaxSize().background(p.page)) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().height(64.dp).padding(start = 6.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = p.icon) }
                Spacer(Modifier.width(4.dp))
                RomanBadge(q.roman, color)
                Spacer(Modifier.width(8.dp))
                Text(quadrantTitle(q, views), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreHoriz, "Quadrant options", tint = p.icon, modifier = Modifier.size(26.dp)) }
                    QuadrantMenu(menu, q, views, vm, { menu = false }, onEdit, onGroupSort)
                }
            }
            if (groups.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No Tasks", color = p.textTertiary, fontSize = 15.sp) }
            } else LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 110.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                for (g in groups) item(key = "card-${g.key}") {
                    val closed = g.header && collapsed[g.key] == true
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.card)) {
                        if (g.header) Row(
                            Modifier.fillMaxWidth().clickable { collapsed[g.key] = !closed }.padding(start = 18.dp, end = 14.dp, top = 15.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (g.emoji != null) {
                                Text(g.emoji, fontSize = 15.sp)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(g.title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text("${g.tasks.size}", fontSize = 14.sp, color = p.count)
                            Spacer(Modifier.width(4.dp))
                            Icon(if (closed) Icons.Outlined.KeyboardArrowRight else Icons.Outlined.KeyboardArrowDown, null, tint = p.count, modifier = Modifier.size(20.dp))
                        } else Spacer(Modifier.height(4.dp))
                        if (!closed) Column(Modifier.padding(bottom = 6.dp)) {
                            for (t in g.tasks) androidx.compose.runtime.key(t.id) {
                                TaskRow(
                                    task = t,
                                    project = data.projectMap[t.projectId],
                                    labels = t.labelIdList.mapNotNull { data.labelMap[it] },
                                    showProject = !byList,
                                    onToggle = { vm.toggleDone(t) },
                                    onClick = { vm.openTaskId.value = t.id },
                                    onDelete = {
                                        vm.delete(t)
                                        vm.snack.value = Snack("Task deleted", "Undo") { vm.undoDelete() }
                                    },
                                    onLongClick = { vm.actionsTaskId.value = t.id },
                                )
                            }
                        }
                    }
                }
            }
        }
        OtFab(onAdd, Modifier.align(Alignment.BottomEnd).padding(end = 22.dp, bottom = 22.dp))
    }
}

/** Group by, sort by and direction of one quadrant, as chips in a bottom sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupSortSheet(q: Quadrant, views: Views, vm: MainViewModel, onDismiss: () -> Unit) {
    val p = LocalExtra.current
    val view = views.quadrant(q.id)
    fun set(edit: (org.opentick.android.data.QuadrantView) -> org.opentick.android.data.QuadrantView) =
        vm.updateViews { it.withQuadrant(q.id, edit(it.quadrant(q.id))) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = p.card) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Group & Sort", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = p.text, modifier = Modifier.weight(1f))
                if (!views.isDefault(q.id)) TextButton(onClick = { vm.updateViews { it.resetQuadrant(q.id) } }) { Text("Reset", color = Accent) }
                TextButton(onClick = onDismiss) { Text("Done", color = Accent) }
            }
            Text(quadrantTitle(q, views), fontSize = 13.sp, color = colorOf(q), modifier = Modifier.padding(start = 22.dp, bottom = 6.dp))
            ChipRow("Group by", MatrixGroup.entries, view.group, { it.label }) { g -> set { it.copy(group = g) } }
            Spacer(Modifier.height(8.dp))
            ChipRow("Sort by", MatrixSort.entries, view.sort, { it.label }) { s -> set { it.copy(sort = s) } }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Order", fontSize = 13.sp, color = p.textSecondary, modifier = Modifier.width(64.dp))
                FilterChip(
                    selected = view.desc,
                    enabled = view.sort != MatrixSort.CUSTOM,
                    onClick = { set { it.copy(desc = !it.desc) } },
                    leadingIcon = { Icon(if (view.desc) Icons.Outlined.ArrowDownward else Icons.Outlined.ArrowUpward, null, modifier = Modifier.size(16.dp)) },
                    label = { Text(if (view.desc) "Descending" else "Ascending", fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Accent.copy(alpha = 0.15f), selectedLabelColor = Accent, selectedLeadingIconColor = Accent),
                )
            }
        }
    }
}

private val PRIORITY_CHOICES = listOf(3 to "High", 2 to "Medium", 1 to "Low", 0 to "None")

private fun ruleSummary(rule: QuadrantRule): String {
    val parts = buildList {
        if (rule.priorities.isNotEmpty()) add(PRIORITY_CHOICES.filter { it.first in rule.priorities }.joinToString(", ") { it.second })
        if (rule.dates.isNotEmpty()) add(DateBucket.entries.filter { it in rule.dates }.joinToString(", ") { it.label })
        if (rule.lists.isNotEmpty()) add(if (rule.lists.size == 1) "1 list" else "${rule.lists.size} lists")
        if (rule.tags.isNotEmpty()) add(if (rule.tags.size == 1) "1 tag" else "${rule.tags.size} tags")
    }
    return parts.joinToString(" · ").ifEmpty { "All tasks" }
}

/** Rules without their names, to tell which preset is in use. */
private fun Map<Int, QuadrantRule>.unnamed() = mapValues { (_, r) -> r.copy(name = null, priorities = r.priorities.sorted(), dates = r.dates.sorted()) }

/**
 * Edit Matrix: the rule preset, each quadrant's rule (name, lists, tags, dates,
 * priorities), completed tasks and which lists the matrix includes. Opens on one
 * quadrant's rule when [startQuadrant] is set ("Edit Quadrant").
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun MatrixEditSheet(vm: MainViewModel, views: Views, data: Data, startQuadrant: Int?, onDismiss: () -> Unit) {
    val p = LocalExtra.current
    var quadrant by remember { mutableStateOf(startQuadrant) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = p.card) {
        val q = quadrant?.let(::quadrantOf)
        if (q != null) {
            RuleEditor(q, vm, views, data, onBack = if (startQuadrant == null) ({ quadrant = null }) else null, onDone = onDismiss)
            return@ModalBottomSheet
        }
        val selected = views.matrixLists.toSet()
        fun setLists(keys: List<Long>) = vm.updateViews { it.withMatrixLists(keys) }
        val current = views.matrixRules().unnamed()
        Column(Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Edit Matrix", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = p.text, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("Done", color = Accent) }
            }
            SheetLabel("Rules")
            Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                for ((name, preset) in listOf("Priority" to MatrixPresets.PRIORITY, "Time + Priority" to MatrixPresets.TIME_PRIORITY)) {
                    FilterChip(
                        selected = current == preset.unnamed(),
                        onClick = { vm.updateViews { it.withMatrixRules(preset) } },
                        label = { Text(name, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Accent.copy(alpha = 0.15f), selectedLabelColor = Accent),
                    )
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { vm.updateViews { it.withDefaultMatrixRules() } }) { Text("Restore defaults", color = Accent, fontSize = 13.sp) }
            }
            for (quad in QUADRANTS) {
                Row(
                    Modifier.fillMaxWidth().clickable { quadrant = quad.id }.heightIn(min = 52.dp).padding(start = 22.dp, end = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RomanBadge(quad.roman, colorOf(quad))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(quadrantTitle(quad, views), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = colorOf(quad), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(ruleSummary(views.matrixRule(quad.id)), fontSize = 12.sp, color = p.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(Icons.Outlined.KeyboardArrowRight, "Edit quadrant ${quad.roman}", tint = p.textTertiary)
                }
            }

            Row(Modifier.fillMaxWidth().clickable { vm.updateViews { it.withMatrixShowDone(!it.matrixShowDone) } }.padding(horizontal = 22.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Show completed", fontSize = 16.sp, color = p.text, modifier = Modifier.weight(1f))
                Switch(views.matrixShowDone, { on -> vm.updateViews { it.withMatrixShowDone(on) } }, colors = SwitchDefaults.colors(checkedTrackColor = Accent))
            }

            SheetLabel("Lists in the matrix")
            ListOption("All lists", null, selected.isEmpty()) { setLists(emptyList()) }
            for (proj in data.projects) {
                val key = proj.viewKey()
                ListOption(if (proj.isInbox) "Inbox" else proj.title, proj, key in selected) {
                    setLists(if (key in selected) views.matrixLists - key else views.matrixLists + key)
                }
            }
            Text(
                "These settings sync with OpenTick on your other devices.",
                fontSize = 12.sp, color = p.textTertiary, modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 18.dp),
            )
        }
    }
}

/** One quadrant's name and rules. Changes apply right away; the name when leaving. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RuleEditor(q: Quadrant, vm: MainViewModel, views: Views, data: Data, onBack: (() -> Unit)?, onDone: () -> Unit) {
    val p = LocalExtra.current
    val rule = views.matrixRule(q.id)
    fun edit(change: (QuadrantRule) -> QuadrantRule) = vm.updateViews { it.withMatrixRule(q.id, change(it.matrixRule(q.id))) }
    var name by remember(q.id) { mutableStateOf(rule.name.orEmpty()) }
    val latestName by rememberUpdatedState(name)
    fun commitName() {
        val trimmed = latestName.trim()
        if (trimmed != vm.views.value.matrixRule(q.id).name.orEmpty()) edit { it.copy(name = trimmed.ifEmpty { null }) }
    }
    DisposableEffect(q.id) { onDispose { commitName() } }

    Column(Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = if (onBack != null) 8.dp else 22.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) IconButton(onClick = { commitName(); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = p.icon) }
            RomanBadge(q.roman, colorOf(q))
            Spacer(Modifier.width(8.dp))
            Text("Edit Quadrant", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = p.text, modifier = Modifier.weight(1f))
            TextButton(onClick = { commitName(); onDone() }) { Text("Done", color = Accent) }
        }
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Name") },
            placeholder = { Text(q.title) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { commitName() }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 6.dp),
        )
        SheetLabel("Priority")
        MultiChips(PRIORITY_CHOICES.map { it.first }, rule.priorities, { v -> PRIORITY_CHOICES.first { it.first == v }.second }) { edit { r -> r.copy(priorities = it) } }
        SheetLabel("Date")
        MultiChips(DateBucket.entries, rule.dates, { it.label }) { edit { r -> r.copy(dates = it) } }
        SheetLabel("Lists")
        MultiChips(data.projects.map { it.viewKey() }, rule.lists, { key -> data.projects.first { it.viewKey() == key }.let { if (it.isInbox) "Inbox" else it.title } }) {
            edit { r -> r.copy(lists = it) }
        }
        if (data.labels.isNotEmpty()) {
            SheetLabel("Tags")
            MultiChips(data.labels.map { it.viewKey() }, rule.tags, { key -> "#" + data.labels.first { it.viewKey() == key }.title }) { edit { r -> r.copy(tags = it) } }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
            TextButton(onClick = {
                name = ""
                vm.updateViews { it.withMatrixRule(q.id, MatrixPresets.PRIORITY.getValue(q.id)) }
            }) { Text("Reset to default", color = Accent) }
        }
        Text(
            "A task shows here when it matches all of these. Empty means any. Dragging a task here changes it to match.",
            fontSize = 12.sp, color = p.textTertiary, modifier = Modifier.padding(horizontal = 22.dp),
        )
    }
}

/** "Any" plus one chip per option; several can be picked. Keeps the order of [options]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> MultiChips(options: List<T>, selected: List<T>, name: (T) -> String, onChange: (List<T>) -> Unit) {
    val colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Accent.copy(alpha = 0.15f), selectedLabelColor = Accent)
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 22.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected = selected.isEmpty(), onClick = { onChange(emptyList()) }, label = { Text("Any", fontSize = 12.sp) }, colors = colors)
        for (o in options) FilterChip(
            selected = o in selected,
            onClick = { onChange(if (o in selected) selected - o else options.filter { it in selected || it == o }) },
            label = { Text(name(o), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            colors = colors,
        )
    }
}

@Composable
private fun SheetLabel(text: String) {
    Text(text, fontSize = 13.sp, color = LocalExtra.current.textTertiary, modifier = Modifier.padding(start = 22.dp, top = 16.dp, bottom = 2.dp))
}

@Composable
private fun ListOption(title: String, project: ProjectEntity?, checked: Boolean, onClick: () -> Unit) {
    val p = LocalExtra.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 46.dp).padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            when {
                project == null -> {}
                project.isInbox -> Icon(Icons.Outlined.Inbox, null, tint = p.icon, modifier = Modifier.size(20.dp))
                else -> Box(Modifier.size(10.dp).background(parseHex(project.hexColor, p.textTertiary), CircleShape))
            }
        }
        Spacer(Modifier.width(14.dp))
        Text(title, fontSize = 16.sp, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Checkbox(checked, { onClick() }, colors = CheckboxDefaults.colors(checkedColor = Accent))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChipRow(label: String, options: List<T>, current: T, name: (T) -> String, onPick: (T) -> Unit) {
    val p = LocalExtra.current
    Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 16.dp, top = 4.dp), verticalAlignment = Alignment.Top) {
        Text(label, fontSize = 13.sp, color = p.textSecondary, modifier = Modifier.width(64.dp).padding(top = 14.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (o in options) FilterChip(
                selected = o == current,
                onClick = { onPick(o) },
                label = { Text(name(o), fontSize = 12.sp) },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Accent.copy(alpha = 0.15f), selectedLabelColor = Accent),
            )
        }
    }
}
