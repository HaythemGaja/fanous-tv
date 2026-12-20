package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONException;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * 1.3-iptv.98 (#154): perfecting pass 43 — fresh eyes over the whole app.
 * Pins: the backup depth scan sees through single-quoted strings and comments
 * the way org.json's lenient reader does; the HLS playlist reader bounds its
 * segment collection without splitting the whole document; the network JSON
 * readers (TMDB, JustWatch, weather, NASA/Wikimedia pictures) refuse a
 * deep-nested document through the shared guard; the carousel order reader
 * stops scanning at its bound instead of splitting the stored string whole.
 * Findings in CHANGELOG #154.
 */
public class Iptv98Test {

    private static String nested(int depth) {
        StringBuilder b = new StringBuilder(depth * 2);
        for (int i = 0; i < depth; i++) b.append('[');
        for (int i = 0; i < depth; i++) b.append(']');
        return b.toString();
    }

    // ---- the depth scan lexes the way the parser does ------------------------------------------

    @Test public void depthScanSeesThroughSingleQuotedStrings() {
        // org.json accepts single-quoted strings, so a double quote inside one
        // must not switch the scan off for the rest of the document: the deep
        // array after it is real nesting to the parser.
        String bypass = "{'a':'\"', 'b':" + nested(5000) + "}";
        assertFalse(Backup.jsonDepthOk(bypass));
        assertFalse(Backup.recordJsonOk(bypass));
        assertTrue(Backup.jsonDepthOk("{'a':'b','c':[1,2]}"));
        // An apostrophe inside a double-quoted string changes nothing.
        assertTrue(Backup.jsonDepthOk("{\"t\":\"It's a [[great]] film\"}"));
        // Comment markers and brackets inside a double-quoted string are content.
        assertTrue(Backup.jsonDepthOk("{\"u\":\"https://x.example/a[[b\"}"));
    }

    @Test public void depthScanSkipsCommentsLikeTheParser() {
        // A quote inside a comment must not switch the scan off either.
        assertFalse(Backup.jsonDepthOk("{\"a\":/*\"*/" + nested(5000) + "}"));
        assertFalse(Backup.jsonDepthOk("{\"a\":1, // \"\n\"b\":" + nested(5000) + "}"));
        assertTrue(Backup.jsonDepthOk("{\"a\":1 /* note */}"));
        assertTrue(Backup.jsonDepthOk("{\"a\":1 // note\n}"));
    }

    // ---- the HLS reader bounds its work ----------------------------------------------------------

    @Test(timeout = 20_000) public void hlsParseBoundsItsWork() throws Exception {
        StringBuilder b = new StringBuilder("#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:1000\n");
        for (int i = 0; i < 150_000; i++) b.append('s').append(i % 10).append(".ts\n");
        b.append("#EXT-X-ENDLIST\n");
        HlsPlaylist.Parsed p = HlsPlaylist.parse(b.toString(), "https://x.example/live/a.m3u8");
        assertTrue(p.endList);
        assertEquals(100_000, p.segments.size());
        assertEquals(1000L + 100_000 - 1, p.segments.get(p.segments.size() - 1).sequence);
        // The reader walks lines in place; it never splits the whole document.
        assertFalse(readSource("HlsPlaylist.java").contains("split(\"\\n\")"));
        // An ordinary playlist is unchanged beside it.
        HlsPlaylist.Parsed small = HlsPlaylist.parse(
                "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:7\n#EXTINF:4.0,\na.ts\nb.ts\n", "https://x.example/a.m3u8");
        assertEquals(2, small.segments.size());
        assertEquals(7, small.segments.get(0).sequence);
        assertEquals(8, small.segments.get(1).sequence);
    }

    // ---- network JSON reads refuse deep nesting ----------------------------------------------------

    @Test public void networkJsonReadsRefuseDeepNesting() throws Exception {
        // 500 deep: the parser alone accepts it (its own cap sits far deeper, and
        // the TV fork has none) — the shared depth scan is what refuses it.
        try {
            Net.jsonObject("{\"a\":" + nested(500) + "}");
            fail("a 500-deep document parsed");
        } catch (JSONException expected) { }
        assertEquals(1, Net.jsonObject("{\"a\":1}").optInt("a"));
        assertFalse(Net.jsonObject("{'a':'b'}").isNull("a"));
        // Every fetched-document parse in the four network readers goes through it.
        for (String f : new String[]{"Tmdb.java", "JustWatch.java", "Weather.java", "Photos.java"}) {
            String src = readSource(f);
            assertTrue(f + " uses the guarded reader", src.contains("Net.jsonObject("));
            assertFalse(f + " still parses a fetched document bare", src.contains("new JSONObject(Net."));
        }
    }

    // ---- the carousel order scan stops at its bound -------------------------------------------------

    @Test public void carouselOrderScanStopsAtTheBound() throws Exception {
        assertEquals(Arrays.asList("a", "b"), HomeView.parseCarouselOrder("a,".repeat(100_000) + "b"));
        assertEquals(Arrays.asList("x", "y", "z"), HomeView.parseCarouselOrder("x,,y,x,z,"));
        assertTrue(HomeView.parseCarouselOrder(null).isEmpty());
        assertTrue(HomeView.parseCarouselOrder("").isEmpty());
        String src = readSource("HomeView.java");
        int at = src.indexOf("parseCarouselOrder(String v)");
        assertTrue(at >= 0);
        String body = src.substring(at, src.indexOf("private void saveOrder", at));
        assertFalse("the order reader must not split the stored string whole", body.contains(".split("));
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
