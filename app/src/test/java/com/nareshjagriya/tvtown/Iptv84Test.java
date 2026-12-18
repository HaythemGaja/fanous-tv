package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 1.3-iptv.84 (#140): the perfecting pass 29 — fresh eyes over the whole app.
 * Pins: a saved carousel order that parses to nothing (the pre-#120 migration
 * strips a lone "discover" tile to "") falls back to the default order instead
 * of an empty list whose last-element read throws in the picker; a NULL
 * category cell (the legacy shape title() already guards) reads as "" in the
 * category list instead of throwing; an HLS media sequence at the long
 * ceiling saturates instead of wrapping negative; a watchlist score outside
 * the percent the display prints is clamped like its rating sibling; two
 * titles whose names normalize to nothing are never the same film.
 * Findings are in the CHANGELOG #140 entry.
 */
public class Iptv84Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    private static String method(String src, String signature, int span) throws Exception {
        int at = src.indexOf(signature);
        assertTrue(at > 0);
        return src.substring(at, Math.min(src.length(), at + span));
    }

    // ---- the carousel order never parses to an empty list -------------------------------------

    @Test public void carouselOrderNeverParsesEmpty() throws Exception {
        // HomeView.order() parses the saved "carousel" pref; the one-time
        // migration above it strips ",discover," out, so a saved order of
        // exactly "discover" becomes "". The picker toggle then read
        // o.get(o.size() - 1) on an empty list and threw. An order that parses
        // to nothing now falls back to the default order (no legitimately
        // empty order exists: the toggle refuses to remove the last tile).
        String home = source("HomeView.java");
        String order = method(home, "private List<String> order()", 1200);
        assertTrue(order.contains("out.isEmpty()"));
        assertTrue(order.contains("DEFAULT_ORDER"));
    }

    // ---- a NULL category cell reads as empty, as title() already reads it ---------------------

    @Test public void nullCategoryReadsAsEmptyInCategoryList() throws Exception {
        // categoriesUncached read t.category raw: a NULL cell (the legacy shape
        // title() guards with grp == null ? "" at the same column, #113) threw
        // at id.isEmpty() whenever the joined group name was also null — which
        // a NULL category always is under the LEFT JOIN. It now coalesces to ""
        // exactly as title() does.
        String iptv = source("Iptv.java");
        String cats = method(iptv, "private Map<String,String> categoriesUncached(String kind)", 900);
        assertTrue(cats.contains("id == null ? \"\" : id"));
        assertTrue(cats.contains("id.isEmpty() ? label(kind)"));
    }

    // ---- the HLS media sequence never wraps ---------------------------------------------------

    @Test public void hlsMediaSequenceNeverWraps() {
        // A media sequence at the long ceiling wrapped the segment counter
        // negative for the next segment (sequence++ past Long.MAX_VALUE, and
        // the pre-tag renumber's mediaSequence + i likewise) — from a playlist
        // no provider emits, but the relay then read the wrap as a panel
        // restart and re-recorded the edge segments. The counter saturates at
        // Long.MAX_VALUE, the same spelling #139 gave the byte range.
        String text = "#EXTM3U\n"
                + "#EXT-X-MEDIA-SEQUENCE:9223372036854775807\nseg1.ts\nseg2.ts\n";
        HlsPlaylist.Parsed parsed = HlsPlaylist.parse(text, "http://x.test/a/list.m3u8");
        assertEquals(2, parsed.segments.size());
        assertEquals(Long.MAX_VALUE, parsed.segments.get(0).sequence);
        assertEquals(Long.MAX_VALUE, parsed.segments.get(1).sequence);
        assertEquals(Long.MAX_VALUE, parsed.mediaSequence);
    }

    @Test public void hlsMediaSequenceUnchanged() {
        // Ordinary sequences still number segments from the base, and the
        // pre-tag renumber still lands mediaSequence + i.
        String text = "#EXTM3U\n"
                + "#EXT-X-MEDIA-SEQUENCE:40\nseg1.ts\nseg2.ts\n";
        HlsPlaylist.Parsed parsed = HlsPlaylist.parse(text, "http://x.test/a/list.m3u8");
        assertEquals(2, parsed.segments.size());
        assertEquals(40L, parsed.segments.get(0).sequence);
        assertEquals(41L, parsed.segments.get(1).sequence);
        assertEquals(40L, parsed.mediaSequence);
    }

    // ---- the watchlist mirror clamps its percent like its rating --------------------------------

    @Test public void tomatoScoreIsClampedToPercent() throws Exception {
        // Library.Entry.from clamps rating (0-10) and status, but read tomato
        // raw: a crafted import/backup value of 9999 restored as a watchlist
        // entry and displayed as "9999%". The mirror now clamps to the
        // percent the display prints (-1 unknown .. 100), as rating is.
        Library.Entry odd = Library.Entry.from(new JSONObject()
                .put("key", "iptv:s:movie:1").put("type", "movie").put("title", "X")
                .put("scope", "s").put("stream_id", 1).put("tomato", 9999));
        assertEquals(100, odd.tomato);
        Library.Entry low = Library.Entry.from(new JSONObject()
                .put("key", "iptv:s:movie:1").put("type", "movie").put("title", "X")
                .put("scope", "s").put("stream_id", 1).put("tomato", -50));
        assertEquals(-1, low.tomato);
        Library.Entry fine = Library.Entry.from(new JSONObject()
                .put("key", "iptv:s:movie:1").put("type", "movie").put("title", "X")
                .put("scope", "s").put("stream_id", 1).put("tomato", 85));
        assertEquals(85, fine.tomato);
    }

    // ---- two nameless titles are never the same film ---------------------------------------------

    @Test public void namelessTitlesAreNeverTheSameFilm() {
        // Reminders.sameTitleFields matched on cleaned name + year with no
        // non-empty guard: two distinct junk titles that normalize to ""
        // ("!!!", "???") in the same year counted as one film, so toggling a
        // reminder for one removed the other's. Services.match already refuses
        // an empty key; the reminder identity now does too. Real names and the
        // TMDB-id path are unchanged.
        assertFalse(Reminders.sameTitleFields("movie", 0, "!!!", 2020, "movie", 0, "???", 2020));
        assertFalse(Reminders.sameTitleFields("movie", 0, "!!!", 2020, "movie", 0, "!!!", 2020));
        assertTrue(Reminders.sameTitleFields("movie", 0, "Heat", 1995, "movie", 0, "heat", 1995));
        assertTrue(Reminders.sameTitleFields("movie", 7, "!!!", 2020, "movie", 7, "???", 1999));
        assertFalse(Reminders.sameTitleFields("movie", 7, "Heat", 1995, "movie", 8, "Heat", 1995));
    }

    // ---- version ------------------------------------------------------------------------

    @Test public void versionIsIptv140() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 151"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.141'"));
    }
}
