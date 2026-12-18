package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;

public class ChannelOrderTest {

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

    // ---- identity ---------------------------------------------------------------------------

    @Test public void identityIsTheCleanedNameAndGroup() {
        // The provider's dressing (a country prefix, a quality tag) is not part of the channel.
        assertEquals(ChannelOrder.key("MBC Thaqafiah", "arabic"),
                ChannelOrder.key("AR | MBC Thaqafiah HD", "arabic"));
        // The same channel listed in another group is a different entry in his arrangement.
        assertNotEquals(ChannelOrder.key("MBC Thaqafiah", "arabic"),
                ChannelOrder.key("MBC Thaqafiah", "saudi"));
    }

    // ---- his saved order over the provider list ----------------------------------------------

    @Test public void savedOrderWinsAndTheRestFollowInProviderOrder() {
        Catalog.Title a = channel("Alpha", "g", 1), b = channel("Beta", "g", 2),
                c = channel("Gamma", "g", 3), d = channel("Delta", "g", 4);
        List<Catalog.Title> provider = Arrays.asList(a, b, c, d);
        List<String> saved = Arrays.asList(ChannelOrder.key(c), ChannelOrder.key(a));
        List<Catalog.Title> out = ChannelOrder.applySavedOrder(provider, saved);
        assertEquals(Arrays.asList("Gamma", "Alpha", "Beta", "Delta"), titles(out));
        assertSame(c, out.get(0));
        assertSame(a, out.get(1));
    }

    @Test public void channelsTheProviderDroppedFallOutAndNewOnesAppend() {
        Catalog.Title a = channel("Alpha", "g", 1), b = channel("Beta", "g", 2),
                c = channel("Gamma", "g", 3);
        List<String> saved = Arrays.asList(ChannelOrder.key("Vanished", "g"), ChannelOrder.key(c));
        List<Catalog.Title> out = ChannelOrder.applySavedOrder(Arrays.asList(a, b, c), saved);
        assertEquals(Arrays.asList("Gamma", "Alpha", "Beta"), titles(out));   // no Vanished; Alpha/Beta keep provider order
    }

    @Test public void noSavedOrderIsTheProviderOrderItself() {
        Catalog.Title a = channel("Alpha", "g", 1), b = channel("Beta", "g", 2);
        List<Catalog.Title> provider = Arrays.asList(b, a);
        assertEquals(provider, ChannelOrder.applySavedOrder(provider, new ArrayList<>()));
        assertEquals(provider, ChannelOrder.applySavedOrder(provider, null));
        assertEquals(new ArrayList<>(), ChannelOrder.applySavedOrder(null, null));
    }

    @Test public void aRefreshThatRenumbersIdsCannotScrambleHisOrder() {
        // Same channels, new provider ids and a shuffled provider list: identity is name+group.
        List<String> saved = Arrays.asList(ChannelOrder.key("Gamma", "g"), ChannelOrder.key("Alpha", "g"));
        List<Catalog.Title> refreshed = Arrays.asList(
                channel("Beta", "g", 92), channel("Alpha", "g", 91), channel("Gamma", "g", 93));
        assertEquals(Arrays.asList("Gamma", "Alpha", "Beta"),
                titles(ChannelOrder.applySavedOrder(refreshed, saved)));
    }

    // ---- committing a move ---------------------------------------------------------------------

    @Test public void reorderKeysPutsWhatHeArrangedFirstAndKeepsTheRest() {
        List<String> stored = Arrays.asList("a", "b", "c", "d");
        assertEquals(Arrays.asList("c", "a", "b", "d"), ChannelOrder.reorderKeys(stored, Arrays.asList("c", "a")));
        // A shown key that was never stored is part of the arrangement too (#30); nothing stored is ever lost.
        assertEquals(Arrays.asList("x", "b", "a", "c", "d"), ChannelOrder.reorderKeys(stored, Arrays.asList("x", "b")));
        assertEquals(stored, ChannelOrder.reorderKeys(stored, null));
        assertEquals(new ArrayList<>(), ChannelOrder.reorderKeys(null, null));
    }

