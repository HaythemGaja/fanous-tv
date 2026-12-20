package com.nareshjagriya.tvtown;

import androidx.media3.common.PlaybackException;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 1.3-iptv.66 (#122), perfecting pass 11 — playback error truth.
 * Pins the engine error-shape classification as pure logic (ExoPlayer error
 * codes + HTTP status in the cause chain, the #121 Secrets classifier, VLC's
 * detail-less shapes, watchdog/stall causes), the resume/watched decisions
 * (a stream that never framed must not save a position or mark watched),
 * and the source wiring on every surface (full player both engines, Live TV
 * preview pane, mini-player). Synthetic exceptions only; no credentials.
 */
public class Iptv66Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    /** media3-shaped: recognized by simple class name + responseCode field, like the real one. */
    static class InvalidResponseCodeException extends IOException {
        public final int responseCode;
        InvalidResponseCodeException(int code) { super("Response code: " + code); this.responseCode = code; }
    }

    private static Throwable exoChain(int httpStatus) {
        return new IOException("Source error", new InvalidResponseCodeException(httpStatus));
    }

    // ---- ExoPlayer shapes: HTTP status beats the bare error code -------------

    @Test public void exoHttpStatusNamesEachRefusal() {
        PlaybackError refused = PlaybackError.fromExoCode(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, exoChain(403));
        assertEquals(PlaybackError.Cause.REFUSED, refused.cause);
        assertEquals(403, refused.status);
        assertEquals("The provider refused this stream (HTTP 403).", refused.sentence());
        assertEquals(PlaybackError.Cause.REFUSED,
                PlaybackError.fromExoCode(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, exoChain(401)).cause);
        PlaybackError missing = PlaybackError.fromExoCode(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, exoChain(404));
        assertEquals(PlaybackError.Cause.NOT_FOUND, missing.cause);
        assertEquals("The provider could not find this stream (HTTP 404).", missing.sentence());
        PlaybackError busy = PlaybackError.fromExoCode(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, exoChain(429));
        assertEquals(PlaybackError.Cause.BUSY, busy.cause);
        assertEquals("The provider is busy right now (HTTP 429). Try again in a minute.", busy.sentence());
        PlaybackError down = PlaybackError.fromExoCode(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, exoChain(503));
        assertEquals(PlaybackError.Cause.SERVER, down.cause);
        assertEquals("The provider is unavailable right now (HTTP 503). Try again later.", down.sentence());
        PlaybackError other = PlaybackError.fromExoCode(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, exoChain(400));
        assertEquals(PlaybackError.Cause.HTTP, other.cause);
        assertEquals("The provider returned HTTP 400 for this stream.", other.sentence());
    }

    @Test public void exoCodesWithoutStatusStillNameTheShape() {
        Throwable bare = new IOException("Source error");
        assertEquals(PlaybackError.Cause.TIMEOUT, PlaybackError.fromExoCode(
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, bare).cause);
        assertEquals(PlaybackError.Cause.TIMEOUT, PlaybackError.fromExoCode(
                PlaybackException.ERROR_CODE_TIMEOUT, bare).cause);
        assertEquals(PlaybackError.Cause.UNREACHABLE, PlaybackError.fromExoCode(
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, bare).cause);
        assertEquals(PlaybackError.Cause.NOT_FOUND, PlaybackError.fromExoCode(
                PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, bare).cause);
        assertEquals(PlaybackError.Cause.REFUSED, PlaybackError.fromExoCode(
                PlaybackException.ERROR_CODE_IO_NO_PERMISSION, bare).cause);
        assertEquals(PlaybackError.Cause.UNREADABLE, PlaybackError.fromExoCode(
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED, bare).cause);
        assertEquals(PlaybackError.Cause.UNREADABLE, PlaybackError.fromExoCode(
                PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED, bare).cause);
        assertEquals(PlaybackError.Cause.UNREADABLE, PlaybackError.fromExoCode(
                PlaybackException.ERROR_CODE_DECODING_FAILED, bare).cause);
        PlaybackError statusless = PlaybackError.fromExoCode(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, bare);
        assertEquals(PlaybackError.Cause.HTTP, statusless.cause);
        assertEquals(0, statusless.status);   // no status was named: none invented
        assertEquals(PlaybackError.Cause.UNKNOWN, PlaybackError.fromExoCode(9999, bare).cause);
    }

    @Test public void throwableChainReadsThroughThe121Classifier() {
        assertEquals(PlaybackError.Cause.REFUSED,
                PlaybackError.fromThrowable(new Net.Failure("HTTP 403", 403)).cause);
        assertEquals("the provider refused this stream (HTTP 403)",
                PlaybackError.fromThrowable(new Net.Failure("upstream HTTP 403", 403)).detail());
        assertEquals(PlaybackError.Cause.TIMEOUT,
                PlaybackError.fromThrowable(new SocketTimeoutException("Read timed out")).cause);
        assertEquals("The provider took too long to respond. Try again.",
                PlaybackError.fromThrowable(new SocketTimeoutException("t")).sentence());
        assertEquals(PlaybackError.Cause.UNREACHABLE,
                PlaybackError.fromThrowable(new UnknownHostException("panel.invalid")).cause);
        Throwable junk = new IOException("Could not read this IPTV server response.",
                new org.json.JSONException("Unexpected token"));
        assertEquals(PlaybackError.Cause.UNREADABLE, PlaybackError.fromThrowable(junk).cause);
        assertEquals("This stream could not be read. It may not be a playable format.",
                PlaybackError.fromThrowable(junk).sentence());
        // A classified cause inside an Exo chain beats the bare error code.
        assertEquals(PlaybackError.Cause.TIMEOUT, PlaybackError.fromExoCode(
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                new IOException("Source error", new SocketTimeoutException("t"))).cause);
        // Storage is not a stream cause.
        assertEquals(PlaybackError.Cause.UNKNOWN, PlaybackError.fromSecrets(
                Secrets.FailureKind.STORAGE, 0).cause);
        assertEquals(PlaybackError.Cause.UNKNOWN, PlaybackError.fromThrowable(
                new IOException("No space left on device")).cause);
    }

    @Test public void watchdogStallEndedAndVlcShapesAreTheirOwnCauses() {
        assertEquals(PlaybackError.Cause.TIMEOUT, PlaybackError.timeout().cause);
        assertEquals("the provider took too long to respond", PlaybackError.timeout().detail());
        assertEquals(PlaybackError.Cause.STALLED, PlaybackError.stalled().cause);
        assertEquals("The stream stopped responding.", PlaybackError.stalled().sentence());
        assertEquals("the stream stopped responding", PlaybackError.stalled().detail());
        assertEquals(PlaybackError.Cause.ENDED, PlaybackError.ended().cause);
        assertEquals("The stream ended before it could finish playing.", PlaybackError.ended().sentence());
        // libVLC's public error event carries no code: unnamed, never guessed unreadable.
        PlaybackError vlc = PlaybackError.vlcError();
        assertEquals(PlaybackError.Cause.UNKNOWN, vlc.cause);
        assertFalse(vlc.known());
        assertEquals("This stream could not be played.", vlc.sentence());
        assertEquals("", vlc.detail());
    }

    @Test public void preferKeepsTheNamedCauseForTheSameUrl() {
        PlaybackError refused = PlaybackError.of(PlaybackError.Cause.REFUSED, 403);
        PlaybackError busy = PlaybackError.of(PlaybackError.Cause.BUSY, 429);
        assertEquals(refused, PlaybackError.prefer(PlaybackError.unknown(), refused));
        assertEquals(busy, PlaybackError.prefer(busy, refused));   // the direct reading wins
        assertEquals(refused, PlaybackError.prefer(null, refused));
        assertFalse(PlaybackError.prefer(null, null).known());
        assertFalse(PlaybackError.prefer(PlaybackError.unknown(), null).known());
    }

    @Test public void sentencesNeverLeakRawText() {
        String[] sentences = {
                PlaybackError.fromExoCode(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, exoChain(403)).sentence(),
                PlaybackError.timeout().sentence(), PlaybackError.stalled().sentence(),
                PlaybackError.vlcError().sentence(),
                PlaybackError.fromThrowable(new SocketTimeoutException("Read timed out at panel")).sentence()};
        for (String s : sentences) {
            assertFalse(s.contains("Exception"));
            assertFalse(s.contains("panel"));
            assertFalse(s.contains("http://"));
            assertFalse(s.contains("password"));
        }
    }

    // ---- resume truth: never framed, never saved ------------------------------

    @Test public void checkpointNeedsAFramedStream() {
        assertTrue(IptvProgress.shouldCheckpoint(true, false, false, 60_000, false));
        // The #122 defect: a failover source at the carried seek position,
        // still BUFFERING, never framed — must not move the resume point.
        assertFalse(IptvProgress.shouldCheckpoint(false, false, false, 20 * 60_000L, false));
        assertFalse(IptvProgress.shouldCheckpoint(true, true, false, 60_000, false));    // completed
        assertFalse(IptvProgress.shouldCheckpoint(true, false, true, 60_000, false));     // live keeps no position
        assertFalse(IptvProgress.shouldCheckpoint(true, false, false, 0, false));         // no position
        assertFalse(IptvProgress.shouldCheckpoint(true, false, false, 60_000, true));     // IDLE
    }

    @Test public void watchedMarkNeedsPlayedThirtySeconds() {
        assertEquals(30_000L, IptvProgress.WATCHED_MIN_MS);
        assertTrue(IptvProgress.shouldRememberWatched(true, 30_000));
        assertTrue(IptvProgress.shouldRememberWatched(true, 600_000));
        assertFalse(IptvProgress.shouldRememberWatched(true, 29_999));
        // A never-played source past 30 s at a carried position is not watched.
        assertFalse(IptvProgress.shouldRememberWatched(false, 20 * 60_000L));
    }

    // ---- failover announcement names why --------------------------------------

    @Test public void nextLabelNamesWhyWhenKnown() {
        assertEquals("Source 1 didn't work (the stream stopped responding) — trying source 2 of 8…",
                Failover.nextLabel(2, 8, "the stream stopped responding"));
        assertEquals("Source 1 didn't work (the provider refused this stream (HTTP 403)) — trying source 2 of 8…",
                Failover.nextLabel(2, 8, "the provider refused this stream (HTTP 403)"));
        assertEquals(Failover.nextLabel(2, 8), Failover.nextLabel(2, 8, ""));
        assertEquals(Failover.nextLabel(2, 8), Failover.nextLabel(2, 8, null));
    }

    // ---- source wiring ----------------------------------------------------------

    @Test public void fullPlayerNamesEveryFailureAndGatesCheckpoint() throws Exception {
        String playback = source("IptvPlayback.java");
        assertTrue(playback.contains("PlaybackError.fromExoCode(error.errorCode, error)"));
        assertTrue(playback.contains("vlcFailed(PlaybackError.vlcError())"));
        assertTrue(playback.contains("vlcFailed(PlaybackError.ended())"));
        assertTrue(playback.contains("lastFailure = PlaybackError.timeout();"));
        assertTrue(playback.contains("lastFailure = PlaybackError.stalled();"));
        assertTrue(playback.contains("PlaybackError failure = effectiveFailure();"));
        assertTrue(playback.contains(".setMessage(failure.sentence() + tried)"));
        assertTrue(playback.contains("vodOpening.failure(failure.sentence() + tried"));
        assertTrue(playback.contains("Failover.nextLabel(attempts, totalSources(), effectiveFailure().detail())"));
        assertFalse("the speculative dialog line is gone",
                playback.contains("may be offline, or your account may have reached its connection limit"));
        assertFalse(playback.contains("This title could not be played from the available IPTV sources."));
        // Resume truth gates.
        assertTrue(playback.contains("IptvProgress.shouldCheckpoint(streamOk,"));
        assertTrue(playback.contains("IptvProgress.shouldRememberWatched(streamOk, position)"));
        assertTrue(playback.contains("if (!streamOk) {   // #122 resume truth"));
        // Relay cause survives the direct replay (both engines share the fallback).
        assertTrue(playback.contains("relayFailure = relayNow != null ? relayNow.upstreamFailure() : null;"));
    }

    @Test public void previewAndMiniNameTheirFailures() throws Exception {
        String live = source("LiveTvActivity.java");
        assertTrue(live.contains("private void previewFail(PlaybackError cause)"));
        assertTrue(live.contains("previewErrorView.setText(previewFailure.sentence())"));
        assertTrue(live.contains("PlaybackError.fromExoCode(error.errorCode, error)"));
        assertTrue(live.contains("previewFail(PlaybackError.ended())"));
        assertTrue(live.contains("previewFail(PlaybackError.vlcError())"));
        assertTrue(live.contains("watchCause = PlaybackError.timeout();"));
        assertTrue(live.contains("watchCause = PlaybackError.stalled();"));
        assertTrue(live.contains("previewRelayFailure = relayNow != null ? relayNow.upstreamFailure() : null;"));
        String browse = source("BrowsePlayer.java");
        assertTrue(browse.contains("PlaybackError.fromExoCode(error.errorCode,error)"));
        assertTrue(browse.contains("failMini(PlaybackError.ended())"));
        assertTrue(browse.contains("Toast.makeText(h,failure.sentence(),Toast.LENGTH_LONG)"));
        assertTrue(browse.contains("miniRelayFailure=relay.upstreamFailure();"));
    }

    @Test public void vlcEndedIsDistinctFromError() throws Exception {
        String vlc = source("VlcLive.java");
        assertTrue(vlc.contains("default void onEnded() { onError(); }"));
        assertTrue(vlc.contains("dispatch(l, l::onEnded);"));
        assertTrue(vlc.contains("case MediaPlayer.Event.EncounteredError:\n                        dispatch(l, l::onError);"));
    }

    @Test public void relayCarriesTheUpstreamStatus() throws Exception {
        String relay = source("LiveRelay.java");
        assertEquals(2, relay.split("throw new Net\\.Failure\\(\"upstream HTTP \" \\+ status, status\\)", -1).length - 1);
        assertTrue(relay.contains("private void failUpstream(Throwable t)"));
        assertTrue(relay.contains("PlaybackError upstreamFailure() { return upstreamFailure; }"));
        assertTrue(relay.contains("failUpstream(e);"));
        assertTrue(relay.contains("failUpstream(fetch);"));
        assertTrue(relay.contains("failUpstream(lastSegmentFailure);"));
        // An unnamed upstream failure keeps the exact old generic line.
        assertTrue(relay.contains("static final String UNAVAILABLE = \"Live buffering is not available for this channel.\";"));
    }

    @Test public void versionPins() throws Exception {
        String rel = "app/build.gradle";
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, rel);
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        if (gradle == null) {
            File alt = new File("Fanous-TV/" + rel);
            if (alt.exists()) gradle = new String(Files.readAllBytes(alt.toPath()), StandardCharsets.UTF_8);
        }
        assertTrue(gradle != null && gradle.contains("versionCode 156"));
        assertTrue(gradle.contains("versionName '1.3-iptv.146'"));
    }
}
