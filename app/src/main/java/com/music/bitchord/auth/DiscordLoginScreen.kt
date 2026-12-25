package com.music.bitchord.auth

import android.annotation.SuppressLint
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.web.QuietWebChromeClient

/**
 * Clears leftover `token` / `tokens` keys from `localStorage` on Discord's
 * `/login` page before the user signs in, since Android WebView's
 * [WebStorage.deleteOrigin] does not reliably wipe HTML5 `localStorage`.
 */
private const val CLEAR_STALE_TOKEN_SNIPPET = """
    (function () {
      try {
        var host = document.body || document.documentElement;
        if (!host) return 'no-host';
        var frame = document.createElement('iframe');
        host.appendChild(frame);
        var store = frame.contentWindow.localStorage;
        store.removeItem('token');
        store.removeItem('tokens');
        host.removeChild(frame);
        return 'ok';
      } catch (e) {
        return 'err';
      }
    })()
"""

/**
 * Reads the token out of a completed login by dropping an iframe into the page
 * and alerting `localStorage.token` (and multi-account `localStorage.tokens`)
 * from it.
 *
 * The iframe is not decoration: Discord takes `localStorage` away from the
 * top-level window once the app boots, specifically so a snippet like this
 * can't read it. A fresh same-origin iframe gets an untouched handle on the
 * same store, where the key is still there. And `alert` is the channel because
 * it needs no `addJavascriptInterface` bridge — the string arrives in
 * [WebChromeClient.onJsAlert].
 *
 * Alerting `''` rather than throwing on a miss matters: the caller retries, and
 * a snippet that dies silently would leave the screen waiting forever.
 */
private const val TOKEN_SNIPPET = """
    (function () {
      try {
        var frame = document.createElement('iframe');
        document.body.appendChild(frame);
        var store = frame.contentWindow.localStorage;
        var out = [];
        function pushToken(v) {
          if (!v) return;
          var s = String(v).replace(/^"|"$/g, '').trim();
          if (s && out.indexOf(s) === -1) out.push(s);
        }
        pushToken(store.getItem('token'));
        var rawTokens = store.getItem('tokens');
        if (rawTokens) {
          try {
            var map = JSON.parse(rawTokens);
            var uidRaw = store.getItem('user_id_cache');
            var uid = uidRaw ? String(uidRaw).replace(/^"|"$/g, '').trim() : '';
            if (uid && map && map[uid]) pushToken(map[uid]);
            if (map) {
              var keys = Object.keys(map);
              for (var i = keys.length - 1; i >= 0; i--) {
                pushToken(map[keys[i]]);
              }
            }
          } catch (e2) {}
        }
        document.body.removeChild(frame);
        alert(out.join('\n'));
      } catch (e) {
        alert('');
      }
    })()
"""

/**
 * The token only lands in `localStorage` once the client has finished booting,
 * which is a moment or two after it starts navigating to `/app`, so the first
 * read usually comes back empty. Twenty-four tries at 500ms (~12s) covers slow
 * boots and 2FA redirects without spinning indefinitely on an unauthenticated page.
 */
private const val MAX_TOKEN_ATTEMPTS = 24
private const val TOKEN_RETRY_MS = 500L

/** Discord login may only navigate on Discord's own hosts. */
internal fun isAllowedDiscordWebUrl(url: String?): Boolean {
    val host = runCatching { java.net.URI(url ?: return false).host?.lowercase() }.getOrNull() ?: return false
    return host == "discord.com" || host.endsWith(".discord.com") ||
        host == "discordapp.com" || host.endsWith(".discordapp.com")
}

/**
 * Forgets the Discord login held by the in-app WebView. Discord keeps cookies
 * and WebStorage separately from the app's encrypted token; disconnecting the
 * account must clear both without touching Google's or Spotify's sessions in
 * the same process-wide jar.
 */
