package org.opentick.android.ui.focus

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.max
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.opentick.android.ai.clock
import org.opentick.android.data.filter
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.Page
import org.opentick.android.ui.components.ConfirmDialog
import org.opentick.android.ui.components.OtButton
import org.opentick.android.ui.components.PageHeader
import org.opentick.android.ui.components.Segments
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.PrioHigh
import org.opentick.android.ui.theme.Q4Green

/** The Pomodoro timer and stopwatch, with the focus history below. */
@Composable
fun FocusScreen(vm: MainViewModel, onBack: (() -> Unit)? = null) {
    val p = LocalExtra.current
    val focus = vm.focus
    val s by focus.state.collectAsState()
    var full by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    val mode by vm.prefs.mode.collectAsState()
    LaunchedEffect(mode) { focus.load() }
    Column(Modifier.fillMaxSize().background(p.page)) {
        PageHeader("Pomodoro", onBack = onBack, actions = {
            IconButton(onClick = { full = true }) { Icon(Icons.Outlined.Fullscreen, "Full screen", tint = p.icon) }
            IconButton(onClick = { vm.open(Page.POMO_SETTINGS) }) { Icon(Icons.Outlined.Settings, "Focus settings", tint = p.icon) }
        })
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Timer(vm, s)
            Overview(vm)
            Records(vm) { adding = true }
        }
    }
    if (full) FullScreenTimer(focus) { full = false }
    if (adding) AddRecordSheet(vm) { adding = false }
}

/** The clock of the timer, ticking while it runs. */
@Composable
private fun rememberTimer(focus: FocusStore, s: FocusState): Pair<String, Float> {
    val settings by focus.settingsFlow.collectAsState()
    var now by remember { mutableLongStateOf(0) }
    LaunchedEffect(s.running) { while (s.running) { now = System.currentTimeMillis(); delay(250) } }
    // Read again at every tick and change.
    return remember(s, now, settings) {
        val elapsed = focus.elapsed()
        val length = focus.length()
        val left = focus.remaining()
        if (length == null || left == null) focusClock(elapsed / 1000) to elapsed % 3_600_000 / 3_600_000f
        else focusClock((left + 999) / 1000) to elapsed.toFloat() / length
    }
}

private fun status(s: FocusState) = when {
    s.phase == "break" -> if (s.longBreak) "Long break" else "Short break"
    s.phase == "focus" -> if (s.running) "Focusing" else "Paused"
    else -> if (s.mode == "pomo") "Pomo" else "Stopwatch"
}

@Composable
private fun Timer(vm: MainViewModel, s: FocusState) {
    val p = LocalExtra.current
    val focus = vm.focus
    val data by vm.data.collectAsState()
    val settings by vm.prefs.focusSettings.collectAsState()
    val (clock, progress) = rememberTimer(focus, s)
    var picking by remember { mutableStateOf(false) }
    val task = data.tasks.find { it.id == s.taskId }
    val color = if (s.phase == "break") Q4Green else Accent
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Segments(listOf("pomo" to "Pomo", "stopwatch" to "Stopwatch"), s.mode, Modifier.width(240.dp).alpha(if (s.idle) 1f else 0.5f)) { focus.setMode(it) }
        Row(Modifier.clip(CircleShape).clickable { picking = true }.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(task?.title ?: "Focus on a task", color = if (task != null) p.text else p.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 260.dp))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = p.count, modifier = Modifier.size(20.dp))
        }
        Box(Modifier.size(264.dp), contentAlignment = Alignment.Center) {
            Ring(progress, color, p.divider)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val adjustable = focus.length() != null
                    if (adjustable) Adjust(Icons.Rounded.Remove, "Take off 5 minutes", focus.canAdjust(-5)) { focus.adjust(-5) }
                    Text(clock, fontSize = if (clock.length > 5) 38.sp else 46.sp, fontWeight = FontWeight.Light, color = p.text)
                    if (adjustable) Adjust(Icons.Rounded.Add, "Add 5 minutes", focus.canAdjust(5)) { focus.adjust(5) }
                }
                Text(status(s), color = p.textTertiary)
                if (s.mode == "pomo") Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (i in 1..settings.longBreakEvery.coerceIn(1, 12)) Box(Modifier.size(7.dp).clip(CircleShape).background(if (i <= s.pomoCount) Accent else p.divider))
                }
            }
        }
        Controls(vm, s)
        if (s.phase == "focus") OutlinedTextField(
            s.note, { focus.setNote(it) }, modifier = Modifier.fillMaxWidth(), label = { Text("Focus note") }, placeholder = { Text("What do you have in mind?") }, maxLines = 4,
        )
    }
    if (picking) TaskPicker(vm, s.taskId, { picking = false }) { focus.setTask(it) }
}

