package com.nareshjagriya.tvtown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * 1.3-iptv.56 (#112): perfecting pass 2 — performance, threading, error paths.
 * (1) Home's Continue-card title lookup ran a catalog query on the calling thread from the
 * draw paths (shelfPoster/shelved): the first card of a cold start could open the database
 * mid-frame. It now queues once per card on the work pool and redraws on arrival; until it
 * lands the card draws from its stored fields, exactly as with no resolved title.
 * (2) Live TV queued a full History rebuild (parse the watched store + one catalog lookup
 * per record) on its single work thread after every preview stop, stacking behind group
 * loads. One rebuild is in flight at a time now; later asks move the ticket and the
 * landing load re-runs once for the newest ask.
 * (3) A NULL programme title cell stored a null title, which GuideActivity's schedule
 * compare dereferenced bare: one bad row replaced the whole guide with "unavailable".
 * The title now normalizes to empty in the constructor, like the image beside it.
 * (4) Dead code: the fresh-card bake carried an always-null app badge (local pinned to
 * null, branch never taken, allocating a Paint and RectF per bake inside it).
 * (5) Pass-1 found-not-fixed edges with free guards: a sub-0.05 rating labelled "★ 0.0"
 * (now no label), a shelf limit of 0 returning one entry (now none), and the live sleep
 * picker's focus landing on the last row unticked when end-of-episode was armed (now the
 * first row, with the other no-current-row calls; the tick was already honest).
 * (6) Defensive: both player source starters index the chain bare after a bounds-checked
 * guard on an earlier line; both now refuse an out-of-range index at entry.
 * (7) The kids fresh-rebuild resolved the kids watch list twice per rebuild; once now.
 * Pure rules and source pins only; no screen, no network.
 */
public class Iptv56Test {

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

    // ---- (1) Continue-card resolution never touches the catalog on the draw thread -----------

    @Test public void contTitleResolvesOnTheWorkPoolNotTheCallingThread() throws Exception {
        String home = source("HomeView.java");
        assertTrue(home.contains("volatile Catalog.Title titleRef"));
        assertTrue(home.contains("work.execute(() -> {"));
        assertTrue(home.contains("try { ct.titleRef = Iptv.get(ctx).cachedTitle(kind, id); }"));
        assertTrue(home.contains("post(() -> { if (ct.titleRef != null) imageArrived(); });"));
        // The old shape queried the catalog inline on whichever thread drew the card.
        assertFalse(home.contains("ct.titleRef = Iptv.get(getContext()).cachedTitle"));
        // Single-flight per card is kept: resolvedTried is set before the queue, on the caller.
        assertTrue(home.contains("if (held != null || ct.resolvedTried) return held;"));
    }

    @Test public void deadAppBadgeBranchIsGone() throws Exception {
        String home = source("HomeView.java");
        assertFalse(home.contains("Bitmap badge = null"));
        assertFalse(home.contains("App badge, top right"));
    }

    @Test public void kidsWatchListResolvesOncePerRebuild() throws Exception {
        String home = source("HomeView.java");
        // One in the saved-preview path, one in the rebuild: never an isEmpty()+value pair.
        assertEquals(2, count(home, "db.kidsWatchList()"));
        assertTrue(home.contains("#112: resolved once, not twice"));
    }

    // ---- (2) History rebuilds are single-flight ----------------------------------------------

    @Test public void historyRebuildsCoalesceToOneInFlight() throws Exception {
        String live = source("LiveTvActivity.java");
        assertTrue(live.contains("private boolean histLoading;"));
        assertTrue(live.contains("if (histLoading) return;"));
        assertEquals(2, count(live, "histLoading = false;"));
        assertTrue(live.contains("if (ticket != histTicket) { refreshHistoryList(); return; }"));
        assertTrue(live.contains("if (got == null || account != owner || account != IptvAccount.get(act)) return;"));
    }

    // ---- (3) a NULL programme title reads as empty --------------------------------------------

    @Test public void programmeTitleNeverNull() {
        GuideData.Program p = new GuideData.Program(1000, 2000, null, null, null);
        assertEquals("", p.title);
        assertFalse(p.label().contains("null"));
        p.sport("channel");   // must not throw on the normalized fields
        GuideData.Program q = new GuideData.Program(1000, 2000, "News", null, "General");
        assertEquals("News", q.title);
    }

    // ---- (5) pass-1 edges with free guards ------------------------------------------------------

    @Test public void subTenthRatingHasNoLabel() {
        assertNull(MediaRating.label(0));
        assertNull(MediaRating.label(0.04));    // used to print "★ 0.0"
        assertNull(MediaRating.label(0.049));
        assertNull(MediaRating.label(-2));
        assertNull(MediaRating.label(Double.NaN));
        assertNull(MediaRating.label(10.5));    // invalid scores stay unlabelled, as before
        assertEquals("★ 0.1", MediaRating.label(0.05));
        assertEquals("★ 7.5", MediaRating.label(7.5));
        assertEquals("★ 10.0", MediaRating.label(9.96));
    }

    @Test public void zeroLimitShelfAsksForNothing() {
        Library.Entry e = new Library.Entry();
        e.type = Iptv.MOVIE;
        e.status = Library.WANT;
        List<Library.Entry> all = Arrays.asList(e);
        assertTrue(PersonalShelves.wantOfKind(all, Iptv.MOVIE, 0).isEmpty());   // used to return the one entry
        assertTrue(PersonalShelves.wantOfKind(all, Iptv.MOVIE, -3).isEmpty());
        assertEquals(1, PersonalShelves.wantOfKind(all, Iptv.MOVIE, 1).size());
        assertTrue(PersonalShelves.wantOfKind(null, Iptv.MOVIE, 0).isEmpty());
    }

    @Test public void sleepPickerWithoutItsRowLandsOnTheFirstRow() throws Exception {
        String panel = source("VodPanel.java");
        assertTrue(panel.contains("selected >= 0 && selected < entries.length ? selected : 0"));
        // The mechanism is unchanged: end-of-episode armed indexes row 6, the live list has 6 rows.
        SleepTimer timer = new SleepTimer(() -> 0L);
        timer.setEndOfEpisode();
        assertEquals(6, timer.pickerIndex());
        assertEquals(6, SleepTimer.pickerLabels(false).length);
    }

    // ---- (6) source starters refuse an out-of-range index at entry -------------------------------

    @Test public void sourceStartersGuardTheChainIndex() throws Exception {
        String player = source("IptvPlayback.java");
        assertEquals(2, count(player, "if (index < 0 || index >= sources.size()) return;"));
    }

    // ---- version ------------------------------------------------------------------------------

    @Test public void versionIs56() throws Exception {
        String gradle = "";
        for (String p : new String[]{"app/build.gradle", "build.gradle", "../app/build.gradle"}) {
            File f = new File(p);
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle.contains("versionCode 151"));
        assertTrue(gradle.contains("versionName '1.3-iptv.141'"));
    }
}
