package org.opentick.android.ui.focus

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.opentick.android.reminders.FocusAlarm
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.Page
import org.opentick.android.ui.components.PageHeader
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.Q4Green

private const val ADJUST_STEP_MIN = 5

@Composable
fun FocusScreen(vm: MainViewModel) {
    val prefs = vm.prefs
    val context = LocalContext.current
    val s by FocusTimer.state.collectAsState()
    val stats by vm.focus.stats.collectAsState()
    val data by vm.data.collectAsState()
    val soundKey by prefs.focusSound.collectAsState()
    val soundVol by prefs.focusSoundVolume.collectAsState()
    val mode by prefs.mode.collectAsState()
    val p = LocalExtra.current

    val sound = remember(soundKey) { FocusSound.of(soundKey) }
    val defaultPomoMs = prefs.focusMinutes * 60_000L
    val shortBreakMs = prefs.breakMinutes * 60_000L
    val longBreakMs = prefs.longBreakMinutes * 60_000L
    val longBreakEvery = prefs.longBreakEvery.coerceIn(1, 12)

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showSound by remember { mutableStateOf(false) }
    var showTaskPicker by remember { mutableStateOf(false) }
    var confirmDiscardShort by remember { mutableStateOf(false) }

    LaunchedEffect(mode) { vm.focus.load() }

    // Keep white noise in sync with active focus state.
    LaunchedEffect(s.phase, s.running, sound, soundVol) {
        if (s.phase == FocusPhase.FOCUS && s.running && sound != FocusSound.NONE) {
            FocusAudio.start(sound, soundVol)
        } else {
            FocusAudio.stop()
        }
    }

    // Tick the clock while running and auto-complete countdown phases.
    LaunchedEffect(s.running, s.phase, s.targetDurationMs, s.segmentStartMs) {
        while (s.running) {
            now = System.currentTimeMillis()
            val rem = s.remainingMs(now, defaultPomoMs)
            if (rem != null && rem <= 0L) {
                FocusAlarm.cancel(context)
                if (s.phase == FocusPhase.FOCUS) {
                    val (next, completed) = s.endFocus(
                        nowMs = now,
                        shortBreakMs = shortBreakMs,
                        longBreakMs = longBreakMs,
                        longBreakEvery = longBreakEvery,
                        enterBreak = true,
                        minRecordSeconds = 1L,
                    )
                    FocusTimer.state.value = next
                    if (completed != null) vm.focus.recordSession(completed)
                } else if (s.phase == FocusPhase.BREAK) {
                    FocusTimer.state.value = s.finishBreak()
                }
                break
            }
            delay(250)
        }
    }

    val ringColor = if (s.phase == FocusPhase.BREAK) Q4Green else Accent
    val isCountdown = s.mode == FocusMode.POMO || s.phase == FocusPhase.BREAK
    val displayMs = if (isCountdown) {
        s.remainingMs(now, defaultPomoMs) ?: defaultPomoMs
    } else {
        s.elapsedMs(now)
    }
    val clockText = formatFocusClock(displayMs, roundUp = isCountdown)
    val progress = s.progress(now, defaultPomoMs)
    val statusText = when {
        s.phase == FocusPhase.BREAK -> s.breakKind.label
        s.phase == FocusPhase.FOCUS -> if (s.running) "Focusing" else "Paused"
        else -> s.mode.label
    }

    fun startFocus() {
        val t = System.currentTimeMillis()
        now = t
        val target = if (s.phase == FocusPhase.IDLE && s.mode == FocusMode.POMO && s.targetDurationMs in 60_000L..(180 * 60_000L)) {
            s.targetDurationMs
        } else {
            defaultPomoMs
        }
        val next = s.startFocus(t, target)
        FocusTimer.state.value = next
        next.countdownEndAtMs(t, defaultPomoMs)?.let { endAt ->
            FocusAlarm.schedule(context, endAt, "Focus session done. Time for a break!")
        }
    }

    fun pause() {
        val t = System.currentTimeMillis()
        now = t
        FocusTimer.state.value = s.pause(t)
        FocusAlarm.cancel(context)
    }

    fun resume() {
        val t = System.currentTimeMillis()
        now = t
        val next = s.resume(t)
        FocusTimer.state.value = next
        next.countdownEndAtMs(t, defaultPomoMs)?.let { endAt ->
            val msg = if (next.phase == FocusPhase.BREAK) "Break's over. Ready to focus?" else "Focus session done. Time for a break!"
            FocusAlarm.schedule(context, endAt, msg)
        }
    }

    fun endEarly(forceDiscard: Boolean = false) {
        val t = System.currentTimeMillis()
        now = t
        val elapsedSec = s.elapsedMs(t) / 1000L
        if (!forceDiscard && elapsedSec < 60L) {
            confirmDiscardShort = true
            return
        }
        FocusAlarm.cancel(context)
        val (next, completed) = s.endFocus(
            nowMs = t,
            shortBreakMs = shortBreakMs,
            longBreakMs = longBreakMs,
            longBreakEvery = longBreakEvery,
            enterBreak = false,
            minRecordSeconds = if (forceDiscard) Long.MAX_VALUE else 60L,
        )
        FocusTimer.state.value = next
        if (completed != null) {
            vm.focus.recordSession(completed)
            vm.message.value = "Recorded ${formatFocusMinutes(completed.durationSeconds / 60)} focus session"
        }
    }

    fun skipBreak() {
        FocusAlarm.cancel(context)
        FocusTimer.state.value = s.finishBreak()
    }

    fun adjust(deltaMin: Int) {
        val t = System.currentTimeMillis()
        now = t
        val next = s.adjust(deltaMin, t, defaultPomoMs)
        FocusTimer.state.value = next
        if (next.running) {
            next.countdownEndAtMs(t, defaultPomoMs)?.let { endAt ->
                val msg = if (next.phase == FocusPhase.BREAK) "Break's over. Ready to focus?" else "Focus session done. Time for a break!"
                FocusAlarm.schedule(context, endAt, msg)
            }
        }
    }

    Column(Modifier.fillMaxSize().background(p.page)) {
        PageHeader(
            "Focus",
            actions = {
                IconButton(onClick = { showSound = true }) {
                    Icon(
                        Icons.Outlined.Headphones,
                        "White noise",
                        tint = if (sound != FocusSound.NONE) Accent else p.icon,
                        modifier = Modifier.size(23.dp),
                    )
                }
                IconButton(onClick = { vm.open(Page.FOCUS_STATS) }) {
                    Icon(Icons.Outlined.BarChart, "Focus records & statistics", tint = p.icon, modifier = Modifier.size(24.dp))
                }
                IconButton(onClick = { vm.open(Page.POMO_SETTINGS) }) {
                    Icon(Icons.Outlined.Tune, "Focus settings", tint = p.icon, modifier = Modifier.size(23.dp))
                }
            },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Mode toggle: Pomo | Stopwatch
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(p.card)
                    .padding(3.dp),
            ) {
                for (m in FocusMode.entries) {
                    val active = s.mode == m
                    val enabled = s.phase == FocusPhase.IDLE || active
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (active) Accent.copy(alpha = 0.14f) else Color.Transparent)
                            .clickable(enabled = enabled) {
                                FocusTimer.state.value = s.copy(
                                    mode = m,
                                    targetDurationMs = if (m == FocusMode.POMO) defaultPomoMs else 0L,
                                )
                            }
                            .padding(horizontal = 22.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            m.label,
                            fontSize = 14.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = when {
                                active -> Accent
                                enabled -> p.textSecondary
                                else -> p.textTertiary
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Linked task chip
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(p.card)
                    .clickable { showTaskPicker = true }
                    .padding(start = 14.dp, end = if (s.taskLocalId != 0L) 6.dp else 14.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Outlined.TaskAlt,
                    null,
                    tint = if (s.taskLocalId != 0L) Accent else p.textTertiary,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    s.taskTitle.ifBlank { "Focus on a task…" },
                    fontSize = 14.sp,
                    color = if (s.taskLocalId != 0L) p.text else p.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(if (s.taskTitle.length > 26) 210.dp else androidx.compose.ui.unit.Dp.Unspecified),
                )
                if (s.taskLocalId != 0L) {
                    Spacer(Modifier.width(4.dp))
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .clickable {
                                FocusTimer.state.value = s.copy(taskLocalId = 0L, taskServerId = 0L, taskTitle = "")
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.Close, "Clear task", tint = p.textTertiary, modifier = Modifier.size(15.dp))
                    }
                }
            }

            Spacer(Modifier.height(22.dp))

            // Timer ring
            Box(Modifier.size(276.dp), contentAlignment = Alignment.Center) {
                val track = p.divider
                Canvas(Modifier.size(258.dp)) {
                    val stroke = 11.dp.toPx()
                    val inset = stroke / 2
                    val arcSize = Size(size.width - stroke, size.height - stroke)
                    drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
                    drawArc(ringColor, -90f, 360f * progress, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isCountdown) {
                            val canSub = s.canAdjust(-ADJUST_STEP_MIN, now, defaultPomoMs)
                            IconButton(
                                onClick = { adjust(-ADJUST_STEP_MIN) },
                                enabled = canSub,
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(Icons.Rounded.Remove, "Subtract 5 min", tint = if (canSub) p.textSecondary else p.divider, modifier = Modifier.size(18.dp))
                            }
                        }
                        Text(
                            clockText,
                            style = TextStyle(
                                fontSize = if (clockText.length > 5) 40.sp else 50.sp,
                                fontWeight = FontWeight.Light,
                                color = p.text,
                                fontFeatureSettings = "tnum",
                            ),
                        )
                        if (isCountdown) {
                            val canAdd = s.canAdjust(ADJUST_STEP_MIN, now, defaultPomoMs)
                            IconButton(
                                onClick = { adjust(ADJUST_STEP_MIN) },
                                enabled = canAdd,
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(Icons.Rounded.Add, "Add 5 min", tint = if (canAdd) p.textSecondary else p.divider, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(statusText, fontSize = 14.sp, color = p.textTertiary)
                    if (sound != FocusSound.NONE && s.phase == FocusPhase.FOCUS && s.running) {
                        Spacer(Modifier.height(4.dp))
                        Text("${sound.emoji} ${sound.label}", fontSize = 11.sp, color = Accent)
                    }
                }
            }

            // Cycle dots for Pomo mode
            if (s.mode == FocusMode.POMO) {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (i in 1..longBreakEvery) {
                        val done = i <= s.pomoCount
                        Box(
                            Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(if (done) Accent else p.divider),
                        )
                    }
                }
            }

            Spacer(Modifier.height(26.dp))

            // Controls
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                when (s.phase) {
                    FocusPhase.IDLE -> {
                        Button(
                            onClick = ::startFocus,
                            colors = ButtonDefaults.buttonColors(containerColor = ringColor),
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier.width(156.dp).height(50.dp),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Start", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    FocusPhase.FOCUS -> {
                        if (s.running) {
                            Button(
                                onClick = ::pause,
                                colors = ButtonDefaults.buttonColors(containerColor = ringColor),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier.width(156.dp).height(50.dp),
                            ) {
                                Icon(Icons.Rounded.Pause, null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Pause", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                        } else {
                            Button(
                                onClick = ::resume,
                                colors = ButtonDefaults.buttonColors(containerColor = ringColor),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier.width(142.dp).height(50.dp),
                            ) {
                                Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Continue", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            }
                            OutlinedButton(
                                onClick = { endEarly(false) },
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier.width(116.dp).height(50.dp),
                            ) {
                                Icon(Icons.Rounded.Stop, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("End", fontSize = 15.sp)
                            }
                        }
                    }
                    FocusPhase.BREAK -> {
                        if (!s.running) {
                            Button(
                                onClick = ::resume,
                                colors = ButtonDefaults.buttonColors(containerColor = ringColor),
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier.width(152.dp).height(50.dp),
                            ) {
                                Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Start Break", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        OutlinedButton(
                            onClick = ::skipBreak,
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier.width(136.dp).height(50.dp),
                        ) {
                            Icon(Icons.Rounded.SkipNext, null, modifier = Modifier.size(19.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Skip Break", fontSize = 14.sp)
                        }
                    }
                }
            }

            // Session note while focusing
            if (s.phase == FocusPhase.FOCUS) {
                Spacer(Modifier.height(18.dp))
                OutlinedTextField(
                    value = s.note,
                    onValueChange = { if (it.length <= 2000) FocusTimer.state.value = s.copy(note = it) },
                    placeholder = { Text("Add a focus note…") },
                    maxLines = 3,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(22.dp))

            // Today's Focus summary strip -> opens full Focus Records & Stats
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(p.card)
                    .clickable { vm.open(Page.FOCUS_STATS) }
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Today's Focus", fontSize = 12.sp, color = p.textTertiary)
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.Bottom) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                (stats?.todayPomos ?: 0L).toString(),
                                style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = p.text, fontFeatureSettings = "tnum"),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("pomos", fontSize = 12.sp, color = p.textTertiary, modifier = Modifier.padding(bottom = 2.dp))
                        }
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                formatFocusMinutes(stats?.todayFocusMinutes ?: 0L),
                                style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Accent, fontFeatureSettings = "tnum"),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("focused", fontSize = 12.sp, color = p.textTertiary, modifier = Modifier.padding(bottom = 2.dp))
                        }
                    }
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Records", tint = p.count)
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showSound) {
        WhiteNoiseSheet(
            selected = sound,
            volume = soundVol,
            onSelect = { picked ->
                prefs.setFocusSound(picked.key)
                if (s.phase == FocusPhase.FOCUS && s.running) {
                    FocusAudio.start(picked, soundVol)
                }
            },
            onVolume = { v ->
                prefs.setFocusSoundVolume(v)
                FocusAudio.setVolume(v)
            },
            onDismiss = { showSound = false },
        )
    }

    if (showTaskPicker) {
        TaskPickerSheet(
            tasks = data.open,
            selectedId = s.taskLocalId,
            onPick = { task ->
                FocusTimer.state.value = s.copy(
                    taskLocalId = task.id,
                    taskServerId = task.serverId ?: 0L,
                    taskTitle = task.title,
                )
                showTaskPicker = false
            },
            onClear = {
                FocusTimer.state.value = s.copy(taskLocalId = 0L, taskServerId = 0L, taskTitle = "")
                showTaskPicker = false
            },
            onDismiss = { showTaskPicker = false },
        )
    }

    if (confirmDiscardShort) {
        AlertDialog(
            onDismissRequest = { confirmDiscardShort = false },
            title = { Text("End short session?") },
            text = { Text("Focus sessions shorter than 1 minute aren't saved to your records.") },
            confirmButton = {
                TextButton(onClick = { confirmDiscardShort = false; endEarly(forceDiscard = true) }) {
                    Text("End & Discard", color = Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscardShort = false }) { Text("Keep Focusing") }
            },
        )
    }
}
