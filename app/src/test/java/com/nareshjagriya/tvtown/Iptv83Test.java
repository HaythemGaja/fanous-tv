package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 1.3-iptv.83 (#139): the perfecting pass 28 — fresh eyes over the whole app.
 * Pins: the last unguarded paging limit (the person-search page, the one
 * queryPage caller outside pageUncached's floor) asks for nothing at zero or
 * below instead of an unlimited SQL LIMIT, and floors its offset like its
 * sibling; the HLS byte-range continuation never wraps past Long.MAX_VALUE
 * into a negative offset. Findings are in the CHANGELOG #139 entry.
 */
public class Iptv83Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    // ---- the person-search page holds the #136/#137/#138 limit contract ---------------------

    @Test public void personPagingAsksForNothingAtZeroOrBelow() throws Exception {
        // Iptv.person feeds offset/limit straight into queryPage's SQL LIMIT/OFFSET —
        // the one paging caller outside pageUncached's floor (size = max(1, limit),
        // start = max(0, skip)). A negative limit read as SQLite-unlimited and loaded
        // every credit of the person at once; the method now guards like its siblings.
        String iptv = source("Iptv.java");
        int person = iptv.indexOf("List<Catalog.Title> person(String kind,String name,int personId,int offset,int limit)");
        assertTrue(person > 0);
        String method = iptv.substring(person, Math.min(iptv.length(), person + 2500));
        assertTrue(method.contains("if (limit <= 0) return Collections.emptyList();"));
        assertTrue(method.contains("Math.max(0,offset)"));
        // pageUncached's own floor is unchanged (#138 recorded it so).
        assertTrue(iptv.contains("int start = Math.max(0,skip), size = Math.max(1,limit);"));
    }

    // ---- the HLS byte-range continuation never wraps -----------------------------------------

    @Test public void hlsByteRangeEndNeverWraps() {
        // A range ending past Long.MAX_VALUE wrapped the running document end
        // negative, and the next offset-less segment inherited that negative as
        // its byte offset — a value the parser's own -1 sentinel neighbourhood
        // never meant. The end now saturates at Long.MAX_VALUE (honestly beyond
        // any body, so the relay's rangeFits still refuses it and plays direct).
        String text = "#EXTM3U\n"
                + "#EXT-X-BYTERANGE:100@9223372036854775805\nseg.ts\n"
                + "#EXT-X-BYTERANGE:50\nseg.ts\n";
        HlsPlaylist.Parsed parsed = HlsPlaylist.parse(text, "http://x.test/a/list.m3u8");
        assertEquals(2, parsed.segments.size());
        assertEquals(9223372036854775805L, parsed.segments.get(0).byteOffset);
        assertEquals(100L, parsed.segments.get(0).byteLength);
        assertEquals(Long.MAX_VALUE, parsed.segments.get(1).byteOffset);
        assertEquals(50L, parsed.segments.get(1).byteLength);
    }

    @Test public void hlsByteRangeContinuationUnchanged() {
        // Ordinary implicit continuations still land where the last range ended.
        String text = "#EXTM3U\n"
                + "#EXT-X-BYTERANGE:100@0\nseg.ts\n"
                + "#EXT-X-BYTERANGE:50\nseg.ts\n";
        HlsPlaylist.Parsed parsed = HlsPlaylist.parse(text, "http://x.test/a/list.m3u8");
        assertEquals(2, parsed.segments.size());
        assertEquals(0L, parsed.segments.get(0).byteOffset);
        assertEquals(100L, parsed.segments.get(1).byteOffset);
    }

    // ---- version ------------------------------------------------------------------------

    @Test public void versionIsIptv140() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 154"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.144'"));
    }
}
