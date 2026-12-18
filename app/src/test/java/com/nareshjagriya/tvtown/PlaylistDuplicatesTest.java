package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * R14: a repeated playlist URL must not erase the earlier listing. The SQLite wiring
 * cannot run in JVM unit tests, so these cover the production identity/claim/transfer
 * decisions plus a small in-memory model of the indexing rules in Iptv (placement
 * claim, mint, stale-claim transfer) driven through the duplicate scenarios.
 */
public class PlaylistDuplicatesTest {

    private static final String URL = "https://media.example/ep1.mp4";

    @Test
    public void duplicateUrlsInDifferentPlacementsGetDifferentIdentities() {
        String epA = Iptv.placementIdentity("tv", "Drama", "Show A", 1, 1, URL);
        String epB = Iptv.placementIdentity("tv", "Comedy", "Show B", 1, 1, URL);
        assertNotEquals(epA, epB);
        // Same show, different slot, same URL: two episodes.
        assertNotEquals(epA, Iptv.placementIdentity("tv", "Drama", "Show A", 1, 2, URL));
        // Live/movie: group and kind tell placements apart.
        assertNotEquals(Iptv.placementIdentity("live", "News", "", 0, 0, URL),
                Iptv.placementIdentity("live", "World", "", 0, 0, URL));
        assertNotEquals(Iptv.placementIdentity("live", "News", "", 0, 0, URL),
                Iptv.placementIdentity("movie", "News", "", 0, 0, URL));
        // An exact repeat is the same placement and still collapses to one listing.
        assertEquals(epA, Iptv.placementIdentity("tv", "Drama", "Show A", 1, 1, URL));
        assertEquals(Iptv.placementIdentity("live", "News", "", 0, 0, URL),
                Iptv.placementIdentity("live", "News", null, 0, 0, URL));
    }

    @Test
    public void identityFormatsMatchTheMigrationSeeding() {
        // The v7 migration builds these strings in SQL; the formats must not drift.
        assertEquals("stream:" + URL, Iptv.streamIdentity(URL));
        assertEquals("show:Drama\nShow A", Iptv.showIdentity("Drama", "Show A"));
        assertEquals("place:tv\nDrama\nShow A\n1\n1\n" + URL,
                Iptv.placementIdentity("tv", "Drama", "Show A", 1, 1, URL));
        assertEquals("place:live\nNews\n" + URL,
                Iptv.placementIdentity("live", "News", "", 0, 0, URL));
        assertEquals("tv", Iptv.placementKind("place:tv\nDrama\nShow A\n1\n1\n" + URL));
        assertEquals("live", Iptv.placementKind("place:live\nNews\n" + URL));
        assertEquals("", Iptv.placementKind("stream:" + URL));
        assertEquals("", Iptv.placementKind(null));
    }

    @Test
    public void transferOnlyWhenNoSameKindClaimerRemains() {
        String liveNews = Iptv.placementIdentity("live", "News", "", 0, 0, URL);
        String movieAction = Iptv.placementIdentity("movie", "Action", "", 0, 0, URL);
        // Claimer gone: the moved listing takes the legacy id.
        assertTrue(Iptv.transferAllowed("live", Arrays.asList(liveNews), new HashSet<>()));
        // Claimer still listed: the new duplicate keeps its own minted id.
        assertFalse(Iptv.transferAllowed("live", Arrays.asList(liveNews),
                new HashSet<>(Arrays.asList(liveNews))));
        // A cross-kind claimer still listed does not block: kinds are separate
        // id namespaces (the pre-v7 live+movie shared-id case).
        assertTrue(Iptv.transferAllowed("live", Arrays.asList(movieAction),
                new HashSet<>(Arrays.asList(movieAction))));
        assertTrue(Iptv.transferAllowed("live", new ArrayList<>(), new HashSet<>()));
    }

    @Test
    public void firstMintedPlacementPerUrlIsTheTransferCandidate() {
        List<Iptv.Minted> minted = Arrays.asList(
                new Iptv.Minted("place:live\nWorld\n" + URL, URL, "live", 9, 4),
                new Iptv.Minted("place:live\nSport\n" + URL, URL, "live", 10, 4),
                new Iptv.Minted("place:movie\nAction\nhttps://media.example/f.mp4",
                        "https://media.example/f.mp4", "movie", 11, 5));
        List<Iptv.Minted> first = Iptv.firstMintedPerUrl(minted);
        assertEquals(2, first.size());
        assertEquals(9, first.get(0).id);
        assertEquals(11, first.get(1).id);
    }

    /**
     * In-memory mirror of Iptv's placement allocation (claim the legacy id when
     * unclaimed, mint otherwise, transfer when the claimer vanished). The database
     * code follows the same rules; this pins the behaviour across refreshes.
     */
    private static final class Index {
        final Map<String, Integer> ids = new HashMap<>();
        final Map<String, Integer> titles = new HashMap<>();   // kind/group/name -> id
        final Map<String, Integer> episodes = new HashMap<>(); // show -> episode id
        int next = 1;

        int allocate(String identity) {
            int id = next++;
            ids.put(identity, id);
            return id;
        }

