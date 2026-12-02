# Valen — TODO

## P1 — Go All In
- [x] Fix Android's Spotify — Revera's sign-in relay ported and verified (2026-11-28; see HANDOFF.md).
- [x] Windows support — one build host, one installer `.exe`, no SMTC (2026-11-29). Folders via
      `PlatformDirs`, programs via `Programs` (it also looks where winget/scoop/choco put things
      without touching this process's PATH), the browser kept alive by a job object, pause through
      ntdll, Discord over a named pipe, Chrome bundled as an application resource. Sign-in on Windows
      runs in Valen's own browser and the session is read from its jar: Chromium's App-Bound
      Encryption means no other browser's cookie store can be read there, whatever browser you use.
      Not done: SMTC (media keys / now-playing on the lock screen) is deliberately out of this pass —
      the browser is launched with `HardwareMediaKeyHandling,MediaSessionService` off, so nothing
      else claims the keys either, and Valen has no Windows media integration yet. MPRIS stays
      Linux-only and fails quietly elsewhere. Known limit: the release badge art still reads
      "linux + android".
- [x] Windows playback polish — Discord RPC, buffering, bundled FFmpeg, no browser traces
      (2026-11-29). Discord's RPC is a synchronous named pipe: the old blocking write deadlocked
      against Discord's own reads, so it is now overlapped I/O with a per-op event (`Windows.NamedPipe`,
      `WindowsPipeTest`). Songs buffered because ffplay dropped a starved HTTP stream and because
      pause used a Unix signal Git Bash cannot deliver on Windows: ffplay now reconnects
      (`-reconnect …`, http(s) only) and `UnixPauser` returns null on Windows so the sink closes and
      reopens at the same place. The installer carries FFmpeg (`scripts/windows-ffmpeg.ps1`, BtbN
      win64 LGPL shared build staged to `app\resources\ffmpeg`, found by `BundledTools`/`Programs`
      ahead of anything installed) — no manual install. The headless browser leaves no trace: it is
      closed by CDP `Browser.close` on its port (Windows cannot read a process's command line, and
      the launcher stub exits normally while the real browser lives on), `initial_preferences`
      suppresses its desktop shortcut, and a job object is the crash guard. The desktop
      "Google Chrome" icon a tester saw came from Chrome's own installer, not Valen.
- [x] Windows updates install themselves with one press, no race (2026-11-29). jpackage's `.exe` is
      `msiwrapper`, not a WiX bundle: it extracts an embedded MSI and hands every argument to
      `msiexec /i`, so `/quiet /norestart` installs silently — and the wrapper does not elevate
      itself, which a quiet per-machine install cannot ask for, hence `-Verb RunAs`. One helper now
      does the whole press (wait for Valen's pid, install quietly, note a failure, start Valen from
      the same path); `install` answers `HandedOver` and Valen quits as part of the press. The old
      two-helper path raced: Restart started the old `.exe` while the installer was replacing it.
      A refused prompt still brings the old Valen back and leaves `<release>:<exit code>` in
      `updates/install-note.txt`, read once on the next look (`UpdateInstaller.pendingFailure`) and
      shown as Failed with Try again. `WindowsUpdateTest` runs the real script against stub
      installers (no UAC, nothing installed); `GithubUpdaterTest` pins the note.
- [x] Windows installer version carries the pre-release, so an update replaces the old install
      (2026-11-29). Every alpha used to build as MSI `1.0.0` — and `Valen.exe`'s file version was
      that same `1.0.0` — so the Upgrade table (`max=[1.0.0]`, exclusive) detected nothing:
      `RemoveExistingProducts` removed no old product, a second "Valen 1.0.0" stood beside the
      first, and the equal-version launcher was a file MSI's default rules leave alone (the
      unversioned jars were replaced, so the app did update). Now the installer's version is four
      numbers, the last the stage's rank (`ValenVersion.installerVersion`, the same rule as `code`:
      alpha 100+N, beta 200+N, rc 300+N, release 999), made once in the root build. Compose's
      `WindowsVersionChecker` accepts three only, so the DSL keeps three and the
      `AbstractJPackageTask`s are given four in an `afterEvaluate` — both the app image (the
      launcher's version resource) and the installer (the MSI reads each file's version from the
      file). Verified on a built `Valen-1.0.0.123.exe`: embedded MSI `ProductVersion 1.0.0.123`,
      unchanged `UpgradeCode`, upgrade row detecting everything below it; `ValenVersionTest` pins
      the mapping and its order. Linux is untouched (the .deb has its own `~` version, the AppImage
      is named for the release). A machine that already updated between alphas keeps its older
      duplicate entry: the upgrade removes the one product it detects.
- [x] Heavy animations no longer lag (2026-11-30). The glass was re-running its dearest work every
      frame: the menu's height spring rebuilt the AGSL lens shader per frame (the effect was keyed by
      size), the song sweep and the pointer glint redrew the blurred backdrop at the display's rate,
      and every page pour or scroll re-blurred the backdrop behind every piece of chrome (a
      full-screen `saveLayer` for the vibrancy, then blur, then lens — 60–120 times a second). Now
      each surface's chain is built once and a resize only moves the lens's rect/radius uniforms;
      vibrancy rides in the chain (no saveLayer) with the veil drawn plain over it; all glass light
      (hairline, rim, sheen, glint, sweep, orbit) lives in its own layer; and the backdrop is sampled
      at most every 33ms while it moves (`Glass.backdropStep`), with lone changes and the final frame
      landing at once. `LensShader`, the fallbacks and every look are unchanged.
- [ ] Protect Spotify playback from DMCA (still waiting for Spotify to open source).
- [ ] Device sync: One profile across Android and desktop.
- [ ] [NoteBurner](https://www.noteburner.com/en1/) as a playback source (said to have a HUGE database).
- [ ] Supabase backend + online accounts (? maybe), optional for sure.
- [x] Fix the bottom island. Unified phone `BottomIsland` (single 30dp liquid-glass shell blooming vertically from the 60dp tab row to 118dp with a 56dp player row, `LiquidHeart`, `LiquidWait`, directional swipe-to-skip peek, and 2dp running-paint seam) and upgraded desktop `PlayerBar` (`1120dp` max width, `LiquidHeart`/`Lyrics`/`Sound` quick-actions with 4dp marks, cover hover polish, and right-click song menu).
- [ ] Floating lyrics like Mochy.
- [ ] An anime mascot.
- [x] Search bar for the playlist import page.
- [x] Fix some songs skipping.
- [x] A better lyrics API, or fix Lyperia drifting.
- [ ] Better UI/UX and much cooler animations.
- [ ] Ad blocker for Spotify (maybe with a Go daemon?).
- [ ] Look for bugs in the backend.
- [x] Discord RPC settings.
- [x] Discord RPC ships on (2026-11-29). `PresenceSettings.enabled` defaults to true, so a first
      launch shows the card with nothing to flip; Settings → Discord turns it off. The store encodes
      defaults, so a `settings.json` written while it was off keeps its `false`.
- [x] Youtube playlist imports limited to 100 tracks.
- [x] soundcloud playlist import + search
- [x] youtube album covers low res

- [x] private mode
- [x] dont cache long podcasts so that your disk doesnt shit itself or delete the cached songs

- [x] Fix the algorithm throwing random slop into the queue.
      
  - Near-rewrite of the algorithm
  - Known limits: a noisy related list can still name a genuinely unrelated real artist (now only
    one whose page returns songs and which is corroborated or top-ranked); the already-saved log
    keeps its old listening as "real" (a generated mix played before this change is not marked);
    "Less like this" and "Don't recommend this song" in the song menu are the manual
    fixes
