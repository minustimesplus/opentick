package org.opentick.android.ai

import java.io.IOException
import java.io.InterruptedIOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

enum class GeminiError(val text: String) {
    NO_KEY("Add a Gemini key in Settings first."),
    BAD_KEY("Google did not accept this key. {message}"),
    QUOTA("Your Gemini quota is used up for now. {message}"),
    BLOCKED("Gemini did not answer this. Try other words."),
    NETWORK("Could not reach Google. Check your connection."),
    TIMEOUT("Gemini took too long to answer. Try again."),
    FAILED("Gemini could not answer: {message}"),
}

class GeminiException(val error: GeminiError, detail: String = "") : Exception(error.text.replace("{message}", detail).trim())

data class GeminiModel(val id: String, val name: String)

/**
 * Talks to the Gemini API for "Plan my day" and the chat, as web-desktop/gemini.js
 * does for the desktop app. The user's own key only goes to Google, never to the OpenTick server.
 */
class GeminiClient(
    private val key: () -> String,
    private val model: () -> String,
    private val base: String = "https://generativelanguage.googleapis.com/v1beta/",
) : GeminiAsk {
    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()

    /** The models that can answer; Google only lists them for a valid key. */
    suspend fun models(key: String = key()): List<GeminiModel> {
        if (key.isBlank()) throw GeminiException(GeminiError.NO_KEY)
        if (key.any { it !in '\u0021'..'\u007e' }) throw GeminiException(GeminiError.BAD_KEY)
        val out = mutableListOf<GeminiModel>()
        var page = ""
        do {
            val data = request("models?pageSize=1000" + if (page.isEmpty()) "" else "&pageToken=" + URLEncoder.encode(page, "UTF-8"), key, null)
            for (e in (data["models"] as? JsonArray).orEmpty()) {
                val m = e as? JsonObject ?: continue
                val id = m.string("name").removePrefix("models/")
                val methods = (m["supportedGenerationMethods"] as? JsonArray).orEmpty().map { (it as? JsonPrimitive)?.contentOrNull }
                if (MODEL.matches(id) && "generateContent" in methods) out += GeminiModel(id, m.string("displayName").ifEmpty { id })
            }
            page = data.string("nextPageToken")
        } while (page.isNotEmpty())
        return out
    }

    /** Asks for one JSON answer that follows [schema]. */
    override suspend fun ask(system: String, messages: List<GeminiMessage>, schema: JsonObject): JsonElement {
        val key = key()
        if (key.isBlank()) throw GeminiException(GeminiError.NO_KEY)
        val model = model()
        if (!MODEL.matches(model)) throw GeminiException(GeminiError.FAILED, "Unknown model")
        val body = buildJsonObject {
            put("store", false)
            putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", system) } } }
            putJsonArray("contents") {
                for (m in messages) addJsonObject {
                    put("role", if (m.fromUser) "user" else "model")
                    putJsonArray("parts") { addJsonObject { put("text", m.text) } }
                }
            }
            putJsonObject("generationConfig") {
                put("responseMimeType", "application/json")
                put("responseJsonSchema", schema)
            }
        }
        val data = request("models/$model:generateContent", key, body)
        val candidate = (data["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject
        val finish = candidate?.string("finishReason").orEmpty()
        val text = ((candidate?.get("content") as? JsonObject)?.get("parts") as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .filter { (it["thought"] as? JsonPrimitive)?.booleanOrNull != true }
            .joinToString("") { it.string("text") }
        if (finish == "STOP" && text.isNotEmpty()) {
            return runCatching { json.parseToJsonElement(text) }.getOrElse { throw GeminiException(GeminiError.FAILED, "the answer was not readable") }
        }
        val blocked = (data["promptFeedback"] as? JsonObject)?.string("blockReason").orEmpty().isNotEmpty()
        if (blocked || finish != "MAX_TOKENS") throw GeminiException(GeminiError.BLOCKED)
        throw GeminiException(GeminiError.FAILED, "The answer was cut off")
    }

    private suspend fun request(path: String, key: String, body: JsonObject?): JsonObject = runInterruptible(Dispatchers.IO) {
        val req = Request.Builder().url(base + path).header("x-goog-api-key", key)
            .apply { if (body != null) post(body.toString().toRequestBody("application/json".toMediaType())) }
            .build()
        val (code, text) = try {
            http.newCall(req).execute().use { it.code to it.body?.string().orEmpty() }
        } catch (_: InterruptedIOException) {
            throw GeminiException(GeminiError.TIMEOUT)
        } catch (_: IOException) {
            throw GeminiException(GeminiError.NETWORK)
        }
        val data = runCatching { json.parseToJsonElement(text) as JsonObject }.getOrNull()
        if (code in 200..299 && data != null) return@runInterruptible data
        val error = data?.get("error") as? JsonObject
        val message = error?.string("message").orEmpty().ifEmpty { "HTTP $code" }
        val reasons = (error?.get("details") as? JsonArray).orEmpty().map { (it as? JsonObject)?.string("reason") }
        throw GeminiException(
            when {
                "API_KEY_INVALID" in reasons || code == 401 || code == 403 -> GeminiError.BAD_KEY
                code == 429 -> GeminiError.QUOTA
                else -> GeminiError.FAILED
            },
            message,
        )
    }

    private fun JsonObject.string(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private companion object {
        val MODEL = Regex("""^[a-z0-9][a-z0-9.-]*$""")
    }
}
