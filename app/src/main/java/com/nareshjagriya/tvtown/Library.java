package com.nareshjagriya.tvtown;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;


final class Library {

    private Library() {
    }

    static final int NONE = 0, WANT = 1, WATCHED = 2;
    static final String FILE_NAME = "tv-town-watched.json";

    /** One title in the list. */
    static final class Entry {
        String group = "", groupName = "", key, type, title, poster, scope, extension = "", language = "";
        int year, status, rating, tomato = -1, streamId;
        double imdb;
        long time;                 // when last changed
        List<String> genres = new ArrayList<>();

        JSONObject json() throws Exception {
            return new JSONObject().put("key", key).put("type", type).put("title", title).put("poster", poster == null ? "" : poster)
                    .put("group",group).put("group_name",groupName).put("scope",scope).put("ext",extension).put("language", language).put("year", year).put("status", status).put("rating", rating)
                    .put("tomato", tomato).put("stream_id", streamId).put("imdb", imdb).put("time", time)
                    .put("genres", new JSONArray(genres));
        }

        static Entry from(JSONObject o) {
            Entry e = new Entry();
            e.key = o.optString("key");
            e.type = o.optString("type","movie");
            e.group = Iptv.clean(o,"group");
            e.groupName = Iptv.clean(o,"group_name");
            e.scope = Iptv.clean(o,"scope");
            e.extension = Iptv.clean(o,"ext");
            e.title = o.isNull("title") ? "" : o.optString("title");   // #174: an explicit null reads as no title, as Iptv.clean reads it — optString's null reading is the runtime's, not the record's
            String p = o.optString("poster", "");
            e.poster = Iptv.artwork(p).isEmpty() ? null : p;
            e.language = o.optString("language", "");
            int year = o.optInt("year");
            e.year = year >= 0 && year <= 9999 ? year : 0;   // #143: Home's watchlist lines print year raw — only the four-digit years every writer saves (Title.yearOf) read back; anything else is unknown, as the date helpers refuse years past 9999 (#142)
            e.status = Math.max(NONE, Math.min(WATCHED, o.optInt("status")));
            e.rating = Math.max(0, Math.min(10, o.optInt("rating")));
            e.tomato = Math.max(-1, Math.min(100, o.optInt("tomato", -1)));   // #140: a percent, clamped like rating above (was: raw — a crafted 9999 displayed as "9999%")
            e.streamId = o.optInt("stream_id",o.optInt("tmdb"));
            e.imdb = MediaRating.valid(o.optDouble("imdb", 0));   // #141: the watchlist lines print imdb raw ("★ %.1f"), so the mirror clamps it like IptvProgress.read clamps its rating (was: a crafted 9999 displayed verbatim)
            e.time = o.optLong("time");
            JSONArray g = o.optJSONArray("genres");
            for (int i = 0; g != null && i < g.length() && e.genres.size() < 128; i++) e.genres.add(g.optString(i));   // #153: readers stop at a sane bound, as the shelf rows do (a restored record's million genres allocated on every read)
            return e;
        }

        boolean valid() {
            if (scope == null || scope.isEmpty()) return false;
            return key != null && key.equals("iptv:" + scope + ":" + type + ":" + streamId)
                    && streamId > 0 && !title.isEmpty() && java.util.Arrays.asList(Iptv.KINDS).contains(type);
        }

        /** A field-for-field copy, genres list included, so a caller mutating its entry
         *  ({@link Library#finished} marks its own copies watched) never touches the
         *  memoised parse {@link Library#all} serves. */
        Entry copy() {
            Entry e = new Entry();
            e.group = group; e.groupName = groupName; e.key = key; e.type = type; e.title = title;
            e.poster = poster; e.scope = scope; e.extension = extension; e.language = language;
            e.year = year; e.status = status; e.rating = rating; e.tomato = tomato;
            e.streamId = streamId; e.imdb = imdb; e.time = time;
            e.genres = new ArrayList<>(genres);
            return e;
        }
    }

    
    static String keyOf(Catalog.Title t) {
        return t.key();
    }

    private static SharedPreferences prefs(Context ctx) {
        IptvAccount a = IptvAccount.get(ctx);
        return ctx.getSharedPreferences("iptv_list_" + (a == null ? "none" : a.scope), Context.MODE_PRIVATE);
    }

    /**
     * Whether a stored record string is present but unreadable as a record
     * (#153): {@code get} returns null for an absent record and a damaged one
     * alike, so a locked list's membership probe could not tell "not a member"
     * from "membership destroyed" — and failed open. Pure.
     */
    static boolean unreadable(String raw) {
        if (raw == null) return false;
        try { new JSONObject(raw); return false; }
        catch (Exception damaged) { return true; }
    }

    /** Whether {@code key}'s record exists in this account's list but cannot be read back (#153). */
    static boolean recordDamaged(Context ctx, String key) {
        return unreadable(prefs(ctx).getString(key, null));
    }

    static Entry get(Context ctx, String key) {
        String s = prefs(ctx).getString(key, null);
        if (s == null) return null;
        try {
            return Entry.from(new JSONObject(s));
        } catch (Exception e) {
            return null;
        }
    }

