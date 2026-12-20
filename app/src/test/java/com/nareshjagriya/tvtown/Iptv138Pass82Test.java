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
 * 1.3-iptv.138 (#194, pass 82): the owner's two defects, round 2. (Historical heading; its version pin below now reads .139.)
 *
 * <p>Live TV search: the filter itself was sound (.137 proved the folded forms), but
 * two glue defects kept typed words from ever becoming results on the TV. Confirm
 * reached the filter only on the dialog's Search button or an IME_ACTION_SEARCH
 * editor action — TV keyboards that confirm with DONE/GO, or hand the remote's
 * OK/ENTER/SEARCH back to the field as a raw key, dropped the words on the floor.
 * And applying a search ran the full-catalog filter synchronously on the UI thread:
 * over an 11k-channel catalog the screen stalled after the dialog had gone, reading
 * as "search does nothing", with keys pressed meanwhile landing on the fresh list.
 * Confirm now accepts every TV confirm variant, and the filter runs on the worker
 * behind a sequence ticket a clear/re-browse/newer search invalidates.
 *
 * <p>Add to favorite: the pin into My Channels (the Favorites category's store)
 * lived only behind a held OK, and the hint named that hold only while the focused
 * channel itself was previewing — in the ordinary browse states nothing mentioned
 * it, and a remote whose held OK does not repeat made the whole channel menu
 * (favorite, Move, guest watch list, details) unreachable. The same rows now stand
 * at the top of MENU whenever a channel is focused, worded Add/Remove favorites,
 * over the unchanged ChannelOrder pin store; the hint names the hold everywhere.
 */
public class Iptv138Pass82Test {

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

    private static int occurrences(String haystack, String needle) {
        int n = 0, at = 0;
        while ((at = haystack.indexOf(needle, at)) >= 0) { n++; at += needle.length(); }
        return n;
    }

    private static Catalog.Title channel(String name, String group, int id) {
        Catalog.Title t = new Catalog.Title(id, Iptv.LIVE, name, "", "", 0);
        t.iptvScope = "scope";
        t.iptvGroup = group;
        return t;
    }

    private static List<String> names(List<Catalog.Title> list) {
        List<String> out = new ArrayList<>();
        for (Catalog.Title t : list) out.add(t.title);
        return out;
    }

    private static List<Catalog.Title> providerCatalog() {
        return Arrays.asList(
                channel("UK: BBC ONE", "uk", 1),
                channel("AR| MBC 1 HD", "arabic", 2),
                channel("News 24", "news", 3),
                channel("AR | MBC Thaqafiah HD", "arabic", 4));
    }

    // ---- search filtering: the brief's provider-shaped names --------------------------------

    @Test public void mbcFindsTheProviderDressedChannels() {
        // "mbc" finds "AR| MBC 1 HD" (no spaces around the pipe) and its namesake;
        // both are cleaned-prefix fits, so catalog order breaks the tie.
        assertEquals(Arrays.asList("AR| MBC 1 HD", "AR | MBC Thaqafiah HD"),
                names(LiveScreen.filter(providerCatalog(), "mbc")));
        assertEquals(Arrays.asList("AR| MBC 1 HD", "AR | MBC Thaqafiah HD"),
                names(LiveScreen.filter(providerCatalog(), "MBC")));
    }

    @Test public void bbcFindsThroughTheCountryPrefix() {
        assertEquals(Arrays.asList("UK: BBC ONE"),
                names(LiveScreen.filter(providerCatalog(), "bbc")));
        assertTrue(LiveScreen.matches("UK: BBC ONE", "BBC One"));
    }

    @Test public void arabicQueryFindsArabicChannelThroughDiacritics() {
        // Harakat on the stored name are marks the plain fold drops, both ways round.
        assertTrue(LiveScreen.matches("قَنَاةُ الْجَزِيرَةِ مُبَاشِر", "قناة الجزيرة"));
        assertTrue(LiveScreen.matches("قناة الجزيرة مباشر", "قَنَاة"));
        List<Catalog.Title> all = Arrays.asList(
                channel("قَنَاةُ النُّورِ HD", "arabic", 1),
                channel("UK: BBC ONE", "uk", 2));
        assertEquals(Arrays.asList("قَنَاةُ النُّورِ HD"),
                names(LiveScreen.filter(all, "قناة النور")));
        // Undiacritised and folded spellings find the dressed Arabic name too.
        assertTrue(LiveScreen.matches("AR | قناة النور HD", "النور"));
        assertTrue(LiveScreen.matches("AR | قناة النور HD", "قناه"));
    }

    @Test public void clearingTheSearchRestoresTheFullListInOrder() {
        List<Catalog.Title> all = providerCatalog();
        assertEquals(names(all), names(LiveScreen.filter(all, "")));
        assertEquals(names(all), names(LiveScreen.filter(all, "   ")));
        assertEquals(names(all), names(LiveScreen.filter(all, null)));
        assertTrue(LiveScreen.matches("AR| MBC 1 HD", ""));
    }

    // ---- search glue: every TV confirm reaches the filter ------------------------------------

    @Test public void everyTvConfirmReachesTheFilter() throws Exception {
        String live = source("LiveTvActivity.java");
        // Editor actions: SEARCH is asked for, DONE/GO are accepted too (#194).
        assertTrue(live.contains("action != EditorInfo.IME_ACTION_SEARCH && action != EditorInfo.IME_ACTION_DONE"));
        assertTrue(live.contains("&& action != EditorInfo.IME_ACTION_GO) return false;"));
        // Raw remote keys handed back to the field confirm the same way.
        assertTrue("OK/ENTER/SEARCH key-down on the field applies the typed words",
                live.contains("input.setOnKeyListener((v, keyCode, ev) -> {"));
        assertTrue(live.contains("keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER"));
        assertTrue(live.contains("keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_SEARCH"));
        // And the dialog's own buttons still apply/clear as before (#193).
        assertTrue(live.contains("setPositiveButton(\"Search\""));
        assertTrue(live.contains("builder.setNeutralButton(\"Clear\""));
    }

    @Test public void theFilterRunsOffTheUiThreadBehindATicket() throws Exception {
        String live = source("LiveTvActivity.java");
        // The words stand (heading, saved place, pane) at once; the cleaning is the worker's.
        assertTrue(live.contains("query = words;"));
        assertTrue(live.contains("col = CHANS;"));
        assertTrue(live.contains("final int seq = ++searchSeq;"));
        assertTrue("the catalog filter runs on the worker, with the sync path only as the pool-gone fallback",
                occurrences(live, "LiveScreen.filter(base, words)") >= 2);
        assertTrue("a stale landing (cleared, re-browsed, re-searched, account-switched #195) is dropped",
                live.contains("if (seq != searchSeq || owner != account || owner != IptvAccount.get(act)) return;"));
        assertTrue("results land selected on the first, in the channel pane",
                live.contains("setChannels(got, 0);"));
        assertTrue("clearing and browsing both invalidate a running filter",
                live.contains("searchSeq++;   // #194: a filter still running for the cleared words must not land"));
        assertTrue(live.contains("searchSeq++;   // #194: browsing to a category drops any search filter still running for the old words"));
    }

    @Test public void okOnAResultStillPreviewsAndEnlarges() throws Exception {
        // The preview contract is pane-independent (#20/#33): it reads the focused
        // channel of whatever list stands — filtered results included.
        String live = source("LiveTvActivity.java");
        assertTrue(live.contains("PreviewRule.sameChannel(previewTitle.iptvScope, previewTitle.id, card.iptvScope, card.id))"));
        assertTrue(live.contains("else startPreview(card);"));
        assertTrue(live.contains("Catalog.Title card = col == CHANS || col == PREVIEW ? focusedChannel() : null;"));
    }

    // ---- favorite: the pin store, its key, the honest label -----------------------------------

    @Test public void theFavoriteKeyIsTheCleanedChannelInItsGroup() {
        // Dressed and bare spellings of one channel in one group share one pin key,
        // so toggling from a search result or the group list hits the same entry.
        assertEquals(ChannelOrder.key("MBC 1", "arabic"), ChannelOrder.key("AR| MBC 1 HD", "arabic"));
        assertEquals(ChannelOrder.key("BBC ONE", "uk"), ChannelOrder.key("UK: BBC ONE", "uk"));
        assertFalse(ChannelOrder.key("AR| MBC 1 HD", "arabic")
                .equals(ChannelOrder.key("AR| MBC 1 HD", "other")));
        Catalog.Title t = channel("AR| MBC 1 HD", "arabic", 42);
        assertEquals("mbc 1|arabic", ChannelOrder.key(t));
    }

    @Test public void aStoredPinReadsBackByThatKey() {
        // The JSON savePins writes, read back: the toggle's persistence shape.
        List<ChannelOrder.Pin> pins = ChannelOrder.pinsFrom("[{\"k\":\"mbc 1|arabic\",\"g\":\"arabic\",\"i\":42}]");
        assertEquals(1, pins.size());
        assertEquals("mbc 1|arabic", pins.get(0).key);
        assertEquals("arabic", pins.get(0).group);
        assertEquals(42, pins.get(0).id);
        assertTrue(ChannelOrder.pinsFrom("[]").isEmpty());
        assertTrue(ChannelOrder.pinsDamaged("[{"));
    }

    @Test public void theFavoriteToggleWritesThroughThePinStore() throws Exception {
        String live = source("LiveTvActivity.java");
        assertTrue("Add pins, Remove unpins, then the personal lists re-read (#194's rows run the same toggle)",
                live.contains("if (pinned) ChannelOrder.unpin(act, active.scope, card);"));
        assertTrue(live.contains("else ChannelOrder.pin(act, active.scope, card);"));
        assertTrue(live.contains("refreshPersonal();"));
        assertTrue("the pin stays behind the list gate, as it always was",
                live.contains("}, \"list\");"));
        // Honest labels in the owner's words; the old pin wording is gone from the menu.
        assertTrue(live.contains("pinned ? \"Remove from favorites\" : \"Add to favorites\""));
        assertFalse(live.contains("Pin to My Channels"));
        assertFalse(live.contains("Unpin from My Channels"));
    }

    // ---- menus: favorite reachable by D-pad, siblings with it ---------------------------------

    @Test public void menuContentsIncludeTheFavoriteActionAndItsSiblings() throws Exception {
        String live = source("LiveTvActivity.java");
        // MENU carries the focused channel's rows (offset codes) above the screen rows.
        assertTrue(live.contains("if (chanCard != null) channelRows(chanCard, chanPinned, names, acts, 10);"));
        assertTrue(live.contains("channelAction(acts.get(i) - 10, chanCard, chanPinned, chanAccount)"));
        assertTrue("a channel focused in either pane qualifies",
                live.contains("final Catalog.Title chanCard = col == CHANS || col == PREVIEW ? focusedChannel() : null;"));
        // The long-OK menu is the same rows at base 0 — one menu, two doors.
        assertTrue(live.contains("channelRows(card, pinned, names, acts, 0);"));
        assertTrue(live.contains("channelActions(card);"));
        // Siblings audited in the same menu and restored with it: Move and the guest
        // watch list (when Guest is off), details last.
        assertTrue(live.contains("names.add(inKids ? \"Remove from guest watch list\" : \"Add to guest watch list\");"));
        assertTrue(live.contains("names.add(\"Channel details\");"));
        assertTrue(live.contains("if (canMoveCurrent() && focusedChannel() == card)"));
        // The screen's own MENU rows stand after the channel rows, #193's included.
        assertTrue(live.contains("names.add(\"Search channels\");"));
        assertTrue(live.contains("else if (acts.get(i) == 3) searchDialog();"));
    }

    @Test public void theHintNamesTheHoldInEveryBrowseState() throws Exception {
        String live = source("LiveTvActivity.java");
        assertTrue(live.contains("\"OK to preview · hold OK for options · MENU for more\""));
        assertTrue(live.contains("PreviewRule.playingHint(previewTitle.title) + \" · hold OK for options\""));
        assertTrue(live.contains("Nothing favorited yet — hold OK on a channel to add it here."));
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
                .contains("versionName '1.3-iptv.143'"));
        assertTrue(found != null && new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8)
                .contains("versionCode 153"));
    }
}
