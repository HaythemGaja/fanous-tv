package com.nareshjagriya.tvtown;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * Favorites (.33, #65): the owner's liked movies and series, kept as local data with no network.
 * Identity is the watchlist's own stable title identity ({@link Library#keyOf} —
 * {@code iptv:<scope>:<type>:<streamId>}), never a list position and never a TMDB id, so a
 * favorite survives restarts, reboots and catalog refreshes. The prefs file is one
 * {@code iptv_fav_<scope>} store per source, like the watchlist's {@code iptv_list_<scope>};
 * each entry is a JSON snapshot so the section can still name the title when the catalog
 * entry it pointed at is gone. Favorites never bypass a lock or the kids allow-list: the
 * section filters exactly like the watchlist and playback still crosses the common gate.
 */
final class Favorites {

    private Favorites() {
    }

    /** One favorited title, as stored. Only movies and series can be favorited (#65). */
    static final class Entry {
        String group = "", groupName = "", key, type, title, poster, scope;
        int year, streamId;
        double imdb;
        long time;   // when it was favorited

        JSONObject json() throws Exception {
            return new JSONObject().put("key", key).put("type", type).put("title", title)
                    .put("poster", poster == null ? "" : poster)
                    .put("group", group).put("group_name", groupName).put("scope", scope)
                    .put("year", year).put("stream_id", streamId).put("imdb", imdb).put("time", time);
        }

        static Entry from(JSONObject o) {
            Entry e = new Entry();
            e.key = o.optString("key");
            e.type = o.optString("type", "");
            e.group = Iptv.clean(o, "group");
            e.groupName = Iptv.clean(o, "group_name");
            e.scope = Iptv.clean(o, "scope");
            e.title = o.isNull("title") ? "" : o.optString("title");   // #174: as Library's mirror — an explicit null reads as no title on any runtime
            String p = o.optString("poster", "");
            e.poster = Iptv.artwork(p).isEmpty() ? null : p;
            int year = o.optInt("year");
            e.year = year >= 0 && year <= 9999 ? year : 0;   // #143: as Library's mirror — only the four-digit years every writer saves read back
            e.streamId = o.optInt("stream_id", o.optInt("tmdb"));
            e.imdb = MediaRating.valid(o.optDouble("imdb", 0));   // #141: as Library's mirror — the score clamps in the reader, not only in the Title its card resolves to
            e.time = o.optLong("time");
            return e;
        }

        boolean valid() {
            if (scope == null || scope.isEmpty()) return false;
            if (!Iptv.MOVIE.equals(type) && !Iptv.SERIES.equals(type)) return false;
            return key != null && key.equals("iptv:" + scope + ":" + type + ":" + streamId)
                    && streamId > 0 && title != null && !title.isEmpty();
        }
    }

    // ---- the long-press menu (#65) -------------------------------------------------------------
    // Pure, so the menu's shape can be unit-tested off the TV: Play first, then the favorite
    // toggle worded for the title's current state, then the item lock toggle (#56) worded the
    // same way. Only real catalog titles (an iptv scope) ever reach the menu.

    enum Action {PLAY, ADD_FAVORITE, REMOVE_FAVORITE, LOCK, UNLOCK}

    static List<Action> menuActions(boolean favorite, boolean itemLocked) {
        List<Action> out = new ArrayList<>();
        out.add(Action.PLAY);
        out.add(favorite ? Action.REMOVE_FAVORITE : Action.ADD_FAVORITE);
        out.add(itemLocked ? Action.UNLOCK : Action.LOCK);
        return out;
    }

    static String menuLabel(Action action) {
        switch (action) {
            case PLAY: return "Play";
            case ADD_FAVORITE: return "Add to favorites";
            case REMOVE_FAVORITE: return "Remove from favorites";
            case LOCK: return "Lock";
            default: return "Unlock";
        }
    }

    /** Whether a title can carry a favorite (and the menu's favorite and lock rows) at all. */
    static boolean eligible(Catalog.Title t) {
        return t != null && t.iptvScope != null && t.id > 0
                && (Iptv.MOVIE.equals(t.type) || Iptv.SERIES.equals(t.type));
    }

    // ---- the store ------------------------------------------------------------------------------

    private static SharedPreferences prefs(Context ctx) {
        IptvAccount a = IptvAccount.get(ctx);
        return ctx.getSharedPreferences("iptv_fav_" + (a == null ? "none" : a.scope), Context.MODE_PRIVATE);
    }

    static String keyOf(Catalog.Title t) {
        return Library.keyOf(t);
    }

    private static Entry entryFor(Catalog.Title t) {
        Entry e = new Entry();
        e.key = keyOf(t);
        e.scope = t.iptvScope;
        e.group = t.iptvGroup;
        e.groupName = t.iptvGroupName;
        e.type = t.type;
        e.title = t.title;
        e.year = t.year;
        e.poster = t.poster();
        e.imdb = t.rating;
        e.streamId = t.id;
        return e;
    }

    /** Bumped on every favorites write, so card heart-marks can memoize against it (#62 pattern). */
    private static final AtomicLong revision = new AtomicLong();

    static long revision() { return revision.get(); }

    // The set of favorited keys for the active source, memoized per (scope, revision): a heart
    // check runs on every drawn card, so a settled answer costs one map hit, never a prefs read.
    private static String memoScope = "";
    private static long memoRevision = -1;
    private static Set<String> memoKeys = Collections.emptySet();

