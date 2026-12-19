package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 1.3-iptv.79 (#135): the long-session perfecting pass — hours of Live TV,
 * memory growth, relay disk churn, artwork cache bounds. Pins: a paused
 * player's identical 15 s checkpoint no longer rewrites the resume prefs
 * file or bumps the history version; an HLS master-playlist cycle (A lists B,
 * B lists A) fails open to direct play instead of looping at fetch pace
 * forever recording nothing; a hostile BYTERANGE whose end sum overflowed
 * the old bounds check is refused by an overflow-safe fit test. Findings are
 * in the CHANGELOG #135 entry.
 */
public class Iptv79Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    // ---- a paused checkpoint that changes nothing writes nothing --------------------------

    @Test public void pausedCheckpointSkipsIdenticalSave() throws Exception {
        // The pure rule: same position and same duration as the held record is no save;
        // anything else (playing on, a seek, a duration learned late) still saves.
        assertFalse(IptvProgress.saveChanged(60_000, 3_600_000, 60_000, 3_600_000));
        assertFalse(IptvProgress.saveChanged(60_000, 0, 60_000, 0));
        assertTrue(IptvProgress.saveChanged(60_000, 3_600_000, 75_000, 3_600_000));   // played on 15 s
        assertTrue(IptvProgress.saveChanged(60_000, 3_600_000, 30_000, 3_600_000));   // seeked back
        assertTrue(IptvProgress.saveChanged(60_000, 0, 60_000, 3_600_000));           // duration learned
        assertTrue(IptvProgress.saveChanged(0, 0, 60_000, 3_600_000));                // first save of a fresh record
        assertTrue(IptvProgress.saveChanged(60_000, 3_600_000, 60_000, -1));          // -1 clamps to 0, which differs from the held duration
        assertFalse(IptvProgress.saveChanged(60_000, 0, 60_000, -5));                 // both clamp to 0: identical
        // Source shape: save() returns before the prefs write and the version bump when
        // nothing changed, so a paused-for-hours player churns no disk and no rebuilds.
        String progress = source("IptvProgress.java");
        int guard = progress.indexOf("if (!saveChanged(position, duration, pos, dur)) return;");
        int write = progress.indexOf("prefs(c).edit().putString(key(),json().toString()).apply();");
        int bump = progress.indexOf("historyVersion.incrementAndGet();", progress.indexOf("void save("));
        assertTrue(guard > 0 && write > guard && bump > guard);
    }

    // ---- an HLS master cycle fails open instead of looping forever -------------------------

    private static LiveRelay.Fetcher fakeFetcher(java.util.Map<String, byte[]> docs) {
        return url -> {
            byte[] body = docs.get(url);
            if (body == null) throw new IOException("unknown " + url);
            return body;
        };
    }

    private static byte[] utf8(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    @Test public void hlsMasterCycleFailsOpen() throws Exception {
        File dir = Files.createTempDirectory("fanous-relay-cycle").toFile();
        String a = "http://srv/a.m3u8", b = "http://srv/b.m3u8";
        java.util.Map<String, byte[]> docs = new java.util.HashMap<>();
        docs.put(a, utf8("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nb.m3u8\n"));
        docs.put(b, utf8("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\na.m3u8\n"));
        LiveRelay relay = new LiveRelay(dir, 4 * 1024 * 1024, a, fakeFetcher(docs));
        relay.start();
        try {
            long deadline = System.currentTimeMillis() + 10_000;
            while (!relay.failed() && System.currentTimeMillis() < deadline) Thread.sleep(25);
            assertTrue("master cycle must fail open, not loop forever", relay.failed());
            assertEquals(LiveRelay.UNAVAILABLE, relay.failureText());
            assertTrue(relay.redirectDirect());
        } finally {
            relay.close();
        }
    }

    @Test public void hlsMasterToMediaStillRelays() throws Exception {
        File dir = Files.createTempDirectory("fanous-relay-media").toFile();
        String master = "http://srv/master.m3u8", media = "http://srv/media.m3u8";
        java.util.Map<String, byte[]> docs = new java.util.HashMap<>();
        docs.put(master, utf8("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nmedia.m3u8\n"));
        docs.put(media, utf8("#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\nseg.ts\n#EXT-X-ENDLIST\n"));
        docs.put("http://srv/seg.ts", new byte[]{0x47, 1, 2, 3, 4, 5, 6, 7});
        LiveRelay relay = new LiveRelay(dir, 4 * 1024 * 1024, master, fakeFetcher(docs));
        relay.start();
        try {
            long deadline = System.currentTimeMillis() + 10_000;
            while (relay.edgeOffset() == 0 && !relay.failed() && System.currentTimeMillis() < deadline) Thread.sleep(25);
            assertFalse(relay.failed());
            assertEquals(8, relay.edgeOffset());
        } finally {
            relay.close();
        }
    }

    // ---- a byte range whose end sum overflows is refused -----------------------------------

    @Test public void byteRangeOverflowRefused() throws Exception {
        assertTrue(LiveRelay.rangeFits(0, 4, 4));
        assertTrue(LiveRelay.rangeFits(2, 2, 4));
        assertTrue(LiveRelay.rangeFits(0, 0, 0));
        assertFalse(LiveRelay.rangeFits(0, 5, 4));                 // length past the body
        assertFalse(LiveRelay.rangeFits(3, 2, 4));                 // end past the body
        assertFalse(LiveRelay.rangeFits(-1, 2, 4));                // negative offset
        assertFalse(LiveRelay.rangeFits(0, -1, 4));                // negative length
        assertFalse(LiveRelay.rangeFits(Long.MAX_VALUE - 10, 100, 4));  // old end-sum wrapped negative and passed
        assertFalse(LiveRelay.rangeFits(0, Long.MAX_VALUE, 4));
        assertFalse(LiveRelay.rangeFits(Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE));
        // Source shape: the fetch path asks rangeFits, and the overflow-prone end-sum is gone.
        String relay = source("LiveRelay.java");
        assertTrue(relay.contains("if (!rangeFits(segment.byteOffset, segment.byteLength, body.length))"));
        assertFalse(relay.contains("long end = segment.byteOffset + segment.byteLength"));
        // The master-hop bound itself: four handovers with no media between them fail open.
        assertTrue(relay.contains("++masterHops > 4"));
        assertTrue(relay.contains("masterHops = 0;"));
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
