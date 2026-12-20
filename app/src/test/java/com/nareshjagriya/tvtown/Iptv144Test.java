package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

import static org.junit.Assert.*;

/**
 * #198 (.144): "update tv show once opened" — opening a series title page
 * fetches fresh episodes every time, stored list first, merged in place.
 */
public class Iptv144Test {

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

    @Test public void onlySeriesFetchOnOpen() {
        assertTrue(EpisodeOpenUpdate.shouldFetchOnOpen(true));
        assertFalse("movies/live never fetch episodes on open",
                EpisodeOpenUpdate.shouldFetchOnOpen(false));
    }

    @Test public void openFetchMergesNewEpisodesAndToastOnlyOnGrowth() {
        SortedMap<Integer, List<IptvProgress>> merged =
                EpisodeStore.mergeSeasons(season(10), season(12));
        assertEquals(12, EpisodeOpenUpdate.count(merged));
        assertTrue(EpisodeOpenUpdate.countChanged(season(10), merged));
        assertFalse("same count: no toast",
                EpisodeOpenUpdate.countChanged(season(12), season(12)));
        assertFalse(EpisodeOpenUpdate.countChanged(season(10), null));
        // Shorter partial answer keeps stored and does not toast.
        SortedMap<Integer, List<IptvProgress>> kept =
                EpisodeStore.mergeSeasons(season(10), season(8));
        assertEquals(10, EpisodeOpenUpdate.count(kept));
        assertFalse(EpisodeOpenUpdate.countChanged(season(10), kept));
    }

    @Test public void focusRestoredByEpisodeIdAndSeasonNumber() {
        List<IptvProgress> eps = season(12).get(1);
        assertEquals(9, EpisodeOpenUpdate.restoreSelection(eps, 110, 0));
        assertEquals("vanished episode clamps", 11,
                EpisodeOpenUpdate.restoreSelection(eps, 999, 99));
        assertEquals(0, EpisodeOpenUpdate.restoreSelection(new ArrayList<>(), 110, 3));
        assertEquals(1, EpisodeOpenUpdate.restoreSeason(Arrays.asList(1, 2, 3), 2, 0));
        assertEquals("vanished season clamps", 2,
                EpisodeOpenUpdate.restoreSeason(Arrays.asList(1, 2, 3), 9, 99));
    }

    @Test public void titleOpenShowsStoredThenFetchesFresh() throws Exception {
        String title = source("TitleActivity.java");
        int storedAt = title.indexOf("EpisodeStore.read(getContext(), a.scope, t.id)");
        int fetchAt = title.indexOf("IptvPlayback.loadEpisodes(getContext(), a, parent, true)");
        assertTrue("stored list read on open", storedAt >= 0);
        assertTrue("fresh fetch on open, after stored phase", fetchAt > storedAt);
        assertTrue(title.contains("episodesUpdating = true"));
        assertTrue(title.contains("Updating episodes…"));
        assertTrue("failure keeps stored with a note",
                title.contains("Couldn't update episodes — showing saved list."));
        assertTrue("leaving page ignores landing", title.contains("gen != epLoadGen"));
        assertTrue("account switch ignores landing",
                title.contains("a != IptvAccount.get(getContext())"));
        assertTrue("focus restored by id",
                title.contains("EpisodeOpenUpdate.restoreSelection"));
        assertTrue("manual Refresh episodes button kept",
                title.contains("\"Refresh episodes\""));
        assertTrue("only series load episodes", title.contains("if (t.isSeries()) loadEpisodes();"));
    }

    @Test public void loaderDedupesAndForcedFailureThrows() throws Exception {
        String playback = source("IptvPlayback.java");
        assertTrue(playback.contains("episodeFetches.add(fetchKey)"));
        assertTrue(playback.contains("episodeFetches.remove(fetchKey)"));
        assertTrue("forced failure surfaces so page keeps stored + note",
                playback.contains("if (!force && stored != null) return stored.seasons;"));
        assertTrue(playback.contains("provider returned no episodes"));
    }
}
