package org.opentick.android.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.opentick.android.ui.components.SettingsRow
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.PrioHigh

@Composable
internal fun Label(text: String) {
    Text(text, fontSize = 14.sp, color = LocalExtra.current.textSecondary, modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 2.dp))
}

@Composable
internal fun RadioRow(title: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 16.sp, color = LocalExtra.current.text, modifier = Modifier.weight(1f))
        RadioButton(selected, onClick, colors = RadioButtonDefaults.colors(selectedColor = Accent))
    }
}

@Composable
internal fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    val p = LocalExtra.current
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, color = p.text)
            if (subtitle != null) Text(subtitle, fontSize = 13.sp, color = p.textTertiary)
        }
        Switch(checked, onChange, colors = SwitchDefaults.colors(checkedTrackColor = Accent))
    }
}

@Composable
internal fun Stepper(title: String, value: Int, range: IntRange, step: Int, unit: String = "min", onChange: (Int) -> Unit) {
    val p = LocalExtra.current
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontSize = 16.sp, color = p.text)
        TextButton(onClick = { onChange((value - step).coerceIn(range)) }) { Text("−", fontSize = 18.sp, color = Accent) }
        Text(if (unit.isEmpty()) "$value" else "$value $unit", color = p.text)
        TextButton(onClick = { onChange((value + step).coerceIn(range)) }) { Text("+", fontSize = 18.sp, color = Accent) }
    }
}

/** A row that picks one of [options] from a menu. */
@Composable
internal fun <T> SelectRow(title: String, value: T, options: List<Pair<T, String>>, onChange: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        SettingsRow(null, Accent, title, value = options.firstOrNull { it.first == value }?.second ?: "$value", onClick = { open = true })
        DropdownMenu(open, { open = false }, shape = RoundedCornerShape(16.dp), containerColor = LocalExtra.current.card) {
            for ((v, name) in options) {
                DropdownMenuItem(
                    text = { Text(name, color = if (v == value) Accent else LocalExtra.current.text) },
                    onClick = { open = false; onChange(v) },
                )
            }
        }
    }
}

/** A labelled text field inside a settings card. */
@Composable
internal fun FieldRow(label: String, value: String, placeholder: String = "", secret: Boolean = false, lines: Int = 1, keyboard: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange,
        label = { Text(label) },
        placeholder = { if (placeholder.isNotEmpty()) Text(placeholder, maxLines = lines, overflow = TextOverflow.Ellipsis) },
        singleLine = lines == 1,
        minLines = lines,
        maxLines = if (lines == 1) 1 else 12,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = lines > 1, keyboardType = if (secret) KeyboardType.Password else keyboard),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp),
    )
}

/** Small print under or above a settings card. */
@Composable
internal fun Note(text: String, error: Boolean = false) {
    val p = LocalExtra.current
    Text(text, fontSize = 13.sp, lineHeight = 18.sp, color = if (error) PrioHigh else p.textTertiary, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
}

@Composable
internal fun NoteLink(text: String, url: String) {
    val context = LocalContext.current
    Text(
        text, fontSize = 13.sp, color = Accent,
        modifier = Modifier.clickable { openLink(context, url) }.padding(horizontal = 20.dp, vertical = 4.dp),
    )
}

/** Opens [url] in the browser, if there is one. */
fun openLink(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
