<div align="center">
  <img src="docs/screenshots/rechord-banner.jpg" alt="ReChord" width="880" />
  <p>
    <a href="https://github.com/dabestakoh/ReChord/releases"><img src="https://img.shields.io/github/v/release/dabestakoh/ReChord?style=flat-square&color=8B5CF6" alt="Latest Release" /></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-F43F5E?style=flat-square" alt="License GPL-3.0" /></a>
    <img src="https://img.shields.io/badge/Android-8.0%2B%20(Phone%20%7C%20TV)-1F2937?style=flat-square" alt="Android 8.0+ Phone and TV" />
    <a href="https://github.com/dabestakoh/ReChord/actions/workflows/preview-apk.yml"><img src="https://img.shields.io/badge/Preview-Develop%20APK-374151?style=flat-square" alt="Develop Preview APK" /></a>
  </p>
  <p><a href="#highlights">Highlights</a> · <a href="#download">Download</a> · <a href="#credits">Credits</a> · <a href="#contributors">Contributors</a> · <a href="#license">License</a> · <a href="#build-from-source">Build</a> · <a href="#support">Support</a></p>
</div>

> [!IMPORTANT]
> **Built on [BitChord](https://github.com/kushagrasinghx/BitChord).** ReChord is a free, open-source fork of **BitChord** by [**Kushagra Singh (`@kushagrasinghx`)**](https://github.com/kushagrasinghx) and [contributors](MAINTAINERS.md). BitChord is the foundation of everything in ReChord; all core architecture and original credit belong to the upstream creator and contributors. Maintained in 2026 by [@dabestakoh](https://github.com/dabestakoh) with audiophile audio, local Hi-Res tools, Now Playing skins, and Android TV / DAP / car layouts.

## Screenshots

<table width="100%">
  <tr><th align="center" width="25%">Default</th><th align="center" width="25%">Vinyl</th><th align="center" width="25%">Poster</th><th align="center" width="25%">Tape deck</th></tr>
  <tr>
    <td align="center"><img src="docs/screenshots/now-playing-default.jpg" alt="Now Playing Default skin" width="195" /></td>
    <td align="center"><img src="docs/screenshots/now-playing-vinyl.jpg" alt="Now Playing Vinyl skin" width="195" /></td>
    <td align="center"><img src="docs/screenshots/now-playing-poster.jpg" alt="Now Playing Poster skin" width="195" /></td>
    <td align="center"><img src="docs/screenshots/now-playing-tapedeck.jpg" alt="Now Playing Tape deck skin" width="195" /></td>
  </tr>
</table>

<sub>Vinyl (black) and Poster skin concepts inspired by <a href="https://github.com/realidkroo/Mochy-Music">Mochy Music</a> (<a href="https://github.com/realidkroo">@realidkroo</a>); Tape deck skin contributed by <a href="https://github.com/jomzxc">@jomzxc</a>.</sub>

<details><summary>More screenshots — Landscape, Android TV, Home, Vinyl Studio &amp; Audio Pipeline</summary>

<table width="100%">
  <tr><th align="center" width="25%">Landscape Default</th><th align="center" width="25%">Landscape Vinyl</th><th align="center" width="25%">Landscape Poster</th><th align="center" width="25%">Landscape Tape deck</th></tr>
  <tr><td align="center"><img src="docs/screenshots/landscape-default.jpg" alt="Now Playing Default Landscape" width="210" /></td><td align="center"><img src="docs/screenshots/landscape-vinyl.jpg" alt="Now Playing Vinyl Landscape" width="210" /></td><td align="center"><img src="docs/screenshots/landscape-poster.jpg" alt="Now Playing Poster Landscape" width="210" /></td><td align="center"><img src="docs/screenshots/landscape-tapedeck.jpg" alt="Now Playing Tape deck Landscape" width="210" /></td></tr>
</table>
<table width="100%">
  <tr><th align="center" width="33%">Android TV — Vinyl</th><th align="center" width="33%">Android TV — Poster</th><th align="center" width="33%">Android TV — Tape deck</th></tr>
  <tr><td align="center"><img src="docs/screenshots/tv-vinyl.jpg" alt="Android TV Vinyl skin" width="260" /></td><td align="center"><img src="docs/screenshots/tv-poster.jpg" alt="Android TV Poster skin with Interactive Lyrics" width="260" /></td><td align="center"><img src="docs/screenshots/tv-tapedeck.jpg" alt="Android TV Tape deck skin" width="260" /></td></tr>
  <tr><th align="center">Home</th><th align="center">Queue (Familiar / Discovery)</th><th align="center">Vinyl Studio</th></tr>
  <tr><td align="center"><img src="docs/screenshots/home.jpg" alt="ReChord Home screen" width="220" /></td><td align="center"><img src="docs/screenshots/queue-autoplay.jpg" alt="Queue with Familiar and Discovery Autoplay" width="220" /></td><td align="center"><img src="docs/screenshots/vinyl-studio.jpg" alt="Vinyl Studio 16 finishes" width="220" /></td></tr>
  <tr><th align="center">Fidelity Score</th><th align="center">USB DAC Pipeline</th><th align="center">Local Music</th></tr>
  <tr><td align="center"><img src="docs/screenshots/audio-pipeline-fidelity.jpg" alt="Audio Pipeline Fidelity Score" width="220" /></td><td align="center"><img src="docs/screenshots/audio-pipeline-dac.jpg" alt="Audio Pipeline USB DAC Output" width="220" /></td><td align="center"><img src="docs/screenshots/local-music.jpg" alt="Local Music Hi-Res library" width="220" /></td></tr>
</table>

<sub>Audio Fidelity UI &amp; score inspired by <a href="https://github.com/OreoMuncher45/Auris">Auris</a> by <a href="https://github.com/OreoMuncher45">@OreoMuncher45</a>.</sub>
</details>

## Highlights

Built on upstream **[BitChord](docs/UPSTREAM-SYNC-POLICY.md)** (YouTube Music, synced lyrics, AutoMix, Listen Together, open add-ons), ReChord adds:

- **Bit-Perfect & USB DAC Audio** — Direct USB (`usbdac` v0.2.6) with PCM up to 32-bit/384 kHz, Native DSD & DoP passthrough, LG Quad DAC / DAP hi-res Direct PCM, gapless rate switching, quick-access 12-band EQ, ReplayGain, and live Fidelity Score.
- **Now Playing Skins (Phone & TV)** — **Default**, **Vinyl** (16 finishes + tonearm), **Poster** (interactive multi-line lyrics + motion artwork + rim visualizer), **Tape deck** (reel-to-reel deck with 5 metallic finishes), and **Speaker**, plus audio-first music videos.
- **Local Hi-Res, Jellyfin & Downloads** — Multi-folder indexing (internal/SD/USB), **Jellyfin** personal server streaming, AIFF/MKA/ALAC/FLAC/DSD support, `.cue` splitting, multi-value genre splitting, `.m3u8`/`.pls` playlists, safe atomic tag editing, and custom download templates.
- **Lyrics & Discovery** — Distinct Lyrics Styles, Auto-translate, Auto-romanize, Swap translated lyrics, unlocked share cards & videos, global & per-song offset, Auto-Sync, and Familiar / Discovery Autoplay.
- **Smooth Everywhere** — Adaptive phone, tablet, **Android TV**, DAP, and car layouts with 22 liquid glass/chrome app icons and fast cold startup.
- **Free & Open** — No ads, no paywalls, and local cross-fork backups.

## Download

Get signed APKs from [Releases](https://github.com/dabestakoh/ReChord/releases) or testing builds from [Phone Preview](https://github.com/dabestakoh/ReChord/actions/workflows/preview-apk.yml) / [TV Preview](https://github.com/dabestakoh/ReChord/actions/workflows/tv.yml).

| Build | Package | Notes |
| --- | --- | --- |
| **Phone Release** (`prodRelease`) | `com.music.rechord` | Signed production builds for phones, tablets, DAPs & cars |
| **Phone Preview** (`devRelease`) | `com.rechord.preview` | Testing builds; installs side-by-side with Release |
| **Android TV Release** (`prodRelease`) | `com.music.rechord.tv` | Signed universal APK (`ReChordTV-*.apk`) for 32/64-bit TVs |
| **Android TV Preview** (`devRelease`) | `com.rechord.preview.tv` | TV testing builds; installs side-by-side with TV Release |

**Which APK should I download? (Android 8.0+ required)**
- **Modern Android phones & tablets:** `ReChord-vX.Y.Z_arm64-v8a.apk`
- **Older 32-bit Android phones:** `ReChord-vX.Y.Z_armeabi-v7a.apk`
- **Not sure which CPU you have:** `ReChord-vX.Y.Z.apk` (Universal)
- **Android TV / Google TV:** `ReChordTV-vX.Y.Z.apk`

Every APK is built from this repository, where complete **Corresponding Source** is freely available under **GNU GPL-3.0**.

## Build from Source

Requires Android Studio, Android SDK, NDK 27, and JDK 17 ([CONTRIBUTING.md](CONTRIBUTING.md) · [RECHORD-STANDARDS.md](docs/RECHORD-STANDARDS.md)).

```bash
./gradlew :app:assembleDevDebug      # Phone preview debug build
./gradlew :app:assembleProdRelease   # Signed phone release build (needs keystore.properties)
./gradlew :tv:assembleProdRelease    # Signed Android TV universal release build
```

## Credits

- **[BitChord](https://github.com/kushagrasinghx/BitChord)** by **[Kushagra Singh (`@kushagrasinghx`)](https://github.com/kushagrasinghx)** and [contributors](MAINTAINERS.md) *(GPL-3.0)* — **Code foundation of ReChord** (core architecture, playback, lyrics, AutoMix, Listen Together, Android TV base, and upstream releases).
- **[Mochy Music](https://github.com/realidkroo/Mochy-Music)** by **[@realidkroo](https://github.com/realidkroo)** *(GPL-3.0)* — **Original design inspiration** for the **Vinyl (black)** and **Poster** skin concepts. ReChord keeps full credit intact.
- **[Auris](https://github.com/OreoMuncher45/Auris)** by **[@OreoMuncher45](https://github.com/OreoMuncher45)** *(GPL-3.0)* — **Behavioral inspiration & adapted components** for the **Audio Fidelity UI & score**, **skeleton loading**, and **startup optimization**.
- **[usbdac](https://github.com/johnneerdael/usbdac)** by **[@johnneerdael](https://github.com/johnneerdael)** *(GPL-3.0-only; incorporating Flick Player MIT-licensed origins)* — Direct USB DAC core driver (Rust `usbdac-core` & Kotlin SDK; full license notices in [NOTICE](NOTICE)).
- **Community Contributors** — **[@jomzxc](https://github.com/jomzxc)** (**Tape deck** skin, Speaker optimization & Wear OS packaging), **[@OwPor](https://github.com/OwPor)** (safe atomic tag writes, playlist recovery & Default layout polish), and **[@MaeSantos](https://github.com/MaeSantos)** (Global Lyrics Offset).
- **Third-Party Components** — Full third-party copyrights and licenses live in **[NOTICE](NOTICE)**.

## Contributors

<a href="https://github.com/dabestakoh/ReChord/graphs/contributors"><img src="https://raw.githubusercontent.com/dabestakoh/ReChord/contributors/contributors.svg" alt="ReChord Contributors" /></a>

<sub>ReChord fork contributors (auto-updated). Full list including upstream BitChord contributors: <a href="MAINTAINERS.md">MAINTAINERS.md</a>.</sub>

## License

Licensed as a whole under **GNU General Public License v3.0 (GPL-3.0)** — see [LICENSE](LICENSE) and [NOTICE](NOTICE).

- **Derivative Work:** Modified from [BitChord](https://github.com/kushagrasinghx/BitChord) (© BitChord / Kushagra Singh & contributors); ReChord changes © 2026 [@dabestakoh](https://github.com/dabestakoh) & contributors.
- **Copyleft:** Free to use, study, share, and modify under GPL-3.0 while preserving credits, marking changes, and sharing Corresponding Source under GPL-3.0.
- **No Warranty:** Provided **"as is"**, without warranty of any kind.
- **Independence:** Not affiliated with YouTube, Google, Spotify, Apple, Qobuz, or any music service. Hosts no copyrighted media; users are responsible for local laws and service terms.

## Support

ReChord is free and open-source forever — please also consider starring or supporting upstream **[BitChord](https://github.com/kushagrasinghx/BitChord#support)**. To support ReChord's ongoing updates and test hardware:

<a href="https://buymeacoffee.com/dabestakoh"><img src="https://img.shields.io/badge/Buy%20Me%20a%20Coffee-Support%20ReChord-FFDD00?style=for-the-badge&logo=buymeacoffee&logoColor=000000" alt="Buy Me a Coffee" /></a>
