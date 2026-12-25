package com.music.bitchord.wear.data

import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.music.bitchord.wear.playback.Speaker
import com.music.bitchord.wear.WearProtocol as P

/**
 * What the phone sends while this app may be closed: its sound, when this watch is
 * the speaker, and the settings' questions and updates.
 *
 * Nothing here puts an icon on the watch face. The system's own now-playing entry
 * carries this app's logo and opens [com.music.bitchord.wear.WearActivity], which the
 * manifest declares as the player; one of our own was a second entry for the same song.
 */
class NowPlayingListener : WearableListenerService() {

    /** The phone driving this watch as its speaker — see [Speaker]. */
    override fun onMessageReceived(event: MessageEvent) {
        val path = event.path ?: return
        when {
            path == P.PATH_WATCH_INFO_REQUEST -> SelfUpdate.publishInfo(this)
            path.startsWith(P.PATH_SPEAKER + "/") -> Speaker.handle(this, path.substringAfterLast('/'), event.data)
        }
    }

    /** A newer build of this app, sent by the phone's "BitChord for Wear OS" settings. */
    override fun onChannelOpened(channel: ChannelClient.Channel) {
        if (channel.path == P.PATH_APK) SelfUpdate.receive(this, channel)
    }

    /** Play services has finished writing what [SelfUpdate.receive] asked it for. */
    override fun onInputClosed(channel: ChannelClient.Channel, closeReason: Int, appSpecificErrorCode: Int) {
        if (channel.path == P.PATH_APK) SelfUpdate.onReceived(this, channel, closeReason)
    }
}
