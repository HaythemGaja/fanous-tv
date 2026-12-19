package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 1.3-iptv.89 (#145): the perfecting pass 34 — fresh eyes over the whole app.
 * Pins: the kept-pictures reader stops at the writers' bound (Photos.space
 * keeps at most 24, Photos.world at most 21); a panel listing timestamp past
 * the long ceiling's seconds form reads as no instant instead of wrapping
 * into a bogus positive epoch ms and landing a row. Findings are in the
 * CHANGELOG #145 entry.
 */
public class Iptv89Test {

    // ---- the kept-pictures reader caps at the writers' bound --------------------------------

    @Test public void keptPicturesReadCappedAtTheWriterBound() throws Exception {
        // Photos.space never keeps more than 24 pictures and Photos.world
        // never more than 21, but kept() built the whole stored array back
        // however many entries it carried. The reader now stops at 24, the
        // larger writer bound, exactly as the film-pictures reader stops at
        // TvTownDream.MAX_PICTURES (#144). A tracking-tail row still skips
        // without counting toward the bound, and a damaged row still ends
        // the read with the pieces kept so far, as before. (The photos file
        // is not backup-carried — stated in the changelog; the mirror is
        // capped regardless, as its sibling readers are.)
        StringBuilder kept = new StringBuilder("[");
        for (int i = 0; i < 30; i++) {
            if (i > 0) kept.append(',');
            kept.append("{\"u\":\"https://example.test/p").append(i).append(".jpg\",\"n\":\"T").append(i).append("\"}");
        }
        kept.append(']');
        java.util.List<String[]> pics = Photos.parseKept(kept.toString());
        assertEquals(24, pics.size());
        assertEquals("https://example.test/p0.jpg", pics.get(0)[0]);
        assertEquals("https://example.test/p23.jpg", pics.get(23)[0]);
        StringBuilder tailed = new StringBuilder("[");
        for (int i = 0; i < 30; i++) {
            if (i > 0) tailed.append(',');
            tailed.append("{\"u\":\"https://example.test/p").append(i).append(i < 6 ? ".jpg?utm_source=x" : ".jpg")
                    .append("\",\"n\":\"T").append(i).append("\"}");
        }
        tailed.append(']');
        java.util.List<String[]> untailed = Photos.parseKept(tailed.toString());
        assertEquals(24, untailed.size());
        assertEquals("https://example.test/p6.jpg", untailed.get(0)[0]);
        assertEquals(1, Photos.parseKept(
                "[{\"u\":\"a.jpg\",\"n\":\"A\"},{\"x\":1},{\"u\":\"b.jpg\",\"n\":\"B\"}]").size());
        assertEquals(2, Photos.parseKept(
                "[{\"u\":\"a.jpg\",\"n\":\"A\"},{\"u\":\"b.jpg\",\"n\":\"B\"}]").size());
    }

    // ---- a panel listing timestamp past the ceiling wraps no row into landing ------------------

    @Test public void craftedListingTimestampPastTheCeilingReadsAsNoInstant() {
        // importListings converted panel seconds with a raw * 1000. Past
        // Long.MAX_VALUE/1000 the product wraps: at 2e16 seconds it wraps
        // back to a positive 1.55e18 ms, so a crafted row (and its equally
        // wrapped stop) passed the start > 0 / end > start landing checks
        // and stored a programme at a year-51000 instant — unlike the
        // XMLTV reader (PlaylistFeed.time), which catches the overflow to
        // 0. The conversion now reads an overflowing seconds value as -1,
        // which the landing checks already skip; real timestamps convert
        // exactly as before.
        long wrapped = 20_000_000_000_000_000L * 1000L;   // the old raw multiply, wrapping
        assertTrue(wrapped > 0);
        assertEquals(-1L, GuideData.epochMsFromSeconds(20_000_000_000_000_000L));
        assertEquals(-1L, GuideData.epochMsFromSeconds(-30_000_000_000_000_000L));   // a deep negative wraps positive the same way
        assertEquals(-1L, GuideData.epochMsFromSeconds(Long.MAX_VALUE / 1000L + 1L));
        assertEquals(1_700_000_000_000L, GuideData.epochMsFromSeconds(1_700_000_000L));
        assertEquals((Long.MAX_VALUE / 1000L) * 1000L,
                GuideData.epochMsFromSeconds(Long.MAX_VALUE / 1000L));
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
