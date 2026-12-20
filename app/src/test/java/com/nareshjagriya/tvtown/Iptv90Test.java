package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 1.3-iptv.90 (#146): the perfecting pass 35 — fresh eyes over the whole app.
 * Pins: the screensaver-kind reader honours the writer's 0..4 set
 * (setKind stores floorMod 5; the reader returned any stored int raw);
 * a panel catch-up row past the long ceiling's seconds form cannot
 * adjudicate the requested slot by wrapping into it (the raw *1000
 * #145 fixed in the guide reader, still live in archiveOffered);
 * a negative HLS media sequence reads as 0 instead of numbering
 * segments below the relay's start. Findings in CHANGELOG #146.
 */
public class Iptv90Test {

    // ---- the screensaver-kind reader honours the writer's set --------------------------------

    @Test public void screensaverKindOutsideTheWritersSetReadsAsTheAbsentDefault() {
        // setKind stores Math.floorMod(k, 5): only 0..4 can be written, and
        // the absent default is pictures ? 1 : 0. kind() returned the stored
        // int raw (the screensaver file is backup-carried, kind as any
        // Integer): 999 read back as a pictures kind that is neither world
        // nor space, and a negative kind fell past every branch in the
        // dream to a plain clock even with film pictures kept. The reader
        // now reads anything outside 0..4 as the absent default, as
        // Aspect.clamp and ChannelOrder.sortMode read theirs.
        assertEquals(0, TvTownDream.clampKind(0, false));
        assertEquals(1, TvTownDream.clampKind(1, false));
        assertEquals(2, TvTownDream.clampKind(2, true));
        assertEquals(3, TvTownDream.clampKind(3, false));
        assertEquals(4, TvTownDream.clampKind(4, false));
        assertEquals(1, TvTownDream.clampKind(999, true));
        assertEquals(0, TvTownDream.clampKind(999, false));
        assertEquals(0, TvTownDream.clampKind(5, false));
        assertEquals(1, TvTownDream.clampKind(-5, true));
        assertEquals(0, TvTownDream.clampKind(-5, false));
        assertEquals(0, TvTownDream.clampKind(-1, false));
    }

    // ---- a catch-up row past the ceiling cannot wrap into the requested slot ------------------

    @Test public void craftedCatchUpRowPastTheCeilingCannotAdjudicateTheSlot() throws Exception {
        // archiveOffered compared row seconds with a raw * 1000 — the same
        // multiply #145 replaced in GuideData.importListings. At
        // 2305843010913693952 seconds the product wraps to exactly
        // 1700000000000 ms, so a crafted first row adjudicated the slot
        // (and shadowed the real row behind it) instead of being skipped
        // as no instant. The comparison now uses epochMsFromSeconds, as
        // the guide reader does; real rows adjudicate exactly as before.
        long start = 1_700_000_000_000L;
        long crafted = 2_305_843_010_913_693_952L;
        assertEquals(start, crafted * 1000L);   // the wrapping construction, in plain long arithmetic
        assertEquals(-1L, GuideData.epochMsFromSeconds(crafted));
        JSONArray rows = new JSONArray()
                .put(new JSONObject().put("start_timestamp", crafted).put("has_archive", "1"))
                .put(new JSONObject().put("start_timestamp", start / 1000).put("has_archive", "0"));
        assertFalse(IptvPlayback.archiveOffered(rows, start));
        // The untouched shapes: a real row still adjudicates both ways, and
        // no matching row still falls through to offered, as before.
        JSONArray offered = new JSONArray()
                .put(new JSONObject().put("start_timestamp", start / 1000).put("has_archive", "1"));
        assertTrue(IptvPlayback.archiveOffered(offered, start));
        JSONArray refused = new JSONArray()
                .put(new JSONObject().put("start_timestamp", start / 1000).put("has_archive", "0"));
        assertFalse(IptvPlayback.archiveOffered(refused, start));
        assertTrue(IptvPlayback.archiveOffered(null, start));
    }

    // ---- a negative media sequence numbers its segments from zero -----------------------------

    @Test public void negativeMediaSequenceReadsAsZero() {
        // The parser stored a negative EXT-X-MEDIA-SEQUENCE raw (-5) and
        // numbered segments -5, -4, ... — below the relay's lastSeq start
        // (-1), so no segment was ever "fresh": each poll rejoined at the
        // edge and re-appended the same last segments to the buffer. A
        // sequence is a count; a negative one now reads as 0, as the
        // parser's other counts clamp (the ceiling saturates, #140).
        String text = "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:-5\n"
                + "#EXTINF:6,\na.ts\n#EXTINF:6,\nb.ts\n";
        HlsPlaylist.Parsed p = HlsPlaylist.parse(text, "http://srv/live/7.m3u8");
        assertEquals(0, p.mediaSequence);
        assertEquals(2, p.segments.size());
        assertEquals(0, p.segments.get(0).sequence);
        assertEquals(1, p.segments.get(1).sequence);
        // The tag after the segments (the #134 renumber shape) reads the same.
        String late = "#EXTM3U\n#EXTINF:6,\na.ts\n#EXT-X-MEDIA-SEQUENCE:-5\n#EXTINF:6,\nb.ts\n";
        HlsPlaylist.Parsed q = HlsPlaylist.parse(late, "http://srv/live/7.m3u8");
        assertEquals(0, q.mediaSequence);
        assertEquals(0, q.segments.get(0).sequence);
        assertEquals(1, q.segments.get(1).sequence);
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
