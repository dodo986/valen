# AGENTS.md — working on Valen

Valen is a cross-platform music player (Linux desktop + Android) built from one Kotlin codebase:
Jetpack Compose Multiplatform UI, one app-owned queue, three services (Spotify, YouTube Music,
SoundCloud) behind a single provider contract. Package name `app.valen`. Not a git repo: everything
is uncommitted files on disk, so treat every file as possibly hand-edited.

This file is the durable contract: how to build, what must not break, where things live, and the
rules the project is being held to. `HANDOFF.md` is the current state and next steps.

Deep references split out to keep this file concise:
- **Visual contract:** `docs/design-spec.md`
- **Provider contract:** `docs/provider-contract.md`
- **Full architecture & service invariants:** `docs/architecture-invariants.md`
- **Full platform, browser, audio & Android debugging guardrails:** `docs/machine-guardrails.md`

---

## 1. Ground rules

- Work only inside `/home/dodo986/Projects/valen`. Reading reference repos (`Orpheon`, `Mochy`) is
  allowed; editing them is not.
- Ask before deleting files outside the project, installing system packages, or logging into a real
  account.
- Never hardcode API keys, tokens, cookies or credentials. SoundCloud's `client_id` is scraped at
  runtime from `soundcloud.com`; Spotify uses the user's Web Player session; nothing is committed.
- Every Kotlin file, page script and vendored bridge file carries `/* SPDX-License-Identifier: GPL-3.0-only */`
  (or the JS comment equivalent). Keep that header on new files — `NOTICE` claims it per file.
- Vendored Orpheon/Mochy code keeps its licence and credit in `NOTICE`. Do not relicense.
- After each milestone print exactly one line: `✅ [what was completed]`.
- Log a failure after 3 attempts and move on; do not loop forever.

---

## 2. Build, run, verify

```bash
cd /home/dodo986/Projects/valen
source scripts/env.sh          # project-local JDK 21, Android SDK, Gradle home, Chrome under .tools/
./gradlew :app-desktop:run     # normal app
```

Tools are project-local and git-ignored under `.tools/`; `scripts/env.sh` is mandatory for every
Gradle call in a fresh shell.

| What | Command |
| --- | --- |
| Compile everything that matters for UI work | `./gradlew :core:compileKotlinJvm :ui:compileKotlinJvm :app-desktop:compileKotlin` |
| Distributable binary | `./gradlew :app-desktop:createDistributable` → `app-desktop/build/compose/binaries/main/app/Valen/bin/Valen` |
| Core tests | `./gradlew :core:jvmTest` |
| UI click-through tests (fake services, no network, ~1 min) | `./gradlew :ui:jvmTest` |
| Audio/providers tests | `./gradlew :libs:audio:test :providers:soundcloud:test :host:desktop:test` |
| Lyrics sources (local servers stand in for Lyprio, LiriQo and LRCLIB) | `./gradlew :providers:lyrics:test` |
| Updater (local server stands in for GitHub) | `./gradlew :libs:update:test` |
| This build's version and number | `./gradlew -q printVersion` (the version lives in `gradle.properties`, `valen.version`) |
| A release | push a `v1.2.3[-alpha.N]` tag; `.github/workflows/release.yml`, see `RELEASING.md` |
| Android compile check | `./gradlew :app-android:compileDebugKotlin` |
| Android host tests (sign-in relay, browser identity, diagnostics) | `./gradlew :host:android:testDebugUnitTest` |
| Android emulator (see `docs/machine-guardrails.md`) | `source scripts/env.sh; ANDROID_AVD_HOME=$PWD/.tools/avd $ANDROID_HOME/emulator/emulator -avd valen-test -no-window -no-boot-anim -gpu host -no-snapshot` |
| APK for development | `./gradlew :app-android:assembleDebug` (`app.valen.debug`; debuggable, slow — never judge lag on it) |
| APK for a phone | `./gradlew :app-android:assembleRelease` → `app-android/build/outputs/apk/release/app-android-release.apk` (`app.valen`, R8, debug-signed) |
| Windows installer | `powershell -File scripts/windows-chrome.ps1` and `powershell -File scripts/windows-ffmpeg.ps1`, then `./gradlew :app-desktop:packageExe` → `app-desktop/build/compose/binaries/main/exe/Valen-<installer version>.exe` (four numbers; needs WiX) |
| Deb / AppImage | `./gradlew :app-desktop:packageDeb` (`dpkg-deb`, `fakeroot`) / `./gradlew :app-desktop:packageAppImage && ./scripts/appimage.sh` (`appimagetool`) |

