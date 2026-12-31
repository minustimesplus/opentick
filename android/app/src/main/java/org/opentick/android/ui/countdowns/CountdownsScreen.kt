package org.opentick.android.ui.countdowns

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.opentick.android.data.AccountMode
import org.opentick.android.data.ApiCountdown
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.components.OtFab
import org.opentick.android.ui.components.PageHeader
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.PrioHigh
import org.opentick.android.ui.theme.parseHex
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private data class CountdownRowData(val countdown: ApiCountdown, val state: CountdownState)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CountdownsScreen(vm: MainViewModel) {
    val store = vm.countdowns
    val items by store.countdowns.collectAsState()
    val loading by store.loading.collectAsState()
    val loaded by store.loaded.collectAsState()
    val error by store.error.collectAsState()
    val mode by vm.prefs.mode.collectAsState()

    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ApiCountdown?>(null) }

    LaunchedEffect(mode) { store.load() }

    val today = remember { LocalDate.now() }
    val rows = remember(items, today) {
        items.map { CountdownRowData(it, countdownState(it, today)) }
            .sortedWith { a, b ->
                val c = compareCountdowns(a.state, b.state)
                if (c != 0) c else a.countdown.title.compareTo(b.countdown.title, ignoreCase = true)
            }
    }
    val upcoming = remember(rows) { rows.filter { it.state.days >= 0 } }
    val passed = remember(rows) { rows.filter { it.state.days < 0 } }
    val p = LocalExtra.current

    Box(Modifier.fillMaxSize().background(p.page)) {
        Column(Modifier.fillMaxSize()) {
            PageHeader(
                "Countdowns",
                onBack = vm::back,
                actions = {
                    if (mode == AccountMode.SERVER) {
                        IconButton(onClick = { adding = true }) {
                            Icon(Icons.Rounded.Add, "Add countdown", tint = p.icon, modifier = Modifier.size(26.dp))
                        }
                    }
                },
            )

            PullToRefreshBox(
                isRefreshing = loading,
                onRefresh = { store.load() },
                modifier = Modifier.fillMaxSize(),
            ) {
                when {
                    error != null && items.isEmpty() -> {
                        CountdownsEmptyState(
                            emoji = "⏳",
                            title = "Countdowns unavailable",
                            subtitle = error!!,
                            actionLabel = if (mode == AccountMode.SERVER) "Retry" else null,
                            onAction = { store.load() },
                        )
                    }
                    loaded && rows.isEmpty() -> {
                        CountdownsEmptyState(
                            emoji = "⏳",
                            title = "No countdowns yet",
                            subtitle = "Track upcoming trips, birthdays, and anniversaries.",
                            actionLabel = if (mode == AccountMode.SERVER) "Add Countdown" else null,
                            onAction = { adding = true },
                        )
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 104.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (error != null) {
                                item(key = "err") {
                                    Text(error!!, fontSize = 13.sp, color = PrioHigh, modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp))
                                }
                            }
                            items(upcoming, key = { it.countdown.id }) { row ->
                                CountdownCard(row) { editing = row.countdown }
                            }
                            if (passed.isNotEmpty()) {
                                item(key = "passed-header") {
                                    Text(
                                        "Passed",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = p.textTertiary,
                                        modifier = Modifier.padding(start = 4.dp, top = if (upcoming.isEmpty()) 2.dp else 10.dp, bottom = 2.dp),
                                    )
                                }
                                items(passed, key = { it.countdown.id }) { row ->
                                    CountdownCard(row) { editing = row.countdown }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (mode == AccountMode.SERVER) {
            OtFab(
                onClick = { adding = true },
                modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 22.dp, bottom = 22.dp),
            )
        }
    }

    if (adding) {
        CountdownSheet(
            initial = null,
            onDismiss = { adding = false },
            onSave = { title, date, type, repeatYearly, icon, hexColor, done ->
                store.create(title, date, type, repeatYearly, icon, hexColor) { ok ->
                    done()
                    if (ok) adding = false
                }
            },
            onDelete = null,
        )
    }
    editing?.let { current ->
        CountdownSheet(
            initial = current,
            onDismiss = { editing = null },
            onSave = { title, date, type, repeatYearly, icon, hexColor, done ->
                store.update(current.id, title, date, type, repeatYearly, icon, hexColor) { ok ->
                    done()
                    if (ok) editing = null
                }
            },
            onDelete = { done ->
                store.delete(current.id) { ok ->
                    done()
                    if (ok) editing = null
                }
            },
        )
    }
}

@Composable
private fun CountdownCard(row: CountdownRowData, onClick: () -> Unit) {
    val p = LocalExtra.current
    val c = row.countdown
    val s = row.state
    val color = parseHex(c.hexColor, Accent)
    val isToday = s.days == 0
    val isPast = s.days < 0
    val cardBg = if (isToday) lerp(p.card, color, if (p.dark) 0.20f else 0.11f) else p.card
    val emoji = c.icon.ifBlank { CountdownType.of(c.type).defaultIcon }
    val detail = remember(c, s) {
        val base = countdownDetail(c, s)
        val since = countdownSince(c, s)
        if (since != null) "$base · $since" else base
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(14.dp))
            .background(cardBg)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 4dp left accent bar matching CountdownsView.vue
        Box(Modifier.width(4.dp).fillMaxHeight().background(color))
        Row(
            modifier = Modifier.weight(1f).padding(start = 12.dp, end = 16.dp, top = 13.dp, bottom = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(emoji, fontSize = 22.sp)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    c.title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = p.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    detail,
                    fontSize = 12.sp,
                    color = p.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.End) {
                if (isToday) {
                    Text(
                        "Today",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = color,
                    )
                } else {
                    Text(
                        abs(s.days).toString(),
                        style = TextStyle(
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isPast) p.textTertiary else color,
                            fontFeatureSettings = "tnum",
                        ),
                    )
                    Text(
                        countdownUnit(s),
                        fontSize = 12.sp,
                        color = p.textTertiary,
                    )
                }
            }
        }
    }
}

@Composable
private fun CountdownsEmptyState(
    emoji: String,
    title: String,
    subtitle: String,
    actionLabel: String?,
    onAction: () -> Unit,
) {
    val p = LocalExtra.current
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(emoji, fontSize = 42.sp)
            Spacer(Modifier.height(12.dp))
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = p.text)
            Spacer(Modifier.height(6.dp))
            Text(subtitle, fontSize = 14.sp, color = p.textSecondary, textAlign = TextAlign.Center)
            if (actionLabel != null) {
                Spacer(Modifier.height(18.dp))
                Button(
                    onClick = onAction,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent),
                ) {
                    Text(actionLabel, color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CountdownSheet(
    initial: ApiCountdown?,
    onDismiss: () -> Unit,
    onSave: (title: String, date: LocalDate, type: CountdownType, repeatYearly: Boolean, icon: String, hexColor: String, done: () -> Unit) -> Unit,
    onDelete: ((done: () -> Unit) -> Unit)?,
) {
    val p = LocalExtra.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var type by remember { mutableStateOf(CountdownType.of(initial?.type)) }
    var date by remember { mutableStateOf(initial?.let { countdownDate(it.date) } ?: LocalDate.now()) }
    var repeatYearly by remember { mutableStateOf(initial?.repeatYearly ?: false) }
    var icon by remember { mutableStateOf(initial?.icon ?: "") }
    var colorHex by remember { mutableStateOf(initial?.hexColor?.removePrefix("#")?.ifBlank { "4772fa" } ?: "4772fa") }
    var pickingDate by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    val shownIcon = icon.ifBlank { type.defaultIcon }
    val pickedColor = parseHex(colorHex, Accent)
    val dateLabel = remember(date) { date.format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = p.card,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                if (initial == null) "Add Countdown" else "Edit Countdown",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = p.text,
            )

            // Type segmented control
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.page).padding(3.dp),
            ) {
                for (t in CountdownType.entries) {
                    val on = type == t
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (on) p.card else Color.Transparent)
                            .clickable {
                                type = t
                                if (initial == null) repeatYearly = t != CountdownType.COUNTDOWN
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            t.label,
                            fontSize = 13.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (on) p.text else p.textSecondary,
                        )
                    }
                }
            }

            // Icon preview + Name field
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(pickedColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(shownIcon, fontSize = 22.sp)
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { if (it.length <= 250) title = it },
                    singleLine = true,
                    placeholder = { Text(if (type == CountdownType.BIRTHDAY) "Anna's birthday" else "Trip to Japan") },
                    modifier = Modifier.weight(1f),
                )
            }

            // Date row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(p.page)
                    .clickable { pickingDate = true }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.CalendarToday, null, tint = Accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text(if (type == CountdownType.BIRTHDAY) "Birth date" else "Date", fontSize = 14.sp, color = p.textSecondary, modifier = Modifier.weight(1f))
                Text(dateLabel, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = p.text)
            }

            // Repeat yearly
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Repeat yearly", fontSize = 15.sp, color = p.text, modifier = Modifier.weight(1f))
                Switch(
                    checked = repeatYearly,
                    onCheckedChange = { repeatYearly = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Accent),
                )
            }

            // Emoji picker
            Text("Icon", fontSize = 12.sp, color = p.textTertiary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (em in COUNTDOWN_ICONS) {
                    val on = icon == em
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (on) Accent.copy(alpha = 0.16f) else p.page)
                            .then(if (on) Modifier.border(1.5.dp, Accent, RoundedCornerShape(9.dp)) else Modifier)
                            .clickable { icon = if (on) "" else em },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(em, fontSize = 19.sp)
                    }
                }
            }

            // Color swatches
            Text("Color", fontSize = 12.sp, color = p.textTertiary)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                for (hex in COUNTDOWN_COLORS) {
                    val sw = parseHex(hex, Accent)
                    val on = colorHex.equals(hex, ignoreCase = true)
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(sw)
                            .clickable { colorHex = hex },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (on) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }
            }

            // Action buttons
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (initial != null && onDelete != null) {
                    TextButton(enabled = !saving, onClick = { confirmingDelete = true }) {
                        Text("Delete", color = PrioHigh)
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(enabled = !saving, onClick = onDismiss) {
                    Text("Cancel", color = p.textSecondary)
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    enabled = !saving && title.isNotBlank(),
                    onClick = {
                        saving = true
                        onSave(title, date, type, repeatYearly, icon, colorHex) { saving = false }
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent),
                ) {
                    Text(if (saving) "Saving…" else "Save", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    if (pickingDate) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        date = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                    }
                    pickingDate = false
                }) { Text("OK", color = Accent) }
            },
            dismissButton = { TextButton(onClick = { pickingDate = false }) { Text("Cancel") } },
        ) {
            DatePicker(state = state)
        }
    }

    if (confirmingDelete && initial != null && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Delete countdown?") },
            text = { Text("Delete \"${initial.title}\"? This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmingDelete = false
                    saving = true
                    onDelete { saving = false }
                }) { Text("Delete", color = PrioHigh) }
            },
            dismissButton = { TextButton(onClick = { confirmingDelete = false }) { Text("Cancel") } },
        )
    }
}
