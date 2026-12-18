package com.nareshjagriya.tvtown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.TimeZone;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 1.3-iptv.57 (#113): perfecting pass 3 — data correctness, search, text.
 * (1) A NULL name/overview cell (a legacy catalog row) stored nulls that meta(),
 * key() and Metadata.fill dereference bare; the constructor and the cursor read
 * now normalize them to empty, like the date guard (#111) beside them.
 * (2) A symbols-only search query normalized to "" and range-matched every
 * credited title in the SQL fallback; the credits term now requires a name.
 * (3) The SQL search path (Services.normalize: FTS tokens, match/literal names,
 * credits, failover/pin identities) never folded interchangeable Arabic
 * spellings (ة/ه, ى/ي, tatweel) that SearchMatch.plain has always folded, so the
 * two search paths disagreed; normalize folds them now and the FTS index holds
 * the folded name.
 * (4) The manual-refresh outcome was stored globally and shown for whichever
 * source was active; it is scoped per source now, and source removal clears the
 * scoped keys. The outcome date reads in the TV's own zone, not UTC.
 * (5) Source removal left EpisodeStore files and generation keys behind, to be
 * served as fresh if the same credentials were re-added; removal wipes them.
 * (6) A live channel chosen in keyboard search opened the title page, not the
 * three-pane Live TV screen at that channel (#88).
 * (7) The title-card translator left a mid-string "Season" fragment in English
 * when an episode title led the detail line.
 * (8) Subtitle track picks did not persist (audio picks always did); the picker's
 * choice (track or Off) is remembered per content key now and re-applied.
 * (9) applySavedOrder kept duplicate channel identities when no order was saved
 * (collapsing them once one was), and an ungrouped pin could never re-resolve
 * after a provider renumber.
 * (10) Favorites re-checked only the kids allow-list against the live title;
 * hidden/title/category hides from a group move still showed. The watchlist
 * shelf never resolved the live title at all. Both judge the live title now.
 * (11) Older episode records whose season/episode fields were never set lost
 * their "Season N · Episode M" wording on the player surfaces; the name's
 * "S4 E9 ·" prefix stands in now.
 * (12) Defensive: an empty typed-word list indexed typedWords[0] in score();
 * a legacy "series" kind keyed no subtitle-style override.
 * Pure rules and source pins only; no screen, no network.
 */
public class Iptv57Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        throw new AssertionError("main source not found for " + file + " from " + System.getProperty("user.dir"));
    }

    private static int count(String haystack, String needle) {
        int n = 0, at = 0;
        while ((at = haystack.indexOf(needle, at)) >= 0) { n++; at += needle.length(); }
        return n;
    }

    // ---- (1) NULL catalog cells -------------------------------------------------------------

    @Test public void nullTitleCellsReadAsEmptyNotCrash() {
        Catalog.Title t = new Catalog.Title(1, null, null, null, null, 0);
        assertEquals("", t.type);
        assertEquals("", t.title);
        assertEquals("", t.overview);
        assertEquals(0, t.year);
        assertTrue(t.meta() != null);   // genres/label paths dereference title fields bare
    }

    @Test public void cursorReadNormalizesExtensionGroupAndGenres() throws Exception {
        String iptv = source("Iptv.java");
        assertTrue(iptv.contains("t.genres = genreText == null ? \"\" : genreText"));
        assertTrue(iptv.contains("t.iptvGroup = grp == null ? \"\" : grp"));
        assertTrue(iptv.contains("t.extension = ext == null ? \"\" : ext"));
    }

    // ---- (2) symbols-only search ------------------------------------------------------------

    @Test public void creditsRangeNeedsANormalizedName() {
        assertFalse(Iptv.searchCreditsApplies(null));
        assertFalse(Iptv.searchCreditsApplies(""));
        assertTrue(Iptv.searchCreditsApplies("sport"));
    }

    @Test public void searchFallbackGuardsTheCreditsTerm() throws Exception {
        String iptv = source("Iptv.java");
        assertTrue(iptv.contains("if (searchCreditsApplies(normalized))"));
        assertFalse(iptv.contains("normalized.isEmpty() ? \"\" : normalized"));
    }

    // ---- (3) Arabic folding in the SQL search path -------------------------------------------

    @Test public void arabicSpellingsFoldTogetherInNormalize() {
        assertEquals(Services.normalize("مدرسة"), Services.normalize("مدرسه"));       // ة / ه
        assertEquals(Services.normalize("فتوى"), Services.normalize("فتوي"));          // ى / ي
        assertEquals(Services.normalize("السلام"), Services.normalize("الســلام"));    // tatweel
        assertEquals(Services.normalize("اسلام"), Services.normalize("إسلام"));        // إ already folds via NFD marks
        assertEquals(Services.normalize("مدرسة الفجر"), SearchMatch.plain("مدرسة الفجر"));
        assertEquals(Services.normalize("مدرسه الفجر"), SearchMatch.plain("مدرسة الفجر"));
    }

    @Test public void ftsIndexHoldsFoldedNames() throws Exception {
        String iptv = source("Iptv.java");
        assertTrue(iptv.contains("Services.normalize(name == null ? \"\" : name)"));
        assertFalse(iptv.contains("INSERT INTO title_search(docid,name,kind) SELECT rowid,name,kind FROM titles"));
    }

    // ---- (4) refresh outcome scope + local date ----------------------------------------------

    @Test public void refreshOutcomeKeysCarryTheScope() throws Exception {
        String refresh = source("ManualRefresh.java");
        assertTrue(refresh.contains("a.scope + \"/\" + KEY_OUTCOME"));
        assertTrue(refresh.contains("a.scope + \"/\" + KEY_AT"));
        assertTrue(refresh.contains("Services.localDateText(atMs)"));
        String account = source("IptvAccount.java");
        assertTrue(account.contains("k.startsWith(scope + \"/\")"));
    }

    @Test public void localDateTextUsesTheTvZone() {
        TimeZone before = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
            long twoAmUtc = Services.dateMs("2026-01-01") + 2 * 3600_000L;   // 2026-01-01 02:00 UTC = 2025-12-31 in New York
            assertEquals("2026-01-01", Services.dateText(twoAmUtc));         // release instants stay UTC
            assertEquals("2025-12-31", Services.localDateText(twoAmUtc));    // wall-clock moments read local
            assertEquals("", Services.localDateText(0));
        } finally {
            TimeZone.setDefault(before);
        }
    }

    // ---- (5) episode files die with their source ----------------------------------------------

    @Test public void episodeFilesBelongToTheirScopeOnly() {
        assertTrue(EpisodeStore.belongsToScope("episodes-abc123-42.json", "abc123"));
        assertTrue(EpisodeStore.belongsToScope("episodes-abc123-42-tmdb2.json", "abc123"));
        assertFalse(EpisodeStore.belongsToScope("episodes-abcdef-42.json", "abc123"));
        assertFalse(EpisodeStore.belongsToScope("episodes-abc123-42.json.staging", "abc123"));
        assertFalse(EpisodeStore.belongsToScope("episodes-abc123-42.json", ""));
        assertFalse(EpisodeStore.belongsToScope(null, "abc123"));
        assertFalse(EpisodeStore.belongsToScope("episodes-abc123-42.json", null));
    }

    @Test public void sourceRemovalWipesTheEpisodeStore() throws Exception {
        String account = source("IptvAccount.java");
        assertTrue(account.contains("EpisodeStore.wipeScope(c, scope)"));
        String store = source("EpisodeStore.java");
        assertTrue(store.contains("remove(\"gen/\" + scope)"));
        assertTrue(store.contains("key.startsWith(\"attempt/\" + scope + \"/\")"));
    }

    // ---- (6) live search hits land on the three-pane -------------------------------------------

    @Test public void liveKeyboardHitsOpenAtTheChannel() throws Exception {
        String keyboard = source("TvKeyboard.java");
        assertTrue(keyboard.contains("Iptv.LIVE.equals(h.online.type)"));
        assertTrue(keyboard.contains("LiveTvActivity.openAt(a, h.online)"));
    }

    // ---- (7) title-card fragments ---------------------------------------------------------------

    @Test public void titleCardTranslatesMidStringSeasonAndEpisode() {
        java.util.function.Function<String, String> tr = s -> s
                .replace("TV series", "SERIES-AR").replace("Season ", "SEASON-AR ")
                .replace("Episode ", "EPISODE-AR ");
        TitleCardText.Card led = TitleCardText.episode("Pilot", 2, 4, "Show");
        assertEquals("Pilot   \u00b7   Season 2   \u00b7   Episode 4", led.detail);
        TitleCardText.Card out = L10n.titleCard(led, tr);
        assertEquals("SERIES-AR", out.caption);
        assertEquals("Pilot   \u00b7   SEASON-AR 2   \u00b7   EPISODE-AR 4", out.detail);
        TitleCardText.Card bare = L10n.titleCard(TitleCardText.episode("", 2, 4, "Show"), tr);
        assertEquals("SEASON-AR 2   \u00b7   EPISODE-AR 4", bare.detail);
    }

    // ---- (8) subtitle track persistence -----------------------------------------------------------

    @Test public void subtitleTrackKeysAreStableText() {
        assertEquals("ara|Arabic|application/ttml",
                AudioTracks.textKeyOf("ara", "Arabic", "application/ttml"));
        assertEquals("||", AudioTracks.textKeyOf(null, null, null));
        assertEquals("off", AudioTracks.TEXT_OFF);
        assertFalse(AudioTracks.TEXT_OFF.equals(AudioTracks.textKeyOf("ara", "Arabic", "text/vtt")));
    }

    @Test public void subtitlePicksPersistAndReapply() throws Exception {
        String playback = source("IptvPlayback.java");
        assertTrue(playback.contains("rememberText(index==0 ? AudioTracks.TEXT_OFF : choiceKeys.get(index-1))"));
        assertEquals(3, count(playback, "applyTextPreference();"));
        assertTrue(playback.contains("getString(textPrefsKey(), \"\")"));
    }

    // ---- (9) channel order duplicates + ungrouped pins --------------------------------------------

    @Test public void savedOrderCollapsesDuplicatesEvenWhenEmpty() {
        Catalog.Title a1 = channel("Alpha", "g", 1), a2 = channel("Alpha", "g", 2);
        Catalog.Title b = channel("Beta", "g", 3);
        assertEquals(Arrays.asList(a1, b), ChannelOrder.applySavedOrder(Arrays.asList(a1, b, a2), new java.util.ArrayList<>()));
        assertEquals(Arrays.asList(a1, b), ChannelOrder.applySavedOrder(Arrays.asList(a1, b, a2), null));
        assertEquals(Arrays.asList(a1, b), ChannelOrder.applySavedOrder(Arrays.asList(a1, b, a2),
                java.util.Collections.singletonList(ChannelOrder.key(a1))));
    }

    private static Catalog.Title channel(String name, String group, int id) {
        Catalog.Title t = new Catalog.Title(id, Iptv.LIVE, name, "", "", 0);
        t.iptvScope = "scope";
        t.iptvGroup = group;
        return t;
    }

    @Test public void ungroupedPinsResolveThroughTheAllChannelsScan() throws Exception {
        String order = source("ChannelOrder.java");
        assertTrue(order.contains("db.liveChannels()"));
        assertTrue(order.contains("pin.group.isEmpty() ? db.liveChannels()"));
    }

    // ---- (10) live-group re-checks -------------------------------------------------------------------

    @Test public void favoritesAndWatchlistJudgeTheLiveTitle() throws Exception {
        String favorites = source("Favorites.java");
        assertTrue(favorites.contains("Access.categoryHidden(db.context, e.scope, e.type, live.iptvGroup, live.iptvGroupName)"));
        String shelves = source("PersonalShelves.java");
        assertTrue(shelves.contains("db.cachedTitle(e.type, e.streamId)"));
        assertTrue(shelves.contains("live != null ? live : Library.fromEntry(e)"));
    }

    // ---- (11) episode wording from the name prefix -----------------------------------------------------

    @Test public void episodeNamesCarrySeasonWhenFieldsMissing() {
        IptvProgress ep = new IptvProgress("s", "series", 9, 42, "S4 E9 \u00b7 Pilot", "", "");
        assertTrue(VodPanel.metadata(ep).contains("Season 4"));
        assertTrue(VodPanel.metadata(ep).contains("Episode 9"));
        assertTrue(TitleCardText.of(ep, null, null).detail.contains("Season 4"));
        ep.season = 2;   // recorded fields still win over the prefix
        assertTrue(VodPanel.metadata(ep).contains("Season 2"));
    }

    // ---- (12) defensive edges ---------------------------------------------------------------------------

    @Test public void emptySearchScoresNoneNotCrash() {
        String[] none = new String[0];
        String[] nameWords = SearchMatch.words(SearchMatch.plain("Pilot"));
        assertEquals(SearchMatch.NONE,
                SearchMatch.score("", none, none, "pilot", nameWords, SearchMatch.sounds(nameWords)));
    }

    @Test public void legacySeriesKindKeysAsTv() {
        assertEquals("s/tv/7", SubtitleStyle.titleKey("s", "series", 7, 0));
        assertEquals("s/tv/42", SubtitleStyle.titleKey("s", "series", 9, 42));
        assertEquals(null, SubtitleStyle.titleKey("s", "bogus", 7, 0));
    }
}
