package org.opentick.android.linkedin

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

enum class LinkedinErrorKind {
    INVALID_URL,
    LOGGED_OUT,
    CHECKPOINT,
    RATE_LIMITED,
    NOT_FOUND,
    UNREADABLE,
    NO_WEBVIEW,
    ERROR,
}

sealed interface LinkedinReadResult {
    data class Success(val body: JsonObject, val canonicalUrl: String) : LinkedinReadResult
    data class Failure(val kind: LinkedinErrorKind, val message: String) : LinkedinReadResult
}

/**
 * Reads a LinkedIn profile using the user's logged-in session.
 * Abstracted as an interface so the import state machine can be unit tested
 * with a fake reader without a real WebView.
 */
interface LinkedinReader {
    fun isConnected(): Boolean
    suspend fun read(url: String): LinkedinReadResult
    fun disconnect()
}

/** Payload builders mirroring web-desktop/linkedin.js and browser-extension/core.js. */
object LinkedinPayloads {
    fun profileBody(linkedinUrl: String, data: JsonObject, appVersion: String): JsonObject = buildJsonObject {
        put("linkedin_url", linkedinUrl)
        put("extension_version", "android-$appVersion")
        put("method", data["method"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() } ?: "")
        put("complete", true)
        data["profile"]?.let { put("profile", it) } ?: put("profile", JsonObject(emptyMap()))
        data["experiences"]?.let { put("experiences", it) } ?: put("experiences", JsonArray(emptyList()))
        data["educations"]?.let { put("educations", it) } ?: put("educations", JsonArray(emptyList()))
    }

    fun domBody(
        linkedinUrl: String,
        experienceItems: JsonElement?,
        educationItems: JsonElement?,
        pageTitle: String?,
        appVersion: String,
    ): JsonObject = buildJsonObject {
        put("linkedin_url", linkedinUrl)
        put("extension_version", "android-$appVersion")
        put("method", "dom")
        put("complete", false)
        put("experience_items", experienceItems ?: JsonArray(emptyList()))
        put("education_items", educationItems ?: JsonArray(emptyList()))
        val name = cleanPageTitle(pageTitle)
        if (name != null) {
            put("profile", buildJsonObject { put("full_name", name) })
        }
    }

    /** Adds/overrides create and linkedin_url on a payload before preview or save. */
    fun prepareForApi(body: JsonObject, linkedinUrl: String, create: Boolean): JsonObject = buildJsonObject {
        for ((k, v) in body) {
            if (k != "linkedin_url" && k != "create") put(k, v)
        }
        put("linkedin_url", linkedinUrl)
        put("create", create)
    }

    /**
     * Drops any fields the user unchecked in the preview sheet.
     * Keys may be profile scalar keys ("full_name", "headline", "location", "about", "avatar_url")
     * or list keys ("experiences", "educations").
     */
    fun dropSkippedFields(body: JsonObject, skippedKeys: Set<String>): JsonObject {
        if (skippedKeys.isEmpty()) return body
        return buildJsonObject {
            for ((k, v) in body) {
                when (k) {
                    "experiences", "experience_items" -> if ("experiences" !in skippedKeys) put(k, v)
                    "educations", "education_items" -> if ("educations" !in skippedKeys) put(k, v)
                    "profile" -> {
                        val obj = runCatching { v.jsonObject }.getOrNull()
                        if (obj != null) {
                            put("profile", buildJsonObject {
                                for ((pk, pv) in obj) {
                                    val skipName = "full_name" in skippedKeys && pk in setOf("full_name", "first_name", "last_name")
                                    if (!skipName && pk !in skippedKeys) put(pk, pv)
                                }
                            })
                        } else {
                            put(k, v)
                        }
                    }
                    else -> put(k, v)
                }
            }
        }
    }

    /** Extracts a person's name from a LinkedIn page title like "(2) Jane Doe | Experience | LinkedIn". */
    fun cleanPageTitle(title: String?): String? {
        val raw = title?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val cleaned = raw.replace(Regex("""^\(\d+\+?\)\s*"""), "")
        return cleaned.split('|')
            .map { it.trim() }
            .firstOrNull { seg -> seg.isNotEmpty() && !seg.matches(Regex("^(experience|education|linkedin)$", RegexOption.IGNORE_CASE)) }
    }

    /** Extracts public_identifier from a read payload if present (for opaque member-ID links). */
    fun publicIdentifier(body: JsonObject): String? {
        val profile = body["profile"]?.let { runCatching { it.jsonObject }.getOrNull() } ?: return null
        return profile["public_identifier"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }
}
