package com.nareshjagriya.tvtown;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.JsonReader;
import android.util.JsonToken;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** A per-account disk index. Each catalogue replaces its previous edition in one transaction. */
final class Iptv extends SQLiteOpenHelper {
    static final String MOVIE = "movie", SERIES = "tv", LIVE = "live";
    static final String[] KINDS = {MOVIE, SERIES, LIVE};
    private static final Map<String, Iptv> stores = new HashMap<>();
    private final Map<String, Object> locks = new ConcurrentHashMap<>();
    final IptvAccount account;
    final Context context;

    /** Catalog schema version (#125 pin): upgrades walk {@link #upgradeSteps}; a downgrade recreates empty ({@link #onDowngrade}, #127). */
    static final int DB_VERSION = 7;

    /** Every table this schema creates, for the downgrade rebuild (#127): the catalog tables, the FTS
     *  index, and the rebuild temporaries a crash mid-migration could leave behind. */
    static final String[] DROP_TABLES = {"titles", "groups_", "synced", "credits", "playlist_ids",
            "playlist_streams", "playlist_meta", "title_search", "playlist_ids_new", "playlist_streams_new"};

    private Iptv(Context c, IptvAccount a) {
        super(c.getApplicationContext(), "iptv-" + a.scope + ".db", null, DB_VERSION);
        context = c.getApplicationContext();
        account = a;
        setWriteAheadLoggingEnabled(true);
        // List-cache bounds scaled to the heap (#62): a 32-bit TV with under 256 MB of Java
        // heap retains a third fewer catalog titles than a roomier box. The live-all weight
        // stays above the owner's whole channel list either way, so ALL still caches.
        boolean smallHeap = Runtime.getRuntime().maxMemory() < 256L * 1024 * 1024;
        catalogCache = new ListCache(smallHeap ? 96 : 160, smallHeap ? 8_000 : 12_000);
        liveAllCache = new ListCache(smallHeap ? 2 : 4, 20_000);
    }

    static synchronized Iptv get(Context c) throws IOException {
        IptvAccount a = IptvAccount.get(c);
        if (a == null) throw new IOException("Choose an IPTV source in Settings.");
        return store(c,a);
    }

    private static synchronized Iptv store(Context c,IptvAccount a) {
        Iptv db = stores.get(a.scope);
        if (db == null || db.account != a) {
            db = new Iptv(c, a);
            stores.put(a.scope, db);
        }
        return db;
    }

    /** Closes and forgets one scope's helper (its source was removed, .30 #59). */
    static synchronized void evict(String scope) {
        Iptv db = stores.remove(scope);
        if (db != null) {
            // #125: the guide store is a separate database connection; close it too
            // before the scope's files are deleted, or its open handle outlives them.
            try { db.guide.closeStore(); } catch (Exception ignored) { }
            try { db.close(); } catch (Exception ignored) { }
        }
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE titles(kind TEXT,id INTEGER,name TEXT,category TEXT,ext TEXT,poster TEXT,art TEXT,plot TEXT,genre TEXT,year TEXT,rating REAL,added INTEGER,seq INTEGER,PRIMARY KEY(kind,id))");
        db.execSQL("CREATE INDEX by_category ON titles(kind,category,seq)");
        db.execSQL("CREATE TABLE groups_(kind TEXT,id TEXT,name TEXT,PRIMARY KEY(kind,id))");
        db.execSQL("CREATE TABLE synced(kind TEXT PRIMARY KEY, stamp INTEGER)");
        createPlaylistTables(db);
        addDiscoveryColumns(db);
        addLiteralIndex(db);
        createSearch(db);
        addGuideAndCredits(db);
    }
    /**
     * The migration steps an upgrade runs, in order (#125 pin): every schema version
     * above the old one, up to the build's version. Pure, so each older schema's
     * one-way walk to v7 is unit-testable; {@link #onUpgrade} only dispatches them.
     * There is no step back in schema shape: {@link #onDowngrade} drops every table
     * and recreates this version empty (the catalog rebuilds on the next manual
     * Refresh; favorites, locks and pins live in preferences and survive). Builds
     * older than this one still throw on a newer database — their code cannot be
     * changed from here (#125(1), #127).
     */
    static List<Integer> upgradeSteps(int oldVersion, int newVersion) {
        List<Integer> steps = new ArrayList<>();
        for (int v = Math.max(2, oldVersion + 1); v <= Math.min(newVersion, DB_VERSION); v++) steps.add(v);
        return steps;
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        for (int step : upgradeSteps(oldVersion, newVersion)) {
            switch (step) {
                case 2: createPlaylistTables(db); break;
                case 3: addDiscoveryColumns(db); break;
                case 4:
                    addLiteralIndex(db);
                    try (Cursor rows = db.rawQuery("SELECT kind,id,name,year,tmdb_id FROM titles WHERE kind IN ('movie','tv') ORDER BY rowid",null)) {
                        while (rows.moveToNext()) indexName(db,rows.getString(0),rows.getInt(1),rows.getString(2),rows.getInt(3),rows.getInt(4));
                    }
                    break;
                case 5: createSearch(db); break;
                case 6: addGuideAndCredits(db); break;
                case 7: migratePlaylistDuplicates(db); break;
                default: break;
            }
        }
    }

