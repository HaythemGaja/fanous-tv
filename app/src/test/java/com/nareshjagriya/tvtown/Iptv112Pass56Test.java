package com.nareshjagriya.tvtown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * 1.3-iptv.112 (#168): perfecting pass 56 — fresh eyes over the whole app.
 * One defect family proved in {@code HomeView.dayMs} (new, shared by
 * {@code daysOld} and {@code age}) with the new pins failing on the .111
 * code first: both age displays parsed their date with a lenient
 * {@code SimpleDateFormat}, so an impossible calendar date rolled to a
 * neighbour (2024-02-30 read as Mar 1, month 13 as next January, day 00
 * as the previous month's end) and non-ASCII decimal digits were valued
 * (Arabic-Indic ٢٠٢٤ read as 2024 even under Locale.US) — where every
 * twin reader refuses both shapes: {@code Services.dateMs} (a [0-9]
 * regex over LocalDate) and {@code EpisodeCard.formatAirDate} (#134's
 * month-length rules, #166's ASCII slot loop), and {@code
 * Catalog.Title.yearOf} since #167. dayMs now reads only the first ten
 * characters through an ASCII-digit/dash guard and a strict parser, so
 * a refusal reads as unknown (-1: no "new this week" age, the "this
 * week" chip) exactly as the twins read it; a plain valid date keeps
 * its local-midnight instant and displayed age unchanged, and a
 * datetime suffix ages by its date part, as before. Findings in
 * CHANGELOG #168.
 */
public class Iptv112Pass56Test {

    private static int daysOld(String date) {
        return HomeView.daysOld(new Catalog.Title(0, "movie", "X", "", date, 0));
    }

    @Test public void impossibleDatesReadAsUnknown() {
        assertEquals(-1, daysOld("2024-02-30"));
        assertEquals(-1, daysOld("2023-02-29"));   // a non-leap Feb 29 rolled to Mar 1 on .111
        assertEquals(-1, daysOld("2024-13-01"));   // month 13 rolled a year on .111
        assertEquals(-1, daysOld("2024-00-10"));
        assertEquals(-1, daysOld("2024-01-00"));   // day 00 rolled a month back on .111
        assertEquals(-1, daysOld("2024-01-32"));
        assertEquals(-1, HomeView.dayMs("2024-04-31"));   // April has 30 days (#134's rule)
    }

    @Test public void nonAsciiDigitDatesReadAsUnknown() {
        // SimpleDateFormat values Unicode decimal digits even in Locale.US;
        // the twin readers ([0-9] regexes, ASCII slot loops) refuse them.
        assertEquals(-1, daysOld("٢٠٢٤-01-01"));   // Arabic-Indic digits
        assertEquals(-1, daysOld("２０２４-０１-０１"));   // fullwidth digits
        assertEquals(-1, daysOld("2024-+1-01"));   // signed field
        assertEquals(-1, HomeView.dayMs("2024-01-0١"));   // one slot non-ASCII
    }

    @Test public void validDatesStillAge() {
        assertEquals(0, daysOld(LocalDate.now().toString()));
        assertEquals(30, daysOld(LocalDate.now().minusDays(30).toString()));
        // The settled suffix tolerance (#166): only the first ten characters
        // are read, so a datetime ages by its date part, as on .111.
        assertEquals(0, daysOld(LocalDate.now() + "T00:00:00"));
        assertEquals(HomeView.dayMs("2024-01-01"), HomeView.dayMs("2024-01-011"));
        assertEquals(-1, daysOld("2024"));   // year only: no day count, as before
        assertEquals(-1, daysOld(""));
        assertEquals(-1, HomeView.dayMs(null));
        assertEquals(-1, HomeView.dayMs("2024-1-1"));   // unpadded: no twin reader takes it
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
        assertTrue(gradle != null && gradle.contains("versionCode 151"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.141'"));
    }
}
