package org.opentick.android.linkedin

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Pure URL parsing, share-intent routing, and LinkedIn block detection.
 * Mirrors web-desktop/linkedin.js and web/src/lib/linkedin.ts so desktop,
 * browser extension, and Android treat profile URLs identically.
 */
object LinkedinUrl {
    private val URL_REGEX = Regex("""https?://[^\s<>()\[\]"']+""", RegexOption.IGNORE_CASE)
    private val TRAILING_PUNCT = setOf('.', ',', ';', ':', '!', '?', ')', ']', '>', '"', '\'')
    private val CHECKPOINT_PATH = Regex("""^/(checkpoint|captcha)(/|$)""")
    private val LOGIN_PATH = Regex("""^/(login|uas/login|authwall|signup)(/|$)""")
    private val HEX_SUFFIX = Regex("""^[0-9a-f]{6,}$""", RegexOption.IGNORE_CASE)
    private val DIGITS_ONLY = Regex("""^\d+$""")

    /** True for linkedin.com or any subdomain (*.linkedin.com), false for lookalikes. */
    fun isLinkedinHost(host: String?): Boolean {
        val h = host?.trim()?.lowercase() ?: return false
        return h == "linkedin.com" || h.endsWith(".linkedin.com")
    }

    /**
     * Extracts the decoded vanity slug from a LinkedIn profile URL, or null
     * if [raw] is not a valid linkedin.com/in/<vanity> URL.
     */
    fun vanityFromUrl(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (!isLinkedinHost(uri.host)) return null
        val rawPath = uri.rawPath ?: return null
        val segments = rawPath.split('/').filter { it.isNotEmpty() }
        if (segments.size < 2 || !segments[0].equals("in", ignoreCase = true)) return null
        val rawVanity = segments[1].trim()
        if (rawVanity.isEmpty()) return null
        return runCatching { URLDecoder.decode(rawVanity, StandardCharsets.UTF_8.name()) }
            .getOrDefault(rawVanity)
            .trim()
            .takeIf { it.isNotEmpty() }
    }

    /** Canonical decoded profile URL: https://www.linkedin.com/in/<vanity>. */
    fun canonicalProfileUrl(raw: String?): String? {
        val vanity = vanityFromUrl(raw) ?: return null
        return "https://www.linkedin.com/in/$vanity"
    }

    /**
     * Returns both decoded and percent-encoded lookup candidates so lookups
     * match contacts saved with either spelling (e.g. umlauts like %C3%BC).
     */
    fun lookupCandidates(raw: String?): List<String> {
        val vanity = vanityFromUrl(raw) ?: return emptyList()
        val decoded = "https://www.linkedin.com/in/$vanity"
        val encodedVanity = URLEncoder.encode(vanity, StandardCharsets.UTF_8.name()).replace("+", "%20")
        val encoded = "https://www.linkedin.com/in/$encodedVanity"
        return if (decoded.equals(encoded, ignoreCase = true)) listOf(decoded) else listOf(decoded, encoded)
    }

    /**
     * Decides whether shared ACTION_SEND text should route to People LinkedIn import.
     * Returns the canonical profile URL only when there is exactly one /in/ URL
     * and at most [maxOtherChars] characters of surrounding text.
     */
    fun extractSharedProfileUrl(text: String?, maxOtherChars: Int = 200): String? {
        val s = text?.trim().orEmpty()
        if (s.isEmpty()) return null
        val matches = URL_REGEX.findAll(s).toList()
        if (matches.isEmpty()) {
            // Bare linkedin.com/in/... without scheme
            val single = s.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (single.size == 1) return canonicalProfileUrl(single[0])
            return null
        }
        val profileUrls = mutableListOf<String>()
        var remaining = s
        for (m in matches) {
            val cleaned = m.value.trimEnd { it in TRAILING_PUNCT }
            val canonical = canonicalProfileUrl(cleaned)
            if (canonical != null) {
                profileUrls += canonical
                remaining = remaining.replaceFirst(m.value, "")
            }
        }
        if (profileUrls.size != 1) return null
        if (remaining.trim().length > maxOtherChars) return null
        return profileUrls.single()
    }

    /** Best-effort display name from a LinkedIn slug, e.g. "jane-doe-1a2b3c4d" -> "Jane Doe". */
    fun nameFromUrl(raw: String?): String {
        val vanity = vanityFromUrl(raw) ?: return ""
        val parts = vanity.split('-').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        while (parts.size > 1 && (DIGITS_ONLY.matches(parts.last()) || HEX_SUFFIX.matches(parts.last()))) {
            parts.removeAt(parts.lastIndex)
        }
        return parts.joinToString(" ") { part ->
            part.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
    }

    /**
     * Classifies a LinkedIn navigation URL as a login wall or security checkpoint.
     * Mirrors blockReason() in web-desktop/linkedin.js.
     */
    fun blockReason(url: String?): String? {
        val u = runCatching { URI(url?.trim().orEmpty()) }.getOrNull() ?: return null
        if (!isLinkedinHost(u.host)) return null
        val p = (u.rawPath ?: "").lowercase()
        if (CHECKPOINT_PATH.containsMatchIn(p) || p.contains("/challenge") || p.startsWith("/uas/consumer-captcha")) {
            return "checkpoint"
        }
        if (LOGIN_PATH.containsMatchIn(p) || p.startsWith("/uas/login")) {
            return "logged_out"
        }
        return null
    }

    /** True when the WebView is on a www.linkedin.com page that is not a login/checkpoint wall. */
    fun isAuthenticatedFeedOrPage(url: String?): Boolean {
        val u = runCatching { URI(url?.trim().orEmpty()) }.getOrNull() ?: return false
        return u.scheme.equals("https", ignoreCase = true) &&
            u.host.equals("www.linkedin.com", ignoreCase = true) &&
            blockReason(url) == null
    }
}
