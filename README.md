<p align="center">
  <img src="docs/readme/hero.svg" alt="Valen — drawn stroke by stroke" width="100%" />
</p>

<p align="center">
  <strong>One music player for Linux, Windows, and Android. Compatible with Spotify, YouTube Music and SoundCloud.</strong>
</p>

<p align="center">
  <a href="https://github.com/dodo986/valen/releases">
    <img src="https://img.shields.io/github/v/release/dodo986/valen?include_prereleases&style=for-the-badge&label=release&color=FFA6C2&labelColor=111013" alt="Latest release" />
  </a>
  <a href="#install">
    <img src="https://img.shields.io/badge/platforms-Linux%20%C2%B7%20Windows%20%C2%B7%20Android-FFA6C2?style=for-the-badge&labelColor=111013" alt="Platforms: Linux, Windows, Android" />
  </a>
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/license-GPL--3.0-FFA6C2?style=for-the-badge&labelColor=111013" alt="License: GPL-3.0" />
  </a>
  <a href="https://discord.gg/cEhFcZrGNc">
    <img src="https://img.shields.io/badge/discord-join-FFA6C2?style=for-the-badge&logo=discord&logoColor=white&labelColor=111013" alt="Join Discord" />
  </a>
  <a href="https://www.patreon.com/dodo986/posts/valen-donation-177244623">
    <img src="https://img.shields.io/badge/donate-Patreon-FFA6C2?style=for-the-badge&logo=patreon&logoColor=white&labelColor=111013" alt="Support Valen on Patreon" />
  </a>
</p>

<p align="center">
  <a href="#some-preview">Preview</a> &nbsp;·&nbsp;
  <a href="#highlights">Highlights</a> &nbsp;·&nbsp;
  <a href="#install">Install</a> &nbsp;·&nbsp;
  <a href="#support">Support</a> &nbsp;·&nbsp;
  <a href="#how-it-works">How It Works</a> &nbsp;·&nbsp;
  <a href="TODO.md">Roadmap</a>
</p>

