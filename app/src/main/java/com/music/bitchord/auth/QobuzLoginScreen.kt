package com.music.bitchord.auth

import android.annotation.SuppressLint
import android.net.Uri
import android.net.http.SslError
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.music.bitchord.R
import com.music.bitchord.data.web.QuietWebChromeClient
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

private const val QOBUZ_LOGIN_URL = "https://play.qobuz.com/login"
private const val SLOW_LOAD_HINT_DELAY_MS = 12_000L
private const val DOM_POLL_INTERVAL_MS = 1_000L

private val QOBUZ_INSPECT_DOM_JS = """
(function(){
  try {
    if (!window.__rechordQobuzHooked) {
      window.__rechordQobuzHooked = true;
      var origFetch = window.fetch;
      if (origFetch) {
        window.fetch = function(input, init) {
          try {
            var h = init && init.headers;
            if (h) {
              var tok = h['X-User-Auth-Token'] || h['x-user-auth-token'] || (h.get && h.get('X-User-Auth-Token'));
              var aid = h['X-App-Id'] || h['x-app-id'] || (h.get && h.get('X-App-Id'));
              if (tok) window.__rechordQobuzToken = tok;
              if (aid) window.__rechordQobuzAppId = aid;
            }
          } catch (e) {}
          return origFetch.apply(this, arguments);
        };
      }
      var origSetHeader = XMLHttpRequest.prototype.setRequestHeader;
      XMLHttpRequest.prototype.setRequestHeader = function(name, value) {
        try {
          var k = String(name || '').toLowerCase();
          if (k === 'x-user-auth-token' && value) window.__rechordQobuzToken = value;
          if (k === 'x-app-id' && value) window.__rechordQobuzAppId = value;
        } catch (e) {}
        return origSetHeader.apply(this, arguments);
      };
    }
    var txt = (document.body && document.body.innerText || '').trim();
    var lower = txt.toLowerCase();
    if (lower.indexOf('not available in your country') !== -1 ||
        lower.indexOf('unavailable in your country') !== -1 ||
        lower.indexOf('not yet available in your country') !== -1) {
      return 'geo_blocked';
    }
    if (lower.indexOf('1024 pixels wide') !== -1) {
      return 'too_narrow';
    }
    var token = window.__rechordQobuzToken || (window.localStorage && (
      localStorage.getItem('user_auth_token') ||
      localStorage.getItem('qobuz_token')
    ));
    var appId = window.__rechordQobuzAppId || '';
    if (token) return 'token:' + appId + '|' + token;
    var hasUi = !!(document.querySelector && document.querySelector('input, form, button'));
    if (hasUi || txt.length > 20) return 'ready';
  } catch (e) {}
  return 'empty';
})()
""".trimIndent()

private const val QOBUZ_DESKTOP_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

private const val VIEWPORT_DESKTOP_JS = """
(function(){
  try {
    var m = document.querySelector('meta[name="viewport"]');
    if (!m && document.head) {
      m = document.createElement('meta');
      m.name = 'viewport';
      document.head.appendChild(m);
    }
    if (m) {
      m.setAttribute('content', 'width=1280, initial-scale=0.35, minimum-scale=0.2, maximum-scale=3.0, user-scalable=yes');
    }
  } catch (e) {}
})()
"""

private val QOBUZ_COOKIE_URLS = listOf(
    "https://play.qobuz.com",
    "https://www.qobuz.com",
    "https://qobuz.com",
)

private val QOBUZ_LOGIN_HOST_SUFFIXES = listOf(
    "qobuz.com",
    "google.com",
    "gstatic.com",
    "googleapis.com",
    "apple.com",
    "facebook.com",
    "fbcdn.net",
    "recaptcha.net",
    "cloudflare.com",
    "hcaptcha.com",
)

private fun isQobuzLoginHost(uri: Uri?): Boolean {
    if (uri?.scheme != "https") return false
    val host = uri.host?.lowercase(Locale.ROOT) ?: return false
    return QOBUZ_LOGIN_HOST_SUFFIXES.any { host == it || host.endsWith(".$it") }
}

