package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

public class LibraryTest {

    @Test
    public void titleIdsAreScopedToTheIptvSource() {
        Catalog.Title t = new Catalog.Title(155,"movie","Example","","",0);
        t.iptvScope="providerA";
        assertEquals("iptv:providerA:movie:155",Library.keyOf(t));
        t.iptvScope="providerB";
        assertEquals("iptv:providerB:movie:155",Library.keyOf(t));
    }

    @Test
    public void entriesSurviveARoundTripAndBadOnesAreRefused() throws Exception {
        JSONObject o = new JSONObject().put("scope","providerA").put("key", "iptv:providerA:movie:155").put("type", "movie").put("title", "The Dark Knight")
                .put("poster", "https://provider.example/poster.jpg").put("year", 2008).put("status", 2)
                .put("rating", 9).put("tomato", 94).put("tmdb", 155).put("imdb", 9.1).put("time", 5L);
        Library.Entry e = Library.Entry.from(o);
        assertTrue(e.valid());
        Library.Entry back = Library.Entry.from(e.json());
        assertEquals(9, back.rating);
        assertEquals(Library.WATCHED, back.status);
        assertEquals("The Dark Knight", back.title);
        // Out-of-range values are clamped; odd keys and non-network posters are refused.
        Library.Entry odd = Library.Entry.from(new JSONObject().put("key", "../etc").put("title", "x").put("rating", 99)
                .put("status", 7).put("poster", "file:///poster.jpg"));
        assertFalse(odd.valid());
        assertEquals(10, odd.rating);
        assertEquals(Library.WATCHED, odd.status);
        assertEquals(null, odd.poster);
    }

    @Test
    public void imagesAreDecodedNoBiggerThanNeeded() {
        // maxWidth is 1920 until init() (the screen width).
        assertEquals(1, ImageCache.sampleFor(1920, "https://provider.example/art/maxres.jpg", 0));   // thumbnails: half the screen
        assertEquals(1, ImageCache.sampleFor(780, "https://provider.example/w780/x.jpg", 0));
        assertEquals(1, ImageCache.sampleFor(320, "https://provider.example/art/mqdefault.jpg", 0));
        assertEquals(4, ImageCache.sampleFor(1920, "https://provider.example/w1280/x.jpg", 400));   // a card's own width
    }
}
