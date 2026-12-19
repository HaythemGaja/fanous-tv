package com.nareshjagriya.tvtown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 1.3-iptv.58 (#114): perfecting pass 4 — playback under real-world failure.
 * (1) A VOD resume point was lost whenever the first source failed before its
 * position was read, or the remembered source swapped in: failover alternates
 * are different catalog entries whose own resume records are usually empty.
 * The target is now captured once from the launched entry and reused.
 * (2) A stream that framed and then stalled silently froze forever: ExoPlayer
 * buffered behind its spinner with no bound, VLC froze with no explanation.
 * Both engines now poll their real position (StallWatch) and recover bounded.
 * (3) The first-frame watchdog required the loading scene to be visible, which
 * the adopted-VLC handoff deliberately hides — a stream dying in that gap was
 * never failed over. The fuse now keys on streamOk alone and re-arms across sleep.
 * (4) The relay-to-direct fallback replayed silently over a frozen frame even
 * mid-play; it announces itself now when a frame was up.
 * (5) The Live TV preview pane had no first-frame bound (spinner forever) and
 * no stall bound; it polls with the full player's fuses now.
 * (6) An ended ExoPlayer preview (relay EOF) froze on its last frame: ENDED is
 * a failure there, like the full player's.
 * (7) The mini-player had no failure path at all: error/ended now replays the
 * same channel direct once via the relay rule, else closes and says so.
 * (8) Relay crash residue younger than an hour was never swept (up to the full
 * capacity sitting on disk); the sweep at fresh-relay creation now takes all
 * orphaned buffer files, which is all that can be there at that moment.
 * (9) The chosen playback speed died on activity recreation; it is saved
 * beside position/play now.
 * (10) A sleep-timer pause of a buffering VOD player saved no progress (no
 * isPlaying change fires); pauseForSleep checkpoints directly now.
 * (11) A sleep pause of the preview left maxPaused false, so the overlay pill
 * lied and the first post-wake press paused again instead of resuming.
 * Pure rules, temp-directory behaviour and source pins only; no screen, no network.
 */
public class Iptv58Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        throw new AssertionError("main source not found for " + file + " from " + System.getProperty("user.dir"));
    }

    private static int count(String haystack, String needle) {
        int n = 0, at = 0;
        while ((at = haystack.indexOf(needle, at)) >= 0) { n++; at += needle.length(); }
        return n;
    }

    // ---- (2) StallWatch pure rules -------------------------------------------------------------

    @Test public void stallFiresOnlyAfterThirtySecondsUnmoving() {
        StallWatch w = new StallWatch();
        assertFalse(w.poll(0, 1000, true));
        assertFalse(w.poll(5000, 6000, true));
        assertFalse(w.poll(10000, 6000, true));
        assertFalse(w.poll(34999, 6000, true));
        assertTrue(w.poll(35000, 6000, true));   // 30 s after the last movement at 5000
    }

    @Test public void stallBoundaryIsInclusive() {
        StallWatch w = new StallWatch();
        assertFalse(w.poll(1000, 50, true));
        assertFalse(w.poll(30999, 50, true));
        assertTrue(w.poll(31000, 50, true));
    }

    @Test public void movementRestartsTheFuse() {
        StallWatch w = new StallWatch();
        assertFalse(w.poll(0, 10, true));
        assertFalse(w.poll(29000, 10, true));
        assertFalse(w.poll(29500, 11, true));    // moved: fuse restarts here
        assertFalse(w.poll(59499, 11, true));
        assertTrue(w.poll(59500, 11, true));
    }

    @Test public void pauseIntentNeverFiresAndResets() {
        StallWatch w = new StallWatch();
        assertFalse(w.poll(0, 700, true));
        assertFalse(w.poll(60000, 700, false));  // paused (user, sleep, screensaver): never a stall
        assertFalse(w.poll(90000, 700, false));
        assertFalse(w.poll(95000, 700, true));   // resumed: the fuse starts again from here
        assertFalse(w.poll(124999, 700, true));
        assertTrue(w.poll(125000, 700, true));
    }

    @Test public void unknownPositionNeverFires() {
        StallWatch w = new StallWatch();
        assertFalse(w.poll(0, 500, true));
        assertFalse(w.poll(60000, -1, true));    // engine clock unknown (libVLC early): reset, not fire
        assertFalse(w.poll(120000, -1, true));
        assertFalse(w.poll(125000, 500, true));
        assertTrue(w.poll(155000, 500, true));
    }

    @Test public void slowSpeedStillAdvances() {
        StallWatch w = new StallWatch();
        for (long t = 0; t <= 120000; t += StallWatch.POLL_MS)
            assertFalse(w.poll(t, t / 2, true));  // 0.5x: 2.5 s of position per poll, never still
    }

    // ---- (2)(3)(4) full-player wiring ------------------------------------------------------------

    @Test public void markPlayingArmsTheStallWatchAndStopRemovesIt() throws Exception {
        String playback = source("IptvPlayback.java");
        assertTrue(playback.contains("stallWatch.reset();   // #114: from the first frame on"));
        assertEquals(1, count(playback, "handler.postDelayed(stallTick, StallWatch.POLL_MS)"));
        assertTrue(playback.contains("handler.removeCallbacks(stallTick);   // #114"));
        assertTrue(source("VlcLive.java").contains("long timeMs() { try { return mp.getTime(); }"));
    }

    @Test public void stallRecoveryIsRelayFirstThenFailover() throws Exception {
        String playback = source("IptvPlayback.java");
        String onStalled = playback.substring(playback.indexOf("private void onStalled()"));
        onStalled = onStalled.substring(0, onStalled.indexOf("\n    }"));
        assertTrue(onStalled.contains("tryRelayDirectFallback()"));
        assertTrue(onStalled.contains("if (!advanceSource()) showPlayError();"));
    }

    @Test public void firstFrameWatchdogNoLongerNeedsTheLoadingScene() throws Exception {
        String playback = source("IptvPlayback.java");
        assertFalse(playback.contains("if (loading == null || loading.getVisibility()"));
        assertTrue(playback.contains("if (SleepHost.generation() != sleepGenerationAtStart)"));
    }

    @Test public void relayFallbackAnnouncesItselfMidPlay() throws Exception {
        String playback = source("IptvPlayback.java");
        assertTrue(playback.contains("boolean wasPlaying = streamOk;"));
        assertTrue(playback.contains("if (wasPlaying) showLoading(\"Live buffering stopped"));
        assertTrue(playback.contains("trying this channel direct…"));
    }

    // ---- (1) resume capture -----------------------------------------------------------------------

    @Test public void resumeTargetIsCapturedOnceFromTheLaunchedEntry() throws Exception {
        String playback = source("IptvPlayback.java");
        assertTrue(playback.contains("resumePosition = launchedItem != null ? launchedItem.resume(this) : item.resume(this);"));
        assertTrue(playback.contains("player.seekTo(resumePosition);"));
    }

    @Test public void startOverZeroesTheCapturedResumeForEverySource() throws Exception {
        String playback = source("IptvPlayback.java");
        assertTrue(playback.contains("if (resumePosition < 0) resumePosition = 0;"));
    }

    // ---- (9) speed survives recreation --------------------------------------------------------------

    @Test public void speedIsSavedAndRestoredBesidePosition() throws Exception {
        String playback = source("IptvPlayback.java");
        assertTrue(playback.contains("state.putFloat(\"speed\", speed);"));
        assertTrue(playback.contains("state.getFloat(\"speed\", Speeds.NORMAL)"));
        assertTrue(playback.contains("Speeds.VALUES[Speeds.indexOf("));
    }

    // ---- (10) sleep pause checkpoints -----------------------------------------------------------------

    @Test public void sleepPauseCheckpointsVodDirectly() throws Exception {
        String playback = source("IptvPlayback.java");
        assertTrue(playback.contains("checkpoint();   // #114: save now, don't rely on the pause listener"));
    }

    // ---- (5)(6)(11) preview pane ------------------------------------------------------------------------

    @Test public void previewWatchdogIsArmedAndCancelled() throws Exception {
        String live = source("LiveTvActivity.java");
        assertTrue(live.contains("armPreviewWatchdog();   // #114: bounded first frame + stall"));
        assertTrue(live.contains("removeCallbacks(previewWatchdog);   // #114"));
        assertTrue(live.contains("now - previewWatchSince >= Failover.FIRST_FRAME_TIMEOUT_MS"));
        assertTrue(live.contains("previewStall.poll(now, pos, intent)"));
        assertTrue(live.contains("tryPreviewRelayFallbackVlc(vlcPreview, t)"));
    }

    @Test public void endedExoPreviewIsAFailureLikeError() throws Exception {
        String live = source("LiveTvActivity.java");
        assertTrue(live.contains("if (state == Player.STATE_ENDED) {\n                        if (tryPreviewRelayFallbackExo(player, t)) return;"));
        assertEquals(2, count(live, "tryPreviewRelayFallbackExo(player, t)"));
    }

    @Test public void sleepPauseMarksThePreviewPausedForItsPill() throws Exception {
        String live = source("LiveTvActivity.java");
        assertTrue(live.contains("if (previewPlayer != null || vlcPreview != null) maxPaused = true;"));
        assertEquals(2, count(live, "maxPaused = true"));
    }

    // ---- (7) mini-player failure --------------------------------------------------------------------------

    @Test public void miniPlayerFailureReplaysDirectOnceThenSaysSo() throws Exception {
        String browse = source("BrowsePlayer.java");
        assertTrue(browse.contains("onPlayerError(PlaybackException error){failMini("));
        assertTrue(browse.contains("failMini(PlaybackError.ended())"));
        assertTrue(browse.contains("LiveRelayManager.noteFailure(player,item.scope,Iptv.LIVE,item.id,direct)"));
        assertTrue(browse.contains("Toast.makeText(h,failure.sentence(),Toast.LENGTH_LONG)"));
        assertTrue(browse.contains("fallbackTried=true;"));
    }

    // ---- (8) relay sweep --------------------------------------------------------------------------------------

    @Test public void relaySweepDeletesYoungCrashResidue() throws Exception {
        File dir = Files.createTempDirectory("fanous-sweep").toFile();
        try {
            File young = new File(dir, "fanous-live-123.buffer");
            File tempLeft = new File(dir, "something-else.txt");
            assertTrue(young.createNewFile());
            assertTrue(tempLeft.createNewFile());
            // A just-created file: the old hour cutoff kept this one indefinitely.
            assertTrue(young.lastModified() > System.currentTimeMillis() - 60000);
            LiveRelayManager.sweepStale(dir);
            assertFalse(young.exists());
            assertTrue(tempLeft.exists());
        } finally {
            new File(dir, "something-else.txt").delete();
            dir.delete();
        }
    }

    @Test public void relaySweepToleratesMissingAndFileDirs() throws Exception {
        LiveRelayManager.sweepStale(null);
        LiveRelayManager.sweepStale(new File("definitely-not-a-real-dir-114"));
        File lone = File.createTempFile("fanous-lone", ".tmp");
        try {
            LiveRelayManager.sweepStale(lone);   // a file, not a directory: listFiles is null, no throw
            assertTrue(lone.exists());
        } finally {
            lone.delete();
        }
    }

    // ---- version -------------------------------------------------------------------------------------------------

    @Test public void versionIs58() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "app/build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 152"));
        assertTrue(gradle.contains("versionName '1.3-iptv.142'"));
        assertTrue(source("StallWatch.java").contains("final class StallWatch"));
    }
}
