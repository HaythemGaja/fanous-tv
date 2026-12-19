package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 1.3-iptv.85 (#141): the perfecting pass 30 — fresh eyes over the whole app.
 * Pins: the watchlist/favorite score mirrors clamp their imdb like every
 * sibling score (the watchlist lines print it raw); failover content keys
 * refuse a cleaned-empty name instead of sharing one key across nameless
 * titles; channel pin identity keeps distinct nameless channels apart;
 * damaged pin/order rows skip instead of discarding every good row with
 * them; a junk element skips in the watchlist import instead of aborting
 * it; the resume mirror clamps its negative counts. Findings are in the
 * CHANGELOG #141 entry.
 */
public class Iptv85Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    private static String method(String src, String signature, int span) throws Exception {
        int at = src.indexOf(signature);
        assertTrue(at > 0);
        return src.substring(at, Math.min(src.length(), at + span));
    }

    /** A minimal in-memory SharedPreferences, as in ChannelOrderTest, so the real readers run. */
    private static final class MemoryPrefs implements android.content.SharedPreferences {
        final Map<String, Object> values = new HashMap<>();

        @Override public Map<String, ?> getAll() { return new HashMap<>(values); }
        @Override public String getString(String key, String def) {
            Object v = values.get(key);
            return v instanceof String ? (String) v : def;
        }
        @Override public java.util.Set<String> getStringSet(String key, java.util.Set<String> def) { return def; }
        @Override public int getInt(String key, int def) {
            Object v = values.get(key);
            return v instanceof Integer ? (Integer) v : def;
        }
        @Override public long getLong(String key, long def) {
            Object v = values.get(key);
            return v instanceof Long ? (Long) v : def;
        }
        @Override public float getFloat(String key, float def) {
            Object v = values.get(key);
            return v instanceof Float ? (Float) v : def;
        }
        @Override public boolean getBoolean(String key, boolean def) {
            Object v = values.get(key);
            return v instanceof Boolean ? (Boolean) v : def;
        }
        @Override public boolean contains(String key) { return values.containsKey(key); }
        @Override public Editor edit() {
            return new Editor() {
                private final Map<String, Object> pending = new HashMap<>();
                private boolean clear;
                @Override public Editor putString(String k, String v) { pending.put(k, v); return this; }
                @Override public Editor putStringSet(String k, java.util.Set<String> v) { pending.put(k, v); return this; }
                @Override public Editor putInt(String k, int v) { pending.put(k, v); return this; }
                @Override public Editor putLong(String k, long v) { pending.put(k, v); return this; }
                @Override public Editor putFloat(String k, float v) { pending.put(k, v); return this; }
                @Override public Editor putBoolean(String k, boolean v) { pending.put(k, v); return this; }
                @Override public Editor remove(String k) { pending.put(k, null); return this; }
                @Override public Editor clear() { clear = true; return this; }
                @Override public boolean commit() {
                    if (clear) values.clear();
                    for (Map.Entry<String, Object> e : pending.entrySet()) {
                        if (e.getValue() == null) values.remove(e.getKey());
                        else values.put(e.getKey(), e.getValue());
                    }
                    return true;
                }
                @Override public void apply() { commit(); }
            };
        }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { }
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { }
    }

    private static android.content.Context contextWith(MemoryPrefs prefs) {
        return new android.content.ContextWrapper(null) {
            @Override public android.content.SharedPreferences getSharedPreferences(String name, int mode) {
                return prefs;
            }
        };
    }

    private static Catalog.Title channel(String name, String group, int id) {
        Catalog.Title t = new Catalog.Title(id, Iptv.LIVE, name, "", "", 0);
        t.iptvScope = "scope";
        t.iptvGroup = group;
        return t;
    }

    private static List<String> titles(List<Catalog.Title> list) {
        List<String> out = new ArrayList<>();
        for (Catalog.Title t : list) out.add(t.title);
        return out;
    }

    // ---- the watchlist/favorite score mirrors clamp imdb -----------------------------------------

    @Test public void watchlistAndFavoriteScoresAreClampedLikeTheirRatings() throws Exception {
        // Library.Entry.from clamped rating/status/tomato but read imdb raw, and
        // the watchlist lines print entry.imdb verbatim ("★ %.1f"): a crafted
        // backup/import score of 9999 displayed as-is. The mirror now reads it
        // through MediaRating.valid, as IptvProgress.read already did. Favorites
        // carries the same mirror (its card resolves through the Title, which
        // also guards — the reader clamps regardless).
        assertEquals(0.0, Library.Entry.from(new JSONObject().put("imdb", 9999)).imdb, 0.0);
        assertEquals(0.0, Library.Entry.from(new JSONObject().put("imdb", -3)).imdb, 0.0);
        assertEquals(0.0, Library.Entry.from(new JSONObject("{\"imdb\":1e999}")).imdb, 0.0);
        assertEquals(8.5, Library.Entry.from(new JSONObject().put("imdb", 8.5)).imdb, 0.0);
        assertEquals(0.0, Favorites.Entry.from(new JSONObject().put("imdb", 9999)).imdb, 0.0);
        assertEquals(7.25, Favorites.Entry.from(new JSONObject().put("imdb", 7.25)).imdb, 0.0);
    }

    // ---- nameless titles share no failover content key ---------------------------------------------

    @Test public void namelessTitlesShareNoFailoverContentKey() {
        // A cleaned-empty name built "movie::0" / "live:" / "episode::s:e", so
        // every nameless title remembered (and audio-picked) under every other
        // nameless title's key. The builders now refuse the empty identity;
        // remembered()/rememberSource() already refuse "", and the player
        // audio key falls back to kind/id. Real names are unchanged.
        assertEquals("", Failover.movieKey("!!!"));
        assertEquals("", Failover.movieKey("???"));
        assertEquals("", Failover.movieKey(null));
        assertEquals("", Failover.movieKey(""));
        assertEquals("", Failover.liveContentKey("!!!"));
        assertEquals("", Failover.episodeKey("!!!", 1, 2));
        assertEquals("", Failover.episodeKey(null, 1, 2));
        assertEquals("movie:heat:1995", Failover.movieKey("Heat 1995"));
        assertEquals("live:heat", Failover.liveContentKey("Heat"));
        assertEquals("episode:heat:1:2", Failover.episodeKey("Heat", 1, 2));
    }

    // ---- nameless channels keep their own pin identity -------------------------------------------------

    @Test public void namelessChannelsKeepTheirOwnPinIdentity() {
        // ChannelOrder.key fell back to "|group" for every cleaned-empty name:
        // distinct nameless channels deduped to one on the shelf and their pins
        // were interchangeable. The raw spelling now separates them; identical
        // raw spellings in one group still collapse (true duplicates).
        assertFalse(ChannelOrder.key("!!!", "g").equals(ChannelOrder.key("???", "g")));
        assertEquals(ChannelOrder.key("!!!", "g"), ChannelOrder.key("!!!", "g"));
        assertEquals(ChannelOrder.key("MBC", "arabic"), ChannelOrder.key("AR | MBC HD", "arabic"));
        List<Catalog.Title> provider = Arrays.asList(
                channel("!!!", "g", 1), channel("???", "g", 2), channel("Alpha", "g", 3));
        assertEquals(Arrays.asList("!!!", "???", "Alpha"),
                titles(ChannelOrder.applySavedOrder(provider, null)));
        List<Catalog.Title> dupes = Arrays.asList(
                channel("!!!", "g", 1), channel("!!!", "g", 4), channel("Alpha", "g", 3));
        assertEquals(Arrays.asList("!!!", "Alpha"),
                titles(ChannelOrder.applySavedOrder(dupes, null)));
    }

    // ---- damaged channel-order rows skip -----------------------------------------------------------

    @Test public void damagedPinRowsSkipInsteadOfDiscardingEveryPin() {
        // pins() read each row with getJSONObject/getString inside one catch:
        // a single damaged row (a crafted-but-type-valid backup string reaches
        // here) discarded every pin. Rows now skip, as categoryOrder's reader
        // in the same file already did.
        MemoryPrefs prefs = new MemoryPrefs();
        prefs.values.put("pins",
                "[{\"k\":\"a|g\",\"g\":\"g\",\"i\":1},42,{\"g\":\"g\",\"i\":2},{\"k\":\"b|g\",\"g\":\"g\",\"i\":3}]");
        List<ChannelOrder.Pin> pins = ChannelOrder.pins(contextWith(prefs), "acct");
        assertEquals(2, pins.size());
        assertEquals("a|g", pins.get(0).key);
        assertEquals("b|g", pins.get(1).key);
    }

    @Test public void damagedGroupOrderRowsSkipInsteadOfDiscardingTheOrder() {
        MemoryPrefs prefs = new MemoryPrefs();
        prefs.values.put("order/news", "[\"k1\",{\"x\":1},\"k2\",\"\"]");
        assertEquals(Arrays.asList("k1", "k2"),
                ChannelOrder.groupOrder(contextWith(prefs), "acct", "news"));
    }

    // ---- a junk import element skips -----------------------------------------------------------------

    @Test public void importSkipsJunkElements() throws Exception {
        // importFrom fed optJSONObject(i) straight into Entry.from: one junk
        // element (null, a string) threw NullPointerException into the outer
        // catch and the whole import returned -1, valid titles after it lost.
        // The loop now skips the element. (File-bound path: source shape, the
        // standing arrangement for Android-bound readers.)
        String library = source("Library.java");
        String imp = method(library, "static int importFrom(Context ctx)", 1400);
        assertTrue(imp.contains("optJSONObject(i)"));
        assertTrue(imp.contains("if (row == null) continue"));
    }

    // ---- the resume mirror clamps its counts ---------------------------------------------------------

    @Test public void resumeMirrorClampsNegativeCounts() {
        // IptvProgress.read clamped rating but took pos/dur/watches raw: a
        // crafted record's negative position reached the player's seek, and
        // its watches could wrap the live counter. Valid records round-trip
        // unchanged.
        IptvProgress odd = IptvProgress.read("{\"scope\":\"s\",\"kind\":\"movie\",\"id\":1,"
                + "\"name\":\"X\",\"ext\":\"mp4\",\"pos\":-5,\"dur\":-9,\"watches\":-3}");
        assertEquals(0, odd.position);
        assertEquals(0, odd.duration);
        assertEquals(0, odd.watches);
        IptvProgress fine = IptvProgress.read("{\"scope\":\"s\",\"kind\":\"movie\",\"id\":1,"
                + "\"name\":\"X\",\"ext\":\"mp4\",\"pos\":120000,\"dur\":3600000,\"watches\":4}");
        assertEquals(120000, fine.position);
        assertEquals(3600000, fine.duration);
        assertEquals(4, fine.watches);
    }

    // ---- version ------------------------------------------------------------------------

    @Test public void versionIsIptv140() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 152"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.142'"));
    }
}
