package com.nareshjagriya.tvtown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * 1.3-iptv.114 (#170): perfecting pass 58 — fresh eyes over the whole app.
 * One defect family proved in {@code HlsPlaylist.parse} (the live relay's
 * provider-playlist reader) with the new pins failing on the .113 code
 * first: its five numeric reads called {@code Long.parseLong} /
 * {@code Double.parseDouble} bare, and those value junk forms no valid
 * playlist carries — non-ASCII digits (Arabic-Indic ٤٢ read as 42),
 * a leading sign, and for the doubles NaN, Infinity, hex floats and the
 * f/d suffixes. So a crafted playlist numbered its segments from an
 * invented MEDIA-SEQUENCE base, fetched provider bytes at invented
 * BYTERANGE offsets, and paced its polls from an invented
 * TARGETDURATION, where every twin reader of an untrusted string gates
 * ASCII first ([0-9] regexes, \d patterns, #166's signed-date refusal,
 * #167's year loop, #168's dayMs, #169's STRICT guide reader) and the
 * remaining bare parses read the app's own writes. Each field now reads
 * ASCII decimal only (the RFC 8216 forms, exponent allowed for the
 * durations, finite only); a junk form refuses into the same catch the
 * unparsable form always took (previous value kept, byte range dropped,
 * EXTINF duration 0). A plain valid playlist reads exactly as before.
 * Findings in CHANGELOG #170.
 */
public class Iptv114Pass58Test {

    private static final String BASE = "http://srv/live/u/p/7.m3u8";

    @Test public void junkMediaSequenceRefuses() {
        // Arabic-Indic digits: Long.parseLong valued them as 42 on .113.
        HlsPlaylist.Parsed arabic = HlsPlaylist.parse(
                "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:٤٢\n#EXTINF:6,\na.ts\n", BASE);
        assertEquals(0, arabic.mediaSequence);
        assertEquals(0, arabic.segments.get(0).sequence);
        // A signed base: parseLong valued +42 on .113.
        HlsPlaylist.Parsed signed = HlsPlaylist.parse(
                "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:+42\n#EXTINF:6,\na.ts\n", BASE);
        assertEquals(0, signed.mediaSequence);
        assertEquals(0, signed.segments.get(0).sequence);
    }

    @Test public void junkTargetDurationRefuses() {
        assertEquals(0, HlsPlaylist.parse("#EXTM3U\n#EXT-X-TARGETDURATION:NaN\n#EXTINF:6,\na.ts\n", BASE).targetDuration, 0.001);
        assertEquals(0, HlsPlaylist.parse("#EXTM3U\n#EXT-X-TARGETDURATION:Infinity\n#EXTINF:6,\na.ts\n", BASE).targetDuration, 0.001);
        assertEquals(0, HlsPlaylist.parse("#EXTM3U\n#EXT-X-TARGETDURATION:0x1.8p1\n#EXTINF:6,\na.ts\n", BASE).targetDuration, 0.001);
        assertEquals(0, HlsPlaylist.parse("#EXTM3U\n#EXT-X-TARGETDURATION:6d\n#EXTINF:6,\na.ts\n", BASE).targetDuration, 0.001);
        // The refused pace is the absent-tag pace, bounded as always.
        assertEquals(800, HlsPlaylist.pollMs(HlsPlaylist.parse(
                "#EXTM3U\n#EXT-X-TARGETDURATION:NaN\n#EXTINF:6,\na.ts\n", BASE).targetDuration));
    }

    @Test public void junkByteRangeRefuses() {
        HlsPlaylist.Parsed arabic = HlsPlaylist.parse(
                "#EXTM3U\n#EXTINF:6,\n#EXT-X-BYTERANGE:١٠٠@٥٠\nfile.ts\n", BASE);
        assertEquals(-1, arabic.segments.get(0).byteLength);
        assertEquals(-1, arabic.segments.get(0).byteOffset);
        HlsPlaylist.Parsed signed = HlsPlaylist.parse(
                "#EXTM3U\n#EXTINF:6,\n#EXT-X-BYTERANGE:+100@50\nfile.ts\n", BASE);
        assertEquals(-1, signed.segments.get(0).byteLength);
        assertEquals(-1, signed.segments.get(0).byteOffset);
        // A junk offset refuses the whole tag into the same catch (the length
        // is dropped, as an unparsable offset always dropped it); the settled
        // negative offset below is not junk here — it still reads as no offset.
        HlsPlaylist.Parsed junkOffset = HlsPlaylist.parse(
                "#EXTM3U\n#EXTINF:6,\n#EXT-X-BYTERANGE:100@٥٠\nfile.ts\n", BASE);
        assertEquals(-1, junkOffset.segments.get(0).byteLength);
        assertEquals(-1, junkOffset.segments.get(0).byteOffset);
    }

    @Test public void junkExtinfRefuses() {
        assertEquals(0, HlsPlaylist.parse("#EXTM3U\n#EXTINF:NaN,\na.ts\n", BASE).segments.get(0).duration, 0.001);
        assertEquals(0, HlsPlaylist.parse("#EXTM3U\n#EXTINF:-6,\na.ts\n", BASE).segments.get(0).duration, 0.001);
    }

    @Test public void validPlaylistsStillRead() {
        HlsPlaylist.Parsed p = HlsPlaylist.parse("#EXTM3U\n#EXT-X-TARGETDURATION:6\n"
                + "#EXT-X-MEDIA-SEQUENCE:42\n#EXTINF:6.006,\nseg.ts\n", BASE);
        assertEquals(6.0, p.targetDuration, 0.001);
        assertEquals(42, p.mediaSequence);
        assertEquals(42, p.segments.get(0).sequence);
        assertEquals(6.006, p.segments.get(0).duration, 0.001);
        // A fractional target duration (valued before, valued now) and the
        // negative base the #146 floor already read as 0.
        assertEquals(6.5, HlsPlaylist.parse("#EXTM3U\n#EXT-X-TARGETDURATION:6.5\n#EXTINF:6,\na.ts\n", BASE).targetDuration, 0.001);
        assertEquals(0, HlsPlaylist.parse("#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:-5\n#EXTINF:6,\na.ts\n", BASE).segments.get(0).sequence);
        // A valid byte range still carries its offset and length.
        HlsPlaylist.Parsed range = HlsPlaylist.parse(
                "#EXTM3U\n#EXTINF:6,\n#EXT-X-BYTERANGE:100@50\nfile.ts\n", BASE);
        assertEquals(100, range.segments.get(0).byteLength);
        assertEquals(50, range.segments.get(0).byteOffset);
    }

    private static String readGradle() throws Exception {
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        return null;
    }

    @Test public void versionIsIptv140() throws Exception {
        String gradle = readGradle();
        assertTrue(gradle != null && gradle.contains("versionCode 153"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.143'"));
    }
}
