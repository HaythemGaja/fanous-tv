package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;

/**
 * 1.3-iptv.104 (#160): perfecting pass 48 — fresh eyes over the whole app.
 * Pins: the screensaver dream's video rotation ({@code TvTownDream}) kept a
 * destroyed texture's {@code Surface} forever and retried failing clips
 * without end. {@code onSurfaceTextureDestroyed} released the player but
 * never released or cleared {@code surfaces[n]}, so the next {@code playNext}
 * handed a dead surface to {@code MediaPlayer.setSurface} — which fails, and
 * the error and catch paths posted another try 500 ms later, forever: a
 * corrupt clip (or the stale surface) churned MediaPlayers at two a second
 * for as long as the dream ran, instead of falling back to the illustrated
 * scenes. The surface is now released and cleared on destroy, and the
 * rotation stops after a full cycle of consecutive failures (at least
 * three tries), falling back to the scenes; a clip that prepares resets
 * the count. Findings in CHANGELOG #160.
 */
public class Iptv104Test {

    @Test public void videoGiveUpAfterFullCycleOfFailures() {
        // The budget is a full cycle through the clips, at least three tries:
        // below it the next source is always worth trying.
        assertFalse(TvTownDream.videoGiveUp(0, 1));
        assertFalse(TvTownDream.videoGiveUp(2, 1));
        assertTrue(TvTownDream.videoGiveUp(3, 1));      // the three-try floor
        assertFalse(TvTownDream.videoGiveUp(4, 5));
        assertTrue(TvTownDream.videoGiveUp(5, 5));      // every clip failed once
        assertFalse(TvTownDream.videoGiveUp(0, 0));
        assertTrue(TvTownDream.videoGiveUp(3, 0));
    }

    @Test(timeout = 5000) public void consecutiveFailuresAlwaysReachGiveUp() {
        // The control the dream relies on: counting consecutive failures the
        // way the error and catch paths do reaches the give-up point within
        // a bounded number of tries, for any clip count — the retry cannot
        // spin forever.
        for (int clips : new int[]{1, 2, 5, 40}) {
            int failures = 0, tries = 0;
            while (!TvTownDream.videoGiveUp(failures, clips) && tries < 1000) {
                failures++;
                tries++;
            }
            assertTrue(TvTownDream.videoGiveUp(failures, clips));
            assertTrue(tries <= Math.max(3, clips));
        }
    }

    private static String readDream() throws Exception {
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "src/main/java/com/nareshjagriya/tvtown/TvTownDream.java");
            if (!f.exists()) f = new File(root, "app/src/main/java/com/nareshjagriya/tvtown/TvTownDream.java");
            if (f.exists()) return new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        return null;
    }

    @Test public void destroyedSurfaceIsReleasedAndCleared() throws Exception {
        // The wiring the pure pins cannot see: destroying a texture releases
        // its Surface and clears the slot playNext checks, so a dead surface
        // is never handed to the next player.
        String dream = readDream();
        assertTrue(dream != null && dream.contains("surfaces[n].release()"));
        assertTrue(dream.contains("surfaces[n] = null"));
    }

    @Test public void failuresAreCountedResetAndFallBack() throws Exception {
        // Both failure paths count, a prepared clip resets, and giving up
        // hands the screen to the illustrated scenes (videos off).
        String dream = readDream();
        assertTrue(dream != null && dream.contains("failures++"));
        assertTrue(dream.contains("failures = 0"));
        assertTrue(dream.contains("videoGiveUp(failures, clips.size())"));
        assertTrue(dream.contains("clock.videos = false"));
    }

    private static String readGradle() throws Exception {
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) return new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        return null;
    }

    @Test public void versionIsIptv140() throws Exception {
        String gradle = readGradle();
        assertTrue(gradle != null && gradle.contains("versionCode 154"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.144'"));
    }
}