> [!NOTE]
> **Active alpha.** Valen works natively on desktop and Android and with frequent updates however, issues may still appear, if they do report them here [Issues](https://github.com/dodo986/valen/issues) or [Discord](https://discord.gg/cEhFcZrGNc).

Valen is made with Kotlin and Compose Multiplatform. Mix and match between different providers within the same queue and everything plays through each service's official player with no passwords stored and no DRM bypassed.

## Preview

<p align="center">
  <img src="docs/readme/screens/card-desktop.jpg" alt="Valen desktop preview: Home widget hub and Now Playing with word-synced lyrics" width="100%" />
</p>

<p align="center">
  <img src="docs/readme/screens/card-player.jpg" alt="Valen phone preview: Home with unified bottom island, Now Playing, and word-synced lyrics" width="100%" />
</p>

<p align="center">
  <img src="docs/readme/screens/card-studio.jpg" alt="Valen Sound Notebook with 10-band EQ and Unified Search across all services" width="100%" />
</p>

<p align="center">
  <img src="docs/readme/screens/card-library.jpg" alt="Valen phone preview: Your week recap, Playlists sync, and editorial Profile with 3D CRT TV" width="100%" />
</p>

<p align="center">
  <img src="docs/readme/divider.svg" alt="" width="100%" />
</p>

## Highlights

- **One app owned queue** mix Spotify, YouTube Music, SoundCloud, and local files freely with drag reorder, track radio, sleep timer, and session restore.
- **Offline downloads & smart cache** save tracks or playlists, plus automatic caching (3 GB desktop / 1.5 GB Android, skipping long podcasts) and an auto-maintained **Offline** list.
- **Playlists & two-way cloud sync** paste any link or browse account lists; missing tracks match strictly across services, and cloud edits sync back using your permissions.
- **Sound Notebook** 16 presets (*Slowed + reverb*, *Nightcore*, *8D*, *Lo-fi*, etc.), 10-band EQ (with an Astra-compatible parametric EQ engine), independent speed & pitch, reverb, echo, width, compressor, and limiter (`ffplay` on desktop, ExoPlayer DSP on Android; locked on DRM Spotify streams).
- **Word synced lyrics** fetched from Lyprio (with LiriQo fallback), Spotify, and LRCLIB, complete with tap-to-seek and marker-pen highlights, and a **poster studio** that turns a verse into a PNG, a looping GIF, or a video over the song's own audio with the words timed to it (desktop).
- **Discovery, profile & Discord** personalized Home mixes, Taste Tuner, Private Mode, unified artist pages, 3D CRT TV profile, *Your week* recaps, and customizable Discord Rich Presence.
- **Native controls & verified updates** Linux MPRIS, Windows SMTC, Android media session with SHA-256 verified auto updates from GitHub Releases.
- **One desktop instance at a time** Linux and Windows allow one running Valen per user; a second launch brings the running window to the front (including from the system tray) so two copies never fight over the Chrome profile, DevTools port, media session, or settings.

## Install

Grab the latest build from [GitHub Releases](https://github.com/dodo986/valen/releases):

| Platform | File | Notes |
| --- | --- | --- |
| **Windows (x64)** | `Valen-<version>-x64.exe` | Bundles Chrome & FFmpeg with automatic in app updates. |
| **Linux (AppImage)** | `Valen-<version>-x86_64.AppImage` | Bundles Chrome for Spotify needs `ffmpeg` (`ffplay`) on `PATH`. Self replaces on update. |
| **Linux (Debian / Ubuntu)** | `Valen-<version>-amd64.deb` | `sudo apt install ./Valen-*.deb` (needs `ffmpeg`, plus Chrome/Chromium for Spotify). |
| **NixOS / Nix Flake** | `nix run github:dodo986/valen` | Wraps the AppImage with Chrome, FFmpeg, and CA certs updates via `nix flake update`. |
| **Android** | `Valen-<version>.apk` | Spotify, YouTube Music, SoundCloud, and local audio updates in one tap. |

## Support

Valen is free and open source under GPL-3.0. If it makes listening nicer for you and you'd like to chip in toward development, you can donate through my Patreon shop product

<p align="left">
  <a href="https://www.patreon.com/dodo986/posts/valen-donation-177244623">
    <img src="https://img.shields.io/badge/Support%20Valen-Patreon%20Donation-FFA6C2?style=for-the-badge&logo=patreon&logoColor=white&labelColor=111013" alt="Valen Donation on Patreon" />
  </a>
</p>

## How It Works

<details>
<summary><b>Players, sign-in, and DRM boundaries</b></summary>

- **Spotify** runs via the official Web Player in headless Chrome over CDP (`127.0.0.1:9333`) on desktop, and an Android WebView with a focused sign-in relay (`LoginTransport`) on Android (omit with `-Pvalen.android.spotify=false`).
- **YouTube Music & SoundCloud** run natively without a browser via [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) and SoundCloud's API, playing through `ffplay` on desktop and ExoPlayer on Android.
- **Sessions** are imported after you sign in through your own browser (`0600` in `~/.local/share/valen/sessions.json` or `%APPDATA%\Valen`). Valen never sees or stores passwords.
- **No DRM circumvention** — Spotify streams are never downloaded (offline saves match YouTube Music or SoundCloud instead), and encrypted SoundCloud HLS tracks are skipped.

</details>

<details>
<summary><b>Build from source</b></summary>

```bash
source scripts/env.sh
./gradlew :app-desktop:run                                      # Desktop app
./gradlew :core:jvmTest :ui:jvmTest                             # Core & UI tests
./gradlew :app-android:assembleRelease                          # Android APK
./gradlew :app-desktop:packageDeb                               # Linux .deb
./gradlew :app-desktop:packageAppImage && ./scripts/appimage.sh # Linux AppImage
```

Windows packaging (`scripts/windows-chrome.ps1`, `scripts/windows-ffmpeg.ps1`, `:app-desktop:packageExe`) and architecture notes live in [`packaging/README.md`](packaging/README.md), [`RELEASING.md`](RELEASING.md), [`docs/design-spec.md`](docs/design-spec.md), and [`docs/provider-contract.md`](docs/provider-contract.md).

</details>

## Credits & License

Licensed under **GPL-3.0** ([`LICENSE`](LICENSE)). See [`NOTICE`](NOTICE) for full notices.

Built with work and inspiration from **[Orpheon](https://github.com/kota-zo/Orpheon)**, **[Revera](https://github.com/caruno-git/Revera)**, **[Mochy Music](https://github.com/realidkroo/Mochy-Music)**, **[Metrolist](https://github.com/mostafaalagamy/Metrolist)**, **[Astra](https://github.com/Boof2015/astra)**, and **[NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor)**. Not affiliated with Spotify AB, Google/YouTube, or SoundCloud.

**You are responsible for the sources you use, and for having the right to use them. Valen does not condone piracy and is not affiliated with any streaming service or content provider.**

*Note: LLMs were used to assist during development, though the architecture, direction, and plenty of the code are my own. If you still want to call it vibecoded, I don't really mind.*
