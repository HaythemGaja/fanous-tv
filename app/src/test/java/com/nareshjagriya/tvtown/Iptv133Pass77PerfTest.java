package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;

/**
 * #189 (pass 77 performance): the three measured-waste fixes.
 * Episode cards are drawn only in their window, the library parse is memoised
 * by (scope, revision, raw count) with fresh filtering and copied entries, and
 * the Discover hero overview layout is rebuilt only when its key changes.
 */
public class Iptv133Pass77PerfTest {

    // ---- EpisodeCard.visibleWindow (TitleActivity's design geometry) ----

    private static void window(int[] want, float firstTop, float step, float cardH, int count, float scroll, float viewport) {
        assertArrayEquals(want, EpisodeCard.visibleWindow(firstTop, step, cardH, count, scroll, viewport));
    }

    @Test
    public void episodeWindowCoversOnlyTheViewportPlusOneCard() {
        // TitleActivity: first card top 1260, step 288, card 264, viewport 1080.
        window(new int[]{0, 0}, 1260, 288, 264, 0, 0, 1080);
        window(new int[]{0, 200}, 1260, 288, 264, 200, 0, 100000);                      // huge viewport: all
        window(new int[]{0, 1}, 1260, 288, 264, 200, 0, 1080);                          // page at top: margin card only
        window(new int[]{4, 10}, 1260, 288, 264, 200, 2700, 1080);                      // scrolled to card 5's top
        window(new int[]{200, 200}, 1260, 288, 264, 200, 7020 + 200 * 288, 1080);       // past the end: nothing
        window(new int[]{0, 200}, 1260, 0, 264, 200, 2700, 1080);                       // no row step: draw all, as before
    }

    @Test
    public void episodeWindowIncludesCardsExactlyOnTheMarginEdges() {
        // lo = 300-100 = 200 (card 1's bottom), hi = 300+200+100 = 600 (card 6's top).
        window(new int[]{1, 7}, 0, 100, 100, 10, 300, 200);
        window(new int[]{0, 3}, 100, 100, 100, 3, 0, 1000);
    }

    // ---- Library parse memo ----

    @Test
    public void libraryMemoIsStaleOnlyWhenItsKeyChanges() {
        assertFalse(Library.memoStale("scopeA", 7, 42, "scopeA", 7, 42));
        assertTrue(Library.memoStale("scopeA", 8, 42, "scopeA", 7, 42));    // a write bumped the revision
        assertTrue(Library.memoStale("scopeA", 7, 43, "scopeA", 7, 42));    // an outside change altered the store size
        assertTrue(Library.memoStale("scopeB", 7, 42, "scopeA", 7, 42));    // another source's list file
        assertTrue(Library.memoStale(null, 7, 42, "scopeA", 7, 42));
        assertFalse(Library.memoStale(null, 7, 42, null, 7, 42));
        assertTrue(Library.memoStale("scopeA", 0, 0, null, -1, -1));        // first call ever
    }

    @Test
    public void libraryEntryCopiesAreIndependentOfTheMemoisedParse() throws Exception {
        JSONObject o = new JSONObject().put("scope", "providerA").put("key", "iptv:providerA:tv:155")
                .put("type", "tv").put("title", "Example").put("poster", "https://image.tmdb.org/t/p/w500/x.jpg")
                .put("year", 2008).put("status", Library.WANT).put("rating", 8).put("imdb", 9.1)
                .put("time", 99L).put("genres", new org.json.JSONArray().put("Drama"));
        Library.Entry e = Library.Entry.from(o);
        Library.Entry copy = e.copy();
        assertEquals(e.title, copy.title);
        assertEquals(e.scope, copy.scope);
        assertEquals(e.key, copy.key);
        assertEquals(e.type, copy.type);
        assertEquals(e.poster, copy.poster);
        assertEquals(e.year, copy.year);
        assertEquals(e.status, copy.status);
        assertEquals(e.rating, copy.rating);
        assertEquals(e.streamId, copy.streamId);
        assertEquals(e.imdb, copy.imdb, 0.0001);
        assertEquals(e.time, copy.time);
        assertEquals(e.genres, copy.genres);
        copy.status = Library.WATCHED;              // finished() marks its copy, never the memo
        copy.genres.add("Crime");
        copy.title = "Changed";
        assertEquals(Library.WANT, e.status);
        assertEquals(Arrays.asList("Drama"), e.genres);
        assertEquals("Example", e.title);
    }

    // ---- Discover hero overview cache key ----

    @Test
    public void overviewLayoutIsStaleOnlyWhenItsKeyChanges() {
        assertFalse(DiscoverActivity.overviewStale("text", 1000, 1.5f, "text", 1000, 1.5f));
        assertTrue(DiscoverActivity.overviewStale("other", 1000, 1.5f, "text", 1000, 1.5f));
        assertTrue(DiscoverActivity.overviewStale("text", 1200, 1.5f, "text", 1000, 1.5f));
        assertTrue(DiscoverActivity.overviewStale("text", 1000, 2f, "text", 1000, 1.5f));
        assertTrue(DiscoverActivity.overviewStale("text", 1000, 1.5f, null, -1, -1));
    }
}
