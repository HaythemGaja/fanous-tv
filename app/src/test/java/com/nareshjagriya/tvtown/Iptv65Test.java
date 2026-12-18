package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import javax.net.ssl.SSLHandshakeException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 1.3-iptv.65 (#121), perfecting pass 10 — offline and provider-down behaviour.
 * Pins the failure classifier and its wording (timeout / unreachable / secure /
 * refused / busy / HTTP / junk / storage), the bounded timeout and whole-body
 * deadline decisions, the TMDB connect wording, and the source-level wiring
 * (refresh-report details, banner text, stale-error clearing, single-flight).
 * Synthetic exceptions only; no credential-shaped strings.
 */
public class Iptv65Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    private static int occurrences(String text, String needle) {
        int n = 0;
        for (int at = 0; (at = text.indexOf(needle, at)) >= 0; at += needle.length()) n++;
        return n;
    }

    static class SQLiteFullException extends RuntimeException {
        SQLiteFullException(String m) { super(m); }
    }

    // ---- classification: what actually went wrong -----------------------------

    @Test public void timeoutByTypeWrappedOrAuthored() {
        assertEquals(Secrets.FailureKind.TIMEOUT, Secrets.classify(new SocketTimeoutException("Read timed out")));
        assertEquals(Secrets.FailureKind.TIMEOUT,
                Secrets.classify(new IOException("read wrapper", new SocketTimeoutException("t"))));
        assertEquals(Secrets.FailureKind.TIMEOUT,
                Secrets.classify(new IOException("The server took too long to respond.")));
        assertEquals("timed out waiting for the provider", Secrets.detail(new SocketTimeoutException("t")));
        assertEquals("The server took too long to respond. Try again.",
                Secrets.sentence(new SocketTimeoutException("Read timed out")));
        assertFalse(Secrets.sentence(new SocketTimeoutException("Read timed out")).contains("Read timed out"));
    }

    @Test public void unreachableDnsAndRefusedConnection() {
        assertEquals(Secrets.FailureKind.UNREACHABLE, Secrets.classify(new UnknownHostException("panel.invalid")));
        assertEquals(Secrets.FailureKind.UNREACHABLE, Secrets.classify(new ConnectException("Connection refused")));
        assertEquals(Secrets.FailureKind.UNREACHABLE,
                Secrets.classify(new IOException("The IPTV server could not be reached.")));
        assertEquals("the provider could not be reached", Secrets.detail(new UnknownHostException("x")));
        assertEquals("The server could not be reached. Try again when the connection is back.",
                Secrets.sentence(new ConnectException("Connection refused")));
    }

    @Test public void secureConnectionFailureIsItsOwnBucket() {
        assertEquals(Secrets.FailureKind.SECURE, Secrets.classify(new SSLHandshakeException("bad cert")));
        assertEquals(Secrets.FailureKind.SECURE,
                Secrets.classify(new IOException("The secure connection to the IPTV feed failed.")));
        assertEquals("the secure connection to the provider failed",
                Secrets.detail(new SSLHandshakeException("x")));
    }

    @Test public void refusedByStatusAndByAuthoredSentence() {
        assertEquals(Secrets.FailureKind.REFUSED, Secrets.classify(new Net.Failure("HTTP 403", 403)));
        assertEquals(Secrets.FailureKind.REFUSED, Secrets.classify(new Net.Failure("HTTP 401", 401)));
        assertEquals("provider refused the account (HTTP 403)", Secrets.detail(new Net.Failure("HTTP 403", 403)));
        assertEquals("The provider refused this account (HTTP 403). Check the login and subscription.",
                Secrets.sentence(new Net.Failure("HTTP 403", 403)));
        Throwable authored = new IOException("Check your Xtream account.");
        assertEquals(Secrets.FailureKind.REFUSED, Secrets.classify(authored));
        assertEquals("provider refused the account", Secrets.detail(authored));   // no code was named: none invented
        assertEquals("Check your Xtream account.", Secrets.sentence(authored));    // existing words pass through
    }

    @Test public void busyServerDownAndMissingAddress() {
        assertEquals(Secrets.FailureKind.BUSY, Secrets.classify(new Net.Failure("HTTP 429", 429)));
        assertEquals("provider is busy right now (HTTP 429)", Secrets.detail(new Net.Failure("HTTP 429", 429)));
        assertEquals("provider is unavailable right now (HTTP 503)", Secrets.detail(new Net.Failure("HTTP 503", 503)));
        assertEquals("provider has no such address (HTTP 404)", Secrets.detail(new Net.Failure("HTTP 404", 404)));
        assertEquals("provider returned HTTP 400", Secrets.detail(new Net.Failure("HTTP 400", 400)));
        assertEquals(503, Secrets.httpStatus(new IOException("IPTV server returned HTTP 503.")));
        assertEquals(404, Secrets.httpStatus(new IOException("The IPTV feed returned HTTP 404.")));
        assertEquals("The provider is unavailable right now (HTTP 503). Try again later.",
                Secrets.sentence(new IOException("IPTV server returned HTTP 503.")));
    }

    @Test public void junkDataIsNotAConnectionFailure() {
        Throwable parse = new IOException("Could not read this IPTV server response.",
                new org.json.JSONException("Unexpected token"));
        assertEquals(Secrets.FailureKind.JUNK, Secrets.classify(parse));
        assertEquals("provider sent unreadable data", Secrets.detail(parse));
        assertEquals(Secrets.FailureKind.JUNK,
                Secrets.classify(new IOException("Expected VALUE at line 1 column 2")));   // stream-JSON shape
        assertEquals(Secrets.FailureKind.JUNK, Secrets.classify(new IOException("Unreadable TMDB response")));
    }

    @Test public void storageWinsAndUnknownStaysGeneric() {
        Throwable both = new IOException("No space left on device", new SocketTimeoutException("t"));
        assertEquals(Secrets.FailureKind.STORAGE, Secrets.classify(both));
        assertEquals("TV low on space", Secrets.detail(both));
        Throwable raw = new IOException("Read timed out");
        assertEquals(Secrets.FailureKind.UNKNOWN, Secrets.classify(raw));   // a bare message is not a type
        assertEquals("", Secrets.detail(raw));
        assertEquals("Could not connect. Try again.", Secrets.sentence(raw));
        assertEquals(Secrets.FailureKind.UNKNOWN, Secrets.classify(null));
        assertEquals("", Secrets.detail(null));
    }

    @Test public void authoredPlainSentencesPassThroughSetupError() {
        assertEquals("Expected an extended M3U playlist.",
                Secrets.setupError(new IOException("Expected an extended M3U playlist.")));
        assertEquals("Playlist contains no supported streams.",
                Secrets.setupError(new IOException("Playlist contains no supported streams.")));
        assertEquals("Enter a valid server address.",
                Secrets.setupError(new IllegalArgumentException("Enter a valid server address.")));
        assertEquals("The server took too long to respond. Try again.",
                Secrets.setupError(new IOException("The server took too long to respond.")));
    }

    // ---- timeout bounds and whole-body deadlines -----------------------------

    @Test public void callerTimeoutsAreClampedAtTheSink() {
        assertEquals(10_000, Net.boundedTimeoutMs(0));        // 0 meant forever: now the default
        assertEquals(10_000, Net.boundedTimeoutMs(-5));
        assertEquals(1_000, Net.boundedTimeoutMs(1));
        assertEquals(1_000, Net.boundedTimeoutMs(999));
        assertEquals(3_500, Net.boundedTimeoutMs(3_500));     // every current caller value passes unchanged
        assertEquals(15_000, Net.boundedTimeoutMs(15_000));
        assertEquals(30_000, Net.boundedTimeoutMs(30_000));
        assertEquals(60_000, Net.boundedTimeoutMs(600_000));
    }

    @Test public void wholeBodyBudgetIsGenerousButFinite() {
        assertEquals(30_000L, Net.totalBudgetMs(3_500));
        assertEquals(40_000L, Net.totalBudgetMs(0));          // bounded first (10 s), then ×4
        assertEquals(60_000L, Net.totalBudgetMs(15_000));
        assertEquals(120_000L, Net.totalBudgetMs(30_000));
        assertEquals(180_000L, Net.totalBudgetMs(60_000));    // capped
    }

    @Test public void deadlineStreamFailsAsTimeoutPastBudget() throws Exception {
        InputStream endless = new InputStream() {
            @Override public int read() { return 1; }
        };
        InputStream bounded = Net.deadlineStream(endless, 1);
        byte[] buf = new byte[8192];
        boolean timedOut = false;
        try {
            for (int i = 0; i < 100_000; i++) bounded.read(buf, 0, buf.length);
        } catch (SocketTimeoutException expected) {
            timedOut = true;
        }
        assertTrue("a trickling stream must fail as a timeout, not hang", timedOut);
        InputStream quick = Net.deadlineStream(new ByteArrayInputStream("abc".getBytes(StandardCharsets.UTF_8)), 60_000);
        assertEquals(3, quick.read(new byte[8], 0, 8));
        assertEquals(-1, quick.read());
    }

    @Test public void zeroTimeoutStillHitsTheAddressGateFirst() throws Exception {
        try {
            Net.get("http://example.com/api", null, 0, 0);
            fail("cleartext API address must be rejected before any socket");
        } catch (Net.Failure f) {
            assertEquals(0, f.status);
        }
    }

    @Test public void chainHasFindsCausesOnly() {
        Throwable t = new IOException("outer", new IllegalStateException("mid", new ConnectException("refused")));
        assertTrue(Net.chainHas(t, ConnectException.class));
        assertFalse(Net.chainHas(t, SocketTimeoutException.class));
        assertFalse(Net.chainHas(null, ConnectException.class));
    }

    // ---- TMDB connect wording --------------------------------------------------

    @Test public void tmdbConnectErrorNamesEachFailure() {
        assertEquals("TMDB rejected this credential.", Tmdb.connectError(new Net.Failure("HTTP 401", 401)));
        assertEquals("TMDB rejected this credential.", Tmdb.connectError(new Net.Failure("HTTP 403", 403)));
        assertEquals("TMDB is busy right now. Try again in a minute.", Tmdb.connectError(new Net.Failure("HTTP 429", 429)));
        assertEquals("TMDB is unavailable right now. Try again later.", Tmdb.connectError(new Net.Failure("HTTP 503", 503)));
        assertEquals("TMDB took too long to respond. Try again.", Tmdb.connectError(new SocketTimeoutException("t")));
        assertEquals("TMDB could not be reached. Try again.", Tmdb.connectError(new UnknownHostException("x")));
        assertEquals("TMDB returned HTTP 404. Try again.", Tmdb.connectError(new Net.Failure("HTTP 404", 404)));
        assertEquals(3_500, Tmdb.REQUEST_TIMEOUT_MS);    // fail-fast decision, pinned (#121)
        assertEquals(4_500, Tmdb.VALIDATE_TIMEOUT_MS);
    }

    // ---- source wiring ----------------------------------------------------------

    @Test public void fetchersAreBoundedAndClassifyNetworkFailures() throws Exception {
        String xtream = source("XtreamWire.java");
        assertTrue(xtream.contains("CONNECT_MS = 12_000"));
        assertTrue(xtream.contains("READ_MS = 30_000"));
        assertTrue(xtream.contains("TOTAL_MS = 180_000L"));
        assertTrue(xtream.contains("Net.deadlineStream(c.getInputStream(), TOTAL_MS)"));
        assertTrue(xtream.contains("\"The IPTV server could not be reached.\""));
        assertTrue(xtream.contains("\"The server took too long to respond.\""));
        String feed = source("PlaylistFeed.java");
        assertTrue(feed.contains("TOTAL_MS = 300_000L"));
        assertTrue(feed.contains("Net.deadlineStream(raw, TOTAL_MS)"));
        assertTrue(feed.contains("\"The IPTV feed returned HTTP \" + status + \".\""));
        assertFalse(feed.contains("Check the address and connection."));   // the old blame-all wording is gone
        assertTrue(source("LiveRelay.java").contains("FETCH_TOTAL_MS = 180_000L"));
        assertTrue(source("JustWatch.java").contains("TOTAL_MS = 30_000L"));
    }

    @Test public void refreshReportsNameTheFailure() throws Exception {
        String iptv = source("Iptv.java");
        assertTrue(occurrences(iptv, "Secrets.detail(e)") >= 2);
        String guide = source("GuideData.java");
        assertTrue(guide.contains("lastFailureDetail = Secrets.detail(failed)"));
        assertTrue(guide.contains("lastFailureDetail.isEmpty() ? \"previous schedule kept\" : lastFailureDetail"));
    }

    @Test public void bannersNameFailuresAndSuccessClearsThem() throws Exception {
        String live = source("LiveTvActivity.java");
        assertFalse(live.contains("Refresh failed — check the connection."));
        assertTrue(occurrences(live, "Secrets.detail(ex)") >= 2);
        assertTrue("initial null + both success paths", occurrences(live, "issue = null;") >= 3);
        assertTrue(source("HomeView.java").contains("R.string.hero_unreachable"));
        assertTrue(source("HomeView.java").contains("\"Could not load the IPTV library — the TV is low on space.\""));
        assertTrue(source("DiscoverActivity.java").contains("\"Could not load the IPTV library — the TV is low on space.\""));
        assertFalse(source("IptvPlayback.java").contains("Check your connection."));
        String settings = source("IptvSettings.java");
        assertTrue(settings.contains("Tmdb.connectError(failure)"));
        assertTrue(settings.contains("Secrets.setupError(e)"));
    }

    @Test public void cachedFetchesAreSingleFlight() throws Exception {
        String net = source("Net.java");
        assertTrue(net.contains("flights.computeIfAbsent(key"));
        assertTrue(net.contains("cachedLocked(ctx, key, url, headers, maxAgeMs, staleMs, timeoutMs)"));
    }
}
