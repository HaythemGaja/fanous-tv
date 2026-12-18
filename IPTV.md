# Fanous TV for IPTV

This edition uses the original TV Town home, poster browser, title pages and D-pad navigation. Its video catalog comes from the Xtream account configured on the TV. Installed Android apps remain available as launcher shortcuts.

## First run

Open **Customize Fanous TV → Library → IPTV source → Xtream account**. Enter your Xtream server address, username and password, then choose **Connect**. The app verifies the subscription before saving the login on the TV with Android Keystore. Use the server URL provided by your IPTV service. HTTP connections send the login in plaintext. Existing accounts keep their saved server and credentials.

Open **Discover** or use the **Live TV**, **Movies** and **Series** dock tiles. The first visit indexes that part of the library. Movies play in the built-in player. For a new show, **Start watching** opens the first available regular episode. On return, the primary action resumes an unfinished episode. After a completed episode, it can start the next episode in episode order. Choose **Episodes** to browse seasons manually. Search results support partial title words, including words out of order. Press **OK** on a result to start watching or hold **OK** for details. On other Discover posters, hold **OK** or press the remote’s **Play** button to start. Posters with a known score show a star and a rating out of ten in the top-right corner. On a channel's title page, select **Guide** to load the provider's programme listings, or **Watch live** to tune in. A channel can still play if its guide is empty.

**Discover → Highlights** includes Trending Movies, Trending Series, Airing Today, For You and Recently Added. When connected, TMDB supplies its daily movie and TV charts independently. JustWatch supplies a chart fallback. Each chart names its source and shows how many entries match the active IPTV account. Posters stay in chart order. **In IPTV** opens the playable title. **No IPTV match** opens its synopsis. **IPTV unknown** means the index could not be checked. Select the title and choose **Check again** to retry. **Discover → Options** can hide unmatched titles. **Follow all unmatched chart titles** adds the confirmed missing movies and series in the current charts to the active account’s watchlist. **Notify me** follows a missing title even after it leaves the chart. When the catalog refreshes or the launcher reopens, matches appear in the Notify me watchlist with an alert. If TV notifications are permitted, an Android notification also opens the watchlist. Home fills remaining places with the highest-rated titles in your library.

**Airing Today** uses the saved TMDB credential to list TV series scheduled to air on the current date in the TV’s time zone. Each badge describes series availability in the active IPTV library. Select a matched series and open Episodes to see which episodes the provider currently offers.

**For You** matches TMDB recommendations from up to three recently watched movies or parent series to playable entries in your IPTV library. Played episodes contribute to their series. Completed titles still influence recommendations after leaving Continue Watching. With a TMDB credential, this row includes related titles from TMDB. Without one, JustWatch genre discoveries and playable titles from recently watched IPTV categories fill the row. When a category has too few unwatched titles, the shelf also draws on the rest of the local library. With no history yet, it starts with popular titles.

**Customize Fanous TV → Library → TMDB connection** accepts an optional TMDB API read token or v3 key. JustWatch works with the regional catalog without a separate login where its feed is available. Matching uses movie or series type and the provider’s TMDB ID first. The local index recognizes language and quality tags and release years appended to provider titles. Matching prefers an exact title and year. For a missing year, a distinctive exact title can match a single local entry, provided no conflicting release is known. Both charts use up to five TMDB pages when provided. Visible cards and the Home hero look up missing artwork in the background. Opening a matched title keeps the provider’s stream or series ID for Play, My List and Continue Watching. Movie and series pages can fill missing artwork, plot, runtime and, with TMDB, cast. Live TV and the guide come from the IPTV source.

**Recently added** uses the provider’s added or updated dates. **Continue watching** records local movie and episode positions, scoped to this account. **+ My List** saves a title to the account's watchlist. The Home, language and app layout preferences from an existing installation can be retained when Android accepts an update with the same signing key. Previous third-party service IDs and playback history belong to their original catalogs.

## Watching and browsing

Continue Watching appears on Home (Down from the dock) and in Highlights. Press OK to resume the saved movie or episode. On a channel, OK tunes immediately. Hold OK or press Info for channel details. Opening the channel page prepares a muted, paused live stream for up to 30 seconds. The player displays the channel logo and loading indicator until the first frame.

Press Menu on the remote in the full-screen channel to browse with the mini-player. The channel stays in the lower corner while navigating Discover, Home, title pages and the TV guide. Use **Options → Full-screen channel** in Discover or press **Menu** on the other browsing screens to expand or close it. Leaving the launcher stops the corner player.

