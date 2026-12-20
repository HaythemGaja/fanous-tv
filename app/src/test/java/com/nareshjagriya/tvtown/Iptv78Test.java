package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 1.3-iptv.78 (#134): the fresh-eyes perfecting pass. Pins: a sub-minute saved
 * resume reads "1 min" in Discover as it does on the title page, never "0 min";
 * an HLS media-sequence tag read after segments renumbers them from the base
 * (the old fix-up computed a running value and changed nothing); a guide or
 * discovery step that throws during ManualRefresh reports its own component's
 * failure instead of vanishing from the report while the row reads "Updated";
 * an air date the month does not have (Feb 30, Apr 31, a non-leap Feb 29)
 * vanishes instead of printing. Findings are in the CHANGELOG #134 entry.
 */
public class Iptv78Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    // ---- a sub-minute resume never reads "0 min" --------------------------------------

    /**
     * Both Discover resume sites floor at 1 minute, matching TitleActivity's
     * episode meta: the Continue Watching shelf admits any position over 0
     * (a checkpoint at 5 s is saved), so the raw division printed "0 min"
     * for exactly those while the title page said "1 min in".
     */
    @Test public void resumeMinutesNeverReadZeroInDiscover() throws Exception {
        String discover = source("DiscoverActivity.java");
        assertTrue(discover.contains("Math.max(1, shown.resumeItem.position / 60000)"));
        assertTrue(discover.contains("Math.max(1,t.resumeItem.position/60000)"));
        // The old unguarded forms are gone from both surfaces.
        assertFalse(discover.contains("\" · \" + shown.resumeItem.position / 60000 +"));
        assertFalse(discover.contains("\"Resume · \"+t.resumeItem.position/60000+"));
        // The reference reading both now match.
        assertTrue(source("TitleActivity.java").contains("Math.max(1, saved.position / 60000)"));
        // The arithmetic itself: 30 s in is minute 1 on every surface, never minute 0.
        assertEquals(1, Math.max(1, 30_000L / 60000));
        assertEquals(1, Math.max(1, 59_999L / 60000));
        assertEquals(2, Math.max(1, 120_000L / 60000));
    }

    // ---- HLS sequences renumber from a late media-sequence tag -------------------------

    /**
     * Segments collected before #EXT-X-MEDIA-SEQUENCE carry absolute numbers:
     * the i-th segment of the playlist is base + i, before and after the tag.
     * (The old fix-up block advanced a local counter and renumbered nothing,
     * Segment being immutable — pre-tag segments kept 0-based numbers.)
     */
    @Test public void hlsSequenceTagAfterSegmentsRenumbers() {
        String base = "http://srv/live/user/pass/7.m3u8";
        String late = "#EXTM3U\n#EXTINF:6,\na.ts\n#EXTINF:6,\nb.ts\n"
                + "#EXT-X-MEDIA-SEQUENCE:500\n#EXTINF:6,\nc.ts\n#EXTINF:6,\nd.ts\n";
        HlsPlaylist.Parsed p = HlsPlaylist.parse(late, base);
        assertEquals(500, p.mediaSequence);
        assertEquals(4, p.segments.size());
        assertEquals(500, p.segments.get(0).sequence);
        assertEquals(501, p.segments.get(1).sequence);
        assertEquals(502, p.segments.get(2).sequence);
        assertEquals(503, p.segments.get(3).sequence);
        assertEquals("http://srv/live/user/pass/a.ts", p.segments.get(0).uri);
        // A zero base read late still numbers every segment once, in order.
        String lateZero = "#EXTM3U\n#EXTINF:6,\na.ts\n#EXT-X-MEDIA-SEQUENCE:0\n#EXTINF:6,\nb.ts\n#EXTINF:6,\nc.ts\n";
        HlsPlaylist.Parsed z = HlsPlaylist.parse(lateZero, base);
        assertEquals(3, z.segments.size());
        assertEquals(0, z.segments.get(0).sequence);
        assertEquals(1, z.segments.get(1).sequence);
        assertEquals(2, z.segments.get(2).sequence);
        // The normal order is unchanged: the tag first, segments from the base.
        String normal = "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:42\n#EXTINF:6,\na.ts\n#EXTINF:6,\nb.ts\n";
        HlsPlaylist.Parsed n = HlsPlaylist.parse(normal, base);
        assertEquals(42, n.segments.get(0).sequence);
        assertEquals(43, n.segments.get(1).sequence);
    }

    // ---- a throwing refresh step reports its own component ----------------------------

    /**
     * Each ManualRefresh step now records into its own component: a guide or
     * discovery throw reads as that component's failure (and the row as
     * "Partially updated"), where one shared catch after the catalog left
     * Guide and Discovery out of the toast entirely while the row still read
     * "Updated". The catalog step keeps its prior empty-report behaviour.
     */
    @Test public void refreshStepFailuresReportTheirComponent() throws Exception {
        String refresh = source("ManualRefresh.java");
        assertTrue(refresh.contains("catch (Exception guideError)"));
        assertTrue(refresh.contains("\"guide unavailable\""));
        assertTrue(refresh.contains("catch (Exception discoveryError)"));
        assertTrue(refresh.contains("\"discovery unavailable\""));
        // The steps after a catalog failure are no longer reached by falling
        // out of one shared try: the catalog catch records, and returns only
        // when no database was obtained (#136: with one in hand it falls
        // through, so markAllStale cannot skip Guide/Discovery in silence).
        assertTrue(refresh.contains("catch (Exception error) {"));
        assertTrue(refresh.contains("if (report.all().isEmpty()) report.record(RefreshCore.Component.LIVE,"));
        assertTrue(refresh.contains("if (db == null) {"));
        // Behaviour the fix feeds: an updated catalog beside a failed guide is
        // a partial refresh on the row and in the toast, never "Updated".
        RefreshCore.Report report = new RefreshCore.Report()
                .record(RefreshCore.Component.LIVE, RefreshCore.Status.UPDATED, "")
                .record(RefreshCore.Component.GUIDE, RefreshCore.Status.FAILED, "guide unavailable");
        assertEquals("Partially updated — Guide not fully updated", ManualRefresh.shortOutcome(report));
        assertEquals(RefreshCore.Report.Overall.PARTIAL, report.overall());
        assertTrue(report.summary().contains("Guide failed (guide unavailable)"));
    }

    // ---- impossible air dates vanish ---------------------------------------------------

    /** A day the month does not have reads as nothing; real month-ends still print. */
    @Test public void impossibleAirDatesVanish() {
        assertEquals("", EpisodeCard.formatAirDate("2008-02-30"));
        assertEquals("", EpisodeCard.formatAirDate("2008-04-31"));
        assertEquals("", EpisodeCard.formatAirDate("2008-06-31"));
        assertEquals("", EpisodeCard.formatAirDate("2008-09-31"));
        assertEquals("", EpisodeCard.formatAirDate("2008-11-31"));
        assertEquals("", EpisodeCard.formatAirDate("2023-02-29"));   // not a leap year
        assertEquals("", EpisodeCard.formatAirDate("1900-02-29"));   // century, not leap
        assertEquals("Feb 29, 2024", EpisodeCard.formatAirDate("2024-02-29"));
        assertEquals("Feb 29, 2000", EpisodeCard.formatAirDate("2000-02-29"));
        assertEquals("Feb 28, 2023", EpisodeCard.formatAirDate("2023-02-28"));
        assertEquals("Apr 30, 2008", EpisodeCard.formatAirDate("2008-04-30"));
        assertEquals("Jan 31, 2008", EpisodeCard.formatAirDate("2008-01-31"));
        assertEquals("Dec 31, 2024", EpisodeCard.formatAirDate("2024-12-31"));
    }

    // ---- version ------------------------------------------------------------------------

    @Test public void versionIsIptv79() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 153"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.143'"));
    }
}
