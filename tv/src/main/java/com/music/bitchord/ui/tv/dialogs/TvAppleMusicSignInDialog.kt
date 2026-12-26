package com.music.bitchord.ui.tv.dialogs

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import android.webkit.WebSettings
import android.webkit.WebResourceRequest
import android.webkit.WebChromeClient
import android.view.ViewGroup
import android.view.View
import android.net.Uri
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.music.bitchord.data.apple.AppleMusicTvRepository
import com.music.bitchord.data.settings.TvSettings
import com.music.bitchord.ui.tv.auth.TvAuthServer
import com.music.bitchord.ui.tv.auth.TvQrCodeView
import com.music.bitchord.ui.tv.components.TvDialog
import com.music.bitchord.ui.tv.components.TvDialogButton
import com.music.bitchord.ui.tv.components.TvListRow
import com.music.bitchord.ui.tv.components.tvInitialFocus
import com.music.bitchord.ui.tv.theme.TvGlass
import com.music.bitchord.ui.tv.theme.TvType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.ServerSocket
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicBoolean
import android.os.Message
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private enum class AppleSignInMode { Menu, WebOnTv, PhoneQr }

private val StorefrontPresets = listOf(
    "in" to "India (IN)",
    "us" to "United States (US)",
    "gb" to "United Kingdom (GB)",
    "ca" to "Canada (CA)",
    "au" to "Australia (AU)",
    "jp" to "Japan (JP)",
)

