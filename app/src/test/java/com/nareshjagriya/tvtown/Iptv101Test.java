package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;

/**
 * 1.3-iptv.101 (#157): perfecting pass 46 — fresh eyes over the whole app.
 * Pins: the backup/network depth scan ends line comments at a carriage
 * return as the reader does, and recognises strings and comments only at
 * token-dispatch positions, so a quote or comment marker inside an unquoted
 * literal no longer hides dispatched nesting from the scan; the glass-copy
 * height is bounded for extreme-aspect art; provider/restored strings that
 * ride in Intent extras (the playback record, a cast name, a title, a
 * search phrase, a group) are length-bounded at their chokes. Findings in
 * CHANGELOG #157.
 */
public class Iptv101Test {

    private static String nested(int depth) {
        StringBuilder b = new StringBuilder(depth * 2);
        for (int i = 0; i < depth; i++) b.append('[');
        for (int i = 0; i < depth; i++) b.append(']');
        return b.toString();
    }

    @Test public void depthScanLineCommentsEndAtCarriageReturn() {
        // The reader's skip-to-end-of-line stops at '\r' as at '\n' (its
        // tokeniser dispatch resumes after either), so a comment ended only
        // by '\r' hides nothing: the brackets after it are real nesting.
        assertFalse(Backup.recordJsonOk("#x\r" + nested(500)));
        assertFalse(Backup.recordJsonOk("//x\r" + nested(500)));
        assertFalse(Backup.recordJsonOk("//x\r\n" + nested(500)));
        assertFalse(Backup.jsonDepthOk("{\"a\":#x\r\"b\":" + nested(500) + "}"));
        assertFalse(Backup.jsonDepthOk("{\"a\":1,//x\r\"b\":" + nested(500) + "}"));
        // Shallow after such a comment, and LF-ended comments, are untouched.
        assertTrue(Backup.recordJsonOk("#x\r" + nested(50)));
        assertTrue(Backup.recordJsonOk("#x\n" + nested(50)));
        assertTrue(Backup.jsonDepthOk("{\"a\":1 // note\n}"));
    }

    @Test public void depthScanQuotesAndCommentsOnlyAtDispatchPoints() {
        // A quote or comment marker inside an unquoted literal is literal
        // text to the reader ("don't" parses as one literal, then the deep
        // array after the comma is dispatched and recursed into): it must
        // not switch the scan into a string/comment that hides the nesting.
        assertFalse(Backup.jsonDepthOk("{\"a\":don't,\"b\":" + nested(500) + "}"));
        assertFalse(Backup.recordJsonOk("{\"a\":don't,\"b\":" + nested(500) + "}"));
        assertFalse(Backup.jsonDepthOk("{\"a\":don#t,\"b\":" + nested(500) + "}"));
        assertFalse(Backup.jsonDepthOk("{\"a\":x/*y,\"b\":" + nested(500) + "}"));
        assertFalse(Backup.jsonDepthOk("{\"a\":x//y,\"b\":" + nested(500) + "}"));
        // The same shapes shallow, real strings (either quote kind) and a
        // comment after a literal on one line are untouched.
        assertTrue(Backup.jsonDepthOk("{\"a\":don't,\"b\":[1,2]}"));
        assertTrue(Backup.jsonDepthOk("{\"t\":\"It's a [[great]] film\"}"));
        assertTrue(Backup.jsonDepthOk("{'a':'b','c':[1,2]}"));
        assertFalse(Backup.jsonDepthOk("{'a':'\"', 'b':" + nested(500) + "}"));
        assertTrue(Backup.jsonDepthOk("{\"a\":1 /* note */}"));
    }

    @Test public void glassHeightBoundsExtremeAspectArt() {
        assertEquals(180, WheelArt.glassHeight(320, 1280, 720));
        assertEquals(360, WheelArt.glassHeight(240, 2, 3));
        // A 1x65535 provider strip asks for a copy 240 x 15.7M (and its
        // int[w*h] pixel array overflows): the height stops at 4x the width.
        assertEquals(960, WheelArt.glassHeight(240, 1, 65535));
        assertEquals(2560, WheelArt.glassHeight(640, 1, 40000));
        // Wide-short art floored at 1 and a degenerate wall read as 1, never 0.
        assertEquals(1, WheelArt.glassHeight(240, 100000, 1));
        assertEquals(1, WheelArt.glassHeight(240, 0, 100));
    }

    @Test public void binderBoundFieldsStaySmall() throws Exception {
        IptvProgress p = new IptvProgress("scope", "movie", 7, 0, "n".repeat(300_000), "mp4", "a".repeat(100_000));
        p.category = "g".repeat(100_000);
        p.backdrop = "b".repeat(100_000);
        p.seriesName = "s".repeat(100_000);
        p.saverLogo = "l".repeat(10_000);
        p.saverArt.add("u".repeat(100_000));
        p.saverArt.add("https://x/y.jpg");
        String json = p.json().toString();
        assertTrue("the playback record rides in an Intent extra: " + json.length(), json.length() < 200_000);
        IptvProgress back = IptvProgress.read(json);
        assertNotNull(back);
        assertEquals(4096, back.name.length());
        assertEquals(4096, back.art.length());
        assertEquals(4096, back.saverArt.get(0).length());
        assertEquals("https://x/y.jpg", back.saverArt.get(1));
        // Ordinary values are byte-identical through the same path.
        IptvProgress plain = new IptvProgress("scope", "movie", 1, 0, "A Title", "mp4", "https://x/p.jpg");
        IptvProgress plainBack = IptvProgress.read(plain.json().toString());
        assertNotNull(plainBack);
        assertEquals("A Title", plainBack.name);
        assertEquals("https://x/p.jpg", plainBack.art);
        // The other chokes: a cast name, a catalog title, a search phrase.
        assertEquals(4096, new Services.Person("p".repeat(100_000), null).name.length());
        assertEquals("Ada", new Services.Person("Ada", null).name);
        Catalog.Title t = new Catalog.Title(3, "movie", "t".repeat(100_000), "", "2024-01-01", 0.0);
        assertEquals(4096, t.title.length());
        assertEquals("A Title", new Catalog.Title(3, "movie", "A Title", "", "", 0.0).title);
        assertEquals(4096, TvKeyboard.fitQuery("q".repeat(100_000)).length());
        assertEquals("hello", TvKeyboard.fitQuery("hello"));
        assertNull(TvKeyboard.fitQuery(null));
    }

    @Test public void binderWiringReachesEverySendSite() throws Exception {
        assertTrue(readSource("IptvProgress.java").contains("Services.capField("));
        assertTrue(readSource("TitleActivity.java").contains("Services.capField(t.iptvGroup)"));
        String kb = readSource("TvKeyboard.java");
        assertTrue(kb.contains("fitQuery(initial.trim())"));
        assertTrue(kb.contains("fitQuery(words.trim())"));
        assertTrue(kb.contains("fitQuery(h.title)"));
        assertTrue(readSource("MainActivity.java").contains("Services.capField(words.trim())"));
    }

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
        assertTrue(gradle != null && gradle.contains("versionCode 153"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.143'"));
    }
}
