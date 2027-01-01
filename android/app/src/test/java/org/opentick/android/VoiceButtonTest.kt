package org.opentick.android

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.requestFocus
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.opentick.android.data.AccountMode
import org.opentick.android.ui.components.QuickAddSheet
import org.opentick.android.ui.components.VoiceButton
import org.opentick.android.ui.components.rememberVoiceField
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h800dp")
class VoiceButtonTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun signIn() {
        val app = RuntimeEnvironment.getApplication() as OpenTickApp
        app.prefs.setMode(AccountMode.SERVER)
    }

    @Test
    fun onlyTheFocusedFieldShowsItsMicrophone() {
        compose.setContent {
            QuickAddSheet(emptyList(), emptyList(), null, null, null, onAdd = {}, onDismiss = {})
        }
        val fields = compose.onAllNodes(hasSetTextAction())
        // Looked up each time: a collection keeps to the nodes it first found.
        fun mic() = compose.onAllNodesWithContentDescription("Dictate").fetchSemanticsNodes().single().boundsInRoot

        fields[0].assertIsFocused()
        val title = mic()

        fields[1].requestFocus()
        fields[1].assertIsFocused()
        assertTrue(mic().top >= title.bottom)
    }

    @Test
    fun taskAndChatMicrophonesTurnOffSeparately() {
        val prefs = (RuntimeEnvironment.getApplication() as OpenTickApp).prefs
        compose.setContent {
            Column {
                VoiceButton(rememberVoiceField("") {}, focused = true)
                VoiceButton(rememberVoiceField("") {}, focused = true, inChat = true)
            }
        }
        fun mics(count: Int) = compose.onAllNodesWithContentDescription("Dictate").assertCountEquals(count)

        mics(2)
        compose.runOnIdle { prefs.setVoiceTasks(false) }
        mics(1)
        compose.runOnIdle { prefs.setVoiceAi(false) }
        mics(0)
        compose.runOnIdle { prefs.setVoiceTasks(true) }
        mics(1)
        compose.runOnIdle { prefs.setVoiceAi(true) }
        mics(2)
    }
}
