package org.opentick.android.ui.tasks

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import org.opentick.android.data.TaskEntity
import org.opentick.android.ui.Data
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.components.RowNesting
import org.opentick.android.ui.components.TaskRow
import org.opentick.android.ui.theme.Accent
import kotlin.math.abs

/** Dragging rows: called with the dragged task, the row it was dropped on and which side. */
fun interface RowDrop {
    fun drop(dragged: TaskEntity, target: TaskEntity, zone: DropZone)
}

/**
 * The rows of a card, subtasks nested under their parent with a fold arrow
 * (web TasksView nest()). With [onDrop], long press and drag moves a row
 * (web onRowDrop); a long press without moving opens the task's actions.
 */
@Composable
fun TaskRows(
    tasks: List<TaskEntity>,
    vm: MainViewModel,
    data: Data,
    showProject: Boolean,
    onDelete: (TaskEntity) -> Unit,
    onDrop: RowDrop? = null,
) {
    // Selecting several tasks: a tap picks a row instead of opening it.
    val picked by vm.picked.collectAsState()
    val folded by vm.prefs.collapsedTasks.collectAsState()
    val collapsed = remember(folded) { folded.mapNotNull { it.removePrefix("t").toLongOrNull() }.toSet() }
    val rows = nest(tasks, collapsed)
    var dragId by remember { mutableStateOf<Long?>(null) }
    var dragDy by remember { mutableFloatStateOf(0f) }
    // Row id → top and height inside the card, for finding the drop target.
    val bounds = remember { mutableStateMapOf<Long, Pair<Float, Float>>() }
    val haptic = LocalHapticFeedback.current
    val currentRows by rememberUpdatedState(rows)
    // The gesture detector outlives recompositions; read the latest callback and tasks through these.
    val currentDrop by rememberUpdatedState(onDrop)
    fun latest(id: Long) = currentRows.firstOrNull { it.task.id == id }?.task

    fun dropTarget(): Pair<TaskEntity, DropZone>? {
        val id = dragId ?: return null
        val (top, h) = bounds[id] ?: return null
        val center = top + h / 2 + dragDy
        val hit = currentRows.firstOrNull { n ->
            n.task.id != id && bounds[n.task.id]?.let { (t, hh) -> center >= t && center < t + hh } == true
        } ?: return null
        return hit.task to if (dragDy > 0) DropZone.AFTER else DropZone.BEFORE
    }

    fun toggleFold(id: Long) {
        val k = "t$id"
        vm.prefs.setCollapsedTasks(if (k in folded) folded - k else folded + k)
    }

    Column {
        for (n in rows) {
            val t = n.task
            key(t.id) {
                val dragging = dragId == t.id
                val target = if (dragId != null) dropTarget() else null
                val line = target?.takeIf { it.first.id == t.id }?.second
                TaskRow(
                    task = t,
                    project = data.projectMap[t.projectId],
                    labels = t.labelIdList.mapNotNull { data.labelMap[it] },
                    showProject = showProject,
                    onToggle = { vm.toggleDone(t) },
                    onClick = { if (picked == null) vm.openTaskId.value = t.id else vm.togglePicked(t.id) },
                    selected = picked?.contains(t.id) == true,
                    onDelete = { onDelete(t) },
                    onLongClick = { if (picked == null) vm.actionsTaskId.value = t.id else vm.togglePicked(t.id) },
                    nesting = RowNesting(n.depth, n.childCount, t.id in collapsed) { toggleFold(t.id) },
                    gestures = onDrop?.takeIf { picked == null }?.let {
                        Modifier.rowGestures(
                            t.id,
                            onClick = { vm.openTaskId.value = t.id },
                            onLongPress = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                dragId = t.id
                                dragDy = 0f
                            },
                            onDrag = { dragDy += it },
                            onEnd = { moved ->
                                val tg = dropTarget()
                                dragId = null
                                dragDy = 0f
                                val dragged = latest(t.id)
                                if (!moved) vm.actionsTaskId.value = t.id
                                else if (tg != null && dragged != null) currentDrop?.drop(dragged, tg.first, tg.second)
                            },
                        )
                    },
                    modifier = Modifier
                        .onGloballyPositioned { bounds[t.id] = it.positionInParent().y to it.size.height.toFloat() }
                        .then(if (dragging) Modifier.zIndex(1f).graphicsLayer { translationY = dragDy; shadowElevation = 12f; alpha = 0.95f } else Modifier)
                        .then(
                            if (line == null) Modifier else Modifier.drawWithContent {
                                drawContent()
                                val y = if (line == DropZone.BEFORE) 0f else size.height
                                drawLine(Accent, Offset(16.dp.toPx(), y), Offset(size.width - 16.dp.toPx(), y), 2.dp.toPx())
                            },
                        ),
                )
            }
        }
    }
}

/**
 * Tap, long press and drag in one detector, so they don't fight: a tap
 * opens, a long press picks the row up, moving it drags, and letting go
 * without moving reports `moved = false`. Scrolling and swiping consume the
 * pointer first, which cancels the long press.
 */
private fun Modifier.rowGestures(
    key: Any,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onDrag: (Float) -> Unit,
    onEnd: (moved: Boolean) -> Unit,
): Modifier = semantics {
    onClick { onClick(); true }
    onLongClick { onLongPress(); onEnd(false); true }
}.pointerInput(key) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val long = awaitLongPressOrCancellation(down.id)
        if (long == null) {
            val up = currentEvent.changes.firstOrNull { it.id == down.id }
            if (up != null && !up.pressed && !up.isConsumed && !down.isConsumed) {
                up.consume()
                onClick()
            }
            return@awaitEachGesture
        }
        long.consume()
        onLongPress()
        var travelled = 0f
        drag(long.id) { change ->
            val dy = change.positionChange().y
            travelled += abs(dy)
            onDrag(dy)
            change.consume()
        }
        onEnd(travelled > viewConfiguration.touchSlop)
    }
}
