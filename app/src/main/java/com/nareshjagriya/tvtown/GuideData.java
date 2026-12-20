package com.nareshjagriya.tvtown;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import org.json.JSONArray;
import org.json.JSONObject;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;
import javax.xml.parsers.SAXParserFactory;
import java.io.*;
import java.net.URI;
import java.time.*;
import java.util.*;

/** Each IPTV account owns one guide database, separate from the catalog writer. */
final class GuideData {
    static final long HOUR = 3_600_000L;
    static final class Program {
        final long start, end;
        final String title, image, category;
        final int archiveFlag; // -1 when the feed only advertises archive support per channel
        Program(long start,long end,String title,String image,String category) {
            this(start,end,title,image,category,-1);
        }
        Program(long start,long end,String title,String image,String category,int archiveFlag) {
            this.archiveFlag=archiveFlag;
            this.start=start; this.end=end; this.title=title==null ? "" : title;   // #112: a NULL title cell reads as empty, never null (callers compare it bare)
            this.image=image==null || image.isEmpty() ? null : image; this.category=category;
        }
        boolean current(long time) { return start<=time && time<end; }
        boolean catchup(int days,long now) {
            return archiveFlag!=0 && days>0 && start>0 && end>start && end<=now && start>=now-days*24L*HOUR;
        }
        String clock() { return java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(new Date(start)); }
        String label() { return clock()+"  "+title; }
        boolean sport(String channel) {
            String content=(title+" "+category).toLowerCase(Locale.ROOT);
            if (content.matches(".*(highlights?|replays?|best of|transmission break|off air|test card|ملخص|إعادة).*")) return false;
            return content.matches(".*(sport|football|soccer|basketball|tennis|formula 1|motogp|مباراة|رياض|كرة| vs[. ]| v ).*")
                    || channel.toLowerCase(Locale.ROOT).matches(".*(bein|al[ -]?kass|الكأس|الكاس|dazn|sports?).*")
                    && content.matches(".*(live|match|league|champion|cup|grand prix|دوري|مباشر|كأس).*");
        }
    }
    interface Sink { void add(String channel,Program show); }
    static void parse(InputStream in, URI base,long now,Sink sink) throws Exception {
        SAXParserFactory f=SAXParserFactory.newInstance();
        f.setNamespaceAware(true);
        XMLReader reader=f.newSAXParser().getXMLReader();
        reader.setFeature("http://xml.org/sax/features/external-general-entities",false);
        reader.setFeature("http://xml.org/sax/features/external-parameter-entities",false);
        reader.setEntityResolver((publicId,systemId)->new InputSource(new StringReader("")));
        reader.setContentHandler(new DefaultHandler() {
            String channel,field="",title="",image="",category="";
            long start,end;
            final StringBuilder chars=new StringBuilder();
            @Override public void startElement(String uri,String tag,String q,Attributes a) {
                if ("programme".equals(tag)) {
                    start=PlaylistFeed.time(a.getValue("start")); end=PlaylistFeed.time(a.getValue("stop"));
                    channel=start>0 && end>start && start<now+2*24*HOUR && end>now-2*24*HOUR ? a.getValue("channel") : null;
                    title=image=category=field="";
                } else if (channel!=null && ("title".equals(tag) || "category".equals(tag))) {
                    field=tag; chars.setLength(0);
                } else if (channel!=null && "icon".equals(tag) && a.getValue("src")!=null) {
                    try { image=Artwork.url(base.resolve(a.getValue("src")).toString(),null,true); } catch (IllegalArgumentException ignored) {}
                }
            }
            @Override public void characters(char[] c,int offset,int len) {
                if (!field.isEmpty() && chars.length()<1000) chars.append(c,offset,Math.min(len,1000-chars.length()));
            }
            @Override public void endElement(String uri,String tag,String q) {
                if (field.equals(tag)) {
                    if ("title".equals(tag) && title.isEmpty()) title=chars.toString().trim();
                    if ("category".equals(tag) && category.length() < 1000) category+=" "+chars.toString().trim();
                    field="";
                }
                if ("programme".equals(tag)) {
                    if (channel!=null && !title.isEmpty()) sink.add(channel,new Program(start,end,title,image,category));
                    channel=null;
                }
            }
        });
        reader.parse(new InputSource(in));
    }

