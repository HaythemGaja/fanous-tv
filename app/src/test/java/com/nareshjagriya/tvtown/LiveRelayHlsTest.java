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
 * The relay's HLS mode (#52) against a fake upstream: playlist walking,
 * segment order, the one-connection rule, the live-edge join, and the
 * fail-open redirect for playlists that cannot be relayed.
 */
public class LiveRelayHlsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    /** TS-shaped segment bytes, marked so segments stay tellable apart. */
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

    /** A fetcher with a script: playlists by fetch count, segments by name, one-at-a-time proven. */
    private static final class FakeUpstream implements LiveRelay.Fetcher {
        final Map<String, byte[]> segments = new ConcurrentHashMap<>();
        final AtomicInteger playlistFetches = new AtomicInteger();
        final AtomicInteger inFlight = new AtomicInteger();
        final AtomicInteger maxInFlight = new AtomicInteger();
        volatile String firstPlaylist;
        volatile String laterPlaylist;

        @Override public byte[] fetch(String url) throws IOException {
            int now = inFlight.incrementAndGet();
            maxInFlight.accumulateAndGet(now, Math::max);
            try {
                Thread.sleep(25);
                if (url.endsWith(".m3u8")) {
                    int n = playlistFetches.incrementAndGet();
                    String text = n <= 1 || laterPlaylist == null ? firstPlaylist : laterPlaylist;
                    if (text == null) throw new IOException("no playlist scripted for " + url);
                    return text.getBytes(StandardCharsets.UTF_8);
                }
                String name = url.substring(url.lastIndexOf('/') + 1);
                byte[] body = segments.get(name);
                if (body == null) throw new IOException("no segment " + name);
                return body;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            } finally {
                inFlight.decrementAndGet();
            }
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

    /** Reads a relay response head and body; returns {head, body} as strings/bytes via holder arrays. */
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

    @Test public void hlsSegmentsAreAppendedInOrderOneFetchAtATime() throws Exception {
        FakeUpstream up = new FakeUpstream();
        up.segments.put("seg10.ts", seg(2_000, 10));
        up.segments.put("seg11.ts", seg(2_000, 11));
        up.segments.put("seg12.ts", seg(2_000, 12));
        up.segments.put("seg13.ts", seg(2_000, 13));
        up.segments.put("seg14.ts", seg(2_000, 14));
        up.firstPlaylist = mediaPlaylist(10, 4, false);   // 10..13: fresh join takes the last two
        up.laterPlaylist = mediaPlaylist(11, 4, false);   // 11..14: seg14 is new
        String upstream = "http://up/live/1.m3u8";
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1 << 20, upstream, up)) {
            relay.start();
            assertTrue(relay.hls());
            // Join near the live edge, then the next poll appends seg14.
            awaitEdge(relay, 6_000, 10_000);
            assertEquals("never two upstream requests at once", 1, up.maxInFlight.get());
            byte[] expected = new byte[6_000];
            System.arraycopy(seg(2_000, 12), 0, expected, 0, 2_000);
            System.arraycopy(seg(2_000, 13), 0, expected, 2_000, 2_000);
            System.arraycopy(seg(2_000, 14), 0, expected, 4_000, 2_000);
            byte[][] res = rawGet(portOf(relay), pathOf(relay), null, 6_000, 10_000);
            assertTrue(new String(res[0], StandardCharsets.UTF_8).contains("200 OK"));
            assertArrayEquals("window serves seg12..14 in order", expected, res[1]);
            assertFalse(relay.failed());
        }
    }

    @Test public void masterPlaylistHandsOverToVariant() throws Exception {
        FakeUpstream up = new FakeUpstream();
        up.segments.put("seg0.ts", seg(1_500, 1));
        up.segments.put("seg1.ts", seg(1_500, 2));
        up.firstPlaylist = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nv/index.m3u8\n";
        // The variant fetch lands on the same fake: serve segments via the later script.
        up.laterPlaylist = mediaPlaylist(0, 2, true);
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1 << 20, "http://up/live/master.m3u8", up)) {
            relay.start();
            awaitEdge(relay, 3_000, 10_000);
            byte[][] res = rawGet(portOf(relay), pathOf(relay), null, 3_000, 10_000);
            byte[] expected = new byte[3_000];
            System.arraycopy(seg(1_500, 1), 0, expected, 0, 1_500);
            System.arraycopy(seg(1_500, 2), 0, expected, 1_500, 1_500);
            assertArrayEquals(expected, res[1]);
            assertFalse("a variant playlist is not a failure", relay.failed());
        }
    }

    @Test public void encryptedPlaylistRedirectsToDirectPlay() throws Exception {
        FakeUpstream up = new FakeUpstream();
        up.firstPlaylist = "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"k\"\n#EXTINF:2,\nseg0.ts\n";
        String upstream = "http://up/live/enc.m3u8";
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1 << 20, upstream, up)) {
            relay.start();
            long deadline = System.currentTimeMillis() + 10_000;
            while (System.currentTimeMillis() < deadline && !relay.failed()) Thread.sleep(25);
            assertTrue(relay.failed());
            assertTrue(relay.redirectDirect());
            assertTrue(relay.failureText().contains("encrypted"));
            byte[][] res = rawGet(portOf(relay), pathOf(relay), null, 16, 5_000);
            String head = new String(res[0], StandardCharsets.UTF_8);
            assertTrue(head.contains("302"));
            assertTrue("redirects fail-open to the provider URL", head.contains("Location: " + upstream));
        }
    }

    @Test public void rangeResponseCarriesCompleteContentRange() throws Exception {
        byte[] upstream = seg(20_000, 3);
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1 << 20, () -> new java.io.ByteArrayInputStream(upstream))) {
            relay.start();
            byte[][] warm = rawGet(portOf(relay), pathOf(relay), null, upstream.length, 10_000);
            assertEquals(upstream.length, warm[1].length);
            byte[][] res = rawGet(portOf(relay), pathOf(relay), "376-563", 188, 10_000);
            String head = new String(res[0], StandardCharsets.UTF_8);
            assertTrue(head.contains("206"));
            assertTrue("complete byte-range, unknown total as *", head.contains("Content-Range: bytes 376-563/*"));
            assertArrayEquals(Arrays.copyOfRange(upstream, 376, 564), res[1]);
        }
    }
}
