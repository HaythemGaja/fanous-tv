# #40 follow-up — incomplete

`LiveByteWindow` and `LiveByteWindowTest` are a dormant bounded circular byte-store
prototype. They are not connected to a stream or player; no user-facing pause-live
feature has been delivered. The tests and source have not been compiled or run.
The ring has no media-time index and cannot itself provide decodable seek points.
A process crash can leave a cache file: lifecycle ownership and startup cleanup must
be designed before enabling it. See the new changelog entry for current status.

The older notes below remain useful as design considerations but do not reflect the
later fail-honest UI, which refuses ordinary live pause and reports unavailability.

---

# T9 / #40 — Pause live TV: work in progress

Status: **NOT COMPLETE. No live timeshift feature has been enabled.**
This drop builds on the T8 Guest Mode WIP. T8 remains incomplete and dormant.

## Implemented in this drop

* `BufferWindow` is a pure, immutable media-time model: rolling start/end,
  behind-live offset, Back 1 min clamped to the available window, and a
  Jump to live target. Targets are not treated as successful seeks; callers
  must confirm the resulting player position. A position evicted from the
  cache is retained and marked expired rather than silently clamped.
* `BufferWindowTest` covers those rules, forward-only window changes,
  invalid inputs and long-integer boundaries. Tests could not be run here.
* No playback, relay, transport or settings code is changed. The existing live
  Pause button is unchanged and does not promise a recorded buffer. Existing
  playback may still resume at live or fail; the requested explicit warning
  has NOT been implemented.

## Integration notes and remaining work

1. **Loopback relay:** create an explicitly lifecycle-owned, loopback-only
   HTTP server with one upstream connection per playing source and a disk
   cache with a configurable hard byte cap. Bound resources and requests,
   validate range headers, handle concurrent player reconnects, evict safely,
   clean up on stop/zap/failure, and avoid logging credential-bearing URLs.
   A ring file must correctly handle wraparound and disk-full. Stream bytes do
   not have a fixed mapping to media time: implement/test a format-aware seek
   index or another reliable time mapping; do not infer it from byte rate.
   Retain decodable boundaries, timing metadata and codec headers as needed.
2. **Engines:** connect both VLC (`startSourceVlc`) and ExoPlayer
   (`startSource` / `startStream`) to a single session-owned relay where
   appropriate. Account for parked preview handoff via `VlcLive` / `LiveSession`,
   fallback between engines, source failover, in-place zapping, minimizing,
   activity stop, and player errors. A fresh connection or source is not the
   same recording: never silently claim its timeline continues the old one.
3. **HLS:** positively detect actual seekable live DVR capability from the
   ExoPlayer media timeline, not a URL suffix alone. Native HLS windows move
   over time and have player-defined default live positions. Preserve VLC
   sound behavior for non-HLS and deal explicitly with previews already handed
   off on VLC. Test playlists with no DVR, sliding windows, expiry, segments
   missing, redirects, encryption, discontinuities and live-edge safety.
4. **Transport:** add status, Back 1 min and Jump to live to `LiveControls`,
   with accessible labels and remote focus. Show truthful unsupported, buffering,
   expired and failure states. Reject or clearly explain unavailable pause/seek;
   if paused content is evicted, request explicit recovery instead of jumping
   silently to live. Check hardware media keys and sleep timer pause as well.
5. **Settings:** expose a persistent on/off switch and bounded size cap in the
   existing Settings design; define defaults, minimum/maximum and policy for
   changing a cap during a session. Keep the cap applied to actual disk usage.
6. **Verification:** in addition to the pure unit tests, add relay integration
   tests (single upstream, disconnect/reconnect, concurrent range reads, cache
   cap and wraparound, eviction, storage errors and cleanup); engine tests for
   pause/seek/resume, seek failures and expiry; and Android TV device tests for
   VLC, ExoPlayer, native HLS, audio, preview handoff and source failover.
   Run `gradle testDebugUnitTest assembleDebug` with JDK 17, Gradle 8.7 and
   Android SDK 34. This environment has no Java, Gradle or Android SDK, so
   no build, JUnit run or device verification was possible.
