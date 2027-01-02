# Valen Architecture Invariants

Complete historical invariant catalogue extracted verbatim from `AGENTS.md` §3 (and the core Taste/MixEngine invariant from §4) so `AGENTS.md` stays under Antigravity's 24 KB rule limit without losing any contract detail. Consult the relevant bullet before modifying playback, providers, lyrics, caching, downloads, Discord RPC, Windows packaging, or mixes.

---

Key invariants:

- **Spotify runs on Android again, through Revera's sign-in relay.** `valen.android.spotify`
  ([gradle.properties](gradle.properties), default true) becomes `BuildConfig.SPOTIFY`. False leaves
  Spotify out of an Android build entirely: `ValenRuntime` makes no Web Player, no sign-in and no
  adapter, the UI lists `coordinator.services` so nothing offers it, and a saved Spotify song plays
  from another service's copy of the same recording. Spotify patched in-app sign-ins: the login
  page's e-mail-code `POST`s to `accounts.spotify.com/login/code/send` and `/login/code/verify`
  carried the WebView's `X-Requested-With`, so Spotify answered them 200 and never delivered them —
  no code, no session. `host/android/.../LoginTransport` (Revera's workaround at `c0b705c`; see
  `NOTICE`) wraps the page's `fetch` at document start, relays exactly those two paths from the app
  without the mark, and writes every `Set-Cookie` back into the page's cookie jar; `PlatformStack`
  sends them on the platform's Chromium stack on API 34+. The sign-in page is the phone's own mobile
  Chrome (`MobileIdentity`) and the player page switches back to the desktop identity
  (`BrowserIdentity`) as Spotify hands the session over. Sign-in, session retention across a restart
  and playback were verified on the API 35 emulator (2026-11-28). Never remove the relay: without it
  the code request is "sent" and never arrives.
- **Updates come only from a release's manifest, and nothing unverified is installed.** The version
  lives in `gradle.properties` (`valen.version`); the root build makes its number
  (`ValenVersion.code`, also Android's `versionCode`) and both must stay in step (`ValenVersionTest`).
  It also makes the installer's version (`ValenVersion.installerVersion`): four numbers, the last the
  stage's rank (alpha 100+N, beta 200+N, rc 300+N, release 999), because Windows' MSI removes the
  installed copy only when the new ProductVersion is newer — three numbers leave every alpha at
  `1.0.0`, so an update removes nothing and a second entry stands beside the first.
  `GithubUpdater` takes a release only when its tag is a newer version and its
  `valen-release.json` names the same version and number and a file for this platform. The file is
  handed to the installer only when its size and SHA-256 match. Looks use ETags, so a 304 costs no
  rate limit, and a 403/429 is waited out. One piece of work at a time. The AppImage is replaced by
  a rename in its own folder (never a half-written file under its name); Restart waits for this
  process to exit before starting the new one (one Valen at a time). Android checks package, number
  and signer before `PackageInstaller`, and downloads by itself only off metered networks. Nix,
  source builds and the debug app are only told. A ready release is shown by the UI's update sheet
  (`ui/update/UpdateSheet.kt`), by itself once per release a run, unless "Later" holds it (a day,
  for that release: `UpdatePrefs.laterCode/laterUntil`); Settings → About's row opens it too. The
  sheet reuses the song menu's containers (`PouredPanel`, `PouredSheet` in `ui/menu/MenuHost.kt`).

- **The queue is Valen's.** Adapters play exactly one track. `PlaybackCoordinator` owns
  queue/index/now-playing and is the only thing the UI talks to. Never let an adapter invent a queue.
- **The UI never knows which service is playing.** It reads `ProviderId` for labels only.
- **`MusicProvider` is the contract.** See `docs/provider-contract.md`. Additions go there first.
- **One song menu.** Anything that shows a song opens `LocalSongMenu` (`MoreButton`,
  `songMenuOnRightClick`, `rememberSongMenuOpener` for a long press) with a `MenuOrigin`; the shell
  draws it (`SongMenuHost`). Never build a second menu inside a screen.
- **Every list but Liked songs takes songs** (`Playlist.takesSongs`). A list read from a service or
  a mix (`isSourced`) keeps what was added and removed here in `added`/`removed`, and a rename in
  `renamed`: `PlaylistLibrary.add` (refresh and remake both go through it) lays them back over the
  source's songs. User-initiated additions, removals and renames on a service playlist go through
  `PlaylistManager` (`addTrack`, `removeTrack`, `renamePlaylist`), which confirms the remote write
  first; creating a playlist in a service goes through `PlaylistManager.createPlaylist`.
  "Liked songs" is the fixed id `liked`, made on the first like, gone with its last song.
- **Sound effects are one value** (`core/Sound.kt`, `SoundEffects`, in `AppSettings.sound`), applied
  by the player that plays: FFmpeg on the desktop (`libs/audio/FfmpegEffects`: an `ffplay -af`
  graph; ffplay takes filters at start-up only, so a change restarts the stream where it is after
  220ms of stillness, the clock re-based for a speed change) and `libs/audio/SoundDsp` inside
  ExoPlayer's audio chain on Android (`host/android/ExoAudioPlayer`; it runs ahead of ExoPlayer's
  own speed/pitch, which are `PlaybackParameters`; a change applies on the next buffer, no
  restart). The reverb differs on purpose (a convolution with Valen's room on the desktop, a
  Freeverb network on a phone); everything else must mean the same (band Q, shelf slope, cut Q,
  echo law, compressor curve), and `SoundEffects.responseDb` is the curve both apply:
  `FfmpegEffectsTest` checks the graph against the machine's FFmpeg and `SoundDspTest` checks the
  arithmetic (tone vs `responseDb` within 0.3 dB, limiter, tails, 8D, cost ≈1 % of real time).
  The Web Audio engine (`core/SoundWebAudio.SCRIPT`) belongs to the page adapters no app builds now;
  `node tools/sound/check-webaudio.mjs <chrome> <scratch>` still checks it in a muted headless
  Chrome. The page engine must never route an element that would go silent: not
  before its AudioContext runs, not while a CORS reload is pending, never a tainted (cross-origin
  without CORS) or DRM element — Spotify reports `EffectSupport.None` for that reason. YouTube Music's
  CSP refuses worklets, so the engine uses built-in nodes only (pitch is a two-tap delay shifter).
- **Android back is layered.** The UI's `SystemBack` handlers (menu, sheets, a place back to Home)
  register as it composes, above `MainActivity`'s callbacks; `MainActivity` re-adds the sign-in's
  own back on top each time a sign-in opens, so back closes the sign-in page first.
