package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 1.3-iptv.137 (#193, pass 81): the owner's two defects.
 *
 * <p>Back: one press from the top level of Live TV, TV Shows (Series) or Movies
 * lands on Home. Before this pass Live TV collapsed focus pane by pane
 * (channels -> categories, the standing-search clear sitting unreachable after
 * it) and Discover collapsed covers/bar -> rail, and both screens are launched
 * from Home with NEW_TASK so even the final finish could surface the launcher
 * instead of Home. The decisions are pure ({@link LiveScreen#backAction},
 * {@link DiscoverActivity#backAction}) and pinned here in full priority order;
 * the Home landings are explicit CLEAR_TOP arrivals (#92's openHome pattern).
 * Open sub-states still step back one level first: the enlarged preview and
 * its overlay, hand moves, a standing search/filter, a drop-down, dialogs.
 *
 * <p>Live TV search: the dialog and its all-groups filter were sound, but the
 * search icon sat one buried category-walk away from the landing pane, the
 * remote's SEARCH/VOICE_ASSIST keys were dead on this screen (they work on
 * Discover and Home), and applying a search re-cleaned every channel name per
 * title and per sort comparison on the UI thread. Arabic queries also missed
 * the folded spellings (ة/ه, ى/ي, إ/ا) that the rest of the app folds. Entry
 * reachability, the one-clean-per-channel filter and the Arabic folds are
 * pinned here.
 */
public class Iptv137Pass81Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        File alt = new File("Fanous-TV/" + rel);
        if (alt.exists()) return new String(Files.readAllBytes(alt.toPath()), StandardCharsets.UTF_8);
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    private static Catalog.Title channel(String name, int id) {
        Catalog.Title t = new Catalog.Title(id, Iptv.LIVE, name, "", "", 0);
        t.iptvScope = "scope";
        return t;
    }

    private static List<String> names(List<Catalog.Title> list) {
        List<String> out = new ArrayList<>();
        for (Catalog.Title t : list) out.add(t.title);
        return out;
    }

    // ---- Live TV back ladder ---------------------------------------------------

    @Test public void liveBackStepsOutOfSubStatesThenGoesHome() {
        // Nothing open: the top level, in any focus pane — one Back goes Home.
        assertEquals(LiveScreen.BackAction.GO_HOME,
                LiveScreen.backAction(false, false, false, false, false));
        // A standing search is a sub-state: Back exits it to the channel list first.
        assertEquals(LiveScreen.BackAction.CLEAR_SEARCH,
                LiveScreen.backAction(false, false, false, false, true));
        // Hand moves cancel before the search or Home.
        assertEquals(LiveScreen.BackAction.CANCEL_MOVE,
                LiveScreen.backAction(false, false, false, true, true));
        assertEquals(LiveScreen.BackAction.CANCEL_CATEGORY_MOVE,
                LiveScreen.backAction(false, false, true, true, true));
        // The enlarged preview shrinks next; its overlay hides before that.
        assertEquals(LiveScreen.BackAction.SHRINK,
                LiveScreen.backAction(false, true, true, true, true));
        assertEquals(LiveScreen.BackAction.HIDE_OVERLAY,
                LiveScreen.backAction(true, true, true, true, true));
        // The overlay flag alone (not maximized) still hides first, as the old code did.
        assertEquals(LiveScreen.BackAction.HIDE_OVERLAY,
                LiveScreen.backAction(true, false, false, false, false));
    }

    @Test public void liveBackIsWiredThroughThePureDecisionAndGoesHomeExplicitly() throws Exception {
        String live = source("LiveTvActivity.java");
        assertTrue("the page decision is the pure ladder",
                live.contains("LiveScreen.backAction(maximized && maxOverlayVisible(), maximized,"));
        assertTrue("clearing a search lands back on the channel list",
                live.contains("case CLEAR_SEARCH -> {"));
        assertTrue(live.contains("col = CHANS;   // out of the search, back to the channel list (#193)"));
        // Top-level Back brings Home forward explicitly instead of finishing
        // into whatever task NEW_TASK left behind.
        assertTrue(live.contains("if (page == null || !page.back()) goHome();"));
        assertTrue(live.contains("Intent home = new Intent(this, MainActivity.class)"));
        assertTrue(live.contains("Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP"));
        assertTrue(live.contains("putExtra(MainActivity.EXTRA_FROM_HELPER, true)"));
        assertTrue("the maximised-preview stepping inside Page.back is untouched",
                live.contains("case SHRINK -> restorePreview();"));
        assertTrue(live.contains("case HIDE_OVERLAY -> hideMaxOverlay();"));
    }

    // ---- Discover back ladder ----------------------------------------------------

    @Test public void discoverBackClosesMenusClearsSearchThenGoesHome() {
        assertEquals(DiscoverActivity.BackAction.GO_HOME,
                DiscoverActivity.backAction(false, false));
        assertEquals(DiscoverActivity.BackAction.CLEAR_SEARCH,
                DiscoverActivity.backAction(false, true));
        assertEquals(DiscoverActivity.BackAction.CLOSE_MENU,
                DiscoverActivity.backAction(true, true));
        assertEquals(DiscoverActivity.BackAction.CLOSE_MENU,
                DiscoverActivity.backAction(true, false));
    }

    @Test public void discoverBackIsWiredAndKeepsTheKeyboardFirst() throws Exception {
        String discover = source("DiscoverActivity.java");
        assertTrue(discover.contains("backAction(menu >= 0, query != null)"));
        assertTrue("a standing search clears to the sections, rail focused",
                discover.contains("query = null;"));
        // Search-dialog / keyboard Back still belongs to the keyboard check, first.
        assertTrue(discover.contains("if (!TvKeyboard.back() && !page.back()) goHome();"));
        assertTrue(discover.contains("FLAG_ACTIVITY_CLEAR_TOP"));
        assertTrue(discover.contains("android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP"));
    }

    // ---- sibling audit -------------------------------------------------------------

    @Test public void cleanupBackGoesHomeExplicitlyAndStepsFromListToCard() throws Exception {
        String cleanup = source("CleanupActivity.java");
        assertTrue(cleanup.contains("if (!page.back()) goHome();"));
        assertTrue(cleanup.contains("FLAG_ACTIVITY_CLEAR_TOP"));
        // Its one in-page step (app list -> card) is unchanged.
        assertTrue(cleanup.contains("if (menu) return false;"));
    }

    @Test public void titleAndGuideBackAlreadyFinishToTheirCaller() throws Exception {
        // Audit pins (#193): neither screen swallows a top-level Back — the
        // title page steps back only inside its cast/episodes sections (#126),
        // the guide finishes to the screen that opened it. Untouched.
        String title = source("TitleActivity.java");
        assertFalse(title.contains("public void onBackPressed()"));
        assertTrue(title.contains("else if(code==KeyEvent.KEYCODE_BACK) personIndex=-1;"));
        assertFalse(source("GuideActivity.java").contains("onBackPressed"));
    }

    // ---- Live TV search: entry reachability -----------------------------------------

    @Test public void upFromTheFirstChannelReachesTheSearchIcon() {
        assertTrue(TopSearch.chansUpLeaves(0));
        assertTrue(TopSearch.chansUpLeaves(-1));
        assertFalse(TopSearch.chansUpLeaves(1));
        assertFalse(TopSearch.chansUpLeaves(7));
    }

    @Test public void searchKeysAndMenuReachTheSameDialog() throws Exception {
        String live = source("LiveTvActivity.java");
        assertTrue(live.contains("if (TopSearch.chansUpLeaves(chanSel))"));
        assertTrue("'Up at the first channel reaches the top-bar search icon'",
                live.contains("col = BAR;"));
        assertTrue("the remote's SEARCH button opens the dialog, as on Discover",
                live.contains("if (code == KeyEvent.KEYCODE_SEARCH) {   // the remote's search button, as on Discover (#193)"));
        assertTrue(live.contains("searchDialog();"));
        assertTrue("the remote's microphone button starts voice search",
                live.contains("if (code == KeyEvent.KEYCODE_VOICE_ASSIST)"));
        assertTrue("MENU offers the same dialog",
                live.contains("names.add(\"Search channels\");"));
        assertTrue(live.contains("else if (acts.get(i) == 3) searchDialog();"));
    }

    // ---- Live TV search: filtering, Arabic folding, empty query ------------------------

    @Test public void arabicQueryFoldsLikeTheRestOfTheApp() {
        // ة typed as ه (and back), ى as ي, إ as ا, tatweel stretched words.
        assertTrue(LiveScreen.matches("قناة الجزيرة مباشر", "قناة الجزيره"));
        assertTrue(LiveScreen.matches("قناة الجزيره", "الجزيرة"));
        assertTrue(LiveScreen.matches("فتى الشاشة", "فتي"));
        assertTrue(LiveScreen.matches("إم بي سي ١", "ام بي سي"));
        assertTrue(LiveScreen.matches("قناة النور", "قنـاة"));
        // Arabic-Indic digits are the ASCII digits, and back.
        assertTrue(LiveScreen.matches("قناة 24", "قناة ٢٤"));
        assertTrue(LiveScreen.matches("قناة ٢٤", "قناة 24"));
        // A different Arabic name still does not match.
        assertFalse(LiveScreen.matches("قناة النور", "الجزيرة"));
        assertFalse(LiveScreen.matches("قناة الجزيرة", "النور"));
    }

    @Test public void arabicFilterKeepsOnlyMatchesAndRanksTheFoldedExactFirst() {
        List<Catalog.Title> all = Arrays.asList(
                channel("قناة الجزيرة مباشر", 1),
                channel("قناة النور", 2),
                channel("الجزيرة", 3));
        // Folded-exact ("الجزيره" -> الجزيرة) outranks the merely-containing channel.
        assertEquals(Arrays.asList("الجزيرة", "قناة الجزيرة مباشر"),
                names(LiveScreen.filter(all, "الجزيره")));
        assertEquals(Arrays.asList("قناة النور"),
                names(LiveScreen.filter(all, "النور")));
        assertEquals(0, LiveScreen.filter(all, "العربية").size());
    }

    @Test public void emptyQueryFiltersToTheWholeCatalogInOrder() {
        List<Catalog.Title> all = Arrays.asList(
                channel("Bein Sport 1", 1),
                channel("قناة النور", 2),
                channel("MBC 1", 3));
        assertEquals(names(all), names(LiveScreen.filter(all, "")));
        assertEquals(names(all), names(LiveScreen.filter(all, "   ")));
        assertEquals(names(all), names(LiveScreen.filter(all, null)));
        assertEquals(0, LiveScreen.filter(all, "zzz").size());
        assertEquals(0, LiveScreen.filter(null, "mbc").size());
    }

    @Test public void englishSearchStillReachesThroughTheDressing() {
        // The pre-#193 behaviour the refactor must not lose (#123 ranks).
        List<Catalog.Title> all = Arrays.asList(
                channel("AR | MBC Thaqafiah HD", 1),
                channel("News 24", 2),
                channel("MBC 1", 3));
        List<String> got = names(LiveScreen.filter(all, "mbc"));
        // Both are cleaned-prefix fits (rank 1), so catalog order breaks the tie.
        assertEquals(Arrays.asList("AR | MBC Thaqafiah HD", "MBC 1"), got);
    }

    // ---- version -------------------------------------------------------------------

    @Test public void versionIsIptv140() throws Exception {
        String rel = "app/build.gradle";
        File found = null;
        for (String root : new String[]{".", "app", "..", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) { found = f; break; }
        }
        assertTrue(found != null && new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8)
                .contains("versionName '1.3-iptv.142'"));
        assertTrue(found != null && new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8)
                .contains("versionCode 152"));
    }
}
