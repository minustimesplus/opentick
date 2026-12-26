package org.opentick.android.ui.countdown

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.util.Date
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.opentick.android.data.AccountMode
import org.opentick.android.data.ApiCountdown
import org.opentick.android.data.countdowns
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.components.ConfirmDialog
import org.opentick.android.ui.components.OtButton
import org.opentick.android.ui.components.OtFab
import org.opentick.android.ui.components.PageHeader
import org.opentick.android.ui.components.PickDate
import org.opentick.android.ui.components.SWATCHES
import org.opentick.android.ui.components.Segments
import org.opentick.android.ui.components.Swatches
import org.opentick.android.ui.tasks.EmptyState
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.PrioHigh
import org.opentick.android.ui.theme.parseHex
import org.opentick.android.util.formatShortDate

private const val DEFAULT_COLOR = "4772FA"
private val ICONS = listOf("⏳", "🎂", "💝", "💍", "✈️", "🏖️", "🎓", "🎉", "🎄", "🏠", "👶", "💼", "📚", "🏃", "⭐")
private val TYPES = listOf("countdown" to "Countdown", "anniversary" to "Anniversary", "birthday" to "Birthday")

/** Days to birthdays, trips and exams. A page with [onBack], or a tab without. */
@Composable
fun CountdownScreen(vm: MainViewModel, onBack: (() -> Unit)? = null) {
    val p = LocalExtra.current
    val store = vm.countdowns
    val items by store.items.collectAsState()
    val loaded by store.loaded.collectAsState()
    val error by store.error.collectAsState()
    val mode by vm.prefs.mode.collectAsState()
    var editing by remember { mutableStateOf<ApiCountdown?>(null) }
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(mode) {
        store.load()
        // Keeps the day counts right on a page left open over midnight.
        while (true) {
            delay(60_000)
            today = LocalDate.now()
        }
    }
    val rows = remember(items, today) {
        items.map { it to countdownState(it, today) }.sortedWith(compareBy(byCountdown) { r: Pair<ApiCountdown, CountdownState> -> r.second }.thenBy { it.first.title.lowercase() })
    }
    Box(Modifier.fillMaxSize().background(p.page)) {
        Column(Modifier.fillMaxSize()) {
            PageHeader("Countdowns", onBack = onBack)
            when {
                mode != AccountMode.SERVER -> EmptyState("Countdowns need an account", "They are kept on your OpenTick server. Sign in under Settings to use them.")
                rows.isEmpty() && error != null -> EmptyState("Couldn't load your countdowns", error!!)
                rows.isEmpty() && loaded -> EmptyState("No countdowns yet", "Count down to trips and deadlines, or keep track of anniversaries and birthdays.")
                else -> LazyColumn(
                    Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 110.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val (upcoming, passed) = rows.partition { it.second.days >= 0 }
                    items(upcoming, key = { it.first.id }) { (c, s) -> CountdownCard(c, s) { editing = c } }
                    if (passed.isNotEmpty()) item("passed") { Text("Passed", fontSize = 14.sp, color = p.textSecondary, modifier = Modifier.padding(start = 6.dp, top = 10.dp)) }
                    items(passed, key = { it.first.id }) { (c, s) -> CountdownCard(c, s) { editing = c } }
                }
            }
        }
        if (mode == AccountMode.SERVER) OtFab({ editing = ApiCountdown(hexColor = DEFAULT_COLOR) }, Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 22.dp, bottom = 22.dp))
    }
    editing?.let { c -> CountdownSheet(vm, c) { editing = null } }
}

/** "Turns 30 on 4 May", or the date of one that doesn't come back. */
internal fun countdownDetail(c: ApiCountdown, s: CountdownState): String {
    if (s.years == null) return formatShortDate(s.date)
    val whenText = formatShortDate(s.target)
    if (c.type == "birthday") return "Turns ${s.years} on $whenText"
    val years = if (s.years == 1) "1 year" else "${s.years} years"
    return "$years on $whenText" + if (c.type == "anniversary" && s.daysSince != null) " · ${s.daysSince} days since" else ""
}

