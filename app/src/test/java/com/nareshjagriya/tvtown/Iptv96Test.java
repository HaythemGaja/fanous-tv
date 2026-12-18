package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * 1.3-iptv.96 (#152): perfecting pass 41 — fresh eyes over the whole app.
 * Pins: the live relay answers a malformed or extreme Range header with the
 * stream itself, never an empty or truncated body (a suffix range, a reversed
 * range, and a range ending at Long.MAX_VALUE each produced one); the
 * credential scrubber drops a quoted value after its label, as it already
 * drops a bare one; a separator-only screensaver setting names no component
 * instead of throwing. Findings in CHANGELOG #152.
 */
public class Iptv96Test {

    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    // ---- the relay survives malformed Range headers ------------------------------------------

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

    private static String pathOf(LiveRelay relay) {
        String url = relay.url();
        return url.substring(url.indexOf('/', url.indexOf("://") + 3));
    }

    /**
     * Warms the window with one full read (the LiveRelayTest range pattern), then asks
     * with {@code range} and expects the whole retained stream back: a Range shape the
     * relay cannot honour fails open to the full stream, never to a truncated or empty
     * body the player reads as a dead channel.
     */
    private void assertRangeFailsOpenToFullStream(String range) throws Exception {
        byte[] upstream = tsBytes(20_000);
        File dir = tmp.newFolder();
        try (LiveRelay relay = new LiveRelay(dir, 1 << 20, () -> new ByteArrayInputStream(upstream))) {
            relay.start();
            assertArrayEquals(upstream, httpGet(portOf(relay), pathOf(relay), null));
            assertArrayEquals("bytes=" + range + " serves the full stream",
                    upstream, httpGet(portOf(relay), pathOf(relay), range));
        }
    }

    @Test public void suffixRangeDoesNotTruncateTheStream() throws Exception {
        // "bytes=-500" took rangeEnd=500 with rangeStart unset: the serve stopped at
        // byte 501 of a stream whose window starts at 0 — a 501-byte "channel".
        assertRangeFailsOpenToFullStream("-500");
    }

    @Test public void reversedRangeDoesNotEmptyTheStream() throws Exception {
        // "bytes=500-300" answered 206 with Content-Range ending before it starts
        // and no body at all.
        assertRangeFailsOpenToFullStream("500-300");
    }

    @Test public void maxRangeEndDoesNotEmptyTheStream() throws Exception {
        // "bytes=0-<Long.MAX_VALUE>" overflowed the serve stop (end + 1 wraps
        // negative), so the loop never ran and the body was empty.
        assertRangeFailsOpenToFullStream("0-" + Long.MAX_VALUE);
    }

    // ---- the scrubber drops a quoted value -----------------------------------------------------

    @Test public void quotedCredentialValuesAreScrubbed() {
        String dbl = Secrets.scrub("password=\"s3cret\"");
        assertFalse(dbl.contains("s3cret"));
        assertTrue(dbl.contains("password=\"***\""));
        assertFalse(Secrets.scrub("password='s3cret'").contains("s3cret"));
        assertFalse(Secrets.scrub("user_name = \"alice\"").contains("alice"));
        assertFalse(Secrets.scrub("token: 'abc123def'").contains("abc123def"));
        assertFalse(Secrets.scrub("Bearer \"abc.def-123\"").contains("abc.def-123"));
        assertFalse(Secrets.scrub("Basic \"dXNlcjpwYXNz\"").contains("dXNlcjpwYXNz"));
        // Ordinary sentences still pass untouched.
        assertEquals("Enter your username and password.",
                Secrets.scrub("Enter your username and password."));
    }

    // ---- a separator-only screensaver setting ---------------------------------------------------

    @Test public void separatorOnlyScreensaverSettingDoesNotCrash() {
        // A plain split drops trailing empties whole: "," split to an empty array and
        // [0] threw out of Screensavers.current (the #151 AudioTracks "-" class).
        assertEquals("", Screensavers.firstToken(","));
        assertEquals("", Screensavers.firstToken(",,"));
        assertEquals("pkg/A", Screensavers.firstToken("pkg/A,pkg/B"));
        assertEquals("pkg/A", Screensavers.firstToken("pkg/A"));
    }

    // ---- version -----------------------------------------------------------------------------------

    @Test public void versionIsIptv140() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 151"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.141'"));
    }
}
