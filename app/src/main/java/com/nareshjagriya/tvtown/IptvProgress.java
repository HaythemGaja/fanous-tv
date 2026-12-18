package com.nareshjagriya.tvtown;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONObject;
import java.util.*;

final class IptvProgress {
    final String scope, kind, name, extension, art;
    final int id, seriesId;
    String category = "";
    /** The title's wide hero art (its backdrop), when the page that started playback knew one; the player's loading screen shows it full screen. */
    String backdrop = "";
    /** An episode's parent series name (#104), when the page that built the episode knew it; "" otherwise (older records, resolved again at playback). */
    String seriesName = "";
    /** The title's other known artwork addresses (#105), snapshotted when playback opened — wide scene/backdrop first, posters last; never fetched for. */
    final List<String> saverArt = new ArrayList<>();
    /** The title's logo art address (#105), shown beside the screensaver caption when known; "" otherwise. */
    String saverLogo = "";
    long position, duration, updated;
    double rating;
    int episodeNumber;
    /** How many times a live channel has been watched (live records only; Discover's Most watched order). */
    int watches;
    /** The season an episode belongs to (0 when the source never said); failover matches on it. */
    int season;
    boolean ended;

    static IptvProgress unfinishedEpisode(Context c, IptvProgress show) {
        for (IptvProgress episode : all(c)) {
            if (episode.scope.equals(show.scope) && episode.seriesId == show.id && episode.position > 0
                    && !episode.ended && (episode.duration <= 0 || episode.position < episode.duration)) return episode;
        }
        return null;
    }

    /** The source parser orders the episodes numerically within each season. */
    static IptvProgress startingEpisode(SortedMap<Integer,List<IptvProgress>> seasons, IptvProgress last,
                                        java.util.function.Predicate<IptvProgress> visible) {
        IptvProgress firstRegular = null, firstSpecial = null;
        boolean afterLast = false;
        for (Map.Entry<Integer,List<IptvProgress>> season : seasons.entrySet()) {
            for (IptvProgress ep : season.getValue()) {
                boolean isLast = last != null && last.ended && ep.id == last.id;
                if (!visible.test(ep)) {
                    if (isLast) afterLast = true;   // #163: a locked last episode still marks the place — the next visible regular follows it, instead of replaying the first
                    continue;
                }
                if (season.getKey() <= 0 || ep.episodeNumber == 0) {
                    if (firstSpecial == null) firstSpecial = ep;
                    if (isLast) afterLast = true;   // #165: a visible finished special marks the place too, as its hidden twin does (#163) — else the next play replays the first regular, or the finished special itself when no regular is showing
                    continue;
                }
                if (firstRegular == null) firstRegular = ep;
                if (afterLast) return ep;
                if (isLast) afterLast = true;
            }
        }
        if (afterLast) return null;
        return firstRegular != null ? firstRegular : firstSpecial;
    }

    static IptvProgress lastEpisode(Context c, String scope, int parent) {
        return read(c.getSharedPreferences("iptv_watched_" + scope,0).getString("tv/" + parent,null));
    }

    IptvProgress(String scope,String kind,int id,int seriesId,String name,String ext,String art) {
        this.scope = scope; this.kind = kind; this.id = id; this.seriesId = seriesId;
        this.name = name; this.extension = ext == null ? "" : ext; this.art = art == null ? "" : art;
    }
    String key() { return kind + "/" + id; }
    private SharedPreferences prefs(Context c) { return c.getSharedPreferences("iptv_resume_" + scope,0); }
    void remove(Context c) { prefs(c).edit().remove(key()).apply(); }
    /** A position taken from a stream that actually framed counts as watched at 30 s (#122). */
    static final long WATCHED_MIN_MS = 30_000L;

    /**
     * Resume truth (#122), pure: a checkpoint may be written only for a stream
     * that played — framed at least once (streamOk), not completed, not live,
     * at a real position, out of IDLE. A failover source that seeks to the
     * carried resume point and dies before its first frame sits at that
     * position in BUFFERING, and used to save it (and, past 30 s, mark the
     * never-played source watched) as if the viewer had reached it.
     */
    static boolean shouldCheckpoint(boolean played, boolean completed, boolean live, long positionMs, boolean idle) {
        return played && !completed && !live && positionMs > 0 && !idle;
    }

