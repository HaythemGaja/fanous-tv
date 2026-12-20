package com.nareshjagriya.tvtown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * 1.3-iptv.111 (#167): perfecting pass 55 — fresh eyes over the whole app.
 * One defect family proved in {@code Catalog.Title.yearOf} with the new
 * pins failing on the .110 code first: the four-slot digit loop used
 * {@code Character.isDigit}, which admits every Unicode decimal digit, and
 * {@code Integer.parseInt} then valued them — so a date opening with
 * Arabic-Indic, fullwidth or Devanagari digits read as that year
 * (2026) where every twin reader refuses it: {@code Services.dateMs}
 * and the year reads in {@code Tmdb.parse}, {@code ShelfSnapshot.
 * chartMetadata} and the Iptv sync (ASCII [0-9] regexes), and
 * {@code EpisodeCard.formatAirDate} since #166 (ASCII loop). The four
 * slots are now checked ASCII-digit before parsing, as the #166 loop
 * does; plain ASCII years read exactly as before. Findings in
 * CHANGELOG #167.
 */
public class Iptv111Pass55Test {

    @Test public void nonAsciiDigitYearsReadAsNothing() {
        // Character.isDigit admits every decimal-digit script and parseInt
        // values them all: without an ASCII guard each of these read as
        // 2026 on .110, where dateMs and the regex year readers read 0.
        assertEquals(0, Catalog.Title.yearOf("٢٠٢٦-01-01"));   // Arabic-Indic digits
        assertEquals(0, Catalog.Title.yearOf("２０２６-01-01"));   // fullwidth digits
        assertEquals(0, Catalog.Title.yearOf("२०२६-01-01"));   // Devanagari digits
        assertEquals(0, Catalog.Title.yearOf("202٦-01-01"));   // one slot non-ASCII
    }

    @Test public void plainAsciiYearsStillParse() {
        assertEquals(2026, Catalog.Title.yearOf("2026-01-15"));
        assertEquals(2026, Catalog.Title.yearOf("2026"));
        assertEquals(1999, Catalog.Title.yearOf("1999-12-31"));
        assertEquals(0, Catalog.Title.yearOf("0000-01-01"));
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
        assertTrue(gradle != null && gradle.contains("versionCode 156"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.146'"));
    }
}