    static Entry get(Context ctx, Catalog.Title t) {
        return get(ctx, keyOf(t));
    }

    // ---- parsed-entries memo (#189, performance) --------------------------------------------------
    // all() used to re-parse every record's JSON on every call; Home's watchlist re-reads it
    // on the UI thread every few seconds, so a long library hitched Home on that cadence.
    // The parse (the expensive part) is memoised by (scope, revision, raw entry count) —
    // every Library write bumps revision (save/importFrom), and a backup restore kills the
    // process right after, memo and all. The Access/Guest filtering below still runs fresh
    // on every call over the memoised parse, and callers receive copies, exactly as when
    // every call parsed its own entries: same list, same order (the memo is time-sorted
    // once, and filtering preserves order), same mutations visible to the mutator alone.
    private static String memoScope;
    private static long memoRevision = -1;
    private static int memoRawCount = -1;
    private static List<Entry> memoParsed = new ArrayList<>();

    /** The per-entry tail of {@link #all}'s keep test: kept only when no check denies it. Pure. */
    static boolean keepEntry(boolean titleHidden, boolean categoryHidden, boolean guestDenied) {
        return !titleHidden && !categoryHidden && !guestDenied;
    }

    /** Whether the memoised parse no longer matches the store. Pure. */
    static boolean memoStale(String scope, long rev, int rawCount, String memoScope, long memoRevision, int memoRawCount) {
        return rev != memoRevision || rawCount != memoRawCount
                || (scope == null ? memoScope != null : !scope.equals(memoScope));
    }

    static List<Entry> all(Context ctx) {
        java.util.Map<String, ?> store = prefs(ctx).getAll();
        IptvAccount account = IptvAccount.get(ctx);
        String scope = account == null ? "none" : account.scope;   // the prefs file prefs() read
        long rev = revision.get();
        List<Entry> parsed;
        synchronized (Library.class) {
            if (memoStale(scope, rev, store.size(), memoScope, memoRevision, memoRawCount)) {
                List<Entry> built = new ArrayList<>();
                for (Object v : store.values()) {
                    if (!(v instanceof String)) continue;
                    try {
                        built.add(Entry.from(new JSONObject((String) v)));
                    } catch (Exception ignored) {
                        // a damaged entry is skipped, as before
                    }
                }
                Collections.sort(built, (a, b) -> Long.compare(b.time, a.time));
                memoParsed = built;
                memoScope = scope;
                memoRevision = rev;
                memoRawCount = store.size();
            }
            parsed = memoParsed;
        }
        List<Entry> out = new ArrayList<>();
        // #190: the account, the Guest switch and each kind's hide flag are read once per
        // call, not once per entry (they cannot change mid-call for the UI-thread callers).
        // The per-entry title, category and Guest checks still run fresh for every entry
        // that reaches them, in the same order; the tail three are evaluated together by
        // keepEntry, so an entry denied by the title check also pays its category read
        // (a prefs lookup) where before it short-circuited — the kept list is identical.
        boolean guest = GuestMode.enabled(ctx);
        java.util.Map<String, Boolean> typeHidden = new java.util.HashMap<>();
        for (Entry e : parsed) {
            if (!e.valid() || account == null || !scope.equals(e.scope)) continue;
            Boolean typeHid = typeHidden.get(e.type);
            if (typeHid == null) typeHidden.put(e.type, typeHid = Access.hidden(ctx, e.type));
            if (typeHid) continue;
            if (!keepEntry(Access.hidden(ctx, Access.title(e.scope, e.type, e.streamId)),
                    Access.categoryHidden(ctx, e.scope, e.type, e.group, e.groupName),
                    guest && !GuestMode.allows(ctx, e.scope, e.type, e.group, e.streamId))) continue;
            out.add(e.copy());
        }
        return out;
    }

    /** Sets want / watched (NONE clears it) for a title, keeping its rating. */
    static void setStatus(Context ctx, Catalog.Title t, int status) {
        Entry e = entryFor(ctx, t);
        e.status = status;
        save(ctx, e);
    }

    /** Your rating, 1 to 10 (0 clears it). Rating a title also marks it watched. */
    /** Watched to the end in an app: off the watchlist (its Want to Watch becomes Watched). */
    static void finished(Context ctx, String title) {
        String t = title.trim().toLowerCase(java.util.Locale.ROOT);
        if (t.isEmpty()) return;
        for (Entry e : all(ctx)) {
            if (e.status != WANT || e.title == null) continue;
            String mine = e.title.trim().toLowerCase(java.util.Locale.ROOT);
            if (mine.equals(t) || t.startsWith(mine + ":") || t.startsWith(mine + " -")) {
                e.status = WATCHED;
                save(ctx, e);
            }
        }
    }

    static void rate(Context ctx, Catalog.Title t, int rating) {
        Entry e = entryFor(ctx, t);
        e.rating = Math.max(0, Math.min(10, rating));
        if (e.rating > 0) e.status = WATCHED;
        save(ctx, e);
    }

