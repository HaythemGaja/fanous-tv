package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

import static org.junit.Assert.*;

/** R6: persisted series episodes — round-trip, identity validation, invalidation. */
public class EpisodeStoreTest {

    private static IptvProgress episode(String scope, int seriesId, int id, int season, int number) {
        IptvProgress ep = new IptvProgress(scope, "series", id, seriesId,
                "S" + season + " E" + number + " · Title", "mkv", "https://img.test/" + id + ".jpg");
        ep.season = season;
        ep.episodeNumber = number;
        ep.category = "Drama";
        return ep;
    }

    private static SortedMap<Integer, List<IptvProgress>> seasons(String scope, int seriesId) {
        SortedMap<Integer, List<IptvProgress>> seasons = new TreeMap<>();
        List<IptvProgress> one = new ArrayList<>();
        one.add(episode(scope, seriesId, 101, 1, 1));
        one.add(episode(scope, seriesId, 102, 1, 2));
        List<IptvProgress> two = new ArrayList<>();
        two.add(episode(scope, seriesId, 201, 2, 1));
        seasons.put(1, one);
        seasons.put(2, two);
        return seasons;
    }

    @Test public void episodeListRoundTripsWithIdentityIntact() throws Exception {
        String json = EpisodeStore.encode("scopeA", 42, 3, seasons("scopeA", 42));
        EpisodeStore.Stored stored = EpisodeStore.decode(json, "scopeA", 42, 3);
        assertNotNull(stored);
        assertFalse(stored.stale);
        assertEquals(3, stored.generation);
        assertEquals(2, stored.seasons.size());
        IptvProgress ep = stored.seasons.get(1).get(1);
        assertEquals(102, ep.id);
        assertEquals(42, ep.seriesId);
        assertEquals("scopeA", ep.scope);
        assertEquals(1, ep.season);
        assertEquals(2, ep.episodeNumber);
        assertEquals("mkv", ep.extension);
        assertEquals(201, stored.seasons.get(2).get(0).id);
    }

    @Test public void manualRefreshGenerationMarksStoredEpisodesStale() throws Exception {
        String json = EpisodeStore.encode("scopeA", 42, 3, seasons("scopeA", 42));
        // Same generation: served on reopen with no refetch.
        assertFalse(EpisodeStore.decode(json, "scopeA", 42, 3).stale);
        // Refresh data advanced the generation: stale — refetch once, this is the fallback.
        EpisodeStore.Stored stale = EpisodeStore.decode(json, "scopeA", 42, 4);
        assertNotNull(stale);
        assertTrue(stale.stale);
        assertEquals(2, stale.seasons.size());
    }

    @Test public void foreignOrCorruptEpisodeListsAreNeverServed() throws Exception {
        String json = EpisodeStore.encode("scopeA", 42, 3, seasons("scopeA", 42));
        assertNull(EpisodeStore.decode(json, "scopeB", 42, 3));
        assertNull(EpisodeStore.decode(json, "scopeA", 43, 3));
        assertNull(EpisodeStore.decode("not json", "scopeA", 42, 3));
        assertNull(EpisodeStore.decode("{\"scope\":\"scopeA\",\"series\":42,\"seasons\":{}}",
                "scopeA", 42, 3));
        // An episode belonging to another series poisons the whole list.
        SortedMap<Integer, List<IptvProgress>> mixed = seasons("scopeA", 42);
        mixed.get(1).add(episode("scopeA", 99, 999, 1, 3));
        assertNull(EpisodeStore.decode(
                EpisodeStore.encode("scopeA", 42, 3, mixed), "scopeA", 42, 3));
    }

    @Test public void tmdbSeasonMetadataRoundTripsAndGoesStale() throws Exception {
        Map<Integer, Tmdb.Episode> episodes = new TreeMap<>();
        episodes.put(1, new Tmdb.Episode(1, "Pilot", "It begins.", "2024-01-01", 52, 8.4,
                "https://image.tmdb.org/t/p/w500/still.jpg"));
        episodes.put(2, new Tmdb.Episode(2, "Second", "", "", 0, 0, null));
        String json = EpisodeStore.encodeTmdbSeason("scopeA", 42, 1, 3, episodes);
        EpisodeStore.StoredSeason stored =
                EpisodeStore.decodeTmdbSeason(json, "scopeA", 42, 1, 3);
        assertNotNull(stored);
        assertFalse(stored.stale);
        assertEquals("Pilot", stored.episodes.get(1).name);
        assertEquals(52, stored.episodes.get(1).runtime);
        assertEquals(8.4, stored.episodes.get(1).rating, 0.001);
        assertNull(stored.episodes.get(2).still);
        assertTrue(EpisodeStore.decodeTmdbSeason(json, "scopeA", 42, 1, 4).stale);
        assertNull(EpisodeStore.decodeTmdbSeason(json, "scopeA", 42, 2, 3));
        assertNull(EpisodeStore.decodeTmdbSeason(json, "scopeB", 42, 1, 3));
    }
}
