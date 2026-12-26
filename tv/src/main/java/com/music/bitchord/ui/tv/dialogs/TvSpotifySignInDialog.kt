package com.music.bitchord.ui.tv.dialogs

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.music.bitchord.data.canvas.SpotifyToken
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.spotify.SpotifyTvRepository
import com.music.bitchord.ui.tv.auth.TvAuthServer
import com.music.bitchord.ui.tv.auth.TvQrCodeView
import com.music.bitchord.ui.tv.components.TvActivityIndicator
import com.music.bitchord.ui.tv.components.TvDialog
import com.music.bitchord.ui.tv.components.TvDialogButton
import com.music.bitchord.ui.tv.components.TvListRow
import com.music.bitchord.ui.tv.components.tvInitialFocus
import com.music.bitchord.ui.tv.theme.TvGlass
import com.music.bitchord.ui.tv.theme.TvType
import android.os.Message
import com.music.bitchord.auth.clearSpotifyWebSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.concurrent.atomic.AtomicBoolean

private enum class SpotifySignInMode { Menu, WebOnTv, PhoneQr }

private const val SPOTIFY_LOGIN_URL =
    "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"

private val SPOTIFY_LOGIN_HOST_SUFFIXES = listOf(
    "spotify.com",
    "spotifycdn.com",
    "scdn.co",
    "google.com",
    "gstatic.com",
    "googleusercontent.com",
    "googleapis.com",
    "recaptcha.net",
    "challenges.cloudflare.com",
    "facebook.com",
    "fbcdn.net",
    "apple.com",
    "icloud.com",
)

private fun isAllowedSpotifyLoginHost(uri: Uri?): Boolean {
    if (uri?.scheme != "https") return false
    val host = uri.host?.lowercase() ?: return false
    return SPOTIFY_LOGIN_HOST_SUFFIXES.any { host == it || host.endsWith(".$it") }
}