fun clearDiscordWebSession() {
    val cookies = runCatching { CookieManager.getInstance() }.getOrNull()
    if (cookies != null) {
        DISCORD_SESSION_ORIGINS.forEach { origin ->
            val names = cookies.getCookie(origin)?.split(";")
                ?.map { it.substringBefore("=").trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
            for (name in names) {
                val expired = "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/"
                cookies.setCookie(origin, expired)
                cookies.setCookie(origin, "$expired; Domain=.discord.com")
                cookies.setCookie(origin, "$expired; Domain=.discordapp.com")
            }
        }
        runCatching { cookies.flush() }
    }
    runCatching {
        val storage = WebStorage.getInstance()
        DISCORD_SESSION_ORIGINS.forEach { storage.deleteOrigin(it) }
    }
}

private val DISCORD_SESSION_ORIGINS = listOf(
    "https://discord.com",
    "https://discordapp.com",
)

/**
 * Normalizes a pasted or harvested Discord token by trimming whitespace and
 * accidental surrounding JSON quotes (e.g. copied straight from localStorage).
 */
internal fun normalizeDiscordToken(raw: String): String =
    raw.trim().trim('"').trim()

/**
 * Discord user tokens are either three dot-separated segments (standard accounts)
 * or `mfa.<payload>` (2FA-enabled accounts, which have a single dot). This is a
 * shape check, not authentication: it keeps arbitrary alert text out of the
 * credential store.
 */
internal fun isDiscordTokenShape(token: String): Boolean {
    val clean = normalizeDiscordToken(token)
    if (clean.length < 50 || clean.any { it.isWhitespace() }) return false
    if (clean.startsWith("mfa.")) {
        return clean.length > 4 && clean.substring(4).none { it == '.' }
    }
    val parts = clean.split('.')
    return parts.size == 3 && parts.all { it.isNotEmpty() }
}

/** Extracts distinct token-shaped candidates from the newline-delimited alert payload. */
internal fun extractDiscordTokenCandidates(message: String): List<String> =
    message.lineSequence()
        .map(::normalizeDiscordToken)
        .filter { it.isNotBlank() && it != "null" && it != "undefined" && isDiscordTokenShape(it) }
        .distinct()
        .toList()

/** True on Discord's pre-auth `/login` route where stale `localStorage` tokens may be wiped safely. */
internal fun isDiscordLoginUrl(url: String?): Boolean {
    if (!isAllowedDiscordWebUrl(url)) return false
    val path = runCatching { java.net.URI(url ?: return false).path?.lowercase() }.getOrNull() ?: return false
    return path == "/login" || path.startsWith("/login/")
}

private val WEBVIEW_VERSION_TOKEN = Regex("""Version/\d+(\.\d+)*\s*""")

/**
 * Used only if the platform hands us a user agent we don't recognise, so that a
 * blank login page can never be the outcome of the string being unparseable.
 */
private const val FALLBACK_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14; SM-S921U; Build/UP1A.231005.007) " +
        "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Mobile Safari/537.36"

/**
 * Strips the two tokens that mark a user agent as coming from a WebView.
 *
 * Discord's parser reads the `; wv` and `Version/4.0` pair as "Android Browser
 * 4.0" — something it dropped support for years ago — and serves a shell that
 * never renders the login form, leaving the screen blank. Confirmed on a Galaxy
 * S22, where the page logs `WebRTC is not supported on Android Browser 4.0` and
 * then paints nothing. Kizzy hit the same wall and read it as a Motorola quirk
 * (dead8309/Kizzy#345), but the offending tokens are in every Android WebView's
 * user agent; only Discord's tolerance for them has changed.
 *
 * Editing the platform string rather than substituting a constant keeps the
 * real device and the real Chrome version in there, so this doesn't rot into
 * claiming to be a two-year-old browser the next time Discord raises the floor.
 */
internal fun browserUserAgent(platformUserAgent: String?): String {
    val stripped = platformUserAgent
        ?.replace("; wv", "")
        ?.replace(WEBVIEW_VERSION_TOKEN, "")
        ?.replace("  ", " ")
        ?.trim()
    return stripped?.takeIf { it.contains("Chrome/") } ?: FALLBACK_USER_AGENT
}

/**
 * True once the page has actually entered the authenticated Discord web app
 * (`/app`, `/channels/...`, `/store`, `/library`, `/activity`), rather than an
 * intermediate auth/challenge route such as `/login`, `/register`, `/verify`,
 * `/mfa`, or `/oauth2`.
 */
internal fun isSignedInDiscordUrl(url: String?): Boolean {
    if (!isAllowedDiscordWebUrl(url)) return false
    val path = runCatching { java.net.URI(url ?: return false).path?.lowercase() }.getOrNull() ?: return false
    return path == "/app" ||
        path.startsWith("/app/") ||
        path == "/channels" ||
        path.startsWith("/channels/") ||
        path == "/store" ||
        path.startsWith("/store/") ||
        path == "/library" ||
        path.startsWith("/library/") ||
        path == "/activity" ||
        path.startsWith("/activity/")
}

