package org.opentick.android.linkedin

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.opentick.android.BuildConfig
import java.util.UUID

/**
 * Owns a single Android WebView for both LinkedIn sign-in and profile reading.
 * Held by MainViewModel through a [MutableContextWrapper] so configuration changes
 * (such as screen rotation during 2FA) do not destroy an in-progress session.
 */
class LinkedinWebHost(private val appContext: Context) : LinkedinReader {
    private val contextWrapper = MutableContextWrapper(appContext)
    private val mutex = Mutex()
    private var webView: WebView? = null
    private var pendingLoad: CompletableDeferred<String>? = null
    private var onInteractiveComplete: (() -> Unit)? = null

    private val _connected = MutableStateFlow(checkCookieConnected())
    val connected: StateFlow<Boolean> = _connected

    private val extractSource: String by lazy {
        appContext.assets.open("linkedin-extract.js").bufferedReader().use { it.readText() }
    }

    /** Rebinds the underlying Activity context when Compose attaches the WebView. */
    fun bindContext(context: Context) {
        contextWrapper.baseContext = context
    }

    override fun isConnected(): Boolean {
        val ok = checkCookieConnected()
        _connected.value = ok
        return ok
    }

    private fun checkCookieConnected(): Boolean = runCatching {
        val raw = CookieManager.getInstance().getCookie("https://www.linkedin.com").orEmpty()
        raw.split(';').any { part ->
            val kv = part.trim().split('=', limit = 2)
            kv.size == 2 && kv[0].trim() == "li_at" && kv[1].trim().isNotEmpty()
        }
    }.getOrDefault(false)

