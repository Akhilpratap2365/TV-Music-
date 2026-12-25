package com.music.bitchord.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.auth.QobuzAuth
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.sources.qobuz.QobuzClient
import com.music.bitchord.data.sources.qobuz.QobuzGeoBlockedException
import kotlinx.coroutines.launch

/**
 * Qobuz account management and sign-in dialog.
 *
 * Offers the two working sign-in methods:
 *  1. **Web sign-in** (official `play.qobuz.com` page — supports Email/Password, SSO & 2FA)
 *  2. **Auth Token** (+ optional expandable Advanced `app_id` / `app_secret`)
 *
 * Clearly surfaces Qobuz's regional availability requirement upfront so users
 * in unsupported countries know a VPN is needed for initial sign-in (and that
 * it is a Qobuz regional restriction rather than a ReChord bug).
 */
@Composable
internal fun QobuzAccountDialog(
    onDismiss: () -> Unit,
    onOpenWebLogin: () -> Unit,
) {
    val account by QobuzAuth.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var authToken by rememberSaveable { mutableStateOf("") }
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    var customAppId by rememberSaveable { mutableStateOf(QobuzAuth.appId.orEmpty()) }
    var customAppSecret by rememberSaveable { mutableStateOf(QobuzAuth.appSecret.orEmpty()) }
    var appSecretVisible by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val geoBlockedHint = stringResource(R.string.qobuz_geo_blocked_error)

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        modifier = Modifier.imePadding(),
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurface,
        title = {
            Text(
                text = stringResource(R.string.qobuz_account_title),
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (account.isSignedIn) {
                    Text(
                        text = account.displayName ?: "Qobuz",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    account.subscriptionLabel?.let { sub ->
                        Text(
                            text = sub,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!account.canStream) {
                        Text(
                            text = stringResource(R.string.qobuz_no_subscription_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Text(
                        text = stringResource(R.string.qobuz_priority_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = stringResource(R.string.qobuz_vpn_regional_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Button(
                        onClick = {
                            onDismiss()
                            onOpenWebLogin()
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        Text(
                            text = stringResource(R.string.qobuz_sign_in_web),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Text(
                        text = stringResource(R.string.qobuz_method_token),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = authToken,
                        onValueChange = {
                            authToken = it
                            errorMessage = null
                        },
                        label = { Text(stringResource(R.string.qobuz_token_label)) },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Text(
                        text = if (showAdvanced) {
                            stringResource(R.string.qobuz_hide_advanced)
                        } else {
                            stringResource(R.string.qobuz_show_advanced)
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clickable(enabled = !busy) { showAdvanced = !showAdvanced }
                            .padding(vertical = 4.dp),
                    )

                    if (showAdvanced) {
                        Text(
                            text = stringResource(R.string.qobuz_advanced_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = customAppId,
                            onValueChange = {
                                customAppId = it
                                errorMessage = null
                            },
                            label = { Text(stringResource(R.string.qobuz_app_id_label)) },
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = customAppSecret,
                            onValueChange = {
                                customAppSecret = it
                                errorMessage = null
                            },
                            label = { Text(stringResource(R.string.qobuz_app_secret_label)) },
                            singleLine = true,
                            enabled = !busy,
                            visualTransformation = if (appSecretVisible) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            trailingIcon = {
                                IconButton(
                                    onClick = { appSecretVisible = !appSecretVisible },
                                    enabled = !busy,
                                ) {
                                    Icon(
                                        imageVector = if (appSecretVisible) {
                                            Icons.Rounded.VisibilityOff
                                        } else {
                                            Icons.Rounded.Visibility
                                        },
                                        contentDescription = stringResource(
                                            if (appSecretVisible) R.string.hide_password else R.string.show_password,
                                        ),
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    if (busy) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    errorMessage?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (account.isSignedIn) {
                TextButton(
                    onClick = {
                        QobuzAuth.signOut()
                        SourceRegistry.onQobuzAuthChanged(signedIn = false)
                        onDismiss()
                    },
                ) {
                    Text(
                        text = stringResource(R.string.sign_out),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            } else {
                val canSubmit = !busy && authToken.isNotBlank()
                TextButton(
                    enabled = canSubmit,
                    onClick = {
                        busy = true
                        errorMessage = null
                        val manualAppId = customAppId.trim().takeIf { it.isNotEmpty() }
                        val manualAppSecret = customAppSecret.trim().takeIf { it.isNotEmpty() }
                        scope.launch {
                            val client = QobuzClient()
                            try {
                                val cleanToken = QobuzClient.normalizeAuthToken(authToken)
                                    ?: throw IllegalStateException("Please enter a valid Qobuz auth token.")
                                val user = client.verifySession(
                                    userAuthToken = cleanToken,
                                    customAppId = manualAppId,
                                    customAppSecret = manualAppSecret,
                                )
                                QobuzAuth.saveSession(
                                    userAuthToken = cleanToken,
                                    userId = user.id.takeIf { it > 0L }?.toString(),
                                    displayName = user.bestName,
                                    subscriptionLabel = user.subscriptionLabel,
                                    canStream = user.canStreamFullTracks,
                                    appId = manualAppId,
                                    appSecret = manualAppSecret,
                                )
                                SourceRegistry.onQobuzAuthChanged(signedIn = true)
                                onDismiss()
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: QobuzGeoBlockedException) {
                                errorMessage = e.message?.takeIf { it.isNotBlank() } ?: geoBlockedHint
                            } catch (e: Exception) {
                                errorMessage = e.message ?: "Could not sign in to Qobuz"
                            } finally {
                                client.release()
                                busy = false
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.sign_in))
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !busy,
                onClick = onDismiss,
            ) {
                Text(stringResource(R.string.close))
            }
        },
    )
}