    private static Entry entryFor(Context ctx, Catalog.Title t) {
        Entry e = get(ctx, t);
        if (e == null) e = new Entry();
        e.key = keyOf(t);
        e.scope = t.iptvScope;
        e.group = t.iptvGroup; e.groupName = t.iptvGroupName;
        e.extension = t.extension;
        e.type = t.type;
        e.title = t.title;
        e.year = t.year;
        e.poster = t.poster();
        e.language = t.language == null ? "" : t.language;
        e.imdb = t.rating;
        e.tomato = t.tomato;
        e.streamId = t.id;
        if (t.genreCodes != null && !t.genreCodes.isEmpty()) e.genres = new ArrayList<>(t.genreCodes);
        return e;
    }

    /** Bumped on every watchlist write, so {@link Access} lock-mark memos can stamp themselves cheaply (#62). */
    private static final java.util.concurrent.atomic.AtomicLong revision = new java.util.concurrent.atomic.AtomicLong();

    static long revision() { return revision.get(); }

    private static void save(Context ctx, Entry e) {
        e.time = System.currentTimeMillis();
        try {
            if (e.status == NONE && e.rating == 0) prefs(ctx).edit().remove(e.key).apply();
            else prefs(ctx).edit().putString(e.key, e.json().toString()).apply();
            revision.incrementAndGet();
        } catch (Exception ignored) {
            // not saved
        }
    }

    /** Titles marked watched (or rated), by key. */
    static Set<String> watched(Context ctx) {
        Set<String> out = new HashSet<>();
        for (Entry e : all(ctx)) if (e.status == WATCHED) out.add(e.key);
        return out;
    }

    // ---- Random skips watched titles -------------------------------------------------------------

    static boolean skipWatched(Context ctx) {
        return ctx.getSharedPreferences("home", Context.MODE_PRIVATE).getBoolean("random_skip_watched", true);
    }

    static void setSkipWatched(Context ctx, boolean on) {
        ctx.getSharedPreferences("home", Context.MODE_PRIVATE).edit().putBoolean("random_skip_watched", on).apply();
    }

    // ---- export and import -----------------------------------------------------------------------

    /**
     * Where an old watched-list export (before full backups) was kept: TV Town's folder on a plugged-in pen drive (Android/data/com.nareshjagriya.tvtown/files),
     * else on the TV's own storage. No storage permission is needed for either.
     */
    static File exportFile(Context ctx) {
        File[] dirs = ctx.getExternalFilesDirs(null);
        File best = null;
        for (int i = 0; dirs != null && i < dirs.length; i++) {
            if (dirs[i] == null) continue;
            if (best == null || i > 0) best = dirs[i];   // index 0 is the TV's own storage; later ones are drives
        }
        if (best == null) best = ctx.getFilesDir();
        return new File(best, FILE_NAME);
    }

    /** Reads the export file (pen drive first); newer changes win. Returns how many titles were taken, or -1. */
    static int importFrom(Context ctx) {
        File f = exportFile(ctx);
        if (!f.exists()) f = new File(ctx.getExternalFilesDir(null), FILE_NAME);
        if (!f.exists() || f.length() > 5_000_000) return -1;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int n = 0;
            for (int r; n < b.length && (r = in.read(b, n, b.length - n)) > 0; ) n += r;
            String text = new String(b, 0, n, StandardCharsets.UTF_8);
            if (!Backup.jsonDepthOk(text)) return -1;   // #153: never parse a stack-burst (Backup's #129 guard, same rule)
            JSONArray a = new JSONObject(text).optJSONArray("titles");
            int taken = 0;
            SharedPreferences.Editor ed = prefs(ctx).edit();
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject row = a.optJSONObject(i);
                if (row == null) continue;   // #141: one junk element skips, never aborts the import (was: Entry.from(null) threw into the catch below and every valid title after it was lost)
                Entry e = Entry.from(row);
                if (!e.valid() || IptvAccount.get(ctx) == null || !IptvAccount.get(ctx).scope.equals(e.scope) || (e.status == NONE && e.rating == 0)) continue;
                Entry mine = get(ctx, e.key);
                if (mine != null && mine.time >= e.time) continue;
                ed.putString(e.key, e.json().toString());
                taken++;
            }
            ed.apply();
            revision.incrementAndGet();
            return taken;
        } catch (Exception | StackOverflowError e) {   // #153: a stack-burst is an Error no Exception catch sees
            return -1;
        }
    }
    static Catalog.Title fromEntry(Library.Entry e) {
        int id = e.streamId > 0 ? e.streamId : 0;
        Catalog.Title t = new Catalog.Title(id, e.type, e.title, "", e.year > 0 ? e.year + "-01-01" : "", e.imdb);
        t.iptvScope = e.scope;
        t.iptvGroup = e.group; t.iptvGroupName = e.groupName;
        t.extension = e.extension;
        t.backdropUrl = e.poster;
        t.posterUrl = e.poster;
        t.tomato = e.tomato;
        t.language = e.language;
        t.genreCodes = new ArrayList<>(e.genres);
        return t;
    }
}
