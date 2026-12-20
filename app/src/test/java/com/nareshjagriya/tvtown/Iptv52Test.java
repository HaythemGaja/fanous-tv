package com.nareshjagriya.tvtown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 1.3-iptv.52 (#104–#105): the paused player's series name (the episode record now carries
 * its parent series name to the transport headline, with the episode title under it) and the
 * 30-second pause screensaver (pure clock rules, the first-key exit, artwork fallbacks).
 * Synthetic times only; no screen, no network.
 */
public class Iptv52Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    private static IptvProgress episode(String seriesName) {
        IptvProgress ep = new IptvProgress("account", "series", 9, 5, "S4 E3 \u00b7 She's Made of Iron, Sir", "mkv", "");
        ep.season = 4;
        ep.episodeNumber = 3;
        ep.seriesName = seriesName;
        return ep;
    }

    // ---- #104 series name on the pause overlay data --------------------------------

    @Test public void anEpisodeHeadlineIsItsSeriesNameWithTheEpisodeUnderIt() {
        IptvProgress ep = episode("The Mandalorian");
        assertEquals("The Mandalorian", VodPanel.headline(ep));
        assertEquals("She's Made of Iron, Sir", VodPanel.title(ep));
        assertEquals("TV series   \u00b7   Season 4   \u00b7   Episode 3", VodPanel.metadata(ep));
        TitleCardText.Card card = TitleCardText.of(ep, null, null);
        assertEquals("The Mandalorian", card.title);
        assertEquals("She's Made of Iron, Sir   \u00b7   Season 4   \u00b7   Episode 3", card.detail);
    }

    @Test public void anEpisodeWithoutASeriesNameFallsBackToItsEpisodeTitle() {
        IptvProgress ep = episode("");
        assertEquals("She's Made of Iron, Sir", VodPanel.headline(ep));
        TitleCardText.Card card = TitleCardText.of(ep, null, null);
        assertEquals("She's Made of Iron, Sir", card.title);
        assertEquals("Season 4   \u00b7   Episode 3", card.detail);
    }

    @Test public void aMovieHeadlineIsItsTitle() {
        IptvProgress movie = new IptvProgress("account", "movie", 7, 0, "A Film", "mp4", "");
        assertEquals("A Film", VodPanel.headline(movie));
        assertEquals("A Film", VodPanel.title(movie));
        assertEquals("Movie", TitleCardText.of(movie, null, null).caption);
    }

    @Test public void seriesNameAndSaverArtSurviveTheRecordRoundTrip() {
        IptvProgress ep = episode("The Mandalorian");
        ep.saverArt.add("https://image.tmdb.org/t/p/w1280/scene.jpg");
        ep.saverLogo = "https://image.tmdb.org/t/p/w500/logo.png";
        IptvProgress back = IptvProgress.read(ep.json().toString());
        assertEquals("The Mandalorian", back.seriesName);
        assertEquals(ep.saverArt, back.saverArt);
        assertEquals(ep.saverLogo, back.saverLogo);
        // A pre-.52 record (no new keys) still reads, with the old fallback behaviour.
        IptvProgress legacy = IptvProgress.read("{\"scope\":\"a\",\"kind\":\"series\",\"id\":9,\"series\":5,"
                + "\"name\":\"S4 E3 \\u00b7 She's Made of Iron, Sir\",\"ext\":\"mkv\",\"season\":4,\"episode_number\":3}");
        assertEquals("", legacy.seriesName);
        assertTrue(legacy.saverArt.isEmpty());
        assertEquals("She's Made of Iron, Sir", VodPanel.headline(legacy));
    }

    @Test public void episodeBuildersCarryTheSeriesNameAndArt() throws Exception {
        String playback = source("IptvPlayback.java");
        assertTrue(playback.contains("episode.seriesName = parent.seriesName"));
        String playlist = source("Iptv.java");
        assertTrue(playlist.contains("ep.seriesName = show.seriesName"));
        String vod = source("VodControls.java");
        assertTrue(vod.contains("VodPanel.headline(item)"));
        assertTrue(vod.contains("episodeLine"));
    }

    // ---- #105 the 30-second clock ---------------------------------------------------

    @Test public void theScreensaverStartsOnlyAfterThirtySecondsContinuouslyPaused() {
        PauseSaver saver = new PauseSaver();
        assertFalse(saver.tick(60_000));   // never paused: nothing
        saver.onPaused(0);
        assertFalse(saver.tick(29_999));
        assertFalse(saver.showing());
        assertTrue(saver.tick(30_000));
        assertTrue(saver.showing());
        assertFalse(saver.tick(90_000));   // the start is reported once
    }

    @Test public void anyInteractionBeforeThirtySecondsResetsTheClock() {
        PauseSaver saver = new PauseSaver();
        saver.onPaused(0);
        saver.onInteraction(20_000);
        saver.onInteraction(35_000);
        assertFalse(saver.tick(64_999));
        assertTrue(saver.tick(65_000));
    }

    @Test public void resumingBeforeThirtySecondsCancelsTheScreensaver() {
        PauseSaver saver = new PauseSaver();
        saver.onPaused(0);
        saver.onResumed();
        assertFalse(saver.tick(120_000));
        saver.onPaused(200_000);   // a later pause starts a fresh clock
        assertFalse(saver.tick(229_999));
        assertTrue(saver.tick(230_000));
    }

    @Test public void theExitKeyLeavesTheScreensaverPausedWithARestartedClock() {
        PauseSaver saver = new PauseSaver();
        saver.onPaused(0);
        assertTrue(saver.tick(30_000));
        saver.onKeyExit(45_000);
        assertFalse(saver.showing());
        assertTrue(saver.waiting());
        assertFalse(saver.tick(74_999));
        assertTrue(saver.tick(75_000));   // still paused at the same place: it may return after another 30 s
    }

    @Test public void rotationAdvancesOnlyAfterTenSecondsPerPiece() {
        PauseSaver saver = new PauseSaver();
        saver.onPaused(0);
        assertTrue(saver.tick(30_000));
        assertEquals(0, saver.indexAt(30_000, 3));
        assertEquals(0, saver.indexAt(39_999, 3));
        assertEquals(1, saver.indexAt(40_000, 3));
        assertEquals(2, saver.indexAt(55_000, 3));
        assertEquals(0, saver.indexAt(60_000, 3));
        assertEquals(1, saver.indexAt(70_000, 3));
    }

    // ---- #105 artwork choice and fallbacks -------------------------------------------

    @Test public void artworkCollectDedupesByPictureAndDropsEmpties() {
        List<String> art = PauseSaver.collect(
                "https://image.tmdb.org/t/p/w1280/scene.jpg",
                "", null, "   ",
                "https://image.tmdb.org/t/p/w500/scene.jpg",   // same picture, smaller size
                "https://provider.example/poster.jpg",
                "https://provider.example/poster.jpg");
        assertEquals(2, art.size());
        assertEquals("https://image.tmdb.org/t/p/w1280/scene.jpg", art.get(0));
        assertTrue(PauseSaver.collect("", null).isEmpty());
    }

    @Test public void aSinglePieceHoldsAndNoArtMeansNoScreensaver() {
        PauseSaver saver = new PauseSaver();
        saver.onPaused(0);
        assertTrue(saver.tick(30_000));
        assertEquals(0, saver.indexAt(30_000, 1));
        assertEquals(0, saver.indexAt(600_000, 1));   // held: always piece zero
        assertEquals(-1, saver.indexAt(600_000, 0));  // no art: no index at all
        saver.defer(600_000);
        assertFalse(saver.showing());
        assertTrue(saver.waiting());
    }

    @Test public void theSaverViewAndPlayerWireTheFallbacksAndTheConsumedExitKey() throws Exception {
        String view = source("PauseSaverView.java");
        assertTrue(view.contains("PauseSaver.ROTATE_MS"));          // ~10 s per piece
        assertTrue(view.contains("listener.exhausted()"));          // nothing showable: paused frame stays
        String playback = source("IptvPlayback.java");
        // The showing check runs before VodRemote.action: the exit key is consumed, never acted on.
        int exit = playback.indexOf("if (saver.showing())");
        int remote = playback.indexOf("VodRemote.action(code");
        assertTrue(exit >= 0 && remote > exit);
        assertTrue(playback.contains("saver.onKeyExit"));
        assertTrue(playback.contains("art.isEmpty()"));             // no art: keep the paused frame
        assertTrue(playback.contains("saverPaused()"));
        assertTrue(playback.contains("public void interacted()"));  // interactions restart the clock
        String controls = source("VodControls.java");
        assertTrue(controls.contains("actions.interacted()"));
        assertTrue(controls.contains("private void rearm()"));      // the idle re-arm is not an interaction
    }

    @Test public void keepAwakeHoldsWhileTheScreensaverShowsThoughPaused() throws Exception {
        assertTrue(KeepAwake.shouldHold(false, true));
        assertFalse(KeepAwake.shouldHold(false, false));
        assertFalse(KeepAwake.shouldHold(false));
        KeepAwake.Gate gate = new KeepAwake.Gate();
        assertTrue(gate.update(false, true));
        assertTrue(gate.held());
        assertTrue(gate.update(false, false));
        assertFalse(gate.held());
        String playback = source("IptvPlayback.java");
        assertTrue(playback.contains("KeepAwake.drive(getWindow(), awake, false, true)"));
    }

    @Test public void versionIsPinnedTo54() throws Exception {
        String rel = "build.gradle";
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, rel);
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        // The unit-test working dir is the app module: build.gradle sits beside it or above.
        if (gradle == null) {
            File f = new File("app/build.gradle");
            gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        assertTrue(gradle.contains("versionCode 153"));
        assertTrue(gradle.contains("versionName '1.3-iptv.143'"));
    }
}