    @Test public void reorderKeysRecordsAFirstArrangementFromAnEmptyStore() {
        // #30: the store starts empty (never arranged), and the first commit used to save [] —
        // forever. The shown order must become the stored order.
        assertEquals(Arrays.asList("c", "a", "b"),
                ChannelOrder.reorderKeys(new ArrayList<>(), Arrays.asList("c", "a", "b")));
        assertEquals(Arrays.asList("c", "a", "b"),
                ChannelOrder.reorderKeys(null, Arrays.asList("c", "a", "b")));
        // A repeated or null key in the shown list is placed once / skipped.
        assertEquals(Arrays.asList("b", "a"),
                ChannelOrder.reorderKeys(new ArrayList<>(), Arrays.asList("b", "b", null, "a")));
        // A later commit over a non-empty store still keeps the unshown stored keys, after the shown ones.
        assertEquals(Arrays.asList("b", "a", "z"),
                ChannelOrder.reorderKeys(Arrays.asList("z", "a"), Arrays.asList("b", "a")));
    }

    // ---- the group-shelf sorts -------------------------------------------------------------------

    @Test public void sortAzOrdersByTheCleanedName() {
        List<Catalog.Title> in = Arrays.asList(
                channel("Zulu", "g", 1), channel("AR | Abu Dhabi", "g", 2), channel("Mike", "g", 3));
        assertEquals(Arrays.asList("AR | Abu Dhabi", "Mike", "Zulu"),
                titles(ChannelOrder.sort(in, ChannelOrder.SORT_AZ, null, null)));
    }

    @Test public void sortRecentPutsLatestFirstAndUnwatchedLastInProviderOrder() {
        Catalog.Title a = channel("Alpha", "g", 1), b = channel("Beta", "g", 2),
                c = channel("Gamma", "g", 3), d = channel("Delta", "g", 4);
        Map<String, Long> recent = new HashMap<>();
        recent.put(ChannelOrder.key(b), 100L);
        recent.put(ChannelOrder.key(a), 200L);
        assertEquals(Arrays.asList("Alpha", "Beta", "Gamma", "Delta"),
                titles(ChannelOrder.sort(Arrays.asList(a, b, c, d), ChannelOrder.SORT_RECENT, recent, null)));
    }

    @Test public void sortMostWatchedCountsDownAndTiesKeepProviderOrder() {
        Catalog.Title a = channel("Alpha", "g", 1), b = channel("Beta", "g", 2),
                c = channel("Gamma", "g", 3), d = channel("Delta", "g", 4);
        Map<String, Integer> counts = new HashMap<>();
        counts.put(ChannelOrder.key(a), 1);
        counts.put(ChannelOrder.key(b), 5);
        counts.put(ChannelOrder.key(c), 5);
        assertEquals(Arrays.asList("Beta", "Gamma", "Alpha", "Delta"),
                titles(ChannelOrder.sort(Arrays.asList(a, b, c, d), ChannelOrder.SORT_MOST, null, counts)));
    }

    @Test public void sortProviderLeavesTheListUntouched() {
        List<Catalog.Title> in = Arrays.asList(channel("Zulu", "g", 1), channel("Alpha", "g", 2));
        assertEquals(in, ChannelOrder.sort(in, ChannelOrder.SORT_PROVIDER, null, null));
    }

    // ---- his category order over the provider's groups (#21) --------------------------------

    private static ChannelOrder.CatRef cat(String id, String name) {
        return new ChannelOrder.CatRef(id, name);
    }

    private static List<String> catIds(List<ChannelOrder.CatRef> list) {
        List<String> out = new ArrayList<>();
        for (ChannelOrder.CatRef r : list) out.add(r.id);
        return out;
    }

    @Test public void savedCategoryOrderWinsAndNewGroupsAppendInCatalogOrder() {
        List<ChannelOrder.CatRef> catalog = Arrays.asList(
                cat("45", "News"), cat("47", "Bein Sport HD"), cat("46", "Bein Sport SD"),
                cat("50", "Movies"));
        List<ChannelOrder.CatRef> saved = Arrays.asList(cat("46", "Bein Sport SD"), cat("45", "News"));
        assertEquals(Arrays.asList("46", "45", "47", "50"),
                catIds(ChannelOrder.mergeCategories(catalog, saved)));
    }

