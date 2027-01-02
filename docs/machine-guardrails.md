# Valen Debugging & Machine Guardrails

Complete platform, host, browser, audio, Android, and Compose debugging guardrails extracted verbatim from `AGENTS.md` §5 so `AGENTS.md` stays under Antigravity's 24 KB rule limit.

---

These cost hours before; do not relearn them.

- **Tiled windows under XWayland**: niri, sway and Hyprland resize the frame but XWayland leaves
  AWT's content window at the size it was created with, so the UI draws in the corner of a larger
  window. `Main.kt` sets AWT's own non-reparenting switch (`awtWMNonReparenting`, what
  `_JAVA_AWT_WM_NONREPARENTING=1` sets) through reflection when it sees `NIRI_SOCKET`, `SWAYSOCK`,
  `HYPRLAND_INSTANCE_SIGNATURE` or `I3SOCK`. Both halves are required: without
  `--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED` in `app-desktop/build.gradle.kts`
  (`jvmArgs`, so it is in the packaged launcher too) the reflection fails and the window silently
  regresses. Reparenting desktops are deliberately left alone. Verify with
  `xwininfo`-style geometry: the `Valen` frame, `Content window` and `sun-awt-X11-XCanvasPeer`
  must report the same size after a compositor resize.
- **Never `pkill -f` / `pgrep -f`.** A pattern matches the agent's own shell and has killed the
  session three times. Kill by scanning `/proc/*/cmdline` and matching `argv[0]`:
  `.endswith('/bin/Valen')`, `== '/usr/bin/ffplay'`, or `.endswith('/chrome')` with
  `--user-data-dir=/home/dodo986/.local/share/valen/chrome`.
- **One Valen at a time.** Instances share the Chrome profile (`SingletonLock`), DevTools port 9333
  and the MPRIS bus name. A second instance steals `next` or fails to register MPRIS.
- **Stale Chrome singletons**: only delete `~/.local/share/valen/chrome/Singleton*` when no Chrome
  with that profile is running.
- **Headless is read from the process, never from `/json/version`.** Valen launches the headless
  engine with an ordinary user agent (the Web Player refuses a headless one), so the endpoint's
  `User-Agent` says "Chrome" and a UA check answers "visible" forever — Connect then did nothing,
  silently, for every service. `ChromeLauncher` scans `ProcessHandle.allProcesses()` for
  `--remote-debugging-port=9333` without a `--type=` (renderers and zygotes repeat the launch flags),
  and a sign-in replaces a headless browser even when an earlier run started it. `ensureVisible()`
  returns false with a reason and the sign-in publishes `SessionState.Unavailable`: a Connect that
  cannot show its page must say so.
- **The browser's argv comes from `/proc/<pid>/cmdline`, not `ProcessHandle.Info.commandLine()`.**
  On this machine OpenJDK answers that with argv[0] alone for the Helium browser process
  (`/opt/helium-browser-bin/helium `, `arguments()` empty) while `/proc` holds the complete NUL-separated
  line. Every process check therefore saw no browser: `isHeadless()` said "cannot be read" (the exact
  Connect error the user hit), `stopBrowser()` found nothing to stop, and a sign-in could not replace
  a leaked headless engine. `ChromeLauncher.procCommandLine(pid)` is the source; `ProcessHandle`
  supplies pids and signals only. `ChromeLauncherTest` pins it with a process whose argv has a marker.
- **The browser announces an ordinary Chrome user agent, in a window too.** The Web Player refuses a
  brand build by name (Helium, Edge, Brave) and a headless engine too, so `ChromeLauncher` passes
  `--user-agent=` on every launch, built from the *engine's* major version. Take it from the version
  output's `Chrome`/`Chromium` number: Helium prints "Helium 0.21.3.1 (Chromium 157.0.8103.78)", and
  reading its own 0.21.3.1 produced `Chrome/0.0.0.0`, which Spotify answers with "Unsupported
  browser" — no player, so every bridge call times out behind it. `ChromeLauncher.userAgent` caches
  the *complete* line: caching only the concatenation's tail made every launch after the first send
  an agent with no Mozilla prefix, and a sign-in's replacement is exactly such a launch.
- **The private Chrome profile belongs to the user** (signed out on this machine until they sign in).
  Do not clear it; do not log in on their behalf. Sign-out is the app's own Disconnect, which deletes
  that service's session cookies.
- `playerctl -p valen status|position|next|play` is the fastest end-to-end check that playback,
  queue and MPRIS are actually connected.
- MPRIS state is derived from `PlaybackCoordinator.snapshot`, which is updated from the provider's
  `player` flow every 250 ms. If MPRIS says Paused while audio plays, the provider flow is stale.
- Spotify page needs focus emulation (`Emulation.setFocusEmulationEnabled`) or it never fetches
  media; `CdpHost.activate()` does this before a play. Keep it.