Runtime dependencies: `ffplay` (FFmpeg) for native YouTube Music and SoundCloud playback
(`$VALEN_FFPLAY_BIN` overrides), and Chrome/Chromium for Spotify (`$VALEN_CHROME_BIN` overrides;
`.tools/chrome` in development). Linux packages bundle neither; the Windows installer bundles both
under `app\resources\ffmpeg` and `app\resources\chrome`.

### Development flags (desktop binary)

```
valen [--width N] [--height N] [--route home|search|playlists|import|now-playing|queue|settings|radio|folders|sound]
      [--query TEXT] [--play PROVIDER:ID] [--screenshot PATH]
```

- `--play 'spotify:get lucky'` searches and starts the first result. Prefer `'soundcloud:…'` or
  `'ytmusic:…'` for screenshots (neither needs an account).
- `--screenshot` renders offscreen (5 s settle so artwork loads), writes a PNG, and exits.
- Keep `--play --screenshot` silent and leave user settings untouched by pointing `XDG_CONFIG_HOME`
  at a scratch dir whose `valen/settings.json` has `"volume": 0.0`.

### Environment variables

| Variable | Effect |
| --- | --- |
| `VALEN_CAPTURE_GO=ROUTE` | `--screenshot`: switch to ROUTE halfway through settle |
| `VALEN_CAPTURE_FRAMES=DIR` | `--screenshot`: save every frame drawn as `DIR/frame-NNN.png` (motion review) |
| `VALEN_CAPTURE_STEP_MS=N` | `--screenshot`: animation time per frame (default 80) |
| `VALEN_CAPTURE_SETTLE_MS=N` | `--screenshot`: settle for N ms instead of 5 s |
| `VALEN_CAPTURE_IDLE=1` | `--screenshot`: after settle, print how many of 20 more frames still ask to redraw (`0 of 20` expected when paused/still) |
| `VALEN_CAPTURE_MENU=main\|playlist\|sleep\|poster` | `--screenshot`: open the playing song's menu on that page halfway |
| `VALEN_CAPTURE_POSTER=video\|gif` | `--screenshot`: open poster studio on that format (with `VALEN_CAPTURE_MENU=poster`) |
| `VALEN_CAPTURE_PLAYLIST=ID\|new` | `--screenshot --route playlists`: open that playlist or blank "New playlist" sleeve |
| `VALEN_CAPTURE_TAB=0..4` / `VALEN_CAPTURE_TURN=0..4` | `--screenshot --route sound`: open or turn halfway to a sound notebook tab |
| `VALEN_CAPTURE_SOUND=PRESET` | `--screenshot`: pick that `SoundPresets` id halfway |
| `VALEN_CAPTURE_LYRICS=FILE` | answer every song's lyrics with FILE (TTML, MLX, LRC or text; invented words only) |
| `VALEN_CAPTURE_SCROLL=KEY:PX` | `--screenshot`: start a scrolling page scrolled by PX |
| `VALEN_CAPTURE_SEEK=MS` / `VALEN_CAPTURE_WORDS=1` | `--screenshot`: seek to MS once playing / toggle stage lyrics halfway |
| `VALEN_CAPTURE_RECAP=N` / `VALEN_CAPTURE_RECAP_TURN=1` | `--screenshot`: open "Your week" on page N / turn to next page halfway |
| `VALEN_CAPTURE_SETTINGS=PART` | `--screenshot --route settings`: open `services`, `playback`, `look`, `week`, `downloads`, `discord`, `about`, `test` |
| `VALEN_CAPTURE_UPDATE=STATE` | `--screenshot`: fake update state (`uptodate`, `checking`, `available`, `downloading`, `ready`, `installed`, `failed`, `told`, `off`, `pour`) |
| `VALEN_CAPTURE_SKIP=next\|prev[,…]` | `--screenshot`: advance/rewind queue halfway and every 1.5 s thereafter |
| `VALEN_CAPTURE_ENQUEUE=1` / `VALEN_CAPTURE_PAUSE=1` / `VALEN_CAPTURE_ALONE=1` | `--screenshot`: enqueue halfway / pause halfway / queue only the matched song |
| `VALEN_CAPTURE_POINTER=X,Y` / `VALEN_CAPTURE_CLICK=X,Y` | `--screenshot`: hover at X,Y from 1/3 in / click at X,Y halfway |
| `VALEN_CAPTURE_DRAG=X,Y,X2,Y2` / `VALEN_CAPTURE_KEYS=…` | `--screenshot`: drag gesture halfway / trigger `Shortcut` names halfway |
| `VALEN_CAPTURE_CAPTION=1` / `VALEN_CAPTURE_TRACE=1` | `--screenshot`: draw Windows title buttons / print stack of render failure |
| `VALEN_FFPLAY_BIN`, `VALEN_FFPROBE_BIN`, `VALEN_FFMPEG_BIN` | FFmpeg tool overrides |
| `VALEN_CHROME_BIN`, `VALEN_CHROME_PROFILE`, `VALEN_CHROME_VISIBLE=1` | Chrome binary, profile dir (`$XDG_DATA_HOME/valen/chrome`), windowed toggle |
| `VALEN_SPOTIFY_LOG=1`, `VALEN_CHROME_LOG=1`, `VALEN_MPRIS_LOG=1`, `VALEN_SMTC_LOG=1` | Diagnostic stderr logs |
| `VALEN_NATIVE_FRAME=1` | Windows: keep Windows' own dark title bar |
| `VALEN_DOWNLOADS_DIR`, `VALEN_DISCORD_APP_ID`, `VALEN_HOMEPAGE`, `VALEN_UPDATE_REPO` | Downloads path (`~/Music/Valen`), Discord app id, homepage URL, GitHub update repo |
| `VALEN_LYPRIO_URL`, `VALEN_LYPRIO_KEY` | Lyprio address & HMAC key (also `LYPRIO_BASE_URL`/`LYPRIO_HMAC_KEY` or `lyprio.json`) |

