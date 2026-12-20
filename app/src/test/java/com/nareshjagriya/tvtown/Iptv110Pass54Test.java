package com.nareshjagriya.tvtown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * 1.3-iptv.110 (#166): perfecting pass 54 — fresh eyes over the whole app.
 * One defect family proved in {@code EpisodeCard.formatAirDate} with the new
 * pins failing on the .109 code first: the date fields were parsed with
 * {@code Integer.parseInt} and no digit guard, so a signed field read as a
 * plain ISO date ("2024-+1-01" formatted as Jan 1, 2024; "-001-01-01" as
 * Jan 1, -1) where every twin reader refuses it — {@code Services.dateMs}
 * (digit regex), {@code Catalog.yearOf} (digit loop), and the year reads in
 * {@code Tmdb.parse}, {@code ShelfSnapshot.chartMetadata} and the Iptv sync
 * (digit regexes). The eight digit slots are now checked before parsing;
 * the suffix tolerance and the month-length/leap rules stand as pinned.
 * Also pinned, as the settled reading this pass probed and left: a malformed
 * negative HLS byte-range OFFSET reads as the running continuation (or 0 in
 * a new document), the offset twin of the #165 negative-length pin — the
 * relay's {@code rangeFits} still guards every slice. Findings in
 * CHANGELOG #166.
 */
public class Iptv110Pass54Test {

    @Test public void signedDateFieldsReadAsNothing() {
        // Integer.parseInt takes a sign: without a digit guard each of these
        // formatted as a date on .109.
        assertEquals("", EpisodeCard.formatAirDate("2024-+1-01"));
        assertEquals("", EpisodeCard.formatAirDate("2024-01-+1"));
        assertEquals("", EpisodeCard.formatAirDate("-001-01-01"));
        assertEquals("", EpisodeCard.formatAirDate("+202-01-01"));
    }

    @Test public void plainIsoDatesStillFormat() {
        assertEquals("Jan 20, 2008", EpisodeCard.formatAirDate("2008-01-20"));
        assertEquals("Feb 29, 2024", EpisodeCard.formatAirDate("2024-02-29"));   // leap year
        assertEquals("", EpisodeCard.formatAirDate("2023-02-29"));               // #134: no such day
        // Settled tolerance, probed this pass and left: only the first ten
        // characters are read, so a time suffix after a plain date formats
        // the date (the writers store plain dates; dateMs is stricter and
        // reads the same string as no date at all — display tolerates).
        assertEquals("Jan 20, 2024", EpisodeCard.formatAirDate("2024-01-20T00:00:00"));
    }

    @Test public void negativeByteRangeOffsetReadsAsContinuation() {
        String text = "#EXTM3U\n#EXT-X-BYTERANGE:100@0\nseg.ts\n"
                + "#EXT-X-BYTERANGE:50@-5\nseg.ts\n#EXT-X-BYTERANGE:10@-1\nother.ts\n";
        HlsPlaylist.Parsed p = HlsPlaylist.parse(text, "http://srv/live/x.m3u8");
        assertEquals(3, p.segments.size());
        assertEquals(100, p.segments.get(0).byteLength);
        assertEquals(0, p.segments.get(0).byteOffset);
        // A negative offset is no well-formed offset: the range continues
        // where the last range in this document ended (100), exactly as a
        // range written with no offset at all reads.
        assertEquals(50, p.segments.get(1).byteLength);
        assertEquals(100, p.segments.get(1).byteOffset);
        // In a new document there is no continuation: the range starts at 0.
        assertEquals(10, p.segments.get(2).byteLength);
        assertEquals(0, p.segments.get(2).byteOffset);
        String first = "#EXTM3U\n#EXT-X-BYTERANGE:50@-5\nseg.ts\n";
        HlsPlaylist.Parsed q = HlsPlaylist.parse(first, "http://srv/live/x.m3u8");
        assertEquals(1, q.segments.size());
        assertEquals(50, q.segments.get(0).byteLength);
        assertEquals(0, q.segments.get(0).byteOffset);
    }

    private static String readGradle() throws Exception {
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        return null;
    }

    @Test public void versionIsIptv140() throws Exception {
        String gradle = readGradle();
        assertTrue(gradle != null && gradle.contains("versionCode 154"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.144'"));
    }
}
