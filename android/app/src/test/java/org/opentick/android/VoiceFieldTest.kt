package org.opentick.android

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.opentick.android.ui.components.VoiceField

class VoiceFieldTest {
    @Test
    fun insertsAtSelectionAndPreservesNotes() {
        var result = ""
        val field = VoiceField("one old three") { result = it }
        field.update(TextFieldValue("one old three", TextRange(4, 7)))
        field.insert("two")
        assertEquals("one two three", result)
        assertEquals(TextRange(7), field.value.selection)
        field.insert("more")
        assertEquals("one two more three", result)
    }
}
