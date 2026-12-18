package com.nareshjagriya.tvtown;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * The relay fail-open contract (#61) against synthetic provider shapes: headers
 * are held until a byte exists, a failure before the first byte redirects the
 * player to the direct provider URL instead of a 200 with an empty EOF (the
 * .30 "VLC is unable to open the MRL"), transient segment failures retry a
 * bounded number of times, and restarted/stalling playlists rejoin or fail open
 * instead of polling forever. No real credentials or URLs: every upstream here
 * is a fake fetcher with invented hosts.
 */
public class LiveRelayFallbackTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static byte[] seg(int length, int marker) {
        byte[] out = new byte[length];
        for (int i = 0; i < length; i++) out[i] = i % 188 == 0 ? (byte) 0x47 : (byte) marker;
        return out;
    }

    private static String mediaPlaylist(long firstSeq, int count, boolean endList) {
        StringBuilder s = new StringBuilder("#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:" + firstSeq + "\n");
        for (int i = 0; i < count; i++)
            s.append("#EXTINF:2.0,\nseg").append(firstSeq + i).append(".ts\n");
        if (endList) s.append("#EXT-X-ENDLIST\n");
        return s.toString();
    }

    /** A scripted fetcher. Playlist calls are counted; segment failures can be scripted. */
    private static final class FakeUpstream implements LiveRelay.Fetcher {
        final Map<String, byte[]> segments = new ConcurrentHashMap<>();
        final AtomicInteger playlistFetches = new AtomicInteger();
        final AtomicInteger segmentFetches = new AtomicInteger();
        volatile String firstPlaylist;
        volatile String laterPlaylist;
        volatile int failFirstSegmentFetches;
        volatile boolean failAllSegments;
        volatile long firstPlaylistDelayMs;
        volatile String landedUrl;

        @Override public byte[] fetch(String url) throws IOException {
            if (url.endsWith(".m3u8")) {
                int n = playlistFetches.incrementAndGet();
                if (n <= 1 && firstPlaylistDelayMs > 0) {
                    try { Thread.sleep(firstPlaylistDelayMs); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("interrupted"); }
                }
                String text = n <= 1 || laterPlaylist == null ? firstPlaylist : laterPlaylist;
                if (text == null) throw new IOException("no playlist scripted for " + url);
                return text.getBytes(StandardCharsets.UTF_8);
            }
            int call = segmentFetches.incrementAndGet();
            if (failAllSegments || call <= failFirstSegmentFetches) throw new IOException("panel segment error");
            String name = url.substring(url.lastIndexOf('/') + 1);
            byte[] body = segments.get(name);
            if (body == null) throw new IOException("no segment " + name + " at " + url);
            return body;
        }

        @Override public String resolvedUrl(String requested) {
            return landedUrl != null ? landedUrl : requested;
        }
    }

    private static int portOf(LiveRelay relay) {
        String url = relay.url();
        int colon = url.lastIndexOf(':');
        int slash = url.indexOf('/', colon);
        return Integer.parseInt(url.substring(colon + 1, slash));
    }

    private static String pathOf(LiveRelay relay) {
        String url = relay.url();
        return url.substring(url.indexOf('/', url.indexOf("://") + 3));
    }

    private static void awaitEdge(LiveRelay relay, long atLeast, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (relay.edgeOffset() >= atLeast) return;
            Thread.sleep(25);
        }
        fail("relay window never reached " + atLeast + " bytes (at " + relay.edgeOffset() + ")");
    }

    private static void awaitFailed(LiveRelay relay, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (relay.failed()) return;
            Thread.sleep(25);
        }
        fail("relay never failed within " + timeoutMs + "ms");
    }

    /** Reads a relay response head and up to maxBody body bytes; returns {head, body}. */
    private static byte[][] rawGet(int port, String path, String range, int maxBody, long timeoutMs) throws Exception {
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(15_000);
            OutputStream out = s.getOutputStream();
            out.write(("GET " + path + " HTTP/1.1\r\nHost: 127.0.0.1\r\n"
                    + (range == null ? "" : "Range: bytes=" + range + "\r\n")
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            InputStream in = s.getInputStream();
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            boolean inBody = false;
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (body.size() < maxBody && System.currentTimeMillis() < deadline) {
                int n;
                try { n = in.read(buf); } catch (java.net.SocketTimeoutException e) { break; }
                if (n < 0) break;
                if (!inBody) {
                    head.write(buf, 0, n);
                    byte[] h = head.toByteArray();
                    int at = -1;
                    for (int i = 0; i + 3 < h.length; i++)
                        if (h[i] == '\r' && h[i + 1] == '\n' && h[i + 2] == '\r' && h[i + 3] == '\n') { at = i + 4; break; }
                    if (at >= 0) {
                        body.write(h, at, h.length - at);
                        inBody = true;
                        head.reset();
                        head.write(h, 0, at);
                    }
                } else {
                    body.write(buf, 0, n);
                }
            }
            return new byte[][]{head.toByteArray(), body.toByteArray()};
        }
    }

    @Test public void segmentFailureBeforeAnyByteRedirectsToDirect() throws Exception {
        FakeUpstream up = new FakeUpstream();
        up.firstPlaylist = mediaPlaylist(0, 2, false);
        up.failAllSegments = true;
        String upstream = "http://up/live/1.m3u8";
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1 << 20, upstream, up)) {
            relay.start();
            awaitFailed(relay, 20_000);
            assertEquals(LiveRelay.UNAVAILABLE, relay.failureText());
            assertTrue("segment retries are bounded (3 attempts, one segment)",
                    up.segmentFetches.get() <= 3);
            byte[][] res = rawGet(portOf(relay), pathOf(relay), null, 16, 5_000);
            String head = new String(res[0], StandardCharsets.UTF_8);
            assertTrue("no fake 200 for a stream that never served a byte: " + head, head.contains("302"));
            assertTrue(head.contains("Location: " + upstream));
            assertEquals(0, res[1].length);
        }
    }

    @Test public void transientSegmentFailuresAreRetriedThenSucceed() throws Exception {
        FakeUpstream up = new FakeUpstream();
        up.segments.put("seg0.ts", seg(2_000, 5));
        up.segments.put("seg1.ts", seg(2_000, 6));
        up.firstPlaylist = mediaPlaylist(0, 2, true);
        up.failFirstSegmentFetches = 2;   // the panel hiccups twice, then serves
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1 << 20, "http://up/live/1.m3u8", up)) {
            relay.start();
            awaitEdge(relay, 4_000, 15_000);
            assertTrue("retried past the transient failures", up.segmentFetches.get() >= 3);
            assertFalse(relay.failed());
            byte[] expected = new byte[4_000];
            System.arraycopy(seg(2_000, 5), 0, expected, 0, 2_000);
            System.arraycopy(seg(2_000, 6), 0, expected, 2_000, 2_000);
            byte[][] res = rawGet(portOf(relay), pathOf(relay), null, 4_000, 10_000);
            assertArrayEquals(expected, res[1]);
        }
    }

    @Test public void plainFailureBeforeAnyByteRedirectsToDirect() throws Exception {
        String upstream = "http://up/live/9.ts";
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1 << 20,
                () -> { throw new IOException("upstream down"); }, upstream)) {
            relay.start();
            awaitFailed(relay, 10_000);
            byte[][] res = rawGet(portOf(relay), pathOf(relay), null, 16, 5_000);
            String head = new String(res[0], StandardCharsets.UTF_8);
            assertTrue(head.contains("302"));
            assertTrue(head.contains("Location: " + upstream));
        }
    }

    @Test public void headersAreHeldUntilTheFirstByteExists() throws Exception {
        FakeUpstream up = new FakeUpstream();
        up.segments.put("seg0.ts", seg(2_000, 7));
        up.segments.put("seg1.ts", seg(2_000, 8));
        up.firstPlaylist = mediaPlaylist(0, 2, false);
        up.firstPlaylistDelayMs = 1_500;   // a slow panel: the player must not get a 200 into silence
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1 << 20, "http://up/live/1.m3u8", up)) {
            relay.start();
            try (Socket s = new Socket("127.0.0.1", portOf(relay))) {
                s.setSoTimeout(15_000);
                OutputStream out = s.getOutputStream();
                long sentAt = System.currentTimeMillis();
                out.write(("GET " + pathOf(relay) + " HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n")
                        .getBytes(StandardCharsets.UTF_8));
                out.flush();
                int first = s.getInputStream().read();
                long waited = System.currentTimeMillis() - sentAt;
                assertTrue("first response byte waited for the upstream (" + waited + "ms)", waited >= 1_200);
                assertEquals('H', first);
            }
            awaitEdge(relay, 4_000, 10_000);
            assertFalse(relay.failed());
        }
    }

    @Test public void openEndedRangeGetsA200FullStream() throws Exception {
        byte[] upstream = seg(5_000, 3);
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1 << 20,
                () -> new java.io.ByteArrayInputStream(upstream), "http://up/live/9.ts")) {
            relay.start();
            awaitEdge(relay, upstream.length, 10_000);
            byte[][] res = rawGet(portOf(relay), pathOf(relay), "0-", upstream.length, 10_000);
            String head = new String(res[0], StandardCharsets.UTF_8);
            assertTrue(head.contains("200 OK"));
            assertFalse("no promised range end for a live stream: " + head, head.contains("Content-Range"));
            assertArrayEquals(upstream, res[1]);
        }
    }

    @Test public void restartedSequenceRejoinsAtTheLiveEdge() throws Exception {
        FakeUpstream up = new FakeUpstream();
        up.segments.put("seg12.ts", seg(2_000, 12));
        up.segments.put("seg13.ts", seg(2_000, 13));
        up.segments.put("r1.ts", seg(1_500, 21));
        up.segments.put("r2.ts", seg(1_500, 22));
        up.firstPlaylist = mediaPlaylist(10, 4, false);   // 10..13: fresh join takes 12,13
        up.laterPlaylist = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:0\n"
                + "#EXTINF:2.0,\nr0.ts\n#EXTINF:2.0,\nr1.ts\n#EXTINF:2.0,\nr2.ts\n";   // panel restarted at 0
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1 << 20, "http://up/live/1.m3u8", up)) {
            relay.start();
            awaitEdge(relay, 4_000 + 3_000, 15_000);
            assertFalse(relay.failed());
            byte[] expected = new byte[7_000];
            System.arraycopy(seg(2_000, 12), 0, expected, 0, 2_000);
            System.arraycopy(seg(2_000, 13), 0, expected, 2_000, 2_000);
            System.arraycopy(seg(1_500, 21), 0, expected, 4_000, 1_500);
            System.arraycopy(seg(1_500, 22), 0, expected, 5_500, 1_500);
            byte[][] res = rawGet(portOf(relay), pathOf(relay), null, 7_000, 10_000);
            assertArrayEquals("restarted numbers rejoin instead of starving", expected,
                    Arrays.copyOf(res[1], 7_000));
        }
    }

    @Test public void emptyPlaylistStallFailsOpenToDirect() throws Exception {
        FakeUpstream up = new FakeUpstream();
        up.firstPlaylist = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:5\n";   // never a segment
        String upstream = "http://up/live/1.m3u8";
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1 << 20, upstream, up)) {
            relay.start();
            awaitFailed(relay, 25_000);
            assertEquals(LiveRelay.UNAVAILABLE, relay.failureText());
            byte[][] res = rawGet(portOf(relay), pathOf(relay), null, 16, 5_000);
            String head = new String(res[0], StandardCharsets.UTF_8);
            assertTrue(head.contains("302"));
            assertTrue(head.contains("Location: " + upstream));
        }
    }

    @Test public void redirectedPlaylistBaseIsActuallyUsedForSegments() throws Exception {
        final String[] requested = new String[1];
        LiveRelay.Fetcher fetcher = new LiveRelay.Fetcher() {
            @Override public byte[] fetch(String url) throws IOException {
                if (url.endsWith(".m3u8")) {
                    return ("#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:1\n"
                            + "#EXTINF:2.0,\nseg1.ts\n#EXT-X-ENDLIST\n").getBytes(StandardCharsets.UTF_8);
                }
                requested[0] = url;
                if (!"http://cdn/tok/abc/seg1.ts".equals(url)) throw new IOException("wrong base: " + url);
                return seg(2_000, 32);
            }
            @Override public String resolvedUrl(String requestedUrl) {
                return "http://cdn/tok/abc/index.m3u8";
            }
        };
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1 << 20, "http://up/live/1.m3u8", fetcher)) {
            relay.start();
            awaitEdge(relay, 2_000, 10_000);
            assertEquals("http://cdn/tok/abc/seg1.ts", requested[0]);
            assertFalse(relay.failed());
        }
    }

    @Test public void byteRangeSegmentsAreSlicedFromTheirDocument() throws Exception {
        byte[] file = new byte[200];
        for (int i = 0; i < file.length; i++) file[i] = (byte) i;
        FakeUpstream up = new FakeUpstream();
        up.segments.put("file.ts", file);
        up.firstPlaylist = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:0\n"
                + "#EXTINF:2.0,\n#EXT-X-BYTERANGE:100@0\nfile.ts\n"
                + "#EXTINF:2.0,\n#EXT-X-BYTERANGE:100\nfile.ts\n"
                + "#EXT-X-ENDLIST\n";
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1 << 20, "http://up/live/1.m3u8", up)) {
            relay.start();
            awaitEdge(relay, 200, 10_000);
            assertFalse(relay.failed());
            byte[][] res = rawGet(portOf(relay), pathOf(relay), null, 200, 10_000);
            assertArrayEquals("the two ranges slice the one document in order", file, res[1]);
        }
    }
}
