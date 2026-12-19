package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 1.3-iptv.88 (#144): the perfecting pass 33 — fresh eyes over the whole app.
 * Pins: the screensaver film-pictures reader stops at the writer's bound
 * (TvTownDream.keepPictures keeps 20); the Home carousel reader stops at the
 * order the writers can save (the picker caps at MAX_ITEMS, and the dock
 * save may append All apps as one more); a crafted reminder instant at the
 * UTC-midnight ceiling saturates in localStartMs instead of overflowing the
 * long when a western zone shifts it; PositionMemory's scroll clamps read a
 * decoded NaN as the start, as they already read an out-of-range finite
 * value. Findings are in the CHANGELOG #144 entry.
 */
public class Iptv88Test {

    // ---- the screensaver film-pictures reader caps at the writer's bound --------------------------------

    @Test public void dreamPicturesReadCappedAtTheWriterBound() throws Exception {
        // TvTownDream.keepPictures never keeps more than 20 pictures, but
        // keptPictures built the whole stored "art" array back however long a
        // crafted screensaver record (a file a backup restores, its "art"
        // string checked only as a string) made it. The reader now stops at
        // the writer's bound, exactly as the resume reader caps its saver art
        // at PauseSaver.MAX_ART (#143). A damaged row still ends the read with
        // the pieces kept so far, as before.
        StringBuilder art = new StringBuilder("[");
        for (int i = 0; i < 25; i++) {
            if (i > 0) art.append(',');
            art.append("{\"u\":\"https://example.test/p").append(i).append(".jpg\",\"n\":\"T").append(i).append("\"}");
        }
        art.append(']');
        java.util.List<String[]> kept = TvTownDream.parseKeptPictures(art.toString());
        assertEquals(20, kept.size());
        assertEquals("https://example.test/p0.jpg", kept.get(0)[0]);
        assertEquals("https://example.test/p19.jpg", kept.get(19)[0]);
        assertEquals(1, TvTownDream.parseKeptPictures(
                "[{\"u\":\"a.jpg\",\"n\":\"A\"},{\"x\":1},{\"u\":\"b.jpg\",\"n\":\"B\"}]").size());
        assertEquals(2, TvTownDream.parseKeptPictures(
                "[{\"u\":\"a.jpg\",\"n\":\"A\"},{\"u\":\"b.jpg\",\"n\":\"B\"}]").size());
    }

    // ---- the carousel reader caps at the order the writers can save --------------------------------------

    @Test public void carouselOrderReadsCappedAtTheSavedBound() {
        // The picker refuses a new tile at MAX_ITEMS (10) and the dock save
        // appends "allapps" after the dock tiles, so no writer ever saves
        // more than 11 distinct ids — but order() deduped the whole stored
        // "carousel" string with a linear contains() per token, however long
        // a crafted backup (the home file, "carousel" checked only as a
        // string) made it: millions of tokens froze Home's buildItems in the
        // quadratic dedup before a card was drawn. The parse now stops at
        // the saved bound; duplicates and empties read exactly as before.
        StringBuilder v = new StringBuilder();
        for (int i = 0; i < 15; i++) {
            if (i > 0) v.append(',');
            v.append("tile").append(i);
        }
        java.util.List<String> order = HomeView.parseCarouselOrder(v.toString());
        assertEquals(HomeView.MAX_ITEMS + 1, order.size());
        assertEquals("tile0", order.get(0));
        assertEquals("tile10", order.get(order.size() - 1));
        assertEquals(java.util.Arrays.asList("a", "b"), HomeView.parseCarouselOrder("a,a,,b,"));
        assertTrue(HomeView.parseCarouselOrder("").isEmpty());
        assertTrue(HomeView.parseCarouselOrder(null).isEmpty());
    }

    // ---- a crafted reminder instant at the ceiling saturates instead of overflowing -----------------------

    @Test public void craftedReminderAtTheCeilingSaturatesLocalStart() {
        // #142 refused the display of a far-future release instant and proved
        // released()/due() never fired on it — at 8.64e18, below the overflow
        // boundary. A crafted UTC-midnight instant within one zone shift of
        // Long.MAX_VALUE (the largest midnight multiple sits 7.2 hours below
        // the ceiling) still overflowed: localStartMs retimes it to TV-local
        // midnight, and a western zone shifts that instant past the long
        // ceiling, throwing ArithmeticException out of released()/due() into
        // the reminders subpage. The firing instant now saturates at the
        // ceiling — still never reached, exactly as the honest huge date
        // never fired. Real dates retime exactly as before.
        long ceilingMidnight = (Long.MAX_VALUE / 86_400_000L) * 86_400_000L;
        assertEquals(0, ceilingMidnight % 86_400_000L);
        assertEquals(Long.MAX_VALUE,
                Services.localStartMs(ceilingMidnight, java.time.ZoneOffset.ofHours(-12)));
        assertEquals(Long.MAX_VALUE,
                Services.localStartMs(ceilingMidnight, java.time.ZoneId.of("Pacific/Niue")));
        long real = Services.dateMs("2026-01-15");
        assertEquals(real, Services.localStartMs(real, java.time.ZoneOffset.UTC));
        assertEquals(real + 12 * 3_600_000L,
                Services.localStartMs(real, java.time.ZoneOffset.ofHours(-12)));
        Reminders.Entry e = new Reminders.Entry("k", "movie", "X", 2026, 1, ceilingMidnight, 0);
        assertFalse(e.released(System.currentTimeMillis()));
    }

    // ---- decoded NaN scroll offsets read as the start ------------------------------------------------------

    @Test public void decodedNaNScrollReadsAsTheStart() {
        // PositionMemory.decode reads its offsets with Float.parseFloat, which
        // accepts the "NaN" spelling encode() never writes (scroll offsets
        // are finite). Math.max/Math.min propagate NaN, so a NaN offset passed
        // both scroll clamps untouched and landed in the shelf glides;
        // Infinity already clamped to the far end correctly. A non-finite
        // NaN now reads as the start (0), like every other out-of-range
        // offset; finite offsets clamp exactly as before.
        PositionMemory m = PositionMemory.decode("K\t\t0\nE\tmovies\t0\tNaN\t1.5\n");
        assertTrue(Float.isNaN(m.entry("movies").fromY));
        assertEquals(0f, PositionMemory.clampRowScroll(m.entry("movies").fromY, 4), 0f);
        assertEquals(0f, PositionMemory.clampScroll(Float.NaN, 10, 3), 0f);
        assertEquals(2f, PositionMemory.clampScroll(2f, 10, 3), 0f);
        assertEquals(7f, PositionMemory.clampScroll(99f, 10, 3), 0f);
        assertEquals(3f, PositionMemory.clampRowScroll(3f, 4), 0f);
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
