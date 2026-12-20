package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 1.3-iptv.82 (#138): the perfecting pass 27 — fresh eyes over the whole app.
 * Pins: the backup decoder mirrors the writer (a float the writer can never
 * emit — non-finite after the double-to-float narrowing — is damaged, not a
 * setting; a double past the long range is damaged, not saturated); the last
 * limit path outside the #136/#137 audit (the featured and local-preview
 * counts) asks for nothing at zero or below instead of throwing out of the
 * paging path. Findings are in the CHANGELOG #138 entry.
 */
public class Iptv82Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    // ---- the backup decoder rejects what the writer can never emit -------------------------

    @Test public void decoderRejectsFloatsTheWriterCannotEmit() throws Exception {
        // The writer skips a non-finite float (it has no JSON form); the decoder
        // must refuse the mirror image — a finite double that narrows to a
        // non-finite float — instead of restoring Infinity as a setting.
        assertEquals(Backup.INVALID, Backup.decodeValue(new JSONObject("{\"t\":\"f\",\"v\":1e40}")));
        assertEquals(Backup.INVALID, Backup.decodeValue(new JSONObject("{\"t\":\"f\",\"v\":-1e40}")));
        // Ordinary finite floats still decode to themselves.
        assertEquals(Float.valueOf(1.5f), Backup.decodeValue(new JSONObject("{\"t\":\"f\",\"v\":1.5}")));
        assertEquals(Float.valueOf(-0.25f), Backup.decodeValue(new JSONObject("{\"t\":\"f\",\"v\":-0.25}")));
    }

    @Test public void decoderRejectsDoublesPastLongRange() throws Exception {
        // 2^63 as a double is exactly Long.MAX_VALUE + 1, but (double)
        // Long.MAX_VALUE rounds up to the same 2^63, so a "> MAX" test alone
        // lets it through and the cast saturates to Long.MAX_VALUE. Damaged.
        assertEquals(Backup.INVALID, Backup.decodeValue(new JSONObject("{\"t\":\"l\",\"v\":9.223372036854776E18}")));
        assertEquals(Backup.INVALID, Backup.decodeValue(new JSONObject("{\"t\":\"i\",\"v\":9.223372036854776E18}")));
        // The largest real long still decodes to itself.
        assertEquals(Long.valueOf(Long.MAX_VALUE),
                Backup.decodeValue(new JSONObject("{\"t\":\"l\",\"v\":9223372036854775807}")));
        assertEquals(Long.valueOf(Long.MIN_VALUE),
                Backup.decodeValue(new JSONObject("{\"t\":\"l\",\"v\":-9223372036854775808}")));
    }

    // ---- the featured/preview counts hold the #136/#137 limit contract ----------------------

    @Test public void featuredCountsAskForNothingAtZeroOrBelow() throws Exception {
        // Iptv.featured and Iptv.localPreview end in subList(0, min(n, size)):
        // a negative n made that bound negative and threw out of the paging
        // path (localPreview first ran an unlimited LIMIT). Both now return
        // empty before any query, exactly as the guarded paths do.
        String iptv = source("Iptv.java");
        String guard = "if (n <= 0) return new ArrayList<>();";
        int preview = iptv.indexOf("List<Catalog.Title> localPreview(String sort, int n)");
        int featured = iptv.indexOf("List<Catalog.Title> featured(String sort, int n)");
        assertTrue(preview > 0 && featured > 0);
        int previewGuard = iptv.indexOf(guard, preview);
        int featuredGuard = iptv.indexOf(guard, featured);
        assertTrue(previewGuard > preview && previewGuard < featured);
        assertTrue(featuredGuard > featured);
        // Iptv.page's own paging floor is unchanged (#137 recorded it so).
        assertTrue(iptv.contains("int start = Math.max(0,skip), size = Math.max(1,limit);"));
    }

    // ---- version ------------------------------------------------------------------------

    @Test public void versionIsIptv140() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 155"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.145'"));
    }
}