    /** The watched mark follows the same truth: played, and at least {@link #WATCHED_MIN_MS} in. */
    static boolean shouldRememberWatched(boolean played, long positionMs) {
        return played && positionMs >= WATCHED_MIN_MS;
    }

    /**
     * Whether a checkpoint at {@code position}/{@code totalDuration} differs from the record
     * already held ({@code savedPosition}/{@code savedDuration}), pure (#135). The player
     * checkpoints every 15 s while a title is open, paused or playing; re-saving an identical
     * record rewrote the whole resume prefs file and bumped {@link #historyVersion} for
     * nothing, hour after paused hour. A playing position advances every tick, so real
     * checkpoints still land exactly as before.
     */
    static boolean saveChanged(long savedPosition, long savedDuration, long position, long totalDuration) {
        return position != savedPosition || Math.max(0, totalDuration) != savedDuration;
    }

    void save(Context c,long pos,long total) {
        if ("live".equals(kind) || pos <= 0) return;
        long dur = Math.max(0,total);
        if (!saveChanged(position, duration, pos, dur)) return;   // #135: identical checkpoint — the stored record already says this
        position = pos;
        duration = dur;
        updated = System.currentTimeMillis();
        prefs(c).edit().putString(key(),json().toString()).apply();
        historyVersion.incrementAndGet();
    }
    static final java.util.concurrent.atomic.AtomicLong historyVersion = new java.util.concurrent.atomic.AtomicLong();

    /**
     * The history record for a title marked watched from a shelf (#192): the same
     * fields a finished playback writes (scope, kind, the parent series as its own
     * id, provider group as the category, poster), ended, so every reader of the
     * watched store — For You's seeds and exclusions, the Title page's "Watched"
     * word — reads this mark exactly like a viewing. Pure, like {@link #liveProgress}.
     */
    static IptvProgress watchedProgress(Catalog.Title t) {
        IptvProgress p = new IptvProgress(t.iptvScope, t.type, t.id, 0, t.title, t.extension, t.poster());
        p.category = t.iptvGroup;
        p.rating = t.rating;
        p.ended = true;
        return p;
    }

    /**
     * Marks a catalog title watched (#192) through the shared watched store:
     * {@link #remember} under the title's own identity, no parallel flag. Guest
     * mode never writes into the owner's history, and a metadata-only card (no
     * provider id) has no history identity to write — its caller dismisses it
     * through {@link NotInterested} instead.
     */
    static boolean markWatched(Context c, Catalog.Title t) {
        if (c == null || t == null || GuestMode.enabled(c)) return false;
        if ((!Iptv.MOVIE.equals(t.type) && !Iptv.SERIES.equals(t.type))
                || t.iptvScope == null || t.id <= 0) return false;
        watchedProgress(t).remember(c);
        return true;
    }

    void remember(Context c) {
        if (Iptv.LIVE.equals(kind)) return;
        updated = System.currentTimeMillis();
        // One seed per movie or parent series, separately from resumable playback.
        String identity = seriesId > 0 ? "tv/" + seriesId : key();
        c.getSharedPreferences("iptv_watched_" + scope, 0).edit().putString(identity,json().toString()).apply();
        historyVersion.incrementAndGet();
    }

    /** Kids mode (#39): an episode resolves to its parent series; anything unapproved is denied. */
    static boolean kidsDenied(Context c, IptvProgress p) {
        if (p == null || !GuestMode.enabled(c)) return false;
        String kind = p.seriesId > 0 ? Iptv.SERIES : ("series".equals(p.kind) ? Iptv.SERIES : p.kind);
        int id = p.seriesId > 0 ? p.seriesId : p.id;
        return !GuestMode.allows(c,p.scope,kind,p.category,id);
    }