- The Gradle/Skiko "version mismatch" warning is benign.
- **ffplay lies about failure: exit 0 is not an end.** It exits 0 when a stream will not open
  (missing file, refused connection, 403), which silently skipped songs. `FfplayPlayer` counts exit 0
  as an end only once sound came out, and takes the error text from the `-stats` line's tail. Its
  clock keeps running over silence when the stream starves, so a stall is `aq=0KB` held for
  `stallAfterMs`, not a still clock. Every public op goes through one mutex (an effects restart that
  raced a seek left two ffplay processes).
- **ffplay's `-ss` is not exact, so the position is taken from its clock.** It lands on the nearest
  seek point: a YouTube WebM asked for 37.3 s began at 34.98 s, so after every seek, sound change
  (each one restarts ffplay where it was) or recovery the lyrics ran seconds early. `FfplayPlayer`
  runs ffplay with `-loglevel level+info`, reads the stream's `start:` from its description (an
  MPEG-TS clock starts at 1.4 s), and anchors the position at `clock × FfmpegEffects.clockScale −
  start` (a turntable's `asetrate` scales the timestamps; atempo and rubberband keep them). Info
  lines never reach the error text shown to a person. `FfplayPlayerTest` pins WebM, a 1.25× tempo,
  a turntable and MPEG-TS against where sound really began.
- **Compose resources in an Android library need `androidResources { enable = true }`** in `ui`'s
  `android { }` block (AGP's KMP library plugin). Without it the APK has no fonts or drawables and
  the welcome screen crashed with `MissingResourceException` on its first image.
- **A page script announces with the latest injection's number** (`window.__mspPageGen` read at
  announce time, not captured once). Android's WebView reports a page load again for a web app's own
  in-page navigations; an announce carrying the first injection's number was refused by
  `PageBridge` forever after, and the page never became ready.
- **The Web Player's load watchdog needs its page starts counted.** `WebPlayerHost.pageStarts` is
  incremented in `onPageStarted`; without it (as it was until 2026-11-15) `watchLoad` reloaded the
  Spotify page at about 4, 12, 24 and 40 s after every load, each reload wiping the song just asked
  for back to the account's last one ("shows another song, plays neither"). Debug builds log the
  bridge as `ValenSpotify`. On the API 35 emulator (WebView 124) a signed-in play still does not
  start: the page registers its player device (track-playback 200, connect-state hidden observer
  200, dealer socket open), `player/command` and `connect/transfer` from the device to itself answer
  200, but no command ever comes back down the dealer socket, so no license or audio is fetched.
  That was not the WebView's age: it is `X-Requested-With`. Every WebView request carries
  `X-Requested-With: <package>` (current WebViews no longer let an app turn it off), and Spotify
  answers a Connect command carrying it with 200 and never delivers it. `SpotifyRelay` (a condensed
  port of Orpheon's `ControlRelay`) wraps the page's `fetch` at document start and sends every
  `connect-state`/`track-playback` request from the app with OkHttp, the page's own headers and
  identity, without the mark; with it the emulator and a phone play. Never remove it.
- **Spotify's sign-in needs the same relay, for the same reason.** The login page's `POST`s to
  `accounts.spotify.com/login/code/send` and `/login/code/verify` carry the WebView's
  `X-Requested-With` too, so Spotify answers them 200 and never delivers them: no e-mail code, no
  sign-in (this is what froze Spotify on Android). `LoginTransport` wraps the page's `fetch` at
  document start (only on `accounts.spotify.com`), relays exactly those two paths from the app, and
  writes every `Set-Cookie` back into the page's `CookieManager` — attributes and order kept, so the
  session lands in the profile as a browser's would; on API 34+ it goes out on the platform's
  Chromium stack (`PlatformStack`), below it on OkHttp. The sign-in page must present the phone's
  own mobile Chrome (`MobileIdentity`: UA and client hints agreeing, the 2026-11-16 trap again)
  while the player page must be the desktop identity; `onPageStarted` switches back as Spotify hands
  the page to `open.spotify.com`. `LoginDiagnostics` and the `sign-in step #n` /
  `sign-in transport:` lines keep only stage, host, endpoint and status — never a cookie, a
  `Set-Cookie`, a header, a body, an e-mail or the code. Ported from Revera at `c0b705c` (NOTICE);
  `LoginTransportTest`, `LoginDiagnosticsTest` and the mobile cases in `BrowserIdentityTest` pin the
  allow-list, the cookie preservation, the log hygiene and the UA/hints agreement.
- **A snap or Flatpak browser keeps Valen's profile inside its own folder.** It cannot write to
  `~/.local/share/valen/chrome` (a hidden folder of the home directory), so Chromium fell back to
  a profile that died with the window: the sign-in was gone at every start and each start opened a
  sign-in window (a tester on Ubuntu's snap Chromium). `ChromeLauncher.systemBinary` prefers an
  ordinary install, and `profileFor` puts a sandboxed browser's profile in
  `~/snap/<name>/common/valen-chrome` or `~/.var/app/<id>/data/valen-chrome`. `sandboxOf` reads
  Ubuntu's `chromium-browser` launcher script to see the snap behind it.
- **The Android emulator** is `valen-test` (API 35, google_apis x86_64, pixel_7) under `.tools/avd`.
  Only `-gpu host` works on this machine (swiftshader and guest renderers crash with "bad color
  buffer handle"). Keep test playback silent: `pm clear app.valen.debug`, then write
  `{"volume":0.0,"onboarded":true}` to `files/settings.json` through `run-as app.valen.debug`
  before launching. A debug build logs the sink (`ValenAudio`: stream host, states, "effects chain
  on") and every user-facing message (`ValenNotice`); `dumpsys media_session` shows what the lock
  screen sees. Drive it with `uiautomator dump` + `input tap` (match labels exactly: "Allow" is also
  a dialog title). WebViews are debuggable in a debug build: `adb forward tcp:N
  localabstract:webview_devtools_remote_<pid>` exposes them over CDP. `$ADB emu kill` when done.
- `--screenshot` needs ~5 s settle; a shorter settle produces half-loaded artwork in the PNG.
- **Android's `Regex` is ICU.** A bare `}` (or other syntax the JVM forgives) throws
  `PatternSyntaxException` there, inside a class initialiser, as an `ExceptionInInitializerError`
  that no `catch (e: Exception)` sees: the lyrics crashed the app this way. Escape literal braces
  and check new patterns on the emulator. `LyricsBook` now treats any `Throwable` from a source as
  that source failing.
- **Every `ImageComposeScene.render` returns a native image: close it.** The capture loop kept
  them for the finaliser and a 75 s settle grew past 1.8 GB, which looked like an app leak.
- **In `ShellSmokeTest`, press a button below the fold with `performSemanticsAction(SemanticsActions.OnClick)`,
  never `performScrollTo()`.** The tests step the clock by hand; `performScrollTo` on a freshly
  opened page waited for idle forever (minutes of software rendering, then a killed build). Put
  `@Timeout` on a new test that drives many screens.
- **No `AnimatedContent` (or other subcomposition) inside every row of a lazy list.** A
  plus-to-tick `AnimatedContent` in `ResultRow` made Compose throw `LayoutNode N not found in
  RectList` (its spatial index, `RectManager`) when the list's rows were taken down — on leaving
  Search, and in 3 of 4 search captures; without it, 7 of 7 were clean. Animate one composable's
  own properties instead (the row's + now pops on `Animatable`). `--screenshot` prints a failed
  teardown as "tearing the window down failed" and `VALEN_CAPTURE_TRACE=1` prints the stack.
  Not the same thing: a capture that sends pointer events on Search (`VALEN_CAPTURE_CLICK`, even
  on empty space) trips that error too, and so did the untouched v1.0.0-alpha.10 (2 of 3 runs);
  it is the offscreen scene's synthetic pointer, not a regression. Judge a click capture by its
  frames.
- **A new method on a service interface (`ArtistCatalog`, `PlaylistCatalog`, `MusicProvider`…)
  is also passed on by the desktop's `RetryingProvider`**, which stands in for Spotify. A method
  with a default answer compiles without it and quietly answers for the wrapper instead: Spotify's
  albums and playlists in search were empty that way while YouTube Music's (not wrapped) showed.
  Check it with a fake adapter that answers (`ProviderRecoveryTest`), not by reflection: Kotlin
  gives the wrapper its own copy of every default, so a "declared" check passes either way.
- **Every text field carries `Modifier.typing()`** (`ui/Keys.kt`). The desktop window's shortcuts
  run on keys nothing inside took, and a text field takes only the character a key types, not
  the key: without the mark, Space in a new field would pause the music as it typed a space. The
  mark is also what lets a mouse press outside the field let go of it (`blurOnOutsideClick`).
  Put it on the field's capsule when the capsule has buttons of its own (Search's clear), so a
  press on them keeps the caret.
- **Never open AWT's `FileDialog` (or anything else that runs `gtk_init`) inside Valen.** On this
  machine GTK 3's accessibility bridge aborts the JVM in `g_bus_get_sync` (SIGABRT under
  `atk_bridge_adaptor_init`), so the profile's "change picture" killed the app on every click.
  The desktop picker runs `zenity`/`kdialog` as a separate process off the UI thread, with
  Swing's `JFileChooser` as the fallback (`ui/src/jvmMain/.../profile/ImagePicker.jvm.kt`,
  pinned by `PicturePickerTest`). `coredumpctl info <pid>` is how this was found.
