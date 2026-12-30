# Chart

Stack: Kotlin + Jetpack Compose Multiplatform (Material 3)
Platforms: Linux desktop, Windows desktop, Android phones, Android tablets/foldables
Visits: on

## Top tasks
1. Resume or start music playback from Home, playlists, or a mix (`HomeScreen`, `BottomIsland` / `PlayerBar`, `NowPlayingScreen`)
2. Search across Spotify, YouTube Music, SoundCloud, and local files, then play or queue a track (`SearchScreen`, `QueueScreen`)
3. Complete first-run setup or Wi-Fi Sync pairing (`WelcomeFlow`)

## Users and context
Daily music listeners using Valen at a desk (keyboard shortcuts, wide window, optional PiP mini player) and one-handed on an Android phone (bottom liquid-glass island, swipe gestures, lock-screen controls).

## Brand
- Color: Single OKLCH tonal family from one seed — default black wall (`#000000`) with pastel pink seed (`#E84C8B`), or dynamic from playing cover (`Tonal.kt`); dark-only by design.
- Type: Two voices — Bricolage Grotesque SemiBold for app headings/wordmark, Inter Medium/SemiBold for music titles, artists, and controls; sentence case only (no uppercase), tabular figures for times/counts.
- Keep: Hand-traced marker `VALEN` tag with drips and overspray (`TagStrokes.kt`), concrete wall grain, liquid-glass floating chrome with stretching meniscus droplet, taped/pasted covers, Sound notebook metaphor, and Room CRT/VCR stage option.
- Style: none (Valen's own design system in `docs/design-spec.md`)

## Accepted
- `emoji-icon` (`WelcomeFlow.kt` `"Hi there 🥺"`): Intentional single wink requested by the owner in `docs/design-spec.md`, 2026-12-30.
- Dark-only palette: Valen is dark-only by design (`docs/design-spec.md`), 2026-12-30.
- `welcome-back` (`SyncPairingCard.kt` `"Welcome back, ${result.profileName}"`): Shown only after pairing an existing peer profile over Wi-Fi Sync and asserted by `SyncUiTest`, 2026-12-30.

## Off limits
- `libs/api`, `libs/web`, `libs/engine`, `libs/spotify`, `libs/ytmusic`: Vendored GPL-3.0 code (do not restructure or relicense).
- `core/` playback queue and provider contract semantics: Keep UI-only for visual treatments.
