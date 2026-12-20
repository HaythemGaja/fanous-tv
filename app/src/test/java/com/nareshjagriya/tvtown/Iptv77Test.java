package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 1.3-iptv.77 (#133): the visibility perfecting pass. Pins: a refresh where every
 * component was skipped reads "Nothing refreshed", never "Updated"; the
 * remembered-source swap counts no phantom attempt (it used to announce "Source 1
 * didn't work" for a source that was never tried); the mini-player polls its stall
 * watch like the full player and preview do; both preview relay fallbacks and the
 * full player's buffering-off reload bring their loading scene back instead of
 * holding a frozen frame in silence; a refused pattern removal and a refused source
 * switch/remove say so instead of dismissing silently; and the three Refresh entries
 * share one running flag. Findings are in the CHANGELOG #133 entry.
 */
public class Iptv77Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    private static int count(String haystack, String needle) {
        int n = 0, at = 0;
        while ((at = haystack.indexOf(needle, at)) >= 0) { n++; at += needle.length(); }
        return n;
    }

    // ---- a refresh that attempted nothing must not read "Updated" ------------------

    /** Every component SKIPPED: the row and the overall both say nothing was updated. */
    @Test public void allSkippedRefreshReadsNothingRefreshed() {
        RefreshCore.Report skipped = new RefreshCore.Report()
                .record(RefreshCore.Component.LIVE, RefreshCore.Status.SKIPPED, "hidden")
                .record(RefreshCore.Component.GUIDE, RefreshCore.Status.SKIPPED, "no guide source")
                .record(RefreshCore.Component.DISCOVERY, RefreshCore.Status.SKIPPED, "no history");
        assertEquals("Nothing refreshed", ManualRefresh.shortOutcome(skipped));
        assertEquals(RefreshCore.Report.Overall.NONE_UPDATED, skipped.overall());
        // SKIPPED alongside a real update still reads Updated, as before (#98/#66 tests).
        RefreshCore.Report mixed = new RefreshCore.Report()
                .record(RefreshCore.Component.LIVE, RefreshCore.Status.UPDATED, "")
                .record(RefreshCore.Component.GUIDE, RefreshCore.Status.SKIPPED, "no guide source");
        assertEquals("Updated", ManualRefresh.shortOutcome(mixed));
        assertEquals(RefreshCore.Report.Overall.ALL_UPDATED, mixed.overall());
        assertEquals(RefreshCore.Report.Overall.NONE_UPDATED, new RefreshCore.Report().overall());
    }

    // ---- the remembered-source swap counts no phantom attempt ----------------------

    /** The swap resets the counter before restarting, so the announcement stays source 1. */
    @Test public void rememberedSwapResetsTheAttemptCount() throws Exception {
        String playback = source("IptvPlayback.java");
        assertTrue(playback.contains("attempts = 0;\n                    lastFailure = PlaybackError.unknown();"));
        // The labels the reset feeds: first try announces itself, later tries name the failure.
        assertEquals("Trying source 1…", Failover.tryingLabel(1, -1));
        assertEquals("Source 1 didn't work — trying source 2…", Failover.nextLabel(2, -1));
    }

    // ---- the mini-player's stall watch ---------------------------------------------

    /** BrowsePlayer polls StallWatch and runs the same failMini recovery as an error. */
    @Test public void miniPlayerWatchesStalls() throws Exception {
        String mini = source("BrowsePlayer.java");
        assertTrue(mini.contains("stallWatch.poll(android.os.SystemClock.uptimeMillis(), player.getCurrentPosition(), intent)"));
        assertTrue(mini.contains("failMini(PlaybackError.stalled())"));
        assertTrue(mini.contains("startStallWatch();   // #133"));
        assertTrue(mini.contains("stallHandler.removeCallbacks(stallTick)"));
    }

    // ---- preview and buffering-off reloads bring the loading scene back -------------

    /** Both preview relay fallbacks restart the pane's loading view and its fuse. */
    @Test public void previewFallbacksRestartLoading() throws Exception {
        String live = source("LiveTvActivity.java");
        // Start, watchdog replay, VLC fallback, Exo fallback: the pane spins on every replay.
        assertTrue("previewLoading.start(t) count=" + count(live, "previewLoading.start(t)"),
                count(live, "previewLoading.start(t)") >= 4);
        assertTrue(live.contains("previewLoading.start(previewTitle)"));   // buffering-off reload
        assertTrue(count(live, "previewStall.reset()") >= 3);
    }

    /** Turning buffering off mid-play announces the direct reload, like the failure fallback. */
    @Test public void bufferOffReloadAnnouncesItself() throws Exception {
        String playback = source("IptvPlayback.java");
        // The failure fallback and the buffering-off reload share the one announcement.
        assertTrue(count(playback, "Live buffering stopped — trying this channel direct…") >= 2);
        assertTrue(playback.contains("boolean wasPlaying = streamOk;   // #133"));
    }

    // ---- refused writes say so ------------------------------------------------------

    /** A pattern removal the disk refuses toasts and cancels; removed never runs. */
    @Test public void patternRemovalFailureIsSaid() throws Exception {
        String access = source("Access.java");
        assertTrue(access.contains("if (!removePattern(a)) {"));
        assertTrue(access.contains("\"Could not remove the pattern.\""));
    }

    /** A refused source switch or removal toasts instead of dismissing silently. */
    @Test public void sourceSwitchFailureIsSaid() throws Exception {
        String settings = source("IptvSettings.java");
        assertTrue(settings.contains("\"Could not switch source.\""));
        assertTrue(settings.contains("\"Could not remove the source.\""));
    }

    // ---- one app-wide refresh flag ---------------------------------------------------

    /** All three Refresh entries share SHARED, and each clears it on the worker thread too. */
    @Test public void oneSharedRefreshFlag() throws Exception {
        for (String file : new String[]{"DiscoverActivity.java", "HomeView.java", "LiveTvActivity.java"}) {
            String s = source(file);
            assertTrue(file + " shares the flag", s.contains("RefreshCore.Feedback.SHARED"));
            assertFalse(file + " keeps a private flag", s.contains("new RefreshCore.Feedback()"));
            assertTrue(file + " clears on the worker", s.contains("the shared flag clears here too"));
        }
        RefreshCore.Feedback shared = RefreshCore.Feedback.SHARED;
        try {
            shared.end();
            assertTrue(shared.begin());
            assertFalse(shared.begin());   // a second surface's press stacks nothing
            assertEquals(RefreshCore.REFRESHING_LABEL, shared.label());
        } finally {
            shared.end();
        }
        assertNull(shared.label());
    }

    // ---- version ---------------------------------------------------------------------

    @Test public void versionIsIptv78() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 153"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.143'"));
    }
}