    private static synchronized Set<String> keys(Context ctx) {
        IptvAccount a = IptvAccount.get(ctx);
        String scope = a == null ? "none" : a.scope;
        long rev = revision.get();
        if (!scope.equals(memoScope) || rev != memoRevision) {
            Set<String> loaded = new HashSet<>();
            for (Object v : prefs(ctx).getAll().values()) {
                if (!(v instanceof String)) continue;
                try {
                    Entry e = Entry.from(new JSONObject((String) v));
                    if (e.valid() && scope.equals(e.scope)) loaded.add(e.key);
                } catch (Exception ignored) {
                    // a damaged entry is skipped
                }
            }
            memoScope = scope;
            memoRevision = rev;
            memoKeys = loaded;
        }
        return memoKeys;
    }

    static boolean isFavorite(Context ctx, Catalog.Title t) {
        if (!eligible(t)) return false;
        return keys(ctx).contains(keyOf(t));
    }

    static boolean isFavorite(Context ctx, String scope, String kind, int id) {
        if (scope == null || id <= 0) return false;
        return keys(ctx).contains("iptv:" + scope + ":" + kind + ":" + id);
    }

    /** Adds the title when it is not favorited, removes it when it is. Returns the new state. */
    static boolean toggle(Context ctx, Catalog.Title t) {
        if (!eligible(t)) return false;
        synchronized (Favorites.class) {
            String key = keyOf(t);
            SharedPreferences.Editor edit = prefs(ctx).edit();
            boolean now;
            try {
                if (keys(ctx).contains(key)) {
                    edit.remove(key);
                    now = false;
                } else {
                    Entry e = entryFor(t);
                    e.time = System.currentTimeMillis();
                    edit.putString(key, e.json().toString());
                    now = true;
                }
            } catch (Exception damaged) {
                return false;
            }
            if (!edit.commit()) return false;
            revision.incrementAndGet();
            return now;
        }
    }

    /** Every stored favorite of the active source, newest first, damaged rows skipped. */
    static List<Entry> all(Context ctx) {
        List<Entry> out = new ArrayList<>();
        IptvAccount a = IptvAccount.get(ctx);
        if (a == null) return out;
        for (Object v : prefs(ctx).getAll().values()) {
            if (!(v instanceof String)) continue;
            try {
                Entry e = Entry.from(new JSONObject((String) v));
                if (e.valid() && a.scope.equals(e.scope)) out.add(e);
            } catch (Exception ignored) {
                // a damaged entry is skipped
            }
        }
        sortNewestFirst(out);
        return out;
    }

    static void sortNewestFirst(List<Entry> entries) {
        Collections.sort(entries, (x, y) -> Long.compare(y.time, x.time));
    }

    /**
     * The entries the owner may see right now: hidden kinds, titles and categories stay out
     * (exactly the watchlist's rule in {@link Library#all}), and in kids mode an unapproved
     * title never shows — the allow-list wins over the favorite. Locks are NOT filtered here:
     * a locked favorite stays listed and still gates at playback, as everywhere else.
     */
    static List<Entry> visible(Context ctx) {
        boolean kids = GuestMode.enabled(ctx);
        return filterVisible(all(ctx), e -> !Access.hidden(ctx, e.type)
                && !Access.hidden(ctx, Access.title(e.scope, e.type, e.streamId))
                && !Access.categoryHidden(ctx, e.scope, e.type, e.group, e.groupName)
                && !(kids && !GuestMode.allows(ctx, e.scope, e.type, e.group, e.streamId)));
    }

    static List<Entry> filterVisible(List<Entry> entries, Predicate<Entry> keep) {
        List<Entry> out = new ArrayList<>();
        if (entries == null) return out;
        for (Entry e : entries) if (e != null && keep.test(e)) out.add(e);
        return out;
    }

    /**
     * One page of the Favorites section: the visible favorites as cards, newest first. Each
     * entry resolves to its live catalog title when the catalog still carries it (fresh art
     * and group, so the kids filter above already judged the entry's stored group — a title
     * that moved into an unapproved group is still caught by the playback gate and by the
     * next section build), and falls back to its stored snapshot when it does not.
     */
    static List<Catalog.Title> titles(Iptv db, int offset, int limit) {
        List<Catalog.Title> resolved = new ArrayList<>();
        boolean kids = GuestMode.enabled(db.context);
        for (Entry e : visible(db.context)) {
            Catalog.Title live = null;
            try {
                live = db.cachedTitle(e.type, e.streamId);
            } catch (RuntimeException ignored) {
                live = null;
            }
            // The filters judge the title as it stands now, not only as stored: a
            // favorite whose live group moved under a hide (or out of kids approval)
            // stays out too (#113 — only the kids half of this was re-checked).
            if (live != null && (Access.hidden(db.context, live.type)
                    || Access.hidden(db.context, Access.title(e.scope, e.type, e.streamId))
                    || Access.categoryHidden(db.context, e.scope, e.type, live.iptvGroup, live.iptvGroupName)
                    || (kids && !GuestMode.allows(db.context, e.scope, e.type, live.iptvGroup, live.id)))) continue;
            resolved.add(live != null ? live : fromEntry(e));
        }
        int from = Math.max(0, offset);   // #137: a negative page offset clamps to the first page, as Iptv.page clamps its skip (was: subList threw)
        if (limit <= 0 || from >= resolved.size()) return new ArrayList<>();
        int to = (int) Math.min((long) resolved.size(), (long) from + limit);   // #137: long arithmetic — offset + limit near Integer.MAX_VALUE wrapped negative into subList
        return new ArrayList<>(resolved.subList(from, to));
    }

    static Catalog.Title fromEntry(Entry e) {
        Catalog.Title t = new Catalog.Title(e.streamId, e.type, e.title, "",
                e.year > 0 ? e.year + "-01-01" : "", e.imdb);
        t.iptvScope = e.scope;
        t.iptvGroup = e.group;
        t.iptvGroupName = e.groupName;
        t.backdropUrl = e.poster;
        t.posterUrl = e.poster;
        return t;
    }
}