---

## 3. Architecture map

```
core/            Track, MusicProvider, ProviderSignIn, PlaybackCoordinator (only UI-facing facade),
                 Taste.kt, MixEngine.kt (SmartMixer), Listening.kt, Artists.kt (ArtistDirectory),
                 Lyrics.kt, LyricsFormats.kt, Recordings.kt, Playlists.kt, PlaylistLinks/
                 TrackMatcher/PlaylistImporter/PlaylistCatalog/PlaylistSearch, AppSettings, store
ui/              Compose Multiplatform design system + screens, shared by both platforms
  theme/         Color.kt, Type.kt, Dimens.kt, Shapes.kt, Motion.kt  ← all design tokens live here
  components/    Sidebar, PlayerBar, MiniPlayer, ResultRow, Artwork, Ambient, Page, Group,
                 PlaylistCard, ChipRow, LinkField, Street, SprayCan, AudioBeat, Interactive (`tap`, `glass`, `IconTap`)
  screens/       Home, Search, Playlists, PlaylistImport, Radio, FolderBrowser, Mix, NowPlaying, Queue, Settings
  modes/         DeckStage, DriveStage, BedsideStage, LiquidGraffitiVisualizer, FluidSurface
  artist/        Browser (`LocalBrowser`, `Route.Artist`) and ArtistPages.kt
  artwork/       Tone extraction (`expect/actual` pixel read), tones cache
  recap/         "Your week": RecapState (`LocalRecap`), WeekStory, WeekPages, WeekCard
  lyrics/        LyricsPane, SungText, Marks, Scribbles, LyricsClock, LyricsShareSheet, PosterVideo
  ValenApp.kt    the shell: width switch, navigation state, floating chrome, `LocalAppScope`
  src/jvmTest    ShellSmokeTest + NewFeaturesUiTest
libs/api,web,engine,spotify,ytmusic   vendored Orpheon code (GPL-3.0, do not restructure)
libs/audio/      AudioPlayer, NativePlayback, FfplayPlayer + FfmpegEffects, SoundDsp, StreamCache +
                 DiskAudioCache, YoutubeAudio (NewPipeExtractor), SoundcloudAudio, DiskShelf +
                 StreamFetcher, SongFinisher (FFmpeg / PlainFinisher)
providers/spotify        Spotify adapter over vendored Web Player
providers/native         YouTube Music + SoundCloud + LocalProvider on BOTH platforms (no browser)
providers/lyrics         LyprioLyrics, LiriqoLyrics, LrclibLyrics, LyricsSetup, WordTimedFallback, DiskLyricsStore
providers/ytmusic,soundcloud   older page-based adapters (unused by apps, kept with tests)
libs/update/     GithubUpdater + platform installers (DesktopInstaller, ApkInstaller)
host/desktop     ChromeLauncher, CdpHost/CdpPageHost, DesktopHosts, sign-ins, MPRIS, SMTC, DiscordPresence
host/android     ExoAudioPlayer, ExoStreamCache, WebView hosts (Spotify player + sign-in relay), Widevine,
                 foreground PlaybackService, DownloadService, Android Auto, Widgets
app-desktop, app-android      entry points, CLI flags, platform wiring
docs/            design-spec.md, provider-contract.md, architecture-invariants.md, machine-guardrails.md
packaging/       desktop entry, icon, packaging notes
```

