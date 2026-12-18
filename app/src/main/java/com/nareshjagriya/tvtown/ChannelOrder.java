package com.nareshjagriya.tvtown;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Live TV, ordered his way (.16): the channels he pins into My Channels, the hand order he
 * gives them (and, per group, any group list he rearranges), and the sort the Live TV group
 * shelves follow when he has not hand-ordered them.
 *
 * A channel's identity is its cleaned name (the catalog's own cleaning, via Failover.liveKey)
 * plus its group — never the provider's stream id and never a list position, so a catalog
 * refresh that renumbers or reshuffles the provider's lists cannot lose or scramble his
 * arrangement: pinned channels are found again by identity, and channels he never arranged
 * simply follow in provider order.
 *
 * The ordering decisions are pure and unit-tested; the SharedPreferences store below only
 * carries the saved keys between runs (one file per account, like the failover sources).
 */
final class ChannelOrder {

    private ChannelOrder() {}

    // ---- the group shelves' sort ----------------------------------------------------------

    static final int SORT_PROVIDER = 0, SORT_AZ = 1, SORT_RECENT = 2, SORT_MOST = 3;
    static final String[] SORT_NAMES = {"Provider order", "A–Z", "Recently watched", "Most watched"};

    static String sortName(int mode) {
        return mode >= 0 && mode < SORT_NAMES.length ? SORT_NAMES[mode] : SORT_NAMES[SORT_PROVIDER];
    }

    // ---- identity --------------------------------------------------------------------------

    /** A channel's identity: its cleaned name and its group, joined by a bar the cleaning never emits. */
    static String key(Catalog.Title t) {
        return t == null ? "" : key(t.title, t.iptvGroup);
    }

    static String key(String rawName, String group) {
        String cleaned = Failover.liveKey(rawName);
        String g = group == null ? "" : group;
        // #141: distinct names that clean to nothing ("!!!", "???") shared the
        // "|group" identity — the shelf dedup dropped one of them and their pins
        // were interchangeable. The raw spelling, encoded so the bar still
        // separates name from group, keeps them apart; identical raw spellings
        // in one group still collapse, as the duplicates they are.
        return cleaned.isEmpty() ? "raw~" + enc(rawName == null ? "" : rawName) + "|" + g
                : cleaned + "|" + g;
    }