    static List<IptvProgress> history(Context c, String scope) {
        List<IptvProgress> rows = new ArrayList<>(all(c));
        for (Object value : c.getSharedPreferences("iptv_watched_" + scope, 0).getAll().values()) {
            IptvProgress p = value instanceof String ? read((String)value) : null;
            // Live watches (rememberLive) share this store but are not recommendation seeds:
            // they belong to Discover's Live TV Continue Watching shelf, nowhere else.
            if (p != null && scope.equals(p.scope) && !Iptv.LIVE.equals(p.kind)) rows.add(p);
        }
        rows.removeIf(p -> !scope.equals(p.scope) || p.seriesId > 0 &&
                !Access.permitted(c,Access.title(scope,"episode",p.id)));
        rows.removeIf(p -> kidsDenied(c,p));
        rows.sort((a,b) -> Long.compare(b.updated,a.updated));
        return rows;
    }
    JSONObject json() {
        JSONObject o = new JSONObject();
        try {
            // #157: every string field bounded — this record rides whole in the
            // playback Intent extras, and a crafted catalog/backup field past
            // Binder's ~1 MB transaction crashed the launch carrying it.
            org.json.JSONArray saver = new org.json.JSONArray();
            for (String u : saverArt) saver.put(Services.capField(u));
            o.put("episode_number",episodeNumber).put("season",season).put("ended",ended).put("group",Services.capField(category)).put("scope",Services.capField(scope)).put("kind",Services.capField(kind)).put("id",id).put("series",seriesId).put("name",Services.capField(name))
                    .put("rating",rating).put("ext",Services.capField(extension)).put("art",Services.capField(art)).put("backdrop",Services.capField(backdrop)).put("series_name",Services.capField(seriesName)).put("saver_art",saver).put("saver_logo",Services.capField(saverLogo)).put("pos",position).put("dur",duration).put("at",updated).put("watches",watches);
        } catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); }
        return o;
    }
    static IptvProgress read(String data) {
        try {
            JSONObject o = new JSONObject(data);
            IptvProgress p = new IptvProgress(o.getString("scope"),o.getString("kind"),o.getInt("id"),
                    o.optInt("series"),o.getString("name"),o.getString("ext"),o.optString("art"));
            p.episodeNumber = Math.max(0, o.optInt("episode_number"));   // #142: floored like pos/dur/watches below (#141) — a crafted record's negative counts never reach the episode lists
            p.season = Math.max(0, o.optInt("season"));
            p.ended = o.optBoolean("ended");
            p.category = o.optString("group");
            p.backdrop = o.optString("backdrop");
            p.seriesName = o.optString("series_name");
            org.json.JSONArray saver = o.optJSONArray("saver_art");
            if (saver != null) for (int i = 0; i < saver.length(); i++) {
                String url = saver.optString(i);
                if (!url.isEmpty() && p.saverArt.size() < PauseSaver.MAX_ART) p.saverArt.add(url);   // #143: the reader stops at the writer's bound (PauseSaver.collect keeps at most MAX_ART) — a crafted record's extra pieces are dropped, as the recents reader caps at MAX_RECENT (#142)
            }
            p.saverLogo = o.optString("saver_logo");
            p.rating = MediaRating.valid(o.optDouble("rating",0));
            // #141: the mirror clamps its counts as it already clamped rating — a
            // crafted record's negative position reached seekTo, and its watches
            // could wrap the live counter below zero.
            p.position = Math.max(0, o.optLong("pos")); p.duration = Math.max(0, o.optLong("dur")); p.updated = o.optLong("at");
            p.watches = Math.max(0, o.optInt("watches",0));
            return p;
        } catch (Exception ignored) { return null; }
    }
    long resume(Context c) {
        return resumePosition(read(prefs(c).getString(key(),"")));
    }

    /**
     * Where playback of a title starts from its saved record (#195): a finished
     * record (ended, kept since #195 so the episode cards can show it watched)
     * replays from the beginning; anything else resumes at its saved position.
     * Pure, so the finished-replay rule is unit-testable off the TV.
     */
    static long resumePosition(IptvProgress saved) {
        return saved == null || saved.ended ? 0 : Math.max(0, saved.position);
    }

    /**
     * A playback that reached its end (#195): the record stays, ended, instead
     * of being removed — the resume shelves skip ended records exactly as they
     * skipped the deleted ones, and the episode cards now read the finished
     * mark from the record that used to vanish (the owner's "nothing tells me
     * what I watched"). Written unconditionally (no identical-checkpoint skip):
     * the last in-play checkpoint can sit at this very position with ended
     * still false, and the finished record must differ from it by that flag.
     */
    void saveFinished(Context c, long pos, long total) {
        if ("live".equals(kind)) return;
        position = Math.max(0, pos);
        duration = Math.max(0, total);
        updated = System.currentTimeMillis();
        prefs(c).edit().putString(key(), json().toString()).apply();
        historyVersion.incrementAndGet();
    }
    /** The saved record for another item (an episode of a series, say), or null when never played. */
    static IptvProgress stored(Context c, IptvProgress item) {
        return item == null ? null : read(item.prefs(c).getString(item.key(),""));
    }
    static List<Catalog.Title> shelf(Iptv db,int limit){
        return shelf(db,null,limit);
    }

    /** The Continue Watching shelf for one kind only (null: every kind, as Highlights shows it). */
    static List<Catalog.Title> shelf(Iptv db,String onlyKind,int limit){
        List<Catalog.Title> out=new ArrayList<>(); Set<String> seen=new HashSet<>();
        if(limit<=0) return out;   // #136: a limit of nothing asks for nothing, as the #112 rule already holds elsewhere (was: one card)
        for(IptvProgress p:all(db.context)){
            if(!p.scope.equals(db.account.scope) || p.ended || p.position<=0 || p.duration>0 && p.position>=p.duration)continue;
            String kind=p.seriesId>0?Iptv.SERIES:p.kind;int id=p.seriesId>0?p.seriesId:p.id;
            if(onlyKind!=null && !onlyKind.equals(kind))continue;
            Catalog.Title t=db.cachedTitle(kind,id);
            // #123: all() judged the stored group; the live title is judged as it stands now
            // (the Favorites/Watchlist #113 rule) — a title that moved out of kids approval
            // since it was watched leaves this shelf too, poster and all.
            if(t==null || !Access.permitted(db.context,Access.content(t.iptvScope,kind,id,t.iptvGroup)) ||
                    GuestMode.enabled(db.context) && !GuestMode.allows(db.context,t.iptvScope,kind,t.iptvGroup,id) ||
                    p.seriesId>0 && !Access.permitted(db.context,Access.title(t.iptvScope,"episode",p.id)) || !seen.add(t.key()))continue;
            t.resumeItem=p;out.add(t);if(out.size()>=limit)break;
        }return out;
    }

    /**
     * The history record for a live channel a surface is actually playing (#95): the same
     * fields the full-screen player's record carries (scope, provider group as the category,
     * extension, poster), so the History category's access and kids filters read it exactly
     * like a full-screen watch. Pure, so the record/read round-trip is unit-testable.
     */
    static IptvProgress liveProgress(Catalog.Title t) {
        IptvProgress p = new IptvProgress(t.iptvScope, Iptv.LIVE, t.id, 0, t.title, t.extension, t.poster());
        p.category = t.iptvGroup;
        p.rating = t.rating;
        return p;
    }

    /**
     * Live history rows for one source, newest first, each channel once (#95): the pure
     * ordering/dedup behind {@link #recentLive}, kept apart from its access filtering so the
     * most-recent-first, deduplicated, source-scoped read can be unit-tested directly.
     */
    static List<IptvProgress> newestLiveFirst(java.util.Collection<IptvProgress> rows, String scope, int limit) {
        List<IptvProgress> live = new ArrayList<>();
        if (rows != null) for (IptvProgress p : rows) {
            if (p != null && scope != null && scope.equals(p.scope) && Iptv.LIVE.equals(p.kind)) live.add(p);
        }
        live.sort((a, b) -> Long.compare(b.updated, a.updated));
        List<IptvProgress> out = new ArrayList<>();
        if (limit == 0) return out;   // #136: zero asks for nothing (was: one row); a negative limit still means unbounded
        Set<Integer> seen = new HashSet<>();
        for (IptvProgress p : live) {
            if (!seen.add(p.id)) continue;
            out.add(p);
            if (limit >= 0 && out.size() >= limit) break;
        }
        return out;
    }

    /** Recently watched channels as shelf cards — the Live TV section's Continue Watching. */
    static List<Catalog.Title> liveShelf(Iptv db,int limit){
        List<Catalog.Title> out=new ArrayList<>();
        for(IptvProgress p:recentLive(db.context,db.account.scope,limit)){
            Catalog.Title t=db.cachedTitle(Iptv.LIVE,p.id);
            // #123: same live-group kids re-check as the Continue shelf above.
            if(t==null || !Access.permitted(db.context,Access.content(t.iptvScope,Iptv.LIVE,p.id,t.iptvGroup))
                    || GuestMode.enabled(db.context) && !GuestMode.allows(db.context,t.iptvScope,Iptv.LIVE,t.iptvGroup,p.id))continue;
            out.add(t);
        }return out;
    }

    /**
     * A live channel was watched: remembered in the same watched store as everything else
     * (keyed apart, so it never leaks into the movie/series history), newest first when read
     * back through recentLive. Live streams keep no position — this is a recency record only.
     */
    static void rememberLive(Context c, IptvProgress p) {
        if (p == null || !Iptv.LIVE.equals(p.kind)) return;
        SharedPreferences store = c.getSharedPreferences("iptv_watched_" + p.scope, 0);
        IptvProgress before = read(store.getString("live/" + p.id, null));
        p.watches = (before != null ? before.watches : 0) + 1;   // the count Most watched sorts by
        p.updated = System.currentTimeMillis();
        store.edit().putString("live/" + p.id, p.json().toString()).apply();
        historyVersion.incrementAndGet();
    }

    /** Recently watched live channels, newest first — Discover's Live TV Continue Watching. */
    static List<IptvProgress> recentLive(Context c, String scope, int limit) {
        List<IptvProgress> rows = new ArrayList<>();
        for (Object value : c.getSharedPreferences("iptv_watched_" + scope, 0).getAll().values()) {
            IptvProgress p = value instanceof String ? read((String)value) : null;
            if (p != null) rows.add(p);
        }
        // Access and kids filtering first (#95: a locked channel stays in History but still
        // gates before playing — liveShelf's permitted() check, not this read, enforces that),
        // then the pure newest-first dedup under this source's scope.
        rows.removeIf(p -> !scope.equals(p.scope) || !Iptv.LIVE.equals(p.kind)
                || Access.hidden(c, Iptv.LIVE) || Access.hidden(c, Access.title(scope, Iptv.LIVE, p.id))
                || Access.hidden(c, Access.group(scope, Iptv.LIVE, p.category)) || kidsDenied(c,p));
        return newestLiveFirst(rows, scope, limit);
    }

    static List<IptvProgress> all(Context c) {
        List<IptvProgress> list = new ArrayList<>();
        IptvAccount a = IptvAccount.get(c);
        if (a == null) return list;
        for (Object value : c.getSharedPreferences("iptv_resume_" + a.scope,0).getAll().values()) {
            if (value instanceof String) {
                IptvProgress p = read((String)value);
                if (p != null && p.scope.equals(a.scope)) {
                    String kind = p.kind.equals("series") ? Iptv.SERIES : p.kind;
                    if (!Access.hidden(c,kind) && !(p.seriesId>0 && Access.hidden(c,Access.title(a.scope,"episode",p.id))) && !Access.hidden(c,Access.group(a.scope,kind,p.category))
                            && !Access.hidden(c,Access.title(a.scope,kind,p.seriesId>0?p.seriesId:p.id)) && !kidsDenied(c,p)) list.add(p);
                }
            }
        }
        list.sort((p,q) -> Long.compare(q.updated,p.updated));
        return list;
    }
}