        int placement(String identity, String url, List<Iptv.Minted> minted) {
            Integer existing = ids.get(identity);
            if (existing != null) return existing;
            Integer legacy = ids.get(Iptv.streamIdentity(url));
            if (legacy != null) {
                boolean claimed = false;
                for (Map.Entry<String, Integer> e : ids.entrySet())
                    if (e.getValue().equals(legacy) && e.getKey().startsWith("place:"))
                        claimed = true;
                if (!claimed) {
                    ids.put(identity, legacy);
                    return legacy;
                }
            }
            int id = allocate(identity);
            if (legacy != null)
                minted.add(new Iptv.Minted(identity, url, Iptv.placementKind(identity), id, legacy));
            else ids.put(Iptv.streamIdentity(url), id);
            return id;
        }

        /** One refresh over listings of {kind, group, showOrName, url}. */
        void refresh(String[][] listings) {
            titles.clear();
            episodes.clear();
            List<Iptv.Minted> minted = new ArrayList<>();
            Map<String, String> presentByIdentity = new HashMap<>();
            for (String[] l : listings) {
                boolean series = "tv".equals(l[0]);
                String identity = Iptv.placementIdentity(l[0], l[1], series ? l[2] : "", 1, 1, l[3]);
                int id = placement(identity, l[3], minted);
                presentByIdentity.put(identity, l[0]);
                if (series) episodes.put(l[2], id);
                else titles.put(l[0] + "/" + l[1] + "/" + l[2], id);
            }
            for (Iptv.Minted candidate : Iptv.firstMintedPerUrl(minted)) {
                List<String> claimers = new ArrayList<>();
                for (Map.Entry<String, Integer> e : ids.entrySet())
                    if (e.getValue() == candidate.legacyId && e.getKey().startsWith("place:")
                            && !e.getKey().equals(candidate.identity))
                        claimers.add(e.getKey());
                Set<String> present = new HashSet<>();
                for (String claimer : claimers)
                    if (presentByIdentity.containsKey(claimer)) present.add(claimer);
                if (!Iptv.transferAllowed(candidate.kind, claimers, present)) continue;
                for (String claimer : claimers)
                    if (candidate.kind.equals(Iptv.placementKind(claimer))) ids.remove(claimer);
                ids.put(candidate.identity, candidate.legacyId);
                ids.put("retired:" + candidate.id, candidate.id);
                for (Map.Entry<String, Integer> e : titles.entrySet())
                    if (e.getValue() == candidate.id) e.setValue(candidate.legacyId);
                for (Map.Entry<String, Integer> e : episodes.entrySet())
                    if (e.getValue() == candidate.id) e.setValue(candidate.legacyId);
            }
        }
    }

    @Test
    public void migratedDuplicatesKeepLegacyIdsAndGainTheirOwn() {
        Index index = new Index();
        // Pre-v7 state after migration seeding: the surviving episode parent (Show B)
        // and the visible live group (News) claim the legacy ids 1 and 4.
        index.ids.put(Iptv.streamIdentity(URL), 1);
        index.ids.put(Iptv.placementIdentity("tv", "Comedy", "Show B", 1, 1, URL), 1);
        index.ids.put(Iptv.streamIdentity("https://media.example/news"), 4);
        index.ids.put(Iptv.placementIdentity("live", "News", "", 0, 0,
                "https://media.example/news"), 4);
        index.next = 5;

        String[][] playlist = {
                {"tv", "Drama", "Show A", URL},
                {"tv", "Comedy", "Show B", URL},
                {"live", "News", "News One", "https://media.example/news"},
                {"live", "World", "News One World", "https://media.example/news"}};
        index.refresh(playlist);
        // Both parents have the episode; the surviving one kept the legacy id that
        // resume/restrictions reference, the restored one minted its own.
        assertEquals(Integer.valueOf(1), index.episodes.get("Show B"));
        assertNotEquals(Integer.valueOf(1), index.episodes.get("Show A"));
        assertEquals(Integer.valueOf(4), index.titles.get("live/News/News One"));
        assertNotEquals(Integer.valueOf(4), index.titles.get("live/World/News One World"));

        // A reordered refresh changes nothing.
        Map<String, Integer> titlesBefore = new HashMap<>(index.titles);
        Map<String, Integer> episodesBefore = new HashMap<>(index.episodes);
        index.refresh(new String[][]{playlist[3], playlist[2], playlist[1], playlist[0]});
        assertEquals(titlesBefore, index.titles);
        assertEquals(episodesBefore, index.episodes);
    }

    @Test
    public void groupMoveTransfersTheLegacyId() {
        Index index = new Index();
        index.refresh(new String[][]{{"live", "News", "Solo", "https://media.example/solo"}});
        int legacy = index.titles.get("live/News/Solo");
        index.refresh(new String[][]{{"live", "World", "Solo", "https://media.example/solo"}});
        assertEquals(Integer.valueOf(legacy), index.titles.get("live/World/Solo"));
        // The old group listing returning alongside gets its own id; the moved
        // listing keeps the legacy one.
        index.refresh(new String[][]{
                {"live", "World", "Solo", "https://media.example/solo"},
                {"live", "News", "Solo News", "https://media.example/solo"}});
        assertEquals(Integer.valueOf(legacy), index.titles.get("live/World/Solo"));
        assertNotEquals(Integer.valueOf(legacy), index.titles.get("live/News/Solo News"));
    }
}
