package com.nareshjagriya.tvtown;

import org.json.JSONObject;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * 1.3-iptv.118 (#174): perfecting pass 62 — fresh eyes over the whole app.
 *
 * <p>Item 1 is one hardening by construction, in the #171 shape: no
 * host-visible defect was proved, and the pins below are characterization
 * pins (green before and after on this host). Four stored-record readers
 * took their identity fields (the watchlist/favorite title, a reminder's
 * kind and name, a channel pin's key) from bare {@code optString}, whose
 * reading of a JSON null is the runtime's, not the record's: the desktop
 * {@code org.json} the unit tests run against returns the caller's default,
 * but the app on a TV runs the platform {@code org.json} fork, and this
 * host probe cannot settle that fork's reading. On a fork that coerces
 * {@code JSONObject.NULL} to the string {@code "null"} (the reading older
 * Android forks shipped), a crafted record — and the scoped stores these
 * readers parse are exactly the strings a restored backup plants verbatim —
 * passed every validity gate as a title/kind/name/key literally named
 * "null": a watchlist card so titled, a phantom reminder entry (an unknown
 * kind passes {@code Access.permitted}, so a past-dated one fired "null has
 * been released"), a dead pin. Each reader now refuses an explicit null the
 * way its twins already do ({@code Iptv.clean} checks {@code isNull} first;
 * {@code getString} readers throw into their catches), so the refusal holds
 * on any runtime instead of by probe. Every settled reading is pinned
 * unchanged: plain titles, numeric coercion (the twins' own reading), and
 * the null type/poster defaults.
 */
public class Iptv118Pass62Test {

    private static JSONObject libraryRecord(Object title) throws Exception {
        return new JSONObject()
                .put("scope", "providerA").put("key", "iptv:providerA:movie:155")
                .put("type", "movie").put("title", title)
                .put("poster", "https://provider.example/poster.jpg")
                .put("year", 2008).put("status", 2).put("rating", 9).put("stream_id", 155);
    }

    @Test public void libraryNullTitleIsRefused() throws Exception {
        Library.Entry e = Library.Entry.from(libraryRecord(JSONObject.NULL));
        assertEquals("", e.title);
        assertFalse(e.valid());
    }

    @Test public void favoritesNullTitleIsRefused() throws Exception {
        Favorites.Entry e = Favorites.Entry.from(libraryRecord(JSONObject.NULL));
        assertEquals("", e.title);
        assertFalse(e.valid());
    }

    @Test public void plainAndNumericTitlesStillRead() throws Exception {
        // Settled readings, green before and after: a plain title round-trips,
        // and a numeric title coerces exactly as Iptv.clean's optString does.
        Library.Entry plain = Library.Entry.from(libraryRecord("The Dark Knight"));
        assertEquals("The Dark Knight", plain.title);
        assertTrue(plain.valid());
        Library.Entry numeric = Library.Entry.from(libraryRecord(42));
        assertEquals("42", numeric.title);
        assertTrue(numeric.valid());
        Favorites.Entry favorite = Favorites.Entry.from(libraryRecord("The Dark Knight"));
        assertEquals("The Dark Knight", favorite.title);
        assertTrue(favorite.valid());
    }

    @Test public void libraryNullTypeAndPosterReadTheirDefaults() throws Exception {
        // Settled, green before and after on this host: a null type reads the
        // "movie" optString default (the record's key must still agree with
        // it, so no runtime can land it on a wrong kind), and a null poster
        // reads "" through artwork() as no poster.
        Library.Entry nullType = Library.Entry.from(libraryRecord("The Dark Knight").put("type", JSONObject.NULL));
        assertEquals("movie", nullType.type);
        assertTrue(nullType.valid());
        Library.Entry nullPoster = Library.Entry.from(libraryRecord("The Dark Knight").put("poster", JSONObject.NULL));
        assertTrue(nullPoster.valid());
        assertNull(nullPoster.poster);
    }

    private static String reminderRecord(Object kind, Object name) throws Exception {
        return new JSONObject().put("kind", kind).put("name", name)
                .put("year", 2026).put("tmdb", 7).put("releaseMs", 5000L).put("created", 1L).toString();
    }

    @Test public void reminderNullKindOrNameIsRefused() throws Exception {
        assertNull(Reminders.parse("k", reminderRecord(JSONObject.NULL, "Example")));
        assertNull(Reminders.parse("k", reminderRecord("movie", JSONObject.NULL)));
    }

    @Test public void plainReminderStillParses() throws Exception {
        Reminders.Entry e = Reminders.parse("k", reminderRecord("movie", "Example"));
        assertNotNull(e);
        assertEquals("movie", e.kind);
        assertEquals("Example", e.name);
        assertEquals(2026, e.year);
        assertEquals(5000L, e.releaseMs);
    }

    @Test public void channelPinNullKeyIsSkipped() throws Exception {
        String raw = "[{\"k\":null,\"g\":\"News\",\"i\":5},{\"k\":\"a|News\",\"g\":\"News\",\"i\":7}]";
        List<ChannelOrder.Pin> pins = ChannelOrder.pinsFrom(raw);
        assertEquals(1, pins.size());
        assertEquals("a|News", pins.get(0).key);
        assertEquals("News", pins.get(0).group);
        assertEquals(7, pins.get(0).id);
    }

    @Test public void plainChannelPinsStillRead() {
        List<ChannelOrder.Pin> pins = ChannelOrder.pinsFrom("[{\"k\":\"a|News\",\"g\":\"News\",\"i\":7}]");
        assertEquals(1, pins.size());
        assertEquals("a|News", pins.get(0).key);
        assertEquals("News", pins.get(0).group);
        assertEquals(7, pins.get(0).id);
        assertTrue(ChannelOrder.pinsFrom("").isEmpty());
        assertTrue(ChannelOrder.pinsFrom("not json").isEmpty());
    }
}
