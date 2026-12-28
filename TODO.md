# Valen — TODO

## Up next
- [ ] Protect Spotify playback from DMCA.
- [ ] Device sync: one profile across Android and desktop.
- [ ] [NoteBurner](https://www.noteburner.com/en1/) as a playback source.
- [ ] Supabase backend + optional online accounts.
- [ ] Floating lyrics like Mochy.
- [ ] An anime mascot.
- [ ] Better UI/UX and animations.
- [ ] Ad blocker for Spotify.
- [ ] Look for bugs in the backend.
- [ ] Video lyric posters on Android: a phone has no FFmpeg and no encoder of its own yet, so the
      studio offers no Video format there (the desktop's is pinned by `VideoEncoderTest`).
- [x] Windows media keys / lock-screen controls (SMTC).

## Done
- [x] Windows: no native title bar; the page reaches the top and Valen draws its own window buttons.
- [x] Video lyric posters: the poster studio's Video format renders the timed reveal over the
      song's own audio (kept file, fetched if need be) into one MP4 with FFmpeg.
- [x] Prepare headless Helium for Spotify when Widevine is installed and Spotify is allowed in Helium.
- [x] Browser sign-in finds `secret-tool` in the Nix store when it is not on PATH.
- [x] Crossfade no longer rewinds at the end of a song (pre-armed outgoing fade, exact-trim fallback).
- [x] Fix Android Spotify sign-in and playback.
- [x] Fix switching service picking a similar but different song, and the service order only
      applying after a restart.
- [x] Fix Android SoundCloud sign-in hanging after login (the session is on `m.soundcloud.com`).
- [x] Windows support & installer `.exe` (bundled Chrome & FFmpeg, Discord RPC, silent self-updates, proper installer versioning).
- [x] Fix heavy glass/animation lag.
- [x] Unified phone bottom island and desktop dock quick-actions.
- [x] Search bar for the playlist import page.
- [x] Fix some songs skipping.
- [x] Better lyrics API / fix drifting lyrics.
- [x] Discord RPC settings (enabled by default).
- [x] YouTube playlist imports past 100 tracks & high-res YouTube album covers.
- [x] SoundCloud playlist import and search.
- [x] Private mode.
- [x] Skip caching long podcasts so disk cache doesn't fill up.
- [x] Fix the recommendation algorithm throwing unrelated tracks into the queue.
