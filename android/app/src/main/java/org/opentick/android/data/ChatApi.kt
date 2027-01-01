package org.opentick.android.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import java.io.Closeable

// API shapes of the chat with Hermes (/api/v2/agents/chat), see docs/hermes.md.
// Like Habits and People, the chat lives on the server only.

/** A conversation, without its messages. */
@Serializable
data class ApiAgentChat(
    val id: Long = 0,
    @SerialName("run_id") val runId: String = "",
    val title: String = "",
    /** The lasting conversation; the others are older ones. */
    val main: Boolean = false,
    /** Hermes wrote on its own and the user has not opened it since. */
    val unread: Boolean = false,
    val updated: String = "",
)

@Serializable
data class ApiAgentChatMessage(
    /** Its id in Hermes, which can change when Hermes compresses a long conversation. */
    val id: Long = 0,
    /** user or assistant */
    val role: String = "",
    val text: String = "",
)

@Serializable
data class ApiAgentChatWithMessages(
    val id: Long = 0,
    @SerialName("run_id") val runId: String = "",
    val title: String = "",
    /** Whether the last message is still being answered. */
    val running: Boolean = false,
    val messages: List<ApiAgentChatMessage>? = null,
)

/** One step of an answer, see ChatEvent in pkg/modules/hermes. */
@Serializable
data class ApiChatEvent(
    /** text, tool, approval, approval_settled, done, stopped or error */
    val type: String = "",
    val text: String? = null,
    val id: String? = null,
    val tool: String? = null,
    /** For tool: started, done or failed. */
    val state: String? = null,
    val arguments: JsonElement? = null,
    val detail: String? = null,
)

/**
 * Reads server-sent events, like the web's readEvents: comments and other
 * fields are skipped, and an event cut off before its empty line is dropped.
 */
class ChatEventStream(
    private val readLine: () -> String?,
    private val decode: (String) -> ApiChatEvent,
    private val onClose: () -> Unit = {},
) : Closeable {
    /** The next event, or null when the stream ended. Blocks. */
    fun next(): ApiChatEvent? {
        val data = mutableListOf<String>()
        while (true) {
            val line = readLine()?.removeSuffix("\r") ?: return null
            when {
                line.isEmpty() -> if (data.isNotEmpty()) return decode(data.joinToString("\n"))
                line.startsWith("data:") -> data += line.substring(5).removePrefix(" ")
            }
        }
    }

    override fun close() = onClose()
}
