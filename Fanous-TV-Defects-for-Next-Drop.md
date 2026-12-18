# Fanous TV — defects to fix in the next drop

**RESOLVED Dec 3, 2026: all five items were built into Fanous TV 1.3-iptv.11 (vc21) at Haythem's "build it now" order and installed on the Onn in place over .10 (tests 70/70, APK `~/workspace/your_files/Fanous-TV-1.3-iptv.11.apk`, sha256 e77fd5ff…).** Verified live on the TV: #1 hero (his "Man with the Bag" example now shows true wide art), #2 position (pixel-identical before/after frames around a title-page round trip — root cause included activity recreation, fixed via saved-instance-state + absorb-merged snapshots, two repair iterations), #4 search (system IME + visible voice button). Implemented and unit-tested but not screenshot-verified: #3 in-title episodes section, #5 arrow-pattern lock — Haythem's on-TV pass is the check for those two. Original spec text follows.

Superseded status note: the edition on the Onn at spec time was 1.3-iptv.10 (vc20), installed Dec 3, 2026. Package `com.nareshjagriya.tvtown`, label "Fanous TV".

All five were reported by Haythem on his TV on Dec 3 night and diagnosed against the .10 source in `~/workspace/fanous-tv-iptv10`.

---

## 1. Home hero backdrop is distorted when a title has no landscape backdrop

**Seen on TV:** "The Man with the Bag 2026" hero — the portrait poster is blown up and clipped; its own title lettering and "3 of 10" badge are cut off, faces are cropped.

**Mechanism (verified in .10 code):**
- `Catalog.Title.backdrop()` falls back: real backdrop → extra art → **poster()** → backdrop URL. Titles with no separate wide art feed their portrait poster in as the "backdrop".
- `ArtStage.cover()` center-crops any bitmap to 16:9 at 1280×720. For a 2:3 poster it slices a band only ~37% of the poster's height (20% top bias) and upscales it.

**Fix:**
- TMDB's landscape backdrop should outrank the poster in the hero chain — enrichment already talks to TMDB, so most matched titles can get true wide art.
- When a title genuinely has only portrait art, do not crop-zoom it: render the poster as a proper card over a frosted/gradient background (the app already has that frost machinery).

## 2. Discover forgets your place after opening any media

**Seen on TV:** after opening any movie/series/channel and coming back, Discover lands at the start of the section you were in — e.g. back at the top of Live TV (first category, first channel) instead of where you were browsing.

**Mechanism (verified in .10 code):**
- Any playback writes history/progress → `IptvProgress.historyVersion` increments.
- `DiscoverActivity.onResume` sees the bump and calls `buildKinds()` + `openAt(kind)`.
- `buildKinds()` discards every `Entry` object — and Entry/Shelf are exactly where row, focused card (`sel`) and scroll offsets (`fromX`/`fromY`) live. `openAt` restores only *which* section you were in, at its very start.
- The catalog/TMDB-revision branch of the same `onResume` rebuilds without even `openAt`.

**Fix:** the rebuild exists to refresh For You / Continue Watching after watching. Refresh those shelves' data in place instead of recreating the Entries — or snapshot and restore kind + row + focused card + scroll offsets across the rebuild.

## 3. Episode selection screen doesn't belong to the title screen

**Seen on TV:** the Breaking Bad title page is rich (landscape backdrop, Arabic overview, cast portraits). Pressing **Episodes** leaves it for a bare grey dialog on black: show title + "Season 1" as plain text rows. No backdrop, poster, stills, or episode names.

**Mechanism (verified in .10 code):** the Episodes button calls `IptvPlayback.open(act, t, true)` — the picker lives inside the player activity, not the title screen. Evidence capture: `~/workspace/your_files/fanous-tv-iptv10-shots/v10_episodes2.png`.

