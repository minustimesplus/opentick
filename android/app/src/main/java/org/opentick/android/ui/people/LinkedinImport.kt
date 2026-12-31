package org.opentick.android.ui.people

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.opentick.android.data.AccountMode
import org.opentick.android.data.Api
import org.opentick.android.data.ApiContact
import org.opentick.android.data.ApiException
import org.opentick.android.data.ApiLinkedinCsvResult
import org.opentick.android.data.ApiLinkedinMatch
import org.opentick.android.data.ApiLinkedinOutcome
import org.opentick.android.data.ApiLinkedinPreview
import org.opentick.android.data.Prefs
import org.opentick.android.linkedin.LinkedinErrorKind
import org.opentick.android.linkedin.LinkedinPayloads
import org.opentick.android.linkedin.LinkedinReadResult
import org.opentick.android.linkedin.LinkedinReader
import org.opentick.android.linkedin.LinkedinUrl
import org.opentick.android.ui.habits.HabitsStore
import java.io.File

/** Backend contract for LinkedIn import, extracted for unit testing. */
interface LinkedinBackend {
    fun lookup(url: String): ApiLinkedinMatch?
    fun preview(body: JsonObject): ApiLinkedinPreview
    fun save(body: JsonObject): ApiLinkedinOutcome
    fun queueCount(): Int?
    fun importCsv(csv: String): ApiLinkedinCsvResult
}

class ApiLinkedinBackend(private val api: Api) : LinkedinBackend {
    override fun lookup(url: String): ApiLinkedinMatch? = api.linkedinLookup(url)
    override fun preview(body: JsonObject): ApiLinkedinPreview = api.linkedinPreview(body)
    override fun save(body: JsonObject): ApiLinkedinOutcome = api.linkedinSave(body)
    override fun queueCount(): Int? = runCatching { api.linkedinQueue().total }.getOrNull()
    override fun importCsv(csv: String): ApiLinkedinCsvResult = api.importLinkedinCsv(csv)
}

enum class NeedsUserKind { LOGIN, CHECKPOINT }

/** One scalar field diff shown in the LinkedIn preview sheet. */
data class FieldDiff(
    val key: String,
    val label: String,
    val before: String,
    val after: String,
    val locked: Boolean,
)

/**
 * State machine driving LinkedIn sign-in, profile reading, preview/diff, and saving.
 * Kept separate from Compose so every transition can be tested on the JVM.
 */
sealed interface LinkedinImportState {
    data object Idle : LinkedinImportState
    data class Reading(val url: String, val storedUrl: String?, val sharedText: String?) : LinkedinImportState
    data class NeedsUser(
        val kind: NeedsUserKind,
        val url: String?,
        val storedUrl: String?,
        val sharedText: String?,
        val connectOnly: Boolean = false,
    ) : LinkedinImportState
    data class Preview(
        val url: String,
        val effectiveUrl: String,
        val create: Boolean,
        val rawPayload: JsonObject,
        val preview: ApiLinkedinPreview?,
        val olderServer: Boolean,
        val skippedKeys: Set<String> = emptySet(),
        val sharedText: String? = null,
    ) : LinkedinImportState
    data class Saving(val url: String) : LinkedinImportState
    data class Done(val outcome: ApiLinkedinOutcome, val name: String) : LinkedinImportState
    data class Failed(
        val kind: LinkedinErrorKind,
        val message: String,
        val url: String?,
        val storedUrl: String? = null,
        val sharedText: String? = null,
        val canRetrySave: Boolean = false,
    ) : LinkedinImportState
}

/**
 * Coordinates reading LinkedIn profiles, persisting an unsaved payload across
 * network errors, and syncing saved changes back into [PeopleStore].
 */