Live channel cards show Now and Next when listings are available. **Options → TV guide** displays channels on a common time axis. Earlier and Later move by two hours. Select an archived programme to play catch-up when the channel advertises an archive and the programme falls inside that window. **Live sports · Today** lists current and upcoming sports broadcasts from the guide. The list uses the TV's local day.

Press Down from the title-page buttons to focus cast and director names, then OK to search the indexed IPTV credits. Discover supports voice input through **Options → Voice search**; recognition requires a speech provider on the TV. Title and person searches include provider credits and credits learned from title details.

## M3U playlists and XMLTV

Choose **IPTV source → M3U playlist and XMLTV guide**. Enter a playlist URL or choose a local M3U file with the TV file picker. Choose a local XMLTV file or enter its URL for the guide. Local playlists must contain HTTP or HTTPS stream addresses. The guide is optional. An explicit guide takes precedence over the first URL in the playlist’s `url-tvg` or `x-tvg-url` header. Channel guide matching uses the playlist’s `tvg-id` and XMLTV’s `programme channel`. Gzip feeds, relative HTTP stream and artwork links, and XMLTV time offsets are supported.

Movies are recognized by VOD metadata, provider movie paths, or common video extensions. Series entries named like `Show S01E02` are grouped by show and season. Other entries appear under Live TV. M3U files without ratings or added dates use playlist order on the ranked shelves. The built-in player opens the media address from the playlist.

## Customize and lock

Open **Customize Fanous TV → System and access → Parental controls**. Use **Launcher restrictions** to set restrictions for the launcher, settings, featured titles, media types, search, guide, Continue watching, My Watchlist, installed apps, inputs and other launcher actions. **Available** restores a feature. **Hide** appears for features that can be removed from the interface.

- **Whole launcher** asks for the PIN when returning from outside the launcher. **Relock protected features** clears the current visit's grants.
- **Installed apps** controls each launcher's shortcut. **Individual settings** lets you PIN-protect specific settings rows.
- On a channel, movie or series page, **Restrictions** lets you lock or hide the title or its provider category. **Content restrictions** in Settings can restore a hidden item. Series restrictions cover its episodes and resume shortcuts. Hold OK on an episode in the season list for an individual episode restriction.
- The PIN is six digits. Move with the arrows and press OK on each digit. Choose **Delete** to undo the last digit. Enter the PIN twice to create it. An existing PIN is required to change restrictions or remove it. Five failed attempts introduce a 30-second delay.
- Restrictions apply to entry points in TV Town. Android system menus, other launchers and direct launches outside TV Town are governed by the TV itself.
- **Home → Apps on Home** edits the dock. **Home → Top picture shows** selects Trending, Recently added or a random selection. **Lite mode** reduces animation, blur and image memory on smaller TVs.

## Player remote

With controls hidden, OK toggles play and pause. Left and Right seek ten seconds on a seekable movie or episode. Holding an arrow increases each repeated seek to thirty seconds. Up or Down shows the controls. With controls visible, use the arrows to move focus and OK to activate the focused button. Back hides the controls, then returns. Dedicated Play, Pause, Fast Forward and Rewind buttons also work. Live TV uses the provider’s live position.

## Build

Open the folder containing gradlew in Android Studio with JDK 17 and Android SDK 34. The minimum supported TV version is Android 9. From the project root, run the following command.

    ./gradlew testDebugUnitTest assembleDebug

On Windows, use gradlew.bat. The debug APK is written under app/build/outputs/apk/debug/. Installing over an existing launcher requires the same signing key. The original upstream release workflow builds from a Git tag with that repository's signing secrets.

## Possible next additions

- **Favorite channels with previous-channel recall** would reduce the steps between frequently watched live channels.
- **A multi-channel Now/Next guide** could fetch listings only for the visible rows.
- **Profiles** could give each viewer their own watchlist, resume positions, dock and restrictions.

## Further performance work

Home and discovery shelves are saved as private, account-specific JSON files. On reopening, Home reads the saved shelf and resolves its stream IDs in the on-device SQLite index. Fresh data can open offline. After three hours, browsing can still use the existing index while TV Town checks the provider in the background. A changed account, catalog, metadata setting or restriction invalidates affected snapshots. A failed refresh preserves the last complete index. Discover reads 48 titles per shelf page. The on-device catalog excludes cached video bytes. This edition also removes the upstream YouTube extractor dependency and bundled native MP3 encoders.

Measure cold start, focus-to-poster time and peak memory on the target TV using a real playlist. If first import dominates, make background indexing favor the categories the viewer selected. If large text searches dominate, add an FTS index with Arabic and Latin title tests. If artwork dominates, request thumbnails at the display size and set a separate logo cache budget for Live TV.
