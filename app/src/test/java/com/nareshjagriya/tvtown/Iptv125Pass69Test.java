package com.nareshjagriya.tvtown;

import android.view.KeyEvent;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * 1.3-iptv.125 (#181): perfecting pass 69 — fresh eyes over the whole app.
 *
 * <p>Item 1 completes #180: the Channels List was the last channel-changing
 * surface that did not drop a typed channel number. {@code zapStep} and
 * {@code recallLast} cancel the entry first since #180, but
 * {@code showChannelsList} did not — a number typed and then superseded by a
 * list pick (a touch tap on the pill reaches it; the remote's OK confirms the
 * number instead, pinned below) still tuned seconds later over the pick, and
 * a pending number tune ({@code allPending}) survived the pick the same way.
 * Opening the list now cancels first, exactly as the zap keys do; the pick
 * itself still zaps through the common gated boundary.
 *
 * <p>Item 2: {@code ChannelOrder.watchStats} folds newest-first history by
 * channel identity. Recency deliberately keeps the newest row
 * ({@code putIfAbsent}); the watch count overwrote, so for one identity
 * listed twice the OLDEST row's count won — Most watched ranked the channel
 * by whichever duplicate listing was watched less recently. Counts now sum
 * across the identity's listings, as the doc's "how often, keyed by channel
 * identity" says; a record from before watch counts existed still counts
 * once per listing.
 */
public class Iptv125Pass69Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        return null;
    }

    private static String method(String src, String signature, String nextMethod) {
        int at = src.indexOf(signature);
        assertTrue("missing " + signature, at >= 0);
        int end = src.indexOf(nextMethod, at + signature.length());
        return src.substring(at, end < 0 ? src.length() : end);
    }

    @Test public void showChannelsListCancelsNumberEntryFirst() throws Exception {
        String player = source("IptvPlayback.java");
        assertTrue(player != null);
        String body = method(player, "private void showChannelsList()", "// ---- number keys");
        int cancel = body.indexOf("cancelNumber();");
        int load = body.indexOf("loadZapGroup(");
        assertTrue("showChannelsList must drop a typed number (red before #181)", cancel >= 0);
        assertTrue("the entry is dropped before the list loads", cancel < load);
    }

    @Test public void channelsListPickStillZapsThroughTheCommonBoundary() throws Exception {
        // Settled beside Item 1, green before and after: the pick still goes
        // through zapTo (the common gated boundary, R1) in both chooser shapes.
        String player = source("IptvPlayback.java");
        assertTrue(player != null);
        String body = method(player, "private void showChannelsList()", "// ---- number keys");
        assertTrue(body.contains("zapTo(zapGroup.get(i))"));
    }

    @Test public void menuAndInfoWhileEnteringKeepTheirSettledJobs() {
        // Reachability restated beside Item 1, green before and after: while a
        // number is typed, Menu still minimizes (onStop cancels the entry, so
        // no number outlives it) and Info still raises the transport; OK/X
        // confirm the number (#180 matrix), which is what keeps the remote
        // from clicking the Channels pill mid-entry.
        assertEquals(LiveRemote.Action.MINIMIZE,
                LiveRemote.action(KeyEvent.KEYCODE_MENU, 0, false, KeyEvent.KEYCODE_UNKNOWN, true));
        assertEquals(LiveRemote.Action.SHOW,
                LiveRemote.action(KeyEvent.KEYCODE_INFO, 0, false, KeyEvent.KEYCODE_UNKNOWN, true));
    }

    private static IptvProgress liveRow(String name, String group, long updated, int watches) {
        IptvProgress p = new IptvProgress("scope", Iptv.LIVE, 1, 0, name, "ts", "");
        p.category = group;
        p.updated = updated;
        p.watches = watches;
        return p;
    }

    @Test public void watchCountsSumAcrossDuplicateListingsOfOneChannel() {
        // Newest first, as recentLive reads them: the same channel (same
        // cleaned name and group) listed twice under two stream ids. Before
        // the fix the count overwrote, so the older listing's 50 won (#181).
        List<IptvProgress> rows = Arrays.asList(
                liveRow("MBC", "arabic", 200, 1),
                liveRow("MBC", "arabic", 100, 50));
        Map<String, Long> recent = new HashMap<>();
        Map<String, Integer> counts = new HashMap<>();
        ChannelOrder.foldWatchStats(rows, recent, counts);
        String key = ChannelOrder.key("MBC", "arabic");
        assertEquals(51, (int) counts.get(key));
    }

    @Test public void watchRecencyKeepsTheNewestRowAndLegacyRowsCountOnce() {
        // Green before and after beside Item 2: recency is the newest row's
        // instant (unchanged), and a record written before watch counts
        // existed (watches 0) still counts once.
        List<IptvProgress> rows = Arrays.asList(
                liveRow("MBC", "arabic", 200, 1),
                liveRow("MBC", "arabic", 100, 50),
                liveRow("Other", "arabic", 300, 0));
        Map<String, Long> recent = new HashMap<>();
        Map<String, Integer> counts = new HashMap<>();
        ChannelOrder.foldWatchStats(rows, recent, counts);
        assertEquals(200L, (long) recent.get(ChannelOrder.key("MBC", "arabic")));
        assertEquals(1, (int) counts.get(ChannelOrder.key("Other", "arabic")));
        assertEquals(300L, (long) recent.get(ChannelOrder.key("Other", "arabic")));
    }

    @Test public void watchStatsFoldsThroughThePureHelper() throws Exception {
        // The Context-reading half stays a reader; the fold it delegates to is
        // the tested code above.
        String order = source("ChannelOrder.java");
        assertTrue(order != null);
        String body = method(order, "static void watchStats(", "static List<CatRef> mergeCategories");
        assertTrue(body.contains("foldWatchStats("));
    }
}