    private SQLiteDatabase store;
    private long retryAt;
    private final Map<Integer,Long> scheduleRetry = new HashMap<>(), shortGuideRetry = new HashMap<>();
    private synchronized SQLiteDatabase store(Iptv db) {
        if (store==null) {
            store=db.context.openOrCreateDatabase("guide-"+db.account.scope+".db",0,null);
            store.enableWriteAheadLogging();
            store.execSQL("CREATE TABLE IF NOT EXISTS programmes(ch TEXT,start INTEGER,end INTEGER,title TEXT,image TEXT,category TEXT,PRIMARY KEY(ch,start))");
            store.execSQL("CREATE INDEX IF NOT EXISTS schedule_time ON programmes(start,end)");
            store.execSQL("CREATE TABLE IF NOT EXISTS refresh(stamp INTEGER)");
            // Panel per-channel listings (R13): which channels came from the panel API and
            // under which forced-refresh generation, so Refresh data can mark exactly
            // those listings stale without touching XMLTV rows.
            store.execSQL("CREATE TABLE IF NOT EXISTS panel_channels(ch TEXT PRIMARY KEY,gen INTEGER)");
            store.execSQL("CREATE TABLE IF NOT EXISTS panel_state(gen INTEGER)");
            if (store.getVersion() < 1) {
                store.beginTransaction();
                try {
                    store.execSQL("ALTER TABLE programmes ADD COLUMN archive INTEGER NOT NULL DEFAULT -1");
                    store.setVersion(1);
                    store.setTransactionSuccessful();
                } finally { store.endTransaction(); }
            }
        }
        return store;
    }

    /** Closes the guide store if open (#125: source removal deletes its files next). */
    synchronized void closeStore() {
        if (store != null) {
            try { store.close(); } catch (RuntimeException ignored) { }
            store = null;
        }
    }
    private final Object syncLock=new Object();
    /** What the last failed guide fetch actually was, for the Refresh report (#121); "" when none. */
    private volatile String lastFailureDetail = "";

    /** Honest result of a guide refresh attempt, for the Refresh data outcome report (R13). */
    enum GuideRefresh {
        /** XMLTV feed fetched and swapped in transactionally. */
        UPDATED,
        /** Fetch failed/empty; the previous complete schedule is still served. */
        KEPT_PREVIOUS,
        /** No XMLTV feed: stored panel listings marked stale, refetched per channel on next view. */
        PANEL_MARKED_STALE,
        /** Nothing to refresh from (no feed URL and no stored panel listings). */
        NO_SOURCE,
        /** Stored guide served as-is; no fetch was due (manual-only). */
        NOT_NEEDED,
        /** Initial load failed and there is no previous schedule. */
        FAILED
    }

    GuideRefresh refresh(Iptv db) { return refresh(db, false); }

    /** Maps a guide refresh result into the Refresh data report (R13). */
    RefreshCore.Outcome reportOutcome(Iptv db, GuideRefresh result) {
        switch (result) {
            case UPDATED:
                return new RefreshCore.Outcome(RefreshCore.Component.GUIDE,
                        RefreshCore.Status.UPDATED, "");
            case PANEL_MARKED_STALE:
                // #196: marking panel listings stale IS the completed guide
                // refresh (each refetches on view by design) — reporting it
                // PARTIAL made every library refresh read "Partially updated"
                // even when Live/Movies/Series all updated.
                return new RefreshCore.Outcome(RefreshCore.Component.GUIDE,
                        RefreshCore.Status.UPDATED,
                        stalePanelChannels(db) + " panel listings refresh as channels are viewed");
            case KEPT_PREVIOUS:
                return new RefreshCore.Outcome(RefreshCore.Component.GUIDE,
                        RefreshCore.Status.KEPT_PREVIOUS,
                        lastFailureDetail.isEmpty() ? "previous schedule kept" : lastFailureDetail);
            case FAILED:
                return new RefreshCore.Outcome(RefreshCore.Component.GUIDE,
                        RefreshCore.Status.FAILED, lastFailureDetail);
            default:
                return new RefreshCore.Outcome(RefreshCore.Component.GUIDE,
                        RefreshCore.Status.SKIPPED, "no guide source");
        }
    }

    private long panelGeneration(SQLiteDatabase sql) {
        try (Cursor c = sql.rawQuery("SELECT gen FROM panel_state LIMIT 1", null)) {
            return c.moveToFirst() ? c.getLong(0) : 0;
        }
    }

    private void bumpPanelGeneration(SQLiteDatabase sql) {
        sql.beginTransactionNonExclusive();
        try {
            long next = panelGeneration(sql) + 1;
            sql.delete("panel_state", null, null);
            sql.execSQL("INSERT INTO panel_state VALUES(?)", new Object[]{next});
            sql.setTransactionSuccessful();
        } catch (android.database.sqlite.SQLiteException ignored) {
            // #119: a full disk rolls back above (previous generation kept); the
            // refresh below then reports kept-previous instead of dying here.
        } finally { sql.endTransaction(); }
    }