private fun cleanSpotifyWebUserAgent(platformUa: String?): String {
    val raw = platformUa.orEmpty()
    if (raw.isBlank()) {
        return "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
    return raw
        .replace("; wv", "")
        .replace(Regex("""Version/\d+\.\d+\s+"""), "")
        .trim()
}

/**
 * Theme-matched Spotify connection dialog for TV Music+.
 * Supports:
 * 1. Direct TV Web Sign-In (full-screen solid-surface WebView that auto-captures Spotify `sp_dc`)
 * 2. Phone QR Connect over local Wi-Fi via TvAuthServer `/spotify` (zero typing on TV remote)
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TvSpotifySignInDialog(
    onDismiss: () -> Unit,
) {
    val savedToken by AppSettings.spotifySpdcToken.collectAsState()
    var mode by remember { mutableStateOf(SpotifySignInMode.Menu) }

    when (mode) {
        SpotifySignInMode.WebOnTv -> {
            var loadProgress by remember { mutableIntStateOf(0) }
            var activeWebView by remember { mutableStateOf<WebView?>(null) }
            val capturedOnce = remember { AtomicBoolean(false) }

            // Poll Spotify cookies every 1.5s while the WebView is open so sp_dc is captured
            // the instant login succeeds (even before open.spotify.com finishes redirecting).
            LaunchedEffect(Unit) {
                val cm = CookieManager.getInstance()
                while (isActive) {
                    delay(1_500L)
                    cm.flush()
                    val cookies = listOf(
                        "https://open.spotify.com",
                        "https://accounts.spotify.com",
                        "https://www.spotify.com",
                        "https://spotify.com",
                    ).joinToString(";") { cm.getCookie(it).orEmpty() }
                    val captured = Regex("""(?:^|;\s*)sp_dc=([^;]+)""").find(cookies)
                        ?.groupValues?.getOrNull(1)?.trim()
                    if (!captured.isNullOrBlank() && capturedOnce.compareAndSet(false, true)) {
                        activeWebView?.visibility = View.GONE
                        AppSettings.setSpotifySpdcToken(captured)
                        SpotifyToken.invalidate()
                        SpotifyTvRepository.requestSync()
                        onDismiss()
                        break
                    }
                }
            }

            Dialog(
                onDismissRequest = { mode = SpotifySignInMode.Menu },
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
                                text = "Sign In to Spotify",
                                style = TvType.Title,
                                color = Color.White,
                            )
                            Text(
                                text = "Sign in below — TV Music+ connects automatically once Spotify opens.",
                                style = TvType.Caption,
                                color = TvGlass.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            TvDialogButton(
                                text = "Reset",
                                onClick = {
                                    clearSpotifyWebSession()
                                    activeWebView?.loadUrl(SPOTIFY_LOGIN_URL)
                                },
                            )
                            TvDialogButton(
                                text = "Back",
                                onClick = { mode = SpotifySignInMode.Menu },
                            )
                        }
                    }

                    if (loadProgress in 1..99) {
                        LinearProgressIndicator(
                            progress = { loadProgress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp),
                            color = Color(0xFF1DB954),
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
                                settings.userAgentString = cleanSpotifyWebUserAgent(settings.userAgentString)

                                val cm = CookieManager.getInstance()
                                cm.setAcceptCookie(true)
                                cm.setAcceptThirdPartyCookies(this, true)

                                fun tryCaptureSpdc(view: WebView?) {
                                    if (capturedOnce.get()) return
                                    cm.flush()
                                    val cookies = listOf(
                                        "https://open.spotify.com",
                                        "https://accounts.spotify.com",
                                        "https://www.spotify.com",
                                    ).joinToString(";") { cm.getCookie(it).orEmpty() }
                                    val match = Regex("""(?:^|;\s*)sp_dc=([^;]+)""").find(cookies)
                                    val captured = match?.groupValues?.getOrNull(1)?.trim()
                                    if (!captured.isNullOrBlank() && capturedOnce.compareAndSet(false, true)) {
                                        view?.visibility = View.GONE
                                        AppSettings.setSpotifySpdcToken(captured)
                                        SpotifyToken.invalidate()
                                        SpotifyTvRepository.requestSync()
                                        onDismiss()
                                    }
                                }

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
                                                    if (isAllowedSpotifyLoginHost(request.url)) {
                                                        parent.loadUrl(request.url.toString())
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
                                    ): Boolean = !isAllowedSpotifyLoginHost(request.url)

                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        super.onPageStarted(view, url, favicon)
                                        tryCaptureSpdc(view)
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        loadProgress = 100
                                        tryCaptureSpdc(view)
                                    }

                                    override fun doUpdateVisitedHistory(
                                        view: WebView?,
                                        url: String?,
                                        isReload: Boolean,
                                    ) {
                                        super.doUpdateVisitedHistory(view, url, isReload)
                                        tryCaptureSpdc(view)
                                    }
                                }

                                activeWebView = this
                                loadUrl(SPOTIFY_LOGIN_URL)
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

        SpotifySignInMode.PhoneQr -> {
            val context = LocalContext.current
            val endpoint by TvAuthServer.endpoint.collectAsState()
            val spotifyUrl = remember(endpoint) {
                endpoint?.let { ep -> TvAuthServer.buildSpotifyUrl(ep.ip, ep.port, ep.pairingToken) }
            }
            LaunchedEffect(Unit) {
                TvAuthServer.ensureStarted(context = context)
            }
            LaunchedEffect(savedToken) {
                if (savedToken.isNotBlank()) {
                    SpotifyToken.invalidate()
                    SpotifyTvRepository.requestSync()
                    onDismiss()
                }
            }

            TvDialog(
                title = "Connect Spotify from Phone",
                message = "Scan this QR code on your phone (same Wi-Fi) to paste your Spotify sp_dc session token.",
                width = 576.dp,
                onDismissRequest = { mode = SpotifySignInMode.Menu },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(164.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (spotifyUrl != null) {
                            TvQrCodeView(content = spotifyUrl, size = 148.dp)
                        } else {
                            TvActivityIndicator(color = Color.Black)
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "1. Connect your phone to the same Wi-Fi as this TV.",
                            style = TvType.Callout,
                            color = TvGlass.TextPrimary,
                        )
                        Text(
                            text = "2. Scan the QR code (or open the address below in your browser).",
                            style = TvType.Callout,
                            color = TvGlass.TextPrimary,
                        )
                        Text(
                            text = "3. Paste your Spotify sp_dc cookie to sync playlists, Liked Songs & suggestions.",
                            style = TvType.Callout,
                            color = TvGlass.TextPrimary,
                        )
                        if (endpoint != null) {
                            Text(
                                text = "http://${endpoint!!.ip}:${endpoint!!.port}/spotify",
                                style = TvType.Caption,
                                color = TvGlass.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(18.dp))
                TvDialogButton(
                    text = "Back",
                    onClick = { mode = SpotifySignInMode.Menu },
                    initialFocus = true,
                )
            }
        }

        SpotifySignInMode.Menu -> {
            TvDialog(
                title = "Spotify",
                message = if (savedToken.isNotBlank()) {
                    "Connected — your Spotify playlists, Liked Songs, recently played, and suggestions sync automatically."
                } else {
                    "Sign in to load your Spotify playlists, Liked Songs, recently played, and personalized suggestions."
                },
                width = 540.dp,
                onDismissRequest = onDismiss,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvListRow(
                        title = "Sign In on TV",
                        trailingIcon = Icons.Rounded.Tv,
                        modifier = Modifier.tvInitialFocus(),
                        onClick = { mode = SpotifySignInMode.WebOnTv },
                    )
                    TvListRow(
                        title = "Connect with Phone (QR)",
                        trailingIcon = Icons.Rounded.PhoneAndroid,
                        onClick = { mode = SpotifySignInMode.PhoneQr },
                    )
                    if (savedToken.isNotBlank()) {
                        TvListRow(
                            title = "Sync Now",
                            trailingIcon = Icons.Rounded.Sync,
                            onClick = {
                                SpotifyToken.invalidate()
                                SpotifyTvRepository.requestSync()
                                onDismiss()
                            },
                        )
                        TvListRow(
                            title = "Sign Out of Spotify",
                            onClick = {
                                AppSettings.setSpotifySpdcToken("")
                                clearSpotifyWebSession()
                                SpotifyToken.invalidate()
                                onDismiss()
                            },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
                TvDialogButton(text = "Done", onClick = onDismiss)
            }
        }
    }
}
