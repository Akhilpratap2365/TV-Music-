package com.music.bitchord.wear.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.Text
import com.music.bitchord.wear.R
import com.music.bitchord.wear.data.NowPlaying
import com.music.bitchord.wear.data.PhoneLink

/**
 * Love, shuffle, repeat and the output, in the state each is in on the phone,
 * round a button back to the player. Love only where the phone offers it; the
 * other three then share the screen between them.
 */
@Composable
fun ControlsScreen(
    np: NowPlaying,
    onWatch: Boolean,
    onLike: () -> Unit,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    onOpenOutput: () -> Unit,
    onPlayer: () -> Unit,
) {
    val shape = LocalWatchShape.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val count = if (np.canLike) 4 else 3
        val slots = remember(maxWidth, maxHeight, shape, count) {
            controlsLayout(maxWidth.value, maxHeight.value, shape, count)
        }
        val glyph = min(maxWidth, maxHeight) * 0.105f
        val after = if (np.canLike) 1 else 0

        if (np.canLike) {
            Control(
                slot = slots[0],
                icon = if (np.liked) R.drawable.ic_heart_filled else R.drawable.ic_heart,
                label = stringResource(if (np.liked) R.string.loved else R.string.love),
                state = null,
                iconSize = glyph,
                active = np.liked,
                onClick = onLike,
            )
        }
        Control(
            slot = slots[after],
            icon = R.drawable.ic_shuffle,
            label = stringResource(R.string.shuffle),
            state = stringResource(if (np.shuffle) R.string.on else R.string.off),
            iconSize = glyph,
            active = np.shuffle,
            onClick = onShuffle,
        )
        Control(
            slot = slots[after + 1],
            icon = R.drawable.ic_repeat,
            label = stringResource(R.string.repeat),
            state = stringResource(
                when (np.repeatMode) {
                    PhoneLink.REPEAT_ALL -> R.string.repeat_all
                    PhoneLink.REPEAT_ONE -> R.string.repeat_one
                    else -> R.string.repeat_off
                },
            ),
            iconSize = glyph,
            active = np.repeatMode != PhoneLink.REPEAT_OFF,
            badge = if (np.repeatMode == PhoneLink.REPEAT_ONE) "1" else null,
            onClick = onRepeat,
        )
        Control(
            slot = slots[after + 2],
            icon = if (onWatch) R.drawable.ic_watch else R.drawable.ic_phone,
            label = stringResource(R.string.output),
            state = stringResource(if (onWatch) R.string.this_watch else R.string.on_phone_output),
            iconSize = glyph,
            onClick = onOpenOutput,
        )

        val ink = LocalInk.current
        Box(
            Modifier
                .align(Alignment.Center)
                .size((CENTRE_BUTTON * 2f).dp)
                .clip(CircleShape)
                .background(ink.copy(alpha = InkAlpha.FILL_PRESSED))
                .clickable(role = Role.Button, onClick = onPlayer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_music_note),
                contentDescription = stringResource(R.string.back_to_player),
                tint = ink,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun Control(
    slot: ControlSlot,
    @DrawableRes icon: Int,
    label: String,
    state: String?,
    iconSize: Dp,
    onClick: () -> Unit,
    active: Boolean = false,
    badge: String? = null,
) {
    CurvedButton(slot = slot, label = label, state = state, active = active, onClick = onClick) { tint ->
        // The button has already said all this.
        Column(Modifier.clearAndSetSemantics {}, horizontalAlignment = Alignment.CenterHorizontally) {
            Box(contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(iconSize))
                if (badge != null) {
                    Text(badge, style = WearType.caption.copy(fontSize = WearType.caption.fontSize * 0.8f), color = tint)
                }
            }
            Text(
                text = label,
                style = WearType.caption,
                color = if (active) tint else Color.White.copy(alpha = 0.92f),
                maxLines = 1,
            )
        }
    }
}
