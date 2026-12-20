package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

import static org.junit.Assert.*;

/**
 * #196 (.143): library "Partially updated" + stale episodes (10 shown, 12 at
 * the provider) + Skip intro/outro. Root cause of the stale list: the title
 * page claimed the one stale-refetch attempt, then the shared loader claimed
 * again, was refused, and served the stale list forever.
 */
public class Iptv143Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file);
        return "";
    }

    private static IptvProgress ep(int id, int number) {
        IptvProgress ep = new IptvProgress("scopeA", "series", id, 42,
                "S1 E" + number, "mkv", "");
        ep.season = 1;
        ep.episodeNumber = number;
        return ep;
    }

    private static SortedMap<Integer, List<IptvProgress>> season(int count) {
        SortedMap<Integer, List<IptvProgress>> seasons = new TreeMap<>();
        List<IptvProgress> eps = new ArrayList<>();
        for (int i = 1; i <= count; i++) eps.add(ep(100 + i, i));
        seasons.put(1, eps);
        return seasons;
    }

    @Test public void titlePageNoLongerClaimsTheFetchAttemptItself() throws Exception {
        String title = source("TitleActivity.java");
        assertFalse("double-claim was the stale-episodes root cause",
                title.contains("claimFetchAttempt"));
        // #198 (.144): open now force-fetches; the double-claim stays gone.
        assertTrue(title.contains("IptvPlayback.loadEpisodes(getContext(), a, parent, true)"));
        assertTrue("per-show manual refresh entry", title.contains("\"Refresh episodes\""));
        assertTrue(title.contains("loadEpisodes(getContext(), a, parent, true)"));
        String playback = source("IptvPlayback.java");
        assertTrue(playback.contains("EpisodeStore.claimFetchAttempt"));
        assertTrue(playback.contains("EpisodeStore.mergeSeasons"));
    }

    @Test public void newEpisodesAppendAndShortFetchKeepsStored() {
        // 10 stored, provider now lists 12: the fresh list wins whole.
        SortedMap<Integer, List<IptvProgress>> merged =
                EpisodeStore.mergeSeasons(season(10), season(12));
        assertEquals(12, merged.get(1).size());
        assertEquals(112, merged.get(1).get(11).id);
        // A partial provider answer (8 of 10) never drops stored episodes.
        SortedMap<Integer, List<IptvProgress>> kept =
                EpisodeStore.mergeSeasons(season(10), season(8));
        assertEquals(10, kept.get(1).size());
        // Empty fetch keeps stored; no stored takes fetched.
        assertEquals(10, EpisodeStore.mergeSeasons(season(10), new TreeMap<>()).get(1).size());
        assertEquals(12, EpisodeStore.mergeSeasons(null, season(12)).get(1).size());
    }

    @Test public void panelGuideMarkingIsNotAPartialRefresh() throws Exception {
        String guide = source("GuideData.java");
        int at = guide.indexOf("case PANEL_MARKED_STALE:");
        assertTrue(at >= 0);
        String block = guide.substring(at, guide.indexOf("case KEPT_PREVIOUS:", at));
        assertTrue(block.contains("RefreshCore.Status.UPDATED"));
        assertFalse(block.contains("RefreshCore.Status.PARTIAL"));
        // And when something really lags, the row names it.
        assertEquals("Partially updated — Guide, Discovery not fully updated",
                ManualRefresh.shortOutcome(new RefreshCore.Report()
                        .record(RefreshCore.Component.LIVE, RefreshCore.Status.UPDATED, "")
                        .record(RefreshCore.Component.SERIES, RefreshCore.Status.UPDATED, "")
                        .record(RefreshCore.Component.GUIDE, RefreshCore.Status.KEPT_PREVIOUS, "offline")
                        .record(RefreshCore.Component.DISCOVERY, RefreshCore.Status.PARTIAL, "kept some")));
        assertEquals("Updated", ManualRefresh.shortOutcome(new RefreshCore.Report()
                .record(RefreshCore.Component.LIVE, RefreshCore.Status.UPDATED, "")
                .record(RefreshCore.Component.SERIES, RefreshCore.Status.UPDATED, "")
                .record(RefreshCore.Component.GUIDE, RefreshCore.Status.UPDATED,
                        "12 panel listings refresh as channels are viewed")));
    }

    @Test public void skipIntroJumpsClampedAndNeverPastTheEnd() {
        assertEquals(85_000, SkipSegments.introTarget(0, 3_600_000, 85));
        assertEquals(95_000, SkipSegments.introTarget(10_000, 3_600_000, 85));
        assertEquals(60_000, SkipSegments.introTarget(0, 3_600_000, 60));
        // Near the end the seek stays inside the title: no ended/watched trigger.
        assertEquals(3_595_000, SkipSegments.introTarget(3_590_000, 3_600_000, 120));
        assertEquals(85, SkipSegments.clampIntro(999));
        assertEquals(120, SkipSegments.clampIntro(120));
    }

    @Test public void skipOutroLandsInCreditsTailAndNeverBackwards() {
        assertEquals(3_570_000, SkipSegments.outroTarget(600_000, 3_600_000));
        assertEquals(3_580_000, SkipSegments.outroTarget(3_580_000, 3_600_000));
        assertEquals(600_000, SkipSegments.outroTarget(600_000, 0));
    }

    @Test public void skipButtonsWiredIntoPlayerAndSettings() throws Exception {
        String vod = source("VodControls.java");
        assertTrue(vod.contains("\"Skip intro\"") && vod.contains("\"Skip outro\""));
        assertTrue(vod.contains("SkipSegments.shown(activity)"));
        String playback = source("IptvPlayback.java");
        assertTrue(playback.contains("skipIntroSegment()"));
        assertTrue(playback.contains("skipOutroSegment()"));
        // Outro to next episode must not mark the current one watched.
        int at = playback.indexOf("private void skipOutroSegment()");
        String block = playback.substring(at, playback.indexOf("private void playNextEpisode()", at));
        assertFalse(block.contains("saveFinished"));
        assertFalse(block.contains("ended = true"));
        String home = source("HomeView.java");
        assertTrue(home.contains("Skip intro/outro buttons"));
        assertTrue(home.contains("Intro skip length"));
    }
}
