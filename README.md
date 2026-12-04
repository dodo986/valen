<p align="center">
  <img src="docs/readme/hero.svg" alt="Valen — drawn stroke by stroke" width="100%" />
</p>

<p align="center">
  <strong>One music player for Linux, Windows, and Android — Spotify, YouTube Music, and SoundCloud behind a single queue.</strong>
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
    <img src="https://img.shields.io/badge/discord-join%20the%20server-FFA6C2?style=for-the-badge&logo=discord&logoColor=white&labelColor=111013" alt="Join Discord" />
  </a>
</p>

<p align="center">
  <a href="#screenshots">Screenshots</a> &nbsp;·&nbsp;
  <a href="#features">Features</a> &nbsp;·&nbsp;
  <a href="#install">Install</a> &nbsp;·&nbsp;
  <a href="#how-it-works">How It Works</a> &nbsp;·&nbsp;
  <a href="#build-from-source">Build from Source</a> &nbsp;·&nbsp;
  <a href="TODO.md">Roadmap</a>
</p>

> [!NOTE]
> **Valen is in active alpha.** It runs daily across desktop and Android and updates frequently, though rough edges still turn up. Bug reports and ideas are welcome in [Issues](https://github.com/dodo986/valen/issues) or on [Discord](https://discord.gg/cEhFcZrGNc).

<p align="center">
  <img src="docs/readme/screens/home-desktop.jpg" alt="Valen desktop Home screen showing the widget hub, connected playlists, and floating liquid-glass player dock" width="100%" />
  <br />
  <sub><b>Home on desktop</b> — personalized mixes, listening pulse, mood presets, scrollable playlists, and an adaptive accent pulled straight from the playing cover.</sub>
</p>

<p align="center">
  <img src="docs/readme/divider.svg" alt="" width="100%" />
</p>

Valen is written once in Kotlin and Jetpack Compose Multiplatform for Linux, Windows, and Android. Instead of letting each streaming app trap your library and queue in its own silo, Valen owns the queue itself: drop a Spotify track between a SoundCloud upload, a YouTube Music album, and a local FLAC, and everything plays in order from one stage.

Playback runs through each service's **official player** using your own session — Valen never asks for passwords, never stores credentials, and never circumvents DRM.

## Screenshots

<p align="center">
  <img src="docs/readme/screens/now-playing-desktop.jpg" alt="Valen Now Playing stage on desktop with word-synced lyrics and handwritten marker-pen annotations" width="100%" />
  <br />
  <sub><b>Now Playing & Lyrics</b> — full-bleed cover art taped to the wall alongside word-synced lyrics with animated marker-pen highlights and tap-to-seek.</sub>
</p>

<p align="center">
  <img src="docs/readme/screens/desktop-sound-search.jpg" alt="Valen Sound Notebook with 10-band EQ and Unified Search across Spotify, YouTube Music, SoundCloud, and local files" width="100%" />
  <br />
  <sub><b>Sound Notebook & Unified Search</b> — live 10-band EQ with handwritten change notes (left) and unified search across Spotify, YT Music, SoundCloud, and Device files (right).</sub>
</p>

<p align="center">
  <img src="docs/readme/screens/desktop-playlists-profile.jpg" alt="Valen Playlists shelf and Profile view with 3D CRT TV avatar, stats, and public playlists" width="100%" />
  <br />
  <sub><b>Playlists & Profile</b> — combined local, imported, and cloud playlists (left) alongside your editorial profile, custom 3D CRT TV avatar, and top artists (right).</sub>
</p>

<p align="center">
  <img src="docs/readme/screens/phones-showcase.jpg" alt="Valen on phone: Home with unified bottom island, Now Playing, Word-Synced Lyrics, and Your Week recap" width="100%" />
  <br />
  <sub><b>Adaptive phone layout</b> — Home with the unified bottom island and mini player, full-screen Now Playing, word-synced lyrics, and <em>Your week</em> story recaps.</sub>
</p>

<p align="center">
  <img src="docs/readme/divider.svg" alt="" width="100%" />
</p>

## Features

### Playback & Queue
- **One app-owned queue.** Mix Spotify, YouTube Music, SoundCloud, and local files freely — drag to reorder, start track radio, set a sleep timer, or pick up the exact paused queue and timestamp on the next launch.
- **Offline downloads & smart cache.** Save individual tracks or whole playlists from any song menu, and let Valen automatically cache YouTube Music and SoundCloud plays (capped at 3 GB on desktop, 1.5 GB on Android; long podcasts are skipped so they don't evict your music). An auto-maintained **Offline** playlist tracks everything currently kept on disk.
- **Native OS media controls.** Integrates with Linux MPRIS (`playerctl`, lock screen, media keys), Windows SMTC (media flyout and lock-screen controls), and Android's foreground media session.

### Library, Discovery & Social
- **Cross-service playlists & two-way sync.** Paste a Spotify, YouTube Music, or SoundCloud link, or browse playlists from your connected accounts. Playable tracks stay exact while missing ones match strictly across other services (no bad covers or mislabeled remixes). Adding, removing, renaming, or creating a cloud playlist syncs back to the source service using your account permissions.
- **Personalized Home & Taste Tuner.** Daily Mixes, Artist Mixes, Moods, and *For You* rankings learn from your onboarding picks, full listens, and early skips — or toggle **Private Mode** when you don't want a session logged.
- **Unified artists & social profiles.** Artist pages merge catalogs and metadata from Spotify and YouTube Music into one view. Customize your profile's 3D CRT TV avatar and banner, browse *Your week* recaps, and view cross-service followers and following lists.

### Sound & Lyrics
- **The Sound Notebook.** Shape audio with 16 presets (including *Slowed + reverb*, *Nightcore*, *Concert hall*, *8D*, *Lo-fi*, and *Underwater*), a 10-band EQ (plus an Astra-compatible parametric EQ & AutoEQ engine under the hood), independent speed and pitch (or turntable lock), convolution/Freeverb reverb, echo, stereo width, compressor, and peak limiter. Runs through `ffplay` filters on desktop and real-time ExoPlayer DSP on Android; DRM-locked Spotify streams leave the notebook locked cleanly.
- **Word-synced lyrics.** Pulls timed lyrics from **Lyprio** (with **LiriQo** fallback), **Spotify** (when already active), and **LRCLIB**, highlights lines and individual words as they're sung, lets you tap any line to seek, and scribbles marker-pen strokes onto sung words.

### Desktop & Updates
- **Customizable Discord Rich Presence.** Enabled out of the box (toggleable in *Settings → Discord*) with a live card preview — customize both text lines, member-list text, cover & badge, time bar, pause behavior, and up to two buttons.
- **Verified self-updates.** Pulls releases straight from GitHub Releases and verifies sizes and SHA-256 checksums before applying: self-replacing Linux AppImage, silent Windows `.exe` installer, and one-tap Android APK updates.

<p align="center">
  <img src="docs/readme/divider.svg" alt="" width="100%" />
</p>

## Install

Download the latest release for your platform from [GitHub Releases](https://github.com/dodo986/valen/releases):

| Platform | Package | Notes |
| --- | --- | --- |
| **Windows (x64)** | `Valen-<version>-x64.exe` | Bundles Chrome (Widevine) and FFmpeg — nothing extra to install; updates silently in-app. |
| **Linux (AppImage, x86_64)** | `Valen-<version>-x86_64.AppImage` | Bundles Chrome for Spotify; requires `ffmpeg` (`ffplay`) on `PATH`. Self-replaces on update. |
| **Linux (Debian / Ubuntu)** | `Valen-<version>-amd64.deb` | Install with `sudo apt install ./Valen-*.deb`. Requires `ffmpeg` (and Chrome/Chromium for Spotify). |
| **NixOS / Nix Flake** | `nix run github:dodo986/valen` | Wraps the release AppImage with Nixpkgs Chrome, FFmpeg, and CA certificates; updates via `nix flake update`. |
| **Android** | `Valen-<version>.apk` | Supports Spotify, YouTube Music, SoundCloud, and local audio; updates in one tap. |

> [!TIP]
> On Wayland or tiling window managers (Hyprland, niri, sway), Valen automatically configures AWT non-reparenting on startup so Compose resizes cleanly to your window frame.

## How It Works

<details>
<summary><b>Under the hood: players, sign-in, and DRM boundaries</b></summary>

- **Spotify:** Plays via the official Spotify Web Player inside an isolated headless Chrome instance controlled over CDP (`127.0.0.1:9333`) on desktop, and inside an Android WebView with a focused sign-in relay (`LoginTransport`) on Android. Android builds can also omit Spotify completely with `-Pvalen.android.spotify=false`, falling back to matching YouTube Music or SoundCloud recordings.
- **YouTube Music & SoundCloud:** Play natively on both desktop and Android with zero browser overhead — [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) and SoundCloud's public client API resolve streams, which play via `ffplay` on desktop and ExoPlayer on Android.
- **Sessions & privacy:** On desktop, clicking *Connect* opens the service's login page in your regular browser (or Valen's browser on Windows) and imports session cookies (`sp_dc`, YouTube Music cookies, or SoundCloud `oauth_token`) into a private local store (`0600` permissions in `~/.local/share/valen/sessions.json` on Linux, `%APPDATA%\Valen` on Windows). Valen never asks for or stores passwords.
- **No DRM circumvention:** Spotify streams are never downloaded or processed through Valen's audio effects; saving a Spotify track for offline playback fetches the matching recording from YouTube Music (or SoundCloud) using strict duration and version matching. Encrypted SoundCloud HLS tracks are skipped rather than decrypted.

</details>

## Build from Source

<details>
<summary><b>Development setup, tests, and packaging commands</b></summary>

Valen keeps its JDK 21, Android SDK, Gradle home, and test Chrome local inside `.tools/`. Source `scripts/env.sh` before running Gradle in a fresh shell:

```bash
source scripts/env.sh

# Run the desktop app
./gradlew :app-desktop:run

# Run core & UI test suites (fake services, no network)
./gradlew :core:jvmTest :ui:jvmTest

# Build Android release APK (app-android/build/outputs/apk/release/)
./gradlew :app-android:assembleRelease

# Build Linux packages
./gradlew :app-desktop:packageDeb
./gradlew :app-desktop:packageAppImage && ./scripts/appimage.sh
```

On Windows, stage Chrome/FFmpeg and build the WiX-wrapped installer with:

```powershell
powershell -File scripts/windows-chrome.ps1
powershell -File scripts/windows-ffmpeg.ps1
./gradlew :app-desktop:packageExe
```

See [`packaging/README.md`](packaging/README.md), [`RELEASING.md`](RELEASING.md), [`docs/design-spec.md`](docs/design-spec.md), and [`docs/provider-contract.md`](docs/provider-contract.md) for deeper architecture and release notes.

</details>

## Credits & License

Valen is licensed under the **GNU General Public License v3.0** ([`LICENSE`](LICENSE)). See [`NOTICE`](NOTICE) for full component notices and attributions.

- **[Orpheon](https://github.com/kota-zo/Orpheon)** — Spotify Web Player plumbing, hidden-page scripts, YouTube Music integration, and the base immersive UI style (GPL-3.0).
- **[Revera](https://github.com/caruno-git/Revera)** — Android Spotify sign-in relay and cross-service social profile approach (GPL-3.0).
- **[Mochy Music](https://github.com/realidkroo/Mochy-Music)** — UI inspiration: tight semi-bold typography, taped full-bleed covers, ambient backdrops, liquid glass, floating capsule bars, queue layout, and track-matching logic (GPL-3.0; implemented from scratch in Valen).
- **[Metrolist](https://github.com/mostafaalagamy/Metrolist)** — Lyrics handling and the ported Lyprio lyrics provider (GPL-3.0).
- **[Astra](https://github.com/Boof2015/astra)** — Parametric EQ filter model, presets, and AutoEQ parsing (GPL-3.0).
- **[NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor)** — YouTube stream resolution (GPL-3.0).

Valen is not affiliated with Spotify AB, Google/YouTube, or SoundCloud.

*Note: LLMs were used to assist during development, though the architecture, direction, and plenty of the code are my own. If you still want to call it vibecoded, I don't really mind.*
