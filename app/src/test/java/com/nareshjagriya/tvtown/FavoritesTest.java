package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class FavoritesTest {

    private static Catalog.Title title(String type, int id) {
        Catalog.Title t = new Catalog.Title(id, type, "Example", "", "", 0);
        t.iptvScope = "providerA";
        t.iptvGroup = "g1";
        t.iptvGroupName = "Movies HD";
        return t;
    }

    @Test public void identityIsTheWatchlistKeyNeverAListPosition() {
        Catalog.Title movie = title(Iptv.MOVIE, 155);
        assertEquals("iptv:providerA:movie:155", Favorites.keyOf(movie));
        assertEquals(Library.keyOf(movie), Favorites.keyOf(movie));
        movie.iptvScope = "providerB";
        assertEquals("iptv:providerB:movie:155", Favorites.keyOf(movie));
        assertTrue(Favorites.eligible(title(Iptv.MOVIE, 1)));
        assertTrue(Favorites.eligible(title(Iptv.SERIES, 1)));
        assertFalse(Favorites.eligible(title(Iptv.LIVE, 1)));   // #65: movies and series only
        Catalog.Title chart = title(Iptv.MOVIE, 1);
        chart.iptvScope = null;   // a chart-only title has no watchlist identity to store
        assertFalse(Favorites.eligible(chart));
        Catalog.Title noId = title(Iptv.MOVIE, 0);
        assertFalse(Favorites.eligible(noId));
    }

    @Test public void entriesSurviveARoundTripAndBadOnesAreRefused() throws Exception {
        JSONObject o = new JSONObject().put("scope", "providerA").put("key", "iptv:providerA:movie:155")
                .put("type", "movie").put("title", "The Dark Knight")
                .put("poster", "https://provider.example/poster.jpg").put("year", 2008)
                .put("group", "g9").put("group_name", "Movies HD").put("stream_id", 155)
                .put("imdb", 9.1).put("time", 42L);
        Favorites.Entry e = Favorites.Entry.from(o);
        assertTrue(e.valid());
        Favorites.Entry back = Favorites.Entry.from(e.json());
        assertEquals("iptv:providerA:movie:155", back.key);
        assertEquals("The Dark Knight", back.title);
        assertEquals(155, back.streamId);
        assertEquals("g9", back.group);
        assertEquals(42L, back.time);
        // A key that does not name this scope/type/stream, a live channel, and a
        // non-network poster are all refused, exactly as watchlist entries are.
        Favorites.Entry oddKey = Favorites.Entry.from(new JSONObject(o.toString()).put("key", "iptv:providerA:movie:999"));
        assertFalse(oddKey.valid());
        Favorites.Entry live = Favorites.Entry.from(new JSONObject(o.toString())
                .put("key", "iptv:providerA:live:155").put("type", "live"));
        assertFalse(live.valid());
        Favorites.Entry oddPoster = Favorites.Entry.from(new JSONObject(o.toString()).put("poster", "file:///poster.jpg"));
        assertEquals(null, oddPoster.poster);
    }

    @Test public void snapshotTitleKeepsTheStoredIdentity() throws Exception {
        Favorites.Entry e = Favorites.Entry.from(new JSONObject()
                .put("scope", "providerA").put("key", "iptv:providerA:tv:77").put("type", "tv")
                .put("title", "A Series").put("poster", "https://provider.example/p.jpg")
                .put("group", "g3").put("group_name", "Series HD").put("year", 2021).put("stream_id", 77));
        assertTrue(e.valid());
        Catalog.Title t = Favorites.fromEntry(e);
        assertEquals("providerA", t.iptvScope);
        assertEquals(Iptv.SERIES, t.type);
        assertEquals(77, t.id);
        assertEquals("g3", t.iptvGroup);
        // The same key the watchlist would write: a refresh that renumbers list
        // positions cannot orphan the favorite, because the key never named one.
        assertEquals(e.key, t.key());
        assertEquals(Library.keyOf(t), e.key);
        assertEquals(2021, t.year);
    }

    @Test public void menuActionsAreWordedForTheTitlesState() {
        assertEquals(Arrays.asList(Favorites.Action.PLAY, Favorites.Action.ADD_FAVORITE, Favorites.Action.LOCK),
                Favorites.menuActions(false, false));
        assertEquals(Arrays.asList(Favorites.Action.PLAY, Favorites.Action.REMOVE_FAVORITE, Favorites.Action.LOCK),
                Favorites.menuActions(true, false));
        assertEquals(Arrays.asList(Favorites.Action.PLAY, Favorites.Action.REMOVE_FAVORITE, Favorites.Action.UNLOCK),
                Favorites.menuActions(true, true));
        assertEquals("Play", Favorites.menuLabel(Favorites.Action.PLAY));
        assertEquals("Add to favorites", Favorites.menuLabel(Favorites.Action.ADD_FAVORITE));
        assertEquals("Remove from favorites", Favorites.menuLabel(Favorites.Action.REMOVE_FAVORITE));
        assertEquals("Lock", Favorites.menuLabel(Favorites.Action.LOCK));
        assertEquals("Unlock", Favorites.menuLabel(Favorites.Action.UNLOCK));
    }

    @Test public void newestFirstAndVisibleFiltering() {
        Favorites.Entry older = entry(1), newer = entry(2);
        older.time = 10;
        newer.time = 20;
        List<Favorites.Entry> entries = new java.util.ArrayList<>(Arrays.asList(older, newer));
        Favorites.sortNewestFirst(entries);
        assertEquals(Arrays.asList(newer, older), entries);
        // The visible filter is the kids/hidden rule's seam: only what passes shows.
        Favorites.Entry approved = entry(3), unapproved = entry(4);
        List<Favorites.Entry> kept = Favorites.filterVisible(
                Arrays.asList(approved, null, unapproved), e -> e.streamId == 3);
        assertEquals(Arrays.asList(approved), kept);
        assertTrue(Favorites.filterVisible(null, e -> true).isEmpty());
    }

    private static Favorites.Entry entry(int streamId) {
        Favorites.Entry e = new Favorites.Entry();
        e.scope = "providerA";
        e.type = Iptv.MOVIE;
        e.streamId = streamId;
        e.key = "iptv:providerA:movie:" + streamId;
        e.title = "Title " + streamId;
        return e;
    }
}
