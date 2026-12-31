package org.opentick.android.ui.people

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opentick.android.data.AccountMode
import org.opentick.android.data.ApiLinkedinCsvResult
import org.opentick.android.linkedin.ConnectionsCsv
import org.opentick.android.linkedin.ConnectionsFile
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.habits.HabitsStore
import org.opentick.android.ui.settings.SettingsCard
import org.opentick.android.ui.settings.SettingsPage
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.Green
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.PrioHigh

/**
 * Reusable launcher + confirmation/result dialogs for importing a LinkedIn
 * Connections.csv file or data-export ZIP via Android's Storage Access Framework.
 */
@Composable
fun rememberConnectionsImportLauncher(vm: MainViewModel): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val p = LocalExtra.current
    var pending by remember { mutableStateOf<ConnectionsCsv?>(null) }
    var importing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<ApiLinkedinCsvResult, Int?>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val parsed = withContext(Dispatchers.IO) {
                    val name = queryDisplayName(context, uri)
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        ConnectionsFile.read(stream, name)
                    } ?: throw IllegalStateException("Couldn't open the selected file.")
                }
                pending = parsed
            } catch (e: Exception) {
                error = e.message ?: "Couldn't read that file."
            }
        }
    }

    pending?.let { file ->
        AlertDialog(
            onDismissRequest = { if (!importing) pending = null },
            title = { Text("Import LinkedIn connections") },
            text = {
                Column {
                    Text(file.displayName, fontWeight = FontWeight.SemiBold, color = p.text)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Found about ${file.approxRows} ${if (file.approxRows == 1) "connection" else "connections"}. Existing contacts are matched by LinkedIn URL and locked fields are preserved.",
                        color = p.textSecondary,
                        fontSize = 14.sp,
                    )
                    if (importing) {
                        Spacer(Modifier.height(14.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Accent)
                            Spacer(Modifier.width(10.dp))
                            Text("Importing…", color = p.textSecondary, fontSize = 13.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !importing,
                    onClick = {
                        importing = true
                        scope.launch {
                            try {
                                val res = vm.linkedin.importCsv(file.csv)
                                pending = null
                                result = res
                            } catch (e: Exception) {
                                pending = null
                                error = HabitsStore.errorText(e)
                            } finally {
                                importing = false
                            }
                        }
                    },
                ) { Text("Import", color = Accent) }
            },
            dismissButton = {
                TextButton(enabled = !importing, onClick = { pending = null }) { Text("Cancel", color = p.textSecondary) }
            },
            containerColor = p.card,
        )
    }

    result?.let { (res, queue) ->
        AlertDialog(
            onDismissRequest = { result = null },
            title = { Text("Connections imported") },
            text = {
                Column {
                    Text("Added ${res.created}, updated ${res.updated}, skipped ${res.skipped}.", color = p.text)
                    if (queue != null && queue > 0) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "$queue ${if (queue == 1) "contact still lacks" else "contacts still lack"} full work or school history. Open any contact to refresh from LinkedIn, or use the browser extension on desktop to fill them in.",
                            color = p.textSecondary,
                            fontSize = 13.sp,
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { result = null }) { Text("Done", color = Accent) } },
            containerColor = p.card,
        )
    }

    error?.let { msg ->
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text("Import failed") },
            text = { Text(msg, color = p.textSecondary) },
            confirmButton = { TextButton(onClick = { error = null }) { Text("OK", color = Accent) } },
            containerColor = p.card,
        )
    }

    return {
        picker.launch(arrayOf("text/csv", "text/comma-separated-values", "application/zip", "application/octet-stream"))
    }
}

private fun queryDisplayName(context: android.content.Context, uri: Uri): String {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) return cursor.getString(idx).orEmpty()
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "Connections.csv"
}

/** Settings → People & LinkedIn: connect/disconnect LinkedIn session and import Connections.csv. */
@Composable
fun PeopleSettingsPage(vm: MainViewModel) {
    val p = LocalExtra.current
    val mode by vm.prefs.mode.collectAsState()
    val connected by vm.linkedin.connected.collectAsState()
    val launchCsv = rememberConnectionsImportLauncher(vm)

    LaunchedEffect(Unit) { vm.linkedin.refreshConnection() }

    SettingsPage("People & LinkedIn", vm::back) {
        SettingsCard {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text("LinkedIn session", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = p.text)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (connected) "Connected. You can import or refresh LinkedIn profiles directly from People or by sharing a profile from the LinkedIn app."
                    else "Sign in once to import or refresh contacts from LinkedIn profiles on your phone.",
                    fontSize = 13.sp,
                    color = p.textSecondary,
                )
                Spacer(Modifier.height(12.dp))
                if (connected) {
                    Text("Connected", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Green)
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { vm.linkedin.disconnect() },
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("Disconnect LinkedIn", color = PrioHigh) }
                } else {
                    Button(
                        onClick = { vm.linkedin.startConnect() },
                        enabled = mode == AccountMode.SERVER,
                        colors = ButtonDefaults.buttonColors(containerColor = Accent),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("Connect LinkedIn") }
                }
            }
        }

        SettingsCard {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text("Bulk import (Connections.csv)", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = p.text)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Import Connections.csv or the full LinkedIn data export ZIP directly from your phone.",
                    fontSize = 13.sp,
                    color = p.textSecondary,
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = launchCsv,
                    enabled = mode == AccountMode.SERVER,
                    colors = ButtonDefaults.buttonColors(containerColor = Accent),
                    shape = RoundedCornerShape(12.dp),
                ) { Text("Choose CSV or ZIP") }
            }
        }
    }
}