    /**
     * A database newer than this build (#127, #125(1)): the platform default throws
     * on every open, stranding the install until its data is cleared. Instead the
     * catalog is dropped and recreated at this version, empty — the next manual
     * Refresh rebuilds it, and everything the viewer owns (favorites, history,
     * locks, pins, progress) lives in preferences outside this database and is
     * untouched. The guide database carries no version and is unaffected.
     */
    @Override public void onDowngrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        for (String table : DROP_TABLES) db.execSQL("DROP TABLE IF EXISTS " + table);
        onCreate(db);
    }

    private static void addGuideAndCredits(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE titles ADD COLUMN guide_id TEXT NOT NULL DEFAULT ''");
        db.execSQL("ALTER TABLE titles ADD COLUMN archive_days INTEGER NOT NULL DEFAULT 0");
        db.execSQL("UPDATE titles SET guide_id=coalesce((SELECT channel FROM playlist_streams WHERE playlist_streams.id=titles.id),'') WHERE kind='live'");
        // Serve the existing live catalog immediately and collect Xtream guide IDs on the next refresh.
        db.execSQL("UPDATE synced SET stamp=1 WHERE kind='live'");
        db.execSQL("CREATE TABLE credits(kind TEXT,id INTEGER,title TEXT,person TEXT,PRIMARY KEY(kind,id,title,person))");
        db.execSQL("CREATE INDEX credits_person ON credits(person,kind)");
    }

    final GuideData guide = new GuideData();
    String guideUrl() {
        if (!account.playlist()) return account.client.xmltv();
        return account.guideUrl.isEmpty() ? field("SELECT v FROM playlist_meta WHERE k='guide'") : account.guideUrl;
    }

    private static void createSearch(SQLiteDatabase db) {
        db.execSQL("CREATE VIRTUAL TABLE title_search USING fts4(name,kind,tokenize=unicode61)");
        indexSearch(db,null);
    }

    private static void indexSearch(SQLiteDatabase db,String kind) {
        // #113: the index holds the folded cleaned name (Services.normalize), so an
        // interchangeable Arabic spelling typed at search time tokenizes to the same
        // tokens the index holds. The raw name is still what instr() matching reads.
        if (kind == null) db.execSQL("DELETE FROM title_search");
        else db.execSQL("DELETE FROM title_search WHERE docid IN (SELECT docid FROM title_search WHERE kind MATCH ?)",new Object[]{kind});
        String sql = kind == null ? "SELECT rowid,name,kind FROM titles" : "SELECT rowid,name,kind FROM titles WHERE kind=?";
        android.database.sqlite.SQLiteStatement statement =
                db.compileStatement("INSERT INTO title_search(docid,name,kind) VALUES(?,?,?)");
        try {
            Cursor c = kind == null ? db.rawQuery(sql,null) : db.rawQuery(sql,new String[]{kind});
            try {
                while (c.moveToNext()) {
                    statement.clearBindings();
                    statement.bindLong(1, c.getLong(0));
                    String name = c.getString(1);
                    statement.bindString(2, Services.normalize(name == null ? "" : name));
                    String rowKind = c.getString(2);
                    statement.bindString(3, rowKind == null ? "" : rowKind);
                    statement.executeInsert();
                }
            } finally { c.close(); }
        } finally { statement.close(); }
    }

    private static void addLiteralIndex(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE titles ADD COLUMN literal_name TEXT NOT NULL DEFAULT ''");
        db.execSQL("ALTER TABLE titles ADD COLUMN extra_poster TEXT");
        db.execSQL("ALTER TABLE titles ADD COLUMN extra_art TEXT");
        db.execSQL("CREATE INDEX by_literal ON titles(kind,literal_name)");
    }
    private static void addDiscoveryColumns(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE titles ADD COLUMN tmdb_id INTEGER NOT NULL DEFAULT 0");
        db.execSQL("ALTER TABLE titles ADD COLUMN match_name TEXT NOT NULL DEFAULT ''");
        db.execSQL("ALTER TABLE titles ADD COLUMN match_year INTEGER NOT NULL DEFAULT 0");
        db.execSQL("CREATE INDEX by_tmdb ON titles(kind,tmdb_id) WHERE tmdb_id>0");
        db.execSQL("CREATE INDEX by_name_year ON titles(kind,match_name,match_year)");
    }

    private static void indexName(SQLiteDatabase db,String kind,int id,String name,int year,int tmdbId) {
        if (LIVE.equals(kind)) return;
        Services.Name match = new Services.Name(name,year);
        db.execSQL("UPDATE titles SET tmdb_id=?,match_name=?,match_year=?,literal_name=? WHERE kind=? AND id=?",
                new Object[]{Math.max(0,tmdbId),match.key,match.year,match.literal,kind,id});
    }

    // Both steps run inside the catalog replacement transaction on the same connection.
    private static void retainArt(SQLiteDatabase db, String kind) {
        db.execSQL("CREATE TEMP TABLE IF NOT EXISTS previous_art(kind TEXT,id INTEGER,name TEXT,tmdb_id INTEGER,"
                + "poster TEXT,art TEXT,PRIMARY KEY(kind,id))");
        db.execSQL("DELETE FROM previous_art");
        String sql = "INSERT INTO previous_art SELECT kind,id,name,tmdb_id,extra_poster,extra_art FROM titles "
                + "WHERE (extra_poster IS NOT NULL OR extra_art IS NOT NULL)";
        if (kind == null) db.execSQL(sql);
        else db.execSQL(sql + " AND kind=?",new Object[]{kind});
    }

    private static void restoreArt(SQLiteDatabase db) {
        try (Cursor c = db.rawQuery("SELECT kind,id,name,tmdb_id,poster,art FROM previous_art",null)) {
            while (c.moveToNext()) {
                db.execSQL("UPDATE titles SET extra_poster=?,extra_art=?,tmdb_id=CASE WHEN tmdb_id=0 THEN ? ELSE tmdb_id END "
                        + "WHERE kind=? AND id=? AND name=? AND (tmdb_id=0 OR ?=0 OR tmdb_id=?)",
                        new Object[]{c.getString(4),c.getString(5),c.getInt(3),c.getString(0),c.getInt(1),
                                c.getString(2),c.getInt(3),c.getInt(3)});
            }
        }
        db.execSQL("DROP TABLE previous_art");
    }

    /*
     * Duplicate playlist URLs (R14). A stream URL is not an identity: the same URL can be
     * listed in several groups, as several kinds, or as episodes of several shows. Each
     * such listing is a placement with its own identity (below) and its own numeric id,
     * so titles (kind,id), episode rows and per-placement channel/guide data no longer
     * collapse onto whichever listing was indexed last.
     *
     * Identity preservation: before v7 the id was keyed by URL alone ("stream:<url>") and
     * Access restrictions, resume/history records, watchlist entries and channel pins
     * reference that numeric id. The v7 migration therefore keeps every existing
     * identity<->id pair verbatim and seeds a placement claim pointing at the legacy id
     * for each placement the old tables still represent (the visible live/movie title,
     * the surviving episode parent). Those placements keep the legacy id across the
     * upgrade and across refreshes; only placements the old schema had already erased
     * (the earlier series parent, the second live/movie group) mint fresh ids when a
     * refresh next indexes them, because no surviving record names them. If a claimed
     * placement disappears and a new placement of the same URL appears in the same
     * refresh (a channel moved group, an episode's show moved), the legacy id transfers
     * to the new placement instead of being orphaned (see transferMinted).
     *
     * playlist_ids is keyed by identity, not id, precisely so a legacy "stream:" identity
     * and its claiming "place:" identity can share one numeric id. Fresh ids are
     * allocated above every existing id, so a minted id never collides with a show,
     * stream or placement id; the only shared ids are deliberate legacy claims.
     * playlist_streams holds one row per placement; its composite primary key lets
     * cross-kind placements that share a legacy id (a URL listed as both a movie and a
     * live channel before v7, both titles visible under one id) keep separate rows.
     * Fields joined into identities come from single M3U lines, so they cannot contain
     * the newline separator.
     */
    private static final String PLAYLIST_IDS_SQL =
            "CREATE TABLE playlist_ids(identity TEXT PRIMARY KEY, id INTEGER NOT NULL)";
    private static final String PLAYLIST_STREAMS_SQL =
            "CREATE TABLE playlist_streams(id INTEGER NOT NULL, url TEXT, channel TEXT,"
            + " parent INTEGER NOT NULL DEFAULT 0, season INTEGER NOT NULL DEFAULT 0,"
            + " episode INTEGER NOT NULL DEFAULT 0, name TEXT,"
            + " kind TEXT NOT NULL DEFAULT '', grp TEXT NOT NULL DEFAULT '',"
            + " PRIMARY KEY(id,kind,grp,parent,season,episode))";

    private static void createPlaylistTables(SQLiteDatabase db) {
        db.execSQL(PLAYLIST_IDS_SQL);
        db.execSQL("CREATE INDEX playlist_ids_by_id ON playlist_ids(id)");
        db.execSQL(PLAYLIST_STREAMS_SQL);
        db.execSQL("CREATE INDEX by_show ON playlist_streams(parent,season,episode)");
        db.execSQL("CREATE INDEX by_stream_id ON playlist_streams(id)");
        db.execSQL("CREATE TABLE playlist_meta(k TEXT PRIMARY KEY,v TEXT)");
    }

    private static String nn(String s) { return s == null ? "" : s; }

    /** The pre-v7 URL identity. Kept forever: it anchors the legacy id a placement claims. */
    static String streamIdentity(String url) { return "stream:" + nn(url); }

    static String showIdentity(String group, String show) {
        return "show:" + nn(group) + "\n" + nn(show);
    }

    /**
     * One listing of a stream. Live/movie placements are told apart by kind and group
     * (a rename inside its group keeps its id, as the URL identity did); episode
     * placements by parent show and season/episode slot, so the same URL under two
     * shows, or in two slots of one show, is two episodes. An exact repeat of a listing
     * is the same placement and collapses to one row, as before.
     */
    static String placementIdentity(String kind, String group, String show, int season, int episode, String url) {
        if (SERIES.equals(kind))
            return "place:tv\n" + nn(group) + "\n" + nn(show) + "\n" + season + "\n" + episode + "\n" + nn(url);
        return "place:" + nn(kind) + "\n" + nn(group) + "\n" + nn(url);
    }

    /** The kind a placement identity belongs to, or "" when it is not a placement identity. */
    static String placementKind(String identity) {
        if (identity == null || !identity.startsWith("place:")) return "";
        int nl = identity.indexOf('\n');
        return nl < 0 ? "" : identity.substring("place:".length(), nl);
    }

    static void indexPlaylist(Context c,IptvAccount account) throws IOException {
        store(c,account).refreshPlaylist(true);
    }

    private static Integer identityId(SQLiteDatabase db, String identity) {
        try (Cursor c = db.rawQuery("SELECT id FROM playlist_ids WHERE identity=?", new String[]{identity})) {
            return c.moveToFirst() ? c.getInt(0) : null;
        }
    }

    private static int allocateId(SQLiteDatabase db, String identity) {
        int id = (int) android.database.DatabaseUtils.longForQuery(db,
                "SELECT COALESCE(MAX(id),0)+1 FROM playlist_ids", null);
        db.execSQL("INSERT INTO playlist_ids(identity,id) VALUES(?,?)", new Object[]{identity, id});
        return id;
    }

    private static int playlistId(SQLiteDatabase db,String key) {
        Integer id = identityId(db, key);
        return id != null ? id : allocateId(db, key);
    }

    /** A placement minted during a refresh whose URL already had a legacy id claimed elsewhere. */
    static final class Minted {
        final String identity, url, kind;
        final int id, legacyId;
        Minted(String identity, String url, String kind, int id, int legacyId) {
            this.identity = identity; this.url = url; this.kind = kind;
            this.id = id; this.legacyId = legacyId;
        }
    }

    /** The first minted placement per URL, in playlist order: the one a legacy id may transfer to. */
    static List<Minted> firstMintedPerUrl(List<Minted> minted) {
        List<Minted> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Minted m : minted) if (seen.add(m.url)) out.add(m);
        return out;
    }

    /**
     * Whether a minted placement may take over its URL's legacy id: only when no
     * same-kind placement claiming that id is still present in the refreshed catalog.
     * Cross-kind claimers do not block the transfer — kinds are separate id namespaces
     * everywhere the id is referenced, and the composite streams key keeps their rows
     * apart. A same-kind claimer still present means the legacy id is still in use by
     * the listing it always named, so the new listing keeps its minted id.
     */
    static boolean transferAllowed(String candidateKind, List<String> claimerIdentities,
                                   Set<String> presentClaimers) {
        for (String claimer : claimerIdentities)
            if (candidateKind.equals(placementKind(claimer)) && presentClaimers.contains(claimer))
                return false;
        return true;
    }

    private static int placementId(SQLiteDatabase db, String identity, String url, String kind,
                                   List<Minted> minted) {
        Integer existing = identityId(db, identity);
        if (existing != null) return existing;
        Integer legacy = identityId(db, streamIdentity(url));
        if (legacy != null) {
            long claims = android.database.DatabaseUtils.longForQuery(db,
                    "SELECT COUNT(*) FROM playlist_ids WHERE id=? AND substr(identity,1,6)='place:'",
                    new String[]{String.valueOf(legacy)});
            if (claims == 0) {
                // No placement has claimed the legacy id yet (first index after the
                // migration could not seed one, or the URL returned after an absence):
                // this placement is the listing the legacy id names.
                db.execSQL("INSERT INTO playlist_ids(identity,id) VALUES(?,?)",
                        new Object[]{identity, legacy});
                return legacy;
            }
        }
        int id = allocateId(db, identity);
        if (legacy != null) minted.add(new Minted(identity, url, kind, id, legacy));
        else {
            // Anchor the URL's legacy identity at this first placement, so a later
            // duplicate listing or a group/show move has a claimed id to respect or
            // transfer (fresh v7 installs would otherwise never create one).
            db.execSQL("INSERT OR IGNORE INTO playlist_ids(identity,id) VALUES(?,?)",
                    new Object[]{streamIdentity(url), id});
        }
        return id;
    }

    /** Whether the placement a claimer identity names is in the just-refreshed catalog. */
    private static boolean placementPresent(SQLiteDatabase db, String identity, int id) {
        String[] parts = identity.split("\n", -1);
        String kind = placementKind(identity);
        try {
            if (SERIES.equals(kind)) {
                if (parts.length < 6) return false;
                return android.database.DatabaseUtils.longForQuery(db,
                        "SELECT COUNT(*) FROM playlist_streams s JOIN titles t"
                        + " ON t.kind='tv' AND t.id=s.parent"
                        + " WHERE s.id=? AND t.category=? AND t.name=? AND s.season=? AND s.episode=? AND s.url=?",
                        new String[]{String.valueOf(id), parts[1], parts[2], parts[3], parts[4],
                                joinFrom(parts, 5)}) > 0;
            }
            if (parts.length < 3) return false;
            return android.database.DatabaseUtils.longForQuery(db,
                    "SELECT COUNT(*) FROM titles WHERE kind=? AND id=? AND category=?",
                    new String[]{kind, String.valueOf(id), parts[1]}) > 0;
        } catch (RuntimeException damaged) {
            return true;   // unreadable claimer: keep the legacy id where it is
        }
    }

    private static String joinFrom(String[] parts, int from) {
        StringBuilder out = new StringBuilder();
        for (int i = from; i < parts.length; i++) {
            if (i > from) out.append('\n');
            out.append(parts[i]);
        }
        return out.toString();
    }

    /**
     * Hand a legacy id to a new placement of the same URL when the placement that
     * claimed it is gone from this refresh (the listing moved group/show). Runs inside
     * the refresh transaction, before art restore and search indexing, so the titles
     * and stream rows just written are re-keyed in place and nothing outside the
     * transaction ever sees the minted id. A failure for one candidate leaves that
     * placement on its minted id — the catalog stays correct, only the identity
     * continuity is lost — and never fails the refresh.
     */
    private static void transferMinted(SQLiteDatabase db, List<Minted> minted) {
        for (Minted candidate : firstMintedPerUrl(minted)) {
            List<String> claimers = new ArrayList<>();
            try (Cursor c = db.rawQuery(
                    "SELECT identity FROM playlist_ids WHERE id=? AND substr(identity,1,6)='place:' AND identity<>?",
                    new String[]{String.valueOf(candidate.legacyId), candidate.identity})) {
                while (c.moveToNext()) claimers.add(c.getString(0));
            }
            Set<String> present = new HashSet<>();
            for (String claimer : claimers)
                if (candidate.kind.equals(placementKind(claimer))
                        && placementPresent(db, claimer, candidate.legacyId))
                    present.add(claimer);
            if (!transferAllowed(candidate.kind, claimers, present)) continue;
            db.execSQL("SAVEPOINT playlist_transfer");
            try {
                // The same-kind claimers are gone from the catalog; drop their claims so
                // a later return of that listing mints its own id instead of sharing
                // this one (two same-kind titles cannot share an id). Cross-kind
                // claims stay: their namespaces are separate.
                for (String claimer : claimers)
                    if (candidate.kind.equals(placementKind(claimer)))
                        db.execSQL("DELETE FROM playlist_ids WHERE identity=?", new Object[]{claimer});
                db.execSQL("UPDATE playlist_streams SET id=? WHERE id=?",
                        new Object[]{candidate.legacyId, candidate.id});
                db.execSQL("UPDATE titles SET id=? WHERE id=?",
                        new Object[]{candidate.legacyId, candidate.id});
                db.execSQL("UPDATE playlist_ids SET id=? WHERE identity=?",
                        new Object[]{candidate.legacyId, candidate.identity});
                // Keep the minted number retired so the allocator never reissues it.
                db.execSQL("INSERT OR IGNORE INTO playlist_ids(identity,id) VALUES(?,?)",
                        new Object[]{"retired:" + candidate.id, candidate.id});
                db.execSQL("RELEASE playlist_transfer");
            } catch (RuntimeException failure) {
                try {
                    db.execSQL("ROLLBACK TO playlist_transfer");
                    db.execSQL("RELEASE playlist_transfer");
                } catch (RuntimeException ignored) { }
            }
        }
    }

    private static boolean tableExists(SQLiteDatabase db, String name) {
        return android.database.DatabaseUtils.longForQuery(db,
                "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name=?",
                new String[]{name}) > 0;
    }

    /**
     * v6 -> v7 (R14): rebuild playlist_ids keyed by identity and playlist_streams with
     * a composite placement key, preserving every existing numeric id. Placement claims
     * are seeded for the listings the old tables still represent, so the first refresh
     * after the upgrade reuses the legacy id for exactly those listings (Access
     * restrictions and resume records keyed by that id keep applying) and mints fresh
     * ids only for duplicate listings the old schema had already collapsed away.
     * Listings already erased before the upgrade cannot be seeded — nothing on disk
     * names them — and reappear under fresh ids at the next manual refresh.
     * Runs inside SQLiteOpenHelper's upgrade transaction: a failure rolls the whole
     * upgrade back and the old database is untouched.
     */
    /**
     * Which playlist tables a damaged pre-v7 state is missing and {@link
     * #migratePlaylistDuplicates} must create fresh (#125 pin). A missing ids table
     * beside surviving streams must not end the migration there: the seeding below
     * rebuilds the claims into the fresh ids table and the streams table itself.
     */
    static List<String> playlistTablesToCreate(boolean idsExists, boolean streamsExists) {
        List<String> out = new ArrayList<>();
        if (!idsExists) {
            out.add("playlist_ids");
            if (!streamsExists) out.add("playlist_streams");
        }
        return out;
    }

    private static void migratePlaylistDuplicates(SQLiteDatabase db) {
        boolean streamsExisted = tableExists(db, "playlist_streams");
        if (!tableExists(db, "playlist_ids")) {
            for (String table : playlistTablesToCreate(false, streamsExisted)) {
                if ("playlist_ids".equals(table)) {
                    db.execSQL(PLAYLIST_IDS_SQL);
                    db.execSQL("CREATE INDEX playlist_ids_by_id ON playlist_ids(id)");
                }
            }
            if (!streamsExisted) {
                db.execSQL(PLAYLIST_STREAMS_SQL);
                db.execSQL("CREATE INDEX by_show ON playlist_streams(parent,season,episode)");
                db.execSQL("CREATE INDEX by_stream_id ON playlist_streams(id)");
                db.execSQL("CREATE TABLE IF NOT EXISTS playlist_meta(k TEXT PRIMARY KEY,v TEXT)");
                return;
            }
            // Streams survived without its ids table: fall through to the seeding
            // and streams rebuild below, which need no old ids table.
        } else {
            boolean identityIsKey = false;
            try (Cursor c = db.rawQuery("PRAGMA table_info(playlist_ids)", null)) {
                while (c.moveToNext())
                    if ("identity".equals(c.getString(1))) identityIsKey = c.getInt(5) > 0;
            }
            if (identityIsKey) return;   // created fresh at v7 (the oldVersion<2 path)
            db.execSQL("CREATE TABLE playlist_ids_new(identity TEXT PRIMARY KEY, id INTEGER NOT NULL)");
            db.execSQL("INSERT INTO playlist_ids_new(identity,id) SELECT identity,id FROM playlist_ids");
            db.execSQL("DROP TABLE playlist_ids");
            db.execSQL("ALTER TABLE playlist_ids_new RENAME TO playlist_ids");
            db.execSQL("CREATE INDEX playlist_ids_by_id ON playlist_ids(id)");
            if (!streamsExisted) {
                db.execSQL(PLAYLIST_STREAMS_SQL);
                db.execSQL("CREATE INDEX by_show ON playlist_streams(parent,season,episode)");
                db.execSQL("CREATE INDEX by_stream_id ON playlist_streams(id)");
                return;
            }
        }
        // Seed placement claims for the surviving episode parent and for every
        // live/movie title that shares a stream id (both kinds may be visible under
        // one legacy id; both keep it). The identity text built here must match
        // placementIdentity() exactly.
        db.execSQL("INSERT OR IGNORE INTO playlist_ids(identity,id)"
                + " SELECT 'place:tv'||char(10)||coalesce(t.category,'')||char(10)||coalesce(t.name,'')"
                + "||char(10)||coalesce(s.season,0)||char(10)||coalesce(s.episode,0)"
                + "||char(10)||coalesce(s.url,''), s.id"
                + " FROM playlist_streams s JOIN titles t ON t.kind='tv' AND t.id=s.parent"
                + " WHERE s.parent<>0");
        db.execSQL("INSERT OR IGNORE INTO playlist_ids(identity,id)"
                + " SELECT 'place:'||t.kind||char(10)||coalesce(t.category,'')"
                + "||char(10)||coalesce(s.url,''), s.id"
                + " FROM playlist_streams s JOIN titles t ON t.id=s.id AND t.kind IN ('live','movie')");
        db.execSQL("CREATE TABLE playlist_streams_new(id INTEGER NOT NULL, url TEXT, channel TEXT,"
                + " parent INTEGER NOT NULL DEFAULT 0, season INTEGER NOT NULL DEFAULT 0,"
                + " episode INTEGER NOT NULL DEFAULT 0, name TEXT,"
                + " kind TEXT NOT NULL DEFAULT '', grp TEXT NOT NULL DEFAULT '',"
                + " PRIMARY KEY(id,kind,grp,parent,season,episode))");
        db.execSQL("INSERT OR IGNORE INTO playlist_streams_new"
                + " SELECT s.id,s.url,s.channel,s.parent,coalesce(s.season,0),coalesce(s.episode,0),s.name,"
                + "'tv',coalesce(t.category,'')"
                + " FROM playlist_streams s LEFT JOIN titles t ON t.kind='tv' AND t.id=s.parent"
                + " WHERE s.parent<>0");
        db.execSQL("INSERT OR IGNORE INTO playlist_streams_new"
                + " SELECT s.id,s.url,s.channel,0,0,0,t.name,t.kind,coalesce(t.category,'')"
                + " FROM playlist_streams s JOIN titles t ON t.id=s.id AND t.kind IN ('live','movie')");
        db.execSQL("INSERT OR IGNORE INTO playlist_streams_new"
                + " SELECT s.id,s.url,s.channel,0,coalesce(s.season,0),coalesce(s.episode,0),s.name,'',''"
                + " FROM playlist_streams s WHERE s.parent=0 AND NOT EXISTS"
                + " (SELECT 1 FROM titles t WHERE t.id=s.id AND t.kind IN ('live','movie'))");
        db.execSQL("DROP TABLE playlist_streams");
        db.execSQL("ALTER TABLE playlist_streams_new RENAME TO playlist_streams");
        db.execSQL("CREATE INDEX by_show ON playlist_streams(parent,season,episode)");
        db.execSQL("CREATE INDEX by_stream_id ON playlist_streams(id)");
    }

    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    private synchronized void refreshPlaylist(boolean force) throws IOException {
        SQLiteDatabase db = getWritableDatabase();
        long previous = stamp(db,"playlist");
        if (!force && previous <= System.currentTimeMillis() && System.currentTimeMillis()-previous < CATALOG_FRESH_MS) return;
        db.beginTransactionNonExclusive();
        try {
            retainArt(db,null);
            db.delete("playlist_streams",null,null);
            db.delete("titles",null,null);
            db.delete("groups_",null,null);
            int[] sequence = {0};
            List<Minted> minted = new ArrayList<>();
            String guide = IptvAccount.readFeed(context,account.playlistUrl,(in,base) -> PlaylistFeed.parse(in,base,entry -> {
                boolean series = SERIES.equals(entry.kind);
                int parent = series ? playlistId(db,showIdentity(entry.group,entry.show)) : 0;
                // One placement per listing (R14): a repeated URL in another group,
                // kind or show gets its own id and stream row instead of replacing
                // the earlier listing's row and erasing it from its parent/group.
                int id = placementId(db,
                        placementIdentity(entry.kind,entry.group,entry.show,entry.season,entry.episode,entry.url),
                        entry.url,entry.kind,minted);
                db.execSQL("INSERT OR REPLACE INTO playlist_streams(id,url,channel,parent,season,episode,name,kind,grp)"
                        + " VALUES(?,?,?,?,?,?,?,?,?)",new Object[]{
                    id,entry.url,entry.channel,parent,entry.season,entry.episode,entry.name,entry.kind,entry.group});
                db.execSQL("INSERT OR IGNORE INTO groups_ VALUES(?,?,?)",new Object[]{entry.kind,entry.group,entry.group});
                db.execSQL("INSERT OR IGNORE INTO titles(kind,id,name,category,ext,poster,art,plot,genre,year,rating,added,seq) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",new Object[]{
                    entry.kind,series?parent:id,series?entry.show:entry.name,entry.group,"",entry.logo,"","","","",0,0,sequence[0]++});
                if (LIVE.equals(entry.kind)) db.execSQL("UPDATE titles SET guide_id=? WHERE kind='live' AND id=?",new Object[]{entry.channel,id});
                indexName(db,entry.kind,series ? parent : id,series ? entry.show : entry.name,0,0);
            }));
            transferMinted(db,minted);
            pruneCredits(db,null);
            restoreArt(db);
            indexSearch(db,null);
            db.execSQL("INSERT OR REPLACE INTO playlist_meta VALUES('guide',?)",new Object[]{guide});
            db.execSQL("INSERT OR REPLACE INTO synced VALUES('playlist',?)",new Object[]{System.currentTimeMillis()});
            db.setTransactionSuccessful();
        } catch (IOException failure) {
            throw failure;
        } catch (StackOverflowError | OutOfMemoryError burst) {
            // #129: a hostile feed burst reads as unreadable data (the finally
            // rolls the transaction back, keeping the previous catalog whole).
            throw new IOException("Could not read the IPTV feed. The provider sent unreadable data.", burst);
        } catch (android.database.sqlite.SQLiteException storage) {
            // #119: a full disk surfaces from SQLite as a RuntimeException, not the
            // IOException every caller expects — translate it (the finally below
            // rolls the transaction back, keeping the previous catalog whole) so
            // per-kind kept-previous handling still runs instead of escaping.
            throw new IOException(storage.getMessage(), storage);
        } finally { db.endTransaction(); }
        changes.incrementAndGet();
        AvailabilityList.check(context);
    }

    String streamUrl(int id) {
        // Every row under one id carries the same URL (shared ids are legacy claims
        // on one URL), so any placement row answers for the id.
        return field("SELECT url FROM playlist_streams WHERE id=? LIMIT 1",String.valueOf(id));
    }
    private String field(String query,String... args) {
        try (Cursor c = getReadableDatabase().rawQuery(query,args)) {
            return c.moveToFirst() ? c.getString(0) : "";
        }
    }

    void playlistEpisodes(IptvProgress show,SortedMap<Integer,List<IptvProgress>> seasons) throws IOException {
        ensure(SERIES);
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id,season,name,episode FROM playlist_streams WHERE parent=? ORDER BY season,episode,id",new String[]{String.valueOf(show.id)})) {
            while (c.moveToNext()) {
                IptvProgress ep = new IptvProgress(show.scope,"series",c.getInt(0),show.id,c.getString(2),"",show.art);
                ep.category = show.category;
                ep.backdrop = show.backdrop;
                // #104/#105: the parent series' name and known artwork ride along on every episode.
                ep.seriesName = show.seriesName != null && !show.seriesName.isEmpty() ? show.seriesName : show.name;
                ep.saverArt.addAll(show.saverArt);
                ep.saverLogo = show.saverLogo == null ? "" : show.saverLogo;
                ep.episodeNumber = c.getInt(3);
                ep.season = c.getInt(1);
                seasons.computeIfAbsent(c.getInt(1), k -> new ArrayList<>()).add(ep);
            }
        }
    }


    static String label(String k) { return MOVIE.equals(k) ? "Movies" : SERIES.equals(k) ? "Series" : "Live TV"; }
    static String clean(JSONObject o, String k) {
        return o == null || o.isNull(k) ? "" : o.optString(k, "").trim();
    }

    static JSONObject object(XtreamWire w, String action, String... params) throws IOException {
        try {
            return w.request(action, in -> {
                BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                StringBuilder s = new StringBuilder();
                char[] buf = new char[8192];
                int n;
                while ((n = r.read(buf)) != -1) {
                    if (s.length() + n > 8_000_000) throw new IOException();
                    s.append(buf, 0, n);
                }
                // #129: org.json parses recursively — a provider nesting brackets
                // without end overflows the stack (an Error, not an IOException).
                // The depth scan refuses it as unreadable data before any parse.
                String text = s.toString();
                if (!Backup.jsonDepthOk(text)) throw new IOException("Could not read this IPTV server response.");
                return new JSONObject(text);
            }, params);
        } catch (StackOverflowError | OutOfMemoryError burst) {
            throw new IOException("Could not read this IPTV server response.", burst);
        }
    }

    interface Row { void accept(JSONObject o) throws Exception; }

    /**
     * Whole-body ceiling for one catalog response (#129): a real ~60k-title
     * catalog is tens of MB; past this the bytes are junk or hostile, and the
     * deadline alone (which bounds time, not volume) left a trickling or
     * bloated panel free to feed the parser — and the transaction behind it —
     * without limit inside its window. Package-private for tests.
     */
    static final long MAX_CATALOG_BYTES = 64_000_000L;

    /** Counts bytes read; throws once the catalog ceiling is spent. Wraps {@code in} as-is otherwise. */
    private static java.io.InputStream counted(java.io.InputStream in) {
        return new java.io.FilterInputStream(in) {
            private long seen;
            private void count(long n) throws IOException {
                seen += n;
                if (seen > MAX_CATALOG_BYTES) throw new IOException();
            }
            @Override public int read() throws IOException { int b = super.read(); if (b >= 0) count(1); return b; }
            @Override public int read(byte[] b) throws IOException { int n = super.read(b); if (n > 0) count(n); return n; }
            @Override public int read(byte[] b, int off, int len) throws IOException { int n = super.read(b, off, len); if (n > 0) count(n); return n; }
        };
    }

    private void rows(String action, Row row) throws IOException {
        try {
        account.client.request(action, in -> {
            try (JsonReader r = new JsonReader(new BufferedReader(new InputStreamReader(counted(in), StandardCharsets.UTF_8)))) {
                r.beginArray();
                while (r.hasNext()) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException();
                    if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue; }
                    JSONObject o = new JSONObject();
                    r.beginObject();
                    while (r.hasNext()) {
                        String k = r.nextName();
                        JsonToken token = r.peek();
                        if (token == JsonToken.STRING || token == JsonToken.NUMBER) o.put(k, r.nextString());
                        else if (token==JsonToken.BOOLEAN) o.put(k,r.nextBoolean()?"1":"0");
                        else if (k.equals("backdrop_path") && token == JsonToken.BEGIN_ARRAY) {
                            r.beginArray();
                            while (r.hasNext()) {
                                if (r.peek() != JsonToken.STRING || o.has(k)) { r.skipValue(); continue; }
                                String image = r.nextString();
                                if (!Artwork.url(image,account.client.server,true).isEmpty()) o.put(k,image);
                            }
                            r.endArray();
                        } else r.skipValue();
                    }
                    r.endObject();
                    row.accept(o);
                }
                r.endArray();
                if (r.peek() != JsonToken.END_DOCUMENT) throw new IOException();
            }
            return null;
        });
        } catch (StackOverflowError | OutOfMemoryError burst) {
            // #129: a junk field (one enormous string) or a burst of rows must
            // read as unreadable data the caller reports per kind — never as an
            // Error escaping the refresh thread and killing the process.
            throw new IOException("Could not read this IPTV server response.", burst);
        }
    }

    private long stamp(SQLiteDatabase db, String kind) {
        try (Cursor c = db.rawQuery("SELECT stamp FROM synced WHERE kind=?", new String[]{kind})) {
            return c.moveToFirst() ? c.getLong(0) : 0;
        }
    }

    static final long FRESH_MS = 3 * 3600_000L;
    /**
     * Once the freshness window inside a sync, back when opens refreshed (.18, #23).
     * Since #24 no open refreshes at all, so this survives only as the guard inside
     * sync()/refreshPlaylist() that an initial load of an empty store (stamp 0)
     * always passes. FRESH_MS above keeps its older job — how long derived views
     * (shelf snapshots, the Home shelves) trust themselves.
     */
    static final long CATALOG_FRESH_MS = 24 * 3600_000L;
    static final java.util.concurrent.atomic.AtomicLong changes = new java.util.concurrent.atomic.AtomicLong();

    boolean indexed(String kind) {
        return stamp(getReadableDatabase(),account.playlist() ? "playlist" : kind) > 0;
    }

    long generation() {
        return android.database.DatabaseUtils.longForQuery(getReadableDatabase(),
                "SELECT COALESCE(SUM(stamp),0) FROM synced", null);
    }

    /**
     * The manual-only rule (.19, #24): with anything stored — a completed sync's
     * stamp, or rows a stamp-less upgrade left behind — the stored catalog is served
     * as-is, however old, and NO open ever refreshes it, in front of the paint or
     * behind it. The only sync an open may run is the initial load of a completely
     * empty store (fresh install, a kind never loaded), which is not a refresh.
     * Everything else waits for his tap on Refresh data ({@link #forceRefreshAll}).
     */
    private void ensure(String kind) throws IOException {
        String key = account.playlist() ? "playlist" : kind;
        if (stamp(getReadableDatabase(), key) > 0 || hasTitles(kind)) return;
        sync(kind);
    }

    /** Whether the local store already holds rows an open could render for this kind. */
    private boolean hasTitles(String kind) {
        String sql = account.playlist()
                ? "SELECT COUNT(*) FROM titles"
                : "SELECT COUNT(*) FROM titles WHERE kind=?";
        return android.database.DatabaseUtils.longForQuery(getReadableDatabase(), sql,
                account.playlist() ? null : new String[]{kind}) > 0;
    }

    /** The manual Refresh in the Options menus (#23, made the ONLY refresh in #24): every kind, now, freshness aside. */
    void forceRefreshAll() throws IOException {
        RefreshCore.Report report = new RefreshCore.Report();
        forceRefreshAll(report);
        for (RefreshCore.Outcome o : report.all())
            if (o.status == RefreshCore.Status.FAILED || o.status == RefreshCore.Status.KEPT_PREVIOUS)
                throw new IOException(o.line());
    }

    /**
     * R13: the manual Refresh with a per-kind outcome. Every kind is attempted;
     * a kind that fails keeps its previous complete catalog (sync is
     * transactional) and is reported KEPT_PREVIOUS, or FAILED when there was
     * nothing stored to keep. Hidden kinds are SKIPPED, never silently absent.
     */
    void forceRefreshAll(RefreshCore.Report report) {
        if (account.playlist()) {
            try {
                refreshPlaylist(true);
                for (String kind : KINDS) recordKind(report, kind, RefreshCore.Status.UPDATED, "");
            } catch (IOException e) {
                // #119/#121: the report names what went wrong (full disk, timeout,
                // provider refused, unreadable data), so "kept previous" is never
                // a bare failure the viewer cannot act on.
                String detail = Secrets.isStorageFailure(e) ? "TV low on space" : Secrets.detail(e);
                for (String kind : KINDS) recordKind(report, kind,
                        hasTitles(kind) ? RefreshCore.Status.KEPT_PREVIOUS : RefreshCore.Status.FAILED, detail);
            }
            return;
        }
        for (String kind : KINDS) {
            if (Access.hidden(context, kind)) {
                recordKind(report, kind, RefreshCore.Status.SKIPPED, "hidden");
                continue;
            }
            try {
                sync(kind, true);
                recordKind(report, kind, RefreshCore.Status.UPDATED, "");
            } catch (IOException e) {
                recordKind(report, kind,
                        hasTitles(kind) ? RefreshCore.Status.KEPT_PREVIOUS : RefreshCore.Status.FAILED,
                        Secrets.isStorageFailure(e) ? "TV low on space" : Secrets.detail(e));   // #119/#121
            }
        }
    }

    private static void recordKind(RefreshCore.Report report, String kind,
                                   RefreshCore.Status status, String detail) {
        RefreshCore.Component component = LIVE.equals(kind) ? RefreshCore.Component.LIVE
                : MOVIE.equals(kind) ? RefreshCore.Component.MOVIES : RefreshCore.Component.SERIES;
        report.record(component, status, detail);
    }

    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    private void sync(String kind) throws IOException { sync(kind, false); }

    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    private void sync(String kind, boolean force) throws IOException {
        if (!Arrays.asList(KINDS).contains(kind)) throw new IOException("Unknown IPTV category.");
        if (account.playlist()) { refreshPlaylist(force); return; }
        synchronized (locks.computeIfAbsent(kind, k -> new Object())) {
            SQLiteDatabase db = getWritableDatabase();
            long previous = stamp(db, kind);
            if (!force && previous <= System.currentTimeMillis() && System.currentTimeMillis() - previous < CATALOG_FRESH_MS) return;
            String stem = MOVIE.equals(kind) ? "vod" : SERIES.equals(kind) ? "series" : "live";
            Map<String,String> groups = new LinkedHashMap<>();
            try {
                rows("get_" + stem + "_categories", o -> groups.put(clean(o, "category_id"), clean(o, "category_name")));
            } catch (IOException ignored) { /* Titles remain browsable when a provider omits its group list. */ }
            db.beginTransactionNonExclusive();
            try {
                retainArt(db,kind);
                db.delete("titles", "kind=?", new String[]{kind});
                int[] seq = {0};
                rows(SERIES.equals(kind) ? "get_series" : "get_" + stem + "_streams", o -> {
                    int id = o.optInt(SERIES.equals(kind) ? "series_id" : "stream_id");
                    String name = clean(o, "name");
                    if (id <= 0 || name.isEmpty()) return;
                    String poster = artwork(Artwork.first(o,account.client.server,false,"cover","stream_icon","movie_image","cover_big","poster_path"));
                    String art = artwork(Artwork.first(o,account.client.server,true,"backdrop_path","backdrop","background"));
                    String year = clean(o, "year");
                    if (year.isEmpty()) year = clean(o, "releaseDate");
                    if (year.isEmpty()) year = clean(o, "release_date");
                    if (!year.matches("[0-9]{4}.*")) year = "";
                    else year = year.substring(0, 4);
                    db.execSQL("INSERT OR REPLACE INTO titles(kind,id,name,category,ext,poster,art,plot,genre,year,rating,added,seq) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)", new Object[]{
                        kind,id,name,clean(o,"category_id"),clean(o,"container_extension"),poster,art,
                        clean(o,"plot"),clean(o,"genre"),year,MediaRating.provider(o),
                        o.optLong("added",o.optLong("last_modified",0)),seq[0]++});
                    if (LIVE.equals(kind)) db.execSQL("UPDATE titles SET guide_id=?,archive_days=? WHERE kind=? AND id=?",
                            new Object[]{clean(o,"epg_channel_id"),(o.optInt("tv_archive",o.has("tv_archive_duration")?1:0)==1 || "true".equalsIgnoreCase(clean(o,"tv_archive"))) ? Math.max(0,o.optInt("tv_archive_duration")) : 0,kind,id});
                    else indexCredits(db,kind,id,name,clean(o,"cast") + "," + clean(o,"director"));
                    indexName(db,kind,id,name,year.isEmpty() ? 0 : Integer.parseInt(year),Services.publicId(kind,clean(o,"tmdb_id"),clean(o,"tmdb"),clean(o,"tmdb_url")));
                });
                pruneCredits(db,kind);
                restoreArt(db);
                indexSearch(db,kind);
                if (!groups.isEmpty()) {
                    db.delete("groups_", "kind=?", new String[]{kind});
                    for (Map.Entry<String,String> e : groups.entrySet())
                        db.execSQL("INSERT OR REPLACE INTO groups_ VALUES(?,?,?)", new Object[]{kind,e.getKey(),e.getValue()});
                }
                db.execSQL("INSERT OR REPLACE INTO synced VALUES(?,?)", new Object[]{kind,System.currentTimeMillis()});
                db.setTransactionSuccessful();
            } catch (IOException e) {
                throw e;
            } catch (StackOverflowError | OutOfMemoryError burst) {
                throw new IOException("Could not read this IPTV server response.", burst);   // #129
            } catch (android.database.sqlite.SQLiteException storage) {
                // #119: as in refreshPlaylist — a full disk must arrive as the
                // IOException callers handle (kept-previous per kind), never as
                // an escaping RuntimeException that aborts the whole refresh.
                throw new IOException(storage.getMessage(), storage);
            } finally { db.endTransaction(); }
        changes.incrementAndGet();
        AvailabilityList.check(context);
        }
    }

    private static final java.util.Set<String> artHosts = ConcurrentHashMap.newKeySet();
    private static String host(String s) {
        try {
            java.net.URI uri = java.net.URI.create(s);
            return uri.getUserInfo()==null ? uri.getHost() : null;
        } catch (IllegalArgumentException ignored) { return null; }
    }
    static boolean providerArt(String s) {
        if (s == null || !(s.startsWith("https://") || s.startsWith("http://"))) return false;
        String host = host(s);
        return host != null && artHosts.contains(host);
    }
    static String artwork(String s) {
        if (s.startsWith("https://") || s.startsWith("http://")) {
            String host = host(s);
            if (host != null) { artHosts.add(host); return s; }
        }
        return "";
    }
    private Catalog.Title title(Cursor c) {
        String kind = c.getString(0);
        String server = account.playlist() ? null : account.client.server;
        String poster = artwork(Artwork.url(c.getString(5),server,false));
        String art = artwork(Artwork.url(c.getString(6),server,true));
        Catalog.Title t = new Catalog.Title(c.getInt(1),kind,c.getString(2),c.getString(7),c.getString(9),c.getDouble(10));
        t.iptvScope = account.scope;
        t.guideId = c.getString(c.getColumnIndexOrThrow("guide_id"));
        t.archiveDays = c.getInt(c.getColumnIndexOrThrow("archive_days"));
        String ext = c.getString(4);
        t.extension = ext == null ? "" : ext;              // #113: NULL cells read as empty (meta()/key() dereference these)
        String grp = c.getString(3);
        t.iptvGroup = grp == null ? "" : grp;
        t.tmdbId = c.getInt(c.getColumnIndexOrThrow("tmdb_id"));
        String groupName = c.getString(c.getColumnIndexOrThrow("group_name"));
        t.iptvGroupName = groupName != null ? groupName : "Group " + t.iptvGroup;
        t.posterUrl = poster.isEmpty() ? null : poster;
        t.extraPoster = c.getString(c.getColumnIndexOrThrow("extra_poster"));
        t.extraArt = c.getString(c.getColumnIndexOrThrow("extra_art"));
        if (t.extraPoster != null) artwork(t.extraPoster);
        if (t.extraArt != null) artwork(t.extraArt);
        t.backdropUrl = art.isEmpty() ? t.posterUrl : art;
        String genreText = c.getString(8);
        t.genres = genreText == null ? "" : genreText;     // #113: meta() calls genres.isEmpty() bare
        t.addedAt = c.getLong(11);
        t.logoDone = t.logoAsked = true;
        return t;
    }

    static String order(String sort) {
        switch (sort) {
            case "popular": return "rating DESC,added DESC,seq";
            case "new": return "added DESC,seq";
            case "random": return "random()";
            default: return "seq";
        }
    }

    private static final String SELECT = "SELECT t.*, (SELECT g.name FROM groups_ g WHERE g.kind=t.kind AND g.id=t.category) AS group_name FROM titles t";
    String visible(String kind) {
        StringBuilder sql = new StringBuilder();
        String gp = "hide/" + Access.group(account.scope,kind,"");
        String np = "hide/" + Access.groupName(account.scope,kind,"");
        String tp = "hide/title/" + account.scope + "/" + kind + "/";
        for (Map.Entry<String,?> e : Access.prefs(context).getAll().entrySet()) {
            if (!Boolean.TRUE.equals(e.getValue())) continue;
            String k = e.getKey();
            if (k.startsWith(gp)) sql.append(" AND t.category<>").append(android.database.DatabaseUtils.sqlEscapeString(k.substring(gp.length())));
            // By-name category hide (.30, #56): the cleaned name in the key is resolved against
            // the stored group names in Java (#128, #113(c)) — SQL lower(trim(name)) kept a
            // provider name's irregular inner spacing, so its titles stayed listed while the
            // playback gate refused them. Unresolvable falls back to that SQL clause.
            if (k.startsWith(np)) {
                String cleaned = k.substring(np.length());
                java.util.List<String> ids = groupIdsNamed(kind, cleaned);
                if (ids == null) sql.append(" AND t.category NOT IN (SELECT id FROM groups_ WHERE kind='").append(kind)
                        .append("' AND lower(trim(name))=").append(android.database.DatabaseUtils.sqlEscapeString(cleaned)).append(")");
                else if (!ids.isEmpty()) {
                    sql.append(" AND t.category NOT IN (");
                    for (int gi = 0; gi < ids.size(); gi++) {
                        if (gi > 0) sql.append(',');
                        sql.append(android.database.DatabaseUtils.sqlEscapeString(ids.get(gi)));
                    }
                    sql.append(')');
                }
            }
            if (k.startsWith(tp)) sql.append(" AND t.id<>").append(android.database.DatabaseUtils.sqlEscapeString(k.substring(tp.length())));
        }
        // Kids mode (#39): the allow-list fragment rides every catalog query that
        // goes through visible() — pages, categories, search, smart shelves,
        // equivalents, previews. Direct cachedTitle() reads stay internal-only.
        if (GuestMode.enabled(context)) sql.append(GuestMode.policy(context,account.scope,kind).sql());
        return sql.toString();
    }

    /**
     * The kid home's watch list resolved against the catalog (#39): only entries
     * Kids mode still allows, in watch-list order. Local index only.
     */
    List<Catalog.Title> kidsWatchList() {
        List<Catalog.Title> out = new ArrayList<>();
        if (!GuestMode.enabled(context)) return out;
        for (GuestMode.WatchEntry w : GuestMode.watchList(context,account.scope)) {
            Catalog.Title t = cachedTitle(w.kind,w.id);
            if (t != null && GuestMode.allows(context,account.scope,w.kind,t.iptvGroup,t.id)) out.add(t);
        }
        return out;
    }

    // ---- generation list cache (#53): catalog lists computed once per generation + restrictions
    // revision, then served from memory. A manual Refresh moves the generation stamp, so
    // every entry invalidates cleanly; nothing here ever fetches. Bounded by ListCache.
    private final ListCache catalogCache;   // sized in the constructor by heap (#62)
    private final ListCache liveAllCache;

    private String cacheStamp() { return generation() + "/" + Access.version(context); }

    private static String pageKey(String kind, String group, String query, String sort, int skip, int limit) {
        // #150: every segment is percent-encoded (PositionMemory's rule) — group names
        // and typed queries carry "/" of their own, and joined bare, ("a", "b/c") and
        // ("a/b", "c") built one key, so one page was served for the other until the
        // generation moved; a missing group and a group named "null" collided too.
        // The cache is RAM-only, so the key shape may change freely.
        return "page/" + enc(kind) + "/" + enc(group) + "/" + enc(query) + "/" + enc(sort)
                + "/" + skip + "/" + limit;
    }

    private static String enc(String s) {
        try { return java.net.URLEncoder.encode(s == null ? "" : s, "UTF-8"); }
        catch (java.io.UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }

    /** A cached page copy, or null when this generation has not loaded it yet. Never queries. */
    List<Catalog.Title> peekPage(String kind, String group, String query, String sort, int skip, int limit) {
        if (Access.hidden(context,kind)) return null;
        List<Catalog.Title> hit = catalogCache.peek(pageKey(kind, group, query, sort, skip, limit), cacheStamp());
        return hit == null ? null : new ArrayList<>(hit);
    }

    /** Cached category names for a kind, or null when not loaded this generation yet. Never queries. */
    Map<String,String> peekCategories(String kind) {
        Map<String,String> hit = catalogCache.peek("cat/" + kind, cacheStamp());
        return hit == null ? null : new LinkedHashMap<>(hit);
    }

    List<Catalog.Title> page(String kind, String group, String query, String sort, int skip, int limit) throws IOException {
        if (Access.hidden(context,kind)) return Collections.emptyList();
        List<Catalog.Title> master = catalogCache.get(pageKey(kind, group, query, sort, skip, limit), cacheStamp(),
                l -> l.size(), () -> pageUncached(kind, group, query, sort, skip, limit));
        return master == null ? Collections.emptyList() : new ArrayList<>(master);
    }

    private List<Catalog.Title> pageUncached(String kind, String group, String query, String sort, int skip, int limit) throws IOException {
        if (Access.hidden(context,kind)) return Collections.emptyList();
        ensure(kind);
        List<String> args = new ArrayList<>();
        args.add(kind);
        String where = "kind=?" + visible(kind);
        if (group != null) { where += " AND category=?"; args.add(group); }
        int start = Math.max(0,skip), size = Math.max(1,limit);
        if (query == null || query.trim().isEmpty()) return queryPage(where,args,order(sort),start,size);
        String text = query.trim();
        String normalized = Services.normalize(text);
        String ranking = "(t.name=? COLLATE NOCASE OR t.match_name=?) DESC, length(t.name), t.seq, t.id";
        String prefix = searchPrefix(text);
        String match = "SELECT docid FROM title_search WHERE title_search MATCH ?";
        List<Catalog.Title> hits = new ArrayList<>();
        if (!prefix.isEmpty()) {
            String expression = "kind:" + kind + " " + prefix;
            String first = where + " AND t.rowid IN (" + match + ")";
            List<String> indexed = new ArrayList<>(args);
            indexed.add(expression);
            List<String> ordered = new ArrayList<>(indexed);
            ordered.add(text);
            ordered.add(normalized);
            hits = queryPage(first,ordered,ranking,start,size);
            if (hits.size() == size) return hits;
            // #129 (#123(c)): the offset hand-off is pure arithmetic — pinned in
            // tests; the COUNT query feeding it stays traced SQL (no JVM harness).
            long previous = start > 0 && hits.isEmpty()
                    ? android.database.DatabaseUtils.longForQuery(getReadableDatabase(),
                            "SELECT COUNT(*) FROM titles t WHERE " + first,indexed.toArray(new String[0]))
                    : 0;
            start = fallbackStart(start, hits.size(), previous);
            where += " AND t.rowid NOT IN (" + match + ")";
            args.add(expression);
        }
        // Name searches also reach indexed actors and directors, even when the title wording differs.
        // Keep infix searches working for names such as "Eurosport" when the viewer types "sport".
        // #113: the credits range only applies to a query that normalizes to a name —
        // a symbols-only query ("!!!") normalized to "" and previously matched every
        // credited title through person>=''. The infix term still applies either way.
        String fallback = " AND (instr(lower(t.name),lower(?))>0";
        args.add(text);
        if (searchCreditsApplies(normalized)) {
            fallback += " OR EXISTS(SELECT 1 FROM credits c WHERE c.kind=t.kind AND c.id=t.id AND c.title=t.name AND c.person>=? AND c.person<?)";
            args.add(normalized);
            args.add(normalized+"\uffff");
        }
        where += fallback + ")";
        args.add(text);
        args.add(normalized);
        hits.addAll(queryPage(where,args,ranking,start,size-hits.size()));
        return hits;
    }

    private List<Catalog.Title> queryPage(String where,List<String> args,String ranking,int start,int size) {
        List<Catalog.Title> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(SELECT + " WHERE " + where + " ORDER BY " + ranking
                + " LIMIT " + size + " OFFSET " + start,args.toArray(new String[0]))) {
            while (c.moveToNext()) out.add(title(c));
        }
        return out;
    }

    private final SmartShelves.Cached smartCache = new SmartShelves.Cached();

    /**
     * Local smart shelves. Never calls ensure(), sync(), details or a service. One scan per
     * catalog generation and restrictions revision, shared by every shelf and screen (#44);
     * the scan walks the whole catalog, so re-running it per ask starved the loader pool.
     */
    java.util.EnumMap<SmartShelves.Shelf,List<Catalog.Title>> smartShelves() {
        return smartCache.get(generation(), Access.version(context),
                IptvProgress.historyVersion.get(), NotInterested.revision(), this::computeSmartShelves);
    }

    /** Drops the scanned smart shelves (#192), so a dismissal change shows on the next ask. */
    void invalidateSmartCache() { smartCache.invalidate(); }

    /** The smart shelves when this generation already scanned them, else null. Never scans (#53). */
    java.util.EnumMap<SmartShelves.Shelf,List<Catalog.Title>> peekSmartShelves() {
        return smartCache.peek(generation(), Access.version(context),
                IptvProgress.historyVersion.get(), NotInterested.revision());
    }

    private java.util.EnumMap<SmartShelves.Shelf,List<Catalog.Title>> computeSmartShelves() {
        java.util.EnumMap<SmartShelves.Shelf,List<Catalog.Title>> out = new java.util.EnumMap<>(SmartShelves.Shelf.class);
        for (SmartShelves.Shelf shelf : SmartShelves.Shelf.values()) out.put(shelf,new ArrayList<>());
        // The current schema has genre text and a joined provider group, but no language
        // or genre-code column. Some providers put genre IDs in the genre text itself.
        boolean sportsAllowed = Access.permitted(context,"sports");
        for (String kind : new String[]{MOVIE,SERIES,LIVE}) {
            if (Access.hidden(context,kind)) continue;
            String sql = SELECT + " WHERE t.kind=?" + visible(kind) + " ORDER BY t.seq,t.id";
            try (Cursor c = getReadableDatabase().rawQuery(sql,new String[]{kind})) {
                while (c.moveToNext()) {
                    // Every shelf is capped, so once the allowed ones are full the rest of
                    // the catalog cannot change the result — stop walking it (#44).
                    if (out.get(SmartShelves.Shelf.ARABIC_DRAMA).size() >= SmartShelves.MAX_TITLES
                            && out.get(SmartShelves.Shelf.KIDS).size() >= SmartShelves.MAX_TITLES
                            && (!sportsAllowed || out.get(SmartShelves.Shelf.SPORTS).size() >= SmartShelves.MAX_TITLES)) break;
                    String group = c.getString(c.getColumnIndexOrThrow("group_name"));
                    java.util.EnumSet<SmartShelves.Shelf> matches = SmartShelves.classify(kind, null, c.getString(8), group);
                    if (!sportsAllowed) matches.remove(SmartShelves.Shelf.SPORTS);
                    if (matches.isEmpty()) continue;
                    boolean needed = false;
                    for (SmartShelves.Shelf shelf : matches) if (out.get(shelf).size() < SmartShelves.MAX_TITLES) needed = true;
                    if (!needed || !Access.permitted(context,Access.content(account.scope,kind,c.getInt(1),c.getString(3)))) continue;
                    Catalog.Title t = title(c);
                    for (SmartShelves.Shelf shelf : matches) {
                        List<Catalog.Title> list = out.get(shelf);
                        if (list.size() < SmartShelves.MAX_TITLES) list.add(t);
                    }
                }
            }
        }
        for (SmartShelves.Shelf shelf : SmartShelves.Shelf.values()) {
            // #192: a dismissed or watched title leaves the Home suggestion shelves too.
            out.put(shelf, Services.withoutSuggestions(this, out.get(shelf)));
            if (!SmartShelves.enough(out.get(shelf).size())) out.get(shelf).clear();
        }
        return out;
    }

    /**
     * Where the infix fallback starts after the FTS prefix pass (#129, #123(c)):
     * a later page whose prefix pass came back empty resumes {@code previous}
     * (the prefix-match count) into the fallback; every other shape starts at
     * the fallback's own beginning. Pure; never negative.
     */
    static int fallbackStart(int start, int prefixHits, long previous) {
        if (start <= 0 || prefixHits > 0) return 0;
        long adjusted = (long) start - previous;
        return adjusted <= 0 ? 0 : (int) Math.min(adjusted, Integer.MAX_VALUE);
    }

    /** Whether a query's normalized form can bound a credits-person range search (#113). */
    static boolean searchCreditsApplies(String normalized) {
        return normalized != null && !normalized.isEmpty();
    }

    /** How many typed words the FTS prefix expression may carry (#123): a pasted or dictated
     *  sentence is not a title, and every extra prefix term is another index scan. The infix
     *  fallback still reads the whole query, so nothing that could match is lost silently —
     *  the prefix path simply stops growing. No real title reaches twelve words. */
    static final int SEARCH_MAX_TOKENS = 12;

    static String searchPrefix(String text) {
        String normalized = Services.normalize(text);
        if (normalized.isEmpty()) return "";
        // Tokens read in place to the twelve-token bound (#156): splitting the query
        // whole built a piece per word before the bound could bite, for a pasted or
        // dictated query of any length. Normalized text is single-spaced and trimmed,
        // so its tokens are the space-delimited runs read here.
        StringBuilder expression = new StringBuilder();
        int n = normalized.length(), i = 0;
        for (int tokens = 0; i < n && tokens < SEARCH_MAX_TOKENS; tokens++) {
            int at = normalized.indexOf(' ', i);
            int end = at < 0 ? n : at;
            if (tokens > 0) expression.append(' ');
            expression.append("name:").append(normalized, i, end).append('*');
            i = end + 1;
        }
        return expression.toString();
    }

    Map<String,String> categories(String kind) throws IOException {
        Map<String,String> master = catalogCache.get("cat/" + kind, cacheStamp(), m -> m.size(),
                () -> categoriesUncached(kind));
        return master == null ? new LinkedHashMap<>() : new LinkedHashMap<>(master);
    }

    /**
     * One category's name straight from the local groups table, with no ensure()/sync: the
     * playback gate resolves by-name category locks through here on paths (zap stepping,
     * failover) that must never trigger a catalog load (.30, #56).
     */
    // Group-name answers, memoized until the catalog changes (#62): the playback gate and the
    // lock marks ask per zap and per drawn card, and each ask used to be a SQLite query.
    // `changes` bumps on every completed sync, which is the only writer of groups_; the memo
    // is bounded and cleared wholesale when the counter moves.
    private final Map<String,String> groupNames = new HashMap<>();
    private long groupNamesChange = -1;

    String groupNameOf(String kind, String catId) {
        if (catId == null || catId.isEmpty()) return "";
        String key = kind + "/" + catId;
        long change = changes.get();
        synchronized (groupNames) {
            if (change != groupNamesChange) { groupNames.clear(); groupNamesChange = change; }
            String hit = groupNames.get(key);
            if (hit != null) return hit;
        }
        String name;
        try (Cursor c = getReadableDatabase().rawQuery("SELECT name FROM groups_ WHERE kind=? AND id=?",
                new String[]{kind, catId})) {
            name = c.moveToFirst() && c.getString(0) != null ? c.getString(0) : "";
        } catch (Exception ignored) { return ""; }
        synchronized (groupNames) {
            if (change == groupNamesChange && groupNames.size() < 512) groupNames.put(key, name);
        }
        return name;
    }

    /**
     * Group ids whose stored name cleans to {@code cleanedName} (#128, #113(c)):
     * the same cleaning the by-name key was written with, so irregular inner
     * spacing (or tabs, or case) in a provider name cannot slip past a hide.
     * Pure over an id-to-name map; {@link #groupIdsNamed} feeds it from the
     * groups table.
     */
    static java.util.List<String> groupIdsWithName(java.util.Map<String,String> idToName, String cleanedName) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (idToName == null) return out;
        String target = LockRules.cleanCategoryName(cleanedName == null ? "" : cleanedName);
        for (Map.Entry<String,String> e : idToName.entrySet())
            if (LockRules.cleanCategoryName(e.getValue()).equals(target)) out.add(e.getKey());
        return out;
    }

    // id-to-name map for one kind, memoized until the catalog changes (the groupNames pattern).
    private Map<String,String> groupIdNames;
    private String groupIdNamesKind;
    private long groupIdNamesChange = -1;

    /** {@link #groupIdsWithName} over the stored groups of this kind; null when the table cannot be read. */
    private java.util.List<String> groupIdsNamed(String kind, String cleanedName) {
        long change = changes.get();
        synchronized (groupNames) {
            if (change == groupIdNamesChange && kind != null && kind.equals(groupIdNamesKind) && groupIdNames != null)
                return groupIdsWithName(groupIdNames, cleanedName);
        }
        Map<String,String> map = new LinkedHashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id,name FROM groups_ WHERE kind=?", new String[]{kind})) {
            while (c.moveToNext()) {
                String id = c.getString(0), name = c.getString(1);
                if (id != null) map.put(id, name == null ? "" : name);
            }
        } catch (Exception unreadable) { return null; }
        synchronized (groupNames) {
            if (change == changes.get()) { groupIdNames = map; groupIdNamesKind = kind; groupIdNamesChange = change; }
        }
        return groupIdsWithName(map, cleanedName);
    }

    private Map<String,String> categoriesUncached(String kind) throws IOException {
        ensure(kind);
        Map<String,String> out = new LinkedHashMap<>();
        String sql = "SELECT t.category,g.name FROM titles t LEFT JOIN groups_ g ON g.kind=t.kind AND g.id=t.category WHERE t.kind=?" + visible(kind) + " GROUP BY t.category ORDER BY min(t.seq)";
        try (Cursor c = getReadableDatabase().rawQuery(sql,new String[]{kind})) {
            while (c.moveToNext()) {
                String name = c.getString(1), id = c.getString(0);
                id = id == null ? "" : id;   // #140: a NULL category cell (legacy rows, #113) reads as empty, as title() reads the same column
                if (name == null || name.isEmpty()) name = id.isEmpty() ? label(kind) : "Group " + id;
                out.put(id,name);
            }
        }
        return out;
    }

    Catalog.Title find(String kind, int id) throws IOException {
        ensure(kind);
        return cachedTitle(kind, id);
    }

    private static void pruneCredits(SQLiteDatabase db,String kind) {
        String removed="NOT EXISTS (SELECT 1 FROM titles t WHERE t.kind=credits.kind AND t.id=credits.id AND t.name=credits.title)";
        db.delete("credits",kind==null?removed:"kind=? AND "+removed,kind==null?null:new String[]{kind});
    }
    private static void indexCredits(SQLiteDatabase db,String kind,int id,String title,String credits) {
        for (String name : Services.creditNames(credits)) {   // #153: bounded scan, no whole-string split
            String person = Services.normalize(name);
            if (!person.isEmpty()) db.execSQL("INSERT OR IGNORE INTO credits VALUES(?,?,?,?)",new Object[]{kind,id,title,person});
        }
    }

    List<Catalog.Title> person(String kind,String name,int personId,int offset,int limit) throws IOException {
        if (Access.hidden(context,kind)) return Collections.emptyList();
        if (limit <= 0) return Collections.emptyList();   // #139: a limit of nothing asks for nothing (was: LIMIT negative = unlimited in SQLite, every credit at once)
        ensure(kind);
        String prefix = Services.normalize(name);
        if (prefix.isEmpty()) return Collections.emptyList();
        if(offset==0 && !LIVE.equals(kind)) {
            String token=Tmdb.token(context);
            if(!token.isEmpty())try {
                List<Services.Metadata> credits=Tmdb.filmography(context,token,name,personId);
                Services.guardRemakes(credits);
                String visibility=visible(kind);
                for(Services.Metadata m:credits)if(kind.equals(m.kind)){
                    Catalog.Title found=matchIndexed(m,visibility);
                    if(found!=null)indexCredits(getWritableDatabase(),kind,found.id,found.title,name);
                }
            }catch(IOException ignored) { /* Offline searches still use local credits. */ }
        }
        String where = "t.kind=?" + visible(kind) + " AND t.id IN (SELECT c.id FROM credits c WHERE c.kind=t.kind AND c.title=t.name AND c.person>=? AND c.person<?)";
        return queryPage(where,Arrays.asList(kind,prefix,prefix+"\uffff"),"t.name,t.id",Math.max(0,offset),limit);
    }

    List<Catalog.Title> liveChannels() throws IOException {
        List<Catalog.Title> master = liveAllCache.get("live/all", cacheStamp(), l -> l.size(),
                () -> liveChannelsUncached());
        return master == null ? Collections.emptyList() : new ArrayList<>(master);
    }

    private List<Catalog.Title> liveChannelsUncached() throws IOException {
        if (Access.hidden(context,LIVE)) return Collections.emptyList();
        ensure(LIVE);
        return queryPage("t.kind=?" + visible(LIVE),Collections.singletonList(LIVE),"seq",0,Integer.MAX_VALUE);
    }

    void rememberMatch(Catalog.Title t) {
        if (!account.scope.equals(t.iptvScope)) return;
        try {
            indexCredits(getWritableDatabase(),t.type,t.id,t.title,t.cast);
            for (Services.Person person : t.people) indexCredits(getWritableDatabase(),t.type,t.id,t.title,person.name);
            getWritableDatabase().execSQL("UPDATE titles SET tmdb_id=CASE WHEN tmdb_id=0 THEN ? ELSE tmdb_id END, "
                    + "extra_poster=coalesce(?,extra_poster),extra_art=coalesce(?,extra_art) "
                    + "WHERE kind=? AND id=? AND name=? AND (tmdb_id=0 OR ?=0 OR tmdb_id=?)",
                    new Object[]{t.tmdbId,t.extraPoster,t.extraArt,t.type,t.id,t.title,t.tmdbId,t.tmdbId});
        } catch (android.database.sqlite.SQLiteException ignored) {
            // #119: persisting enrichment is best-effort (callers already ignore
            // IOException); a full disk keeps the previous rows and the title
            // still shows from memory — never an escaping RuntimeException.
        }
    }

    Catalog.Title cachedTitle(String kind, int id) {
        try (Cursor c = getReadableDatabase().rawQuery(SELECT + " WHERE kind=? AND id=?",new String[]{kind,String.valueOf(id)})) {
            return c.moveToFirst() ? title(c) : null;
        }
    }

    /**
     * The other catalog entries for the same content — the failover player's candidate sources.
     * Movies and series match on the indexed discovery name (same cleaned title, a compatible
     * year, or the same TMDB id); live channels, which carry no indexed name, match on the
     * cleaned channel name (see Failover.liveKey) across every group. Hidden groups and titles
     * stay hidden. Local index only: nothing here touches the network.
     */
    /** Live channel counts per group, cached like every other catalog list (#53). */
    Map<String,Integer> channelCounts() throws IOException {
        Map<String,Integer> master = catalogCache.get("counts/" + LIVE, cacheStamp(), m -> m.size(), () -> {
            ensure(LIVE);
            Map<String,Integer> out = new HashMap<>();
            String sql = "SELECT t.category,COUNT(*) FROM titles t WHERE t.kind=?" + visible(LIVE) + " GROUP BY t.category";
            try (Cursor c = getReadableDatabase().rawQuery(sql, new String[]{LIVE})) {
                while (c.moveToNext()) out.put(c.getString(0), c.getInt(1));
            }
            return out;
        });
        return master == null ? new HashMap<>() : new HashMap<>(master);
    }

    List<Catalog.Title> equivalents(String kind, int id) throws IOException {
        if (Access.hidden(context,kind)) return Collections.emptyList();
        List<Catalog.Title> master = catalogCache.get("eq/" + kind + "/" + id, cacheStamp(), l -> l.size(),
                () -> equivalentsUncached(kind, id));
        return master == null ? Collections.emptyList() : new ArrayList<>(master);
    }

    private List<Catalog.Title> equivalentsUncached(String kind, int id) throws IOException {
        List<Catalog.Title> out = new ArrayList<>();
        if (Access.hidden(context,kind)) return out;
        if (LIVE.equals(kind)) {
            List<Catalog.Title> all = liveChannels();
            String self = null;
            for (Catalog.Title t : all) if (t.id == id) { self = Failover.liveKey(t.title); break; }
            if (self == null || self.isEmpty()) return out;
            for (Catalog.Title t : all) if (t.id != id && self.equals(Failover.liveKey(t.title))) out.add(t);
            return out;
        }
        String matchName = "";
        int matchYear = 0, tmdbId = 0;
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT match_name,match_year,tmdb_id FROM titles WHERE kind=? AND id=?",
                new String[]{kind,String.valueOf(id)})) {
            if (!c.moveToFirst()) return out;
            matchName = c.getString(0) == null ? "" : c.getString(0);
            matchYear = c.getInt(1);
            tmdbId = c.getInt(2);
        }
        List<String> args = new ArrayList<>(Collections.singletonList(kind));
        StringBuilder cond = new StringBuilder(" AND (");
        boolean any = false;
        if (tmdbId > 0) { cond.append("t.tmdb_id=?"); args.add(String.valueOf(tmdbId)); any = true; }
        if (!matchName.isEmpty()) {
            if (any) cond.append(" OR ");
            cond.append("(t.match_name=? AND (t.match_year=0 OR ?=0 OR t.match_year=?))");
            args.add(matchName);
            args.add(String.valueOf(matchYear));
            args.add(String.valueOf(matchYear));
            any = true;
        }
        if (!any) return out;
        cond.append(")");
        return queryPage("t.kind=?" + visible(kind) + " AND t.id<>" + id + cond, args, "seq", 0, 24);
    }

    Catalog.Title match(Services.Metadata m) throws IOException {
        if (Access.hidden(context,m.kind)) return null;
        ensure(m.kind);
        return matchIndexed(m, visible(m.kind));
    }

    // Prepare the category once per chart rather than checking its freshness for every poster.
    void prepareChart(String kind) throws IOException {
        ensure(kind);
    }

    Catalog.Title matchIndexed(Services.Metadata m, String visibility) {
        String base = SELECT + " WHERE t.kind=?" + visibility;
        if (m.tmdbId > 0) {
            try (Cursor c = getReadableDatabase().rawQuery(base + " AND tmdb_id>0 AND tmdb_id=? ORDER BY seq LIMIT 1",
                    new String[]{m.kind,String.valueOf(m.tmdbId)})) {
                if (c.moveToFirst()) return title(c);
            }
        }
        
        String a = Services.normalize(m.name), b = Services.normalize(m.original);
        if (a.isEmpty() && b.isEmpty()) return null;
        if (m.year > 0) {
            // Multiple encodes of the same release are interchangeable. Select one visible stream.
            try (Cursor c = getReadableDatabase().rawQuery(base +
                    " AND tmdb_id=0 AND match_name<>'' AND match_name IN (?,?) AND match_year=? ORDER BY seq LIMIT 1",
                    new String[]{m.kind,a,b,String.valueOf(m.year)})) {
                if (c.moveToFirst()) return title(c);
            }
        }
        if (!m.allowUndated) return null;
        String title = Services.distinctive(a) ? a : "", original = Services.distinctive(b) ? b : "";
        if (title.isEmpty() && original.isEmpty()) return null;
        // Unknown year: require one local entry and exclude contradictory known IDs and releases.
        try (Cursor c = getReadableDatabase().rawQuery(base +
                " AND literal_name<>'' AND literal_name IN (?,?)"
                + " AND NOT EXISTS (SELECT 1 FROM titles other WHERE other.kind=t.kind AND other.match_name=t.literal_name"
                + " AND ((other.match_year>0 AND other.match_year<>?) OR (other.tmdb_id>0 AND other.tmdb_id<>?)))"
                + " ORDER BY seq LIMIT 2",
                new String[]{m.kind,title,original,String.valueOf(m.year),String.valueOf(m.tmdbId)})) {
            if (!c.moveToFirst() || c.getCount() != 1 || c.getInt(c.getColumnIndexOrThrow("tmdb_id")) != 0) return null;
            int providerYear = c.getInt(c.getColumnIndexOrThrow("year"));
            if (providerYear > 0 && providerYear != m.year) return null;
            return title(c);
        }
    }

    List<Catalog.Title> localPreview(String sort, int n) {
        if (n <= 0) return new ArrayList<>();   // #138: a count of nothing asks for nothing (was: the closing subList threw on a negative bound, after an unlimited LIMIT)
        List<Catalog.Title> out = new ArrayList<>();
        for (String kind : KINDS) {
            if (Access.hidden(context,kind) || LIVE.equals(kind) && !out.isEmpty()) continue;
            String sql = SELECT + " WHERE t.kind=?" + visible(kind) + " ORDER BY " + order(sort) + " LIMIT ?";
            try (Cursor c = getReadableDatabase().rawQuery(sql,new String[]{kind,String.valueOf(n)})) {
                while (c.moveToNext()) out.add(title(c));
            }
        }
        if ("popular".equals(sort)) out.sort(Comparator.comparingDouble((Catalog.Title t) -> t.rating).reversed());
        else if ("new".equals(sort)) out.sort(Comparator.comparingLong((Catalog.Title t) -> t.addedAt).reversed());
        else Collections.shuffle(out);
        return new ArrayList<>(out.subList(0,Math.min(n,out.size())));
    }

    List<Catalog.Title> featured(String sort, int n) throws IOException {
        if (n <= 0) return new ArrayList<>();   // #138: a count of nothing asks for nothing (was: the closing subList threw on a negative bound)
        List<Catalog.Title> out = new ArrayList<>();
        IOException error = null;
        for (String k : new String[]{MOVIE,SERIES}) {
            try { out.addAll(page(k,null,null,sort,0,n)); } catch (IOException e) { error = e; }
        }
        if (out.isEmpty()) {
            try { out.addAll(page(LIVE,null,null,sort,0,n)); }
            catch (IOException e) { if (error == null) error = e; }
        }
        if (out.isEmpty() && error != null) throw error;
        if ("popular".equals(sort)) out.sort(Comparator.comparingDouble((Catalog.Title t) -> t.rating).reversed()
                .thenComparing(Comparator.comparingLong((Catalog.Title t) -> t.addedAt).reversed()));
        else if ("random".equals(sort)) Collections.shuffle(out);
        else out.sort(Comparator.comparingLong((Catalog.Title t) -> t.addedAt).reversed());
        if ("popular".equals(sort) && !out.isEmpty() && !LIVE.equals(out.get(0).type)) {
            LinkedHashMap<String,Catalog.Title> ranked = new LinkedHashMap<>();
            for (Catalog.Title t : Services.trending(this,n)) ranked.put(t.key(),t);
            for (Catalog.Title t : out) ranked.putIfAbsent(t.key(),t);
            out = new ArrayList<>(ranked.values());
        }
        return new ArrayList<>(out.subList(0,Math.min(n,out.size())));
    }
}