- **Playlists are Valen's, like the queue.** `core/Playlists.kt` owns them and persists
  `$XDG_DATA_HOME/valen/playlists.json`. Adding or removing a song, renaming a sourced service
  playlist, or creating a playlist on a service writes to the original via `PlaylistCatalog`
  (`addTrack`, `removeTrack`, `renamePlaylist`, `createPlaylist`); sign-in and edit permission are
  required, and cross-service songs are matched to the destination catalogue first. No automatic
  upload of old local edits is implied. An imported
  song already on a playable service is kept exactly, others are matched across services, and what
  nothing matches stays visible as unmatched — never replaced by a different recording. Re-importing
  a source refreshes it in place (`PlaylistSource.key`). Account lists are read through the
  browser session the service's page already holds; YouTube Music and SoundCloud must not open a
  browser for browsing.
- **Desktop YouTube Music and SoundCloud never open a browser.** Chrome belongs to Spotify alone and
  starts on first use (headless by default), never at boot.
- **Android plays YouTube Music and SoundCloud natively too** — the same `providers/native`
  adapters and resolvers as the desktop, with `ExoAudioPlayer` as the sink. Their hidden WebViews
  are for signing in (and the cookies the account's playlists are read with) and never load a page
  on their own. Music in a hidden page was the old way, and YouTube's own player in it stopped
  fetching after the first minute of every song on the emulator. `ExoAudioPlayer` lives on the main
  thread, holds the audio focus (a call or unplugged headphones pause it, reported like any other
  pause), and its `play` throws when the stream will not open, so `NativePlayback` re-resolves an
  expired address. A media session that is rewritten on every 250 ms tick is a bug:
  `PlaybackService` only re-publishes what its own clock could not have predicted (`onCourse`).
- **The player can be lent, and is given back as it was.** `PlaybackCoordinator.lend()` keeps the
  queue, the song, its place and whether it played; `playLent(track, startMs)` plays a song as a
  queue of its own (a signed-out service's song from a copy, or quietly nothing); `giveBack()` puts
  everything back — playing from the same place if it was playing, otherwise parked there like a
  restored session — and `keepLent()` ends the lend with nothing put back (the recap's "Play
  these"). While lent nothing counts as listening (the tick), no skip is held against a song, and
  `saveSession` writes nothing, so a crash mid-story leaves the person's own session on disk. Only
  "Your week" borrows it (`ui/recap/WeekStory`), from a `DisposableEffect`, so every way out gives
  it back. `RecapTest` pins both ways back.
- **The weekly recap is counted by day, in the device's own time.** `ListeningLog.daily` keeps the
  last 63 days (`DAILY_KEEP_DAYS`) by local epoch day: each song's time and starts, and the time by
  hour. `Listened` keeps what it takes to play a song again (length, uri, page) and when it was
  first heard. `ListeningLog.week(today)` is the last seven days: when counting began inside them
  the whole log is the week (the totals as they are, and no "new to you"); otherwise the days are
  added up. The day bars take the larger of the local day and the older UTC `days`. The Home and
  profile card shows by itself on Sunday and Monday (`recapDue`), or every day with Settings →
  Test (`AppSettings.recapAlways`); the story itself never opens on its own.
- **Private mode stops the counting, not the player.** `AppSettings.privateMode` — the eye with a
  line through it at the foot of the side panel, and Settings → Playback's first switch — gates
  every write that records listening: the 250 ms tick does not `stats.count`, `next()` holds no
  early skip, and `DiscordPresence` clears its card and rests at `Off` (its wait follows the whole
  `AppSettings`, so the switch wakes it). The taste, the stats and "Your week" are made from that
  log, so while it is on they freeze rather than reset; what was counted before the switch stays.
  Playback, the queue, the saved session, playlists, search, downloads and MPRIS are untouched.
- **On a phone the catalogue's pages are a page of the wall, not a sheet.** `PhoneApp` shows
  `Route.Artist` inside the `Wall` while it is in `nav.over`, so the mini player and the tab bar float
  over an artist, a release or a service's playlist as over any place (they used to be a
  `FullScreenSheet` that covered both). A sheet opened before them (the stage an artist was opened
  from) steps aside while they show and comes back when Back closes them (`sheetShown`: a sheet
  shows only when it is above `Route.Artist` in `nav.over`); one opened after them covers them.
- **The coordinator decides under locks and plays outside them.** `commands` (a Mutex) serialises
  decisions, `queueLock` guards queue/index, and `begin()` bumps `startGen` and returns the start
  job, which the caller joins after letting go. The job takes `starting` (one start at a time, the
  latest generation wins) and stops every other service inside that turn, so two services can never
  sound at once. A `TrackEnded` counts only for the song the queue is on (a late end used to skip the
  next song). Removing the playing row starts or parks its successor; clearing the queue silences.
  The stress tests in `PlaybackStressTest` (thousands of interleaved commands) hold all of this.
- **A service that cannot play signed out is never the copy chosen.** `MusicProvider.playsSignedOut`
  is false for Spotify; `canPlayNow` ranks a signed-out Spotify copy after a playable one in search,
  a queue move skips such songs, and a direct tap says "Sign in to Spotify to play this" instead of
  failing inside the Web Player.
- **`NativePlayback` keeps a song going.** It caches resolved addresses (8 min, 12 songs) and
  resolves the next song ahead (`prepare`, which also has the disk keep it); an early end, a failure
  after sound began, or a stall is reopened where it was (3 tries, a lookup that fails meanwhile is
  tried again, ten seconds of steady sound forget earlier drops). "Sound came out" is its own
  per-play flag: each reopen is a new stream whose own `started` is false, and judging by that made
  the second drop look like "never opened". A failure or a silent reopen in the last seconds is the
  end of the song; a stall after the last try is a failure (it used to buffer forever); an address
  from the cache that will not open is looked up once more; Play after a failure or the end opens
  the song again. Publishing and the switch to a new song hold one lock, so a late "ended" of the
  old stream cannot be reported under the new song. The coordinator also prepares the restored song 1.5 s after start, so the first Play
  is instant (tap → stream open measured at 55 ms on the emulator).
- **Songs are kept on disk, by song, never by address.** `StreamCache` (keys like
  `youtube_music-<id>`) is asked before any lookup: a song kept whole plays from disk with no
  resolve and no network. The desktop's `DiskAudioCache` (`$XDG_CACHE_HOME/valen/audio`, 3 GB, at
  most a quarter of the free space) downloads beside the stream that plays and ahead for the next
  song, in 4 MB ranges, HLS as one file, never a copy-protected playlist, never a file over an
  hour; a file appears only once complete (`.part` then an atomic move), and the folder is trimmed
  oldest-played first. Android's `ExoStreamCache` is ExoPlayer's `SimpleCache` (`cacheDir/songs`,
  1.5 GB): the player keeps what it streams (no second download), the next song is fetched ahead in
  1 MB ranges, HLS is not kept. Two traps found on the emulator: YouTube's servers slow one long
  open-ended request to about playing speed (fetch in ranges), and ExoPlayer's "for downloading"
  cache source waits for any span the player holds — a song started while it was fetched ahead
  blocked every later prefetch (use a plain cache source, and a song that starts cancels its own
  prefetch). A kept song that will not open is dropped and looked up again.
- **Provider events name their song.** `TrackEnded(key)` and `Failed(message, key)`: an end that
  arrives late, or once the service is already on another song (Spotify's page reports it that
  way), is matched by key, not by what the service shows now. A `Failed` for the song on show moves
  the music on after `FAILED_MOVE_ON_MS` (it used to stop and wait for a press); repeat-one never
  replays a failed song; five failures in a row (or the queue's length) stop there.
- **A starting service's own last song is never put back on show.** `begin()` shows the new song
  at once, but the 250 ms tick copies the active service's `player` state, and until the service
  has the new song that state still names its previous one — or, when the queue moves to another
  service, whatever that service played last, long ago. Copying it flipped the screen old → new →
  old on one skip and through songs nobody asked for (seen in the owner's recording once the stage
  poster and wash made every change loud). `begin()` notes that song (`staleKey`) and the tick skips
  a state still showing it, until the service shows anything else or `STALE_SHOW_MS` passes
  (`PlaybackCoordinatorTest`: "a service that has not moved yet…").
- **The song shown is the song Valen asked for, while the service plays it.** The tick shows
  `asked` (the queue's track handed to the service in `begin()`), not the service's own
  description, whenever the service reports that song: the same id, or the same recording
  (`recordingKey`) on the same service, as when Spotify swaps in a regional copy. Gaps (cover,
  album, length) are filled from the service. The Web Player describes a song with another size of
  cover, which made the stage's poster slap the same song on twice (once starting, once loaded);
  it also kept a playing row unmarked when the page's id differed. A different song is shown as
  the service reports it. Pinned by "the service's own description of the song asked for…".
- **What keeps the music going is not the queue until it is played.** With `keepPlaying` on (the
  default) and nothing repeating, `findMoreToKeepPlaying()` (from `prepareNext`, and when the
  setting or repeat changes) looks for songs like the queue's last five once two or fewer are left;
  they sit in `keepPlaying`, apart from `queue`, so an `enqueue` still goes before them. Only at the
  end of the queue (`decideNext` → `keepGoing()`) do they join it, their keys in `offered`: their
  listening counts as generated, and the saved session keeps that (`SavedSession.offered`). A new
  queue (`play`, `clearQueue`, `clearData`) forgets both, a radio refills itself instead, and a
  lent player (the recap) never keeps going. Pinned by "when the queue runs out, songs like it…".
- **Between two songs there is always a song on show.** `begin()` shows the new song as starting
  instead of null: Android read null as "the session ended", stopped its playback service at every
  song change, and with the screen off could not start it again. `ValenRuntime` also ends the
  session only when the queue is empty, the service holds its wake lock while a song starts, and it
  republishes only what the session's own clock could not predict.
- **Lyrics are looked up by song, not by service, and Lyprio's key is never in the source.**
  `LyricsBook` (on the coordinator) asks its sources in order (Lyprio when set up — with LiriQo
  behind it through `WordTimedFallback` for the songs Lyprio cannot time word by word: a word-timed
  answer wins, and a line-timed Lyprio answer stands when LiriQo is no better — Spotify's own card
  through `LyricsCatalog`/`ServiceLyrics`, then LRCLIB), keyed by `recordingKey` and the song's length in 4 s steps (`LyricsBook.keyOf`: a music video's intro must never take the album version's timing); a failure is
  `Failed` and never remembered as a miss (a miss is kept 3 days). Spotify is asked only signed in
  and with its Web Player already up: `SpotifyProvider.serviceLyrics` throws `LyricsSkipped` rather
  than wake the page, and the desktop's `RetryingProvider` asks only an adapter already attached
  (never `ready()`, which would launch Chrome). A skipped source keeps a miss out of the store.
  `AppSettings.lyricsMarks`/`lyricsMotion` (Settings → Lyrics) turn the pen and the motion off, and
  `lyricsPenFrequency` levels the pen (Sparse/Standard/Frequent, Standard about one sung word in
  five; a mark's gesture is chosen from the word's own kind — held, repeated, shouted, short, long —
  never at random).
  Lyprio's address and HMAC key come only from the environment, `lyprio.json`, or a build's
  own properties (`LyricsSetup`), never from the source. Release builds take the pair from
  repository secrets and the release workflow warns when they are missing, so a shipped build does
  not silently lose the primary source. The pen marks only word-timed lyrics, chosen from the song's key
  (`markWords`), and every mark is drawn from the song's time, so a seek back unwrites it.
- **No frame loops.** The UI never asks for frames on a timer it does not need: the wash drifts on
  a 200 ms `delay` (not `withFrameNanos`), the glass orbit goes round twice when a song starts and
  rests (25 steps a second, in its own layer), and screens read `coordinator.nowPlaying` (no
  position) — only the seek bar, player bar and mini player read the moving position, through
  `rememberPosition`, inside themselves. The one exception is word-timed lyrics on the stage while
  the song plays (`rememberLyricsClock`): then frames are asked for, and only the line being sung
  (each line has its own layer) reads the clock in its draw. "Your week" is the other: while the
  story is on screen its page timer (the segment filling) asks for frames, read in the segment's
  draw only; closed, it is gone from the composition. Before this a playing song kept every screen drawing at the
  display's full rate (60 frames a second on the emulator, 20–27 % of a core; now about 4 a second
  and 3–6 %). `systemReducedMotion()` (Android: animations off or Battery Saver) stops the motion
  and draws the glass solid. Check with `VALEN_CAPTURE_IDLE=1 VALEN_CAPTURE_SETTLE_MS=16000` on the
  desktop and `dumpsys gfxinfo app.valen.debug` on Android. `rememberInfiniteTransition` is a
  frame loop too: `PlayingBars` (the equaliser on the playing row) used one and kept every page,
  and the page under the stage, at 60 fps while a song played (found in Pass 24: 601 frames in
  10 s with the lyrics hidden). It steps on `Motion.PlayingBarsStepMs` now and is read in the draw.
- **The lyrics draw without layers, bar the stage's depth of field.** Each line's words are drawn
  from its `TextLayoutResult` with the tone in the paint (`drawText(layout, color/brush)`); the sung
  line's soft edge is a horizontal gradient brush per row, and words at one height are drawn in one
  clipped run. A `saveLayer` per line (to dim it, then a `DstIn` mask for the sung one) was most of
  a phone's GPU time on the stage. `Geometry` (a box per letter) is built once per laid-out paragraph
  and its word pieces only when the line is sung; mark ink only for marked words. The pane's one
  offscreen layer is its edge fade, and the stage's depth of field adds a blur only to the few lines
  within five of the song — on the layer each row already draws in (`placeWithLayer`), never on the
  active line and never on a row out of sight; where a platform cannot blur a layer (a phone below
  Android 12) the recede is alpha and tone instead (`LyricsDepth`, `LyricsBlur`). The light field,
  the glints and a pause's halo are each one feathered brush (`pool`), drawn in the line's own
  draw, and every one of them — like the marks — is read from the lyric clock in the draw, so a
  pause freezes them, a seek lands them and a seek back unwinds them (`LyricEffects`). **The stage's
  motion is never a setting's to strip.** Settings → Lyrics → Moving words off and the system's
  reduced motion keep every one of those effects (the fill still sweeps through each word, words
  still rise and ripple, the light still breathes and the halo still gathers); only the pane's own
  transitions — follow, fade, settle, depth — take the shorter tween (`Motion.soft()`), and the
  depth of field and its blur stay on. This is the deliberate exception to the reduced-motion rule
  below: the words are the stage, and a still stage reads as a fault (owner, Pass 34).
- **The desktop JVM is tuned for a player, not a server** (`app-desktop` `jvmArgs`): G1 with
  `-Xmx1g`, idle heap returned after 5 s (`G1PeriodicGCInterval`, free ratio 10–30 %), two GC
  threads; the AppImage's `AppRun` sets `MALLOC_ARENA_MAX=2`. Default flags kept a heap grown at
  its peak and per-core GC bookkeeping (455 → 367 MB resident in the same capture). Measure with
  `JAVA_TOOL_OPTIONS=-XX:NativeMemoryTracking=summary` and `jcmd <pid> VM.native_memory summary`.
- **A signed-out Spotify is not asked to search, and its Web Player loads late.** Unified search
  skips a service that cannot play now unless it is the only one chosen; a tap on its song plays the
  same recording from a service that can (or says why and leaves the queue alone). On Android the
  Web Player (half a gigabyte, two cores while it boots) loads 4 s after start for a signed-in
  account, or when Spotify is first needed, never at boot. "Needed" is `SpotifyProvider`'s `wake`
  hook (→ `WebPlayerHost.ensureLoaded`), called before it waits for the page (25 s for a search,
  30 s for a play): the adapter checks readiness before it sends anything, so a hook on the first
  bridge command alone never fired and Spotify stayed "still starting" for good. The WebView
  announces Chrome at its engine's real version (`BrowserIdentity`, used by every WebView host); a fixed
  `Chrome/133` is the "Unsupported browser" trap the desktop already hit. **The user agent and the client
  hints must name the same browser**: `BrowserIdentity.applyTo` sets both (brands, grease and order as
  Chromium derives them, `BrowserIdentityTest`). A UA at the engine's version beside hints frozen at
  "Chromium 133" broke both sign-ins on a phone (Spotify: "Oops! Something went wrong"; Google: "This
  browser or app may not be secure").
- **Android runs at the screen's fastest refresh rate.** `MainActivity.preferFastestRefresh`
  picks the fastest display mode at the current resolution (many makers hold an app at 60 Hz
  unless it asks). Since nothing asks for frames when nothing moves, the rate costs little;
  short motion (the glass orbit's two laps) follows the display's frames so it is smooth at 120 Hz,
  slow drift (the wash) steps on a timer.
- **NewPipe is given ids, never watch URLs.** Its URL check upper-cases the host in the device's
  language, and in Turkish "music" becomes "MUSİC": every YouTube Music song failed with "URL not
  accepted" on a phone set to Turkish. `YoutubeAudio` builds the extractor from `fromId`. Keep any
  of our own formatting in `Locale.ROOT` (the FFmpeg graph does).
- **Alike is not the same song.** Every cross-service copy (switching service, a playlist played
  through another one, a stand-in for a service that cannot play, imports, downloads) goes through
  `TrackMatcher`, and `SongTitle` decides: the words that name the song must be the same ("Pt. 1" is
  not "Pt. 2", "Love Story (Taylor's Version)" is not "Love Story"); a title that only nearly agrees
  needs the length to agree. YouTube Music's search mostly leaves the length out (0), so never count
  on it. Text similarity alone is held under `ACCEPT`: "Not found on X" beats the wrong song.
  `recordingKey` drops brackets, so never pick a copy by it alone: rows merged across services use
  `copyKey`.
- **A new order of services applies at once.** Whatever was put together in the old order is not an
  answer any more: `ArtistDirectory` keeps pages and releases per order, Home's shelves follow it
  (`HomeFeed.follow`), Search's rows and categories are keyed by it, and `setPriority` finds the
  songs that follow the queue again. A new cache of merged songs must do the same.
- **Artist pages are put together from every service, and only from the same artist.**
  `core/Artists.kt`: adapters that have artist pages implement `ArtistCatalog` (Spotify through its
  Web Player catalogue, YouTube Music through its browse pages; SoundCloud has none — it finds its
  sets instead, see the SoundCloud bullet below);
  `PlaybackCoordinator.artists` (`ArtistDirectory`) asks every usable one at once and merges by
  `artistKey`. A service's artist counts only when its name is the same — never "the closest one" —
  so a tribute band is never mixed in. Songs on several services appear once and play from the copy
  that plays here; releases with the same title (`releaseKey`: "Discovery" = "Discovery
  (Remastered)") appear once and open from the preferred copy; a failing service leaves the page to
  the others and is named. Pages and releases are kept 30 minutes. The UI opens them through
  `LocalBrowser`: search's Artists row, Home's "Your artists", the stage's artist names (one link per
  artist, `artistsIn` splits commas and "feat." but not "&"), the song menu's "Go to artist", and
  every page's own links. On a phone the pages are a page of the wall under the mini player (see
  below), and Back steps down the stack before it closes them. A page coming back starts from what the directory keeps
  (`kept`/`keptTracks`): a single frame of "loading" shortened its list and Back lost the scroll. On a wide window a shelf lives inside `ContentColumn` and is
  bled back out (a `LazyRow` outside it slid under the side panel).
- **SoundCloud's copy-protected tracks are not offered.** Newer label releases come only as
  `cbc-`/`ctr-encrypted-hls` (DRM). Valen does not decrypt them: `SoundcloudAudio.protectedOnly`
  drops them from search, so the same song on another service is the copy offered, and playing one
  anyway says so in words.
- **SoundCloud has no artist pages, but it does search its own sets.** Its accounts are people,
  not artists, so `SoundcloudNativeProvider` is not an `ArtistCatalog`; it is a `PlaylistSearch`
  (`core/PlaylistCatalog.kt`), and `ArtistDirectory.searchPlaylists` asks it beside the catalogues'
  own `findPlaylists`. `/search/playlists` is public — the runtime `client_id` is all it takes — so
  search shows SoundCloud's playlists and albums signed out. Albums come back as sets (SoundCloud
  keeps both as one kind), and each row carries the set's own page address, which
  `SoundcloudPlaylistCatalog.read` resolves for the page and for import; a set with no address is
  left out. A failed set search loses only its answer — it is never named as a missing artist page.
- **A SoundCloud set is read whole, and a set with no cover shows its first song's.** The resolve
  answer inlines only a set's first rows and sends the rest as bare ids (`{id, kind, policy}`), so
  `SoundcloudAudio` fetches those ids (`/tracks?ids=`, 50 at a time) and keeps the set's order; a
  row SoundCloud will not answer stays out and the read says it is short (`truncated`). A set's
  `artwork_url` is often null: the first song's cover stands in (`playlist()` and listing rows
  alike, one batch request per listing), which is what SoundCloud's own cards show.
- **SoundCloud's account token expires daily; it is renewed, never resubmitted stale.**
  `oauth_token` is a JWT good for a day with an `oauth_refresh_token` beside it. `SoundcloudAudio`
  renews an expired or refused one at `secure.soundcloud.com/oauth/token` (with the runtime client
  id) and writes the renewed pair back where it came from — `DesktopHosts.setSoundCloudSession` into
  the browser's cookie, Android's hidden-page cookie jar — so the web session and Valen stay in
  step; a renewal that fails says "session expired; sign in again", never a raw 401. The account's
  sets are listed under `/users/{id}/playlists` (`/me` gives the id; `/me/playlists` answers 404 to
  these tokens now), and neither a refused nor a missing session blocks importing a public set: the
  read is retried without it.
- **A phone's SoundCloud session lives on `m.soundcloud.com`.** SoundCloud sends a phone's browser
  there, and its `oauth_token`/`oauth_refresh_token` are cookies of that host alone (no `Domain`):
  reading `soundcloud.com` only left the sign-in open forever and dropped the session on Close.
  Android reads both through `AndroidSignIn.soundcloudCookies` (`soundcloud.com` first: renewed
  pairs are written there). The mobile site is another OAuth client, so a renewal uses the token's
  own `client_id` claim (`tokenClientId`), the runtime id only when the token names none.
- **Desktop sign-in uses the user's real browser; bundled Chrome is Spotify's headless playback
  engine only.** `ExternalSignIn` + `BrowserCookieReader` + `DesktopSessionStore`
  (`$XDG_DATA_HOME/valen/sessions.json`, `0600`) handle sign-in via `xdg-open`, Firefox/Chromium
  cookie import, `cookies.txt`, or pasted cookie strings, shown in `ui/signin/SignInSheet.kt`.
  YouTube Music and SoundCloud never require Chromium for sign-in or playback, and refreshed
  SoundCloud tokens persist in `DesktopSessionStore`. `DesktopHosts.spotify()` injects stored
  `sp_dc` via `CdpHost.setCookies(..., httpOnly = true)`. Chrome runs headless with
  `--disable-features=HardwareMediaKeyHandling,MediaSessionService` so it never creates a
  duplicate MPRIS entry or launcher shortcut, and `ChromeLauncher.bundledBinary()` checks
  `$VALEN_BUNDLED_CHROME` / package-relative `chrome/chrome` ahead of `.tools/chrome` and
  system browsers.
- **A sign-in state is the service's session cookie, not its page's markup.** Spotify is connected
  when `DesktopSessionStore` (or Chrome) holds `sp_dc`, YouTube Music when `DesktopSessionStore`
  holds cookies with `SAPISID`/`__Secure-3PAPISID`, SoundCloud when `DesktopSessionStore` holds
  `oauth_token`. Disconnect clears `DesktopSessionStore` and any Chrome cookies if running.
- **One browser launch or replacement at a time.** `ChromeLauncher.start`/`stopBrowser` take the
  same mutex (a play reaching for the browser during a sign-in's replacement used to launch a second
  Chrome on the profile, which handed off and exited), and `starting` is true while a browser comes
  up, so the port's brief absence during a restart is not mistaken for a crash. The death watchdog
  re-checks the generation *inside* its lock: a replacement can land between a failed probe and the
  lock, and that is not a death.
- **The Web Player parks itself on `/preferences`.** The bridge moves the tab there once it boots
  (the light page; `player-bridge.js` `IDLE_ROUTE`), so a route is no evidence of a sign-in page: a
  page with `window.Myspoti` is the player. Reading `/preferences` as "login" reloaded the player at
  every start (confirmed on a live tab). Android's Spotify session is the `sp_dc` cookie too, never
  "is the page up".
- **The browser dies with Valen.** `ChromeLauncher` starts it under `guarded()`, a `/bin/sh`
  guardian that kills it when Valen's end of a stdin pipe closes — a crash or a kill included. A
  browser started bare outlived a crashed Valen and kept playing headless.
- **A dropped adapter stops publishing.** `RetryingProvider` cancels the collectors of the adapter it
  replaces or loses: a `StateFlow` never completes, so a closed page otherwise keeps writing its
  session and its last song over the new one. The volume/quality a rebuilt page is given are restored
  under the same mutex a slider move takes and re-read inside it, so an older restore can never land
  on top of a newer choice.
- **A page host's close is atomic with its commands.** `CdpHost`/`CdpPageHost` keep the closed state
  and the waiter map under one lock: shutdown fails every waiter registered before it and refuses a
  command that starts afterwards, instead of leaving it to wait out the send timeout. The send uses
  `withTimeoutOrNull`, so only its own expiry becomes "the browser did not answer" and a caller's
  cancellation stays a cancellation.
- **This device is a source, never a service.** `ProviderId.LOCAL` ("This device") is a `Track`
  whose id is the file's absolute path. Anything that means "the streaming services" (sign-ins,
  the Sources order, the welcome, account playlists) uses `ProviderId.services`, never
  `entries`; `priorityOrder()` always puts `LOCAL` first (your own copy wins). A device playlist's
  missing file is `ReadPlaylist.blocked`, so the importer matches it on the services; a local list
  keeps songs added to it from services in `added`, like any sourced list. The desktop's file
  chooser is `zenity`/`kdialog` in its own process (`rememberLocalPicker`), and folders open with
  `xdg-open` (`rememberFolderOpener`) — never AWT's `Desktop` or `FileDialog` (GTK aborts the JVM,
  §5). Windows has neither of those programs, so the chooser falls back to Swing's `JFileChooser`,
  which hands back a drive path (`C:\…`) or a UNC share; `looksLikeLocalPath` (`core/LocalFiles.kt`)
  must recognise both, or the import screen rejects the folder as "not a playlist link". On Android
  the chooser is the system's Files picker after `READ_MEDIA_AUDIO`, and its `content://` answer is
  turned back into a path (`ui/androidMain/PhoneFiles`); local ids stay paths.
