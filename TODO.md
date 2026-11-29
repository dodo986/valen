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
      Linux-only and fails quietly elsewhere. Known limits: the release badge art still reads
      "linux + android"; a Windows copy needs FFmpeg's `ffplay` on the machine (the installer does
      not carry it).
- [ ] Protect Spotify playback from DMCA (still waiting for Spotify to open source).
- [ ] Device sync: One profile across Android and desktop.
- [ ] [NoteBurner](https://www.noteburner.com/en1/) as a playback source (said to have a HUGE database).
- [ ] Supabase backend + online accounts (? maybe), optional for sure.
- [ ] Fix the bottom island.
- [ ] Floating lyrics like Mochy.
- [ ] An anime mascot.
- [x] Search bar for the playlist import page.
- [x] Fix some songs skipping.
- [x] A better lyrics API, or fix Lyperia drifting.
- [ ] Better UI/UX and much cooler animations.
- [ ] Ad blocker for Spotify (maybe with a Go daemon?).
- [ ] Look for bugs in the backend.
- [x] Discord RPC settings.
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
