package com.nareshjagriya.tvtown;

import android.content.Context;
import android.util.AtomicFile;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Small per-account JSON shelves for first paint. The full SQLite index owns playback identity.
 *
 * Manual-only (R6): each snapshot records the manual-refresh generation it was saved
 * under. A stored snapshot is served as-is — whatever its signature — until Refresh
 * data advances the generation (see {@link RefreshCore#decide}); signature drift alone
 * never re-fetches or re-matches. Replacement is staged (R13): new snapshots are
 * encoded and validated first, then swapped in file by file; a failed refresh leaves
 * the previous snapshots untouched, so an offline Refresh keeps the old shelves.
 *
 * Restricted titles: a snapshot may contain titles that later become locked/hidden.
 * Reads filter hidden kinds/titles/groups here, and callers that serve a shelf apply
 * {@link Access#permitted} on read as well — storing is not leaking.
 */
final class ShelfSnapshot {
    final List<Catalog.Title> titles = new ArrayList<>();
    final long savedAt;
    /** Manual-refresh generation this snapshot was saved under (0 for pre-R6 snapshots). */
    final long generation;
    private ShelfSnapshot(long savedAt, long generation) {
        this.savedAt = savedAt;
        this.generation = generation;
    }

    private static final String GEN_PREFS = "manual_refresh";

    /** The account's manual-refresh generation; advanced only by a committed Refresh data. */
    static long manualGeneration(Iptv db) {
        return db.context.getSharedPreferences(GEN_PREFS, 0).getLong(db.account.scope, 0);
    }

    private static void setManualGeneration(Iptv db, long generation) {
        db.context.getSharedPreferences(GEN_PREFS, 0).edit()
                .putLong(db.account.scope, generation).commit();
    }

    boolean fresh() {
        long age = System.currentTimeMillis() - savedAt;
        return age >= 0 && age < Iptv.FRESH_MS;
    }

    private static AtomicFile file(Iptv db, String shelf) {
        return new AtomicFile(new File(db.context.getFilesDir(), "shelf-" + db.account.scope + "-" + Net.sha1(shelf) + ".json"));
    }

    /** Whether an app-files name is one of scope's shelf snapshot files (#125). */
    static boolean belongsToScope(String fileName, String scope) {
        return scope != null && !scope.isEmpty() && fileName != null
                && fileName.startsWith("shelf-" + scope + "-") && fileName.endsWith(".json");
    }

    /**
     * Source removal (#125): deletes scope's shelf snapshot files. Without this they
     * outlived the source and {@link #readAny} served them again if the same account
     * (hence the same scope) was re-added, before any Refresh data.
     */
    static synchronized void wipeScope(Context c, String scope) {
        if (scope == null || scope.isEmpty()) return;
        File dir = c.getFilesDir();
        File[] files = dir == null ? null : dir.listFiles();
        if (files != null) for (File f : files) if (belongsToScope(f.getName(), scope)) f.delete();
    }

    static String signature(Iptv db) {
        return "6/" + db.generation() + "/" + Access.version(db.context) + "/" + Tmdb.revision(db.context)
                + "/" + Style.country() + "/" + Lang.tmdb();
    }

    static synchronized ShelfSnapshot read(Iptv db, String shelf, String signature) {
        return read(db, shelf, signature, false);
    }

    /**
     * The stored shelf whatever signature it was saved under (.19, #24): stored data
     * is served as-is until Refresh data, so a shelf whose signature moved (a TMDB
     * setting, a language) is still the shelf — not a reason to fetch again. Only
     * used when the signature-matched read found nothing; Refresh data clears the
     * snapshot files themselves, so this can never resurrect pre-refresh data.
     */
    static synchronized ShelfSnapshot readAny(Iptv db, String shelf) {
        return read(db, shelf, null, true);
    }


    /** One stored chart row's score (#147, pure): the ten-point scale every other score reader enforces — read() below already clamped its own assignment (#142), this reader assigned raw. */
    static double chartRating(JSONObject row) {
        return MediaRating.valid(row.optDouble("rating", 0));
    }

    /** Read the public candidate list independently of the previous provider IDs. */
    static synchronized List<Services.Metadata> chartMetadata(Iptv db,String shelf) {
        try {
            JSONArray rows = stored(db,shelf).getJSONArray("titles");
            if (rows.length() > 128) return null;
            List<Services.Metadata> out = new ArrayList<>();
            for (int i=0; i<rows.length(); i++) {
                JSONObject r = rows.getJSONObject(i);
                String name = r.getString("title"), date = r.optString("date");
                int year = date.matches("[0-9]{4}.*") ? Integer.parseInt(date.substring(0,4)) : 0;
                Services.Metadata m = new Services.Metadata(r.getString("kind"),r.optInt("tmdb"),name,name,year);
                m.releaseMs = Services.dateMs(date);
                m.plot = r.optString("plot");
                m.rating = chartRating(r);
                m.poster = r.optString("extraPoster",r.optString("poster",null));
                m.backdrop = r.optString("extraArt",r.optString("art",null));
                m.chartSource = r.optString("source");
                out.add(m);
            }
            Services.guardRemakes(out);
            return out;
        } catch (IOException | JSONException invalid) { return null; }
    }

    private static JSONObject stored(Iptv db,String shelf) throws IOException, JSONException {
        AtomicFile file = file(db,shelf);
        if (file.getBaseFile().length() > 2 * 1024 * 1024) throw new IOException("Shelf too large");
        return new JSONObject(new String(file.readFully(),StandardCharsets.UTF_8));
    }

    private static synchronized ShelfSnapshot read(Iptv db, String shelf, String signature, boolean anySignature) {
        try {
            JSONObject saved = stored(db,shelf);
            if (!anySignature && !signature.equals(saved.optString("signature"))) return null;
            JSONArray rows = saved.getJSONArray("titles");
            if (rows.length() > 128) return null;
            ShelfSnapshot snapshot = new ShelfSnapshot(saved.getLong("at"), saved.optLong("gen", 0));
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                String kind = row.getString("kind");
                if (Access.hidden(db.context,kind)) continue;
                boolean kids = GuestMode.enabled(db.context);
                Catalog.Title t;
                if (shelf.startsWith("availability-") && row.getInt("id") == 0) {
                    // Kids mode (#39): public chart cards for titles nobody approved never show.
                    if (kids) continue;
                    t = new Catalog.Title(0, kind, row.getString("title"), "", row.optString("date"), 0);
                    t.availability = Catalog.Availability.NO_MATCH;
                    t.detailed = true;
                } else {
                    t = db.cachedTitle(kind, row.getInt("id"));
                    if (t == null || Access.hidden(db.context,Access.title(t.iptvScope,kind,t.id))
                            || Access.hidden(db.context,Access.group(t.iptvScope,kind,t.iptvGroup))) continue;
                    if (kids && !GuestMode.allows(db.context,t.iptvScope,kind,t.iptvGroup,t.id)) continue;
                    if (shelf.startsWith("availability-")) t.availability = Catalog.Availability.IN_LIBRARY;
                }
                t.chartSource = row.optString("source");
                if (row.has("extraArt")) t.extraArt = row.getString("extraArt");
                if (row.has("extraPoster")) t.extraPoster = row.getString("extraPoster");
                if (t.overview.isEmpty()) t.overview = row.optString("plot");
                if (row.has("poster")) t.posterUrl = row.getString("poster");
                if (row.has("art")) t.backdropUrl = row.getString("art");
                if (t.tmdbId == 0) t.tmdbId = row.optInt("tmdb");
                if (t.rating <= 0) t.rating = MediaRating.valid(row.optDouble("rating",0));   // #142: the direct assignment bypassed the Title constructor's guard the title page's raw "%.1f" format relies on
                snapshot.titles.add(t);
            }
            return snapshot;
        } catch (IOException | JSONException invalid) { return null; }
    }

    private static boolean publicArtwork(String url) {
        return url != null && (url.startsWith("https://image.tmdb.org/t/p/") || url.startsWith("https://images.justwatch.com/"));
    }

    /**
     * Encodes a shelf snapshot without writing it (the staging half of R13). Returns
     * null for an empty shelf or a title from another account — such a shelf must never
     * replace the stored one.
     */
    static byte[] encode(Iptv db, String shelf, String signature, long generation,
                         List<Catalog.Title> titles) {
        if (titles == null || titles.isEmpty()) return null;
        try {
            JSONArray rows = new JSONArray();
            for (Catalog.Title t : titles) {
                boolean publicCard = shelf.startsWith("availability-") && t.id == 0 && t.iptvScope == null
                        && t.availability == Catalog.Availability.NO_MATCH;
                if (!publicCard && !db.account.scope.equals(t.iptvScope)) return null;
                JSONObject row = new JSONObject().put("kind",t.type).put("id",t.id).put("tmdb",t.tmdbId)
                        .put("title",t.title).put("rating",t.rating).put("plot", t.overview.substring(0,Math.min(2400,t.overview.length())));
                if (shelf.startsWith("availability-")) row.put("source",t.chartSource).put("date",t.date);
                if (publicArtwork(t.extraArt)) row.put("extraArt",t.extraArt);
                if (publicArtwork(t.extraPoster)) row.put("extraPoster",t.extraPoster);
                if (publicArtwork(t.posterUrl)) row.put("poster",t.posterUrl);
                if (publicArtwork(t.backdropUrl)) row.put("art",t.backdropUrl);
                rows.put(row);
            }
            return new JSONObject().put("signature",signature).put("gen",generation)
                    .put("at",System.currentTimeMillis())
                    .put("titles",rows).toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException failed) {
            return null;
        }
    }

    /** Validates encoded snapshot bytes: parseable, right generation, non-empty titles. */
    static boolean validEncoded(byte[] bytes, long generation) {
        try {
            JSONObject saved = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            return saved.optLong("gen", -1) == generation
                    && saved.getJSONArray("titles").length() > 0;
        } catch (JSONException invalid) {
            return false;
        }
    }

    static synchronized boolean save(Iptv db, String shelf, String signature, List<Catalog.Title> titles) {
        String current = signature(db);
        if (titles.isEmpty() || !(signature.equals(current) || signature.startsWith(current + "/"))) return false;
        byte[] bytes = encode(db, shelf, signature, manualGeneration(db), titles);
        if (bytes == null) return false;
        AtomicFile file = file(db,shelf);
        FileOutputStream out = null;
        try {
            out = file.startWrite();
            out.write(bytes);
            file.finishWrite(out);
            return true;
        } catch (IOException failed) {
            if (out != null) file.failWrite(out);
            return false;
        }
    }

    /**
     * Staged discovery replacement (R13). Shelves are encoded/validated into staging
     * files first; {@link #commit(boolean)} swaps them in. The manual-refresh
     * generation advances only when the caller reports every component staged — a
     * partial commit leaves kept shelves at the old generation, still served as-is,
     * and the next Refresh data retries them. Nothing here deletes an old snapshot
     * before its replacement is proven.
     */
    static final class Staging {
        private final Iptv db;
        private final long generation;
        private final RefreshCore.StagedFiles files;

        Staging(Iptv db) {
            this.db = db;
            this.generation = manualGeneration(db) + 1;
            this.files = new RefreshCore.StagedFiles(db.context.getFilesDir());
        }

        long generation() { return generation; }
        int stagedCount() { return files.stagedCount(); }
        boolean isStaged(String shelf) { return files.isStaged(file(db, shelf).getBaseFile().getName()); }

        /** Encodes and stages one shelf; false when it must not replace the stored shelf. */
        boolean stage(String shelf, String signature, List<Catalog.Title> titles) {
            byte[] bytes = encode(db, shelf, signature, generation, titles);
            if (bytes == null) return false;
            try {
                files.stageValidated(file(db, shelf).getBaseFile().getName(), bytes,
                        b -> validEncoded(b, generation));
                return true;
            } catch (IOException failed) {
                return false;
            }
        }

        /**
         * Swaps staged shelves in. When {@code complete} (every component staged), the
         * manual-refresh generation advances to the staged generation. Returns false
         * when a rename failed mid-commit: already-swapped shelves are complete new
         * snapshots, the rest keep their previous contents — report it as partial.
         */
        synchronized boolean commit(boolean complete) {
            try {
                files.commit();
            } catch (IOException failed) {
                files.abort();
                return false;
            }
            if (complete) setManualGeneration(db, generation);
            return true;
        }

        void abort() { files.abort(); }
    }
}
