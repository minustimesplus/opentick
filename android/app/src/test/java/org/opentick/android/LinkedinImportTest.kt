package org.opentick.android

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.opentick.android.data.AccountMode
import org.opentick.android.data.ApiContact
import org.opentick.android.data.ApiException
import org.opentick.android.data.ApiLinkedinCsvResult
import org.opentick.android.data.ApiLinkedinMatch
import org.opentick.android.data.ApiLinkedinOutcome
import org.opentick.android.data.ApiLinkedinPreview
import org.opentick.android.data.Prefs
import org.opentick.android.linkedin.ConnectionsFile
import org.opentick.android.linkedin.LinkedinErrorKind
import org.opentick.android.linkedin.LinkedinPayloads
import org.opentick.android.linkedin.LinkedinReadResult
import org.opentick.android.linkedin.LinkedinReader
import org.opentick.android.linkedin.LinkedinUrl
import org.opentick.android.ui.people.LinkedinBackend
import org.opentick.android.ui.people.LinkedinImportState
import org.opentick.android.ui.people.LinkedinImportStore
import org.opentick.android.ui.people.NeedsUserKind
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class LinkedinImportTest {

    @Test
    fun urlParsingHandlesTrackingLocaleAndLookalikes() {
        assertEquals(
            "https://www.linkedin.com/in/jane-doe",
            LinkedinUrl.canonicalProfileUrl("https://de.linkedin.com/in/jane-doe/de?trk=public_profile"),
        )
        assertEquals(
            "https://www.linkedin.com/in/jane-doe",
            LinkedinUrl.canonicalProfileUrl("https://www.linkedin.com/in/jane-doe/details/experience/"),
        )
        assertEquals(
            "https://www.linkedin.com/in/jürgen-müller",
            LinkedinUrl.canonicalProfileUrl("https://www.linkedin.com/in/j%C3%BCrgen-m%C3%BCller/"),
        )
        assertEquals(2, LinkedinUrl.lookupCandidates("https://www.linkedin.com/in/j%C3%BCrgen-m%C3%BCller/").size)
        assertNull(LinkedinUrl.canonicalProfileUrl("https://evil-linkedin.com/in/jane-doe"))
        assertNull(LinkedinUrl.canonicalProfileUrl("https://linkedin.com.evil.com/in/jane-doe"))
        assertNull(LinkedinUrl.canonicalProfileUrl("https://www.linkedin.com/company/acme"))
        assertNull(LinkedinUrl.canonicalProfileUrl("https://lnkd.in/abc123"))
    }

    @Test
    fun sharedTextRoutingRespectsLengthAndCount() {
        assertEquals(
            "https://www.linkedin.com/in/ada-lovelace",
            LinkedinUrl.extractSharedProfileUrl("Check out Ada Lovelace's profile on LinkedIn https://www.linkedin.com/in/ada-lovelace?utm_source=share"),
        )
        val longEmail = "Hello team, " + "x".repeat(250) + " https://www.linkedin.com/in/ada-lovelace"
        assertNull(LinkedinUrl.extractSharedProfileUrl(longEmail))
        assertNull(
            LinkedinUrl.extractSharedProfileUrl(
                "https://www.linkedin.com/in/ada and https://www.linkedin.com/in/grace",
            ),
        )
    }

    @Test
    fun nameFromUrlAndBlockReasons() {
        assertEquals("Jane Doe", LinkedinUrl.nameFromUrl("https://www.linkedin.com/in/jane-doe-9a8b7c6d/"))
        assertEquals("logged_out", LinkedinUrl.blockReason("https://www.linkedin.com/login?fromSignIn=true"))
        assertEquals("checkpoint", LinkedinUrl.blockReason("https://www.linkedin.com/checkpoint/challenge/123"))
        assertNull(LinkedinUrl.blockReason("https://www.linkedin.com/feed/"))
    }

    @Test
    fun payloadDropSkippedFields() {
        val body = buildJsonObject {
            put("linkedin_url", "https://www.linkedin.com/in/ada")
            put("profile", buildJsonObject {
                put("first_name", "Ada")
                put("last_name", "Lovelace")
                put("full_name", "Ada Lovelace")
                put("headline", "Countess")
            })
            put("experiences", JsonArray(listOf(JsonPrimitive("x"))))
            put("educations", JsonArray(listOf(JsonPrimitive("y"))))
        }
        val filtered = LinkedinPayloads.dropSkippedFields(body, setOf("full_name", "experiences"))
        assertFalse("experiences" in filtered)
        assertTrue("educations" in filtered)
        val prof = filtered["profile"] as JsonObject
        assertFalse("full_name" in prof)
        assertFalse("first_name" in prof)
        assertTrue("headline" in prof)
        assertEquals("Ada Lovelace", LinkedinPayloads.cleanPageTitle("(3) Ada Lovelace | Experience | LinkedIn"))
    }

    @Test
    fun connectionsFileHandlesCsvZipMissingAndOversized() {
        val csv = """
            Notes:
            When exporting your connection data, you may notice...

            First Name,Last Name,URL,Email Address,Company,Position,Connected On
            Ada,Lovelace,https://www.linkedin.com/in/ada,,Analytical Engines,Analyst,01 Jan 2024
            Grace,Hopper,https://www.linkedin.com/in/grace,,US Navy,Rear Admiral,02 Jan 2024
        """.trimIndent()
        val parsed = ConnectionsFile.read(ByteArrayInputStream(csv.toByteArray(StandardCharsets.UTF_8)), "Connections.csv")
        assertEquals(2, parsed.approxRows)

        val zipBytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { z ->
                z.putNextEntry(ZipEntry("export/Connections.csv"))
                z.write(csv.toByteArray(StandardCharsets.UTF_8))
                z.closeEntry()
            }
        }.toByteArray()
        val fromZip = ConnectionsFile.read(ByteArrayInputStream(zipBytes), "Basic_LinkedInDataExport.zip")
        assertEquals(2, fromZip.approxRows)

        val emptyZip = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { z ->
                z.putNextEntry(ZipEntry("Profile.csv"))
                z.write("a,b".toByteArray())
                z.closeEntry()
            }
        }.toByteArray()
        assertTrue(runCatching { ConnectionsFile.read(ByteArrayInputStream(emptyZip), "export.zip") }.isFailure)
        assertTrue(runCatching { ConnectionsFile.read(ByteArrayInputStream(csv.toByteArray()), "Connections.csv", maxBytes = 16) }.isFailure)
    }

    private class FakeReader(private val results: ArrayDeque<LinkedinReadResult>) : LinkedinReader {
        var reads = 0
        var connected = true
        override fun isConnected(): Boolean = connected
        override suspend fun read(url: String): LinkedinReadResult {
            reads++
            return results.removeFirst()
        }
        override fun disconnect() { connected = false }
    }

    private class FakeBackend : LinkedinBackend {
        var match: ApiLinkedinMatch? = null
        var previewError: Exception? = null
        var saveError: Exception? = null
        var saves = 0
        override fun lookup(url: String): ApiLinkedinMatch? = match
        override fun preview(body: JsonObject): ApiLinkedinPreview {
            previewError?.let { throw it }
            return ApiLinkedinPreview(
                previous = null,
                contact = ApiContact(id = 7, name = "Ada Lovelace", fullName = "Ada Lovelace"),
                outcome = ApiLinkedinOutcome(contactId = 7, created = true, status = "ok"),
            )
        }
        override fun save(body: JsonObject): ApiLinkedinOutcome {
            saves++
            saveError?.let { throw it }
            return ApiLinkedinOutcome(contactId = 7, created = true, status = "ok")
        }
        override fun queueCount(): Int = 3
        override fun importCsv(csv: String): ApiLinkedinCsvResult = ApiLinkedinCsvResult(created = 2, updated = 1, skipped = 0)
    }

    private fun serverPrefs(): Prefs = Prefs(RuntimeEnvironment.getApplication()).apply {
        clearAccount()
        setMode(AccountMode.SERVER)
    }

    @Test
    fun stateMachineLoginResumeAndSave() = runTest {
        val sampleBody = buildJsonObject { put("linkedin_url", "https://www.linkedin.com/in/ada") }
        val reader = FakeReader(ArrayDeque(listOf(
            LinkedinReadResult.Failure(LinkedinErrorKind.LOGGED_OUT, "Not signed in"),
            LinkedinReadResult.Success(sampleBody, "https://www.linkedin.com/in/ada"),
        )))
        val backend = FakeBackend()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val store = LinkedinImportStore(reader, backend, serverPrefs(), TestScope(dispatcher), null, ioDispatcher = dispatcher)

        store.startImport("https://www.linkedin.com/in/ada")
        val needs = store.state.value as LinkedinImportState.NeedsUser
        assertEquals(NeedsUserKind.LOGIN, needs.kind)

        store.onInteractiveCompleted()
        assertTrue(store.state.value is LinkedinImportState.Preview)

        store.confirmSave()
        assertTrue(store.state.value is LinkedinImportState.Done)
        assertEquals(1, backend.saves)
    }

    @Test
    fun stateMachineRepeatedCheckpointDoesNotLoop() = runTest {
        val reader = FakeReader(ArrayDeque(listOf(
            LinkedinReadResult.Failure(LinkedinErrorKind.CHECKPOINT, "Check"),
            LinkedinReadResult.Failure(LinkedinErrorKind.CHECKPOINT, "Check again"),
        )))
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val store = LinkedinImportStore(reader, FakeBackend(), serverPrefs(), TestScope(dispatcher), null, ioDispatcher = dispatcher)

        store.startImport("https://www.linkedin.com/in/ada")
        assertTrue(store.state.value is LinkedinImportState.NeedsUser)
        store.onInteractiveCompleted()
        val failed = store.state.value as LinkedinImportState.Failed
        assertEquals(LinkedinErrorKind.CHECKPOINT, failed.kind)
    }

    @Test
    fun stateMachineOlderServerAndRetrySaveWithoutRereadingLinkedin() = runTest {
        val sampleBody = buildJsonObject { put("linkedin_url", "https://www.linkedin.com/in/ada") }
        val reader = FakeReader(ArrayDeque(listOf(
            LinkedinReadResult.Success(sampleBody, "https://www.linkedin.com/in/ada"),
        )))
        val backend = FakeBackend().apply {
            previewError = ApiException(404, "Not found")
            saveError = IOException("offline")
        }
        val pendingFile = File(RuntimeEnvironment.getApplication().cacheDir, "test-linkedin-pending.json").apply { delete() }
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val store = LinkedinImportStore(reader, backend, serverPrefs(), TestScope(dispatcher), pendingFile, ioDispatcher = dispatcher)

        store.startImport("https://www.linkedin.com/in/ada")
        val preview = store.state.value as LinkedinImportState.Preview
        assertTrue(preview.olderServer)

        store.confirmSave()
        val failed = store.state.value as LinkedinImportState.Failed
        assertTrue(failed.canRetrySave)
        assertTrue(pendingFile.exists())

        backend.saveError = null
        store.retrySave()
        assertTrue(store.state.value is LinkedinImportState.Done)
        assertEquals(1, reader.reads) // Never re-read LinkedIn on save retry.
        assertFalse(pendingFile.exists())
    }
}