class LinkedinImportStore(
    private val reader: LinkedinReader,
    private val backend: LinkedinBackend,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val pendingFile: File?,
    private val isOnline: () -> Boolean = { true },
    private val onContactSaved: (contactId: Long, photoSaved: Boolean) -> Unit = { _, _ -> },
    private val onCsvImported: () -> Unit = {},
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _state = MutableStateFlow<LinkedinImportState>(LinkedinImportState.Idle)
    val state: StateFlow<LinkedinImportState> = _state

    private val _connected = MutableStateFlow(reader.isConnected())
    val connected: StateFlow<Boolean> = _connected

    private var resumedAfterChallenge = false
    private var pendingSaveBody: JsonObject? = null
    private var pendingSaveUrl: String? = null

    fun refreshConnection(): Boolean {
        val ok = reader.isConnected()
        _connected.value = ok
        return ok
    }

    /** Opens interactive LinkedIn sign-in from People Settings. */
    fun startConnect() {
        resumedAfterChallenge = false
        _state.value = LinkedinImportState.NeedsUser(
            kind = NeedsUserKind.LOGIN,
            url = null,
            storedUrl = null,
            sharedText = null,
            connectOnly = true,
        )
    }

    fun disconnect() {
        reader.disconnect()
        _connected.value = false
        clearPendingPayload()
        prefs.pendingLinkedinUrl = null
        _state.value = LinkedinImportState.Idle
    }

    /** Starts reading and previewing a LinkedIn profile URL. */
    fun startImport(rawUrl: String, storedUrl: String? = null, sharedText: String? = null) {
        if (prefs.mode.value != AccountMode.SERVER) {
            _state.value = LinkedinImportState.Failed(
                kind = LinkedinErrorKind.ERROR,
                message = "People requires an OpenTick server account.",
                url = rawUrl,
                storedUrl = storedUrl,
                sharedText = sharedText,
            )
            return
        }
        val canonical = LinkedinUrl.canonicalProfileUrl(rawUrl)
        if (canonical == null) {
            _state.value = LinkedinImportState.Failed(
                kind = LinkedinErrorKind.INVALID_URL,
                message = "Not a LinkedIn profile URL (linkedin.com/in/…).",
                url = rawUrl,
                storedUrl = storedUrl,
                sharedText = sharedText,
            )
            return
        }
        if (!isOnline()) {
            _state.value = LinkedinImportState.Failed(
                kind = LinkedinErrorKind.ERROR,
                message = "No internet connection. Connect and try again.",
                url = canonical,
                storedUrl = storedUrl,
                sharedText = sharedText,
            )
            return
        }
        resumedAfterChallenge = false
        prefs.pendingLinkedinUrl = canonical
        runRead(canonical, storedUrl, sharedText)
    }

    /** Called when the user finishes logging in or solving a checkpoint in the WebView. */
    fun onInteractiveCompleted() {
        _connected.value = reader.isConnected()
        val cur = _state.value as? LinkedinImportState.NeedsUser ?: return
        if (cur.connectOnly || cur.url == null) {
            _state.value = LinkedinImportState.Idle
            return
        }
        resumedAfterChallenge = true
        runRead(cur.url, cur.storedUrl, cur.sharedText)
    }

    private fun runRead(url: String, storedUrl: String?, sharedText: String?) {
        _state.value = LinkedinImportState.Reading(url, storedUrl, sharedText)
        scope.launch {
            val result = reader.read(url)
            _connected.value = reader.isConnected()
            when (result) {
                is LinkedinReadResult.Failure -> handleReadFailure(result, url, storedUrl, sharedText)
                is LinkedinReadResult.Success -> buildPreview(result, url, storedUrl, sharedText)
            }
        }
    }

    private fun handleReadFailure(
        failure: LinkedinReadResult.Failure,
        url: String,
        storedUrl: String?,
        sharedText: String?,
    ) {
        val interactiveKind = when (failure.kind) {
            LinkedinErrorKind.LOGGED_OUT -> NeedsUserKind.LOGIN
            LinkedinErrorKind.CHECKPOINT -> NeedsUserKind.CHECKPOINT
            else -> null
        }
        // Avoid looping if LinkedIn immediately challenges again right after resuming.
        if (interactiveKind != null && !resumedAfterChallenge) {
            _state.value = LinkedinImportState.NeedsUser(interactiveKind, url, storedUrl, sharedText)
            return
        }
        prefs.pendingLinkedinUrl = null
        _state.value = LinkedinImportState.Failed(
            kind = failure.kind,
            message = failure.message,
            url = url,
            storedUrl = storedUrl,
            sharedText = sharedText,
        )
    }

    private suspend fun buildPreview(
        read: LinkedinReadResult.Success,
        requestedUrl: String,
        storedUrl: String?,
        sharedText: String?,
    ) {
        try {
            val match = withContext(ioDispatcher) {
                if (storedUrl != null) null else backend.lookup(read.canonicalUrl)
            }
            val effectiveUrl = storedUrl ?: match?.linkedinUrl?.takeIf { it.isNotBlank() } ?: read.canonicalUrl
            val create = storedUrl == null && match == null
            val prepared = LinkedinPayloads.prepareForApi(read.body, effectiveUrl, create)
            try {
                val preview = withContext(ioDispatcher) { backend.preview(prepared) }
                _state.value = LinkedinImportState.Preview(
                    url = requestedUrl,
                    effectiveUrl = effectiveUrl,
                    create = create,
                    rawPayload = prepared,
                    preview = preview,
                    olderServer = false,
                    sharedText = sharedText,
                )
            } catch (e: ApiException) {
                if (e.status == 404 || e.status == 405) {
                    // Older server without /preview route: offer saving directly.
                    _state.value = LinkedinImportState.Preview(
                        url = requestedUrl,
                        effectiveUrl = effectiveUrl,
                        create = create,
                        rawPayload = prepared,
                        preview = null,
                        olderServer = true,
                        sharedText = sharedText,
                    )
                } else {
                    throw e
                }
            }
        } catch (e: Exception) {
            // Keep the already-read payload so Retry Save doesn't re-read LinkedIn.
            val fallbackUrl = storedUrl ?: read.canonicalUrl
            val prepared = LinkedinPayloads.prepareForApi(read.body, fallbackUrl, storedUrl == null)
            savePendingPayload(fallbackUrl, prepared)
            _state.value = LinkedinImportState.Failed(
                kind = LinkedinErrorKind.ERROR,
                message = HabitsStore.errorText(e),
                url = requestedUrl,
                storedUrl = storedUrl,
                sharedText = sharedText,
                canRetrySave = true,
            )
        }
    }

    fun toggleSkipField(key: String) {
        val cur = _state.value as? LinkedinImportState.Preview ?: return
        val next = if (key in cur.skippedKeys) cur.skippedKeys - key else cur.skippedKeys + key
        _state.value = cur.copy(skippedKeys = next)
    }

    /** Saves the previewed profile (minus any unchecked fields) to OpenTick. */
    fun confirmSave() {
        val cur = _state.value as? LinkedinImportState.Preview ?: return
        val body = LinkedinPayloads.dropSkippedFields(cur.rawPayload, cur.skippedKeys)
        val displayName = cur.preview?.contact?.name?.takeIf { it.isNotBlank() }
            ?: LinkedinUrl.nameFromUrl(cur.effectiveUrl)
        savePayload(cur.url, body, displayName, cur.sharedText)
    }

    /** Retries saving a cached payload without reading LinkedIn again. */
    fun retrySave() {
        val body = pendingSaveBody ?: loadPendingPayload()?.second ?: return
        val url = pendingSaveUrl ?: loadPendingPayload()?.first ?: return
        val cur = _state.value as? LinkedinImportState.Failed
        savePayload(url, body, LinkedinUrl.nameFromUrl(url), cur?.sharedText)
    }

    private fun savePayload(url: String, body: JsonObject, fallbackName: String, sharedText: String?) {
        savePendingPayload(url, body)
        _state.value = LinkedinImportState.Saving(url)
        scope.launch {
            try {
                val outcome = withContext(ioDispatcher) { backend.save(body) }
                clearPendingPayload()
                prefs.pendingLinkedinUrl = null
                onContactSaved(outcome.contactId, outcome.photoSaved)
                _state.value = LinkedinImportState.Done(outcome, fallbackName)
            } catch (e: Exception) {
                _state.value = LinkedinImportState.Failed(
                    kind = LinkedinErrorKind.ERROR,
                    message = HabitsStore.errorText(e),
                    url = url,
                    sharedText = sharedText,
                    canRetrySave = true,
                )
            }
        }
    }

    fun dismiss() {
        prefs.pendingLinkedinUrl = null
        clearPendingPayload()
        _state.value = LinkedinImportState.Idle
    }

    suspend fun importCsv(csv: String): Pair<ApiLinkedinCsvResult, Int?> = withContext(ioDispatcher) {
        val res = backend.importCsv(csv)
        val queue = backend.queueCount()
        withContext(Dispatchers.Main) { onCsvImported() }
        res to queue
    }

    private fun savePendingPayload(url: String, body: JsonObject) {
        pendingSaveUrl = url
        pendingSaveBody = body
        pendingFile?.let { file ->
            runCatching { file.writeText("$url\n${body}") }
        }
    }

    private fun loadPendingPayload(): Pair<String, JsonObject>? {
        val file = pendingFile ?: return null
        if (!file.exists()) return null
        return runCatching {
            val lines = file.readText().split('\n', limit = 2)
            if (lines.size < 2) null else lines[0] to (Json.parseToJsonElement(lines[1]) as JsonObject)
        }.getOrNull()
    }

    private fun clearPendingPayload() {
        pendingSaveUrl = null
        pendingSaveBody = null
        pendingFile?.let { runCatching { if (it.exists()) it.delete() } }
    }

    companion object {
        private val SCALAR_PREVIEW_FIELDS = listOf(
            "full_name" to "Name",
            "headline" to "Headline",
            "location" to "Location",
            "about" to "About",
        )

        /** Computes field-by-field scalar diffs between previous and merged contacts. */
        fun scalarDiffs(previous: ApiContact?, after: ApiContact): List<FieldDiff> {
            val locked = previous?.lockedFields.orEmpty().toSet()
            return SCALAR_PREVIEW_FIELDS.mapNotNull { (key, label) ->
                val beforeVal = previous?.field(key).orEmpty().trim()
                val afterVal = after.field(key).trim()
                val isLocked = key in locked
                when {
                    previous == null && afterVal.isNotEmpty() -> FieldDiff(key, label, "", afterVal, false)
                    isLocked && beforeVal.isNotEmpty() -> FieldDiff(key, label, beforeVal, beforeVal, true)
                    afterVal != beforeVal && afterVal.isNotEmpty() -> FieldDiff(key, label, beforeVal, afterVal, false)
                    else -> null
                }
            }
        }
    }
}