/**
 * In-app Discord sign-in for Rich Presence.
 *
 * Loads discord.com/login and lets the real page handle authentication — 2FA,
 * passkeys, the lot. Once the page leaves the sign-in flow this starts lifting
 * the session token out of it, handing it to [onTokenCaptured] once.
 *
 * There is no OAuth scope that lets a third party set a user's presence, so the
 * account's own token is the only credential that can do this. It goes straight
 * into the encrypted [AuthStore] and is never sent anywhere but Discord.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DiscordLoginScreen(
    onTokenCaptured: (token: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    val disposed = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var cancelRetryCallback by remember { mutableStateOf<(() -> Unit)?>(null) }
    val staleExpiredToken = remember {
        if (AppSettings.discordSessionExpired.value) {
            AppSettings.discordToken.value.takeIf { it.isNotBlank() }
        } else {
            null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            disposed.set(true)
            cancelRetryCallback?.invoke()
            cancelRetryCallback = null
        }
    }

    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { context ->
            WebView(context).apply {
                // Not cosmetic, and not redundant with the modifier above.
                // A WebView whose LayoutParams height is WRAP_CONTENT — which is
                // what Compose hands a bare view — makes Chromium set
                // force_zero_layout_height, so the *layout* viewport becomes 0
                // while the visual one stays correct. Discord sizes its entire
                // client off a `height: 100%` chain, so every box in it collapses
                // and the login form lays out to nothing: a fully populated DOM
                // that paints an empty screen, with no CSS able to fix it. The
                // YouTube login next door survives the same quirk only because
                // that page is ordinary document flow.
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )

                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.userAgentString = browserUserAgent(settings.userAgentString)

                var captured = false
                var clearedStaleStorage = false
                var attempts = 0
                var pendingRetry: Runnable? = null
                var inSignedInRoute = false

                fun cancelPendingRetry() {
                    pendingRetry?.let(::removeCallbacks)
                    pendingRetry = null
                }
                cancelRetryCallback = ::cancelPendingRetry

                fun harvestToken() {
                    if (captured || disposed.get()) return
                    cancelPendingRetry()
                    if (attempts >= MAX_TOKEN_ATTEMPTS) {
                        TrackLog.w(
                            "Discord",
                            "no fresh token in localStorage after $attempts tries",
                            about = null,
                        )
                        return
                    }
                    attempts++
                    evaluateJavascript(TOKEN_SNIPPET, null)
                }

                fun scheduleRetry() {
                    if (captured || disposed.get() || attempts >= MAX_TOKEN_ATTEMPTS) return
                    cancelPendingRetry()
                    val task = Runnable {
                        pendingRetry = null
                        harvestToken()
                    }
                    pendingRetry = task
                    postDelayed(task, TOKEN_RETRY_MS)
                }

                fun clearStaleLocalStorageIfNeeded(url: String?) {
                    if (disposed.get() || clearedStaleStorage || !isDiscordLoginUrl(url)) return
                    // Android WebView's WebStorage.deleteOrigin() does not reliably
                    // wipe HTML5 localStorage. Remove any stale expired token once
                    // /login has finished loading so post-2FA harvesting cannot grab
                    // an old dead token before Discord writes the fresh one.
                    evaluateJavascript(CLEAR_STALE_TOKEN_SNIPPET) { result ->
                        if (result == "\"ok\"") clearedStaleStorage = true
                    }
                }

                fun onNavigated(url: String?) {
                    if (disposed.get()) return
                    val signedIn = isSignedInDiscordUrl(url)
                    if (!signedIn) {
                        inSignedInRoute = false
                        cancelPendingRetry()
                        return
                    }
                    if (!inSignedInRoute) {
                        inSignedInRoute = true
                        attempts = 0
                    }
                    if (pendingRetry == null) harvestToken()
                }

                webViewClient = object : WebViewClient() {
                    @Deprecated("Deprecated in Java")
                    override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                        if (!isAllowedDiscordWebUrl(url)) return true
                        onNavigated(url)
                        return false
                    }

                    /**
                     * The one hook that also fires for `pushState`. Discord's
                     * client routes itself from the login form to the app without
                     * a real navigation, so [shouldOverrideUrlLoading] alone can
                     * miss the moment the token appears — and which URL it lands
                     * on differs between `/app` and `/channels/@me` depending on
                     * how the session was established.
                     */
                    override fun doUpdateVisitedHistory(
                        view: WebView?,
                        url: String?,
                        isReload: Boolean,
                    ) {
                        onNavigated(url)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        canGoBack = view?.canGoBack() == true
                        clearStaleLocalStorageIfNeeded(url)
                        onNavigated(url)
                    }
                }

                webChromeClient = object : QuietWebChromeClient() {
                    override fun onJsAlert(
                        view: WebView,
                        url: String,
                        message: String,
                        result: JsResult,
                    ): Boolean {
                        result.confirm()
                        if (captured || disposed.get()) return true
                        // Any page can call alert(). Only a Discord page, and
                        // only token-shaped payloads, may be captured. Never call
                        // REST /users/@me from OkHttp here — Discord's anti-hijack
                        // checks flag raw HTTP /users/@me probes and revoke the
                        // session; Gateway READY populates the profile instead.
                        if (!isAllowedDiscordWebUrl(view.url)) return true
                        val token = extractDiscordTokenCandidates(message)
                            .firstOrNull { it != staleExpiredToken }
                        if (token == null) {
                            if (isSignedInDiscordUrl(view.url)) scheduleRetry()
                            return true
                        }

                        captured = true
                        cancelPendingRetry()
                        TrackLog.d("Discord", "token captured after $attempts read(s)", about = null)
                        // Stop and blank the page before handing the token over so
                        // Discord's web client closes its own gateway socket before
                        // our native OkHttp socket connects, and doesn't flash up
                        // while the overlay tears down.
                        view.stopLoading()
                        view.loadUrl("about:blank")
                        view.visibility = View.GONE
                        onTokenCaptured(token)
                        return true
                    }
                }

                webView = this
                loadUrl("https://discord.com/login")
            }
        },
        onRelease = { view ->
            disposed.set(true)
            cancelRetryCallback?.invoke()
            cancelRetryCallback = null
            view.stopLoading()
            view.webChromeClient = WebChromeClient()
            view.webViewClient = WebViewClient()
            view.removeAllViews()
            view.destroy()
            if (webView === view) webView = null
        },
    )

    BackHandler(enabled = canGoBack) {
        webView?.goBack()
    }
}
