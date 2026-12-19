package com.nareshjagriya.tvtown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * 1.3-iptv.113 (#169): perfecting pass 57 — fresh eyes over the whole app.
 * One defect family proved in {@code PlaylistFeed.time} (the XMLTV guide
 * timestamp reader) with the new pins failing on the .112 code first: it
 * parsed with a default-resolver {@code DateTimeFormatter}, whose SMART
 * resolution clips a day past the month's end to the month's last day
 * instead of refusing the date — 2024-02-30 read as Feb 29, a non-leap
 * 2023-02-29 as Feb 28, Nov 31 and Apr 31 as their month ends, in the
 * 14-digit and 12-digit forms alike — so a programme stamped with an
 * impossible day landed on an invented neighbouring day (and passed
 * {@code guide()}'s {@code start > 0} gate) where every twin reader
 * refuses: {@code Services.dateMs} (a [0-9] regex over LocalDate),
 * {@code EpisodeCard.formatAirDate} (#134/#166), {@code
 * Catalog.Title.yearOf} (#167) and {@code HomeView.dayMs} (#168). The
 * formatter is now STRICT, so an impossible day reads 0 (unknown,
 * programme skipped) exactly as the twins read it; a plain valid
 * timestamp keeps its instant unchanged, zones included. Findings in
 * CHANGELOG #169.
 */
public class Iptv113Pass57Test {

    @Test public void impossibleGuideDaysReadAsUnknown() {
        assertEquals(0, PlaylistFeed.time("20240230120000 +0000"));   // Feb 30 clipped to Feb 29 on .112
        assertEquals(0, PlaylistFeed.time("20230229120000 +0000"));   // a non-leap Feb 29 clipped to Feb 28 on .112
        assertEquals(0, PlaylistFeed.time("20241131120000 +0000"));   // Nov 31 clipped to Nov 30 on .112
        assertEquals(0, PlaylistFeed.time("20240431120000 +0000"));   // Apr 31 clipped to Apr 30 on .112
        assertEquals(0, PlaylistFeed.time("202402301200 +0000"));     // the 12-digit form clipped the same way on .112
    }

    @Test public void validGuideTimesStillRead() {
        assertEquals(1709208000000L, PlaylistFeed.time("20240229120000 +0000"));   // 2024-02-29T12:00Z, a real leap day
        assertEquals(1709208000000L, PlaylistFeed.time("202402291200 +0000"));     // the 12-digit form, unchanged
        assertEquals(1796227200000L, PlaylistFeed.time("20261202160000 +0000"));   // 2026-12-02T16:00Z
        // Zones still apply: 19:00 at +0200 is 17:00 UTC.
        assertEquals(PlaylistFeed.time("20261202170000 +0000"), PlaylistFeed.time("20261202190000 +0200"));
        assertEquals(PlaylistFeed.time("20261202170000 +0000"), PlaylistFeed.time("20261202170000"));
    }

    @Test public void refusedGuideShapesStillRefuse() {
        assertEquals(0, PlaylistFeed.time("20241301120000 +0000"));   // month 13, refused before and after
        assertEquals(0, PlaylistFeed.time("20240101250000 +0000"));   // hour 25
        assertEquals(0, PlaylistFeed.time("٢٠٢٦١٢٠٢١٦٠٠٠٠ +0000"));   // Arabic-Indic digits: refused, as every twin refuses them
        assertEquals(0, PlaylistFeed.time(null));
        assertEquals(0, PlaylistFeed.time(""));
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
        assertTrue(gradle != null && gradle.contains("versionCode 152"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.142'"));
    }
}