@Composable
private fun CountdownCard(c: ApiCountdown, s: CountdownState, onClick: () -> Unit) {
    val p = LocalExtra.current
    val color = parseHex(c.hexColor)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.card).clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(color.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) { Text(c.icon.ifEmpty { defaultIcon(c.type) }, fontSize = 22.sp) }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(c.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = p.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(countdownDetail(c, s), fontSize = 13.sp, color = p.textTertiary)
        }
        if (s.days == 0) Text("Today", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = color)
        else Column(horizontalAlignment = Alignment.End) {
            val n = abs(s.days)
            Text("$n", fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, color = if (s.days > 0) color else p.textTertiary)
            Text((if (n == 1) "day " else "days ") + if (s.days > 0) "left" else "ago", fontSize = 12.sp, color = p.textTertiary)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CountdownSheet(vm: MainViewModel, initial: ApiCountdown, onDismiss: () -> Unit) {
    val p = LocalExtra.current
    var c by remember { mutableStateOf(initial) }
    var picking by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    fun run(block: suspend () -> Unit) {
        saving = true
        vm.attempt { try { block(); onDismiss() } finally { saving = false } }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = p.card) {
        Column(
            Modifier.navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(if (c.id == 0L) "Add Countdown" else "Edit Countdown", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = p.text)
            Segments(TYPES, c.type) { type ->
                // Anniversaries and birthdays come back every year; one-off countdowns usually don't.
                c = c.copy(type = type, repeatYearly = if (c.id == 0L) type != "countdown" else c.repeatYearly)
            }
            OutlinedTextField(
                c.title, { c = c.copy(title = it.take(250)) }, singleLine = true, modifier = Modifier.fillMaxWidth(), label = { Text("Name") },
                leadingIcon = { Text(c.icon.ifEmpty { defaultIcon(c.type) }, fontSize = 20.sp) },
                placeholder = { Text(if (c.type == "birthday") "e.g. Anna's birthday" else "e.g. Trip to Japan") },
            )
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.page).clickable { picking = true }.padding(14.dp)) {
                Text(if (c.type == "birthday") "Date of birth" else "Date", color = p.text, modifier = Modifier.weight(1f))
                Text(if (c.date.isEmpty()) "Pick a date" else formatShortDate(countdownDate(c.date)), color = Accent)
            }
            Row(Modifier.fillMaxWidth().clickable { c = c.copy(repeatYearly = !c.repeatYearly) }, verticalAlignment = Alignment.CenterVertically) {
                Text("Repeat every year", color = p.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Switch(c.repeatYearly, { c = c.copy(repeatYearly = it) }, colors = SwitchDefaults.colors(checkedTrackColor = Accent))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (i in ICONS) Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(if (c.icon == i) Accent.copy(alpha = 0.18f) else p.page).clickable { c = c.copy(icon = if (c.icon == i) "" else i) },
                    contentAlignment = Alignment.Center,
                ) { Text(i, fontSize = 20.sp) }
            }
            Swatches(c.hexColor, SWATCHES) { c = c.copy(hexColor = it) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                if (c.id != 0L) TextButton(onClick = { deleting = true }) { Text("Delete", color = PrioHigh) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("Cancel", color = p.textSecondary) }
                OtButton("Save", enabled = !saving && c.title.isNotBlank() && c.date.isNotEmpty()) { run { vm.countdowns.save(c.copy(title = c.title.trim())) } }
            }
        }
    }
    if (picking) PickDate(c.date.takeIf { it.isNotEmpty() }?.let(::countdownDate), { picking = false }) { c = c.copy(date = countdownDateValue(it)) }
    if (deleting) ConfirmDialog("Delete countdown?", "Delete the countdown “${c.title}”?", "Delete", { deleting = false }) { run { vm.countdowns.remove(c.id) } }
}
