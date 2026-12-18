# T12 / #43 — Smart shelves (source implementation, unverified)

Based on T10. T8 and T9 remain unfinished; T10 remains unverified. There is no
T11 source in the supplied archive.

## What the local database actually contains

`titles` stores `genre` as provider text; `groups_` supplies the group name via
kind/category. `titles` does not have persisted language or genre-code columns.
`Catalog.Title.language` and `genreCodes` exist in memory but are not read from
this local table. Numeric genre codes are recognized if a provider placed them
in `genre`. Playlist entries generally have blank genre; their group names are
therefore the main signal. No metadata is fetched to fill gaps.

## Behavior

* Pure `SmartShelves` class recognizes Arabic drama (Arabic language or group
  plus a drama genre/group), Kids (including family, animation and TMDB codes),
  and Sports from conservative, word-boundary keyword evidence. Titles may be
  in more than one shelf. This is classification, **not** an age rating.
* At least five permitted local titles are required; up to 47 are displayed,
  in movie, series, live and provider sequence order. No deduplication across
  distinct provider records. Sparse provider metadata can yield no shelf.
* The DB method reads SQLite directly, with no `ensure`, sync or metadata
  service. It respects hidden kind/group/title and current access grants and
  gates Sports through the existing sports permission. This may suppress
  locked content rather than prompt for a PIN.
* Home: Down from the dock, then down through Continue / Watchlist to each
  nonempty smart shelf; standard poster/focus interaction; OK opens title.
  Discover: smart rows in Popular, using the existing cards and focus.
* Smart rows use existing memory/disk cached images only; they do not fetch
  artwork, details, or EPG for classification/display. Cache misses show the
  normal placeholder. The rest of Home/Discover still has existing network
  activity (charts, artwork, weather, guide, etc.); explicit opening or
  playback may also use the network. The feature adds no catalog requests.
* Pure JUnit cases cover keyword/code matching, Unicode, missing fields,
  multi-membership, false-positive boundaries, and minimum threshold.

## Verification needed

Java, Gradle and Android SDK are unavailable in this environment: tests,
compilation and device checks have **not** been run. Run
`gradle testDebugUnitTest assembleDebug`; verify real Xtream/M3U catalogs,
minimum threshold after restrictions, no new traffic while scrolling smart
rows, account/refresh changes, image cache misses, Home row focus and opening,
Discover restored focus, and memory/performance on a large catalog and TV box.
The keyword heuristic can both miss provider-specific categories and include
inappropriate titles; it must not be treated as a Kids safety filter.
