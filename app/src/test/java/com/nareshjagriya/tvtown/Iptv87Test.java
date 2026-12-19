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
 * 1.3-iptv.87 (#143): the perfecting pass 32 — fresh eyes over the whole app.
 * Pins: the pause-size rows tick the size the title shows (the relay-clamped
 * size, as #142 clamped the title and the settings row); the watchlist and
 * favorite mirrors read only a plausible year (Home's watchlist lines print
 * the year raw); the resume mirror caps its saver art at the writer's bound
 * (PauseSaver.MAX_ART), as the search-recents reader caps at its writer's.
 * Findings are in the CHANGELOG #143 entry.
 */
public class Iptv87Test {

    // ---- the pause-size rows tick the clamped size -------------------------------------------------

    @Test public void pauseSizeRowsTickTheClampedSize() {
        // #142 clamped the dialog title and the settings row to the relay's own
        // 32-1024 bounds, but pauseRows still compared the stored size raw: a
        // crafted live_buffer mb of 999999 showed "1024 MB" in the title with
        // no size row ticked. The tick now compares the same clamped size;
        // in-range values tick exactly as before.
        int[] sizes = {64, 128, 256, 512, 1024};
        assertEquals("Buffer 1024 MB  \u2713", DialogConfirm.pauseRows(true, sizes, 999999)[5]);
        assertEquals("Buffer 256 MB  \u2713", DialogConfirm.pauseRows(true, sizes, 256)[3]);
        assertFalse(DialogConfirm.pauseRows(true, sizes, 1)[1].contains("\u2713"));
        assertEquals("Turn buffering off", DialogConfirm.pauseRows(true, sizes, 999999)[0]);
    }

    // ---- the watchlist and favorite mirrors read only a plausible year --------------------------------

    @Test public void watchlistAndFavoriteYearsReadValidOnly() throws Exception {
        // Library.Entry.from and Favorites.Entry.from took year verbatim, and
        // Home's watchlist lines print entry.year raw behind a >0 guard — a
        // crafted iptv_list_/iptv_fav_ record (both files a backup restores)
        // carrying 999999999 displayed "· 999999999". Every writer saves a
        // Title year (yearOf: four digits, 0 when unknown), so the mirrors
        // refuse anything outside 0-9999 exactly as the date helpers refuse
        // years past 9999 (#142). Real years are unchanged.
        assertEquals(0, Library.Entry.from(new JSONObject("{\"year\":999999999}")).year);
        assertEquals(0, Library.Entry.from(new JSONObject("{\"year\":-5}")).year);
        assertEquals(2026, Library.Entry.from(new JSONObject("{\"year\":2026}")).year);
        assertEquals(0, Favorites.Entry.from(new JSONObject("{\"year\":999999999}")).year);
        assertEquals(0, Favorites.Entry.from(new JSONObject("{\"year\":-5}")).year);
        assertEquals(2026, Favorites.Entry.from(new JSONObject("{\"year\":2026}")).year);
    }

    // ---- the resume mirror caps saver art at the writer's bound -----------------------------------------

    @Test public void resumeMirrorCapsSaverArtAtTheWriterBound() {
        // PauseSaver.collect never keeps more than MAX_ART (8) pieces, and every
        // writer copies at most that many into a record — but IptvProgress.read
        // built the whole stored saver_art array back however long a crafted
        // resume/watch/source record (all three files a backup restores) made
        // it. The reader now stops at the writer's bound, newest pieces first
        // as written, exactly as the recents reader caps at MAX_RECENT (#142).
        StringBuilder art = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            if (i > 0) art.append(',');
            art.append("\"https://example.test/art").append(i).append(".jpg\"");
        }
        IptvProgress odd = IptvProgress.read("{\"scope\":\"s\",\"kind\":\"movie\",\"id\":9,"
                + "\"name\":\"X\",\"ext\":\"mp4\",\"saver_art\":[" + art + "]}");
        assertEquals(8, odd.saverArt.size());
        assertEquals("https://example.test/art0.jpg", odd.saverArt.get(0));
        assertEquals("https://example.test/art7.jpg", odd.saverArt.get(7));
        IptvProgress fine = IptvProgress.read("{\"scope\":\"s\",\"kind\":\"movie\",\"id\":9,"
                + "\"name\":\"X\",\"ext\":\"mp4\",\"saver_art\":[\"a.jpg\",\"b.jpg\"]}");
        assertEquals(2, fine.saverArt.size());
    }

    // ---- version ------------------------------------------------------------------------

    @Test public void versionIsIptv140() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 152"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.142'"));
    }
}
