package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * 1.3-iptv.99 (#155): perfecting pass 44 — fresh eyes over the whole app.
 * Pins: the backup record gate's trigger skips comments the way the TV's
 * JSON reader skips them before a value; the search-recents reader and the
 * remembered-picture-fix reader stop scanning at their bounds instead of
 * splitting the stored string whole; Services' name cleaning skips its two
 * suffix regexes past the length real names stay under; the hero cast line
 * and initials stop at their bounds; the guide time reader takes its two
 * tokens without splitting the attribute whole.
 * Findings in CHANGELOG #155.
 */
public class Iptv99Test {

    private static String nested(int depth) {
        StringBuilder b = new StringBuilder(depth * 2);
        for (int i = 0; i < depth; i++) b.append('[');
        for (int i = 0; i < depth; i++) b.append(']');
        return b.toString();
    }

    // ---- the record gate triggers after comments, as the reader skips them ---------------------------

    @Test public void recordGateSkipsCommentsLikeTheParser() {
        // The TV fork's reader skips whitespace and /* */, // and # comments before the
        // value it dispatches on, so a comment prefix must not exempt a record from the
        // depth bound: the brackets after it are the value's nesting.
        assertFalse(Backup.recordJsonOk("/*x*/" + nested(500)));
        assertFalse(Backup.recordJsonOk("//x\n" + nested(500)));
        assertFalse(Backup.recordJsonOk("#x\n" + nested(500)));
        assertFalse(Backup.recordJsonOk(" \t /*x*/ " + nested(500)));
        assertFalse(Backup.recordJsonOk("/*x*/ {\"a\":" + nested(500) + "}"));
        // Shallow after a comment, an unterminated comment (the parser dies there,
        // before any value), and plain strings are untouched.
        assertTrue(Backup.recordJsonOk("/*x*/" + nested(50)));
        assertTrue(Backup.recordJsonOk("/* unterminated " + nested(500)));
        assertTrue(Backup.recordJsonOk("//cdn.example/x"));
        assertTrue(Backup.recordJsonOk("a plain title [[["));
        assertTrue(Backup.recordJsonOk(null));
    }

    // ---- the search recents scan stops at its bound ---------------------------------------------------

    @Test public void recentsScanStopsAtTheBound() throws Exception {
        assertEquals(Arrays.asList("a", "b"), TvKeyboard.recentLines("a\n\nb\n", 6, null));
        assertEquals(Arrays.asList("y"), TvKeyboard.recentLines("x\nX\ny\n", 6, "x"));
        assertEquals(Arrays.asList("1", "2", "3", "4", "5", "6"), TvKeyboard.recentLines("1\n2\n3\n4\n5\n6\n7", 6, null));
        assertEquals(Arrays.asList("b", "c", "d", "e", "f"), TvKeyboard.recentLines("a\nb\nc\nd\ne\nf\ng", 5, "a"));
        // A restored string of half a million lines reads its bound, not the whole.
        assertEquals(6, TvKeyboard.recentLines("w\n".repeat(500_000), 6, null).size());
        assertFalse("the recents readers must not split the stored string whole",
                readSource("TvKeyboard.java").contains(".split(\"\\n\")"));
    }

    // ---- the remembered picture fix scans its two separators in place ----------------------------------

    @Test public void fixedArtScanReadsThreePieces() throws Exception {
        assertEquals(Arrays.asList("bg", "ov", "po"), Arrays.asList(HomeView.parseFixedArt("bgovpo")));
        assertEquals(Arrays.asList(null, "ov", null), Arrays.asList(HomeView.parseFixedArt("ov")));
        assertNull(HomeView.parseFixedArt("ab"));
        assertNull(HomeView.parseFixedArt("abcd"));
        assertNull(HomeView.parseFixedArt(""));
        assertNull(HomeView.parseFixedArt("abc"));
        // Half a million separators read as the wrong piece count, not as half a million pieces.
        assertNull(HomeView.parseFixedArt("".repeat(500_000)));
        String src = readSource("HomeView.java");
        int at = src.indexOf("static String[] parseFixedArt(String v)");
        assertTrue(at >= 0);
        String body = src.substring(at, src.indexOf("private String fixingTitle", at));
        assertFalse("the fix reader must not split the stored string whole", body.contains(".split("));
    }

    // ---- Services name cleaning skips its suffix regexes past real-name length -------------------------

    @Test(timeout = 8_000) public void servicesNameSkipsRegexPastTheLimit() {
        // Unaided, the two $-anchored patterns retry at every position of a long
        // separator run (12,000 spaces took ~15 s on this host; longer, minutes).
        Services.Name big = new Services.Name("Title" + " ".repeat(12_000) + "XYZ", 0);
        assertTrue(big.text.startsWith("Title"));
        assertEquals(0, big.year);
        // Ordinary names clean exactly as before.
        Services.Name plain = new Services.Name("Some Movie 2024 1080p WEB-DL", 0);
        assertEquals("Some Movie", plain.text);
        assertEquals(2024, plain.year);
    }

    // ---- the hero cast line and initials stop at their bounds --------------------------------------------

    @Test public void heroCastScanStopsAtTheBound() throws Exception {
        assertEquals("One, Two, Three, Four, Five, Six",
                HeroText.castLine(null, "One,Two,Three,Four,Five,Six,Seven", 6));
        assertEquals("a, b, c, d, e", HeroText.castLine(null, "a,a,A,b,,c|d;e", 6));
        assertEquals("n", HeroText.castLine(null, "n,".repeat(200_000), 6));
        assertEquals("AL", HeroText.initials("ada lovelace"));
        assertEquals("AL", HeroText.initials("  ada   lovelace byron"));
        assertEquals("X", HeroText.initials("x"));
        assertEquals("", HeroText.initials(""));
        assertEquals("", HeroText.initials(null));
        assertEquals("XY", HeroText.initials(" ".repeat(200_000) + "x y"));
        assertFalse("the hero text readers must not split their strings whole",
                readSource("HeroText.java").contains(".split("));
    }

    // ---- the guide time reader takes two tokens in place ---------------------------------------------------

    @Test public void guideTimeScanReadsTwoTokens() throws Exception {
        assertEquals(1704110400000L, PlaylistFeed.time("20240101120000 +0000"));
        assertEquals(1704110400000L, PlaylistFeed.time("20240101120000"));
        assertEquals(1704110400000L, PlaylistFeed.time("20240101120000 +0000 trailing tokens ignored"));
        assertEquals(1704090600000L, PlaylistFeed.time("  20240101120000   +0530  "));
        assertEquals(0L, PlaylistFeed.time(""));
        assertEquals(0L, PlaylistFeed.time(null));
        assertEquals(0L, PlaylistFeed.time("garbage in"));
        // A quarter-million trailing tokens change nothing past the second.
        assertEquals(1704110400000L, PlaylistFeed.time("20240101120000 +0000" + " x".repeat(200_000)));
        String src = readSource("PlaylistFeed.java");
        int at = src.indexOf("static long time(String value)");
        assertTrue(at >= 0);
        String body = src.substring(at, src.indexOf("static SortedMap", at));
        assertFalse("the guide time reader must not split the attribute whole", body.contains(".split("));
    }

    // ---- wiring helpers and version -------------------------------------------------------------------

    private static String readSource(String name) throws Exception {
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "src/main/java/com/nareshjagriya/tvtown/" + name);
            if (f.exists()) return new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            File g = new File(root, "main/java/com/nareshjagriya/tvtown/" + name);
            if (g.exists()) return new String(java.nio.file.Files.readAllBytes(g.toPath()), StandardCharsets.UTF_8);
        }
        throw new AssertionError("source not found: " + name);
    }

    @Test public void versionIsIptv140() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 156"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.146'"));
    }
}
