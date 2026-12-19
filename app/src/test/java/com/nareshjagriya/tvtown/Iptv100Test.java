package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;

/**
 * 1.3-iptv.100 (#156): perfecting pass 45 — fresh eyes over the whole app.
 * Pins: the backup record gate's trigger skips the reader's whole whitespace
 * class (0x01-0x20), not four of its characters, so control-prefixed nesting
 * is depth-scanned like the rest; the smart-shelf genre-code reader, the FTS
 * twelve-token prefix builder, the channel-card monogram and the hero text
 * wrapper stop scanning at their bounds instead of splitting their input
 * whole. Findings in CHANGELOG #156.
 */
public class Iptv100Test {

    private static String nested(int depth) {
        StringBuilder b = new StringBuilder(depth * 2);
        for (int i = 0; i < depth; i++) b.append('[');
        for (int i = 0; i < depth; i++) b.append(']');
        return b.toString();
    }

    // ---- the record gate skips the tokenizer's full whitespace class --------------------------------

    @Test public void recordGateSkipsTokenizerWhitespace() {
        // The reader skips every char in 0x01..0x20 before the value it dispatches on
        // (host-probed for this pass: form feed, vertical tab and control chars parse
        // exactly like spaces), so each must trigger the depth bound the same way.
        assertFalse(Backup.recordJsonOk("\f" + nested(500)));
        assertFalse(Backup.recordJsonOk("\u000B" + nested(500)));
        assertFalse(Backup.recordJsonOk("\u0001" + nested(500)));
        assertFalse(Backup.recordJsonOk(" \t\f /*x*/ \u000B" + nested(500)));
        assertFalse(Backup.recordJsonOk("//x\n\f" + nested(500)));
        assertFalse(Backup.recordJsonOk("\f{\"a\":" + nested(500) + "}"));
        // Shallow after such a prefix, a NUL (the tokenizer's end-of-input: the parse
        // dies there, before any value), and plain strings are untouched.
        assertTrue(Backup.recordJsonOk("\f" + nested(50)));
        assertTrue(Backup.recordJsonOk("\u0000" + nested(500)));
        assertTrue(Backup.recordJsonOk("\f\"a plain [[[[\""));
        assertTrue(Backup.recordJsonOk("a plain title \f[[["));
        assertTrue(Backup.recordJsonOk(null));
    }

    // ---- the smart-shelf genre-code reader stops at its match ----------------------------------------

    @Test(timeout = 8_000) public void smartGenreScanStopsAtTheCode() throws Exception {
        assertEquals(EnumSet.of(SmartShelves.Shelf.ARABIC_DRAMA),
                SmartShelves.classify("movie", "ar", "Drama, 18", ""));
        assertTrue(SmartShelves.classify("movie", null, "x, 16", "").contains(SmartShelves.Shelf.KIDS));
        assertTrue(SmartShelves.classify("movie", null, "x/;/| 10751", "").contains(SmartShelves.Shelf.KIDS));
        assertFalse(SmartShelves.classify("movie", null, "x, 99", "").contains(SmartShelves.Shelf.KIDS));
        // A provider genre string of 200,000 tokens reads its codes without building
        // 200,000 pieces first: the code sits at the end, and the scan stops there.
        String big = "x,".repeat(200_000) + "16";
        assertTrue(SmartShelves.classify("movie", null, big, "").contains(SmartShelves.Shelf.KIDS));
        assertFalse(SmartShelves.classify("movie", null, "x,".repeat(200_000), "").contains(SmartShelves.Shelf.KIDS));
        assertFalse("the genre reader must not split the genre string whole",
                readSource("SmartShelves.java").contains(".split("));
    }

    // ---- the FTS prefix builder stops at twelve tokens -------------------------------------------------

    @Test(timeout = 8_000) public void searchPrefixScanStopsAtTwelve() throws Exception {
        assertEquals("name:one* name:two* name:three*", Iptv.searchPrefix("One  Two THREE"));
        assertEquals("", Iptv.searchPrefix(""));
        assertEquals("", Iptv.searchPrefix("!!!"));
        String fifteen = "a b c d e f g h i j k l m n o";
        assertEquals("name:a* name:b* name:c* name:d* name:e* name:f* name:g* name:h* name:i* name:j* name:k* name:l*",
                Iptv.searchPrefix(fifteen));
        // A pasted or dictated query of 200,000 words still reads only its twelve.
        assertEquals(String.join(" ", Collections.nCopies(12, "name:w*")),
                Iptv.searchPrefix("w ".repeat(200_000)));
        String src = readSource("Iptv.java");
        int at = src.indexOf("static String searchPrefix(String text)");
        assertTrue(at >= 0);
        String body = src.substring(at, src.indexOf("Map<String,String> categories", at));
        assertFalse("the prefix builder must not split the query whole", body.contains(".split("));
    }

    // ---- the channel-card monogram reads two initials in place ------------------------------------------

    @Test(timeout = 8_000) public void monogramScanReadsTwoInitials() throws Exception {
        assertEquals("BB", LiveTvActivity.monogram("breaking bad"));
        assertEquals("AB", LiveTvActivity.monogram("  a  b c "));
        assertEquals("AB", LiveTvActivity.monogram("a-b c"));
        assertEquals("AB", LiveTvActivity.monogram("a1 b2"));
        assertEquals("X", LiveTvActivity.monogram("x"));
        assertEquals("?", LiveTvActivity.monogram("!!!"));
        assertEquals("?", LiveTvActivity.monogram(""));
        assertEquals("?", LiveTvActivity.monogram(null));
        assertEquals("AA", LiveTvActivity.monogram("a ".repeat(200_000)));
        assertEquals("?", LiveTvActivity.monogram("! ".repeat(200_000)));
        String src = readSource("LiveTvActivity.java");
        int at = src.indexOf("static String monogram(String name)");
        assertTrue(at >= 0);
        String body = src.substring(at, src.indexOf("private static String monogram", at));
        assertFalse("the monogram must not split the channel name whole", body.contains(".split("));
        assertFalse("the monogram must not rewrite the channel name whole", body.contains("replaceAll"));
    }

    // ---- the hero text wrapper reads its words in place --------------------------------------------------- 

    @Test(timeout = 8_000) public void wrapLinesScanReadsWordsInPlace() throws Exception {
        android.graphics.Paint paint = new android.graphics.Paint();
        assertEquals(Arrays.asList("alpha beta gamma"),
                HomeView.wrapLines("  alpha   beta  gamma ", paint, 1000f, 4));
        assertEquals(Arrays.asList("one"), HomeView.wrapLines("one", paint, 1000f, 4));
        assertEquals(Arrays.asList("a b"), HomeView.wrapLines("a\t\nb", paint, 1000f, 4));
        // A control char that is not whitespace stays inside its word, as split kept it.
        assertEquals(Arrays.asList("a\u0001b c"), HomeView.wrapLines("a\u0001b c", paint, 1000f, 4));
        assertTrue(HomeView.wrapLines("", paint, 1000f, 4).isEmpty());
        List<String> many = HomeView.wrapLines("w ".repeat(5_000).trim(), paint, 1_000_000f, 4);
        assertEquals(1, many.size());
        assertEquals(9_999, many.get(0).length());
        String src = readSource("HomeView.java");
        int at = src.indexOf("static List<String> wrapLines(String text, Paint paint, float width, int max)");
        assertTrue(at >= 0);
        String body = src.substring(at, src.indexOf("private void shelfPoster", at));
        assertFalse("the wrapper must not split the text whole", body.contains(".split("));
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
        assertTrue(gradle != null && gradle.contains("versionCode 152"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.142'"));
    }
}
