package org.opentick.android.ui.people

import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.opentick.android.linkedin.LinkedinErrorKind
import org.opentick.android.linkedin.LinkedinWebHost
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.components.OtCard
import org.opentick.android.ui.components.PageHeader
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.PrioHigh

/**
 * Full-screen overlay hosting the LinkedIn WebView, progress indicator,
 * diff/preview screen, and error recovery. Uses a full-screen Box instead of
 * ModalBottomSheet so WebView scrolling and IME work cleanly.
 */
@Composable
fun LinkedinOverlay(
    vm: MainViewModel,
    onSaveAsTask: (String) -> Unit,
    onDoneOpenContact: (Long) -> Unit,
) {
    val store = vm.linkedin
    val host = vm.linkedinHost
    val state by store.state.collectAsState()
    if (state is LinkedinImportState.Idle) return

    val p = LocalExtra.current
    val context = LocalContext.current

    BackHandler {
        host.cancelInteractive()
        store.dismiss()
    }

    LaunchedEffect(state) {
        when (val s = state) {
            is LinkedinImportState.NeedsUser -> {
                val url = if (s.kind == NeedsUserKind.LOGIN) LinkedinWebHost.LOGIN_URL else (host.getOrCreateWebView()?.url ?: LinkedinWebHost.FEED_URL)
                host.openInteractive(url) { store.onInteractiveCompleted() }
            }
            is LinkedinImportState.Done -> {
                val verb = if (s.outcome.created) "Added" else "Updated"
                vm.people.message.value = "$verb ${s.name.ifBlank { "contact" }} from LinkedIn."
                store.dismiss()
                if (s.outcome.contactId > 0) onDoneOpenContact(s.outcome.contactId)
            }
            else -> host.cancelInteractive()
        }
    }

    DisposableEffect(Unit) {
        onDispose { host.cancelInteractive() }
    }

    Box(Modifier.fillMaxSize().background(p.page)) {
        // Keep the shared WebView attached and laid out while active; reveal it when NeedsUser.
        if (state is LinkedinImportState.Reading || state is LinkedinImportState.NeedsUser) {
            Column(Modifier.fillMaxSize()) {
                val title = when (val s = state) {
                    is LinkedinImportState.NeedsUser -> if (s.kind == NeedsUserKind.LOGIN) "Sign in to LinkedIn" else "LinkedIn security check"
                    else -> "LinkedIn"
                }
                PageHeader(title, onBack = { host.cancelInteractive(); store.dismiss() })
                if (state is LinkedinImportState.NeedsUser) {
                    val hint = if ((state as LinkedinImportState.NeedsUser).kind == NeedsUserKind.LOGIN) {
                        "Sign in with your LinkedIn email and password. Google sign-in does not work inside embedded views."
                    } else {
                        "Complete LinkedIn's security check below. OpenTick will continue automatically."
                    }
                    Text(
                        hint,
                        fontSize = 13.sp,
                        color = p.textSecondary,
                        modifier = Modifier.fillMaxWidth().background(p.card).padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
                AndroidView(
                    factory = { ctx ->
                        host.bindContext(ctx)
                        val wv = host.getOrCreateWebView()
                        if (wv != null) {
                            (wv.parent as? ViewGroup)?.removeView(wv)
                            wv.layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            wv
                        } else {
                            android.view.View(ctx)
                        }
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth().navigationBarsPadding(),
                )
            }
        }

        // Opaque surface over the WebView during automated reading, preview, saving, or errors.
        when (val s = state) {
            is LinkedinImportState.Reading -> ProgressSurface(
                title = "Reading LinkedIn profile",
                subtitle = s.url,
                sharedText = s.sharedText,
                onCancel = { store.dismiss() },
                onSaveAsTask = onSaveAsTask,
            )
            is LinkedinImportState.Saving -> ProgressSurface(
                title = "Saving to OpenTick",
                subtitle = s.url,
                sharedText = null,
                onCancel = { store.dismiss() },
                onSaveAsTask = onSaveAsTask,
            )
            is LinkedinImportState.Preview -> PreviewSurface(
                state = s,
                onToggleSkip = store::toggleSkipField,
                onConfirm = store::confirmSave,
                onCancel = store::dismiss,
                onSaveAsTask = onSaveAsTask,
            )
            is LinkedinImportState.Failed -> FailedSurface(
                state = s,
                onRetrySave = store::retrySave,
                onRetryRead = {
                    val u = s.url ?: return@FailedSurface
                    store.startImport(u, storedUrl = s.storedUrl, sharedText = s.sharedText)
                },
                onOpenBrowser = {
                    val u = s.url ?: return@FailedSurface
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                },
                onSaveAsTask = onSaveAsTask,
                onClose = store::dismiss,
            )
            is LinkedinImportState.NeedsUser,
            is LinkedinImportState.Done,
            is LinkedinImportState.Idle -> {}
        }
    }
}

@Composable
private fun ProgressSurface(
    title: String,
    subtitle: String,
    sharedText: String?,
    onCancel: () -> Unit,
    onSaveAsTask: (String) -> Unit,
) {
    val p = LocalExtra.current
    Column(Modifier.fillMaxSize().background(p.page)) {
        PageHeader(title, onBack = onCancel)
        Box(Modifier.weight(1f).fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Accent)
                Spacer(Modifier.height(16.dp))
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = p.text)
                Spacer(Modifier.height(6.dp))
                Text(subtitle, fontSize = 13.sp, color = p.textTertiary, textAlign = TextAlign.Center)
                if (!sharedText.isNullOrBlank()) {
                    Spacer(Modifier.height(20.dp))
                    TextButton(onClick = { onCancel(); onSaveAsTask(sharedText) }) {
                        Text("Save as task instead", color = Accent)
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewSurface(
    state: LinkedinImportState.Preview,
    onToggleSkip: (String) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onSaveAsTask: (String) -> Unit,
) {
    val p = LocalExtra.current
    val preview = state.preview
    val previous = preview?.previous
    val after = preview?.contact
    val isNew = state.create || previous == null
    var showExp by remember { mutableStateOf(false) }
    var showEdu by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(p.page)) {
        PageHeader(if (isNew) "Add from LinkedIn" else "Update from LinkedIn", onBack = onCancel)
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.olderServer || preview == null || after == null) {
                item {
                    OtCard {
                        Column(Modifier.padding(16.dp)) {
                            Text("Preview unavailable", fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = p.text)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Your OpenTick server doesn't support LinkedIn previews yet. You can still save the profile now; locked fields will be preserved.",
                                fontSize = 14.sp,
                                color = p.textSecondary,
                            )
                        }
                    }
                }
            } else {
                val diffs = LinkedinImportStore.scalarDiffs(previous, after)
                val lockedFields = previous?.lockedFields.orEmpty().toSet()
                val expWritten = preview.outcome.experiencesWritten
                val eduWritten = preview.outcome.educationsWritten
                val expLocked = "experiences" in lockedFields
                val eduLocked = "educations" in lockedFields
                val hasChanges = diffs.any { !it.locked } || expWritten || eduWritten

                item {
                    OtCard {
                        Column(Modifier.padding(16.dp)) {
                            Text(
                                after.name.ifBlank { state.effectiveUrl },
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold,
                                color = p.text,
                            )
                            val sub = contactSubtitle(after.toRow())
                            if (sub.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(sub, fontSize = 14.sp, color = p.textSecondary)
                            }
                            if (after.location.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(after.location, fontSize = 13.sp, color = p.textTertiary)
                            }
                            if (!isNew && !hasChanges) {
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    "Already up to date. Saving records this check.",
                                    fontSize = 13.sp,
                                    color = Accent,
                                )
                            }
                        }
                    }
                }

                if (diffs.isNotEmpty()) {
                    item {
                        OtCard {
                            Column(Modifier.padding(vertical = 8.dp)) {
                                Text(
                                    if (isNew) "Details" else "Field changes",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = p.textTertiary,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                )
                                for (d in diffs) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (d.locked) {
                                            Icon(Icons.Outlined.Lock, "Locked", tint = p.textTertiary, modifier = Modifier.padding(8.dp).size(18.dp))
                                        } else {
                                            Checkbox(
                                                checked = d.key !in state.skippedKeys,
                                                onCheckedChange = { onToggleSkip(d.key) },
                                                colors = CheckboxDefaults.colors(checkedColor = Accent),
                                            )
                                        }
                                        Column(Modifier.weight(1f)) {
                                            Text(d.label, fontSize = 12.sp, color = p.textTertiary)
                                            if (d.locked) {
                                                Text(d.before, fontSize = 14.sp, color = p.text)
                                                Text("Kept your edit", fontSize = 12.sp, color = p.textTertiary)
                                            } else if (d.before.isNotEmpty()) {
                                                Text("${d.before} → ${d.after}", fontSize = 14.sp, color = p.text)
                                            } else {
                                                Text(d.after, fontSize = 14.sp, color = p.text)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                val exps = after.experiences.orEmpty()
                if (expWritten || expLocked || (isNew && exps.isNotEmpty())) {
                    item {
                        OtCard {
                            Column(Modifier.padding(12.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    if (expLocked) {
                                        Icon(Icons.Outlined.Lock, "Locked", tint = p.textTertiary, modifier = Modifier.padding(8.dp).size(18.dp))
                                    } else {
                                        Checkbox(
                                            checked = "experiences" !in state.skippedKeys,
                                            onCheckedChange = { onToggleSkip("experiences") },
                                            colors = CheckboxDefaults.colors(checkedColor = Accent),
                                        )
                                    }
                                    Column(Modifier.weight(1f).clickable { showExp = !showExp }) {
                                        val prevCount = previous?.experiences?.size ?: 0
                                        Text(
                                            if (isNew) "Experience (${exps.size})" else "Experience ($prevCount → ${exps.size})",
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 15.sp,
                                            color = p.text,
                                        )
                                        Text(
                                            if (expLocked) "Kept your edit" else "Also updates current company & job title",
                                            fontSize = 12.sp,
                                            color = p.textTertiary,
                                        )
                                    }
                                    Icon(
                                        if (showExp) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                        null,
                                        tint = p.textTertiary,
                                        modifier = Modifier.clickable { showExp = !showExp }.padding(4.dp),
                                    )
                                }
                                if (showExp) {
                                    for (e in exps) {
                                        Spacer(Modifier.height(6.dp))
                                        Column(Modifier.padding(start = 48.dp, end = 8.dp)) {
                                            Text(e.title.ifBlank { e.company }, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = p.text)
                                            if (e.company.isNotBlank() && e.title.isNotBlank()) Text(e.company, fontSize = 13.sp, color = p.textSecondary)
                                            val span = listOf(e.startDate, e.endDate).filter { it.isNotBlank() }.joinToString(" – ")
                                            if (span.isNotBlank()) Text(span, fontSize = 12.sp, color = p.textTertiary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                val edus = after.educations.orEmpty()
                if (eduWritten || eduLocked || (isNew && edus.isNotEmpty())) {
                    item {
                        OtCard {
                            Column(Modifier.padding(12.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    if (eduLocked) {
                                        Icon(Icons.Outlined.Lock, "Locked", tint = p.textTertiary, modifier = Modifier.padding(8.dp).size(18.dp))
                                    } else {
                                        Checkbox(
                                            checked = "educations" !in state.skippedKeys,
                                            onCheckedChange = { onToggleSkip("educations") },
                                            colors = CheckboxDefaults.colors(checkedColor = Accent),
                                        )
                                    }
                                    Column(Modifier.weight(1f).clickable { showEdu = !showEdu }) {
                                        val prevCount = previous?.educations?.size ?: 0
                                        Text(
                                            if (isNew) "Education (${edus.size})" else "Education ($prevCount → ${edus.size})",
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 15.sp,
                                            color = p.text,
                                        )
                                        if (eduLocked) Text("Kept your edit", fontSize = 12.sp, color = p.textTertiary)
                                    }
                                    Icon(
                                        if (showEdu) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                        null,
                                        tint = p.textTertiary,
                                        modifier = Modifier.clickable { showEdu = !showEdu }.padding(4.dp),
                                    )
                                }
                                if (showEdu) {
                                    for (e in edus) {
                                        Spacer(Modifier.height(6.dp))
                                        Column(Modifier.padding(start = 48.dp, end = 8.dp)) {
                                            Text(e.school, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = p.text)
                                            val deg = listOf(e.degree, e.fieldOfStudy).filter { it.isNotBlank() }.joinToString(", ")
                                            if (deg.isNotBlank()) Text(deg, fontSize = 13.sp, color = p.textSecondary)
                                            val span = listOf(e.startYear, e.endYear).filter { it.isNotBlank() }.joinToString(" – ")
                                            if (span.isNotBlank()) Text(span, fontSize = 12.sp, color = p.textTertiary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Column(
            Modifier.fillMaxWidth().background(p.card).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            if (!state.sharedText.isNullOrBlank()) {
                TextButton(
                    onClick = { onCancel(); onSaveAsTask(state.sharedText) },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text("Save as task instead", color = p.textSecondary)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                    Text("Cancel", color = p.text)
                }
                Button(
                    onClick = onConfirm,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        when {
                            state.olderServer -> "Save without preview"
                            isNew -> "Add contact"
                            else -> "Update contact"
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun FailedSurface(
    state: LinkedinImportState.Failed,
    onRetrySave: () -> Unit,
    onRetryRead: () -> Unit,
    onOpenBrowser: () -> Unit,
    onSaveAsTask: (String) -> Unit,
    onClose: () -> Unit,
) {
    val p = LocalExtra.current
    val headline = when (state.kind) {
        LinkedinErrorKind.RATE_LIMITED -> "LinkedIn rate limit reached"
        LinkedinErrorKind.NOT_FOUND -> "Profile not found"
        LinkedinErrorKind.CHECKPOINT -> "Security check required"
        LinkedinErrorKind.NO_WEBVIEW -> "WebView unavailable"
        else -> "Couldn't import from LinkedIn"
    }
    Column(Modifier.fillMaxSize().background(p.page)) {
        PageHeader("LinkedIn", onBack = onClose)
        Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
            OtCard {
                Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(headline, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = p.text, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    Text(state.message, fontSize = 14.sp, color = p.textSecondary, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(18.dp))
                    if (state.canRetrySave) {
                        Button(
                            onClick = onRetrySave,
                            colors = ButtonDefaults.buttonColors(containerColor = Accent),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Retry save") }
                        Spacer(Modifier.height(8.dp))
                    } else if (state.url != null && state.kind != LinkedinErrorKind.RATE_LIMITED && state.kind != LinkedinErrorKind.NOT_FOUND && state.kind != LinkedinErrorKind.INVALID_URL) {
                        Button(
                            onClick = onRetryRead,
                            colors = ButtonDefaults.buttonColors(containerColor = Accent),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Try again") }
                        Spacer(Modifier.height(8.dp))
                    }
                    if (state.url != null) {
                        OutlinedButton(onClick = onOpenBrowser, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                            Text("Open in LinkedIn", color = p.text)
                        }
                    }
                    if (!state.sharedText.isNullOrBlank()) {
                        Spacer(Modifier.height(4.dp))
                        TextButton(onClick = { onClose(); onSaveAsTask(state.sharedText) }) {
                            Text("Save as task instead", color = Accent)
                        }
                    }
                    TextButton(onClick = onClose) { Text("Close", color = PrioHigh) }
                }
            }
        }
    }
}