    @Test public void categoriesTheProviderDroppedFallOut() {
        List<ChannelOrder.CatRef> catalog = Arrays.asList(cat("45", "News"), cat("47", "Sports"));
        List<ChannelOrder.CatRef> saved = Arrays.asList(cat("99", "Gone"), cat("47", "Sports"));
        assertEquals(Arrays.asList("47", "45"),
                catIds(ChannelOrder.mergeCategories(catalog, saved)));
    }

    @Test public void aRenumberedGroupIsAdoptedByName() {
        // The provider renumbered Sports 47 -> 71 between refreshes: his arrangement
        // follows the name, and the entry comes back carrying the new id.
        List<ChannelOrder.CatRef> catalog = Arrays.asList(cat("45", "News"), cat("71", "Sports"));
        List<ChannelOrder.CatRef> saved = Arrays.asList(cat("47", "Sports"), cat("45", "News"));
        List<ChannelOrder.CatRef> out = ChannelOrder.mergeCategories(catalog, saved);
        assertEquals(Arrays.asList("71", "45"), catIds(out));
        assertEquals("Sports", out.get(0).name);
    }

    // ---- committing a category arrangement (#30) ----------------------------------------------

    /** A minimal in-memory SharedPreferences, so the real save and load code runs on the host JVM. */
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

    @Test public void aFreshCategoryArrangementIsSavedAndComesBack() {
        // #30 round trip: nothing stored yet; he moves a group; the order must be there next time.
        android.content.Context c = contextWith(new MemoryPrefs());
        assertEquals(new ArrayList<>(), catIds(ChannelOrder.categoryOrder(c, "acct")));

        List<ChannelOrder.CatRef> shown = Arrays.asList(cat("50", "Movies"), cat("45", "News"), cat("47", "Sports"));
        ChannelOrder.reorderCategories(c, "acct", shown);
        assertEquals(Arrays.asList("50", "45", "47"), catIds(ChannelOrder.categoryOrder(c, "acct")));

        // Back on the screen: the provider lists the groups in its own order; his order wins.
        List<ChannelOrder.CatRef> provider = Arrays.asList(cat("45", "News"), cat("47", "Sports"), cat("50", "Movies"));
        assertEquals(Arrays.asList("50", "45", "47"),
                catIds(ChannelOrder.mergeCategories(provider, ChannelOrder.categoryOrder(c, "acct"))));
    }

    @Test public void aSecondCategoryMoveReplacesTheFirstAndKeepsGroupsNotOnScreen() {
        android.content.Context c = contextWith(new MemoryPrefs());
        ChannelOrder.reorderCategories(c, "acct", Arrays.asList(cat("1", "A"), cat("2", "B"), cat("3", "C")));
        ChannelOrder.reorderCategories(c, "acct", Arrays.asList(cat("3", "C"), cat("1", "A")));
        // 2 was not on screen for the second move: it stays stored, after the shown ones.
        assertEquals(Arrays.asList("3", "1", "2"), catIds(ChannelOrder.categoryOrder(c, "acct")));
    }

    @Test public void aFreshGroupArrangementIsSavedToo() {
        // The same funnel feeds each group's channel order.
        android.content.Context c = contextWith(new MemoryPrefs());
        ChannelOrder.reorderGroup(c, "acct", "news", Arrays.asList("k3", "k1", "k2"));
        assertEquals(Arrays.asList("k3", "k1", "k2"), ChannelOrder.groupOrder(c, "acct", "news"));
    }

    @Test public void noSavedCategoryOrderKeepsCatalogOrder() {
        List<ChannelOrder.CatRef> catalog = Arrays.asList(cat("9", "B"), cat("3", "A"));
        assertEquals(Arrays.asList("9", "3"),
                catIds(ChannelOrder.mergeCategories(catalog, new ArrayList<>())));
    }
}
