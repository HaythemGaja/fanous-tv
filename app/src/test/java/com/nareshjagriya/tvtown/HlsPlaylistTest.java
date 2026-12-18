package com.nareshjagriya.tvtown;

import org.junit.Test;

import static org.junit.Assert.*;

public class HlsPlaylistTest {

    private static final String BASE = "http://srv/live/user/pass/7.m3u8";

    @Test public void mediaPlaylistCarriesSequencedSegments() {
        String text = "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXT-X-MEDIA-SEQUENCE:42\n"
                + "#EXTINF:6.006,\nseg42.ts\n#EXTINF:5.5,\nseg43.ts\n#EXTINF:6.0,\nhttp://cdn/x/seg44.ts\n";
        HlsPlaylist.Parsed p = HlsPlaylist.parse(text, BASE);
        assertFalse(p.master);
        assertFalse(p.encrypted);
        assertFalse(p.hasMap);
        assertFalse(p.endList);
        assertEquals(6.0, p.targetDuration, 0.001);
        assertEquals(42, p.mediaSequence);
        assertEquals(3, p.segments.size());
        assertEquals(42, p.segments.get(0).sequence);
        assertEquals(43, p.segments.get(1).sequence);
        assertEquals(44, p.segments.get(2).sequence);
        assertEquals("http://srv/live/user/pass/seg42.ts", p.segments.get(0).uri);
        assertEquals("http://cdn/x/seg44.ts", p.segments.get(2).uri);
        assertEquals(5.5, p.segments.get(1).duration, 0.001);
    }

    @Test public void masterPlaylistHandsOverFirstVariant() {
        String text = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nlow/index.m3u8\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=2000000\nhi/index.m3u8\n";
        HlsPlaylist.Parsed p = HlsPlaylist.parse(text, "http://srv/live/1.m3u8");
        assertTrue(p.master);
        assertEquals("http://srv/live/low/index.m3u8", p.variantUri);
    }

    @Test public void encryptedAndMapPlaylistsAreMarkedUnsupported() {
        HlsPlaylist.Parsed key = HlsPlaylist.parse(
                "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"k\"\n#EXTINF:6,\na.ts\n", BASE);
        assertTrue(key.encrypted);
        HlsPlaylist.Parsed none = HlsPlaylist.parse(
                "#EXTM3U\n#EXT-X-KEY:METHOD=NONE\n#EXTINF:6,\na.ts\n", BASE);
        assertFalse(none.encrypted);
        HlsPlaylist.Parsed map = HlsPlaylist.parse(
                "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:6,\na.m4s\n", BASE);
        assertTrue(map.hasMap);
    }

    @Test public void endListAndJunkParseSafely() {
        HlsPlaylist.Parsed done = HlsPlaylist.parse("#EXTM3U\n#EXTINF:6,\na.ts\n#EXT-X-ENDLIST\n", BASE);
        assertTrue(done.endList);
        assertEquals(1, done.segments.size());
        assertEquals(0, done.segments.get(0).sequence);
        HlsPlaylist.Parsed junk = HlsPlaylist.parse("not a playlist", BASE);
        assertTrue(junk.segments.isEmpty());
        assertFalse(HlsPlaylist.isPlaylist("not a playlist"));
        assertTrue(HlsPlaylist.isPlaylist("#EXTM3U\n"));
        assertTrue(HlsPlaylist.parse(null, BASE).segments.isEmpty());
    }

    @Test public void pollPaceIsBounded() {
        assertEquals(800, HlsPlaylist.pollMs(0));
        assertEquals(1_000, HlsPlaylist.pollMs(2));
        assertEquals(3_000, HlsPlaylist.pollMs(60));
    }

    @Test public void bomBeforeTheHeaderStillParses() {
        // A panel that serves a UTF-8 BOM first must not parse as an empty playlist (#61).
        HlsPlaylist.Parsed p = HlsPlaylist.parse("\uFEFF#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:7\n#EXTINF:6,\na.ts\n", BASE);
        assertEquals(1, p.segments.size());
        assertEquals(7, p.segments.get(0).sequence);
    }

    @Test public void byteRangesCarryOffsetLengthAndContinuation() {
        String text = "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:0\n"
                + "#EXTINF:6,\n#EXT-X-BYTERANGE:100@50\nfile.ts\n"
                + "#EXTINF:6,\n#EXT-X-BYTERANGE:80\nfile.ts\n"
                + "#EXTINF:6,\n#EXT-X-BYTERANGE:10\nhttp://cdn/other.ts\n";
        HlsPlaylist.Parsed p = HlsPlaylist.parse(text, BASE);
        assertEquals(3, p.segments.size());
        assertEquals(100, p.segments.get(0).byteLength);
        assertEquals(50, p.segments.get(0).byteOffset);
        assertEquals(80, p.segments.get(1).byteLength);
        assertEquals(150, p.segments.get(1).byteOffset);   // continues the same document
        assertEquals(0, p.segments.get(2).byteOffset);     // a new document starts at its head
        HlsPlaylist.Parsed plain = HlsPlaylist.parse("#EXTM3U\n#EXTINF:6,\na.ts\n", BASE);
        assertEquals(-1, plain.segments.get(0).byteLength);
    }

    @Test public void relativeResolutionKeepsProviderPath() {
        // Xtream segment names are bare files beside the playlist; the
        // credentials stay in the base path the provider issued.
        assertEquals("http://srv/live/u/p/seg1.ts",
                HlsPlaylist.resolve("http://srv/live/u/p/9.m3u8", "seg1.ts"));
        assertEquals("http://srv/live/u/p/seg1.ts",
                HlsPlaylist.resolve("http://srv/live/u/p/9.m3u8?x=1", "seg1.ts"));
    }
}
