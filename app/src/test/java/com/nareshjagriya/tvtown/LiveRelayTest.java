package com.nareshjagriya.tvtown;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class LiveRelayTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    /** TS-packet-shaped bytes: 0x47 sync every 188 bytes. */
    private static byte[] tsBytes(int length) {
        byte[] out = new byte[length];
        for (int i = 0; i < length; i++) out[i] = i % 188 == 0 ? (byte) 0x47 : (byte) (i % 251);
        return out;
    }

    private static int portOf(LiveRelay relay) {
        String url = relay.url();
        int colon = url.lastIndexOf(':');
        int slash = url.indexOf('/', colon);
        return Integer.parseInt(url.substring(colon + 1, slash));
    }

    private static byte[] httpGet(int port, String pathAndQuery, String range) throws Exception {
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(10_000);
            OutputStream out = s.getOutputStream();
            String req = "GET " + pathAndQuery + " HTTP/1.1\r\nHost: 127.0.0.1\r\n"
                    + (range == null ? "" : "Range: bytes=" + range + "\r\n") + "Connection: close\r\n\r\n";
            out.write(req.getBytes(StandardCharsets.UTF_8));
            out.flush();
            InputStream in = s.getInputStream();
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) all.write(buf, 0, n);
            byte[] raw = all.toByteArray();
            int headEnd = -1;
            for (int i = 0; i + 3 < raw.length; i++)
                if (raw[i] == '\r' && raw[i + 1] == '\n' && raw[i + 2] == '\r' && raw[i + 3] == '\n') { headEnd = i + 4; break; }
            assertTrue("response has headers", headEnd > 0);
            return Arrays.copyOfRange(raw, headEnd, raw.length);
        }
    }

    private static String pathOf(LiveRelay relay, String query) {
        String url = relay.url();
        return url.substring(url.indexOf('/', url.indexOf("://") + 3)) + query;
    }

    @Test public void sequentialClientReceivesWholeUpstreamOnce() throws Exception {
        byte[] upstream = tsBytes(50_000);
        AtomicInteger opens = new AtomicInteger();
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1 << 20, () -> {
            opens.incrementAndGet();
            return new ByteArrayInputStream(upstream);
        })) {
            relay.start();
            byte[] got = httpGet(portOf(relay), pathOf(relay, ""), null);
            assertArrayEquals(upstream, got);
            assertEquals("exactly one provider connection", 1, opens.get());
        }
    }

    @Test public void rangeRequestServesExactBytes() throws Exception {
        byte[] upstream = tsBytes(20_000);
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1 << 20, () -> new ByteArrayInputStream(upstream))) {
            relay.start();
            // Warm the window first with a full read.
            assertArrayEquals(upstream, httpGet(portOf(relay), pathOf(relay, ""), null));
            byte[] part = httpGet(portOf(relay), pathOf(relay, ""), "376-563");
            assertArrayEquals(Arrays.copyOfRange(upstream, 376, 564), part);
        }
    }

    @Test public void pausedClientResumesFromBufferedBytes() throws Exception {
        byte[] upstream = tsBytes(30_000);
        // Slow upstream: first chunk lands, then a pause in delivery.
        InputStream slow = new InputStream() {
            private int pos = 0;
            private boolean slept = false;
            @Override public int read(byte[] b, int off, int len) {
                if (pos >= upstream.length) return -1;
                if (!slept && pos >= 5_000) {
                    slept = true;
                    try { Thread.sleep(600); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                }
                int n = Math.min(len, Math.min(2_000, upstream.length - pos));
                System.arraycopy(upstream, pos, b, off, n);
                pos += n;
                return n;
            }
            @Override public int read() { byte[] one = new byte[1]; return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff; }
        };
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1 << 20, () -> slow)) {
            relay.start();
            try (Socket s = new Socket("127.0.0.1", portOf(relay))) {
                s.setSoTimeout(15_000);
                OutputStream out = s.getOutputStream();
                out.write(("GET " + pathOf(relay, "") + " HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
                InputStream in = s.getInputStream();
                ByteArrayOutputStream all = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                boolean headSkipped = false;
                ByteArrayOutputStream head = new ByteArrayOutputStream();
                int firstBytes = 0;
                // Read a little, pause (upstream keeps buffering into the window), then read the rest.
                while (true) {
                    int n = in.read(buf);
                    if (n < 0) break;
                    if (!headSkipped) {
                        head.write(buf, 0, n);
                        byte[] h = head.toByteArray();
                        int at = -1;
                        for (int i = 0; i + 3 < h.length; i++)
                            if (h[i] == '\r' && h[i + 1] == '\n' && h[i + 2] == '\r' && h[i + 3] == '\n') { at = i + 4; break; }
                        if (at >= 0) {
                            all.write(h, at, h.length - at);
                            headSkipped = true;
                        }
                    } else {
                        all.write(buf, 0, n);
                    }
                    firstBytes += n;
                    if (firstBytes > 6_000) {
                        Thread.sleep(900);   // player paused: relay must keep recording
                        break;
                    }
                }
                int n;
                while ((n = in.read(buf)) >= 0) all.write(buf, 0, n);
                assertArrayEquals("resume continues byte-for-byte where he paused", upstream, all.toByteArray());
            }
        }
    }

    @Test public void capacityEvictsOldBytes() throws Exception {
        byte[] upstream = tsBytes(5_000);
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1_000, () -> new ByteArrayInputStream(upstream))) {
            relay.start();
            byte[] got = httpGet(portOf(relay), pathOf(relay, ""), null);
            assertTrue("bounded by the cap", got.length <= 1_000);
            assertArrayEquals("keeps the newest bytes", Arrays.copyOfRange(upstream, upstream.length - got.length, upstream.length), got);
            assertEquals(4_000, relay.windowStart());
        }
    }

    @Test public void fromOffsetWinsOverRangeHeader() throws Exception {
        // #90 regression: a scrub reload (?from=376) carrying the player's usual
        // "Range: bytes=0-" served from offset 0 — the oldest edge — so every scrub
        // looked dead. ?from= now wins and Range is ignored on such a request.
        byte[] upstream = tsBytes(20_000);
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1 << 20, () -> new ByteArrayInputStream(upstream))) {
            relay.start();
            assertArrayEquals(upstream, httpGet(portOf(relay), pathOf(relay, ""), null));   // warm the window
            byte[] got = httpGet(portOf(relay), pathOf(relay, "?from=376"), "0-");
            assertArrayEquals("scrub target wins over Range: bytes=0-",
                    Arrays.copyOfRange(upstream, 376, upstream.length), got);
            // Even a bounded Range is ignored on a ?from= request: close-delimited
            // from the from-offset, never a 206 slice from 0.
            byte[] bounded = httpGet(portOf(relay), pathOf(relay, "?from=376"), "0-563");
            assertArrayEquals(Arrays.copyOfRange(upstream, 376, upstream.length), bounded);
        }
    }

    @Test public void fromEdgeWinsOverRangeHeader() throws Exception {
        // #90 regression: ?from=edge (jump/reload at the live edge) with Range:
        // bytes=0- must serve from the live-edge margin, not from offset 0.
        byte[] upstream = tsBytes(5_000_000);
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 8 << 20, () -> new ByteArrayInputStream(upstream))) {
            relay.start();
            assertArrayEquals(upstream, httpGet(portOf(relay), pathOf(relay, ""), null));   // warm the window
            byte[] got = httpGet(portOf(relay), pathOf(relay, "?from=edge"), "0-");
            assertTrue("edge join drops the first margin of the window", got.length < upstream.length);
            assertTrue("serves the last 4 MiB margin, got " + got.length,
                    got.length > 4 * 1024 * 1024 - 376 && got.length <= 4 * 1024 * 1024);
            assertArrayEquals("the retained tail, aligned forward",
                    Arrays.copyOfRange(upstream, upstream.length - got.length, upstream.length), got);
        }
    }

    /** Reads response headers byte-by-byte off a buffered stream; body stays buffered. */
    private static void readHeaders(java.io.BufferedInputStream in) throws Exception {
        int matched = 0;
        for (int c; (c = in.read()) >= 0; ) {
            if (c == "\r\n\r\n".charAt(matched)) { if (++matched == 4) return; }
            else matched = c == '\r' ? 1 : 0;
        }
        fail("stream ended inside headers");
    }

    private static int readN(InputStream in, int want) throws Exception {
        byte[] buf = new byte[4096];
        int got = 0;
        while (got < want) {
            int n = in.read(buf, 0, Math.min(buf.length, want - got));
            if (n < 0) break;
            got += n;
        }
        return got;
    }

    @Test public void onlyTheNewestConnectionMovesServedOffset() throws Exception {
        // #90 regression: after a scrub reload the old connection kept overwriting
        // clientOffset with its stale position, so the playing line and the next
        // scrub computed from the wrong place. Only the newest connection reports.
        byte[] upstream = tsBytes(30_000);
        InputStream paced = new InputStream() {
            private int pos = 0;
            @Override public int read(byte[] b, int off, int len) {
                if (pos >= upstream.length) return -1;
                if (pos > 0) {
                    try { Thread.sleep(120); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                }
                int n = Math.min(len, Math.min(2_000, upstream.length - pos));
                System.arraycopy(upstream, pos, b, off, n);
                pos += n;
                return n;
            }
            @Override public int read() { byte[] one = new byte[1]; return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff; }
        };
        try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1 << 20, () -> paced)) {
            relay.start();
            int port = portOf(relay);

            Socket a = new Socket("127.0.0.1", port);
            a.setSoTimeout(15_000);
            a.getOutputStream().write(("GET " + pathOf(relay, "?from=0") + " HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            a.getOutputStream().flush();
            java.io.BufferedInputStream ain = new java.io.BufferedInputStream(a.getInputStream());
            readHeaders(ain);
            int aBody = readN(ain, 4_000);
            assertEquals(4_000, aBody);
            long deadline = System.currentTimeMillis() + 10_000;
            while (relay.servedOffset() <= 0 && System.currentTimeMillis() < deadline) Thread.sleep(50);
            assertTrue("the first connection reports position", relay.servedOffset() > 0);

            // Scrub reload: connection B from 12000 becomes the newest reporter.
            Socket b = new Socket("127.0.0.1", port);
            b.setSoTimeout(15_000);
            b.getOutputStream().write(("GET " + pathOf(relay, "?from=12000") + " HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            b.getOutputStream().flush();
            java.io.BufferedInputStream bin = new java.io.BufferedInputStream(b.getInputStream());
            readHeaders(bin);
            assertEquals(2_000, readN(bin, 2_000));
            deadline = System.currentTimeMillis() + 10_000;
            while (relay.servedOffset() <= 12_000 && System.currentTimeMillis() < deadline) Thread.sleep(50);
            assertTrue("the newest connection reports its scrub position", relay.servedOffset() > 12_000);

            b.close();            // the scrubbed-to connection goes away mid-stream
            Thread.sleep(900);    // its serving loop fails its next write(s) and exits
            long settled = relay.servedOffset();
            assertTrue("newest connection stopped mid-stream", settled < upstream.length);

            // The old connection now streams to the very end. Its bytes still arrive,
            // but it must never move the reported position again.
            int extra = 0;
            byte[] buf = new byte[8192];
            int n;
            while ((n = ain.read(buf)) >= 0) extra += n;
            a.close();
            assertEquals("old connection still served every byte", upstream.length, aBody + extra);
            assertEquals("only the newest connection moved servedOffset()", settled, relay.servedOffset());
        }
    }

    @Test public void hlsDetectedByExtensionAndPinSecretLegacyIsDetected() {
        assertTrue(LiveRelay.isHls("http://srv/live/u/p/1.m3u8"));
        assertTrue(LiveRelay.isHls("http://srv/live/u/p/1.M3U8?token=x"));
        assertFalse(LiveRelay.isHls("http://srv/live/u/p/1.ts"));
        assertFalse(LiveRelay.isHls(null));
        assertTrue(PinSecret.isLegacy("c2FsdA==.aGFzaA=="));
        // #118: an A. body only reads as set when it decodes to 16/32 bytes; short bodies migrate.
        assertFalse(PinSecret.isLegacy("A.AAAAAAAAAAAAAAAAAAAAAA==.AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="));
        assertTrue(PinSecret.isLegacy("A.c2FsdA==.aGFzaA=="));
        assertFalse(PinSecret.isLegacy(null));
        assertFalse(PinSecret.isLegacy(""));
    }

    @Test public void subtitleStyleEngineComparison() {
        SubtitleStyle a = new SubtitleStyle(SubtitleStyle.LARGE, true);
        assertTrue(a.sameEngine(new SubtitleStyle(SubtitleStyle.LARGE, true)));
        assertFalse(a.sameEngine(new SubtitleStyle(SubtitleStyle.NORMAL, true)));
        assertFalse(a.sameEngine(new SubtitleStyle(SubtitleStyle.LARGE, false)));
        assertFalse(a.sameEngine(null));
    }
}