internal fun isQobuzGeoBlockedUrl(url: String?): Boolean {
    if (url.isNullOrBlank()) return false
    val lower = url.lowercase(Locale.ROOT)
    return lower.contains("/unavailable") ||
        lower.contains("not-available") ||
        lower.contains("country-not-supported") ||
        lower.contains("geo-block")
}

private fun isQobuzApiRequest(uri: Uri?): Boolean {
    if (uri?.scheme != "https") return false
    val host = uri.host?.lowercase(Locale.ROOT) ?: return false
    val path = uri.path?.lowercase(Locale.ROOT).orEmpty()
    return (host == "qobuz.com" || host.endsWith(".qobuz.com")) && path.contains("/api.json/")
}

/**
 * Signs the login WebView out of Qobuz without touching YouTube Music, Spotify,
 * or Discord cookies in the shared WebView jar.
 */
fun clearQobuzWebSession() {
    val cookies = runCatching { CookieManager.getInstance() }.getOrNull()
    if (cookies != null) {
        for (url in QOBUZ_COOKIE_URLS) {
            val names = cookies.getCookie(url)?.split(";")
                ?.map { it.substringBefore("=").trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
            for (name in names) {
                val expired = "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/"
                cookies.setCookie(url, expired)
                cookies.setCookie(url, "$expired; Domain=.qobuz.com")
            }
        }
        runCatching { cookies.flush() }
    }
    runCatching {
        val storage = WebStorage.getInstance()
        QOBUZ_COOKIE_URLS.forEach { storage.deleteOrigin(it) }
    }
}

/**
 * In-app Qobuz WebView sign-in.
 *
 * Lets Qobuz's official web login handle Email/Password, Google/Apple SSO, and
 * 2FA, then captures `X-User-Auth-Token` (and `X-App-Id` if present) from the
 * first authenticated API request made by `play.qobuz.com`.
 *
 * Must be hosted as a root overlay (like [SpotifyLoginScreen] and
 * [DiscordLoginScreen]), never inside `hazeSource`.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun QobuzLoginScreen(
    onConnected: (userAuthToken: String, appId: String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var geoBlocked by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(true) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var pageContentReady by remember { mutableStateOf(false) }
    var slowLoadHint by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var webViewUnavailable by remember { mutableStateOf(false) }
    var retryNonce by remember { mutableIntStateOf(0) }
    val disposed = remember { AtomicBoolean(false) }
    val delivered = remember { AtomicBoolean(false) }
    val reloadedForWidth = remember { AtomicBoolean(false) }

    val handleDomResult: (WebView, String?) -> Unit = { view, raw ->
        if (!disposed.get()) {
            val cleaned = raw?.trim()?.removeSurrounding("\"")
            when {
                cleaned == "geo_blocked" -> {
                    geoBlocked = true
                    pageContentReady = true
                    isLoading = false
                    slowLoadHint = false
                }
                cleaned == "too_narrow" && reloadedForWidth.compareAndSet(false, true) -> {
                    runCatching {
                        view.setInitialScale(30)
                        view.evaluateJavascript(VIEWPORT_DESKTOP_JS, null)
                        view.loadUrl(QOBUZ_LOGIN_URL)
                    }
                }
                cleaned != null && cleaned.startsWith("token:") -> {
                    val payload = cleaned.removePrefix("token:")
                    val appId = payload.substringBefore('|', "").trim().takeIf { it.isNotEmpty() }
                    val rawToken = payload.substringAfter('|', payload)
                    val token = com.music.bitchord.data.sources.qobuz.QobuzClient.normalizeAuthToken(rawToken)
                    if (token != null && delivered.compareAndSet(false, true)) {
                        onConnected(token, appId)
                    }
                }
                cleaned == "ready" -> {
                    pageContentReady = true
                    isLoading = false
                    slowLoadHint = false
                }
            }
        }
    }

    val retryLoad: () -> Unit = {
        geoBlocked = false
        loadError = null
        slowLoadHint = false
        isLoading = true
        loadProgress = 0
        pageContentReady = false
        reloadedForWidth.set(false)
        retryNonce++
        webView?.let { view ->
            runCatching {
                view.stopLoading()
                view.loadUrl(QOBUZ_LOGIN_URL)
            }
        }
    }

    // Show a clear VPN/connection hint if the page or Qobuz React SPA still hasn't rendered.
    LaunchedEffect(pageContentReady, loadError, geoBlocked, retryNonce, webViewUnavailable) {
        if (pageContentReady || loadError != null || geoBlocked || webViewUnavailable) return@LaunchedEffect
        delay(SLOW_LOAD_HINT_DELAY_MS)
        if (!pageContentReady && loadError == null && !geoBlocked && !disposed.get()) {
            slowLoadHint = true
        }
    }

    // Poll the Qobuz SPA DOM until real login UI, geo-block notice, or auth token appears,
    // because play.qobuz.com/login fires onPageFinished before its ~8 MB React bundle renders.
    LaunchedEffect(webView, retryNonce, webViewUnavailable) {
        val view = webView ?: return@LaunchedEffect
        if (webViewUnavailable) return@LaunchedEffect
        while (!disposed.get() && !delivered.get()) {
            delay(DOM_POLL_INTERVAL_MS)
            if (disposed.get() || loadError != null || geoBlocked) break
            val currentUrl = runCatching { view.url }.getOrNull()
            if (currentUrl != null && currentUrl.contains("qobuz.com", ignoreCase = true)) {
                runCatching {
                    view.evaluateJavascript(QOBUZ_INSPECT_DOM_JS) { raw ->
                        handleDomResult(view, raw)
                    }
                }
            } else if (!isLoading && currentUrl != null && currentUrl.startsWith("https://")) {
                // OAuth SSO pages (Google / Apple / Facebook) render on their own host.
                pageContentReady = true
            }
        }
    }

    BackHandler(enabled = canGoBack) {
        webView?.goBack()
    }

    DisposableEffect(Unit) {
        onDispose {
            disposed.set(true)
            webView?.let { view ->
                runCatching {
                    view.webViewClient = WebViewClient()
                    view.webChromeClient = null
                    view.stopLoading()
                    view.destroy()
                }
            }
            webView = null
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        if ((isLoading || !pageContentReady) && loadError == null && !geoBlocked && !webViewUnavailable) {
            if (loadProgress in 1..99) {
                LinearProgressIndicator(
                    progress = { (loadProgress / 100f).coerceIn(0.08f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                )
            }
        }
        if (geoBlocked) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.qobuz_geo_blocked_banner),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = retryLoad) {
                    Text(
                        text = stringResource(R.string.retry),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        } else if (slowLoadHint && loadError == null && !webViewUnavailable) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.qobuz_web_slow_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = retryLoad) {
                    Text(
                        text = stringResource(R.string.retry),
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color(0xFF121212)),
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    val created = runCatching { WebView(context) }.getOrNull()
                    if (created == null) {
                        return@AndroidView View(context).apply {
                            post {
                                if (!disposed.get()) {
                                    webViewUnavailable = true
                                    isLoading = false
                                }
                            }
                        }
                    }
                    created.apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        // Qobuz's web player requires >= 1024px viewport width and rejects mobile UAs.
                        settings.userAgentString = QOBUZ_DESKTOP_USER_AGENT
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        setInitialScale(35)
                        setBackgroundColor(0xFF121212.toInt())
                        runCatching {
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        }

                        webChromeClient = object : QuietWebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                if (disposed.get()) return
                                loadProgress = newProgress.coerceIn(0, 100)
                                if (newProgress >= 100) {
                                    isLoading = false
                                }
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean {
                                val url = request.url
                                if (isQobuzGeoBlockedUrl(url?.toString())) {
                                    post {
                                        if (!disposed.get()) geoBlocked = true
                                    }
                                }
                                return !isQobuzLoginHost(url)
                            }

                            override fun onPageStarted(
                                view: WebView,
                                url: String?,
                                favicon: android.graphics.Bitmap?,
                            ) {
                                if (disposed.get()) return
                                isLoading = true
                                loadError = null
                                if (url != null && url.contains("qobuz.com", ignoreCase = true)) {
                                    view.evaluateJavascript(VIEWPORT_DESKTOP_JS, null)
                                }
                            }

                            override fun shouldInterceptRequest(
                                view: WebView,
                                request: WebResourceRequest,
                            ): WebResourceResponse? {
                                if (!disposed.get() && !delivered.get() && isQobuzApiRequest(request.url)) {
                                    val headers = request.requestHeaders
                                    val rawToken = headers.entries.firstOrNull {
                                        it.key.equals("X-User-Auth-Token", ignoreCase = true)
                                    }?.value ?: request.url.getQueryParameter("user_auth_token")
                                    val token = com.music.bitchord.data.sources.qobuz.QobuzClient.normalizeAuthToken(rawToken)
                                    if (token != null && delivered.compareAndSet(false, true)) {
                                        val appId = headers.entries.firstOrNull {
                                            it.key.equals("X-App-Id", ignoreCase = true)
                                        }?.value?.trim()?.takeIf { it.isNotEmpty() }
                                            ?: request.url.getQueryParameter("app_id")?.trim()?.takeIf { it.isNotEmpty() }
                                        post {
                                            if (!disposed.get()) onConnected(token, appId)
                                        }
                                    }
                                }
                                return super.shouldInterceptRequest(view, request)
                            }

                            override fun onReceivedError(
                                view: WebView,
                                request: WebResourceRequest,
                                error: WebResourceError,
                            ) {
                                if (disposed.get() || !request.isForMainFrame) return
                                val description = error.description?.toString()?.trim().orEmpty()
                                // Ignore benign abort caused by normal redirects.
                                if (description.contains("ERR_ABORTED", ignoreCase = true)) return
                                isLoading = false
                                pageContentReady = true
                                slowLoadHint = false
                                loadError = description.ifEmpty { "Error ${error.errorCode}" }
                            }

                            override fun onReceivedHttpError(
                                view: WebView,
                                request: WebResourceRequest,
                                errorResponse: WebResourceResponse,
                            ) {
                                if (disposed.get() || !request.isForMainFrame) return
                                val status = errorResponse.statusCode
                                if (status < 400) return
                                if (status == 403 || status == 451) {
                                    geoBlocked = true
                                }
                                isLoading = false
                                pageContentReady = true
                                slowLoadHint = false
                                if (status != 403 && status != 451) {
                                    loadError = "HTTP $status"
                                }
                            }

                            override fun onReceivedSslError(
                                view: WebView,
                                handler: SslErrorHandler,
                                error: SslError,
                            ) {
                                handler.cancel()
                                if (disposed.get()) return
                                // Third-party trackers (e.g. analytics/survey scripts) blocked by
                                // DNS adblockers can fail SSL without affecting the Qobuz login page.
                                val failedUrl = error.url
                                val affectsLogin = failedUrl.isNullOrBlank() ||
                                    failedUrl == view.url ||
                                    isQobuzLoginHost(runCatching { Uri.parse(failedUrl) }.getOrNull())
                                if (!affectsLogin) return
                                isLoading = false
                                pageContentReady = true
                                slowLoadHint = false
                                loadError = "SSL error (${error.primaryError})"
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                if (disposed.get()) return
                                isLoading = false
                                canGoBack = view.canGoBack()
                                if (isQobuzGeoBlockedUrl(url)) {
                                    geoBlocked = true
                                    pageContentReady = true
                                    slowLoadHint = false
                                }
                                if (url != null && url.contains("qobuz.com", ignoreCase = true)) {
                                    view.evaluateJavascript(VIEWPORT_DESKTOP_JS, null)
                                    if (!delivered.get()) {
                                        view.evaluateJavascript(QOBUZ_INSPECT_DOM_JS) { raw ->
                                            handleDomResult(view, raw)
                                        }
                                    }
                                } else if (url != null && url.startsWith("https://")) {
                                    pageContentReady = true
                                    slowLoadHint = false
                                }
                            }
                        }

                        webView = this
                        loadUrl(QOBUZ_LOGIN_URL)
                    }
                },
            )

            when {
                webViewUnavailable -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = stringResource(R.string.qobuz_webview_unavailable),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                loadError != null -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = stringResource(R.string.qobuz_web_load_failed, loadError.orEmpty()),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = retryLoad) {
                            Text(stringResource(R.string.retry))
                        }
                    }
                }
                !pageContentReady && !geoBlocked -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF121212))
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(32.dp))
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = stringResource(R.string.qobuz_web_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.85f),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}
