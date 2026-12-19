package com.nareshjagriya.tvtown;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Not interested (#192): titles the viewer dismissed from the trending and
 * suggestion shelves, kept as local data with no network. Identity is the
 * title's own key ({@link Catalog.Title#key()} — the watchlist's
 * {@code iptv:<scope>:<type>:<streamId>} for catalog titles, the
 * {@code chart:<type>:<tmdbId>} key for metadata-only trending cards), never a
 * list position, so a dismissal survives restarts and catalog refreshes. The
 * prefs file is one {@code iptv_notinterested_<scope>} store per source, like
 * favorites' {@code iptv_fav_<scope>}. A dismissed title is filtered out of the
 * suggestion shelves on every read ({@link Services#rankedSuggestions}) and its
 * stored genres/cast demote similar titles in For You ranking — weaker than
 * this direct hide. Nothing here deletes watch history, favorites or catalog
 * data. Guest mode never writes: every write refuses while it is enabled, so
 * the owner's lists stay the owner's.
 *
 * <p>A chart-only card (no provider id) cannot enter the watched history, so
 * marking one watched stores a {@code watched} entry here instead; it leaves
 * the shelves the same way and un-hides from the same list. Catalog titles
 * marked watched go through {@link IptvProgress#markWatched} — the one watched
 * state the rest of the app reads — and never touch this store.
 */
final class NotInterested {

    private NotInterested() {
    }

    /** One dismissed title, as stored, with the signals its demotion reads. */
    static final class Entry {
        String key, type, title, scope, genres = "", cast = "";
        int year, streamId, tmdbId;
        long time;
        boolean watched;
        List<String> genreCodes = new ArrayList<>();

        JSONObject json() throws Exception {
            return new JSONObject().put("key", key).put("type", type).put("title", title)
                    .put("scope", scope).put("year", year).put("stream_id", streamId)
                    .put("tmdb", tmdbId).put("time", time).put("watched", watched)
                    .put("genres", genres).put("cast", cast)
                    .put("codes", new JSONArray(genreCodes));
        }

        static Entry from(JSONObject o) {
            Entry e = new Entry();
            e.key = o.optString("key");
            e.type = o.optString("type", "");
            e.title = o.isNull("title") ? "" : o.optString("title");
            e.scope = o.optString("scope", "");
            int year = o.optInt("year");
            e.year = year >= 0 && year <= 9999 ? year : 0;
            e.streamId = o.optInt("stream_id", 0);
            e.tmdbId = o.optInt("tmdb", 0);
            e.time = o.optLong("time");
            e.watched = o.optBoolean("watched", false);
            e.genres = o.optString("genres", "");
            e.cast = o.optString("cast", "");
            JSONArray codes = o.optJSONArray("codes");
            for (int i = 0; codes != null && i < codes.length() && e.genreCodes.size() < 128; i++)
                e.genreCodes.add(codes.optString(i));
            return e;
        }

        boolean valid() {
            if (scope == null || scope.isEmpty() || title == null || title.isEmpty()) return false;
            if (!Iptv.MOVIE.equals(type) && !Iptv.SERIES.equals(type)) return false;
            return key != null && key.equals(expectedKey(scope, type, streamId, tmdbId, title, year));
        }
    }

    /** The key a stored entry must carry for its own fields. */
    static String expectedKey(String scope, String type, int streamId, int tmdbId, String title, int year) {
        if (streamId > 0) return "iptv:" + scope + ":" + type + ":" + streamId;
        return chartKey(type, tmdbId, title, year);
    }

    /** A metadata-only trending card's key ({@link Catalog.Title#key()}'s chart branch). */
    static String chartKey(String type, int tmdbId, String title, int year) {
        return "chart:" + type + ":" + (tmdbId > 0 ? String.valueOf(tmdbId)
                : Services.normalize(title) + "/" + year);
    }

    /** Whether a title can be dismissed: a movie or series with a stable identity to store. */
    static boolean eligible(Catalog.Title t) {
        return t != null && t.title != null && !t.title.isEmpty()
                && (Iptv.MOVIE.equals(t.type) || Iptv.SERIES.equals(t.type))
                && ((t.iptvScope != null && t.id > 0) || t.availability != null);
    }

    static String keyOf(Catalog.Title t) {
        return t == null ? null : t.key();
    }

    /**
     * Whether {@code t} is one of the dismissed titles, by any of its identities:
     * its own key, its chart key, or its TMDB id (the bridge between a card
     * dismissed while metadata-only and the same film matched in the library).
     * Pure.
     */
    static boolean matchesHidden(Catalog.Title t, Set<String> keys, Set<String> tmdbKeys) {
        if (t == null) return false;
        if (keys != null && (keys.contains(t.key())
                || keys.contains(chartKey(t.type, t.tmdbId, t.title, t.year)))) return true;
        return tmdbKeys != null && t.tmdbId > 0 && tmdbKeys.contains(t.type + "/" + t.tmdbId);
    }

    /** Whether two titles name the same film or series, by key, provider id or TMDB id. Pure. */
    static boolean sameTitle(Catalog.Title a, Catalog.Title b) {
        if (a == null || b == null) return false;
        if (a.key().equals(b.key())) return true;
        if (a.iptvScope != null && a.iptvScope.equals(b.iptvScope) && a.type.equals(b.type)
                && a.id > 0 && a.id == b.id) return true;
        return a.tmdbId > 0 && a.tmdbId == b.tmdbId && a.type.equals(b.type);
    }

    /** Whether a write to the owner's lists is allowed at all. Pure. */
    static boolean canWrite(boolean guestEnabled) {
        return !guestEnabled;
    }

    // ---- the store -------------------------------------------------------------------

    private static SharedPreferences prefs(Context ctx, IptvAccount a) {
        return ctx.getSharedPreferences("iptv_notinterested_" + (a == null ? "none" : a.scope),
                Context.MODE_PRIVATE);
    }

    /** Bumped on every write, so the memoized key sets below can stamp themselves (#62 pattern). */
    private static final AtomicLong revision = new AtomicLong();

    static long revision() { return revision.get(); }

    private static String memoScope = "";
    private static long memoRevision = -1;
    private static Set<String> memoKeys = Collections.emptySet();
    private static Set<String> memoTmdbKeys = Collections.emptySet();

    private static synchronized void loadMemo(Context ctx) {
        IptvAccount a = IptvAccount.get(ctx);
        String scope = a == null ? "none" : a.scope;
        long rev = revision.get();
        if (scope.equals(memoScope) && rev == memoRevision) return;
        Set<String> keys = new HashSet<>(), tmdb = new HashSet<>();
        for (Object v : prefs(ctx, a).getAll().values()) {
            if (!(v instanceof String)) continue;
            try {
                Entry e = Entry.from(new JSONObject((String) v));
                if (e.valid() && scope.equals(e.scope)) {
                    keys.add(e.key);
                    if (e.tmdbId > 0) tmdb.add(e.type + "/" + e.tmdbId);
                }
            } catch (Exception ignored) { /* a damaged entry is skipped */ }
        }
        memoScope = scope;
        memoRevision = rev;
        memoKeys = keys;
        memoTmdbKeys = tmdb;
    }

    /** Every dismissed title's key for the active source. */
    static synchronized Set<String> keys(Context ctx) {
        loadMemo(ctx);
        return memoKeys;
    }

    /** Every dismissed title's {@code type/tmdbId} bridge for the active source. */
    static synchronized Set<String> tmdbKeys(Context ctx) {
        loadMemo(ctx);
        return memoTmdbKeys;
    }

    static boolean isHidden(Context ctx, Catalog.Title t) {
        return eligible(t) && matchesHidden(t, keys(ctx), tmdbKeys(ctx));
    }

    /** Every stored dismissal of the active source, newest first, damaged rows skipped. */
    static List<Entry> all(Context ctx) {
        List<Entry> out = new ArrayList<>();
        IptvAccount a = IptvAccount.get(ctx);
        if (a == null) return out;
        for (Object v : prefs(ctx, a).getAll().values()) {
            if (!(v instanceof String)) continue;
            try {
                Entry e = Entry.from(new JSONObject((String) v));
                if (e.valid() && a.scope.equals(e.scope)) out.add(e);
            } catch (Exception ignored) { /* a damaged entry is skipped */ }
        }
        Collections.sort(out, (x, y) -> Long.compare(y.time, x.time));
        return out;
    }

    private static Entry entryFor(IptvAccount a, Catalog.Title t, boolean watched) {
        Entry e = new Entry();
        e.key = keyOf(t);
        e.type = t.type;
        e.title = t.title;
        e.scope = t.iptvScope != null ? t.iptvScope : (a == null ? "" : a.scope);
        e.year = t.year;
        e.streamId = t.iptvScope != null ? t.id : 0;
        e.tmdbId = t.tmdbId;
        e.watched = watched;
        e.genres = t.genres == null ? "" : t.genres;
        e.cast = t.cast == null ? "" : t.cast;
        if (t.genreCodes != null) e.genreCodes = new ArrayList<>(t.genreCodes);
        return e;
    }

    private static final java.util.concurrent.ExecutorService writes = Work.pool(1);

    static void save(android.app.Activity a, java.util.function.Predicate<IptvAccount> change,
                     java.util.function.Consumer<Boolean> done) {
        IptvAccount account = IptvAccount.get(a);
        if (GuestMode.enabled(a) || account == null) { done.accept(false); return; }
        writes.execute(() -> {
            boolean saved = false;
            try {
                saved = account == IptvAccount.get(a) && !GuestMode.enabled(a) && change.test(account);
            } catch (RuntimeException unavailable) { /* report failure below */ }
            boolean ok = saved;
            a.runOnUiThread(() -> {
                if (!a.isDestroyed() && !a.isFinishing() && account == IptvAccount.get(a)) done.accept(ok);
            });
        });
    }

    private static boolean dismiss(Context ctx, IptvAccount account, Catalog.Title t, boolean watched) {
        if (ctx == null || !canWrite(GuestMode.enabled(ctx)) || !eligible(t)) return false;
        synchronized (writes) {
            Entry e = entryFor(account, t, watched);
            if (!e.valid() || !account.scope.equals(e.scope)) return false;
            e.time = System.currentTimeMillis();
            try {
                if (!prefs(ctx, account).edit().putString(e.key, e.json().toString()).commit()) return false;
            } catch (Exception damaged) {
                return false;
            }
            revision.incrementAndGet();
            loadMemo(ctx);
            return true;
        }
    }

    /** "Not interested": the title leaves the suggestion shelves and stays out. */
    static boolean hide(Context ctx, IptvAccount account, Catalog.Title t) {
        return dismiss(ctx, account, t, false);
    }

    /** A metadata-only trending card marked watched (no provider id for the history). */
    static boolean dismissWatched(Context ctx, IptvAccount account, Catalog.Title t) {
        return dismiss(ctx, account, t, true);
    }

    /** Brings a dismissed title back to the suggestions. */
    static boolean unhide(Context ctx, IptvAccount account, String key) {
        if (ctx == null || key == null || !canWrite(GuestMode.enabled(ctx))) return false;
        synchronized (writes) {
            if (!prefs(ctx, account).edit().remove(key).commit()) return false;
            revision.incrementAndGet();
            loadMemo(ctx);
            return true;
        }
    }

    // ---- ranking signals from a stored dismissal ---------------------------------------

    static Set<String> genreTokens(Entry e) {
        return e == null ? Collections.emptySet() : Services.genreTokens(e.genres, e.genreCodes);
    }

    static Set<String> castTokens(Entry e) {
        return e == null ? Collections.emptySet() : Services.castTokens(e.cast);
    }

    // ---- wording: English as written, Arabic beside it ---------------------------------
    // The app's own localization is English-in-code (L10n.t) with Arabic chosen
    // beside it exactly as the voice prompts choose it (VoiceLang): an Arabic
    // string where the resolution is Arabic, the English otherwise, never a
    // half-and-half screen.

    static String labelFor(boolean arabic, String english) {
        if (!arabic || english == null) return L10n.t(english);
        switch (english) {
            case "Not interested": return "غير مهتم";
            case "Watched": return "شوهد";
            case "OK to open · hold OK for more": return "اضغط موافق للفتح · اضغط مطولاً للمزيد";
            case "Hold OK for options": return "اضغط مطولاً على موافق للخيارات";
            case "Hidden from suggestions": return "مخفي من الاقتراحات";
            case "Marked watched": return "تمت مشاهدته";
            case "Shown in suggestions again": return "يظهر في الاقتراحات مرة أخرى";
            case "Could not save that": return "تعذر حفظ ذلك";
            case "Show in suggestions": return "إظهار في الاقتراحات";
            case "Nothing hidden yet. Hold OK on a trending title and choose Not interested.":
                return "لا شيء مخفي بعد. اضغط مطولاً على عنوان رائج واختر غير مهتم.";
            default: return L10n.t(english);
        }
    }

    /** The wording in the language in use (Arabic when the resolved language is Arabic). */
    static String label(Context ctx, String english) {
        boolean arabic = ctx != null && VoiceLang.isArabic(VoiceLang.language(ctx));
        return labelFor(arabic, english);
    }
}
