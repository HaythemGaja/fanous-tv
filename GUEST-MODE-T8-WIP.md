# T8 / #39 — Guest Mode: partial implementation and integration audit

Status: **NOT COMPLETE. Do not enable or rely on this as an access restriction.**

This source drop adds a dormant `GuestMode` store and PIN-gated transition helper,
a pure `GuestPolicy` allow-list and SQL-fragment builder, and four policy unit
tests. Nothing invokes the new mode or filter yet. There is no Guest Mode UI.
The new tests have not been run in this environment.

Policy in this draft: per IPTV account scope and kind, a title is eligible if
its category OR its individual ID is approved. Live channels are represented
as individual IDs under the `live` kind. Existing Access hidden/locked rules
must remain additional restrictions, not be overridden by approval. IDs from
other accounts must never be accepted. Episode access must resolve to the parent
series, not use an episode ID as a series ID. Approval management and switching
must be blocked in guest mode except through PIN verification.

## Why `Iptv.visible(kind)` alone is insufficient

* `Iptv.find` calls `cachedTitle`, which reads a title directly, without
  `visible`. Internal callers also use `cachedTitle` directly. Audit playback,
  preview, episode, failover and restore routes before changing it: some use
  it for internal enrichment and alternate-source resolution.
* `Library.all`, `IptvProgress.all`, `history` and `recentLive` read separate
  SharedPreferences stores. `history` also adds watched entries independently.
  Guard all personal-data reads; preserve data rather than deleting it.
* `ShelfSnapshot.read` returns cached titles and can create public,
  metadata-only chart cards; `Services.matchChart` similarly emits unmatched
  public metadata. A guest must not see those unmatched cards, and must not
  overwrite the normal user's stored snapshots with filtered guest results.
* `Services.trending`, Discover's charts, recommendations and sports/guide
  shelves, Home's spotlight, app-supplied Continue/Watchlist and cached screen
  state require explicit review. Existing loaded lists and asynchronous loads
  must be invalidated on a mode transition to avoid stale normal-mode content.
* `TitleActivity.open` and restore, `IptvPlayback.open`, `launch`, `archive`,
  BrowsePlayer, Live TV and Guide actions have direct navigation/playing paths.
  Check permissions against authoritative catalog data at entry and on resume;
  do not trust category values supplied in an Intent or a stale progress record.
* Settings/Control Center/system entry points are spread over `Access`,
  `HomeView`, `MainActivity`, and other screens. Existing access grants are
  foreground-session caches; a Guest Mode admin gate must require the PIN
  regardless of a previously cached normal restriction grant. Review system
  rows and external app/input entry points as well.

## Remaining work

1. Add a visible Guest Mode control, PIN setup/verification, an exit path,
   approval management per scope, and normal-mode title/channel/Discover
   actions for adding and removing individual items and approving categories.
2. Integrate `GuestPolicy` into `Iptv.visible` and all independent readers,
   snapshot paths, public metadata, search, Discover, and direct entry/playback
   paths; prevent filtered snapshots from changing normal-mode data.
3. Build the guest home with the guest watch list and approved categories;
   constrain or PIN-gate launcher surfaces that could bypass that home.
4. Add state/PIN, scope isolation, direct-path, stale-cache, public-card,
   search/Discover, history/progress and UI tests. The included unit tests
   cover only the pure policy, not Android storage or the mode transition.
5. Run `gradle testDebugUnitTest assembleDebug` with JDK 17, Gradle 8.7,
   Android SDK 34 and dependency access, then test the remote flows on a TV.
   This environment has no Java, Gradle or Android SDK; no build or device test
   was possible. Signing remains subject to the project's existing configuration.