/**
 * Theme-matched Apple Music connection dialog for TV Music+.
 * Supports:
 * 1. Direct TV Web Sign-In (auto-captures Apple Music session cookie on music.apple.com)
 * 2. Phone QR Connect over local Wi-Fi (zero typing on TV remote)
 * 3. D-pad Storefront / Region selector
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TvAppleMusicSignInDialog(
    onDismiss: () -> Unit,
) {
    val savedToken by TvSettings.appleMusicUserToken.collectAsState()
    val savedStorefront by TvSettings.appleMusicStorefront.collectAsState()
    var mode by remember { mutableStateOf(AppleSignInMode.Menu) }
    var storefrontCode by remember(savedStorefront) { mutableStateOf(savedStorefront.ifBlank { "in" }) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val currentStorefrontLabel = StorefrontPresets.firstOrNull { it.first.equals(storefrontCode, ignoreCase = true) }?.second
        ?: storefrontCode.uppercase()

    when (mode) {
        AppleSignInMode.WebOnTv -> {
            var loadProgress by remember { mutableIntStateOf(0) }
            var activeWebView by remember { mutableStateOf<WebView?>(null) }
            val capturedOnce = remember { AtomicBoolean(false) }

            // Poll Apple Music cookies & localStorage every 1.5s while the WebView is open
            // so media-user-token is captured the moment Apple ID sign-in finishes.
            LaunchedEffect(Unit) {
                val cm = CookieManager.getInstance()
                while (isActive) {
                    delay(1_500L)
                    cm.flush()
                    val cookies = listOf(
                        "https://music.apple.com",
                        "https://amp-api.music.apple.com",
                        "https://apple.com",
                    ).joinToString(";") { cm.getCookie(it).orEmpty() }
                    val captured = Regex("""(?:^|;\s*)media-user-token=([^;]+)""").find(cookies)
                        ?.groupValues?.getOrNull(1)?.trim()
                    if (!captured.isNullOrBlank() && capturedOnce.compareAndSet(false, true)) {
                        activeWebView?.visibility = View.GONE
                        TvSettings.setAppleMusicAuth(captured, storefrontCode)
                        AppleMusicTvRepository.requestSync()
                        onDismiss()
                        break
                    }
                    activeWebView?.evaluateJavascript(
                        "(function(){try{return localStorage.getItem('music.ampwebplay.media-user-token')||'';}catch(e){return '';}})()",
                    ) { raw ->
                        val cleaned = raw?.trim()?.trim('"')?.takeIf { it.length > 20 && it != "null" }
                        if (!cleaned.isNullOrBlank() && capturedOnce.compareAndSet(false, true)) {
                            activeWebView?.visibility = View.GONE
                            TvSettings.setAppleMusicAuth(cleaned, storefrontCode)
                            AppleMusicTvRepository.requestSync()
                            onDismiss()
                        }
                    }
                }
            }

            Dialog(
                onDismissRequest = { mode = AppleSignInMode.Menu },
                properties = DialogProperties(usePlatformDefaultWidth = false),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF121212)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF181818))
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Sign In to Apple Music",
                                style = TvType.Title,
                                color = Color.White,
                            )
                            Text(
                                text = "Sign in with your Apple Account below — TV Music+ connects automatically when done.",
                                style = TvType.Caption,
                                color = TvGlass.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TvDialogButton(
                            text = "Back",
                            onClick = { mode = AppleSignInMode.Menu },
                        )
                    }

                    if (loadProgress in 1..99) {
                        LinearProgressIndicator(
                            progress = { loadProgress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp),
                            color = Color(0xFFFA2D48),
                            trackColor = Color(0xFF282828),
                        )
                    }

                    AndroidView(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        factory = { context ->
                            WebView(context).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                                setBackgroundColor(0xFF121212.toInt())
                                isFocusable = true
                                isFocusableInTouchMode = true
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.databaseEnabled = true
                                settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                settings.useWideViewPort = true
                                settings.loadWithOverviewMode = true
                                settings.javaScriptCanOpenWindowsAutomatically = true
                                settings.setSupportMultipleWindows(true)
                                val baseUa = settings.userAgentString.orEmpty()
                                settings.userAgentString = baseUa
                                    .replace("; wv", "")
                                    .replace(Regex("""Version/\d+\.\d+\s+"""), "")
                                    .trim()
                                    .ifBlank {
                                        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                                    }

                                val cm = CookieManager.getInstance()
                                cm.setAcceptCookie(true)
                                cm.setAcceptThirdPartyCookies(this, true)

                                fun tryCaptureAppleToken(view: WebView?) {
                                    if (capturedOnce.get()) return
                                    cm.flush()
                                    val cookies = listOf(
                                        "https://music.apple.com",
                                        "https://amp-api.music.apple.com",
                                    ).joinToString(";") { cm.getCookie(it).orEmpty() }
                                    val match = Regex("""(?:^|;\s*)media-user-token=([^;]+)""").find(cookies)
                                    val captured = match?.groupValues?.getOrNull(1)?.trim()
                                    if (!captured.isNullOrBlank() && capturedOnce.compareAndSet(false, true)) {
                                        view?.visibility = View.GONE
                                        TvSettings.setAppleMusicAuth(captured, storefrontCode)
                                        AppleMusicTvRepository.requestSync()
                                        onDismiss()
                                    }
                                }

                                val allowedSuffixes = listOf("apple.com", "icloud.com", "mzstatic.com", "cdn-apple.com")
                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        loadProgress = newProgress
                                    }

                                    override fun onCreateWindow(
                                        view: WebView?,
                                        isDialog: Boolean,
                                        isUserGesture: Boolean,
                                        resultMsg: Message?,
                                    ): Boolean {
                                        val parent = view ?: return false
                                        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                        val popup = WebView(parent.context).apply {
                                            webViewClient = object : WebViewClient() {
                                                override fun shouldOverrideUrlLoading(
                                                    popupView: WebView,
                                                    request: WebResourceRequest,
                                                ): Boolean {
                                                    val u = request.url
                                                    val host = u?.host?.lowercase().orEmpty()
                                                    if (u?.scheme == "https" && allowedSuffixes.any { host == it || host.endsWith(".$it") }) {
                                                        parent.loadUrl(u.toString())
                                                    }
                                                    popupView.destroy()
                                                    return true
                                                }
                                            }
                                        }
                                        transport.webView = popup
                                        resultMsg.sendToTarget()
                                        return true
                                    }
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView,
                                        request: WebResourceRequest,
                                    ): Boolean {
                                        val uri: Uri? = request.url
                                        if (uri?.scheme != "https") return true
                                        val host = uri.host?.lowercase() ?: return true
                                        return allowedSuffixes.none { host == it || host.endsWith(".$it") }
                                    }

                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        super.onPageStarted(view, url, favicon)
                                        tryCaptureAppleToken(view)
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        loadProgress = 100
                                        tryCaptureAppleToken(view)
                                    }

                                    override fun doUpdateVisitedHistory(
                                        view: WebView?,
                                        url: String?,
                                        isReload: Boolean,
                                    ) {
                                        super.doUpdateVisitedHistory(view, url, isReload)
                                        tryCaptureAppleToken(view)
                                    }
                                }
                                activeWebView = this
                                loadUrl("https://music.apple.com/login")
                                requestFocus()
                            }
                        },
                        onRelease = { webView ->
                            webView.stopLoading()
                            webView.loadUrl("about:blank")
                            webView.removeAllViews()
                            webView.destroy()
                        },
                    )
                }
            }
        }

        AppleSignInMode.PhoneQr -> {
            TvApplePhoneQrDialog(
                storefrontCode = storefrontCode,
                onConnected = { token, sf ->
                    TvSettings.setAppleMusicAuth(token, sf.ifBlank { storefrontCode })
                    AppleMusicTvRepository.requestSync()
                    onDismiss()
                },
                onBack = { mode = AppleSignInMode.Menu },
            )
        }

        AppleSignInMode.Menu -> {
            TvDialog(
                title = "Apple Music",
                message = if (savedToken.isNotBlank()) {
                    "Connected to Apple Music. Your playlists and favorites auto-sync whenever you open TV Music+."
                } else {
                    "Connect your Apple Music account to auto-sync your playlists and favorites, or browse the full catalog anytime."
                },
                width = 560.dp,
                onDismissRequest = onDismiss,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TvListRow(
                        title = if (savedToken.isNotBlank()) "Re-Sign In on This TV" else "Sign In on This TV",
                        subtitle = "Sign in at music.apple.com — auto-connects when done.",
                        leadingIcon = Icons.Rounded.Tv,
                        modifier = Modifier.tvInitialFocus(),
                        onClick = { mode = AppleSignInMode.WebOnTv },
                    )
                    TvListRow(
                        title = "Connect Using Your Phone (QR)",
                        subtitle = "Scan a QR code on the same Wi-Fi — no typing on TV.",
                        leadingIcon = Icons.Rounded.PhoneAndroid,
                        onClick = { mode = AppleSignInMode.PhoneQr },
                    )
                    TvListRow(
                        title = "Apple Music Region",
                        subtitle = "Select to change storefront charts & catalog.",
                        value = currentStorefrontLabel,
                        leadingIcon = Icons.Rounded.Public,
                        onClick = {
                            val idx = StorefrontPresets.indexOfFirst { it.first.equals(storefrontCode, ignoreCase = true) }
                            val next = StorefrontPresets[(idx + 1) % StorefrontPresets.size].first
                            storefrontCode = next
                            TvSettings.setAppleMusicAuth(savedToken, next)
                            AppleMusicTvRepository.requestSync()
                            statusMessage = "Region set to ${next.uppercase()}."
                        },
                    )

                    statusMessage?.let { msg ->
                        Text(
                            text = msg,
                            style = TvType.Caption,
                            color = TvGlass.TextPrimary,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (savedToken.isNotBlank()) {
                            TvDialogButton(
                                text = "Sync Now",
                                onClick = {
                                    AppleMusicTvRepository.requestSync()
                                    statusMessage = "Syncing Apple Music playlists & favorites…"
                                },
                                modifier = Modifier.weight(1f),
                            )
                            TvDialogButton(
                                text = "Sign Out",
                                onClick = {
                                    TvSettings.clearAppleMusicAuth()
                                    statusMessage = "Signed out of Apple Music."
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        TvDialogButton(
                            text = "Close",
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TvApplePhoneQrDialog(
    storefrontCode: String,
    onConnected: (token: String, storefront: String) -> Unit,
    onBack: () -> Unit,
) {
    var qrUrl by remember { mutableStateOf<String?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val running = remember { AtomicBoolean(false) }
    var serverSocket by remember { mutableStateOf<ServerSocket?>(null) }

    LaunchedEffect(Unit) {
        val started = withContext(Dispatchers.IO) {
            val ip = TvAuthServer.getLocalIpAddress() ?: return@withContext null
            runCatching {
                val sock = ServerSocket(0)
                sock to "http://$ip:${sock.localPort}/"
            }.getOrNull()
        }
        if (started == null) {
            errorMsg = "Could not find TV Wi-Fi address. Make sure your TV is connected to Wi-Fi."
            return@LaunchedEffect
        }
        val (sock, url) = started
        serverSocket = sock
        qrUrl = url
        running.set(true)

        withContext(Dispatchers.IO) {
            while (running.get() && !sock.isClosed) {
                val client = runCatching { sock.accept() }.getOrNull() ?: break
                launch {
                    runCatching {
                        client.soTimeout = 10_000
                        val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                        val requestLine = reader.readLine() ?: return@runCatching
                        var contentLength = 0
                        var headerLines = 0
                        while (headerLines++ < 64) {
                            val line = reader.readLine() ?: break
                            if (line.isBlank()) break
                            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                            }
                        }
                        val out = PrintWriter(client.getOutputStream(), true)
                        if (requestLine.startsWith("POST ")) {
                            val bodyChars = CharArray(contentLength.coerceIn(0, 16_384))
                            var readTotal = 0
                            while (readTotal < bodyChars.size) {
                                val r = reader.read(bodyChars, readTotal, bodyChars.size - readTotal)
                                if (r <= 0) break
                                readTotal += r
                            }
                            val body = String(bodyChars, 0, readTotal)
                            val params = body.split("&").associate { pair ->
                                val k = URLDecoder.decode(pair.substringBefore("=", ""), "UTF-8")
                                val v = URLDecoder.decode(pair.substringAfter("=", ""), "UTF-8")
                                k to v
                            }
                            val token = params["token"].orEmpty().trim()
                            val sf = params["sf"].orEmpty().trim().ifBlank { storefrontCode }
                            val html = if (token.isNotBlank()) {
                                "<html><body style='background:#0a0a0c;color:#fff;font-family:sans-serif;text-align:center;padding:48px'><h2>Connected to TV Music+</h2><p>Your Apple Music playlists &amp; favorites are now syncing on your TV.</p></body></html>"
                            } else {
                                "<html><body style='background:#0a0a0c;color:#fff;font-family:sans-serif;text-align:center;padding:48px'><h2>Missing Token</h2><p>Please go back and paste your Apple Music token.</p></body></html>"
                            }
                            out.print("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\n\r\n$html")
                            out.flush()
                            if (token.isNotBlank()) {
                                running.set(false)
                                runCatching { sock.close() }
                                withContext(Dispatchers.Main) {
                                    onConnected(token, sf)
                                }
                            }
                        } else {
                            val html = buildApplePhonePage(storefrontCode)
                            out.print("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\n\r\n$html")
                            out.flush()
                        }
                    }
                    runCatching { client.close() }
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            running.set(false)
            runCatching { serverSocket?.close() }
        }
    }

    TvDialog(
        title = "Connect Apple Music from Phone",
        message = "Scan this QR code with your phone on the same Wi-Fi network to connect Apple Music without typing on your TV.",
        width = 560.dp,
        onDismissRequest = onBack,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val url = qrUrl
            if (url != null) {
                TvQrCodeView(content = url, size = 164.dp)
                Text(
                    text = url,
                    style = TvType.Caption,
                    color = TvGlass.TextSecondary,
                    textAlign = TextAlign.Center,
                )
            } else {
                Text(
                    text = errorMsg ?: "Starting local Wi-Fi bridge…",
                    style = TvType.Callout,
                    color = TvGlass.TextSecondary,
                    textAlign = TextAlign.Center,
                )
            }
            TvDialogButton(
                text = "Back",
                onClick = onBack,
                modifier = Modifier.fillMaxWidth().tvInitialFocus(),
            )
        }
    }
}

private fun buildApplePhonePage(defaultSf: String): String = """
<!doctype html>
<html>
<head>
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>TV Music+ • Connect Apple Music</title>
<style>
body{background:#09090b;color:#f5f5f7;font-family:-apple-system,BlinkMacSystemFont,sans-serif;margin:0;padding:24px;}
.card{max-width:440px;margin:0 auto;background:#16161a;border:1px solid rgba(255,255,255,.12);border-radius:18px;padding:22px;}
h1{font-size:21px;margin:0 0 8px;}
p,li{color:#b0b0b8;font-size:14px;line-height:1.5;}
input,select{width:100%;box-sizing:border-box;padding:12px;border-radius:10px;border:1px solid rgba(255,255,255,.18);background:#0d0d10;color:#fff;font-size:14px;margin:8px 0 14px;}
button{width:100%;padding:13px;border:0;border-radius:12px;background:#fa2d48;color:#fff;font-weight:700;font-size:15px;}
</style>
</head>
<body>
<div class="card">
<h1>Connect Apple Music to TV Music+</h1>
<p>Paste your Apple Music <code>media-user-token</code> below and tap Connect. Your TV will immediately sync all your playlists &amp; favorites.</p>
<form method="POST" action="/">
<label>Media-User-Token</label>
<input name="token" placeholder="Paste media-user-token cookie value" required>
<label>Region</label>
<select name="sf">
<option value="in"${if (defaultSf == "in") " selected" else ""}>India (IN)</option>
<option value="us"${if (defaultSf == "us") " selected" else ""}>United States (US)</option>
<option value="gb"${if (defaultSf == "gb") " selected" else ""}>United Kingdom (GB)</option>
<option value="ca"${if (defaultSf == "ca") " selected" else ""}>Canada (CA)</option>
<option value="au"${if (defaultSf == "au") " selected" else ""}>Australia (AU)</option>
<option value="jp"${if (defaultSf == "jp") " selected" else ""}>Japan (JP)</option>
</select>
<button type="submit">Connect to TV</button>
</form>
</div>
</body>
</html>
""".trimIndent()
