package com.nareshjagriya.tvtown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 1.3-iptv.55 (#111): perfecting pass 1 — deep audit fixes. (1) Catalog titles could crash
 * the whole shelf read on a null or malformed date: the constructor checked only the first
 * character was a digit before parsing four, so "202x-…" threw NumberFormatException and a
 * NULL year cell threw NullPointerException. The year now parses only when four digits are
 * proven, and a null date stores empty — unknown (0) everywhere, as every caller handles.
 * (2) Dead setting code: the "look" value/change cases had no row anywhere (value pinned to
 * a constant, change a no-op) and the Continue empty state's permission branch was a
 * constant-true flag with an unreachable second wording; both are gone, behavior unchanged.
 * (3) Settings sheets: Left/Right on an empty page indexed rows.get(sel) unguarded; the key
 * path now consumes the press instead. Pure rules and source pins only; no screen, no network.
 */
public class Iptv55Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app"}) {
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

    // ---- (1) Catalog year parse -------------------------------------------------------------

    @Test public void yearOfParsesProvenFourDigitYears() {
        assertEquals(2026, Catalog.Title.yearOf("2026-01-15"));
        assertEquals(2026, Catalog.Title.yearOf("2026"));
        assertEquals(1999, Catalog.Title.yearOf("1999-12-31"));
        assertEquals(0, Catalog.Title.yearOf("0000-01-01"));
    }

    @Test public void yearOfFailsOpenOnNullShortAndJunkDates() {
        assertEquals(0, Catalog.Title.yearOf(null));
        assertEquals(0, Catalog.Title.yearOf(""));
        assertEquals(0, Catalog.Title.yearOf("202"));
        assertEquals(0, Catalog.Title.yearOf("2"));
        // First character a digit, the rest not: the old check parsed these and threw.
        assertEquals(0, Catalog.Title.yearOf("202x-01-01"));
        assertEquals(0, Catalog.Title.yearOf("20ab"));
        assertEquals(0, Catalog.Title.yearOf("2O26-01-01"));
        assertEquals(0, Catalog.Title.yearOf("abcd-01-01"));
        assertEquals(0, Catalog.Title.yearOf(" 2026-01-01"));
    }

    @Test public void titleConstructorNeverThrowsOnBadDates() {
        Catalog.Title junk = new Catalog.Title(1, "movie", "X", "", "202x-01-01", 0);
        assertEquals(0, junk.year);
        assertEquals("202x-01-01", junk.date);

        Catalog.Title missing = new Catalog.Title(2, "movie", "Y", "", null, 0);
        assertEquals(0, missing.year);
        assertEquals("", missing.date);   // stored empty, never null: draw code reads it bare
    }

    @Test public void titleConstructorKeepsGoodYears() {
        assertEquals(2024, new Catalog.Title(3, "tv", "Z", "", "2024-05-06", 7.5).year);
        assertEquals(0, new Catalog.Title(4, "tv", "Z", "", "", 0).year);
    }

    // ---- (2) dead setting code removed ------------------------------------------------------

    @Test public void deadLookSettingCasesAreGone() throws Exception {
        String home = source("HomeView.java");
        assertFalse(home.contains("case \"look\":"));
        assertFalse(home.contains("\"Neon glass\""));
    }

    @Test public void deadContinuePermissionBranchIsGone() throws Exception {
        String home = source("HomeView.java");
        assertFalse(home.contains("boolean allowed = true"));
        assertFalse(home.contains("Press OK to allow it from your apps"));
        assertTrue(home.contains("Nothing half-watched"));
        assertTrue(home.contains("Start a movie or episode on IPTV"));
    }

    // ---- (3) empty settings page cannot index past its rows ---------------------------------

    @Test public void sheetKeyGuardsEmptyPagesAtBothRowReads() throws Exception {
        String sheet = source("GlassSheet.java");
        assertEquals(2, count(sheet, "sel < 0 || sel >= rows.size()"));
    }

    // ---- (3b) a picker selection past the list end lands on the last row --------------------

    @Test public void pickerSelectionClampsIntoTheList() throws Exception {
        String panel = source("VodPanel.java");
        assertTrue(panel.contains("selected >= 0 && selected < entries.length ? selected : 0"));   // #112: no-current-row lands on row 0
        // The armed end-of-episode index sits past the live sleep list's end (#111 mechanism):
        SleepTimer timer = new SleepTimer(() -> 0L);
        timer.setEndOfEpisode();
        assertEquals(6, timer.pickerIndex());
        assertEquals(6, SleepTimer.pickerLabels(false).length);   // live rows 0..5: index 6 is past the end
        assertEquals(7, SleepTimer.pickerLabels(true).length);    // the VOD list carries the row
    }

    // ---- version ------------------------------------------------------------------------------

    @Test public void versionIs55() throws Exception {
        String gradle = "";
        for (String p : new String[]{"app/build.gradle", "build.gradle", "../app/build.gradle"}) {
            File f = new File(p);
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle.contains("versionCode 153"));
        assertTrue(gradle.contains("versionName '1.3-iptv.143'"));
    }
}