@Composable
private fun Ring(progress: Float, color: Color, track: Color) {
    Canvas(Modifier.fillMaxSize()) {
        val stroke = 10.dp.toPx()
        val inset = Offset(stroke / 2, stroke / 2)
        val arc = Size(size.width - stroke, size.height - stroke)
        drawArc(track, 0f, 360f, false, inset, arc, style = Stroke(stroke))
        if (progress > 0) drawArc(color, -90f, 360f * progress.coerceAtMost(1f), false, inset, arc, style = Stroke(stroke, cap = StrokeCap.Round))
    }
}

@Composable
private fun Adjust(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick, enabled = enabled, modifier = Modifier.size(36.dp)) { Icon(icon, label, tint = LocalExtra.current.textTertiary.copy(alpha = if (enabled) 1f else 0.3f), modifier = Modifier.size(18.dp)) }
}

@Composable
private fun Controls(vm: MainViewModel, s: FocusState) {
    val focus = vm.focus
    var ending by remember(s.phase) { mutableStateOf<EarlyEnd?>(null) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            s.idle -> OtButton("Start") { focus.start() }
            s.phase == "break" -> {
                if (!s.running) OtButton("Start break") { focus.resume() }
                OtButton("Skip break", primary = false) { focus.stop() }
            }
            s.running -> OtButton("Pause") { focus.pause() }
            else -> OtButton("Continue") { focus.resume() }
        }
        if (s.phase == "focus") OtButton("End", primary = false) { ending = focus.earlyEnd() ?: run { focus.stop(); null } }
    }
    ending?.let { kind ->
        EndPrompt(kind, { ending = null }) { complete, save -> focus.endEarly(complete, save); ending = null }
    }
}

