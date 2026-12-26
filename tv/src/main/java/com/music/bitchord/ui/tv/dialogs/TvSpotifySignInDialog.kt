package com.music.bitchord.ui.tv.dialogs

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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

private enum class SpotifySignInMode { Menu, WebOnTv, PhoneQr }

/**
 * Theme-matched Spotify connection dialog for TV Music+.
 * Supports:
 * 1. Direct TV Web Sign-In (auto-captures Spotify `sp_dc` session cookie on open.spotify.com)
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
            TvDialog(
                title = "Sign In to Spotify",
                message = "Sign in with your Spotify account below. TV Music+ connects automatically as soon as login finishes.",
                width = 680.dp,
                onDismissRequest = { mode = SpotifySignInMode.Menu },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(330.dp),
                ) {
                    AndroidView(
                        factory = { context ->
                            WebView(context).apply {
                                isFocusable = true
                                isFocusableInTouchMode = true
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.databaseEnabled = true
                                settings.userAgentString =
                                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
                                val cm = CookieManager.getInstance()
                                cm.setAcceptCookie(true)
                                cm.setAcceptThirdPartyCookies(this, true)
                                webViewClient = object : WebViewClient() {
                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        val cookies = cm.getCookie("https://open.spotify.com").orEmpty() +
                                            ";" + cm.getCookie("https://accounts.spotify.com").orEmpty()
                                        val match = Regex("""(?:^|;\s*)sp_dc=([^;]+)""").find(cookies)
                                        val captured = match?.groupValues?.getOrNull(1)?.trim()
                                        if (!captured.isNullOrBlank()) {
                                            AppSettings.setSpotifySpdcToken(captured)
                                            SpotifyTvRepository.requestSync()
                                            onDismiss()
                                        }
                                    }
                                }
                                loadUrl("https://accounts.spotify.com/en/login?continue=https%3A%2F%2Fopen.spotify.com%2F")
                                requestFocus()
                            }
                        },
                        onRelease = { webView ->
                            webView.stopLoading()
                            webView.loadUrl("about:blank")
                            webView.removeAllViews()
                            webView.destroy()
                        },
                        modifier = Modifier.fillMaxWidth().height(330.dp),
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                TvDialogButton(
                    text = "Back",
                    onClick = { mode = SpotifySignInMode.Menu },
                    modifier = Modifier.fillMaxWidth(),
                )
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
                                SpotifyTvRepository.requestSync()
                                onDismiss()
                            },
                        )
                        TvListRow(
                            title = "Sign Out of Spotify",
                            onClick = {
                                AppSettings.setSpotifySpdcToken("")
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
