package org.opentick.android.ui.components

import android.Manifest
import android.content.Context
import android.media.MediaRecorder
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.opentick.android.OpenTickApp
import org.opentick.android.R
import org.opentick.android.data.AccountMode
import org.opentick.android.data.ApiException
import java.io.File
import java.io.RandomAccessFile

// Preserve selection and IME composition while the parent owns the string.
internal class VoiceField(text: String, private val changed: (String) -> Unit) {
    var value by mutableStateOf(TextFieldValue(text, TextRange(text.length)))
        private set

    fun update(next: TextFieldValue) {
        val edited = next.text != value.text
        value = next
        if (edited) changed(next.text)
    }

    fun insert(words: String) {
        val before = value.text.take(value.selection.min)
        val after = value.text.drop(value.selection.max)
        val left = if (before.lastOrNull()?.isWhitespace() == false) " " else ""
        val right = if (after.firstOrNull()?.isWhitespace() == false) " " else ""
        val prefix = before + left + words + right
        update(TextFieldValue(prefix + after, TextRange(prefix.length)))
    }
}

@Composable
internal fun rememberVoiceField(text: String, changed: (String) -> Unit): VoiceField {
    val latest by rememberUpdatedState(changed)
    val field = remember { VoiceField(text) { latest(it) } }
    SideEffect {
        if (text != field.value.text) field.update(TextFieldValue(text, TextRange(text.length)))
    }
    return field
}

@Suppress("DEPRECATION")
private class Clip(context: Context) {
    // Unlink while open so even a process crash leaves no recording on disk.
    private val file = File.createTempFile("voice", ".m4a", context.cacheDir)
    private val handle = RandomAccessFile(file, "rw")
    private val recorder = MediaRecorder()

    fun start() {
        check(file.delete())
        recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
        recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        recorder.setAudioEncodingBitRate(64000)
        recorder.setAudioSamplingRate(44100)
        recorder.setOutputFile(handle.fd)
        recorder.prepare()
        recorder.start()
    }

    fun level() = (recorder.maxAmplitude / 12000f).coerceIn(0.06f, 1f)

    fun finish(): ByteArray {
        recorder.stop()
        handle.seek(0)
        return ByteArray(handle.length().toInt()).also { handle.readFully(it) }
    }

    fun close() {
        recorder.release()
        handle.close()
    }
}

/**
 * Dictates into [field]. Only the focused field shows its microphone, but the
 * button stays composed so losing focus can't drop a recording. The chat and
 * the task fields are turned on and off separately in Settings.
 */
@Composable
internal fun VoiceButton(field: VoiceField, focused: Boolean, inChat: Boolean = false, onDone: () -> Unit = {}) {
    val context = LocalContext.current
    val app = context.applicationContext as OpenTickApp
    if (app.prefs.mode.collectAsState().value != AccountMode.SERVER) return
    if (!(if (inChat) app.prefs.voiceAi else app.prefs.voiceTasks).collectAsState().value) return
    val done by rememberUpdatedState(onDone)
    var clip by remember { mutableStateOf<Clip?>(null) }
    var ready by remember { mutableStateOf<ByteArray?>(null) }
    var audio by remember { mutableStateOf<ByteArray?>(null) }
    var seconds by remember { mutableIntStateOf(0) }
    var levels by remember { mutableStateOf(List(32) { 0.06f }) }
    fun discard() {
        clip?.close()
        clip = null
    }
    fun micError() {
        discard()
        Toast.makeText(context, R.string.voice_mic, Toast.LENGTH_LONG).show()
    }
    fun stopRecording() {
        try {
            ready = clip?.finish()
            discard()
        } catch (_: Exception) {
            micError()
        }
    }
    LifecycleStartEffect(Unit) { onStopOrDispose { discard() } }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (!allowed) micError() else try {
            seconds = 0
            levels = List(32) { 0.06f }
            clip = Clip(context)
            clip?.start()
        } catch (_: Exception) {
            micError()
        }
    }
    // The empty space keeps the text from moving when the focus does.
    if (!focused) Spacer(Modifier.size(48.dp)) else IconButton(onClick = { permission.launch(Manifest.permission.RECORD_AUDIO) }) {
        Icon(Icons.Outlined.Mic, stringResource(R.string.dictate), modifier = Modifier.size(20.dp))
    }
    LaunchedEffect(clip) {
        val recording = clip ?: return@LaunchedEffect
        val start = SystemClock.elapsedRealtime()
        while (clip === recording) {
            seconds = ((SystemClock.elapsedRealtime() - start) / 1000).toInt()
            if (seconds >= 300) {
                stopRecording()
                break
            }
            levels = levels.drop(1) + (runCatching { recording.level() }.getOrNull() ?: return@LaunchedEffect micError())
            delay(80)
        }
    }
    LaunchedEffect(audio) {
        val bytes = audio ?: return@LaunchedEffect
        try {
            val text = withContext(Dispatchers.IO) { app.api.transcribe(bytes) }
            field.insert(text)
            done()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = (e as? ApiException)?.message ?: context.getString(R.string.voice_error)
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        } finally {
            audio = null
        }
    }
    if (clip == null && ready == null && audio == null) return
    fun cancel() {
        discard()
        ready = null
        audio = null
    }
    AlertDialog(
        onDismissRequest = ::cancel,
        title = { Text(stringResource(if (audio == null) R.string.dictate else R.string.voice_wait)) },
        text = {
            if (audio != null) LinearProgressIndicator(Modifier.fillMaxWidth()) else Column {
                val color = MaterialTheme.colorScheme.primary
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Canvas(Modifier.weight(1f).height(36.dp)) {
                        levels.forEachIndexed { index, level ->
                            val x = size.width * (index + 0.5f) / levels.size
                            val h = level * center.y
                            drawLine(color, Offset(x, center.y - h), Offset(x, center.y + h), 3.dp.toPx())
                        }
                    }
                    Text(" %d:%02d".format(seconds / 60, seconds % 60))
                }
                Text(stringResource(R.string.voice_info))
            }
        },
        confirmButton = {
            if (audio == null) IconButton(onClick = {
                if (clip != null) stopRecording()
                audio = ready
                ready = null
            }) {
                Icon(Icons.Outlined.Check, stringResource(R.string.voice_finish))
            }
        },
        dismissButton = { TextButton(onClick = ::cancel) { Text(stringResource(android.R.string.cancel)) } },
    )
}