    private static String enc(String s) {
        try { return java.net.URLEncoder.encode(s, "UTF-8"); }
        catch (java.io.UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }

    // ---- pure ordering ----------------------------------------------------------------------

    /**
     * His saved order laid over the provider's current list: the channels he arranged come
     * first, in his order; everything else follows in provider order; channels he arranged
     * that the provider no longer lists drop out. Duplicate identities in the provider list
     * collapse to their first entry. With no saved order this is the provider list itself.
     */
    static List<Catalog.Title> applySavedOrder(List<Catalog.Title> provider, List<String> savedKeys) {
        List<Catalog.Title> out = new ArrayList<>();
        if (provider == null) return out;
        if (savedKeys == null || savedKeys.isEmpty()) {
            // #113: no saved order still collapses duplicate identities (first entry
            // wins), exactly as the saved-order path below — a first arrangement used
            // to make duplicates vanish that untouched shelves kept showing twice.
            Set<String> seen = new HashSet<>();
            for (Catalog.Title t : provider) if (seen.add(key(t))) out.add(t);
            return out;
        }
        Map<String, Catalog.Title> byKey = new LinkedHashMap<>();
        for (Catalog.Title t : provider) byKey.putIfAbsent(key(t), t);
        Set<String> placed = new HashSet<>();
        for (String k : savedKeys) {
            Catalog.Title t = byKey.get(k);
            if (t != null && placed.add(k)) out.add(t);
        }
        for (Catalog.Title t : provider) if (placed.add(key(t))) out.add(t);
        return out;
    }

    /**
     * A stored key order after the user rearranged what was on screen: the shown keys first,
     * in the order he left them, then any stored keys that were not on screen (a channel the
     * catalog momentarily lost, say) in their previous order — a move never deletes a pin.
     * Shown keys need not be stored yet: the first arrangement of a never-arranged list (the
     * category list, a group's channels) starts from an empty store and must still be recorded.
     * Callers that must only keep stored items (reorderPins) filter by what they can resolve.
     */
    static List<String> reorderKeys(List<String> stored, List<String> shown) {
        List<String> out = new ArrayList<>();
        Set<String> placed = new HashSet<>();
        // The shown order IS the order: every shown key goes first, whether or not it was ever stored
        // (#30 — an empty store used to drop all of them, so a first arrangement saved nothing).
        if (shown != null) for (String k : shown) if (k != null && placed.add(k)) out.add(k);
        if (stored != null) for (String k : stored) if (k != null && placed.add(k)) out.add(k);
        return out;
    }

    /**
     * One of the group-shelf sorts over a full group list. The sort is stable, so ties (and,
     * for Recently/Most watched, the channels never watched) keep provider order. Provider
     * order itself is returned untouched.
     */
    static List<Catalog.Title> sort(List<Catalog.Title> items, int mode,
                                    Map<String, Long> recent, Map<String, Integer> counts) {
        List<Catalog.Title> out = new ArrayList<>(items);
        switch (mode) {
            case SORT_AZ:
                out.sort(Comparator.comparing((Catalog.Title t) -> Failover.liveKey(t.title)));
                break;
            case SORT_RECENT:
                out.sort(Comparator.comparingLong((Catalog.Title t) -> recent == null ? 0L : recent.getOrDefault(key(t), 0L)).reversed());
                break;
            case SORT_MOST:
                out.sort(Comparator.comparingInt((Catalog.Title t) -> counts == null ? 0 : counts.getOrDefault(key(t), 0)).reversed());
                break;
            default:
                break;
        }
        return out;
    }

    // ---- the store ---------------------------------------------------------------------------

    private static SharedPreferences prefs(Context c, String scope) {
        return c.getSharedPreferences("iptv_channels_" + scope, 0);
    }

    /** One pinned channel: its identity, plus where to find it again (group, and the id it had when pinned). */
    static final class Pin {
        final String key, group;
        final int id;

        Pin(String key, String group, int id) {
            this.key = key;
            this.group = group == null ? "" : group;
            this.id = id;
        }
    }

    /**
     * Whether a pins store string is present but unparsable (#153): {@code pins}
     * read a damaged store as no pins at all, so a locked My Channels list
     * silently gated nothing. Pure.
     */
    static boolean pinsDamaged(String raw) {
        if (raw == null || raw.isEmpty()) return false;
        try { new JSONArray(raw); return false; }
        catch (Exception damaged) { return true; }
    }

    /** Whether {@code scope}'s pins store is present but unparsable (#153). */
    static boolean pinsDamaged(Context c, String scope) {
        return pinsDamaged(prefs(c, scope).getString("pins", ""));
    }

    static List<Pin> pins(Context c, String scope) {
        return pinsFrom(prefs(c, scope).getString("pins", ""));
    }

    /** The pins in a stored pins string (#174: pure, so the reading is unit-testable); a damaged store reads as no pins. */
    static List<Pin> pinsFrom(String raw) {
        List<Pin> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONArray rows = new JSONArray(raw);
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;   // #141: a damaged row skips (categoryOrder's rule) instead of discarding every pin with it
                String k = row.isNull("k") ? "" : row.optString("k");   // #174: an explicit null key reads as no pin, as Iptv.clean reads it
                if (!k.isEmpty()) out.add(new Pin(k, row.isNull("g") ? "" : row.optString("g"), row.optInt("i")));
            }
        } catch (Exception damaged) {
            return new ArrayList<>();   // a damaged store reads as no pins, never as a crash
        }
        return out;
    }

    private static void savePins(Context c, String scope, List<Pin> pins) {
        JSONArray rows = new JSONArray();
        try {
            for (Pin p : pins) rows.put(new JSONObject().put("k", p.key).put("g", p.group).put("i", p.id));
        } catch (Exception impossible) {
            return;
        }
        prefs(c, scope).edit().putString("pins", rows.toString()).apply();
        revision.incrementAndGet();   // pin membership changed: lock-mark memos must not serve stale answers (#62)
    }

    /** Bumped on every pin write, so {@link Access} lock-mark memos can stamp themselves cheaply. */
    private static final java.util.concurrent.atomic.AtomicLong revision = new java.util.concurrent.atomic.AtomicLong();

    static long revision() { return revision.get(); }

    static boolean pinned(Context c, String scope, Catalog.Title t) {
        String k = key(t);
        for (Pin p : pins(c, scope)) if (p.key.equals(k)) return true;
        return false;
    }

    static void pin(Context c, String scope, Catalog.Title t) {
        if (t == null || pinned(c, scope, t)) return;
        List<Pin> pins = pins(c, scope);
        pins.add(new Pin(key(t), t.iptvGroup, t.id));
        savePins(c, scope, pins);
    }

    static void unpin(Context c, String scope, Catalog.Title t) {
        String k = key(t);
        List<Pin> pins = pins(c, scope);
        if (pins.removeIf(p -> p.key.equals(k))) savePins(c, scope, pins);
    }

    /** After a Move in My Channels: the pins follow the order he left the shelf in. */
    static void reorderPins(Context c, String scope, List<String> shownKeys) {
        List<Pin> pins = pins(c, scope);
        List<String> stored = new ArrayList<>();
        Map<String, Pin> byKey = new HashMap<>();
        for (Pin p : pins) {
            stored.add(p.key);
            byKey.putIfAbsent(p.key, p);
        }
        List<Pin> out = new ArrayList<>();
        for (String k : reorderKeys(stored, shownKeys)) {
            Pin p = byKey.get(k);
            if (p != null) out.add(p);
        }
        savePins(c, scope, out);
    }

    /** His hand order for one group's list (empty when he never arranged it). */
    static List<String> groupOrder(Context c, String scope, String group) {
        List<String> out = new ArrayList<>();
        String raw = prefs(c, scope).getString("order/" + group, "");
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONArray rows = new JSONArray(raw);
            for (int i = 0; i < rows.length(); i++) {
                Object v = rows.opt(i);   // #141: a non-string element skips instead of discarding the whole hand order (optString would coerce an object to its JSON text)
                if (v instanceof String && !((String) v).isEmpty()) out.add((String) v);
            }
        } catch (Exception damaged) {
            return new ArrayList<>();
        }
        return out;
    }

    /** After a Move in a group shelf: that group's saved order follows the shelf. */
    static void reorderGroup(Context c, String scope, String group, List<String> shownKeys) {
        List<String> merged = reorderKeys(groupOrder(c, scope, group), shownKeys);
        JSONArray rows = new JSONArray();
        for (String k : merged) rows.put(k);
        prefs(c, scope).edit().putString("order/" + group, rows.toString()).apply();
        revision.incrementAndGet();   // hand order changed: cached group lists must reload (#62)
    }

    static int sortMode(Context c, String scope) {
        int mode = prefs(c, scope).getInt("sort", SORT_PROVIDER);
        return mode >= 0 && mode < SORT_NAMES.length ? mode : SORT_PROVIDER;
    }

    static void saveSortMode(Context c, String scope, int mode) {
        prefs(c, scope).edit().putInt("sort", mode).apply();
    }

    // ---- reading the catalog and the watch history ------------------------------------------

    /**
     * The My Channels shelf: his pins, in his order, resolved back to catalog channels by
     * identity — by the pinned id while it still names the same channel, else by scanning the
     * pin's own group for the identity (the provider renumbered it). Pins whose channel is
     * gone from the catalog are skipped on screen but stay stored.
     */
    static List<Catalog.Title> myChannels(Iptv db) throws java.io.IOException {
        List<Catalog.Title> out = new ArrayList<>();
        for (Pin pin : pins(db.context, db.account.scope)) {
            Catalog.Title t = null;
            if (pin.id > 0) {
                Catalog.Title found = db.cachedTitle(Iptv.LIVE, pin.id);
                if (found != null && pin.key.equals(key(found))) t = found;
            }
            if (t == null) {
                // #113: a pin recorded with no group (an ungrouped provider listing)
                // still resolves by identity after a renumber — scan the cached
                // all-channels list instead of only the pin's own group.
                List<Catalog.Title> candidates = pin.group.isEmpty() ? db.liveChannels()
                        : db.page(Iptv.LIVE, pin.group, null, "catalog", 0, 100000);
                for (Catalog.Title candidate : candidates) {
                    if (pin.key.equals(key(candidate))) {
                        t = candidate;
                        break;
                    }
                }
            }
            if (t != null && Access.permitted(db.context, Access.content(t.iptvScope, Iptv.LIVE, t.id, t.iptvGroup))) out.add(t);
        }
        return out;
    }

    /**
     * When each channel was last watched, and how often — from the live history (.15), keyed
     * by channel identity. A record written before watch counts existed still counts once.
     */
    static void watchStats(Context c, String scope, Map<String, Long> recentOut, Map<String, Integer> countOut) {
        foldWatchStats(IptvProgress.recentLive(c, scope, Integer.MAX_VALUE), recentOut, countOut);
    }

    /** The watch-history fold behind {@link #watchStats}, pure so the counting is unit-testable. */
    static void foldWatchStats(List<IptvProgress> newestFirst, Map<String, Long> recentOut, Map<String, Integer> countOut) {
        for (IptvProgress p : newestFirst) {
            String k = key(p.name, p.category);
            recentOut.putIfAbsent(k, p.updated);   // recentLive reads newest first: the newest row is the channel's recency
            countOut.merge(k, Math.max(1, p.watches), Integer::sum);   // #181: one identity listed twice sums its listings' counts (the overwrite kept the oldest row's)
        }
    }

    // ---- his order for the category list itself (#21) ---------------------------------------
    //
    // The channel order above arranges channels inside a group; this arranges the groups.
    // A category is identified by the catalog's group id, never by its position in the
    // list, and its name rides along so a provider that renumbers its groups between
    // refreshes can be recognised by name instead of losing his arrangement.

    /** One provider group as the catalog names it: its id, and its name for verification. */
    static final class CatRef {
        final String id, name;

        CatRef(String id, String name) {
            this.id = id;
            this.name = name == null ? "" : name;
        }
    }

    /**
     * His category order laid over the catalog's current groups: saved entries first, in
     * his order — matched by id, or by name when the provider renumbered the group —
     * then every group he never arranged, in catalog order. Groups the provider dropped
     * fall out. Pure, so the arrangement rules are unit-testable.
     */
    static List<CatRef> mergeCategories(List<CatRef> catalog, List<CatRef> saved) {
        List<CatRef> out = new ArrayList<>();
        Set<String> placed = new HashSet<>();
        for (CatRef s : saved) {
            CatRef match = null;
            for (CatRef c : catalog)
                if (c.id.equals(s.id) && !placed.contains(c.id)) { match = c; break; }
            if (match == null && !s.name.isEmpty())
                for (CatRef c : catalog)
                    if (c.name.equals(s.name) && !placed.contains(c.id)) { match = c; break; }
            if (match != null && placed.add(match.id)) out.add(match);
        }
        for (CatRef c : catalog) if (placed.add(c.id)) out.add(c);
        return out;
    }

    /** His saved category order for an account (empty when he never arranged it). */
    static List<CatRef> categoryOrder(Context c, String scope) {
        return catsFrom(prefs(c, scope).getString("categories", ""));
    }

    /** The category refs in a stored categories string (#175: pure, so the reading is unit-testable, as pinsFrom); a damaged store reads as no order. */
    static List<CatRef> catsFrom(String raw) {
        List<CatRef> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONArray a = new JSONArray(raw);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                String id = o.isNull("i") ? "" : o.optString("i", "");   // #175: as pinsFrom's key — an explicit null id reads as no ref on any runtime
                if (!id.isEmpty()) out.add(new CatRef(id, o.isNull("n") ? "" : o.optString("n", "")));
            }
        } catch (JSONException ignored) { }
        return out;
    }

    private static void saveCategoryOrder(Context c, String scope, List<CatRef> refs) {
        JSONArray a = new JSONArray();
        for (CatRef r : refs) {
            JSONObject o = new JSONObject();
            try {
                o.put("i", r.id);
                o.put("n", r.name);
            } catch (JSONException ignored) { }
            a.put(o);
        }
        prefs(c, scope).edit().putString("categories", a.toString()).apply();
    }

    /**
     * Commit an arrangement: the shown groups stand in the given order, and any stored
     * group not shown keeps its place relative to the others (the reorderKeys rule).
     */
    static void reorderCategories(Context c, String scope, List<CatRef> shownInOrder) {
        List<CatRef> stored = categoryOrder(c, scope);
        Map<String, String> names = new HashMap<>();
        List<String> storedIds = new ArrayList<>();
        for (CatRef r : stored) { names.put(r.id, r.name); storedIds.add(r.id); }
        List<String> shownIds = new ArrayList<>();
        for (CatRef r : shownInOrder) { names.put(r.id, r.name); shownIds.add(r.id); }
        List<CatRef> out = new ArrayList<>();
        for (String id : reorderKeys(storedIds, shownIds)) out.add(new CatRef(id, names.get(id)));
        saveCategoryOrder(c, scope, out);
    }

}