/** TickTick's confirmation for ending a pomo before its time. */
@Composable
private fun EndPrompt(kind: EarlyEnd, onDismiss: () -> Unit, onEnd: (complete: Boolean, save: Boolean) -> Unit) {
    val (title, text) = when (kind) {
        EarlyEnd.COMPLETE -> "Complete ahead of time?" to "Less than 5 minutes are left. It still counts as a pomo."
        EarlyEnd.SAVE_OR_ABANDON -> "End the pomo in advance?" to "The pomo is still going. Save the time focused so far? It is kept as focus time but does not count as a pomo."
        EarlyEnd.ABANDON -> "Abandon this focus?" to "The record can't be saved because the focus duration is less than 5 minutes."
    }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = LocalExtra.current.card, title = { Text(title) }, text = { Text(text) },
        confirmButton = {
            if (kind != EarlyEnd.ABANDON) TextButton(onClick = { onEnd(false, false) }) { Text("Abandon", color = PrioHigh) }
            TextButton(onClick = { onEnd(kind == EarlyEnd.COMPLETE, kind == EarlyEnd.SAVE_OR_ABANDON) }) {
                when (kind) {
                    EarlyEnd.COMPLETE -> Text("Complete", color = Accent)
                    EarlyEnd.SAVE_OR_ABANDON -> Text("Save", color = Accent)
                    EarlyEnd.ABANDON -> Text("Abandon", color = PrioHigh)
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Big digits on black that keep the screen on. */
@Composable
private fun FullScreenTimer(focus: FocusStore, onDismiss: () -> Unit) {
    val s by focus.state.collectAsState()
    val (clock) = rememberTimer(focus, s)
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        DisposableEffect(view) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
        Box(Modifier.fillMaxSize().background(Color.Black).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(clock, fontSize = if (clock.length > 5) 76.sp else 104.sp, fontWeight = FontWeight.Light, color = Color.White, maxLines = 1)
                Text(status(s), color = Color.Gray, fontSize = 18.sp)
                Spacer(Modifier.height(32.dp))
                IconButton(onClick = { if (s.idle) focus.start() else if (s.running) focus.pause() else focus.resume() }, modifier = Modifier.size(64.dp)) {
                    Icon(if (s.running) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (s.running) "Pause" else "Start", tint = Color.White, modifier = Modifier.size(44.dp))
                }
            }
        }
    }
}

/** The open tasks, to link one to the timer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TaskPicker(vm: MainViewModel, selected: Long, onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    val p = LocalExtra.current
    val data by vm.data.collectAsState()
    var query by remember { mutableStateOf("") }
    val tasks = remember(data, query) { data.tasks.filter { !it.done && it.title.contains(query.trim(), ignoreCase = true) }.take(50) }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = p.card) {
        OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("Search") }, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp))
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp).navigationBarsPadding(), contentPadding = PaddingValues(vertical = 8.dp)) {
            item { PickerRow("No task", selected == 0L) { onPick(0); onDismiss() } }
            items(tasks, key = { it.id }) { t -> PickerRow(t.title, t.id == selected) { onPick(t.id); onDismiss() } }
        }
    }
}

@Composable
private fun PickerRow(title: String, selected: Boolean, onClick: () -> Unit) {
    Text(title, color = if (selected) Accent else LocalExtra.current.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 13.dp))
}

/** What the timer asks wherever the user is: a phase that ended, or moving a session to another task. */
@Composable
fun FocusPrompts(vm: MainViewModel) {
    val focus = vm.focus
    val s by focus.state.collectAsState()
    val data by vm.data.collectAsState()
    val switchTo by vm.focusSwitch.collectAsState()
    switchTo?.let { id ->
        val title = data.tasks.find { it.id == id }?.title.orEmpty()
        val kind = if (s.mode == "pomo") "pomo" else "stopwatch"
        ConfirmDialog("Switch the task?", "There is already a $kind running. Switch it to “$title” and continue the timing?", "Switch", { vm.focusSwitch.value = null }) { focus.setTask(id) }
    }
    val prompt = s.prompt ?: return
    val scope = rememberCoroutineScope()
    var minutes by remember(s.last?.start) { mutableStateOf<Int?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(5000); now = System.currentTimeMillis() } }
    val last = s.last
    AlertDialog(
        onDismissRequest = focus::dismissPrompt, containerColor = LocalExtra.current.card,
        title = { Text(if (prompt == "pomoDone") "You've got a pomo!" else if (s.phase == "focus") "Break ended. Starting the next pomo now." else "Relax done. Ready for the next pomo?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                data.tasks.find { it.id == s.taskId }?.let { Text(it.title, color = Accent) }
                if (prompt == "pomoDone") {
                    Text(if (s.longBreak) "Great work! Time for a long break." else "Time for a short break.")
                    if (last != null) {
                        val focused = (last.duration / 60).toInt()
                        val shown = minutes ?: focused
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Focused for ${focusMinutes(shown)}", Modifier.weight(1f))
                            Adjust(Icons.Rounded.Remove, "Shorter", shown > 1) { minutes = shown - 1 }
                            Adjust(Icons.Rounded.Add, "Longer", shown < focused) { minutes = shown + 1 }
                        }
                        val extra = ((now - last.end) / 60_000).toInt()
                        if (extra >= 1) TextButton(onClick = { scope.launch { if (focus.addExtraTime()) { minutes = null; now = System.currentTimeMillis() } } }) { Text("Add extra time (+${focusMinutes(extra)})", color = Accent) }
                    }
                }
            }
        },
        confirmButton = {
            fun close(then: () -> Unit) {
                minutes?.let { m -> scope.launch { focus.editLastDuration(m) } }
                focus.dismissPrompt()
                then()
            }
            when {
                s.phase == "break" && !s.running -> TextButton(onClick = { close(focus::resume) }) { Text("Start break", color = Accent) }
                s.idle -> TextButton(onClick = { close { focus.start() } }) { Text("Start pomo", color = Accent) }
                else -> TextButton(onClick = { close { } }) { Text("OK", color = Accent) }
            }
        },
        dismissButton = {
            if (s.phase != "focus") TextButton(onClick = {
                minutes?.let { m -> scope.launch { focus.editLastDuration(m) } }
                if (s.phase == "break") focus.stop() else focus.dismissPrompt()
            }) { Text("Exit") }
        },
    )
}
