# ReChord for Wear OS

A watch remote for the ReChord phone app: now playing over the player's mesh
backdrop, drawn in the colour the phone's player takes from the cover, with the
phone's volume on the crown or bezel, an always-on player, and an Output picker
covering the phone's outputs and **this watch**.

Three pages, one above the other, drawn to the outline of the screen (round,
square or tall) with one gap between everything:

| Page | Get there | What it has |
| --- | --- | --- |
| Controls | swipe down, or the sliders button | Love where the phone offers it, shuffle, repeat, Output |
| Player | where it opens | play/pause on the cover, skip, Love, progress round the edge |
| Queue | swipe up, or the queue button | the song playing, what is next, then what was played |

On the player, slide the cover sideways to move through the song; hold it first
for finer steps. The bezel or crown is the volume: up the right side is louder,
down is quieter. Tap the level while it shows and the bezel moves through the
song instead, five seconds a step, until it has been still a moment. A phone
that won't let apps change its volume has ReChord play itself quieter instead.
Swiping back from either of the other pages, or their button,
returns to the player.

The watch is never a second player with a queue of its own. As the speaker it
is a receiver, exactly like a Cast device: the phone keeps the queue (paused)
and decides every track, the watch plays the one it is told plus the next two,
reports back, and the phone's app, notification, widgets and the watch UI all
show the same state. Audio is read through the phone's own resolver and cache
over a Wearable channel, so the watch needs no network or account. Tracks the
phone serves as a DASH manifest can't play on the watch yet.

The APK is about 4.5 MB (most of it Media3, for the speaker), R8 is on for every
build type, and the app listens only while it is on screen or playing.

| Path | What it is |
| --- | --- |
| `protocol/.../WearProtocol.kt` | Paths, keys and commands. Compiled into both `:app` and `:wearos` |
| `src/main/java/.../data/PhoneLink.kt` | The watch's view of the phone: Data Layer state in, messages out |
| `src/main/java/.../ui/**` | The pages, Output, always-on, connection screens. `WatchGeometry.kt` works out where everything goes |
| `src/main/java/.../playback/**` | The watch as the speaker: `Speaker`, its player service, the phone-backed data source |
| `../app/src/main/java/.../wear/WearBridge.kt` | Phone side: publishes state, runs the watch's commands, `WatchSpeaker`, the stream server |
| `../app/src/main/java/.../playback/cast/RemoteSpeaker.kt` | The receiver seam Cast and the watch share |
| `../tv/src/main/java/.../wear/WearBridge.kt` | No-op stand-in, so the TV build carries none of it |

## Dev and prod

The Wearable Data Layer only connects apps that have the same package name and
the same signing key. So the watch app takes the phone app's ids:

| Watch build | Package | Pairs with |
| --- | --- | --- |
| `devDebug` | `com.rechord.preview` | the phone's `devDebug` (debug key) |
| `prodRelease` | `com.music.rechord` | the phone's `prodRelease` (release key) |

A watch build only finds a phone build of the same flavor **and** signed with
the same key. CI signs its phone APKs with keys a local checkout does not have,
so the watch app for those phones has to come from CI too. Preview and release
APKs carry theirs: install it from the phone app's Wear OS settings. A build with
`-Pbitchord.bundleWear=false` leaves it out and hides that entry.

## Build and install

```bash
./gradlew :wearos:assembleDevDebug :wearos:assembleProdRelease
```

APKs land in `wearos/build/outputs/apk/<flavor>/<type>/BitChordWear-*.apk`.
To install on a Galaxy Watch, turn on Developer options → ADB debugging and
Wireless debugging on the watch, then:

```bash
adb pair <watch-ip>:<pairing-port>
adb connect <watch-ip>:<port>
adb -s <watch-ip>:<port> install -r wearos/build/outputs/apk/dev/debug/BitChordWear-dev-debug.apk
```

The phone needs a ReChord build that includes `WearBridge` (anything from this
change on), from the same flavor and signed with the same key.

Debug builds are shrunk and non-debuggable, because an un-R8'd, debuggable
Compose app is noticeably slower on a watch CPU. To get a debugger back, pass
`-Pbitchord.wearDebuggable=true`.

## Checking the look without a phone

Debug builds carry a gallery of every screen on made-up data:

```bash
adb -s <watch-ip>:<port> shell am start -n com.rechord.preview/com.music.bitchord.wear.preview.DesignPreviewActivity --es screen player --es cover teal
```

`screen` is `pages` (all three, as in the app), `player`, `buffering`, `controls`,
`queue`, `output`, `empty`, `nophone` or `ambient`; `cover` is `teal`, `bright`,
`dark`, `grey` or `none`. `--es shape` `small`, `round`, `square` or `tall` draws
that watch's screen inside the one in hand, `--ez like false` is a song the
phone has no Love for, and `--ef font 1.24` another text size.

> Part of the ReChord docs: see the [Documentation Map](../AGENTS.md#documentation-map).