### Core architectural contracts (full 56 KB catalogue in `docs/architecture-invariants.md`)
- **The queue & playlists are Valen's.** Adapters play one track; `PlaybackCoordinator` owns queue, index, and now-playing and is the only thing UI talks to. `MusicProvider` (`docs/provider-contract.md`) is the contract.
- **The UI never knows which service is playing.** It reads `ProviderId` for labels only.
- **One song menu.** Anything showing a song opens `LocalSongMenu` (`SongMenuHost`); never build a second menu inside a screen.
- **No browser for YouTube Music or SoundCloud.** Chrome belongs to Spotify alone and launches lazily on first use. On Android, Spotify relies on `SpotifyRelay` and `LoginTransport` (Revera `X-Requested-With` workaround — never remove).
- **Sound effects are one value (`core/Sound.kt`).** Applied by FFmpeg (`FfmpegEffects`) on desktop and `SoundDsp` inside `ExoAudioPlayer` on Android; `SoundEffects.responseDb` is the shared curve.
- **Cross-service copies are strict (`TrackMatcher`/`SongTitle`), downloads never touch Spotify DRM, and updates require verified manifest + SHA-256.**
- **No frame loops.** Read moving playback position only inside seek/player bars (`rememberPosition`) and active lyrics/visualizers; paused/settled screens must burn `0 of 20` idle frames.
- **Always consult [docs/architecture-invariants.md](docs/architecture-invariants.md)** before editing playback recovery, caching, lyrics, Taste/MixEngine, artist merging, downloads, Discord RPC, Windows host/MSI, or Android services.

---

## 4. Design system — rules for any visual work

Read `docs/design-spec.md` before changing pixels. Direction: a dark page in one colour (the playing cover's, in tones), floating liquid-glass chrome, and a street layer drawn in one pen (the owner's tag `TagStrokes.kt` and its round marker). Motion-led: **glass pours and wobbles, paint is written and poured, paper is slapped and taped.**