    /** Stored panel channels whose listings predate the last forced refresh. */
    int stalePanelChannels(Iptv db) {
        SQLiteDatabase sql = store(db);
        try (Cursor c = sql.rawQuery("SELECT COUNT(*) FROM panel_channels WHERE gen<?",
                new String[]{String.valueOf(panelGeneration(sql))})) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    /**
     * Reload the guide. Manual-only since #24: a non-forced call is ONLY the initial
     * load of a completely empty guide store — once any programme is saved, the stored
     * guide is served as-is however old, and this returns without touching the network.
     * force (the manual Refresh data) skips every gate: the XMLTV feed is reloaded
     * transactionally (old schedule kept on any failure), and stored panel per-channel
     * listings are marked stale so each refetches — transactionally, old rows kept on
     * failure — the next time its channel is viewed (R13). Panel listings are not all
     * refetched eagerly: that would be hundreds of provider requests for channels
     * nobody is looking at.
     */
    GuideRefresh refresh(Iptv db, boolean force) {
        synchronized(syncLock) {
            SQLiteDatabase sql=store(db); long now=System.currentTimeMillis();
            boolean hasStored;
            try (Cursor c=sql.rawQuery("SELECT COUNT(*) FROM programmes",null)) {
                hasStored = c.moveToFirst() && c.getLong(0)>0;
            }
            if (force) {
                synchronized (scheduleRetry) { scheduleRetry.clear(); }
                synchronized (shortGuideRetry) { shortGuideRetry.clear(); }
                bumpPanelGeneration(sql);
            } else {
                if (hasStored) return GuideRefresh.NOT_NEEDED;   // stored guide: served as-is (#24)
                if (!retryDue(retryAt, now, 5 * 60_000L)) return GuideRefresh.NOT_NEEDED;   // #129 clock-safe
                try (Cursor c=sql.rawQuery("SELECT stamp FROM refresh LIMIT 1",null)) {
                    if(c.moveToFirst() && now-c.getLong(0)>=0 && now-c.getLong(0)<4*HOUR)
                        return GuideRefresh.NOT_NEEDED;
                }
            }
            retryAt=now+5*60_000;
            String url=db.guideUrl();
            if(url==null || url.isEmpty()) {
                if (!force) return GuideRefresh.NO_SOURCE;
                return stalePanelChannels(db) > 0
                        ? GuideRefresh.PANEL_MARKED_STALE : GuideRefresh.NO_SOURCE;
            }
            try {
                IptvAccount.readFeed(db.context,url,(in,base)->{
                    sql.beginTransactionNonExclusive();
                    try {
                        sql.delete("programmes",null,null);
                        int[] count={0};
                        parse(in,base,now,(channel,p)->{ put(sql,channel,p); count[0]++; });
                        if(count[0]==0) throw new IOException("Empty guide");
                        // Rows are XMLTV-sourced now; panel provenance no longer applies.
                        sql.delete("panel_channels",null,null);
                        sql.delete("refresh",null,null);
                        sql.execSQL("INSERT INTO refresh VALUES(?)",new Object[]{now});
                        sql.setTransactionSuccessful();
                    } finally { sql.endTransaction(); }
                    return null;
                });
                lastFailureDetail = "";
                return GuideRefresh.UPDATED;
            } catch(IOException failed) {
                // Keep the last complete schedule; panel listings stay marked stale.
                lastFailureDetail = Secrets.detail(failed);
                return hasStored ? GuideRefresh.KEPT_PREVIOUS : GuideRefresh.FAILED;
            } catch(StackOverflowError | OutOfMemoryError burst) {
                // #129: a hostile feed burst (entity expansion, endless rows)
                // reads as a failed fetch, never an Error escaping the refresh.
                lastFailureDetail = "Could not read the guide feed.";
                return hasStored ? GuideRefresh.KEPT_PREVIOUS : GuideRefresh.FAILED;
            } catch(android.database.sqlite.SQLiteException storage) {
                // #119: a full disk rolled the swap back above; report exactly
                // like a failed fetch instead of escaping the refresh report.
                lastFailureDetail = Secrets.detail(storage);
                return hasStored ? GuideRefresh.KEPT_PREVIOUS : GuideRefresh.FAILED;
            }
        }
    }
    private static void put(SQLiteDatabase sql,String key,Program p) {
        sql.execSQL("INSERT OR REPLACE INTO programmes(ch,start,end,title,image,category) VALUES(?,?,?,?,?,?)",
                new Object[]{key,p.start,p.end,p.title,p.image,p.category});
    }
    private static String channel(Catalog.Title t) { return t.guideId.isEmpty() ? "#"+t.id : t.guideId; }
    List<Program> rows(Iptv db,Catalog.Title t,long from,long to) {
        List<Program> out=new ArrayList<>();
        String key=channel(t);
        try(Cursor c=store(db).rawQuery("SELECT start,end,title,image,category,archive FROM programmes WHERE ch=? AND end>? AND start<? ORDER BY start",
                new String[]{key,String.valueOf(from),String.valueOf(to)})) {
            while(c.moveToNext()) out.add(new Program(c.getLong(0),c.getLong(1),c.getString(2),Iptv.artwork(c.isNull(3)?"":c.getString(3)),c.getString(4),c.getInt(5)));
        }
        return out;
    }
    void loadChannel(Iptv db,Catalog.Title t) {
        long now = System.currentTimeMillis();
        loadChannel(db, t, now, now + 12 * HOUR);
    }

    void loadChannel(Iptv db, Catalog.Title t, long from, long until) {
        if (db.account.playlist()) return;
        synchronized (syncLock) {
            SQLiteDatabase sql = store(db);
            boolean stored = hasStoredProgrammes(db, t);
            Long panelGen = panelChannelGeneration(sql, t);
            // Stored XMLTV rows, or panel rows from the current generation: serve as-is.
            // Only a missing channel (initial load) or a panel channel marked stale by
            // Refresh data fetches (R6/R13).
            if (!panelNeedsFetch(stored, panelGen != null,
                    panelGen == null ? 0 : panelGen, panelGeneration(sql))) return;
            long now = System.currentTimeMillis();
            if (stored) {
                // Stale panel listing: replace transactionally on success, keep the old
                // rows on failure (retry throttled by claimRetry).
                if (claimRetry(scheduleRetry, t.id, now))
                    importListings(db, t, "get_simple_data_table", true);
                return;
            }
            if (claimRetry(scheduleRetry, t.id, now)) importListings(db, t, "get_simple_data_table", false);
            if (from <= now && until > now && !hasStoredProgrammes(db, t)
                    && claimRetry(shortGuideRetry, t.id, now)) importListings(db, t, "get_short_epg", false);
        }
    }

    /** Pure decision for {@link #loadChannel}; unit-tested. */
    static boolean panelNeedsFetch(boolean hasStored, boolean panelSourced,
                                   long storedGeneration, long currentGeneration) {
        if (!hasStored) return true;
        return panelSourced && storedGeneration < currentGeneration;
    }

    private Long panelChannelGeneration(SQLiteDatabase sql, Catalog.Title t) {
        try (Cursor c = sql.rawQuery("SELECT gen FROM panel_channels WHERE ch=?",
                new String[]{channel(t)})) {
            return c.moveToFirst() ? c.getLong(0) : null;
        }
    }

    private boolean hasStoredProgrammes(Iptv db, Catalog.Title t) {
        try (Cursor c = store(db).rawQuery("SELECT 1 FROM programmes WHERE ch=? LIMIT 1",
                new String[]{channel(t)})) {
            return c.moveToFirst();
        }
    }

    static boolean coversWindow(List<Program> sorted,long from,long until) {
        long covered = from;
        for (Program p : sorted) {
            if (p.start > covered) break;
            covered = Math.max(covered,p.end);
            if (covered >= until) return true;
        }
        return false;
    }

    static int archiveFlag(String raw) {
        if ("0".equals(raw) || "false".equalsIgnoreCase(raw)) return 0;
        if ("1".equals(raw) || "true".equalsIgnoreCase(raw)) return 1;
        return -1;
    }

    static boolean hasNowAndNext(List<Program> shows, long now) {
        boolean current = false, next = false;
        for (Program p : shows) {
            if (p.current(now)) current = true;
            else if (p.start > now) next = true;
            if (current && next) return true;
        }
        return false;
    }

    /**
     * Whether a retry stamp has come due (#129): the stamp is a "not before"
     * instant one window ahead when claimed. A clock set far backward would
     * otherwise leave it months in the future and silence retries for good —
     * a stamp further than one window ahead reads as due (the throttle may
     * repeat once after such a jump; silence may not). Pure.
     */
    static boolean retryDue(long stampMs, long nowMs, long windowMs) {
        if (stampMs <= 0) return true;
        long wait = stampMs - nowMs;
        return wait <= 0 || wait > windowMs;
    }

    private static boolean claimRetry(Map<Integer,Long> retry, int id, long now) {
        synchronized (retry) {
            if (!retryDue(retry.getOrDefault(id, 0L), now, 10 * 60_000L)) return false;
            retry.put(id, now + 10 * 60_000L);
            return true;
        }
    }

    /**
     * Fetches one channel's panel listings. With {@code replace} (a stale listing after
     * Refresh data) the channel's old rows are deleted inside the same transaction that
     * inserts the new ones, and only when at least one valid row arrived — a failed or
     * empty fetch keeps the previous listing whole (R13). Returns whether rows landed.
     */

    /**
     * A panel listing timestamp (seconds) as epoch ms (#145): past
     * {@code Long.MAX_VALUE / 1000} the raw product wraps — at 2e16 seconds
     * back to a positive instant a crafted row could land at — so an
     * overflowing value reads as -1, which the landing checks already skip
     * (start must be positive, end must follow it), as the XMLTV reader's
     * caught overflow reads 0 ({@link PlaylistFeed#time}). Pure.
     */
    static long epochMsFromSeconds(long seconds) {
        return seconds < 0 || seconds > Long.MAX_VALUE / 1000 ? -1 : seconds * 1000;
    }

    private boolean importListings(Iptv db, Catalog.Title t, String action, boolean replace) {
        JSONArray entries;
        try {
            String id = String.valueOf(t.id);
            JSONObject data = action.equals("get_short_epg")
                    ? Iptv.object(db.account.client, action, "stream_id", id, "limit", "24")
                    : Iptv.object(db.account.client, action, "stream_id", id);
            entries = data.optJSONArray("epg_listings");
        } catch (IOException unavailable) { return false; }
        if (entries == null || entries.length() == 0) return false;
        // Validate before touching stored rows: no valid row, no replacement.
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject row = entries.optJSONObject(i);
            if (row == null) continue;
            long start = epochMsFromSeconds(row.optLong("start_timestamp"));
            long end = epochMsFromSeconds(row.optLong("stop_timestamp", row.optLong("end_timestamp")));
            String title = XtreamWire.guideText(Iptv.clean(row, "title"));
            if (start <= 0 || end <= start || title.isEmpty()) continue;
            String image = Artwork.first(row, db.account.client.server, true, "image", "cover", "icon");
            rows.add(new Object[]{start, end, title, image, Iptv.clean(row, "category"),
                    archiveFlag(Iptv.clean(row, "has_archive"))});
        }
        if (rows.isEmpty()) return false;
        SQLiteDatabase sql = store(db);
        sql.beginTransactionNonExclusive();
        try {
            // Keep the previous programme still/archive flag for a slot when the panel
            // returns a partial listing for it — captured before a replace deletes rows.
            Map<Long, Object[]> previous = new HashMap<>();
            try (Cursor c = sql.rawQuery("SELECT start,image,archive FROM programmes WHERE ch=?",
                    new String[]{channel(t)})) {
                while (c.moveToNext())
                    previous.put(c.getLong(0), new Object[]{c.isNull(1) ? "" : c.getString(1), c.getInt(2)});
            }
            if (replace) sql.delete("programmes", "ch=?", new String[]{channel(t)});
            for (Object[] row : rows) {
                Object[] old = previous.get((Long) row[0]);
                String image = row[3] != null && !((String) row[3]).isEmpty() ? (String) row[3]
                        : old == null ? "" : (String) old[0];
                int archive = (Integer) row[5] != -1 ? (Integer) row[5]
                        : old == null ? -1 : (Integer) old[1];
                sql.execSQL("INSERT OR REPLACE INTO programmes VALUES(?,?,?,?,?,?,?)",
                        new Object[]{channel(t), row[0], row[1], row[2], image, row[4], archive});
            }
            sql.execSQL("INSERT OR REPLACE INTO panel_channels VALUES(?,?)",
                    new Object[]{channel(t), panelGeneration(sql)});
            sql.setTransactionSuccessful();
        } catch (android.database.sqlite.SQLiteException storage) {
            // #119: full disk — the transaction rolls back (previous listing
            // kept whole) and this simply reports that no rows landed.
            return false;
        } finally { sql.endTransaction(); }
        return true;
    }
    void annotate(Iptv db,Catalog.Title t,long now) {
        t.onAir=null; t.upNext=null;
        for(Program p:rows(db,t,now,now+12*HOUR)) {
            if(p.current(now)) t.onAir=p;
            else if(p.start>now) { t.upNext=p; break; }
        }
    }
}