**Fix (Haythem's direction):** episode selection belongs in the information screen, or must share its design. Seasons/episodes as a section of TitleActivity under overview/cast — season tabs, episode cards with stills + numbers + resume marks, same backdrop and typography. The player-side picker may stay only as an in-playback shortcut.

## 4. Search keyboard: use the regular keyboard with voice search

**Seen on TV:** search opens a custom on-screen keyboard (TvKeyboard) with a QR "Scan to type on your phone" panel taking a third of the screen. Haythem's words: "use regularly keyboard with voice search instead of this."

**Mechanism (verified in .10 code):** a voice path already exists — `DiscoverActivity.speech()` fires a `RecognizerIntent`, reachable from the remote's VOICE_ASSIST key or one rail slot, behind an Access gate — but nothing on the search screen itself offers voice, and the custom grid + QR panel are the primary UI.

**Fix (Haythem's direction):** search uses the standard system keyboard for typing. The custom grid and QR phone panel stop being the primary search UI; phone typing, if kept at all, goes behind one optional button. **Voice search itself stays** — Haythem found the "Voice search" entry in the Discover Options menu the same night and explicitly likes it ("i like this voice search option"); keep it there and make it equally visible from the search screen.

## 6. Series pages should open ON the episodes list (reported Dec 3, 23:31 — after the build gate went back ON; spec only, not built)

**Haythem's words:** "open the episodes list once I click on the TV show, no need for extra click to open the episodes list."

**Current behavior (.12):** opening a series lands at the top of the title page (buttons/overview); reaching the episodes takes extra navigation (Down into the section, or the Episodes button).

**Fix shape:** when a *series* title page opens, it lands with the episodes list already presented — the page pre-glides to the episodes section and focus starts on the episode list at the last-watched episode (the section already opens on the last-watched season/episode internally). Overview/cast stay one Up-press away. Movies unchanged. The Episodes button becomes redundant for series (keep as a harmless shortcut or drop it).

## 7. Loading screen: show the hero/poster full screen while media loads (reported Dec 3, 23:35 — gate ON; spec only)

**Seen on TV:** starting an episode shows a plain blue screen with a small centered still, a spinner, and "Loading S1 E1 · Pilot" in the corner. Haythem's words: "while loading the media open the hero or the poster full screen."

**Fix shape:** the IptvPlayback loading state fills the screen with the title's artwork — the landscape hero/backdrop when the title has one; otherwise the poster, treated the way fix #1 treats portrait art (shown whole over a blurred fill, never crop-zoomed). Keep the spinner and the "Loading S1 E1 · Pilot" label, over a subtle dark scrim so they stay readable. **Haythem confirmed explicitly: same for movies and TV channels** — every loading state (episode, movie, live channel) gets the full-screen art treatment; for a channel, its artwork as on the channel pages.

## 8. Automatic source failover: when one source fails, try the next (reported Dec 3, 23:50 — gate ON; spec only)

**Haythem's words:** "tv show, movie, channels have multiple sources, one fail try the next one."

**Current behavior:** the player plays the single stream behind the entry that was opened; if that stream is dead, it errors/retries the SAME source.

**Clarified by Haythem (23:57):** "the iptv comes with multiple sources for the same episode or movie in case one fail to go the next one, i don't mean to move to next episode." The provider itself supplies the duplicates — failover is always to **another source of the SAME episode/movie**, never to a different (next) episode. If every source of that episode fails, the error is shown for that episode; playback position carries across sources (a mid-play or resumed failure continues at the same position on the next source). **Confirmed again at 23:59: same for movies and TV channels** — a movie fails over to the same movie's next entry, a channel to the same channel's next listing (e.g. in another group), never to a different movie or channel.

**Fix shape:**
- The same title usually exists as several catalog entries (same channel in multiple groups, same movie/episode in multiple categories). On a playback failure, the player automatically moves to the next equivalent entry and tries its stream — no user action, no dead-end error until every candidate has failed.
- Equivalence: live channel = same normalized channel name in other groups; movie = same normalized title (+year when known) in other groups; episode = same series + season + episode number in other groups.
- The loading screen (item #7's full-screen art) says what is happening: "Source 1 didn't work — trying source 2…" with the candidate count, so a long chain never looks like a hang.
- **Timeout discipline (important):** his working streams can take ~20 s to first frame (observed Dec 3), so failover triggers fast on hard errors (HTTP/format errors) but the no-first-frame timeout must be generous (~25–30 s), or good sources get skipped. Cap the chain at a sensible number of candidates (≈5).
- The source that worked is remembered per title/channel, so the next play starts from the working one instead of re-walking the dead ones.
- Only after all candidates fail does the existing error/retry surface appear.

## 9. Live TV: sticky preview screen at the top — one click previews, second click goes full screen (reported Dec 3, 23:54 — gate ON; spec only)

**Seen on TV:** Discover → Live TV section: channel shelves (Saudi Arabia, France | Events, …), header showing the focused channel + "Hold OK to play". Haythem's words: "in the live tv add sticky preview screen on the top, one click review the channel in the screen another click open the channel in full screen."

**Fix shape:**
- The Live TV section gets a **preview pane pinned (sticky) at the top** of the content area; it stays visible while the channel shelves scroll beneath it.
- **First OK on a channel card** starts that channel playing inside the preview pane (with channel name + now/next under or over it); browsing continues normally — OK on another channel switches the preview to that channel.
- **Second OK** — on the same channel card again, or on the preview pane itself — opens the channel **full screen** in the regular player.
- The header hint changes to match: "OK to preview · OK again for full screen" (the old "Hold OK to play" no longer applies in this section).
- Preview plays with sound (it is the section's live surface); leaving the Live TV section (switching to Highlights/Movies/Series or exiting Discover) stops and releases the preview.
- Builds on the .8 in-app live mini-player machinery where reusable, but the interaction contract above is the spec, not the mini-player's.

## 10. Always announce source changes: "trying source 2 of 8" (reported Dec 4, 00:30 — gate ON; spec only; refines #8)

**Haythem's words:** "when changing sources inform me, example: trying source 2 of 8."

**Current behavior (.14):** the loading label counts the chain only when the total is already known; episode probing shows a count-less "Looking for another source…", the first source is never announced, and a mid-play switch gives no explicit notice beyond the loading scene returning.

**Fix shape:**
- EVERY source attempt is announced, starting with the first: the loading label reads "Trying source 1 of N" from the start, then "Source 1 didn't work — trying source 2 of N…" on each change — N = the true number of sources found for that episode/movie/channel.
- When the total is not yet known (episode candidate probing), announce "Trying source 2…" and fill in the "of N" as soon as the count is known.
- A switch that happens after playback already started (mid-play failure) shows the same notice briefly on screen — the user is never left guessing why the picture restarted.
- **Cap implication:** his example total is 8, above the .14 chain cap of 5 — the next build walks ALL sources found for the content (the cap of 5 goes), each still bounded by the 30 s first-frame watchdog / instant hard-error failover from #8.

## 11. Continue Watching and Watchlist shelves in EVERY category — Movies, Series, Live TV (reported Dec 4, 12:30 — gate ON; spec only)

**Haythem's words:** "add continue watching and watchlist to every category ie movies, series, live tv."

**Current behavior:** Continue Watching lives only in Discover → Highlights; the watchlist has no per-category home. The Movies, Series and Live TV sections show only their catalog/guide shelves.

**Fix shape:**
- Each Discover section opens with two personal shelves, filtered to that section's kind, before the existing shelves:
  - **Movies:** Continue Watching = movies with saved progress (resume cards, same as Highlights'); Watchlist = movies saved to the watchlist.
  - **Series:** Continue Watching = series with an in-progress episode (resume at that episode); Watchlist = saved series.
  - **Live TV:** Continue Watching = recently watched channels (history row); Watchlist = saved/favorite channels.
- The shelves surface what the existing progress/watchlist stores already hold — no new data model; adding to the watchlist keeps using the title page's existing watchlist action. Highlights keeps its combined Continue Watching shelf as-is.
- A shelf with nothing in it is hidden, not shown empty. Shelf order inside a section: Continue Watching first, then Watchlist, then the section's existing shelves.

## 12. Main screen: hero rotates between trending movies and trending TV shows (reported Dec 4, 12:34 — gate ON; spec only)

**Haythem's words:** "in the main screen rotate between trending movies and trending tv shows."

**Fix shape** (reading "main screen" as the Home screen's hero/backdrop — flagged to Haythem for correction):
- The Home hero becomes a rotating spotlight that alternates: a trending movie, then a trending TV show, then the next movie, and so on — crossfading roughly every 8 seconds, each shown with its backdrop, title name, and kind (Movie / TV Show).
- Candidates are the same library-matched trending lists Discover already builds (TMDB trending ∩ his IPTV library) — only titles he can actually play get featured. If trending is unavailable/empty, rotate Recently Added instead of sitting static.
- Rotation is an idle behavior: any remote input pauses it (the hero goes back to following focus as today), and it resumes after ~15 s without input. OK while a title is featured opens that title's page.

## 13. Load ALL audio tracks for every media; some channels play silent (reported Dec 4, 12:35 — gate ON; spec only)

**Haythem's words:** "make sure to load all audio tracks for all media, some channels doesn't have sound."

**Suspect (not proven):** the player latches onto an audio track the Onn can't decode (AC3/DTS-style track, or a multi-language stream where the picked track is unusable), so the picture plays with no sound — the classic silent-channel symptom.

**Fix shape:**
- The player loads and exposes **every audio track** the stream carries, for live channels, movies and episodes alike — no track dropped at load.
- Default selection prefers a track the device can actually decode (stereo AAC/MP2-style over surround formats the box can't handle); if the chosen track turns out undecodable/silent, fall to the next audio track of the SAME source automatically (track-level fallback, before any source failover from #8).
- An **audio-track picker** in the player lists all tracks (language/format where the stream labels them) so he can switch manually; the choice is remembered per channel/title.

## 14. Spotlight shows trending EVEN IF not in his library (reported Dec 4, 12:37 — gate ON; spec only; REVISES #12)

**Haythem's words:** "show trending in spot light for even media not in my library."

**What this changes:** #12 as specced limited the Home spotlight to library-matched trending titles. Per this direction, the spotlight rotates the **full TMDB trending lists (movies and shows), whether or not the title is in his IPTV library**. Scope note: this widens the spotlight surface only — Discover's shelves stay library-scoped as before, unless he says otherwise.

**Fix shape (amends #12):**
- Spotlight candidates = TMDB trending movies + trending TV shows, alternating as in #12, no library intersection.
- A featured title that is NOT in his library is badged on the hero ("Not in your library"); opening it shows its info page with that stated plainly instead of a working Play — the standing honesty rule ("Not in your IPTV library") applies at the click, not by hiding the title.
- Library titles in the rotation behave exactly as #12 specced (open/play normally).

## 15. Main screen: use the regular Google keyboard there too (reported Dec 4, 14:29 — gate ON; spec only)

**Haythem's words:** "in the main screen change the keyboard regular Google keyboard."

**Current behavior:** the .11 fix (#4) gave Discover's search the regular system keyboard, but the main (Home) screen's search — and any other text entry on the main screen — still raises the app's custom keyboard.

**Fix shape:** every text input on the main screen (Home search first of all, plus any remaining custom-keyboard fields in the main screen's menus) gets the same treatment as Discover search in .11: a standard text field raising the regular Google/system keyboard, with the voice-search button kept alongside it, consistent with Discover. No custom keyboard remains anywhere on the main screen.

## 16. DEFECT: Back from any media always lands on Movies (reported Dec 4, 18:07)

**STATUS Dec 4, 18:44 — FIX APPLIED TO SOURCE, NOT BUILT (his order: "fix the issue but do not build the app until i tell"):** staged in ~/workspace/fanous-tv-iptv16 (copy of the .15 tree, version NOT bumped): DiscoverActivity.onCreate now tracks whether the bundle restore produced a place (`restored`) and applies the launch intent's EXTRA_KIND/EXTRA_QUERY only when it did not. Nothing compiled, no tests run, nothing installed — the Onn still runs .15 with the defect until he orders the build.

**Haythem's words:** "now when click back from any media it always goes back to movies."

**Mechanism (code-verified in the .15 tree, DiscoverActivity.onCreate):** Discover restores the saved browsing place from its state bundle first, then UNCONDITIONALLY re-applies the launch intent's kind: `String kind = getIntent().getStringExtra(EXTRA_KIND); if (kind != null) page.openAt(kind);`. The Home category tiles launch Discover via `MainActivity.browse(kind)` WITH that extra (the plain Discover tile, `onDiscover()`, sends none). So a session entered through the Movies tile carries kind=movie for life; whenever the system destroys Discover under a title page or the player (routine on the 2 GB Onn) and recreates it on Back, the bundle restore is overridden by the stale launch kind → Movies section, wherever he actually was. Entering via the Discover tile has no extra, which is why the .11 position fix verified clean on that path and this survived.

**Fix shape:** the launch-intent kind is honored only on a genuinely fresh start (no saved state); when a saved position exists, the saved position wins and the intent kind is ignored. Back from any media returns to the exact section, shelf and card he left — regardless of which Home tile launched Discover and regardless of activity recreation. (Same staleness audit for the EXTRA_QUERY search extra on the recreation path.)

## 17. DEFECT: Home spotlight still shows IPTV library only (reported Dec 4, 20:25 — gate ON; spec only)

**Haythem's words:** "the home spot light still show iptv library only."

**What was verified on his box (Dec 4, 20:30, read-only):** the data layer is NOT the problem. His TMDB key IS saved in Fanous (sealed pref present, revision 1). The app's own availability snapshots (written today 20:22) hold the FULL trending charts — 91 movies / 89 shows, all TMDB-sourced, including **56 titles with no library match** (40 movies: Avengers: Doomsday, Dune: Part Three, Violent Night 2…; 16 shows). Interleaved into the 12-slot rotation, non-library titles land at slots 3 and 7. Snapshot read/write, chartCard availability marking, Spotlight.rotation and the Access "featured" gate were all code-audited and are correct.

**So the failure is in the Home hero layer. Ranked suspects:**
1. **Rotation freeze in the watching position:** heroTurn's spotlight branch returns early when the focus row is Row.NEW — the hero/coverflow row itself, i.e. exactly where a user sits to watch the spotlight — and also whenever Lite mode is on. The hero then sits on slot 0 (a library title) indefinitely, which reads as "library only."
2. **Spotlight feed never engaging on his Home** (hero silently keeps the old library featured shelf): not excludable by static analysis; needs eyes on the screen, and the Onn's screencap is still broken.

**Fix shape:** the spotlight rotation must advance while the hero row is focused (pause only for true overlays/input, resume on the 15 s idle rule as specced in #12); Lite mode may slow it, not freeze it on one title; when the build is ordered, verify on the TV that a non-library title (e.g. Avengers: Doomsday) actually appears with its "Not in your library" badge — if the Onn's screencap is still dead, a reboot of the box is the suggested remedy before the verification pass (his call).

**STATUS Dec 4, 23:03 — .16 shipped the rotation fix; Haythem reports the symptom PERSISTS ("the home spot shows iptv library only, does not show all tmdb trending").** Round-2 investigation (read-only, same night): account-identity check in ensureSpotlight is sound (IptvAccount.get caches a static instance; Iptv.store re-creates on identity mismatch, so db.account == account holds); the glass renderer is the live one by construction (kit built in onSizeChanged, NoirKit built in the same method); snapshot read/write and badge logic re-audited clean. Remaining fork, needs eyes: (a) the spotlight feed never engages → the hero strip label reads "NEW THIS WEEK" (fallback library shelf); (b) it engages → label reads "TRENDING" and the fault is downstream in what the hero draws. Asked him for the label; also offered a reboot of the Onn to revive screencap so Karkar can see the Home screen directly instead of inferring. Gate ON — no build.

## 18. Live TV: let him sort/order the channels his way (reported Dec 4, 20:33 — gate ON; spec only)

**Haythem's words:** "i want to be able to sort the live tv as i want, it is hard to find the channels i want to watch." (158 live groups, hundreds of channels, all in provider order today.)

**Fix shape:**
- **My Channels row first:** pinning/favoriting a channel (from its long-press/menu, the same place channel actions live) puts it in a "My Channels" shelf at the very top of the Live TV section, in HIS order — the channels he actually watches, one row, no digging through groups.
- **Manual reorder:** in My Channels (and within any group list), a Move mode — highlight a channel, choose Move, shift it with the D-pad, OK to set it down. His order persists across catalog refreshes (keyed by channel identity — cleaned name + group — not by list position; channels that appear later append at the end in provider order, nothing he arranged is ever reshuffled by a refresh).
- **Sort options** for the Live TV section and group lists, for when he hasn't hand-ordered: Provider order (today) / A–Z / Recently watched / Most watched — his pick is remembered.
- Scope: the ordering applies wherever channels are browsed as lists — the Discover Live TV shelves and the full group/channel lists. Playback, the guide and the #9 preview are unaffected except that they show his order too.

## 19. Live TV: rebuild the screen in the IPTV Smarters three-pane layout (reported Dec 4, 23:10 — gate ON; spec only)

**Evidence:** Haythem's TV photo of IPTV Smarters Pro's Live screen + his words: "I like this layout for live tv." Mirror the reference, per his standing rule for named/shown apps.

**The layout (from the photo):**
- **Left column — categories:** ALL (with total count, 11,393 in his Smarters), FAVOURITES (count), CHANNELS HISTORY (count), then the provider groups (NEWS, BEIN SPORT HD, BEIN SPORT SD, BEIN SPORT 4K, BEIN SPORT FHD, THAMANYA…), each with its channel count on the right. A search field sits at the top of this column.
- **Middle column — channels of the selected category:** logo + channel name + the current programme line under it ("No Program Found" where the guide has nothing).
- **Right — preview pane:** the focused channel playing live (basketball in the photo), with the clock/date above it. This is #9's sticky preview in its classic home.
- D-pad: Left/Right moves between columns, Up/Down within one; the preview follows the focused channel (debounced so fast scrolling doesn't thrash the player); OK on a channel (or on the preview) goes full screen.

**Fix shape for Fanous:** a dedicated Live TV screen in this layout, opened from the Home Live TV tile (and any full-screen Live TV entry points outside Discover). It absorbs what already shipped: FAVOURITES = his pinned My Channels in his #18 order; HISTORY = the recently-watched live store from .15; his #18 sort options and Move mode apply inside categories; the middle column's programme line uses Fanous's guide data (now/next) where available; channel counts come from the catalog index. Playback, failover (#8) and the guide screen are unchanged underneath.

**Scope clarified by Haythem (23:13): "keep fanous trending in discover and keep home screen"** — this layout is for the Live TV screen ONLY. Discover stays exactly as it is (its Trending shelves and its Live TV section included), and the Home screen stays as it is. No Discover or Home changes ride along with this item.

## 20. DEFECT + correction: Live TV screen preview must start on OK, not on highlight (reported Dec 4, 23:47, from his live test of .17 — spec only until he says build)

**Haythem's words:** "highlighted channel will not play, on ok click preview start, second ok play full screen."

**What happened:** .17 made the preview follow focus automatically (650 ms debounce); on his box the highlighted channel does not play. Regardless of the underlying cause, he prescribes the interaction explicitly — the same contract as Discover's Live TV (#9): **no autoplay on highlight. First OK on a channel starts it in the preview pane; second OK (same channel, or the preview pane) opens it full screen; OK on a different channel switches the preview to that channel.**

**Fix shape:** in LiveTvActivity, remove the focus-follow preview start; drive the preview from OK presses exactly as DiscoverActivity's Live TV section does (the .14 machinery, verified live). Focus movement only updates the highlight and the pane's name/now-next lines. Leaving the screen or switching category stops the preview, as today.

## 21. Sort the WHOLE category list (reported Dec 4, 23:47 — spec only)

**Haythem's words:** "i want to be able to sort the whole catogory list."

**Fix shape:** the left column's group list itself becomes orderable his way, extending #18 from channels to categories: long OK on a category opens its actions with **Move** — shift the category Up/Down the list, OK to set it down, Back cancels. His category order persists in the same per-account channel store (new key, keyed by group identity), survives catalog refreshes (new groups append at the end; vanished groups drop out), and applies wherever the group order is shown — the Live TV screen's left column and, for consistency, Discover Live TV's group shelves. ALL / FAVOURITES / HISTORY stay pinned at the top as the special entries they are; his ordering governs the provider groups below them.

## 22. Live TV: use a DIFFERENT media player engine — channels silent in Fanous have sound in IPTV Smarters (reported Dec 5, 11:23 — spec only)

**Haythem's words:** "different media player should be used for live tv, some channels have sound in iptv smarters but don't in our app."

**What this settles:** the #13 audio-track work did not cure the silent channels, and the same streams play WITH sound in Smarters on the same box — so the streams are fine and the gap is our player engine's decoding on the Onn (suspect: surround-format audio the stock ExoPlayer path can't decode without an extension). He orders a different engine for live TV rather than more ExoPlayer tuning.

**Fix shape:**
- Live TV playback (the new LiveTvActivity preview AND full-screen live playback) moves to **libVLC** — the engine Smarters itself offers for exactly this problem, software-decoding the audio formats that leave our current player silent. Movies/series VOD keep the current player (it works, and the #8/#13 machinery is built on it).
- The live features re-wire onto the VLC engine, not dropped: #8 source failover with its announcements and remembered source, #13's audio-track choice (VLC exposes the track list its own way; the picker and the remembered pick carry over), history recording, position-free live semantics (no resume on live). Anything that genuinely cannot ride the new engine gets named in the build report, not silently lost.
- The preview→full-screen handoff keeps working across the engine (the pane and the full player are both the live engine now).

## 23. Save the data: don't reload from the server on every open (reported Dec 5, 11:23 — spec only)

**Haythem's words:** "remember to save the data so the app doesn't need to load data from the sever everytime i open the app or section."

**Fix shape:**
- Opening the app or any section renders IMMEDIATELY from the local stores (catalog database, guide store, shelf snapshots, image cache) — no network call on the open path, nothing waits on the server to paint a screen.
- Refresh moves to the background: after the screen is up, and only when the data is actually stale (catalog ~a day old, guide a few hours — exact windows set in the build), a quiet refresh runs and swaps the new data in WITHOUT losing the user's place (the position-memory machinery already exists for this).
- Everything that is fetched gets persisted: catalog, guide/EPG, Discover charts, artwork — if it was downloaded once, it is on the box until it expires or he refreshes.
- A manual Refresh stays in the Options menus for forcing an immediate reload when he wants one.

## 24. Refresh is MANUAL ONLY — never auto-refresh IPTV or TMDB data (reported Dec 5, 15:28, from his .18 test — spec only; this REVERSES the background-refresh half of #23 as shipped)

**Haythem's words:** "add option to refresh the iptv data otherwise do not refresh at all just use stored data, same for TMDB."

**Fix shape:**
- Remove every automatic/background refresh trigger for IPTV data (catalog sync, guide refresh, playlist re-sync) and TMDB data (charts, shelf snapshots, discovery re-matching): with stored data present, the app uses it as-is, however old — no staleness windows, no signature-change re-fetches, no on-open or timed refreshes.
- The ONLY network refresh paths are his explicit taps: the "Refresh data" options shipped in .18 (Discover Options, the Live TV screen's MENU dialog — keep both, and make sure each one covers BOTH the IPTV data and the TMDB/discovery data, labelled so he can tell it refreshes everything).
- Sole exception: a store that is completely EMPTY (fresh install, or a section never loaded) loads once — that is an initial load, not a refresh. The moment anything is stored, the manual-only rule governs it.
- Artwork/image caching is display plumbing, not data refresh — unchanged.

## 25. Live preview → full screen must be seamless — do NOT reload the channel (reported Dec 5, 15:28 — spec only)

**Haythem's words:** "in live channel, transition from preview to full screen should be smoother no need to reload the channel again."

**What .18 does today:** the preview's VLC player is parked and taken by the full-screen player, BUT if it "isn't playing within 1.2 s" the full screen restarts the chain fresh — in practice the transition visibly reloads/rebuffers the channel.

**Fix shape:** the full-screen player adopts the preview's running player and media as-is — same stream, no stop, no re-open, no rebuffer; only the surface changes size. The restart fallback may fire only when the player has actually errored or stopped, never on a timer against a healthy playing preview. Applies to both preview surfaces (Live TV screen and Discover Live TV), since both hand off to the same full-screen player. If the stream must be re-requested in some edge case, name it in the build report rather than letting it pass as seamless.

## 26. Add an aspect-ratio option to the player (reported Dec 5, 15:28 — spec only)

**Haythem's words:** "no option for spect ratio."

**Fix shape:** the player (IptvPlayback, live and VOD alike) gains an **Aspect** control in its on-screen chrome alongside the Audio picker: Auto/Fit (keep the picture whole), Fill/Zoom (crop to fill the screen), Stretch (fill, ignoring the picture's own ratio), plus the fixed ratios where they make sense (16:9, 4:3). On the VLC engine it drives VLC's scale/aspect settings; on ExoPlayer it drives the PlayerView resize mode. The choice is remembered and applied to the next plays until he changes it.

**Reference (Dec 5, 15:56):** Haythem sent a photo of IPTV Smarters' live player (Bein Sport 3 HD) — "this is iptv smarters player". Its bottom action row is **Channels List · Aspect Ratio · Multi-Screen**, i.e. Aspect Ratio is a first-class bottom-row button in the player, which is where #26's control belongs in ours too. See #27 for the rest of that reference.

## 27. Player parity with the Smarters reference photo (sent Dec 5, 15:56 — spec only)

From the same photo, the live player's working surface:
- **Channels List button** (bottom row): opens the channel list as an overlay WITHOUT leaving playback — pick another channel and it plays in place. This is the zapping surface the player lacks today.
- **Previous / next channel buttons** flanking the pause control in the centre: channel up/down zapping within the current group, in place, no list needed.
- **Now / Next lines** under the video with the channel logo (the photo shows "Now: No Program Found / Next: No Program Found" — Smarters has no guide data for that channel either; ours fills them from the guide store when data exists, same wording when it doesn't).
- Top bar keeps: back, channel number + name, settings. (The photo's cast/lock/report icons are not carried over — no cast or child-lock feature exists in Fanous to hang them on.)
- **Seen in the reference but NOT specced** (awaiting his word — say the word and they get numbers): **Multi-Screen** (bottom row, watch several channels at once — a large feature); the side brightness/volume sliders (phone-player furniture; on the TV the remote already drives system volume, and brightness is not a TV control).

## 28. Series/VOD player parity with the Smarters reference photo (sent Dec 5, 16:18 — spec only)

**Haythem's words:** "and this is for tv shows" — a second reference photo: Smarters playing an episode of "The Doctor of the Soul" (older 4:3 content). Its bottom row is **Episodes · Aspect Ratio · Speed (1x) · Next Episode**, with the seek bar (47:57 / 51:56) above it, back + title top-left, restart + settings top-right.

**Fix shape (the VOD mirror of #27):**
- **Episodes button**: opens the episode list as an overlay WITHOUT leaving playback — pick another episode of the same series and it plays in place (the series counterpart of #27's Channels List).
- **Next Episode button**: jumps straight to the next episode in place (respecting the #8 rule: a deliberate Next press is the user choosing the next episode — the failover never does this on its own).
- **Speed control**: playback speed picker (0.5×–2×, labelled with the current speed like Smarters' "Speed (1x)"), on the VOD player; applies to the ExoPlayer engine (live/VLC keeps its own pace — live streams are not sped up).
- **Aspect Ratio**: #26's control, confirmed present on the VOD player too, same bottom row.
- **Fit presentation for non-16:9 content** (read from the photo): the 4:3 picture sits pillarboxed with a BLURRED FILL of the frame itself in the side bars, not black bars — adopt the same for the Fit mode on both players (the app already uses blurred fill for portrait artwork, #1).

## 5. Access PIN: D-pad arrows instead of a visible number pad, no 6-digit limit

**Seen on TV:** the Customize/Access setup shows a visible numeric pad — "Choose six digits", keys 1–9/0, CLEAR, DELETE — and the code is fixed at six digits.

**Mechanism (verified in .10 code):** `Access.java` uses `PinPad.ask(...)` ("Choose six digits" → "Confirm your PIN"; "Enter six-digit PIN" to verify) with the verifier in `PinSecret`. The length is baked into the prompts and flow.

**Fix (Haythem's direction):** replace the number pad with a D-pad arrow pattern — a sequence of ↑ ↓ ← → presses, like Sreeb's arrow-lock — chosen by the user at whatever length he wants (no fixed six; a sensible minimum such as 4, ended with an explicit Done/OK press, entered twice to confirm). Nothing numeric shown on screen. The same arrow entry replaces the "Enter PIN" prompt everywhere the Access gate asks.

---

## Already verified working in .10 (do not regress)

- Discover is real TMDB data: `Tmdb.java` calls `api.themoviedb.org/3/trending/{movie|tv}/day`, intersected with the local IPTV index; JustWatch GraphQL is the second source.
- Playback verified live: a movie (Little Man Tate) streams from the Hydra Xtream account; MBC Thaqafiah plays live (first frame can take ~20 s — buffering, not failure).
- Hero artwork loads for titles that have landscape art; Drama posters load; Trending Movies 72 of 100 in IPTV, Trending Series 90 of 100; ratings on posters; "In IPTV" badges.
- Continue Watching (4 titles with resume) and Live sports · Today shelf live in Highlights; Options menu present.
- Catalog on the Onn: 57 movie groups, 60 series groups, 158 live groups.
