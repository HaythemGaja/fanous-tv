package com.nareshjagriya.tvtown;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Persisted series episodes (R6): the provider episode list (and TMDB season metadata)
 * is saved after its first load and served on every reopen — no refetch while browsing
 * or reopening. Only Refresh data invalidates it, via {@link #markAllStale}: the next
 * open of a series then refetches once, and if that fetch fails the stale stored list
 * is served rather than an error (old data stays until new data is proven, R13).
 *
 * Files are per account scope + series id in the app files dir, written through
 * {@link RefreshCore.StagedFiles} (staging sibling + rename), never truncated in place.
 * Episode identity is the provider's own (scope, series id, episode id); nothing here
 * stores credentials or stream URLs — {@link IptvProgress#json()} carries name/art/
 * extension only, the same record the resume store already persists.
 */
final class EpisodeStore {
    private EpisodeStore() {}

    private static final String PREFS = "episode_store";
    private static final long MAX_BYTES = 4L * 1024 * 1024;
    private static final int MAX_SEASONS = 100, MAX_EPISODES = 5000;

    static final class Stored {
        final SortedMap<Integer, List<IptvProgress>> seasons;
        final long generation;
        /** True when Refresh data has advanced past this copy: refetch on open, fall back to this on failure. */
        final boolean stale;
        Stored(SortedMap<Integer, List<IptvProgress>> seasons, long generation, boolean stale) {
            this.seasons = seasons;
            this.generation = generation;
            this.stale = stale;
        }
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, 0); }

    /** The episode invalidation generation for an account; bumped only by Refresh data. */
    static long generation(Context c, String scope) {
        return prefs(c).getLong("gen/" + scope, 0);
    }

    /**
     * Refresh data's episode half: every stored list for the account becomes stale.
     * Files are kept (they are the fallback if the refetch fails); each series refetches
     * once on its next open. Also clears per-series fetch attempts for the new generation.
     */
    static synchronized void markAllStale(Context c, String scope) {
        SharedPreferences p = prefs(c);
        SharedPreferences.Editor edit = p.edit().putLong("gen/" + scope, generation(c, scope) + 1);
        for (String key : p.getAll().keySet())
            if (key.startsWith("attempt/" + scope + "/")) edit.remove(key);
        edit.commit();
    }

    /** Whether an app-files name is one of scope's episode files (#113). */
    static boolean belongsToScope(String fileName, String scope) {
        return scope != null && !scope.isEmpty() && fileName != null
                && fileName.startsWith("episodes-" + scope + "-") && fileName.endsWith(".json");
    }

    /**
     * Source removal (#113): deletes scope's episode files and its generation/attempt
     * keys. Without this the files outlived the source and were served as fresh again
     * if the same credentials (hence the same scope) were ever re-added.
     */
    static synchronized void wipeScope(Context c, String scope) {
        if (scope == null || scope.isEmpty()) return;
        File dir = c.getFilesDir();
        File[] files = dir == null ? null : dir.listFiles();
        if (files != null) for (File f : files) if (belongsToScope(f.getName(), scope)) f.delete();
        SharedPreferences p = prefs(c);
        SharedPreferences.Editor edit = p.edit().remove("gen/" + scope);
        for (String key : p.getAll().keySet())
            if (key.startsWith("attempt/" + scope + "/")) edit.remove(key);
        edit.commit();
    }


    /**
     * Claims the one stale-refetch attempt for a series in the current generation.
     * Returns false when an attempt already happened (and presumably failed), so repeated
     * opens after a failed refresh serve the stale list instead of re-requesting.
     */
    static synchronized boolean claimFetchAttempt(Context c, String scope, int seriesId) {
        String key = "attempt/" + scope + "/" + seriesId;
        long gen = generation(c, scope);
        if (prefs(c).getLong(key, -1) == gen) return false;
        prefs(c).edit().putLong(key, gen).commit();
        return true;
    }

    /** A per-series "Refresh episodes" tap: the next load fetches even if an attempt was claimed. */
    static synchronized void clearFetchAttempt(Context c, String scope, int seriesId) {
        prefs(c).edit().remove("attempt/" + scope + "/" + seriesId).commit();
    }

    /**
     * Merge a fresh fetch over the stored list (#196): fetched episodes win per
     * id and new ones (the 11th/12th episode) append in number order. A fetch
     * that came back SHORTER than what is stored is treated as a partial
     * provider answer — stored episodes it omitted are kept rather than
     * silently dropped; a fetch at least as long is the provider's whole
     * truth and replaces the list. Watched/resume records live in their own
     * store keyed by episode id, so merging never touches them. Pure.
     */
    static SortedMap<Integer, List<IptvProgress>> mergeSeasons(
            SortedMap<Integer, List<IptvProgress>> stored,
            SortedMap<Integer, List<IptvProgress>> fetched) {
        if (fetched == null || fetched.isEmpty()) return stored;
        if (stored == null || stored.isEmpty()) return fetched;
        int storedCount = 0, fetchedCount = 0;
        for (List<IptvProgress> eps : stored.values()) storedCount += eps.size();
        for (List<IptvProgress> eps : fetched.values()) fetchedCount += eps.size();
        if (fetchedCount >= storedCount) return fetched;
        SortedMap<Integer, List<IptvProgress>> merged = new TreeMap<>();
        java.util.Set<Integer> fetchedIds = new java.util.HashSet<>();
        for (Map.Entry<Integer, List<IptvProgress>> e : fetched.entrySet()) {
            merged.put(e.getKey(), new ArrayList<>(e.getValue()));
            for (IptvProgress ep : e.getValue()) fetchedIds.add(ep.id);
        }
        for (Map.Entry<Integer, List<IptvProgress>> e : stored.entrySet()) {
            List<IptvProgress> season = merged.computeIfAbsent(e.getKey(), k -> new ArrayList<>());
            for (IptvProgress ep : e.getValue())
                if (!fetchedIds.contains(ep.id)) season.add(ep);
            season.sort(java.util.Comparator.comparingInt(
                    ep -> ep.episodeNumber < 0 ? Integer.MAX_VALUE : ep.episodeNumber));
        }
        return merged;
    }

    private static File file(Context c, String scope, int seriesId) {
        return new File(c.getFilesDir(), "episodes-" + scope + "-" + seriesId + ".json");
    }

    private static File tmdbFile(Context c, String scope, int seriesId, int season) {
        return new File(c.getFilesDir(), "episodes-" + scope + "-" + seriesId + "-tmdb" + season + ".json");
    }

    /** The stored episode list for a series, or null when none/corrupt/foreign. */
    static synchronized Stored read(Context c, String scope, int seriesId) {
        try {
            File f = file(c, scope, seriesId);
            if (!f.isFile() || f.length() > MAX_BYTES) return null;
            return decode(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8),
                    scope, seriesId, generation(c, scope));
        } catch (IOException unreadable) {
            return null;
        }
    }

    /**
     * Whether a season map fits the stored caps decode enforces (#153): counted
     * BEFORE encoding — save used to build the full JSON/string/bytes for a
     * 100k-episode series and only then learn decode would refuse it (and the
     * reader refuses files over 4 MiB besides). Pure.
     */
    static boolean withinCaps(SortedMap<Integer, List<IptvProgress>> seasons) {
        if (seasons == null || seasons.isEmpty() || seasons.size() > MAX_SEASONS) return false;
        int total = 0;
        for (List<IptvProgress> episodes : seasons.values()) {
            if (episodes == null) return false;
            total += episodes.size();
            if (total > MAX_EPISODES) return false;
        }
        return true;
    }

    /** Saves a freshly fetched episode list under the current generation. Empty lists are not saved. */
    static synchronized boolean save(Context c, String scope, int seriesId,
                                     SortedMap<Integer, List<IptvProgress>> seasons) {
        if (!withinCaps(seasons)) return false;   // #153: refuse oversize maps before encoding them whole
        try {
            byte[] bytes = encode(scope, seriesId, generation(c, scope), seasons)
                    .getBytes(StandardCharsets.UTF_8);
            File target = file(c, scope, seriesId);
            RefreshCore.StagedFiles staging = new RefreshCore.StagedFiles(target.getParentFile());
            staging.stageValidated(target.getName(), bytes,
                    b -> decode(new String(b, StandardCharsets.UTF_8), scope, seriesId, Long.MAX_VALUE) != null);
            staging.commit();
            return true;
        } catch (IOException | JSONException failed) {
            return false;
        }
    }

    // ---- TMDB season metadata (stills/stories/scores shown on episode cards) ----

    static final class StoredSeason {
        final Map<Integer, Tmdb.Episode> episodes;
        final boolean stale;
        StoredSeason(Map<Integer, Tmdb.Episode> episodes, boolean stale) {
            this.episodes = episodes;
            this.stale = stale;
        }
    }

    static synchronized StoredSeason readTmdbSeason(Context c, String scope, int seriesId, int season) {
        try {
            File f = tmdbFile(c, scope, seriesId, season);
            if (!f.isFile() || f.length() > MAX_BYTES) return null;
            return decodeTmdbSeason(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8),
                    scope, seriesId, season, generation(c, scope));
        } catch (IOException unreadable) {
            return null;
        }
    }

    static synchronized boolean saveTmdbSeason(Context c, String scope, int seriesId, int season,
                                               Map<Integer, Tmdb.Episode> episodes) {
        if (episodes == null || episodes.isEmpty() || episodes.size() > MAX_EPISODES) return false;   // #153: as save — counted before encoding
        try {
            byte[] bytes = encodeTmdbSeason(scope, seriesId, season, generation(c, scope), episodes)
                    .getBytes(StandardCharsets.UTF_8);
            File target = tmdbFile(c, scope, seriesId, season);
            RefreshCore.StagedFiles staging = new RefreshCore.StagedFiles(target.getParentFile());
            staging.stageValidated(target.getName(), bytes,
                    b -> decodeTmdbSeason(new String(b, StandardCharsets.UTF_8), scope, seriesId, season,
                            Long.MAX_VALUE) != null);
            staging.commit();
            return true;
        } catch (IOException | JSONException failed) {
            return false;
        }
    }

    // ---- codecs (pure; unit-tested) ------------------------------------------

    static String encode(String scope, int seriesId, long generation,
                         SortedMap<Integer, List<IptvProgress>> seasons) throws JSONException {
        JSONObject bySeason = new JSONObject();
        for (Map.Entry<Integer, List<IptvProgress>> entry : seasons.entrySet()) {
            JSONArray rows = new JSONArray();
            for (IptvProgress ep : entry.getValue()) rows.put(ep.json());
            bySeason.put(String.valueOf(entry.getKey()), rows);
        }
        return new JSONObject().put("scope", scope).put("series", seriesId)
                .put("gen", generation).put("at", System.currentTimeMillis())
                .put("seasons", bySeason).toString();
    }

    /** Decodes and validates identity: a list stored for another account/series is never served. */
    static Stored decode(String json, String scope, int seriesId, long currentGeneration) {
        try {
            JSONObject root = new JSONObject(json);
            if (!scope.equals(root.getString("scope")) || root.getInt("series") != seriesId) return null;
            JSONObject bySeason = root.getJSONObject("seasons");
            if (bySeason.length() == 0 || bySeason.length() > MAX_SEASONS) return null;
            SortedMap<Integer, List<IptvProgress>> seasons = new TreeMap<>();
            int total = 0;
            Iterator<String> keys = bySeason.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                int season = Integer.parseInt(key);
                JSONArray rows = bySeason.getJSONArray(key);
                List<IptvProgress> episodes = new ArrayList<>();
                for (int i = 0; i < rows.length(); i++) {
                    IptvProgress ep = IptvProgress.read(rows.getJSONObject(i).toString());
                    if (ep == null || !scope.equals(ep.scope) || ep.seriesId != seriesId || ep.id <= 0)
                        return null;
                    episodes.add(ep);
                    if (++total > MAX_EPISODES) return null;
                }
                if (!episodes.isEmpty()) seasons.put(season, episodes);
            }
            if (seasons.isEmpty()) return null;
            long gen = root.optLong("gen", 0);
            return new Stored(seasons, gen, gen < currentGeneration);
        } catch (JSONException | NumberFormatException invalid) {
            return null;
        }
    }

    static String encodeTmdbSeason(String scope, int seriesId, int season, long generation,
                                   Map<Integer, Tmdb.Episode> episodes) throws JSONException {
        JSONArray rows = new JSONArray();
        for (Tmdb.Episode ep : episodes.values()) {
            rows.put(new JSONObject().put("number", ep.number).put("name", ep.name)
                    .put("overview", ep.overview).put("airDate", ep.airDate)
                    .put("runtime", ep.runtime).put("rating", ep.rating)
                    .put("still", ep.still == null ? JSONObject.NULL : ep.still));
        }
        return new JSONObject().put("scope", scope).put("series", seriesId).put("season", season)
                .put("gen", generation).put("episodes", rows).toString();
    }

    static StoredSeason decodeTmdbSeason(String json, String scope, int seriesId, int season,
                                         long currentGeneration) {
        try {
            JSONObject root = new JSONObject(json);
            if (!scope.equals(root.getString("scope")) || root.getInt("series") != seriesId
                    || root.getInt("season") != season) return null;
            JSONArray rows = root.getJSONArray("episodes");
            if (rows.length() == 0 || rows.length() > MAX_EPISODES) return null;
            Map<Integer, Tmdb.Episode> episodes = new TreeMap<>();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject r = rows.getJSONObject(i);
                Tmdb.Episode ep = new Tmdb.Episode(r.getInt("number"), r.optString("name"),
                        r.optString("overview"), r.optString("airDate"), r.optInt("runtime"),
                        r.optDouble("rating", 0), r.isNull("still") ? null : r.optString("still", null));
                episodes.put(ep.number, ep);
            }
            long gen = root.optLong("gen", 0);
            return new StoredSeason(episodes, gen < currentGeneration);
        } catch (JSONException invalid) {
            return null;
        }
    }
}