- **A downloaded song plays from its file under its own track.** `OfflineShelf.fileFor` is by
  `Track.key`; `PlaybackCoordinator.targetFor` hands a kept song to the `LOCAL` adapter (`active`
  is `LOCAL`, the snapshot still names Spotify/YouTube Music/SoundCloud), and `canPlayNow` is true
  for it signed out. `LocalProvider.playback` resolves any kept song to its path through
  `NativePlayback(idFor = …)`.
- **Downloads never touch Spotify and never hurry.** `DiskShelf` (desktop) keeps a Spotify song as
  the same recording from YouTube Music, else SoundCloud (`downloadableCopy` + `TrackMatcher`, as
  strict as an import); Spotify's DRM streams are never fetched and its servers are not asked
  anything. Two lanes (`DiskShelf.LANES`): every *lookup* (a copy's search, a stream address) goes
  through `paced`, 0.7–1.4 s apart across both lanes; the bytes from the file servers are not paced.
  8 MB ranges (`RANGE_BYTES`, under YouTube's ~10 MB slow-down) continued after a cut; a copy
  already kept is aliased, never fetched twice; parts are named by the song's key and `place`
  reserves a name, so two lanes never collide. A 429/403 is a `Throttled` that rests every lane
  30 s doubling to 10 min (or `Retry-After`), sets `calm` (one lane for the rest of the run) and
  resolves again. Single songs (`keepSong`/`forgetSong`, the song menu's Download row) live in
  `Index.singles` and count as "needed" when a list is forgotten, and vice versa. Each song is
  `AudioQuality.HIGH`, re-wrapped by FFmpeg with `-c copy` (never re-encoded): tags plus the cover
  (an attached picture in m4a/mp3, a `METADATA_BLOCK_PICTURE` tag in Opus — FFmpeg's Ogg muxer
  refuses a picture stream, and a cover is too long for one argv string, hence an ffmetadata file).
  Files are `Artist/Album/Title.ext`, each kept list also `Playlists/<name>.m3u8` (written before
  the state says "done"). A phone has no FFmpeg: `PlainFinisher` (Valen's own Ogg Opus, MP4 and
  ID3 writers) and `AndroidFinisher` (MediaMuxer for HLS AAC) do the same re-wrap without
  re-encoding; a stream nothing can re-wrap keeps its own container's extension, never a wrong one.
  Android keeps songs in the shared `Music/Valen` (unfinished ones in the cache: that folder takes
  music files only) and tells the media scanner of each file. Forgetting a list deletes only files no other kept list needs, aliases
  (the copy's own key) included.
- **Songs are looked up ahead, within a budget.** `PlaybackCoordinator.prepareNext` prepares the
  next song (address + whole file) and only `warm`s the one after (address, no bytes).
  `coordinator.warm(track)` is the UI's hint (`Modifier.tap(onIntent)`: a 250 ms hover or a press;
  `ResultRow` passes it through `LocalWarm`; a playlist page warms its first song and the one
  Shuffle will start with). Budget: one in flight, each song once per 5 min, 12 a minute, skipped
  for kept/cached/playing/unplayable songs. `NativePlayback` shares an in-flight look-up between
  callers (`lookups`), so a tap after a press never resolves twice, and keeps 32 addresses so warms
  never push the next song's out. `StreamCache.has` asks without touching (the desktop's
  `offline()` bumps a file's age).
- **"Offline" is Valen's list** (`OFFLINE_PLAYLIST_ID`, `core/OfflineList.kt`): every known song
  that `playsOffline` (downloaded, or `MusicProvider.isCached`), recomputed 1.5 s after the
  downloads, the library, the playing song or `AppSettings.offlineList` change — never polled.
  `PlaylistLibrary.setOffline` writes only on a change and removes the list when empty or off. It
  takes no songs and has no rename/delete (`isOffline`); Settings → Downloads hides it.
- **Discord is told, never polled.** `DiscordPresence` speaks Discord's local IPC (framed JSON on
  `discord-ipc-N`, Flatpak/snap folders too) with an application id: Valen's own
  (`DiscordPresence.DEFAULT_APP_ID`, a public identifier every copy ships), or one named by
  `VALEN_DISCORD_APP_ID` (the only override; there is no id field in Settings). **It ships on:**
  `PresenceSettings.enabled` defaults to true, and because the store encodes defaults, a
  `settings.json` written while it was off keeps that `false` — only a fresh install (or a file with
  no `presence` block) takes the new default. Desktop only: no Android build makes a `DiscordPresence`.
  At most one
  `SET_ACTIVITY` per 4.1 s (Discord allows
  5 per 20 s), the latest winning; a seek only when the bar moves > 2.5 s. Activity type 2
  (Listening). Discord closed is a quiet `NoDiscord`, looked for every 15 s. Its loop is a
  background 1 s tick, not a UI frame loop. Settings → Discord shapes the card: `core/Presence.kt`
  holds `PresenceSettings` (both lines as templates, the two hover texts, the member-list display,
  the time, what a pause does, cover/mark and the two buttons) and `PresenceCard.of(now, settings, homepage)` works the activity out from it and
  the song. Templates take `{title}`, `{artist}`, `{album}`, `{source}`, `{queue}`, `{line}`,
  `{status}`, `{played}`, `{elapsed}`, `{left}`, `{length}`, fall back with `{line|artist}`, and
  keep unknown words as typed, so nothing on the card is a fixed string. `status_display_type` is
  the member-list choice (0 Valen, 1 first line, 2 second line). The settings part draws the same
  card as a preview and offers the words as chips that add their token; `DiscordPresence` sends the
  activity again on any `PresenceSettings` change (`cardChanged`), and the sung line is looked up
  only while a line asks for it. Old `settings.json` files load: their switches land on the
  templates. Valen's mark rides on the cover as Discord's *small image* (`MARK`, the art asset
  `valen`): RPC has only `large_image` and `small_image`, no compositing, so the badge is drawn by
  Discord from that asset — `packaging/discord/valen.png`, uploaded once to the application in the
  developer portal. The card's second button reads **Get Valen** and opens `PresenceCard.HOMEPAGE`
  (`VALEN_HOMEPAGE` overrides). Discord shows buttons only to *other*
  people: no field of them ever appears on one's own profile, so that is not a bug to chase (the
  payload is what counts, and a second account is the only way to see them).
- **Provider failures are shown, never hidden.** A failed service is named beside the other
  services' results; Spotify's own refusal wording ("Spotify refused to play this") is shown verbatim.
  A native provider whose next song cannot be resolved stops the previous stream before it publishes
  the failure: the old sink keeps ticking otherwise, and those ticks moved the failed song and could
  clear its reason.
- **Windows is the same desktop host, not a new target.** `:ui`/`:core` already build for every JVM,
  so nothing is forked: the platform differences live behind `PlatformDirs`, `Programs`,
  `DesktopShell` (core) and `Windows`/`DesktopPauser` (host/desktop). What must stay true:
  - **Folders.** `PlatformDirs` is the only place that knows them: `%APPDATA%\Valen` for settings,
    sessions, playlists and the listening log, `%LOCALAPPDATA%\Valen` for the song cache, lyrics,
    rooms, updates and the Chrome profile, and the shell's own `Music` folder (read from the
    registry, because Windows lets it be moved) for downloads. The `XDG_*` variables still win on
    Linux, and `%VALEN_*_HOME%`-style overrides are not invented: `VALEN_DOWNLOADS_DIR` and
    `VALEN_CHROME_PROFILE` are the ones that exist.
  - **Programs.** `Programs.find` is the only place that knows `PATH` is `;`-separated and that
    Windows needs `PATHEXT`: `find("ffplay")` answers `ffplay.exe`. `Files.isExecutable` is not the
    test — Windows decides by extension. It also looks where an installer puts things without
    touching this process's `PATH` (winget's `Links` and `Packages\*\*\bin`, scoop's shims,
    chocolatey's bin, `ffmpeg\bin` under Program Files): a program installed while Valen runs only
    reaches a shell started afterwards, and a Valen started by an installer keeps the environment
    it inherited. That is the difference between "songs just skip" and music.
  - **The browser's lifetime.** Linux ends Chrome with a shell waiting on a pipe (`guarded`).
    Windows cannot, so a **job object** with `JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE` is attached at
    launch as a best-effort crash guard. It is *not* the reliable kill: Chrome's launcher stub spawns
    the real browser under another pid and exits, and the browser may break away or already sit in a
    job (under Gradle), so the job often holds nothing. The dependable close is **CDP `Browser.close`
    on the port** (`CdpBrowser.closeBrowser`, then wait for `probe()` to go false) — it needs no
    command line. `close()` does that; `awaitReady()` treats the stub's exit as normal on Windows
    (only the probe and the timeout decide readiness), never as "Chrome exited while starting".
  - **A Windows process's command line cannot be read.** `ProcessHandle.info().commandLine()` is
    always empty there (only `info().command()`, the exe path, is reliable), and there is no `/proc`.
    So nothing on Windows identifies a browser by its flags or argv: `browserProcesses()` returns the
    process Valen itself started, `isHeadless()` answers from what Valen launched, and the browser is
    closed by its port, not by matching a command line. The Linux `/proc/<pid>/cmdline` path is
    untouched.
  - **Headless is known, never guessed.** Windows has no `/proc` to read a browser's flags from, so
    `isHeadless()` answers from what Valen itself launched, and says "cannot be read" (null) for a
    browser it did not start. It says nothing rather than guessing: a sign-in then reports that the
    window state could not be read, which is the truth.
  - **The engine's version comes from its install folder**, because Windows Chrome opens a window
    instead of printing `--version` (`Application\157.0.8103.78\chrome.exe`, or the newest numbered
    folder beside `Application\chrome.exe`). `Chrome/0.0.0.0` is what a wrong guess costs: the Web
    Player answers "Unsupported browser" and no player ever loads. The user agent says
    `Windows NT 10.0; Win64; x64` there.
  - **The title bar is Valen's, the frame is still Windows'.** `WindowsFrame` (host/desktop) keeps
    the ordinary window (shadow, edge resizing, Win + arrows, snap layouts, the right-click menu) and
    changes two answers through a window procedure of its own: `WM_NCCALCSIZE` (the page reaches the
    top edge) and `WM_NCHITTEST` (the strip drags; each drawn button *is* minimise, maximise or
    close). Never make the window undecorated instead: it loses all of that. The buttons are
    `WindowButtons` over everything (`WithCaption`), and their hover comes from `WindowsFrame`, not
    from the page. Nothing pressable may sit in the top `Layout.captionHeight` of a window while
    `LocalWindowCaption` is set: use `LocalChrome.top`/`firstLine`, or pad an overlay by it;
    `Chrome.bar` says a real bar is up there, `top > 0` alone does not. Any failure, or
    `VALEN_NATIVE_FRAME=1`, leaves Windows' own bar, dark. The compositor frames the window on
    Linux; nothing of this runs there. Under Wine, Java's Direct3D pipeline crashes Valen on
    maximise/restore with either frame: test there with `-Dsun.java2d.d3d=false`.
  - **Pause is not a signal.** There is no `SIGSTOP`, so `DesktopPauser` hands the sink a pauser
    that calls ntdll's `NtSuspendProcess`/`NtResumeProcess`. Where that is unavailable the sink
    closes the stream and reopens it at the same place — slower, never a lie.
  - **A browser's cookies are DPAPI-sealed, so the sign-in happens in Valen's own browser.** Chrome's
    key lives in the profile's `Local State` (`os_crypt.encrypted_key`), sealed for the signed-in
    Windows user; values are AES-256-GCM under it. Chrome 127's App-Bound Encryption (`v20`) binds
    the key to the browser's own process, so *no* other program can read a Chromium cookie store
    there — whatever browser the person uses. Sign-in therefore moves into a browser Valen owns and
    can simply ask (`CdpBrowser.cookies`): the login page opens in a window Valen opened, the
    session is read from its jar, and it is saved to `DesktopSessionStore` so the probes stay
    browser-free afterwards. `ExternalSignIn.own` is that path (`DesktopHosts.ownBrowser`), set on
    Windows only; Linux keeps the external-browser flow. The DPAPI + `sqlite-jdbc` reader
    (`WindowsCookies`, `BrowserCookieReader`) still serves Firefox on Windows, whose store is
    plaintext, and every browser on Linux; the JVM's own SQLite reader is there because a Windows
    machine has neither `sqlite3` nor `python3`.
  - **Discord's RPC is a named pipe** (`\\.\pipe\discord-ipc-N`), opened through Kernel32: the JVM
    has no named-pipe channel. The framing is byte for byte the same as the Unix socket's. The pipe
    is opened **overlapped** (`FILE_FLAG_OVERLAPPED`) and every read/write waits on its own
    `OVERLAPPED` event: a synchronous pipe deadlocked against Discord's own reads, so RPC never
    connected at all (`Windows.NamedPipe`, pinned by `WindowsPipeTest`).
  - **Packaging is one installer `.exe`** (`TargetFormat.Exe`, jpackage's WiX bootstrapper; a
    Windows host builds it, a Linux host builds the `.deb`/AppImage, and neither is offered the
    other's formats). The browser rides in as an application resource
    (`compose.application.resources.dir`), staged by `scripts/windows-chrome.ps1` from an installed
    Google Chrome — the build that carries Widevine, without which Spotify's DRM streams will not
    play. Without it the package falls back to the machine's Chrome or Edge. FFmpeg rides in beside
    it (`scripts/windows-ffmpeg.ps1` → `app\resources\ffmpeg`, the BtbN win64 LGPL shared build,
    DLLs and `LICENSE.txt` included), so native playback needs nothing installed; `BundledTools` and
    `Programs.bundled` prefer it over the machine's. The bundled browser is given
    `initial_preferences` that suppress its desktop/quick-launch shortcut, so it leaves no trace; a
    "Google Chrome" icon on a tester's desktop came from Chrome's own installer, not from Valen.
  - **The MSI the updater installs is not Valen's own package format.** jpackage's `.exe` is
    `msiwrapper`: it extracts an embedded `main.msi` and hands every argument to `msiexec /i`, so
    `/quiet /norestart` installs with no window. It does not elevate itself, and a quiet per-machine
    install cannot ask, so the helper raises the one UAC prompt (`-Verb RunAs`). `UpdateRoute.System`
    on an installed Windows copy is **one press and one helper**: it waits for this process to end
    (Windows holds the running `.exe` open), installs quietly, notes a failure, and starts Valen
    again from the same path — the new version when the install succeeded, the old one when it did
    not, so a declined prompt never leaves the person without a player. Two helpers (one installing,
    one restarting) used to race: the restart started the old `.exe` while the installer was
    replacing it. `install` answers `HandedOver` and Valen quits as part of the press; there is no
    Windows `restart()`. A failed install leaves `<release number>:<exit code>` in
    `updates/install-note.txt`, which the next look reads once (`UpdateInstaller.pendingFailure`)
    and shows as Failed with "Try again", never as an offer of the same release again.
  - **The installer's version is four numbers, and Compose's DSL cannot carry them.**
    `WindowsVersionChecker` accepts exactly `MAJOR.MINOR.BUILD` (255/255/65535) and rejects a fourth
    field, while jpackage and the MSI it writes accept one — so `nativeDistributions.packageVersion`
    stays three and the `AbstractJPackageTask`s are given `valenInstallerVersion` in an
    `afterEvaluate` (Compose configures those tasks after the script body; a plain `configureEach`
    at the end of the script is overwritten). Both the app image and the installer need it: the
    launcher's version resource is written in the app image, and the MSI takes each file's version
    from the file, so an equal-version `Valen.exe` is a file MSI's default rules will not replace.
    Verified on a built `Valen-1.0.0.123.exe`: its embedded MSI has `ProductVersion 1.0.0.123`, the
    same `UpgradeCode`, and an upgrade row detecting everything below it.

## Taste & SmartMixer Invariants

- **Taste and mixes live in core** (`core/Taste.kt`, `core/MixEngine.kt`): `Taste` scores artists
  and songs from the welcome's favourites, listening time (recent weeks weigh as much as all
  before, halving every 14 days) and early skips as a *rate* (`ListeningLog.skips`, recorded by
  `PlaybackCoordinator.next()`). Artists are each credited name (`Taste.creditsOf`: `artistsIn`,
  " - Topic"/VEVO off); a song is heard by recording, from any service. `SmartMixer` builds from
  trust-gated seeds (favourite and most-played artists that the person really listens to: a trust
  of listening days, recordings and plays minus skips; one generated-only afternoon is not
  evidence) in three candidate layers, and every layer is entity-exact:
  - a **seed artist's** songs come from its merged artist page's popular tracks (`artistTop`) plus
    the person's own loved/on-repeat recordings, **never** from an unfiltered name search — that
    is what let SoundCloud fan uploads and the two unrelated "365MUSIC" artists in;
  - **new artists** come from the related lists of an artist page, carried as
    `RelatedArtist(name, provider, id, rank)` and read from that exact service page
    (`relatedSongs`): a same-named artist on another service can never stand in for them; the
    discovery budget is `min(0.5, 0.6 × discovery)`, so discovery 0 adds no new artist at all;
  - **genres** search, and a stranger is only accepted when the artist page confirms they belong,
    never from repetition alone (a name seen twice in one search can be a compilation channel; it
    takes three hits before repetition even counts, and channel-looking names are skipped).
  Hard gates run before scoring: hidden uploads (`AppSettings.hiddenTracks`, the song menu's
  "Don't recommend this song"), disliked artists (`AppSettings.dislikedArtists`, "Less like this";
  a track with an explicitly disliked credit is left out unless that very credit is named in the
  spec — a feature does not ride in on a named collaborator), derivatives (covers, karaoke,
  nightcore, slowed, 8D, loops, clips under a minute or over 12) only when that very upload was
  played, a cover recognised by title (`songTitleKey`: a distinctive title heard only from other
  acts — once a version by this act was heard too, its own upload is not a cover; this catches a
  re-upload whose title looks ordinary), an artist skipped away from (3+
  skips, 60 %+ of plays, never named) resting, recording dedupe, one copy per recording, at most
  a quarter per artist, at most two songs per new artist, at least a quarter from familiar artists,
  and a bounded served-history avoid set. Scoring keeps an artist's best-known songs first, boosts
  love/on-repeat, penalises recent fatigue, samples seeds by weight and spreads artists apart.
  Listening from a generated list is counted apart (`Listened.genMs/genPlays`,
  `DayListening.genSongs`; `PlaybackCoordinator.play(..., generated = true)` for Home's "For you",
  artist mixes, radios and saved smart mixes): it shows in the stats but feeds back into the taste
  only as the person's own choice, so a mix cannot seed itself. Home's "For you" (made again every
  5 songs), artist mixes, a radio and smart playlists all go through it. A radio is refilled from
  its last songs' artists when 3 songs are left, only while the queue is still the radio's
  (`radioFrom`; `play()` ends it). Tests in `TasteTest`, `MixEngineTest` and
  `PlaybackCoordinatorTest`.
