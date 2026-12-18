# Fanous TV — handoff to ChatGPT (1.3-iptv.19)

This zip is the full source of **Fanous TV 1.3-iptv.19** (versionCode 29,
package `com.nareshjagriya.tvtown`, label "Fanous TV"), an Android TV app
built from the TV Town Launcher open-source base plus an IPTV
(Xtream/M3U) catalog. It is installed on the owner's Onn 4K Streaming Box.
`Fanous-TV-Defects-for-Next-Drop.md` in this zip is the issue list
(items #1–#28 with their status notes) — read it first.

## The job

Finalize the app and fix all open issues — **keeping the SAME design**.
Do not redesign, retheme, or restyle anything. The three-pane Live TV
screen, the Discover rail, and the Home screen stay as they are.

## Open issues (in priority order)

1. **#17 — Home spotlight still shows IPTV library only** (the one real
   defect). The data layer is proven good on the device: the saved
   trending snapshots hold the FULL TMDB charts (91 movies / 89 shows,
   56 titles not in the library) and the rotation slots include them.
   The pending diagnostic is one glance: does the Home strip label read
   **TRENDING** or **NEW THIS WEEK**? TRENDING = the feed loads but the
   hero draws wrong; NEW THIS WEEK = the feed never engages. Do not
   apply another blind fix until that is settled — inspect the code
   paths (`Spotlight`, `HomeView`, `Services.charts`, `ShelfSnapshot`)
   and say which it is.
2. Verify by code + unit test the items that were only verified that
   way in .19: #25 seamless preview→full-screen handoff (no stream
   reload), #26 aspect-ratio modes, #27 live-player Channels List
   overlay / prev-next zapping / Now-Next lines, #28 series-player
   Episodes overlay / Next Episode / Speed. Fix anything that cannot
   actually work as specced.
3. Anything else in the defects doc marked open or "pending his look".

NOT requested (do not add): Multi-Screen, brightness/volume sliders.

## Hard rules (do not break these)

- Package name stays `com.nareshjagriya.tvtown`.
- The target TV is **32-bit armeabi-v7a ONLY** — the APK must include
  armeabi-v7a native libraries or it will not install
  (`INSTALL_FAILED_NO_MATCHING_ABIS`).
- Live TV plays on **libVLC 3.6.5** (3.7.8 needs compileSdk 36; this
  project compiles against 34); movies/series VOD keep ExoPlayer.
  The old ExoPlayer live path stays as the fallback if VLC fails.
- Source failover walks ALL sources for the **same** episode/channel —
  it **never** advances to the next episode on its own.
- Refresh is **manual only**: no automatic/background refresh of IPTV
  or TMDB data, ever. Stored data is used as-is until the user taps
  "Refresh data". (An empty store still loads once.)
- Keep the unit tests green: `gradle testDebugUnitTest assembleDebug`
  (JDK 17, Gradle 8.7). Current count: 156/156.

## Build

`gradle testDebugUnitTest assembleDebug` (debug build, pinned signing
config in `app/build.gradle` — the keystore file itself is NOT in this
zip, so a build from this source will be signed with a different key and
will NOT install over the installed .19; the owner re-signs the final
APK with the original key).

## Credentials

This zip contains **no credentials**: no Xtream server/login, no TMDB
key — those live on the device. Use placeholders for any testing.