- **Tokens, not literals.** Sizes/shapes from `Dimens.kt` and `Shapes.kt` (`Space`, `Radii`, `Layout`), colours from `ValenColors`, motion from `Motion.kt`, type from `Type.kt`. Add genuinely new tokens to both the token file and `docs/design-spec.md`.
- **One colour, in tones.** `ValenColors` reads `ValenScheme` (`Tonal.scheme(seed, black)`, default `#E84C8B`). Use semantic roles (`Primary`/`OnPrimary`, `Container`/`OnContainer`, surface steps) — never raw artwork colours, never a second hue, never neon glows. At most one wash per screen.
- **Hierarchy = surface step on the black page.** Glass (`GlassSurface`) is for floating chrome only and stays *outside* `ValenApp`'s `Wall` (so glass never sees glass). Phone sheets over `FullScreenSheet` stay opaque (and scrimless when non-modal like A–B Loop Tape). `drawGlassLight` must be clipped to its shape.
- **Street marks (`components/Street.kt`)** are paint on the wall, never on chrome and never on text read to use the app. No graffiti fonts; no uppercase labels; Material Symbols Rounded icons only; hit targets ≥44dp; rows truncate at one line.
- **Type:** Bricolage Grotesque is the app's voice (titles, wordmark); Inter is the music (song titles, artists, controls), tabular numbers for times (`timeStyle`). Song titles are never in Bricolage.
- **One pressable:** `Modifier.tap` or `IconTap` (no ripples).
- **Responsive by width, not platform (`ValenApp.kt`):** ≥1000dp floating side panel + player dock; 700–999 icon rail; <700 tab bar + mini player + full-screen sheets. Screens draw edge to edge inside `ContentColumn`. Android and desktop share every screen (`expect/actual` only for platform differences).
- **Artwork** crossfades (never shimmers); keep tone extraction off composition callbacks (`measure = true` on playing song only).
- **Commands go on `LocalAppScope`**, never a screen's `rememberCoroutineScope()`.
- **Pre-rendered 3D props** (`tools/tv/render_tv.py`, `tools/can/render_can.py`): re-run the Python renderer to change models, never hand-edit generated WebP frames.

---

## 5. Debugging and machine guardrails (highlights)

Full 14.5 KB guide in [docs/machine-guardrails.md](docs/machine-guardrails.md) — read it before touching XWayland, Chrome/Helium launcher, `ffplay`, Android WebViews/emulator, or packaging. Daily footguns to never hit:

- **Never `pkill -f` / `pgrep -f`.** A pattern matches the agent's own shell and kills the session. Kill by scanning `/proc/*/cmdline` matching `argv[0]`.
- **One Valen at a time.** Instances share the Chrome profile (`SingletonLock`), DevTools port 9333, and MPRIS bus name.
- **Every text field carries `Modifier.typing()`** (`ui/Keys.kt`), or Space pauses playback while typing.
- **No `AnimatedContent` (or subcomposition) inside every row of a lazy list** — triggers Compose `RectManager` teardown crashes (`LayoutNode N not found in RectList`). Animate properties with `Animatable` instead.
- **A new method on a service interface (`MusicProvider`, `ArtistCatalog`, `PlaylistCatalog`…)** must also be forwarded by desktop's `RetryingProvider` (test with a fake adapter in `ProviderRecoveryTest`, not reflection).
- **Never open AWT's `FileDialog` (or anything calling `gtk_init`) inside Valen** — GTK 3's accessibility bridge aborts the JVM (`SIGABRT`). Use `zenity`/`kdialog` in a separate process (Swing `JFileChooser` fallback).
- **Android `Regex` is ICU** (escape literal `{`/`}`), **close every `ImageComposeScene.render` native image**, and in `ShellSmokeTest` click below-the-fold buttons via `performSemanticsAction(SemanticsActions.OnClick)`, never `performScrollTo()`.

---

## 6. Definition of done for a change

1. Compiles for the affected modules (`:core`, `:ui`, `:app-desktop`, and `:app-android` when shared code or `host/android` changed).
2. Relevant tests pass (`:core:jvmTest`, `:ui:jvmTest`, plus module tests); new behavior gets a test in `core/src/jvmTest` or `ui/src/jvmTest` (`ShellSmokeTest.kt` / `NewFeaturesUiTest.kt`).
3. UI work is verified visually with `--screenshot` at `1600×900` and `390×844` (plus `2200×1200` for wide layouts), **motion GIF + contact sheet** via `VALEN_CAPTURE_FRAMES` for animated work, and `VALEN_CAPTURE_IDLE=1` (`0 of 20` at rest).
4. No hardcoded colour, size, curve, font, or credential; SPDX headers intact; `docs/design-spec.md` and `docs/provider-contract.md` updated when visual or provider contracts change.
5. One `✅` line summarizing the milestone.