    /** Returns (or lazily creates) the shared WebView on the main thread. */
    @SuppressLint("SetJavaScriptEnabled")
    fun getOrCreateWebView(): WebView? {
        webView?.let { return it }
        val wv = runCatching { WebView(contextWrapper) }.getOrNull() ?: return null
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            useWideViewPort = true
            loadWithOverviewMode = true
            userAgentString = desktopUserAgent(appContext)
        }
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(wv, false)
        }
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url ?: return true
                if (!request.isForMainFrame) return false
                val scheme = uri.scheme?.lowercase() ?: return true
                if (scheme != "https") return true // Blocks intent:, linkedin:, http:
                return !LinkedinUrl.isLinkedinHost(uri.host)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                val current = url ?: view.url.orEmpty()
                pendingLoad?.complete(current)
                checkInteractiveDone(current)
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                val current = url ?: view.url.orEmpty()
                checkInteractiveDone(current)
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                pendingLoad?.completeExceptionally(IllegalStateException("WebView renderer exited"))
                destroyWebView()
                return true
            }
        }
        webView = wv
        return wv
    }

    private fun checkInteractiveDone(url: String) {
        val cb = onInteractiveComplete ?: return
        if (LinkedinUrl.isAuthenticatedFeedOrPage(url) && isConnected()) {
            runCatching { CookieManager.getInstance().flush() }
            onInteractiveComplete = null
            cb()
        }
    }

    /** Loads LinkedIn's login or current checkpoint page for interactive user completion. */
    fun openInteractive(url: String = LOGIN_URL, onComplete: () -> Unit) {
        onInteractiveComplete = onComplete
        val wv = getOrCreateWebView() ?: return
        if (wv.url != url) wv.loadUrl(url)
    }

    fun cancelInteractive() {
        onInteractiveComplete = null
    }

    override suspend fun read(url: String): LinkedinReadResult = mutex.withLock {
        val vanity = LinkedinUrl.vanityFromUrl(url)
            ?: return LinkedinReadResult.Failure(LinkedinErrorKind.INVALID_URL, "Not a LinkedIn profile URL (linkedin.com/in/…)")
        if (!isConnected()) {
            return LinkedinReadResult.Failure(LinkedinErrorKind.LOGGED_OUT, "Not signed in to LinkedIn")
        }
        val profileUrl = "https://www.linkedin.com/in/$vanity"

        withContext(Dispatchers.Main) {
            val wv = getOrCreateWebView()
                ?: return@withContext LinkedinReadResult.Failure(
                    LinkedinErrorKind.NO_WEBVIEW,
                    "Android System WebView is unavailable on this device.",
                )
            try {
                var at = wv.url.orEmpty()
                if (!LinkedinUrl.isAuthenticatedFeedOrPage(at)) {
                    at = loadUrl(wv, FEED_URL, LOAD_TIMEOUT_MS)
                }
                blockFailure(at)?.let { return@withContext it }

                val vanityLiteral = JsonPrimitive(vanity).toString()
                val rawResult = runExtract(wv, "globalThis.OpenTickExtract.readProfile($vanityLiteral)", READ_TIMEOUT_MS)
                val obj = runCatching { rawResult.jsonObject }.getOrNull()
                if (obj != null && obj["ok"]?.jsonPrimitive?.booleanOrNull == true) {
                    val data = obj["data"]?.jsonObject ?: JsonObject(emptyMap())
                    val body = LinkedinPayloads.profileBody(profileUrl, data, BuildConfig.VERSION_NAME)
                    val canonical = LinkedinPayloads.publicIdentifier(body)
                        ?.let { "https://www.linkedin.com/in/$it" } ?: profileUrl
                    return@withContext LinkedinReadResult.Success(body, canonical)
                }

                val kindStr = obj?.get("kind")?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
                val errStr = obj?.get("error")?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
                if (kindStr != "unreadable") {
                    return@withContext LinkedinReadResult.Failure(
                        kind = mapErrorKind(kindStr),
                        message = errStr ?: "No result from LinkedIn",
                    )
                }

                // LinkedIn's API returned nothing usable: fall back to rendered /details/ pages.
                val expUrl = "$profileUrl/details/experience/"
                at = loadUrl(wv, expUrl, LOAD_TIMEOUT_MS)
                blockFailure(at)?.let { return@withContext it }
                val expItems = runExtract(wv, "globalThis.OpenTickExtract.waitForDomItems($DOM_TIMEOUT_MS)", DOM_TIMEOUT_MS + 10_000L)
                val pageTitle = wv.title

                val eduUrl = "$profileUrl/details/education/"
                at = loadUrl(wv, eduUrl, LOAD_TIMEOUT_MS)
                blockFailure(at)?.let { return@withContext it }
                val eduItems = runExtract(wv, "globalThis.OpenTickExtract.waitForDomItems($DOM_TIMEOUT_MS)", DOM_TIMEOUT_MS + 10_000L)

                val expEmpty = runCatching { expItems.jsonArray.isEmpty() }.getOrDefault(true)
                val eduEmpty = runCatching { eduItems.jsonArray.isEmpty() }.getOrDefault(true)
                if (expEmpty && eduEmpty) {
                    return@withContext LinkedinReadResult.Failure(
                        LinkedinErrorKind.UNREADABLE,
                        errStr ?: "Nothing readable on the profile",
                    )
                }
                val body = LinkedinPayloads.domBody(profileUrl, expItems, eduItems, pageTitle ?: wv.title, BuildConfig.VERSION_NAME)
                LinkedinReadResult.Success(body, profileUrl)
            } catch (e: Exception) {
                LinkedinReadResult.Failure(LinkedinErrorKind.ERROR, e.message ?: "LinkedIn read failed")
            }
        }
    }

    private fun blockFailure(url: String): LinkedinReadResult.Failure? = when (LinkedinUrl.blockReason(url)) {
        "logged_out" -> LinkedinReadResult.Failure(LinkedinErrorKind.LOGGED_OUT, "Not signed in to LinkedIn")
        "checkpoint" -> LinkedinReadResult.Failure(LinkedinErrorKind.CHECKPOINT, "LinkedIn wants a security check")
        else -> null
    }

    private fun mapErrorKind(kind: String?): LinkedinErrorKind = when (kind) {
        "logged_out" -> LinkedinErrorKind.LOGGED_OUT
        "checkpoint" -> LinkedinErrorKind.CHECKPOINT
        "rate_limited" -> LinkedinErrorKind.RATE_LIMITED
        "not_found" -> LinkedinErrorKind.NOT_FOUND
        "unreadable" -> LinkedinErrorKind.UNREADABLE
        else -> LinkedinErrorKind.ERROR
    }

    private suspend fun loadUrl(wv: WebView, url: String, timeoutMs: Long): String {
        val deferred = CompletableDeferred<String>()
        pendingLoad = deferred
        wv.loadUrl(url)
        return try {
            withTimeout(timeoutMs) { deferred.await() }
        } finally {
            if (pendingLoad === deferred) pendingLoad = null
        }
    }

    private suspend fun evalJs(wv: WebView, script: String): String {
        val deferred = CompletableDeferred<String>()
        wv.evaluateJavascript(script) { value -> deferred.complete(value ?: "null") }
        return deferred.await()
    }

    /**
     * Injects browser-extension/extract.js and awaits an async expression by polling
     * a random window slot (avoids exposing a native JavascriptInterface bridge).
     */
    private suspend fun runExtract(wv: WebView, expr: String, timeoutMs: Long): JsonElement = withTimeout(timeoutMs) {
        val key = "__otk_" + UUID.randomUUID().toString().replace("-", "")
        evalJs(wv, extractSource)
        evalJs(
            wv,
            """Promise.resolve($expr).then(
                function(r) { window.$key = JSON.stringify({r: r === undefined ? null : r}); },
                function(e) { window.$key = JSON.stringify({e: String(e)}); }
            ); null""",
        )
        while (true) {
            val raw = evalJs(wv, "window.$key || null")
            if (raw != "null" && raw.isNotBlank()) {
                evalJs(wv, "delete window.$key; null")
                val decoded = Json.decodeFromString<String>(raw)
                val envelope = Json.parseToJsonElement(decoded).jsonObject
                envelope["e"]?.let { throw IllegalStateException(it.jsonPrimitive.content) }
                return@withTimeout envelope["r"] ?: JsonObject(emptyMap())
            }
            delay(250)
        }
        error("unreachable")
    }

    override fun disconnect() {
        onInteractiveComplete = null
        runCatching {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        }
        runCatching { WebStorage.getInstance().deleteAllData() }
        runCatching { webView?.clearCache(true) }
        destroyWebView()
        _connected.value = false
    }

    fun destroyWebView() {
        webView?.let { wv ->
            runCatching {
                wv.stopLoading()
                wv.loadUrl("about:blank")
                wv.destroy()
            }
        }
        webView = null
    }

    companion object {
        const val FEED_URL = "https://www.linkedin.com/feed/"
        const val LOGIN_URL = "https://www.linkedin.com/login"
        private const val LOAD_TIMEOUT_MS = 45_000L
        private const val READ_TIMEOUT_MS = 90_000L
        private const val DOM_TIMEOUT_MS = 15_000L

        /** Desktop Chrome user agent using this device's WebView Chromium version. */
        fun desktopUserAgent(context: Context): String {
            val defaultUa = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault("")
            val chrome = Regex("""Chrome/([0-9.]+)""").find(defaultUa)?.groupValues?.get(1) ?: "131.0.0.0"
            return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chrome Safari/537.36"
        }
    }
}
