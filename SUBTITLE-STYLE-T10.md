# T10 / #41 — Subtitle style

Implementation included; **build and device verification are still required**.
This drop is based on T9; T8 Guest Mode and T9 pause-live remain incomplete.

* Four sizes (Small, Normal, Large, Extra large) and None / Dark box are mapped
  by a platform-independent `SubtitleStyle`. Defaults are Normal and None.
* Options → Subtitle size / Subtitle background always appear in live, VOD and
  catch-up playback, including when no subtitle track is present. Each can edit
  the global default or create a per-title override; “Use global for this
  title” removes both override fields. Episodes share their series override;
  different IPTV accounts and kinds are isolated. A title override captures
  both values and stays independent of subsequent global changes.
* Media3 `SubtitleView` gets the fractional text size and a white, outlined
  caption style with either transparent or translucent black background. Its
  embedded text styles are disabled to make the user's choice effective.
  Subtitle positioning remains separately controlled by the existing player.
  Exo preview/mini views use the effective style as well.
* VLC players own their LibVLC instances with freetype relative font size and
  background opacity supplied at construction. Existing players—including
  healthy preview-to-fullscreen handoffs, and in-place channel changes—are not
  restarted when the setting changes; the label says the next engine start.
  A fresh player reads the effective style for its initial title.
* The pure JUnit test covers mappings, fallback, scope/series identity and
  override selection. Android preferences, options focus and player rendering
  require additional device/instrumented tests.

Limitations: bitmap/image subtitles cannot be restyled by Media3's text style;
VLC may likewise honor embedded styles or bitmap subtitles rather than freetype
settings. Verify exact libVLC 3.6.5 option behavior, sizes and dark box on the
actual TV with ordinary text subtitles. Per-player LibVLC instances change
native resource lifetime and should be checked for leaks, playback startup,
audio, zap behavior, preview handoff and fallback on the 32-bit target.

No Java, Gradle or Android SDK is available in this environment. Neither
`gradle testDebugUnitTest assembleDebug` nor on-device tests have been run;
no APK is supplied. In particular compilation and libVLC rendering are not
verified here. Existing signing rules still apply.
