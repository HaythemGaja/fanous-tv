package com.nareshjagriya.tvtown;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Camera;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.Choreographer;
import android.view.KeyEvent;
import android.view.View;

import androidx.annotation.Nullable;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;

/**
 * The home screen. The featured title fills the screen behind a hero text block; on the right a 3D
 * glass cover-flow of apps, with action buttons under it; below, a full-width row of what is new this week on
 * your apps (it moves only with the remote), and the three Random tiles.
 *
 * Navigation is strict: Left/Right move within a row, Up/Down move between rows (top bar, apps, actions, new
 * this week, random), every row remembers its position, and Back returns to the apps. Sizes are in 1920 x 1080
 * design pixels scaled by k. Artwork is rendered once into bitmaps; frames only move, fade and scale them.
 */
@androidx.media3.common.util.UnstableApi
public class HomeView extends View implements Choreographer.FrameCallback, GlassSheet.Host {

    interface Listener {
        void onOpenApp(Apps.App app, Rect from);

        void onAppInfo(Apps.App app);

        /** Open a title on its service (deep link, else the app, else the Play Store). */
        void onPlay(Catalog.Title t);

        void onDiscover();

        void onInput(Inputs.Source s);

        void onWifi();

        void onSystemSettings();

        /** Opens the TV's accessibility settings so Home button mode can be switched on. */
        void onAccessibilitySettings();

        
        void onMovies();

        void onSeries();


        /** Must-Watch: the best rated films and series. */
        void onLiveTv();

        /** The remote's mic button on TV Town: listen, then do what was said. */
        void onVoice();

        /** Opens the stock launcher once, when it is still enabled; false when it is not. */
        boolean onOpenStockHome();


        /** A line of text typed with the TV's keyboard (null when cancelled); `done` runs on the main thread. */
        void onAskText(String title, String hint, java.util.function.Consumer<String> done);


        /** TV Town's keyboard, for a search from Home. */
        void onSearchKeys();

        /** The top bar's microphone (#50): voice search directly, failing open into the search dialog. */
        default void onVoiceSearch() { onVoice(); }

        /** As onAskText, with the OK button's own word ("Search"). */
        default void onAskText(String title, String hint, String ok, java.util.function.Consumer<String> done) {
            onAskText(title, hint, done);
        }


        void onMessage(String text);
    }

    // ---- carousel items --------------------------------------------------------------------------

    private static final int DISCOVER = 0, APP = 4, ALL_APPS = 5, INPUTS = 6;
    // Discover is a tab now; it can still be put back on the carousel in Customize.
    static final String[] DEFAULT_ORDER = {"discover","inputs","allapps"};
    static final String[] DEFAULT_ORDER_WEST = DEFAULT_ORDER;
    static final int MAX_ITEMS = 10;

    private static final class Item {
        final String id, name;
        final int kind;
        final Apps.App app;
        Bitmap card, reflection, disc;
        int color = 0xFFB8C4D6;
        Catalog.Title feature;
        boolean loading, loaded;

        Item(String id, String name, int kind, @Nullable Apps.App app) {
            this.id = id;
            this.name = name;
            this.kind = kind;
            this.app = app;
        }
    }

    /** What the hero and backdrop show. */
    private static final class Hero {
        String kicker = "", title = "", meta = "", synopsis = "", backdrop, card, cast = "";
        Bitmap badge;
        Catalog.Title title_;
    }

    private enum Row { TOP, APPS, ACTIONS, NEW, RANDOM, SIDE, CONT, LIST, SMART, NOWP, NOTHING }   // NOTHING: the covers' page when there are none yet   // LIST: My Watchlist, under Continue   // CONT, NOWP: the neon glass look only

    private static final class Action {
        final String label, kind;   // kind: play, trailer, info, open, allapps, inputs, discover
        final boolean primary;

        Action(String label, String kind, boolean primary) {
            this.label = label;
            this.kind = kind;
            this.primary = primary;
        }
    }

    // ---- state -----------------------------------------------------------------------------------

    // Existing PIN policies refer to this preference key.
    private static final String SOURCE_SETTING = "tmdbkey";
    private Listener listener;
    private final SharedPreferences prefs;
    private final ArtBackdrop art;
    private GlassKit kit;
    private float k = 1;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Work.pool(2);
    // #98: the Settings "Refresh library" row is refreshing — its value says so until done.
    private final RefreshCore.Feedback refreshFeedback = RefreshCore.Feedback.SHARED;   // #133: one app-wide refresh flag

    private final List<Apps.App> apps = new ArrayList<>();
    private final List<Item> items = new ArrayList<>();
    private final List<Catalog.Title> fresh = new ArrayList<>();   // new this week
    private final java.util.EnumMap<SmartShelves.Shelf,List<Catalog.Title>> smart = new java.util.EnumMap<>(SmartShelves.Shelf.class);
    private int smartPage, smartAt;
    private boolean smartLoading;
    private long smartVersion = -1, smartRestrictions = -1, smartHistory = -1, smartDismissed = -1;
    private IptvAccount smartAccount;
    private long loadedHistory = -1, loadedDismissed = -1;
    private boolean syncingSuggestions;
    private boolean freshLoading, freshFailed;
    private long freshLoadedAt, catalogVersion = -1;
    private volatile String sourceAsked = "";   // what the top picture was loading for
    private final Map<String, Bitmap> freshCards = new HashMap<>();

    private Row row = Row.APPS;
    private int topSel = 5, actSel, randSel;   // the top bar starts on the Discover tab
    
    // and Settings. topSel holds one of these numbers.
    private static final int T_CUSTOMIZE = 0, T_WIFI = 1, T_SETTINGS = 2, T_SEARCH = 3, T_HOME = 4, T_DISCOVER = 5,
            T_MUST = 6, T_MOVIES = 7, T_MUSIC = 8, T_MIC = 9;
    private static final int[] TOP_ORDER = {T_HOME, T_DISCOVER, T_MUST, T_MOVIES, T_MUSIC, T_SEARCH, T_MIC, T_CUSTOMIZE, T_WIFI, T_SETTINGS};
    private static final int[] TABS = {R.string.tab_home, R.string.discover, R.string.must_watch, R.string.my_movies,
            R.string.my_music};
    private static int carouselPos;      // remembered across the activity being recreated
    private int freshPos;
    private float carFrom, carTo, shiftFrom, shiftTo;
    private long carStart, freshStart, sweepStart, rowChanged, lastInput = SystemClock.uptimeMillis();
    private final List<Action> actions = new ArrayList<>();

    private Hero hero = new Hero(), oldHero;
    private long heroChanged;
    private StaticLayout titleLayout, metaLayout, castLayout, synopsisLayout;

    // Overlays.
    private GlassSheet sheet;

    /** The Search screen. */
    void askSearch() {
        listener.onSearchKeys();
    }

    /** The top bar's microphone (#50): voice search straight away, the dialog if it cannot listen. */
    void askVoiceSearch() {
        listener.onVoiceSearch();
    }

    private boolean allAppsOpen;
    private int allSel, allPage;
    private float allT;
    private Catalog.Title info;
    private int infoSel;
    private float infoT;
    private List<Inputs.Source> inputs;
    private int inputSel;
    private boolean online = true;

    // Drawing.
    private final Camera camera = new Camera();
    private final Matrix matrix = new Matrix();
    private final Paint bmp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint discBmp = new Paint(Paint.FILTER_BITMAP_FLAG);   // #119: reused per draw, no allocation in the tile draw path
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tint = new Paint(Paint.FILTER_BITMAP_FLAG), sweep = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint floor = new Paint(Paint.ANTI_ALIAS_FLAG), fadeEdge = new Paint();
    private final RectF tmp = new RectF(), tmp2 = new RectF();
    private final Path clip = new Path();
    private Paint timeP, ampmP, dateP, kickerP, metaP, chipP, pillP, pillDarkP, labelP, counterP, tileTitleP, tileSubP,
            gridP, infoTitleP, infoMetaP, msgP;
    private TextPaint heroTitleP, heroMetaP, synopsisP, infoBodyP;
    private Bitmap wifiIcon, gearIcon, slidersIcon, iconGlow, playGlyph, shuffleGlyph;
    
    private final int tileCount = 4;
    private boolean driveIn;   // a pen drive is plugged in
    private Bitmap[] tiles = new Bitmap[5];
    private final TextSprite timeText = new TextSprite(), ampmText = new TextSprite(), dateText = new TextSprite();
    // #120 (pass 9): clock time, AM/PM and date all follow the one app locale (Lang.dates);
    // time alone used the TV locale while AM/PM was forced English.
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("h:mm", Lang.dates());
    private final SimpleDateFormat ampmFmt = new SimpleDateFormat("a", Lang.dates());
    private SimpleDateFormat dateFmt = new SimpleDateFormat(Lang.datePattern(), Lang.dates());

    /** The date format, following the streaming country (it can change in Customize). */
    private SimpleDateFormat dateFormat() {
        if (!dateFmt.toPattern().equals(Lang.datePattern())) dateFmt = new SimpleDateFormat(Lang.datePattern(), Lang.dates());
        return dateFmt;
    }

    private boolean running, scheduled, longPressed, idlePaused;
    private int vsyncs;
    private long paceLast;
    private int paceFrames, paceLate;
    private boolean paceSlow;
    private long lastFrame;

    public HomeView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setDefaultFocusHighlightEnabled(false);
        prefs = context.getSharedPreferences("home", Context.MODE_PRIVATE);
        art = new ArtBackdrop(context);
        ImageCache.init(context);
        edge.setStyle(Paint.Style.STROKE);
        edge.setColor(Color.WHITE);
        tint.setColor(Color.WHITE);
    }

    void setListener(Listener l) {
        listener = l;
    }

    void setOnline(boolean on) {
        boolean back = on && !online;
        online = on;
        if (running && on) refresh(back && freshFailed);
        invalidate();              // called every minute: keeps the clock right while idle-paused
    }

    /** Installed apps changed (or Home resumed): rebuild the carousel and load what is missing. */
    private long restrictionsVersion = -1;
    private IptvAccount shownAccount;
    void setApps(List<Apps.App> all) {
        long revision = Access.version(getContext());
        IptvAccount current = IptvAccount.get(getContext());
        if (revision != restrictionsVersion || current != shownAccount) {
            restrictionsVersion = revision; shownAccount = current; freshLoadedAt = 0;
            fresh.clear(); freshCards.clear(); myListAt = 0;
            smart.clear(); smartVersion = -1; smartPage = smartAt = 0;
            synchronized (heroEnrichTried) { heroEnrichTried.clear(); }
            if (row == Row.SMART) changeRow(Row.APPS);
            ensureSpotlight();
            for (Item item : items) if (item.kind == DISCOVER) item.feature = null;
        }
        apps.clear();
        for (Apps.App app : all) if (!Access.hidden(getContext(),"app/"+app.pkg)) apps.add(app);
        if (getWidth() > 0) {
            buildItems();
            refresh(false);
        }
    }

    // ---- lifecycle -------------------------------------------------------------------------------

    void setRunning(boolean run) {
        running = run;
        if (run) {
            lastInput = SystemClock.uptimeMillis();
            idlePaused = false;
            schedule();
            findContinue();   // the film to continue may have changed while away
            // #96: re-entering Home reshuffles the loaded suggestions even inside the
            // chart retry window (ensureSpotlight's load below still fetches when due).
            if (spotActive()) {
                List<Catalog.Title> remixed = Spotlight.reshuffle(spotlightFeed.cards,
                        new java.util.Random(System.nanoTime()));
                if (!remixed.isEmpty()) {
                    spotlightFeed = new Spotlight.Feed(remixed, java.util.Collections.emptyList());
                    posSel = 0;
                    featSel = 0;
                }
            }
            syncSuggestionStamps();
            ensureSpotlight();
            refreshSmart();
        }
    }

    /** Leaving Home: release the large images; they come back from the disk cache. */
    void releaseImages() {
        art.release();
        freshCards.clear();
        ImageCache.releaseMemory();
        hero.backdrop = null;
    }

    private void schedule() {
        if (!scheduled && running) {
            scheduled = true;
            lastFrame = 0;
            Choreographer.getInstance().postFrameCallback(this);
        }
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        scheduled = false;
        if (!running) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastInput > Theme.IDLE_PAUSE_MS) {   // idle: freeze until a key is pressed
            idlePaused = true;
            return;
        }
        // Every frame (60 a second) on a TV that keeps up; every other one in Lite, or once this TV has shown it can't:
        // a steady 30 looks smoother than a 60 that keeps missing.
        boolean mv = moving(now);
        if (!Lite.on && !paceSlow) {
            if (mv && paceLast != 0) {
                paceFrames++;
                if (frameTimeNanos - paceLast > 25_000_000L) paceLate++;
                if (paceFrames >= 90) {
                    if (paceLate * 100 > paceFrames * 15) paceSlow = true;
                    paceFrames = paceLate = 0;
                }
            }
            paceLast = mv ? frameTimeNanos : 0;
        }
        if (!Lite.on && !paceSlow || ++vsyncs % 2 == 0) {
            step(now);
            if (mv) invalidate();   // the neon glass look otherwise redraws on its own, gentler timer (glassHome)
        }
        scheduled = true;
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(fadeTick);   // #83: no driven frames off-window; glassHome restarts one on return if a fade is still running
        running = false;
    }

    private void step(long now) {
        art.step(now);
        overlayTimers(now);
        updateHero(now);
    }

    private void overlayTimers(long now) {
        float dt = lastFrame == 0 ? 0 : (now - lastFrame) / (float) Theme.FADE_MS;
        lastFrame = now;
        allT = approach(allT, allAppsOpen ? 1 : 0, dt);
        infoT = approach(infoT, info != null ? 1 : 0, dt);
        if (sheet != null) {
            sheet.t = approach(sheet.t, sheet.open ? 1 : 0, dt);
            if (!sheet.open && sheet.t == 0) sheet = null;
        }
    }

    private static float approach(float v, float target, float by) {
        return v + Math.signum(target - v) * Math.min(Math.abs(target - v), by);
    }

    private boolean noOverlay() {
        return sheet == null && !allAppsOpen && info == null && inputs == null && listAll == 0;
    }

    // ---- data ------------------------------------------------------------------------------------

    private List<String> order() {
        String v = prefs.getString("carousel", null);
        if (v != null && !prefs.getBoolean("discover_tab", false)) {   // once: Discover moved from the carousel to a tab
            v = ("," + v + ",").replace(",discover,", ",").replaceAll("^,|,$", "");
            prefs.edit().putString("carousel", v).putBoolean("discover_tab", true).apply();
        }
        List<String> out = parseCarouselOrder(v);
        if (out.isEmpty()) return new ArrayList<>(Arrays.asList("IN".equals(Style.country()) ? DEFAULT_ORDER : DEFAULT_ORDER_WEST));   // #140: an order that parses to nothing (the migration above strips a lone "discover" to "") falls back to the defaults — the picker reads the list's last tile, and no legitimately empty order exists
        return out;
    }

    /** The saved carousel order: its distinct non-empty tile ids, in saved order, stopping at the bound the writers can save — the picker caps tiles at {@link #MAX_ITEMS} and the dock save appends All apps after them, so 11 is every order a writer can write (#144: the dedup used to walk the whole stored string, however long a crafted backup made it; #154: the walk itself now scans commas in place and stops at the bound, instead of materialising every piece of the stored string first). Pure. */
    static List<String> parseCarouselOrder(String v) {
        List<String> out = new ArrayList<>();
        if (v == null) return out;
        int at = 0;
        while (at <= v.length() && out.size() < MAX_ITEMS + 1) {
            int comma = v.indexOf(',', at);
            String s = v.substring(at, comma >= 0 ? comma : v.length());
            if (!s.isEmpty() && !out.contains(s)) out.add(s);
            if (comma < 0) break;
            at = comma + 1;
        }
        return out;
    }

    private void saveOrder(List<String> ids) {
        prefs.edit().putString("carousel", TextUtils.join(",", ids)).apply();
    }

    private void buildItems() {
        Map<String, Item> old = new HashMap<>();
        for (Item it : items) old.put(it.id, it);
        items.clear();
        for (String id : order()) {
            Item it = old.get(id);
            if (it == null) it = makeItem(id);
            if (it != null) items.add(it);
        }
        if (items.isEmpty()) items.add(makeItem("allapps"));
        for (Item it : items) if (it.card == null) renderCard(it);
        carouselPos = Math.floorMod(carouselPos, items.size());
        carFrom = carTo = carouselPos;
        buildActions();
    }

    @Nullable
    private Item makeItem(String id) {
        Context c = getContext();
        if ("discover".equals(id)) return new Item(id, c.getString(R.string.discover), DISCOVER, null);
        if ("allapps".equals(id)) return new Item(id, c.getString(R.string.all_apps), ALL_APPS, null);
        if ("inputs".equals(id)) return new Item(id, c.getString(R.string.inputs), INPUTS, null);
        Apps.App app = null;
        for (Apps.App a : apps) if (a.pkg.equals(id)) app = a;
        if (app == null) return null;   // not installed (any more)
        return new Item(id,app.label,APP,app);
    }

    /** Loads each item's featured title or video, and New this week. force: reload even fresh data. */
    void refresh(boolean force) {
        if (Access.hidden(getContext(),"featured") || IptvAccount.get(getContext()) == null || freshLoading) return;
        String source = topSource(getContext());
        long currentVersion = Iptv.changes.get();
        if (!force && currentVersion == catalogVersion && source.equals(sourceAsked)
                && System.currentTimeMillis()-freshLoadedAt < Iptv.FRESH_MS) return;
        freshLoading = true;
        sourceAsked = source;
        IptvAccount requested = IptvAccount.get(getContext());
        long revision = Access.version(getContext());
        work.execute(() -> {
            List<Catalog.Title> list = null;
            long loaded = 0;
            long epoch = currentVersion;
            try {
                Iptv db = Iptv.get(getContext());
                if (db.account != requested) throw new java.io.IOException();
                String shelf = "home-" + source;
                String signature = ShelfSnapshot.signature(db);
                ShelfSnapshot saved = ShelfSnapshot.read(db, shelf, signature);
                List<Catalog.Title> preview = saved == null ? db.localPreview(source,24) : saved.titles;
                if (GuestMode.enabled(getContext())) {
                    // Kid home (#39): the kids watch list first; approved categories only otherwise.
                    List<Catalog.Title> kids = db.kidsWatchList();
                    preview = kids.isEmpty() ? db.localPreview(source,24) : kids;
                } else preview = withDueReminders(db, preview);
                if (!preview.isEmpty()) {
                    list = preview;
                    loaded = saved == null ? 0 : saved.savedAt;
                    final List<Catalog.Title> shownPreview = preview;
                    post(() -> {
                        if (IptvAccount.get(getContext()) == requested && Access.version(getContext()) == revision
                                && source.equals(topSource(getContext())) && fresh.isEmpty()) showFresh(shownPreview);
                    });
                }
                // No catalog refresh on open (#24): the rebuild below reads the
                // stored catalog and shelves as-is; only Refresh data fetches.
                if (force || saved == null || list == null || !saved.fresh()) {
                    List<Catalog.Title> rebuilt;
                    if (GuestMode.enabled(getContext())) {
                        List<Catalog.Title> kids = db.kidsWatchList();   // #112: resolved once, not twice
                        rebuilt = kids.isEmpty() ? db.localPreview(source,24) : kids;
                    } else rebuilt = withDueReminders(db, db.featured(source, 24));
                    if (!rebuilt.isEmpty() || list == null) {
                        list = rebuilt;
                        loaded = System.currentTimeMillis();
                        String after = ShelfSnapshot.signature(db);
                        // First import changes the generation; later refreshes invalidate older snapshots.
                        if (signature.equals(after) || saved == null) ShelfSnapshot.save(db,shelf,after,list);
                    }
                }
            } catch (java.io.IOException ignored) { }
            final long date = loaded, version = epoch;
            final List<Catalog.Title> got = list;
            post(() -> {
                freshLoading = false;
                if (requested != IptvAccount.get(getContext()) || revision != Access.version(getContext())) { refresh(true); return; }
                freshFailed = got == null;
                if (got != null) {
                    freshLoadedAt = date;
                    catalogVersion = version;
                    if (!sameTitles(got,fresh)) showFresh(got);
                }
                if (!source.equals(topSource(getContext()))) refresh(true);
                invalidate();
            });
        });
    }
    /** Due reminders lead the fresh shelf (#42): arrived titles the owner asked to be told about. */
    private List<Catalog.Title> withDueReminders(Iptv db, List<Catalog.Title> base) {
        if (base == null) base = new ArrayList<>();
        List<Catalog.Title> due = AvailabilityList.dueReminderTitles(getContext(), db);
        if (due.isEmpty()) return base;
        java.util.Set<String> seen = new java.util.HashSet<>();
        List<Catalog.Title> out = new ArrayList<>();
        for (Catalog.Title t : due) if (seen.add(t.key())) out.add(t);
        for (Catalog.Title t : base) if (seen.add(t.key())) out.add(t);
        return out.size() > 24 ? new ArrayList<>(out.subList(0, 24)) : out;
    }

    /** An independent local-only load: never lets featured-source access gate the shelves. */
    private void refreshSmart() {
        if (GuestMode.enabled(getContext())) { smart.clear(); smartVersion = -1; smartHistory = smartDismissed = -1; if (row == Row.SMART) changeRow(Row.APPS); return; }
        IptvAccount requested = IptvAccount.get(getContext());
        long version = Iptv.changes.get(), revision = Access.version(getContext());
        long history = IptvProgress.historyVersion.get(), hidden = NotInterested.revision();
        if (requested == null) { smart.clear(); smartVersion = -1; smartHistory = smartDismissed = -1; if (row == Row.SMART) changeRow(Row.APPS); return; }
        if (smartAccount != requested || smartRestrictions != revision) {
            smart.clear(); smartPage = smartAt = 0;
            if (row == Row.SMART) changeRow(Row.APPS);
        }
        if (smartLoading || smartAccount == requested && smartVersion == version && smartRestrictions == revision
                && smartHistory == history && smartDismissed == hidden) return;
        smartLoading = true;
        work.execute(() -> {
            java.util.EnumMap<SmartShelves.Shelf,List<Catalog.Title>> result = null;
            try {
                Iptv db = Iptv.get(getContext());
                if (db.account == requested) result = db.smartShelves();
            } catch (Exception ignored) { }
            final java.util.EnumMap<SmartShelves.Shelf,List<Catalog.Title>> got = result;
            post(() -> {
                smartLoading = false;
                if (requested != IptvAccount.get(getContext()) || revision != Access.version(getContext())
                        || version != Iptv.changes.get() || history != IptvProgress.historyVersion.get()
                        || hidden != NotInterested.revision()) { refreshSmart(); return; }
                if (got != null) {
                    smart.clear();
                    // Local removals must not mutate Discover's cached lists.
                    got.forEach((key, list) -> smart.put(key, new ArrayList<>(list)));
                    smartAccount = requested; smartVersion = version; smartRestrictions = revision;
                    smartHistory = history; smartDismissed = hidden;
                    SmartShelves.Shelf current = smartShelf();
                    if (current == null) { if (row == Row.SMART) changeRow(Row.APPS); }
                    else {
                        List<Catalog.Title> items = smart.get(current);
                        smartAt = Math.max(0, Math.min(smartAt, items.size() - 1));
                    }
                }
                invalidate();
            });
        });
    }
    /** A clamped smart-page index; zero when there are no pages (pure). */
    static int clampSmartPage(int page, int pages) {
        return pages <= 0 ? 0 : Math.max(0, Math.min(page, pages - 1));
    }
    private List<SmartShelves.Shelf> smartPages() {
        List<SmartShelves.Shelf> pages = new ArrayList<>();
        for (SmartShelves.Shelf shelf : SmartShelves.Shelf.values())
            if (smart.get(shelf) != null && !smart.get(shelf).isEmpty()) pages.add(shelf);
        return pages;
    }
    @Nullable
    private SmartShelves.Shelf smartShelf() {
        List<SmartShelves.Shelf> pages = smartPages();
        if (pages.isEmpty()) { smartPage = 0; smartAt = 0; return null; }
        smartPage = clampSmartPage(smartPage, pages.size());
        return pages.get(smartPage);
    }
    private List<Catalog.Title> smartItems() {
        SmartShelves.Shelf current = smartShelf();
        return current == null ? java.util.Collections.emptyList() : smart.get(current);
    }
    private Catalog.Title smartTitle() {
        List<Catalog.Title> titles = smartItems();
        return titles.isEmpty() ? null : titles.get(Math.max(0,Math.min(smartAt,titles.size()-1)));
    }
    private Cont smartCard(Catalog.Title title) {
        Cont card = new Cont(); card.title = title.title; card.poster = title.poster();
        card.image = title.backdropCard(); card.rating = title.rating; card.app = L10n.t(Iptv.label(title.type));
        card.titleRef = title;
        return card;
    }

    // ---- lock marks on Home cards (.30, #56 follow-up) -------------------------------------------
    // A card carries 🔒 when the item, its whole category, or a containing list (watchlist /
    // My Channels) is locked — the same effective lock the playback gate enforces, read here
    // only to draw. Marks are on the title text (or the hero meta line), never a tooltip.

    private String lockSuffix(boolean locked) { return locked ? " 🔒" : ""; }

    private boolean titleLocked(Catalog.Title t) {
        return t != null && Access.effectivelyLocked(getContext(), t);
    }

    private boolean entryLocked(Library.Entry e) {
        return e != null && Access.effectivelyLocked(getContext(), e.scope, e.type, e.streamId, e.group, e.groupName);
    }

    private boolean contLocked(Cont ct) {
        if (ct == null) return false;
        if (ct.stream != null) {
            IptvProgress p = ct.stream;
            String kind = p.seriesId > 0 ? Iptv.SERIES : ("series".equals(p.kind) ? Iptv.SERIES : p.kind);
            int id = p.seriesId > 0 ? p.seriesId : p.id;
            return Access.effectivelyLocked(getContext(), p.scope, kind, id, p.category, "");
        }
        return titleLocked(ct.titleRef);
    }

    static final String[] TOP_SOURCES = {"popular","new","random"};
    static String topSource(Context c) {
        String s = c.getSharedPreferences("home",0).getString("top_source","popular");
        return Arrays.asList(TOP_SOURCES).contains(s) ? s : "popular";
    }
    static String topSourceName(String s) {
        return s.equals("new") ? "Recently added" : s.equals("random") ? "Surprise me" : "Trending";
    }

    private static boolean sameTitles(List<Catalog.Title> a, List<Catalog.Title> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            Catalog.Title item = a.get(i), previous = b.get(i);
            if (!item.key().equals(previous.key()) || item.backdropLarge() != null &&
                    !TextUtils.equals(item.backdropLarge(),previous.backdropLarge())) return false;
        }
        return true;
    }

    /** A loaded hero list as it may be shown now: no dismissed or watched title (#192). */
    private List<Catalog.Title> withoutDismissed(List<Catalog.Title> in) {
        if (in == null) return in;
        IptvAccount a = IptvAccount.get(getContext());
        if (a == null) return in;
        Context c = getContext();
        return Services.rankedSuggestions(in, Services.watchedKeys(c, a.scope),
                NotInterested.keys(c), NotInterested.tmdbKeys(c), null, null, null, null);
    }

    private void showFresh(List<Catalog.Title> got) {
        got = withoutDismissed(got);   // #192: a stored/fallback hero list leaves dismissed titles out on read
        fresh.clear();
        fresh.addAll(got);
        for (Item item : items) {
            if (item.kind == DISCOVER) item.feature = got.isEmpty() ? null : got.get(0);
        }
        if (!Access.hasPin(getContext())) TvTownDream.keepPictures(getContext(),got);
        freshCards.clear();
        freshPos = Math.max(0, Math.min(freshPos, fresh.size() - 1));
        shiftFrom = shiftTo = freshShift(freshPos);
        invalidate();
    }

    /**
     * The hero's one-title enrichment (#69): the title actually displayed by the
     * hero (the featured title, or the focused Continue card's title) goes
     * through the existing per-title path ({@link Catalog#details}) exactly
     * once per process — never a row, never in the background while browsing.
     * Everything else on Home still renders from stored data. A locked title
     * is never enriched for the hero, so the hero cannot reveal its details.
     */
    private final java.util.Set<String> heroEnrichTried = new java.util.HashSet<>();

    private void ensureDetails(Catalog.Title t) {
        if (t == null || t.detailed || Iptv.LIVE.equals(t.type)) return;
        synchronized (heroEnrichTried) {
            if (heroEnrichTried.contains(t.key())) return;
        }
        if (titleLocked(t)) return;
        synchronized (heroEnrichTried) {
            if (!heroEnrichTried.add(t.key())) return;
        }
        Context ctx = getContext().getApplicationContext();
        work.execute(() -> {
            try { Catalog.details(ctx, t); } catch (RuntimeException ignored) { }
            post(() -> { imageArrived(); invalidate(); });
        });
    }

    // ---- hero ------------------------------------------------------------------------------------

    @Nullable
    private Item front() {
        return items.isEmpty() ? null : items.get(Math.floorMod(Math.round(carTo), items.size()));
    }

    @Nullable
    private Catalog.Title freshCentre() {
        return fresh.isEmpty() ? null : fresh.get(Math.max(0, Math.min(freshPos, fresh.size() - 1)));
    }

    /** Recomputes what the hero shows; cross-fades the text and the backdrop when it changes. */
    private void updateHero(long now) {
        Hero h = new Hero();
        Context c = getContext();
        if (row == Row.NEW && freshCentre() != null) {
            Catalog.Title t = freshCentre();
            ensureDetails(t);
            fill(h, t, c.getString(R.string.kicker_new_on, "IPTV").toUpperCase(Locale.ROOT),
                    null);
        } else {
            Item it = front();
            if (it != null) {
                h.badge = it.disc;
                if (it.feature != null) {
                    ensureDetails(it.feature);   // #72: the classic hero enriches its displayed title once, as the glass path does (guarded inside; a locked title never enriches)
                    String kicker = it.kind == DISCOVER ? c.getString(R.string.kicker_trending)
                            : c.getString(R.string.kicker_popular_on, it.name);
                    fill(h, it.feature, kicker.toUpperCase(Locale.ROOT), it.disc);
                } else {
                    h.kicker = it.kind == APP ? c.getString(R.string.kicker_open).toUpperCase(Locale.ROOT) : "";
                    h.title = it.name;
                    h.synopsis = it.kind == ALL_APPS ? c.getString(R.string.hero_all_apps, apps.size())
                            : it.kind == INPUTS ? c.getString(R.string.hero_inputs)
                            : it.loading ? c.getString(R.string.loading)
                            : !online ? c.getString(R.string.hero_offline) : "";
                }
            }
        }
        if (!same(h, hero)) {
            oldHero = hero;
            hero = h;
            heroChanged = now;
            layoutHeroText();
               // the neon glass look has its own wallpaper
        }
    }

    private void fill(Hero h, Catalog.Title t, String kicker, @Nullable Bitmap badge) {
        h.kicker = kicker;
        h.badge = badge;
        h.title = t.title;
        String rating = MediaRating.label(t.rating);
        String meta = t.meta();
        h.meta = rating == null || meta.contains(rating) ? meta : meta.isEmpty() ? rating : meta + " · " + rating;
        boolean locked = titleLocked(t);   // #69: a locked title's story and cast never reach the hero
        h.synopsis = locked ? "" : t.overview;
        h.cast = HeroLayout.heroCast(t, locked, 5);
        h.backdrop = t.heroBackdrop();   // #76: distinct wide art only (or the blurred-poster treatment); never the poster
        h.card = t.heroCardArt(cardNeedPx());   // #76: the card is the sharp poster, a different image from the background
        h.title_ = t;
    }

    private static boolean same(Hero a, Hero b) {
        return TextUtils.equals(a.title, b.title) && TextUtils.equals(a.meta, b.meta) && TextUtils.equals(a.kicker, b.kicker)
                && TextUtils.equals(a.backdrop, b.backdrop) && TextUtils.equals(a.card, b.card)
                && TextUtils.equals(a.synopsis, b.synopsis) && TextUtils.equals(a.cast, b.cast);
    }

    @Nullable

    private void layoutHeroText() {
        if (heroTitleP == null || heroMetaP == null) return;
        int w = Math.round(820 * k);
        String t = hero.title == null ? "" : hero.title;
        titleLayout = StaticLayout.Builder.obtain(t, 0, t.length(), heroTitleP, w).setMaxLines(2)
                .setEllipsize(TextUtils.TruncateAt.END).setLineSpacing(0, 0.95f).build();
        String s = hero.synopsis == null ? "" : hero.synopsis;
        // #82: meta and cast wrap to as many lines as they need, never ellipsized.
        String m = hero.meta == null ? "" : hero.meta;
        metaLayout = wrapSl(m, heroMetaP, w);
        String castText = TextUtils.isEmpty(hero.cast) ? "" : L10n.t("Cast") + ": " + hero.cast;
        castLayout = wrapSl(castText, heroMetaP, w);
        // #75/#82: the synopsis is laid out whole; only a block whose measured bottom would pass
        // the row limit shortens, line by line inside its own area; meta and cast stay complete.
        int widthPx = Math.round(700 * k);
        synopsisLayout = storySl(s, synopsisP, widthPx, 0);
        int lines = s.isEmpty() ? 0 : synopsisLayout.getLineCount();
        while (lines > 0 && HeroLayout.classicTextBottom(titleLayout.getHeight() / k, m.isEmpty() ? 0 : metaLayout.getHeight() / k,
                synopsisLayout.getHeight() / k, true, castLayout.getHeight() / k, !castText.isEmpty())
                > HeroLayout.TEXT_BOTTOM_LIMIT) {
            lines--;
            synopsisLayout = lines == 0 ? storySl("", synopsisP, widthPx, 1)
                    : storySl(wholeWords(s, synopsisP, widthPx, lines), synopsisP, widthPx, lines);
        }
    }

    // ---- layout ----------------------------------------------------------------------------------

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        k = w / 1920f;
        art.setSize(w, h);
        kit = new GlassKit(getContext(), art, k);
        timeP = kit.font(53, 400);
        ampmP = kit.font(20, 500);
        dateP = kit.font(18, 500);
        kickerP = kit.font(19, 600);   // #120: letter spacing is set per draw (NoirKit.spacedFor)
        heroTitleP = new TextPaint(kit.font(60, 700));
        metaP = kit.font(22, 500);
        heroMetaP = new TextPaint(metaP);   // the classic hero's meta/cast layouts share this paint, so its fade alpha applies
        synopsisP = new TextPaint(kit.font(25, 400));
        chipP = kit.font(17, 500);
        pillP = kit.font(22, 600);
        pillDarkP = kit.font(22, 700);
        pillDarkP.setColor(Theme.INK);
        pillDarkP.clearShadowLayer();
        labelP = kit.font(17, 600);   // #120: spacing per draw (NoirKit.spacedFor)
        counterP = kit.font(17, 600);
        tileTitleP = kit.font(26, 700);
        tileSubP = kit.font(18, 400);
        gridP = kit.font(18, 500);
        infoTitleP = kit.font(44, 700);
        infoMetaP = kit.font(21, 500);
        infoBodyP = new TextPaint(kit.font(25, 400));
        msgP = kit.font(22, 500);
        float s = 31 * k, sw = Math.max(1.3f, 2f * k);
        wifiIcon = WheelArt.symbol(WheelArt.Glyph.WIFI, s, sw, 3 * k);
        gearIcon = WheelArt.symbol(WheelArt.Glyph.GEAR, s, sw, 3 * k);
        slidersIcon = WheelArt.symbol(WheelArt.Glyph.SLIDERS, s, sw, 3 * k);
        playGlyph = WheelArt.symbol(WheelArt.Glyph.PLAY, 22 * k, sw, 0);
        shuffleGlyph = WheelArt.symbol(WheelArt.Glyph.SHUFFLE, 20 * k, Math.max(1.2f, 1.6f * k), 0);
        iconGlow = WheelArt.circleShadow(30 * k, 10 * k);
        fadeEdge.setShader(null);
        noirPaints();   // after the Classic fonts: the title and summary in Fraunces
        renderTiles();
        layoutHeroText();
        buildItems();
        refresh(false);
        if (!prefs.getBoolean("welcomed", false) && sheet == null) post(this::openWelcome);
    }

    // Geometry, in design pixels.
    private static final float CAR_X = 1440, CAR_Y = 312, CARD_W = 240, CARD_H = 285;
    private static final float ACT_Y = 526;
    private static final float NEW_TOP = 610, NEW_H = 312, NEW_W = 360, NEW_HGT = 203, NEW_GAP = 24;
    private static final float RAND_TOP = 944, RAND_H = 100;

    // ---- pre-rendered art ------------------------------------------------------------------------

    /** A clear glass card: app icon in a circle, its name and OPEN. A reflection too, in Full. */
    private void renderCard(Item it) {
        int w = Math.round(CARD_W * k), h = Math.round(CARD_H * k), d = Math.round(112 * k);
        Bitmap disc;
        switch (it.kind) {
            case DISCOVER:
                disc = WheelArt.glyphDisc(WheelArt.Glyph.TELESCOPE, d, 0xFFFFB347, 0xFFF06A2A);
                break;
            case ALL_APPS:
                disc = WheelArt.glyphDisc(WheelArt.Glyph.GRID, d, 0xFF8A919E, 0xFF5B616D);
                break;
            case INPUTS:
                disc = WheelArt.glyphDisc(WheelArt.Glyph.TV, d, 0xFF8A919E, 0xFF5B616D);
                break;
            default: {
                Drawable icon = Apps.hiResIcon(getContext(), it.app.component);
                disc = WheelArt.iconDisc(icon, d);
                if (WheelArt.flat(disc) && it.app.icon != null) disc = WheelArt.circleCrop(it.app.icon, d);
            }
        }
        it.disc = disc;
        it.color = WheelArt.mainColor(disc);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        float r = Theme.RADIUS_CARD * k;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, h, new int[]{0x38FFFFFF, 0x1AFFFFFF, 0x24FFFFFF}, null, Shader.TileMode.CLAMP));
        c.drawRoundRect(0, 0, w, h, r, r, p);
        p.setShader(null);
        p.setColor(0x660B0B0D);
        c.drawRoundRect(0, 0, w, h, r, r, p);
        p.setColor(0x24FFFFFF);
        c.drawRoundRect(0, 0, w, h, r, r, p);
        Paint e = new Paint(Paint.ANTI_ALIAS_FLAG);
        e.setStyle(Paint.Style.STROKE);
        e.setStrokeWidth(1);
        e.setColor(Color.argb(Math.round(255 * Theme.EDGE), 255, 255, 255));
        c.drawRoundRect(0.5f, 0.5f, w - 0.5f, h - 0.5f, r, r, e);
        e.setStrokeWidth(Math.max(1f, 2 * k));
        e.setShader(new LinearGradient(0, 0, w * 0.6f, h * 0.5f, Color.argb(Math.round(255 * Theme.HIGHLIGHT), 255, 255, 255),
                0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawRoundRect(1.5f, 1.5f, w - 1.5f, h - 1.5f, r, r, e);
        // Icon in a circle with a soft ring.
        float cx = w / 2f, cy = 98 * k;
        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setShader(new RadialGradient(cx, cy, d * 0.85f, new int[]{(it.color & 0xFFFFFF) | 0x66000000, it.color & 0xFFFFFF},
                null, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, d * 0.85f, glow);
        c.drawBitmap(disc, cx - d / 2f, cy - d / 2f, discBmp);
        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(Math.max(1f, 2 * k));
        ring.setColor(0x8CFFFFFF);
        c.drawCircle(cx, cy, d / 2f, ring);
        Paint name = kit.font(26, 600);
        name.setTextAlign(Paint.Align.CENTER);
        c.drawText(TextUtils.ellipsize(it.name, new TextPaint(name), w - 28 * k, TextUtils.TruncateAt.END).toString(), cx, 206 * k, name);
        Paint open = kit.font(15, 600);
        String openCaps = getContext().getString(R.string.open_caps);
        open.setLetterSpacing(NoirKit.spacedFor(openCaps, 0.35f));   // #120
        open.setTextAlign(Paint.Align.CENTER);
        open.setAlpha(190);
        c.drawText(openCaps, cx, 244 * k, open);
        it.card = b;
        it.reflection = reflect(b);
    }

    /** The card upside down, fading out: drawn under the front card. */
    private static Bitmap reflect(Bitmap src) {
        int w = src.getWidth(), h = Math.round(src.getHeight() * 0.45f);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Matrix m = new Matrix();
        m.setScale(1, -1);
        m.postTranslate(0, src.getHeight());
        c.drawBitmap(src, m, null);
        Paint mask = new Paint();
        mask.setShader(new LinearGradient(0, 0, 0, h, 0x55FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        mask.setXfermode(new android.graphics.PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        c.drawRect(0, 0, w, h, mask);
        return b;
    }

    /**
     * The tiles' content: gradient icon circle, title, subtitle and a shuffle circle.
     * #132: the classic tiles now carry the glass dock tiles' own words and glyphs
     * ({@link #TILE_TEXT}/{@link #TILE_GLYPH}) — Live TV, Movies, Series, Discover,
     * the sections OK actually opens. They previously read Random Movie / Random
     * Series / Random Music / Extras, stale labels from before the tiles became
     * section shortcuts, so every classic tile promised a destination it did not open.
     */
    private void renderTiles() {
        String[][] text = TILE_TEXT;
        int[][] colours = {{Theme.AMBER_A, Theme.AMBER_B}, {Theme.VIOLET_A, Theme.VIOLET_B}, {Theme.MINT_A, Theme.MINT_B},
                {Theme.ROSE_A, Theme.ROSE_B}};
        WheelArt.Glyph[] glyphs = TILE_GLYPH;
        float tw = tileWidth();
        for (int i = 0; i < tileCount; i++) {
            int w = Math.round(tw), h = Math.round(RAND_H * k);
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            int d = Math.round(64 * k);
            Bitmap disc = WheelArt.glyphDisc(glyphs[i], d, colours[i][0], colours[i][1]);
            c.drawBitmap(disc, 24 * k, (h - d) / 2f, null);
            boolean narrow = tw < 380 * k;   // narrow tiles: no shuffle circle, so the names fit
            float textW = w - (narrow ? 124 : 190) * k;
            c.drawText(TextUtils.ellipsize(text[i][0], new TextPaint(tileTitleP), textW, TextUtils.TruncateAt.END).toString(),
                    108 * k, h / 2f - 2 * k, tileTitleP);
            tileSubP.setAlpha(200);
            c.drawText(TextUtils.ellipsize(text[i][1], new TextPaint(tileSubP), textW, TextUtils.TruncateAt.END).toString(),
                    108 * k, h / 2f + 26 * k, tileSubP);
            tiles[i] = b;
            if (narrow) continue;
            float sx = w - 46 * k, sy = h / 2f, sr = 20 * k;
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(0x33FFFFFF);
            c.drawCircle(sx, sy, sr, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1);
            p.setColor(0x66FFFFFF);
            c.drawCircle(sx, sy, sr, p);
            c.drawBitmap(shuffleGlyph, sx - shuffleGlyph.getWidth() / 2f, sy - shuffleGlyph.getHeight() / 2f, null);
        }
    }

    

    private float tileWidth() {
        return (1920 - 2 * Theme.MARGIN - (tileCount - 1) * 24) * k / tileCount;
    }

    /** A New this week card: backdrop, rounded corners, the NEW chip, the app badge and the title along the bottom. */
    @Nullable
    private Bitmap freshCard(Catalog.Title t) {
        Bitmap c0 = freshCards.get(t.key());
        if (c0 != null) return c0;
        Bitmap img = ImageCache.get(Artwork.sharpen(t.backdropCard(), Math.round(NEW_W * k)), this::invalidate, null, Math.round(NEW_W * k));   // #107/#108: the card at its own width, never a stretched thumbnail
        if (img == null) return null;
        int w = Math.round(NEW_W * k), h = Math.round(NEW_HGT * k);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        Matrix m = new Matrix();
        float s = Math.max((float) w / img.getWidth(), (float) h / img.getHeight());
        m.setScale(s, s);
        m.postTranslate((w - img.getWidth() * s) / 2, (h - img.getHeight() * s) / 2);
        android.graphics.BitmapShader sh = new android.graphics.BitmapShader(img, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        sh.setLocalMatrix(m);
        p.setShader(sh);
        float r = 18 * k;
        c.drawRoundRect(0, 0, w, h, r, r, p);
        Paint shade = new Paint(Paint.ANTI_ALIAS_FLAG);
        shade.setShader(new LinearGradient(0, h * 0.4f, 0, h, 0x000B0B0D, 0xE00B0B0D, Shader.TileMode.CLAMP));
        c.drawRoundRect(0, 0, w, h, r, r, shade);
        Paint name = kit.font(20, 600);
        c.drawText(TextUtils.ellipsize(t.title + lockSuffix(titleLocked(t)), new TextPaint(name), w - 86 * k, TextUtils.TruncateAt.END).toString(),
                16 * k, h - 18 * k, name);
        // NEW chip, top left.
        String chip = getContext().getString(R.string.new_chip, age(t.added != null ? t.added : t.date)).toUpperCase(Locale.ROOT);
        Paint cp = kit.font(14, 600);
        cp.setLetterSpacing(NoirKit.spacedFor(chip, 0.08f));   // #120
        float cw = cp.measureText(chip) + 22 * k, ch = 28 * k;
        RectF cr = new RectF(12 * k, 12 * k, 12 * k + cw, 12 * k + ch);
        Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
        f.setColor(0xB30B0B0D);
        c.drawRoundRect(cr, ch / 2, ch / 2, f);
        f.setStyle(Paint.Style.STROKE);
        f.setStrokeWidth(1);
        f.setColor(0x66FFFFFF);
        c.drawRoundRect(cr, ch / 2, ch / 2, f);
        c.drawText(chip, cr.left + 11 * k, cr.centerY() + 5 * k, cp);
        freshCards.put(t.key(), b);
        return b;
    }

    // ---- drawing ---------------------------------------------------------------------------------

    @Override
    protected void onDraw(Canvas c) {
        drawFrame++;
        Frost.frame(this);   // selections glide (Frost.plate)
        long now = SystemClock.uptimeMillis();
        if (kit != null && nk != null) {
            drawGlass(c, now);
            drawOverlays(c, now);
            return;
        }
        art.draw(c, now);
        if (kit == null) return;
        drawTopBar(c);
        drawHero(c, now);
        drawCarousel(c, now);
        drawActions(c);
        drawFresh(c, now);
        drawTiles(c, now);
        
        drawOverlays(c, now);
    }

    /** Over Home: All apps, More info, Inputs, a sheet, a Random pop-up */
    private void drawOverlays(Canvas c, long now) {
        float overlay = Math.max(Math.max(allT, infoT), Math.max(sheet != null ? sheet.t : 0, 0));
        
        if (inputs != null) drawInputs(c);
        if (allT > 0) drawAllApps(c);
        if (infoT > 0 && info != null) drawInfo(c);
        if (sheet != null && sheet.t > 0) {
            sheet.draw(c, this, now);
        }
        
    }

    // ---- the Noir & Gold look (Customize > Home look; the default) ---------------------------------------
    //
    // The featured title full-bleed, fading into warm black; its name in a large italic serif with a gold line
    // above; the buttons under it (solid gold, bronze outlines); the apps as a row of dark tiles with their icons;
    // New this week as a row of pictures with italic titles and spaced captions; Random as four coloured cards down
    // the right ("Can't decide?"). What is focused sits in a gold double frame.

    private NoirKit nk;
    private final Paint nImg = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Matrix nMatrix = new Matrix();
    private static final float N_HERO = 158, N_APPS = 576, N_TILE = 168, N_TILE_FOCUS = 188, N_GAP = 20, N_NEW = 796,
            N_CARD_W = 326, N_CARD_H = 140, N_CARD_GAP = 22, N_RAND_W = 470, N_RAND_TOP = 210, N_RAND_H = 98, N_RAND_GAP = 14;

    private void noirPaints() {
        nk = new NoirKit(getContext(), k);
        heroTitleP = new TextPaint(nk.serif(92, 600, true, 0xFFFBF6EC));
        synopsisP = new TextPaint(nk.serif(23, 500, false, NoirKit.IVORY_SOFT));
    }

    private float noirButtonsTop, heroY = N_HERO;

    // ---- the Bento board (Noir & Gold's layout) ----------------------------------------------------------
    //
    // Tiles on warm black: the featured title top left (its picture inside the tile, italic title, buttons), New
    // this week top right (the current one large, the next three small), and along the bottom Random as four
    // coloured squares, the apps as tiles filled with their own TV banners (six at a time), and Continue watching

    private void coverImage(Canvas c, @Nullable Bitmap img, RectF r, float rad, int alpha) {
        coverImage(c, img, r, rad, alpha, 0.5f);
    }

    /** As coverImage, with where the crop sits top to bottom (0 keeps the top, 0.5 the middle). */
    private void coverImage(Canvas c, @Nullable Bitmap img, RectF r, float rad, int alpha, float keep) {
        if (img == null) {
            nk.panel(c, r, rad, NoirKit.PANEL);
            return;
        }
        float sc = Math.max(r.width() / img.getWidth(), r.height() / img.getHeight());
        nMatrix.setScale(sc, sc);
        nMatrix.postTranslate(r.centerX() - img.getWidth() * sc / 2, r.top - (img.getHeight() * sc - r.height()) * keep);
        android.graphics.BitmapShader sh = new android.graphics.BitmapShader(img, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        sh.setLocalMatrix(nMatrix);
        nImg.setShader(sh);
        nImg.setAlpha(alpha);
        c.drawRoundRect(r, rad, rad, nImg);
        nImg.setShader(null);
        nImg.setAlpha(255);
    }

    // App banners (the picture apps give TV home screens: their logo on their colour), made once per app.
    private final java.util.Map<String, Bitmap> banners = new java.util.HashMap<>();


    private void setFront(int i) {
        if (items.isEmpty()) return;
        long now = SystemClock.uptimeMillis();
        carFrom = carTo = Math.max(0, Math.min(items.size() - 1, i));
        carStart = now;
        carouselPos = Math.round(carTo);
        buildActions();
    }

    // ---- One picture (Noir & Gold's layout) ---------------------------------------------------------------
    //
    // Two pages over one full-screen picture. Page 1: the featured title (what's popular on the app you're on), its
    // buttons, and Your apps in a row with a golden Can't decide? tile first. Page 2 (Down from the apps): Continue
    // watching and New this week in one row, a thin gold line between; the picture and the title follow the card.

    private static final class Cont {
        IptvProgress stream;
        volatile Catalog.Title titleRef;   // the catalog title this card was built from, when it has one (#56 marks); filled on the work pool (#112)
        double rating;
        String pkg, app, intentUri;   // …something an app says you're in the middle of (Watch Next)
        String title, image, line, overview = "", meta;
        String poster;   // a tall cover, when known (My Watchlist); else found by name for the shelf
        int season, episode;   // the episode in progress, for the hero's "S4 E9" (#69)
        boolean resolvedTried;   // the stored catalog title was looked up already (its details fill the hero)
        long from, at;
        float frac = -1;
    }

    private List<Cont> conts = new ArrayList<>();
    private List<Cont> appSaved = new ArrayList<>();  // what the apps keep in the TV's watchlist (My Watchlist)
    private volatile int filmCount = -1;   
    private boolean contLooking, contAgain;

    void findContinue() {
        List<Cont> list = new ArrayList<>();
        for (IptvProgress p : Access.hidden(getContext(),"resume") ? java.util.Collections.<IptvProgress>emptyList() : IptvProgress.all(getContext())) {
            if(p.ended || p.position<=0 || p.duration>0 && p.position>=p.duration) continue;
            Cont ct = new Cont();
            ct.stream = p;
            ct.rating = p.rating;
            ct.title = p.name;
            ct.poster = p.art.isEmpty() ? null : p.art;
            // The wide card and the hero background take the title's wide art when playback kept one (#70);
            // the tall cover keeps the poster. Before, both showed the poster, cropped and upscaled.
            ct.image = p.backdrop != null && !p.backdrop.isEmpty() ? p.backdrop : ct.poster;
            ct.season = Failover.seasonOf(p);              // #113: name-prefix fallback for older records
            ct.episode = Failover.episodeOf(p);
            ct.line = "IPTV";
            ct.app = ct.meta = ct.line;
            ct.pkg = getContext().getPackageName();
            ct.from = p.position;
            ct.at = p.updated;
            ct.frac = p.duration > 0 ? Math.min(1f,p.position/(float)p.duration) : -1;
            list.add(ct);
        }
        conts = list;
        contAt = Math.min(contAt,Math.max(0,list.size()-1));
        contSel = Math.min(contSel,Math.max(0,list.size()-1));
        myListAt = 0;
        invalidate();
    }


    /** The drive's video with this title (VLC names films by their file), or null. */
    @Nullable
    /** OK on a film to continue: it carries on in VLC from where it stopped. */
    /** What you took off Continue watching (hold OK): kept off until it is played again somewhere new. */
    private java.util.Set<String> contHidden() {
        return prefs.getStringSet("cont_hidden", new java.util.HashSet<>());
    }

    private static String contKey(Cont ct) {
        return (ct.pkg == null ? "drive" : ct.pkg) + "|" + (ct.title == null ? "" : ct.title.trim().toLowerCase(Locale.ROOT));
    }


    /** OK on a Continue title: its details, and what can be done with it, as labelled buttons. */
    private Cont contOptionsFor;

    private void openContDetails(Cont ct) { gate("resume",() -> showContDetails(ct)); }
    private void showContDetails(Cont ct) {
        contOptionsFor = ct;
        GlassSheet s = new GlassSheet(kit, ct.title == null ? "" : ct.title, WheelArt.Glyph.PLAY, "contopts");
        s.solo = new ContPane(ct);
        s.popupW = 1440;
        s.soloH = 640;
        s.layout(getWidth(), getHeight(), 1440, 1);
        sheet = s;
        invalidate();
    }

    /** The details pop-up: the cover on the left; the name, app, progress and story; then the buttons, three a row. */
    private final class ContPane implements GlassSheet.Pane {
        final Cont ct;
        final List<String[]> buttons = new ArrayList<>();   // tag, label
        final List<WheelArt.Glyph> glyphs = new ArrayList<>();
        int sel;

        ContPane(Cont ct) {
            this.ct = ct;
            add("resume","Resume",WheelArt.Glyph.PLAY);
            add("start","Start over",WheelArt.Glyph.REDO);
            add("remove","Remove",WheelArt.Glyph.DOWN);
            add("fix","Fix picture",WheelArt.Glyph.SEARCH);   // #108: the repair flow below was unreachable (no entry point) — wired back in
        }

        private void add(String tag, String label, WheelArt.Glyph g) {
            buttons.add(new String[]{tag, label});
            glyphs.add(g);
        }

        @Override
        public boolean key(int code) {
            int cols = 3, n = buttons.size();
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_LEFT: if (sel % cols > 0 || sel == n - 1) sel--; break;   // #108: the lone 4th button still goes left
                case KeyEvent.KEYCODE_DPAD_RIGHT: if (sel % cols < cols - 1 && sel + 1 < n) sel++; break;
                case KeyEvent.KEYCODE_DPAD_UP: if (sel >= cols) sel -= cols; break;
                case KeyEvent.KEYCODE_DPAD_DOWN: sel = Math.min(n - 1, sel + cols >= n && sel / cols == (n - 1) / cols ? sel : sel + cols); break;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                    contOption(buttons.get(sel)[0]);
                    return true;
                default: return false;
            }
            invalidate();
            return true;
        }

        @Override
        public void draw(Canvas c, RectF area, float e, boolean focused) {
            int a = Math.round(255 * e);
            float pad = 48 * k;
            // the cover: its tall poster, else the wide picture cropped, else a card in the app's colours
            float ch = area.height() - 2 * pad, cw = ch * 2 / 3f;
            RectF cover = new RectF(area.left + pad, area.top + pad, area.left + pad + cw, area.top + pad + ch);
            shelfPoster(c, cover, ct);
            float x = cover.right + 56 * k, right = area.right - pad, room = right - x;
            float y = area.top + pad + 46 * k;
            Paint tp = nk.inter(46, 800, -0.015f, Color.WHITE);
            tp.setAlpha(a);
            for (String l : wrapLines(ct.title == null ? "" : ct.title, tp, room, 2)) {
                c.drawText(l, x, y, tp);
                y += 56 * k;
            }
            // the app it is on (in its colour), and where you are
            String app = source(ct);
            int tint = tintFor(ct.pkg != null ? ct.pkg + " " + app : app);
            Paint ap = nk.inter(24, 700, 0.01f, Color.WHITE);
            float aw = ap.measureText(app) + 36 * k, ah = 40 * k, ay = y - 18 * k;
            RectF tag = new RectF(x, ay, x + aw, ay + ah);
            gFill.setShader(null);
            gFill.setColor((tint & 0x00FFFFFF) | 0xCC000000);
            c.drawRoundRect(tag, ah / 2, ah / 2, gFill);
            c.drawText(app, x + 18 * k, ay + ah / 2 + 8 * k, ap);
            String line = ct.line != null ? ct.line.replace(" · " + app, "").replace(app, "").trim() : "";
            if (line.startsWith("·")) line = line.substring(1).trim();
            if (line.endsWith("·")) line = line.substring(0, line.length() - 1).trim();
            Paint mp = nk.inter(24, 500, 0, 0xCCFFFFFF);
            if (!line.isEmpty()) c.drawText(fit(line, mp, room - aw - 24 * k), tag.right + 20 * k, ay + ah / 2 + 8 * k, mp);
            y = tag.bottom + 30 * k;
            if (ct.frac > 0) {   // how far in
                float bw = Math.min(room, 520 * k), bh = 8 * k;
                RectF bar = new RectF(x, y, x + bw, y + bh);
                gFill.setColor(0x33FFFFFF);
                c.drawRoundRect(bar, bh / 2, bh / 2, gFill);
                gFill.setColor(Color.WHITE);
                gFill.setShader(new LinearGradient(x, 0, x + bw * Math.min(1, ct.frac), 0, 0xFF8A6BFF, 0xFFD9468F, Shader.TileMode.CLAMP));
                c.drawRoundRect(new RectF(x, y, x + Math.max(bh, bw * Math.min(1, ct.frac)), y + bh), bh / 2, bh / 2, gFill);
                gFill.setShader(null);
                Paint pp = nk.inter(21, 600, 0, Frost.MUTE);
                c.drawText(String.format(L10n.t("%d%% watched"), Math.round(100 * Math.min(1, ct.frac))), bar.right + 18 * k, y + 9 * k, pp);
                y += 40 * k;
            }
            // the story: the app's own, else the one found with the cover
            String story = ct.overview != null && !ct.overview.isEmpty() ? ct.overview : "";
            if (story.isEmpty() && ct.title != null) {
                String[] art = artByName(ct.title);
                if (art != null && art.length > 1 && art[1] != null) story = art[1];
            }
            int rowsN = (buttons.size() + 2) / 3;
            float bh = 78 * k, gap = 18 * k, gridTop = area.bottom - pad - rowsN * bh - (rowsN - 1) * gap;
            Paint sp = nk.inter(25, 400, 0, 0xD9FFFFFF);
            int maxLines = Math.max(1, (int) ((gridTop - 28 * k - y) / (36 * k)));
            if (!story.isEmpty()) {
                float sy = y + 22 * k;
                for (String l : wrapLines(story, sp, room, Math.min(5, maxLines))) {
                    c.drawText(l, x, sy, sp);
                    sy += 36 * k;
                }
            }
            // the buttons: words with a small icon, the first a bright one
            float bw = (room - 2 * gap) / 3;
            Paint lp = nk.inter(25, 700, 0, Color.WHITE), dp = nk.inter(25, 700, 0, 0xFF101218);
            for (int i = 0; i < buttons.size(); i++) {
                float bx = x + (i % 3) * (bw + gap), by = gridTop + (i / 3) * (bh + gap);
                RectF b = new RectF(bx, by, bx + bw, by + bh);
                boolean main = i == 0, on = i == sel;
                if (main) {
                    gFill.setColor(0xF2FFFFFF);
                    if (on) kit.focus(c, b, bh / 2, e);
                    c.drawRoundRect(b, bh / 2, bh / 2, gFill);
                } else {
                    kit.pill(c, b, bh / 2, e);
                    if (on) kit.focus(c, b, bh / 2, e);
                }
                Paint p = main ? dp : lp;
                String label = fit(buttons.get(i)[1], p, bw - 96 * k);
                float iconS = 30 * k, tw = iconS + 14 * k + p.measureText(label), sx = b.centerX() - tw / 2;
                Bitmap g = kit.glyph(glyphs.get(i), 30);
                if (g != null) {
                    gFill.setColor(Color.WHITE);
                    if (main) gFill.setColorFilter(new android.graphics.PorterDuffColorFilter(0xFF101218, android.graphics.PorterDuff.Mode.SRC_IN));
                    c.drawBitmap(g, null, new RectF(sx, b.centerY() - iconS / 2, sx + iconS, b.centerY() + iconS / 2), gFill);
                    gFill.setColorFilter(null);
                }
                c.drawText(label, sx + iconS + 14 * k, b.centerY() + 9 * k, p);
            }
        }
    }

    private void contOption(String what) {
        Cont ct = contOptionsFor;
        closeSheet();
        if (ct == null || ct.stream == null) return;
        if ("resume".equals(what) || "start".equals(what)) {
            IptvPlayback.launch(getContext(),ct.stream,"start".equals(what)); return;
        }
        if ("fix".equals(what)) { fixTitle(ct.title); return; }   // #108: ask the right title, remember its picture for this name
        ct.stream.remove(getContext());
        findContinue();
        if (conts.isEmpty()) setRow(watchlist().isEmpty() ? Row.NOTHING : Row.LIST);
        invalidate();
    }

    // ---- Not interested / Watched on the suggestion shelves (#192) ---------------------------
    // Held OK on the featured hero (Row.NEW / Row.ACTIONS) or a smart-shelf card
    // opens the two-row menu; a short OK still opens the title exactly as before.
    // In Guest mode the menu never opens: neither list may be written for the owner.

    /** The suggestion title held OK acts on: the smart card, or the featured hero title. */
    private Catalog.Title suggestionTitle() {
        if (row == Row.SMART) return smartTitle();
        if (row == Row.NEW || row == Row.ACTIONS) {
            List<Catalog.Title> f = feed();
            return f.isEmpty() ? null : f.get(Math.max(0, Math.min(f.size() - 1, featSel)));
        }
        return null;
    }

    private void suggestionActions(Catalog.Title t) {
        Context c = getContext();
        if (!(c instanceof android.app.Activity) || t == null) return;
        String[] items = {NotInterested.label(c, "Not interested"), NotInterested.label(c, "Watched")};
        Access.dialog((android.app.Activity) c).setTitle(t.title).setItems(items, (d, i) -> {
            if (i == 0) dismissSuggestion(t, false);
            else if (i == 1) dismissSuggestion(t, true);
        }).show();
    }

    private void dismissSuggestion(Catalog.Title t, boolean watched) {
        Context c = getContext();
        NotInterested.save((android.app.Activity)c, source -> {
            if (!watched) return NotInterested.hide(c, source, t);
            if (t.iptvScope != null && !source.scope.equals(t.iptvScope)) return false;
            if (t.iptvScope != null && t.id > 0) return IptvProgress.markWatched(c, t);
            return NotInterested.dismissWatched(c, source, t);
        }, ok -> suggestionSaved(c, t, watched, ok));
    }

    private void suggestionSaved(Context c, Catalog.Title t, boolean watched, boolean ok) {
        if (ok) {
            removeSuggestionLocally(t);
            refreshSmart();
            android.widget.Toast.makeText(c,
                    NotInterested.label(c, watched ? "Marked watched" : "Hidden from suggestions"),
                    android.widget.Toast.LENGTH_SHORT).show();
        } else {
            android.widget.Toast.makeText(c, NotInterested.label(c, "Could not save that"),
                    android.widget.Toast.LENGTH_SHORT).show();
        }
        invalidate();
    }

    /** Takes a dismissed title off the shelves already on screen; the stores filter every later read. */
    private void removeSuggestionLocally(Catalog.Title t) {
        fresh.removeIf(x -> NotInterested.sameTitle(x, t));
        for (List<Catalog.Title> list : smart.values()) list.removeIf(x -> NotInterested.sameTitle(x, t));
        if (spotlightFeed != null) spotlightFeed.cards.removeIf(x -> NotInterested.sameTitle(x, t));
        clampSuggestions();
    }

    private void clampSuggestions() {
        freshPos = clampSmartPage(freshPos, fresh.size());
        if (freshSel >= 0) freshSel = clampSmartPage(freshSel, fresh.size());
        posSel = clampSmartPage(posSel, feed().size());
        featSel = posSel;
        shiftFrom = shiftTo = freshShift(freshPos);
        SmartShelves.Shelf current = smartShelf();
        if (current == null) {
            if (row == Row.SMART) changeRow(Row.APPS);
        } else {
            List<Catalog.Title> items = smart.get(current);
            smartAt = Math.max(0, Math.min(smartAt, items.size() - 1));
        }
    }

    /** Keeps suggestions already on Home free of titles hidden or watched elsewhere. */
    private void syncSuggestionStamps() {
        long history = IptvProgress.historyVersion.get(), hidden = NotInterested.revision();
        if (history == loadedHistory && hidden == loadedDismissed) return;
        Context c = getContext();
        IptvAccount account = IptvAccount.get(c);
        if (account == null || syncingSuggestions) return;
        syncingSuggestions = true;
        long access = Access.version(c);
        work.execute(() -> {
            java.util.Set<String> watched = Services.watchedKeys(c, account.scope);
            java.util.Set<String> keys = NotInterested.keys(c), tmdb = NotInterested.tmdbKeys(c);
            post(() -> {
                syncingSuggestions = false;
                if (account != IptvAccount.get(c) || access != Access.version(c)
                        || history != IptvProgress.historyVersion.get() || hidden != NotInterested.revision()) return;
                loadedHistory = history; loadedDismissed = hidden;
                filterSuggestionLists(watched, keys, tmdb);
                invalidate();
            });
        });
    }

    private void filterSuggestionLists(java.util.Set<String> watched, java.util.Set<String> keys,
                                       java.util.Set<String> tmdb) {
        java.util.function.Predicate<Catalog.Title> remove = t -> t == null
                || NotInterested.matchesHidden(t, keys, tmdb)
                || t.id > 0 && watched.contains(t.type + "/" + t.id);
        fresh.removeIf(remove);
        if (spotlightFeed != null) spotlightFeed.cards.removeIf(remove);
        for (List<Catalog.Title> list : smart.values()) list.removeIf(remove);
        clampSuggestions();
    }

    /** Settings ▸ Library ▸ Not interested (#192): every dismissed title, brought back one by one. */
    private void notInterestedSettings() {
        Context c = getContext();
        if (!(c instanceof android.app.Activity)) return;
        android.app.Activity a = (android.app.Activity) c;
        if (GuestMode.enabled(c)) {
            android.widget.Toast.makeText(c, L10n.t("Read-only in Guest mode."), android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        GlassSheet openedFrom = sheet;
        IptvAccount account = IptvAccount.get(c);
        work.execute(() -> {
            List<NotInterested.Entry> entries = NotInterested.all(c);
            post(() -> {
                if (sheet == openedFrom && !a.isDestroyed() && !a.isFinishing()
                        && account == IptvAccount.get(c) && !GuestMode.enabled(c))
                    showDismissals(a, account, entries);
            });
        });
    }

    private void showDismissals(android.app.Activity a, IptvAccount account, List<NotInterested.Entry> entries) {
        Context c = a;
        if (entries.isEmpty()) {
            Access.dialog(a).setTitle(NotInterested.label(c, "Not interested"))
                    .setMessage(NotInterested.label(c,
                            "Nothing hidden yet. Hold OK on a trending title and choose Not interested."))
                    .setPositiveButton(NotInterested.label(c, "Back"), null).show();
            return;
        }
        String[] names = new String[entries.size()];
        for (int i = 0; i < entries.size(); i++) {
            NotInterested.Entry e = entries.get(i);
            names[i] = e.title + (e.year > 0 ? " · " + e.year : "");
        }
        Access.dialog(a).setTitle(NotInterested.label(c, "Not interested"))
                .setItems(names, (d, i) -> {
                    NotInterested.Entry e = entries.get(i);
                    Access.dialog(a).setTitle(e.title)
                            .setItems(new String[]{NotInterested.label(c, "Show in suggestions")}, (d2, j) -> {
                                if (IptvAccount.get(c) != account) return;
                                NotInterested.save(a, source -> NotInterested.unhide(c, source, e.key), ok -> {
                                    if (ok) {
                                        android.widget.Toast.makeText(c,
                                                NotInterested.label(c, "Shown in suggestions again"),
                                                android.widget.Toast.LENGTH_SHORT).show();
                                        smartVersion = -1;   // the smart shelves re-read the store on their next load
                                        refreshSmart();
                                        ensureSpotlight();
                                        refresh(true);
                                    } else {
                                        android.widget.Toast.makeText(c, NotInterested.label(c, "Could not save that"),
                                                android.widget.Toast.LENGTH_SHORT).show();
                                    }
                                    invalidate();
                                });
                            })
                            .setNegativeButton(NotInterested.label(c, "Back"), null).show();
                })
                .setNegativeButton(NotInterested.label(c, "Back"), null).show();
    }


    private void openContinue(int i) {
        openContinue(contRow().get(i));
    }

    /** Continue watching opened with Down from an app on the dock: only that app's (null: everything). */
    @Nullable
    private String contApp;

    /** What the Continue row shows: everything, or the dock app's own when it has some. */
    /** Everything you're in the middle of; coming from an app on the dock, that app's titles first (nothing is left out). */
    private List<Cont> contRow() {
        if (contApp == null) return conts;
        List<Cont> out = new ArrayList<>();
        for (Cont ct : conts) if (contApp.equals(ct.pkg)) out.add(ct);
        if (out.isEmpty()) return conts;
        for (Cont ct : conts) if (!contApp.equals(ct.pkg)) out.add(ct);
        return out;
    }

    

    /** The app on the dock now in focus, when it has something half-watched; else null. */
    @Nullable
    private String dockAppWithConts() {
        int[] slots = appSlots();
        if (slots.length == 0) return null;
        Item it = items.get(slots[appSlot(slots)]);
        if (it.app == null) return null;
        for (Cont ct : conts) if (it.app.pkg.equals(ct.pkg)) return it.app.pkg;
        return null;
    }

    private void openContinue(Cont ct) {
        if (ct.stream != null) gate("resume",() -> IptvPlayback.launch(getContext(),ct.stream,false));
    }

    // ---- Neon glass (the newer look) --------------------------------------------------------------------------
    //
    // After the reference pictures: deep navy with soft bokeh lights drifting; see-through glass panels with a fine
    // light edge; colour only in tiles (violet, green, orange, blue glass with white line icons); the focused item
    // as blue-violet glass with a glowing periwinkle edge. Left: a glass sidebar (the places, Now playing, Surprise
    // me). Right: the time, search and two round buttons; the featured title with Play now and dots; Can't decide?
    // as four tall tiles (the pictures' Quick Access); Your apps; Continue watching and New this week as lists with
    // View all. Text is Inter. Arrows move to the neighbour on screen.

    private static final int SIDE_NOW = 6, SIDE_SURPRISE = 7, LIST_ROWS = 3;
    private int sideSel, contSel, freshSel, navSel;
    private int listAll, listSel;        // the View all list open: 1 Continue watching, 2 New this week (0 none)
    private Paint gTime, gSub, gH2, gNav, gBig, gSmall, gCaps, gBtn, gTile, gMuted;
    private final Paint gFill = new Paint(Paint.ANTI_ALIAS_FLAG), gLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path gClip = new Path();

    private void glassPaints() {
        gTime = nk.inter(52, 800, -0.015f, 0xFFFFFFFF);
        gSub = nk.inter(21, 500, 0, 0xFFA9A9A9);
        gH2 = nk.inter(27, 700, -0.01f, 0xFFFFFFFF);
        gNav = nk.inter(23, 500, 0, 0xFFD8D8D6);
        gBig = nk.inter(50, 800, -0.015f, 0xFFFFFFFF);
        gSmall = nk.inter(18, 500, 0, 0xFFA9A9A9);
        gCaps = nk.inter(15, 700, 0.18f, 0xFFD8D8D6);
        gBtn = nk.inter(21, 700, 0, 0xFFFFFFFF);
        gTile = nk.inter(21, 700, 0, 0xFFFFFFFF);
        gMuted = nk.inter(18, 500, 0, 0xFFA9A9A9);
        for (Paint p : new Paint[]{gTime, gH2, gBig, gTile}) p.setShadowLayer(6 * k, 0, 1 * k, 0x66000000);
        gLine.setStyle(Paint.Style.STROKE);
        gLine.setStrokeCap(Paint.Cap.ROUND);
    }

    private RectF gr(float l, float t, float w, float h) {
        return new RectF(l * k, t * k, (l + w) * k, (t + h) * k);
    }

    private static int mix(int a, int b, float f) {
        int ca = a >>> 24, cr = (a >> 16) & 255, cg = (a >> 8) & 255, cb = a & 255;
        return (Math.round(ca + ((b >>> 24) - ca) * f) << 24) | (Math.round(cr + (((b >> 16) & 255) - cr) * f) << 16)
                | (Math.round(cg + (((b >> 8) & 255) - cg) * f) << 8) | Math.round(cb + ((b & 255) - cb) * f);
    }

    /** The edge, and light catching the top (a sheen clipped to the shape). */
    private void glassEdge(Canvas c, RectF r, float rad, int edge, int sheen) {
        c.save();
        gClip.reset();
        gClip.addRoundRect(r, rad, rad, Path.Direction.CW);
        c.clipPath(gClip);
        gFill.setColor(Color.WHITE);
        gFill.setShader(new LinearGradient(0, r.top, 0, r.top + Math.min(r.height() * 0.5f, 60 * k), sheen, 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawRect(r, gFill);
        gFill.setShader(null);
        c.restore();
        gLine.setStrokeWidth(Math.max(1, k));
        gLine.setColor(edge);
        c.drawRoundRect(r, rad, rad, gLine);
    }

    /** What is focused: blue-violet glass with a glowing periwinkle edge. */
    private void frosted(Canvas c, RectF r, float rad) {
        gFill.setColor(Color.WHITE);
        gFill.setShader(new LinearGradient(0, r.top, 0, r.bottom, 0x8C5060E8, 0x4D2E3AA0, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, rad, rad, gFill);
        gFill.setShader(null);
        glassEdge(c, r, rad, 0x00FFFFFF, 0x33FFFFFF);
        focusEdge(c, r, rad);
    }

    private void focusEdge(Canvas c, RectF r, float rad) {
        gLine.setStrokeWidth(2 * k);
        gLine.setColor(0xF2A9B6FF);
        gLine.setShadowLayer(14 * k, 0, 0, 0xCC7F90FF);
        c.drawRoundRect(r, rad, rad, gLine);
        gLine.clearShadowLayer();
    }

    /** An icon centred on a point. */
    private void icon(Canvas c, WheelArt.Glyph g, float size, float cx, float cy, int alpha) {
        Bitmap b = kit.glyph(g, size);
        nImg.setAlpha(alpha);
        c.drawBitmap(b, cx - b.getWidth() / 2f, cy - b.getHeight() / 2f, nImg);
        nImg.setAlpha(255);
    }

    private String fit(String s, Paint p, float room) {
        return TextUtils.ellipsize(s == null ? "" : s, new TextPaint(p), room, TextUtils.TruncateAt.END).toString();
    }

    /** A section heading, with "View all →" on the right (lit when focused). */
    private void heading(Canvas c, String title, float x, float y, float right, boolean viewAll, boolean focused) {
        c.drawText(title, x, y, gH2);
        if (!viewAll) return;
        String v = L10n.t("View all  →");
        float w = gMuted.measureText(v);
        if (focused) {
            RectF r = new RectF(right - w - 32 * k, y - 34 * k, right + 2 * k, y + 14 * k);
            frosted(c, r, 24 * k);
        }
        gMuted.setColor(focused ? 0xFFFFFFFF : 0xFFA9A9A9);
        c.drawText(v, right - w - 14 * k, y - 4 * k, gMuted);
    }

    private void drawGlass(Canvas c, long now) {
        if (gTime == null) glassPaints();
        boolean live = noOverlay();
        glassHome(c, now, live);
        if (listAll != 0) glassListAll(c);
    }




    // Home (the 4.png layout): the date and time with search, Inputs, Customize and Settings; New & Popular as a
    // featured card with posters beside it; the apps in one glass dock; Continue Watching, Continue Listening and
    
    // blurred and darkened, crossfading when it changes (drawn once per change, not every frame).
    private static final int CYAN = 0xFF6FDCFF, WHITE = 0xFFF4F4F1, LAVENDER = 0xFFC4C4C4, MUTED_T = 0xFF7886A5;
    private static final int FEED_MAX = 12;
    private int featSel, posSel, posterFirst;
    private Paint hTitle, hMeta, hHead, hCard, hSmall, hLabel, hSub, hBtn, hTime;

    private void homePaints() {
        // Four sizes: 88 for titles, 40 for headings, 30 for reading, 24 for labels.
        hTitle = nk.inter(88, 700, 0, Color.WHITE);
        hMeta = nk.inter(24, 500, 0, Color.WHITE);
        hOver = nk.inter(30, 400, 0, Color.WHITE);
        hHead = nk.inter(30, 600, 0, Color.WHITE);
        hCard = nk.inter(30, 500, 0, Color.WHITE);
        hSmall = nk.inter(24, 400, 0, Frost.MUTE);
        hLabel = nk.inter(24, 500, 0, Color.WHITE);
        hSub = nk.inter(24, 400, 0, Frost.MUTE);
        hBtn = nk.inter(30, 500, 0, Color.WHITE);
        hTime = nk.inter(40, 600, 0, Color.WHITE);
        hAppName = nk.inter(24, 500, 0, Color.WHITE);
        // Words directly on the picture have no glass to help them: a soft edge on the letters only.
        for (Paint p : new Paint[]{hTitle, hHead, hTime, hOver, hMeta}) p.setShadowLayer(4 * k, 0, 1 * k, 0x8C000000);
    }
    private Paint hOver, hAppName;

    private final Map<String, String> wholeWordsMemo = new HashMap<>();

    /** A story cut to `lines` lines at the end of a word ("the hottest…"), never in the middle of one ("the hottest ap…"). */
    private String wholeWords(String s, TextPaint p, int width, int lines) {
        if (s == null || s.isEmpty() || width <= 0) return s == null ? "" : s;
        String key = width + "/" + lines + "/" + p.getTextSize() + "/" + s;
        String done = wholeWordsMemo.get(key);
        if (done != null) return done;
        StaticLayout all = StaticLayout.Builder.obtain(s, 0, s.length(), p, width).build();
        String out = s;
        if (all.getLineCount() > lines) {
            int end = all.getLineEnd(lines - 1);
            float room = width - p.measureText("\u2026 ");
            int lineStart = all.getLineStart(lines - 1);
            while (end > lineStart && (p.measureText(s, lineStart, end) > room || !Character.isWhitespace(s.charAt(Math.min(end, s.length() - 1))))) end--;
            String cut = s.substring(0, Math.max(end, lineStart)).replaceAll("[\\s,;:\u2013\u2014-]+$", "");
            if (!cut.isEmpty()) out = cut + "\u2026";
        }
        if (wholeWordsMemo.size() > 60) wholeWordsMemo.clear();
        wholeWordsMemo.put(key, out);
        return out;
    }

    /**
     * A synopsis laid out whole ({@code lines} <= 0: no cap, no ellipsis, #82), or at most
     * {@code lines} lines ellipsized at a word end when the measured bound requires the cut (#75).
     */
    private StaticLayout storySl(String s, TextPaint p, int widthPx, int lines) {
        String text = s == null ? "" : s;
        StaticLayout.Builder b = StaticLayout.Builder.obtain(text, 0, text.length(), p, Math.max(1, widthPx))
                .setLineSpacing(4 * k, 1);
        if (lines > 0) b.setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END);
        return b.build();
    }

    /** Text wrapped to as many lines as it needs at {@code widthPx}, never ellipsized (#82 meta/cast). */
    private StaticLayout wrapSl(String s, TextPaint p, int widthPx) {
        String text = s == null ? "" : s;
        return StaticLayout.Builder.obtain(text, 0, text.length(), p, Math.max(1, widthPx)).build();
    }

    // ---- the rotating spotlight (.15) ------------------------------------------------------------
    // The hero rotates the full TMDB trending lists — movies and shows taking turns — whether or
    // not a title is in the IPTV library. Loaded off the draw path; until it lands (and whenever
    // it has nothing), the hero falls back to the featured shelf it has always used.

    private Spotlight.Feed spotlightFeed;
    private boolean spotLoading;
    private long spotRetryAt;
    private long spotGeneration = -1;
    private long spotRestrictions = -1;
    private long spotHistory = -1, spotDismissed = -1;
    private IptvAccount spotAccount;

    private boolean spotActive() {
        return spotlightFeed != null && spotlightFeed.trending;
    }

    private void ensureSpotlight() {
        IptvAccount account = IptvAccount.get(getContext());
        long revision = Access.version(getContext());
        long generation = Iptv.changes.get();
        long history = IptvProgress.historyVersion.get(), hidden = NotInterested.revision();
        if (account != spotAccount || revision != spotRestrictions || generation != spotGeneration
                || history != spotHistory || hidden != spotDismissed) {
            spotlightFeed = null;
            spotRetryAt = 0;
            spotAccount = account;
            spotRestrictions = revision;
            spotGeneration = generation;
            spotHistory = history;
            spotDismissed = hidden;
        }
        if (account == null || Access.hidden(getContext(), "featured") || spotLoading ||
                SystemClock.uptimeMillis() < spotRetryAt) return;
        spotLoading = true;
        work.execute(() -> {
            List<Catalog.Title> movies = java.util.Collections.emptyList();
            List<Catalog.Title> series = java.util.Collections.emptyList();
            List<Catalog.Title> recent = java.util.Collections.emptyList();
            try {
                Iptv db = Iptv.get(getContext());
                if (db.account == account) {
                    movies = spotlightChart(db, Iptv.MOVIE);
                    series = spotlightChart(db, Iptv.SERIES);
                    if (movies.isEmpty() && series.isEmpty()) recent = db.featured("new", 24);
                }
            } catch (java.io.IOException unavailable) {
                android.util.Log.w("FanousSpotlight", "IPTV index unavailable");
            }
            // #96: every home entry shuffles the already-loaded charts (and starts at a
            // random title), so the hero never opens on the same title in the same order.
            // Continue Watching keeps its history order; the fallback shelf is unshuffled.
            List<Catalog.Title> rotation = Spotlight.randomizedRotation(movies, series,
                    new java.util.Random(System.nanoTime()));
            rotation = withoutDismissed(rotation);   // #192: dismissed/watched titles never reach the hero
            recent = withoutDismissed(recent);
            Spotlight.Feed loaded = new Spotlight.Feed(rotation, recent);
            android.util.Log.d("FanousSpotlight", "Movie cards=" + movies.size() +
                    ", series cards=" + series.size() + ", rotation=" + rotation.size());
            post(() -> {
                spotLoading = false;
                if (account != IptvAccount.get(getContext()) || revision != Access.version(getContext())
                        || generation != Iptv.changes.get() || history != IptvProgress.historyVersion.get()
                        || hidden != NotInterested.revision()) {
                    ensureSpotlight();
                    return;
                }
                spotlightFeed = loaded;
                spotRetryAt = SystemClock.uptimeMillis() + loaded.retryDelay();
                posSel = Math.max(0, Math.min(posSel, loaded.cards.size() - 1));
                featSel = posSel;
                invalidate();
            });
        });
    }

    private List<Catalog.Title> spotlightChart(Iptv db, String kind) {
        try {
            return Services.chartWithAvailability(db, kind);
        } catch (RuntimeException failure) {
            android.util.Log.w("FanousSpotlight", kind + " chart unavailable: " + failure.getClass().getSimpleName());
            return java.util.Collections.emptyList();
        }
    }

    /** New this week on your apps: a short list, so it loads quickly. */
    private List<Catalog.Title> feed() {
        if (spotlightFeed != null && !spotlightFeed.cards.isEmpty()) return spotlightFeed.cards;
        List<Catalog.Title> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();   // each title once
        for (Catalog.Title t : fresh) {
            if (out.size() >= FEED_MAX) break;
            if (seen.add(t.key())) out.add(t);
        }
        return out;
    }

    /** Smoked glass: rgba(15,23,42,a), a fine light edge, a faint highlight along the top. */
    private void smoked(Canvas c, RectF r, float rad, int alpha) {
        gFill.setShader(null);
        gFill.setColor(Color.argb(alpha, 20, 20, 22));
        c.drawRoundRect(r, rad, rad, gFill);
        gLine.setStrokeWidth(Math.max(1, k));
        gLine.setColor(0x2EFFFFFF);
        c.drawRoundRect(r, rad, rad, gLine);
        gLine.setColor(0x0DFFFFFF);
        c.drawLine(r.left + rad, r.top + 1.5f * k, r.right - rad, r.top + 1.5f * k, gLine);
    }


    /** The apps, in one dock of smoked glass: up to eight, then All apps. */
    private int[] appSlots() {
        int all = -1;
        List<Integer> l = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).kind == ALL_APPS) all = i;
            else if (items.get(i).kind != INPUTS && items.get(i).kind != DISCOVER && l.size() < 5) l.add(i);
        }
        if (all >= 0) l.add(all);
        int[] a = new int[l.size()];
        for (int i = 0; i < a.length; i++) a[i] = l.get(i);
        return a;
    }

    private int appSlot(int[] slots) {
        int sel = items.isEmpty() ? 0 : Math.floorMod(Math.round(carTo), items.size());
        for (int j = 0; j < slots.length; j++) if (slots[j] == sel) return j;
        return 0;
    }

    private static final WheelArt.Glyph[] TILE_GLYPH = {WheelArt.Glyph.TV, WheelArt.Glyph.FILM, WheelArt.Glyph.TV, WheelArt.Glyph.TELESCOPE};
    private static final String[][] TILE_TEXT = {{"Live TV","Channels and guide"},{"Movies","IPTV movies"},
            {"Series","Seasons and episodes"},{"Discover","Browse IPTV"}};

    // ---- Home after the reference picture 5.png: the hero (the focused title's art blended into the wallpaper,
    // its words on the left, posters along the bottom right), Continue Watching and Continue Listening as glass
    // cards (cover left, words right), the four feature tiles in one row, the apps as glass tiles with neon
    // wordmarks. Neon: the time, the icons, the wordmarks; glass everywhere else.

    // The still parts of Home are drawn once into this picture and reused while only the animation moves (the
    // background blooms and the small equaliser); anything else that asks for a redraw rebuilds it.
    // Recorded once as a display list for the graphics chip and replayed every frame; recorded again only when
    // something on it changes (the state in homeSig, or a picture arriving).
    private int imgEpoch;
    private final Runnable animTick = this::invalidate;

    private void imageArrived() {
        snapSoon();
        imgEpoch++;
        invalidate();
    }

    // #83: the hero crossfade alpha is wall-clock time (now minus homeFadeAt), so while a fade runs these
    // ticks keep the frames coming — postInvalidateOnAnimation now, the next tick a frame later — until the
    // fade duration elapses. The driver's FINAL tick invalidates once more so the steady-state art section
    // records the finished bright frame, and then the driver stops: no redraw loop while idle. Before #83
    // nothing scheduled redraws inside the fade, so the screen froze on the first crossfade frame (old
    // background, black card) until the next rotation or keypress happened to redraw it.
    private final HeroFade.Driver heroFade = new HeroFade.Driver();
    private final HeroPrefetch heroPrefetch = new HeroPrefetch();
    private Bitmap homeArtOld;   // the outgoing hero background a bake is dissolving from (#83 driver reads it)
    private long homeFadeAt;     // when that bake swapped the art: the fade's wall-clock zero
    private final Runnable fadeTick = new Runnable() {
        @Override public void run() {
            int a = heroFade.tick(SystemClock.uptimeMillis(), inShelf(), homeArtOld != null);
            if (a == HeroFade.Driver.NONE) return;
            postInvalidateOnAnimation();
            if (a == HeroFade.Driver.CONTINUE) postDelayed(this, 16);
        }
    };

    /** A bake just swapped the hero art and the crossfade began at {@code homeFadeAt}: drive it to completion. */
    private void driveHeroFade() {
        heroFade.start(homeFadeAt);
        removeCallbacks(fadeTick);
        postDelayed(fadeTick, 16);
    }

    /** A fade already running with no driver (surface switch, re-attach): start one from its bake time. */
    private void ensureHeroFadeDriven() {
        if (homeArtOld != null && !heroFade.active()) driveHeroFade();
    }

    // Home is drawn in sections, each recorded once as a display list for the graphics chip and replayed every
    // frame; a section is recorded again only when what it shows changes (its signature). Moving the focus between
    // two tiles re-records one section, not the screen.
    private final java.util.Map<String, android.graphics.RenderNode> nodes = new java.util.HashMap<>();
    private final java.util.Map<String, String> nodeSigs = new java.util.HashMap<>();

    /**
     * A section in its own small layer (bounds in design px): rendered into a texture once, then only composited
     * each frame, so its glows and shadows cost nothing until the section changes.
     */
    private void section(Canvas c, String name, float l, float t, float r, float b, String sig, java.util.function.Consumer<Canvas> draw) {
        if (!c.isHardwareAccelerated() || android.os.Build.VERSION.SDK_INT < 29) {   // Android 9: drawn directly
            draw.accept(c);
            return;
        }
        android.graphics.RenderNode n = nodes.get(name);
        if (n == null) {
            nodes.put(name, n = new android.graphics.RenderNode(name));
            n.setUseCompositingLayer(true, null);
        }
        if (!sig.equals(nodeSigs.get(name)) || !n.hasDisplayList()) {
            int L = Math.max(0, Math.round(l * k)), T = Math.max(0, Math.round(t * k)), R = Math.min(getWidth(), Math.round(r * k)),
                    B = Math.min(getHeight(), Math.round(b * k));
            n.setPosition(L, T, R, B);
            Canvas rc = n.beginRecording();
            rc.translate(-L, -T);
            Frost.noGlide = true;   // a recorded picture can't slide: its selection is drawn where it lands
            try {
                draw.accept(rc);
            } finally {
                Frost.noGlide = false;
            }
            n.endRecording();
            nodeSigs.put(name, sig);
        }
        c.drawRenderNode(n);
    }

    private void glassHome(Canvas c, long now, boolean live) {
        if (hTitle == null) homePaints();
        List<Catalog.Title> feed = feed();
        heroTurn(now, live, feed);
        if (!feed.isEmpty()) featSel = Math.max(0, Math.min(feed.size() - 1, posSel));
        final Catalog.Title feat = feed.isEmpty() ? null : feed.get(featSel);
        if (live && inShelf()) {   // the shelf's title, never Home's own pick; none yet: the picture stays as it is
            String shelfPic = shelfPicture();
            if (shelfPic != null) {   // #76: background and card are different art (see shelfHeroPair)
                String[] pair = shelfHeroPair();
                homeBackdropKey(pair[0], pair[1], pair[2] != null);
            }
        } else {
            if (feat != null) ensureDetails(feat);   // #69: the displayed title enriches once (guarded inside)
            // #76/#78: the background is a distinct wide backdrop (never the poster, by address
            // here and by content in the bake); the card is the sharp poster. With no distinct
            // backdrop the background is the blurred poster instead.
            homeBackdropKey(feat == null ? null : feat.heroBackdrop(),
                    feat == null ? null : feat.heroCardArt(cardNeedPx()),
                    feat != null && feat.heroBlurredPosterBackground());
        }
        c.drawColor(Frost.base());
        String common = "|" + live + "," + imgEpoch + "," + getWidth() + Frost.lighter + Frost.simple + Lite.on + "," + packGen;
        String ft = feat == null ? "" : feat.title;
        String pic = homeArtFor + "," + getWidth() + Frost.lighter + Frost.simple + (homeFrost != null) + (live && inShelf() ? ",shelf" : "");   // #80: the shelf surface draws the short card, featured the tall one; #87: Simple redraws cardless
        // Pale picture: deeper smoke on the bars (they went milky grey on cream and snow)
        Frost.smokeDeep = Frost.lighter ? 0 : Math.max(0, Math.min(1, (Math.max(brightness(homeFrost, 0f, 0.5f, 0.6f, 1f), brightness(homeFrost, 0f, 0f, 1f, 0.2f)) - 0.4f) / 0.35f));
        long fade = now - homeFadeAt;
        final long fadeMs = HeroFade.durationMs(inShelf());   // the shelf changes pictures quickly as you move along it
        if (live && inShelf() && shelfPicture() == null) {   // this title has no picture at all: the plain page
            Frost.page(c, wholeScreen());
        } else if (homeArtOld != null && fade < fadeMs) {   // one picture dissolving into the next
            ensureHeroFadeDriven();   // #83: the driven frames carry this dissolve to completion
            heroPicture(c, homeArtOld, homeArt, HeroFade.backgroundAlpha(homeFadeAt, now, fadeMs), live && inShelf(), now);
        } else {
            homeArtOld = null;
            section(c, "art", 0, 0, 1920, 1080, pic, rc -> heroPicture(rc, null, homeArt, 255, live && inShelf(), now));
        }
        if (row != Row.SMART) ensureLogo(feat);
        final float reveal = revealNow(now, live);
        revealShift = reveal * REVEAL * k;
        if (reveal > 0) {   // Continue is up: the plain page steps back (the full picture stays as it is)
            if (Frost.lighter) {
                gFill.setShader(null);
                gFill.setColor(Math.round(reveal * 217) << 24 | 0x030304);
                c.drawRect(0, 0, getWidth(), getHeight(), gFill);
            }
            // Full picture: it stays sharp as the rows come up (cinema mode); the rows' own fade keeps them readable
        }
        // The dock is glass over the picture's colours. Two layers, so it dissolves along with the picture.
        if (!pic.equals(glassSig)) {
            if (!glassSig.isEmpty()) glassSide ^= 1;
            glassSig = pic;
        }
        float glassFade = homeArtOld != null && fade < fadeMs ? fade / (float) fadeMs : 1;
        float barShown = live ? barShown(now) : 1;   // 0 while the covers are in its place
        c.save();
        c.translate(0, -revealShift);
        int barLayer = barShown < 1 ? barLayer(c, barShown) : -1;
        if (c.isHardwareAccelerated() && android.os.Build.VERSION.SDK_INT >= 29) {
            android.graphics.RenderNode was = nodes.get("glass" + (glassSide ^ 1)), is = nodes.get("glass" + glassSide);
            if (glassFade < 1 && was != null && was.hasDisplayList()) {
                was.setAlpha(1 - glassFade);
                c.drawRenderNode(was);
            }
            if (is != null) is.setAlpha(glassFade);
        }
        section(c, "glass" + glassSide, 40, DOCK_TOP - 8, 1880, DOCK_TOP + DOCK_H + 8, pic + "," + appSlots().length + "," + tilesOn().length, rc -> {
            RectF d = dockBar();
            Frost.smoked(rc, d, 44 * k, k);   // the dock: the search bar's smoked glass
            gFill.setShader(null);
            gFill.setColor(0x33FFFFFF);
            float dx = (dockX0() + appSlots().length * dockCellW() + DOCK_GAP / 2f) * k;
            rc.drawRect(dx, d.top + 30 * k, dx + Math.max(1, k), d.bottom - 30 * k, gFill);
        });
        if (barLayer >= 0) c.restoreToCount(barLayer);
        c.restore();
        if (reveal > 0) {
            c.save();
            c.translate(0, (REVEAL * k - revealShift));
            c.restore();
            // Continue watching and My Watchlist sit straight on the sharp picture, nothing over it (cinema mode)
        }
        if (live && warmedFor != conts) {   // the first Continue titles' clean pictures, found before Down is pressed
            warmedFor = conts;
            for (int i = 0; i < Math.min(3, conts.size()); i++) if (conts.get(i).title != null) artByName(conts.get(i).title);
        }
        section(c, "topglass", 0, 28, 1920, 124, pic, rc -> {
            Frost.smoked(rc, new RectF(CAPS_X * k, TOP_Y * k, 1840 * k, (TOP_Y + TOP_H) * k), TOP_H / 2f * k, k);
        });
        homePlate(c, now, live);
        Weather.refresh(getContext(), this::postInvalidate);   // every 30 minutes at most, once a town is set
        Weather.Now wn = Weather.current();
        section(c, "top", 0, 0, 1920, 130, System.currentTimeMillis() / 60_000L + "," + (row == Row.TOP ? navSel : -1)
                + (wn != null ? wn.symbol + wn.temperature : "") + common, rc -> homeTop(rc, live));
        if (reveal < 1) {
            if (c.isHardwareAccelerated() && android.os.Build.VERSION.SDK_INT >= 29 && nodes.get("hero") != null) nodes.get("hero").setAlpha(1 - reveal);
            if (live && inShelf()) shelfInfo(c, now);
            else if (live && row == Row.NOTHING) { }   // the empty shelf says what goes there: the film above it steps aside
            else section(c, "hero", 0, 120, 1920, 900, ft + (feat != null ? feat.key() + feat.chartSource + feat.availability + feat.logoUrl + logoWaiting(feat) + headSig(feat) : "") + "," + (row == Row.ACTIONS ? actSel : -1) + "," + featSel + "," + feed.size() + homeArtFor + common,
                    rc -> homeHero(rc, feat, live));
        }
        c.save();
        c.translate(0, -revealShift);
        int barLayer2 = barShown < 1 ? barLayer(c, barShown) : -1;
        if (barShown > 0) {
            section(c, "apps", 40, DOCK_TOP - 8, 1880, DOCK_TOP + DOCK_H + 8, (row == Row.APPS ? Math.round(carTo) : -1) + "," + items.size() + "," + tilesOn().length + common, rc -> homeApps(rc, live));
            section(c, "tiles", 40, DOCK_TOP - 8, 1880, DOCK_TOP + DOCK_H + 8, (row == Row.RANDOM ? randSel : -1) + "," + appSlots().length + "," + tilesKey + "," + driveIn + "," + filmCount + ","
                    + "," + fresh.size() + "," + myList().size() + common, rc -> homeButtons(rc, live));
        }
        if (barLayer2 >= 0) c.restoreToCount(barLayer2);
        c.restore();
        if (live && (inShelf() || row == Row.NOTHING)) floatRow(c, now);   // the covers, where the app bar was
        // (the note above a dock app is gone: Down shows "Continue on <app>" in the shelf instead)
        if (reveal > 0) {
            StringBuilder contSig = new StringBuilder();
            List<Cont> cr = contRow();
            for (int i = contScroll(); i < Math.min(cr.size(), contScroll() + 4); i++) contSig.append(cr.get(i).title).append(cr.get(i).frac);
            contSig.append(contApp);
            contSig.append(myList().size());
            c.save();
            c.translate(0, (REVEAL * k - revealShift));
            section(c, "watch", 60, CONT_TOP - 60, 1920, CONT_TOP + CONT_H + 8, (row == Row.CONT ? contAt : -1) + "," + conts.size() + contSig
                    + "," + driveIn + common, rc -> homeContinue(rc, live && row == Row.CONT));
            if (reveal > 0.9f) homeWatchlist(c, watchlist());   // drawn as it is: it starts below the screen, where a cached section is cut off
            c.restore();
        }
        removeCallbacks(animTick);
        if (running && !idlePaused) postDelayed(animTick, 140);
        else if (running && live && row != Row.ACTIONS)
            postDelayed(animTick, Spotlight.idleWakeDelay(spotActive(), Lite.on));
    }

    /** The focused title's artwork over the right of the screen, fading into the wallpaper. */

    // #168: one strict reader for both age displays below. The lenient SimpleDateFormat they
    // shared rolled an impossible date to a neighbour (2024-02-30 read as Mar 1, month 13 as
    // next January) and valued non-ASCII digits, where every twin refuses both:
    // Services.dateMs (LocalDate over a [0-9] regex) and EpisodeCard.formatAirDate (#134/#166).
    // Only the first ten characters are read, so a datetime suffix still ages by its date
    // (#166's settled display reading) and a plain valid date keeps its local-midnight
    // instant — and therefore its displayed age — unchanged. Package-visible for its pins.
    static long dayMs(String date) {
        if (date == null || date.length() < 10) return -1;
        String s = date.substring(0, 10);
        if (s.charAt(4) != '-' || s.charAt(7) != '-') return -1;
        for (int i = 0; i < 10; i++) {
            if (i == 4 || i == 7) continue;
            char c = s.charAt(i);
            if (c < '0' || c > '9') return -1;
        }
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            f.setLenient(false);   // an impossible month/day refuses instead of rolling
            Date d = f.parse(s);
            return d == null ? -1 : d.getTime();
        } catch (java.text.ParseException e) {
            return -1;
        }
    }

    /** Days since a title came out, or -1 when only its year is known. */
    static int daysOld(Catalog.Title t) {   // package-visible: pinned by Iptv112Pass56Test
        long ms = dayMs(t.date);
        return ms < 0 ? -1 : (int) ((System.currentTimeMillis() - ms) / 86_400_000L);
    }

    

    private static boolean isThisWeek(Catalog.Title t) {
        int age = daysOld(t);
        return age >= 0 && age <= 7;
    }

    /** What the label over a title may honestly say. */
    private static String newLabel(Catalog.Title t) {
        return topSourceName(topSource(TvTownApp.context()));
    }

    private Bitmap homeArt, homeFrost, homeCard;   // #76: background bitmap, its glass copy, and the sharp poster card
    private String homeArtFor = "", homeArtBaking, glassSig = "";
    private int glassSide;
    private final RectF screenRect = new RectF(), plateNow = new RectF(), plateA = new RectF(), plateB = new RectF();
    private int plateZone = -1;
    private long heroTurnedAt;   // homeArtOld/homeFadeAt live with the #83 fade driver above
    private static final long HERO_MS = 9000;

    /** The picture across the top of Home, down to the apps, then black. */
    private void heroPicture(Canvas c, @Nullable Bitmap under, @Nullable Bitmap art, int alpha, boolean shelf, long now) {
        float w = getWidth(), h = w * 9 / 16f, H = getHeight();
        if (Frost.lighter || Frost.simple) {   // Lighter (#72, #77) and Simple (#87, the v.39 hero minus the card): the media's own art full-bleed behind the words, as on the
            // Full screen look, AND the art card back on top of it in its old place on the right — as a
            // visible framed card (rounded corners, a fine light edge; see framedCard), never feathered:
            // the #74 alpha feather melted it into the background until no card was visible. The soft band
            // of light stays, and the same corner scrim keeps the words readable on a bright picture. With
            // no art at all the plain page below is unchanged: shiny black, like a piano's lid, Lite washed
            // with a soft tint of the picture's colour.
            boolean hasArt = under != null || art != null;
            if (hasArt) {
                float[] fb = HeroLayout.fullBleedRect(w);
                screenRect.set(fb[0], fb[1], fb[2], fb[3]);
                if (under != null) c.drawBitmap(under, null, screenRect, nImg);
                if (art != null) {
                    nImg.setAlpha(alpha);
                    c.drawBitmap(art, null, screenRect, nImg);
                    nImg.setAlpha(255);
                }
                // #83: the card draws at full alpha from its bake on (HeroFade.cardAlpha); only the background dissolves.
                if (art != null && homeCard != null) framedCard(c, homeCard, HeroFade.cardAlpha(homeFadeAt, now, HeroFade.durationMs(shelf)), shelf);   // #76/#77/#80: the sharp poster in a visible frame, over a different background
            } else {
                c.drawColor(0xFF030304);
                if (Lite.on) {
                    gFill.setColor(Color.WHITE);
                    gFill.setShader(new LinearGradient(0, 0, w * 0.8f, H, Frost.liteTone(0.26f), Frost.liteTone(0.05f), Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, w, H, gFill);
                    gFill.setShader(null);
                }
            }
            gFill.setColor(Color.WHITE);
            gFill.setShader(new LinearGradient(0, 0, w, H, new int[]{0x2EFFFFFF, 0x0AFFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0x0FFFFFFF, 0x00FFFFFF},
                    new float[]{0, 0.18f, 0.38f, 0.66f, 0.82f, 1}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, H, gFill);
            gFill.setShader(null);
            if (hasArt) heroScrim(c, w, H);
            return;
        }
        screenRect.set(0, 0, w, h);
        if (under != null) c.drawBitmap(under, null, screenRect, nImg);
        if (art != null) {
            nImg.setAlpha(alpha);
            c.drawBitmap(art, null, screenRect, nImg);
            nImg.setAlpha(255);
        }
        heroScrim(c, w, H);
    }

    /**
     * #77/#79/#80: the poster card over the full-bleed background, as a visible framed card. The card is the
     * sharp poster ({@link #homeCard}, a different image from the background since #76), drawn WHOLE
     * into the 2:3 portrait card frame (#79: no cover-crop, no bars, no zoom — the full poster fills
     * the frame) and clipped to rounded corners, with the glass edge treatment the app already uses
     * for a chosen poster ({@link Frost#posterShadow} under it, {@link Frost#posterRing}'s fine light
     * edge over it) — so the card reads as a card against any background. No per-pixel alpha feather:
     * the edges are full strength, corners included. Any failure just leaves the background (fail open).
     * #80: the featured surface takes the tall card ({@link HeroLayout#framedCardRect}); the Continue
     * shelf surface keeps the short card ({@link HeroLayout#shelfCardRect}, foot 690) above its row.
     */
    private void framedCard(Canvas c, Bitmap art, int alpha, boolean shelf) {
        if (Frost.simple) return;   // #87: Simple is the v.39 hero — whole-screen art, no card (featured and shelf alike)
        try {
            float[] r = shelf ? HeroLayout.shelfCardRect(getWidth()) : HeroLayout.framedCardRect(getWidth());
            float rad = HeroLayout.CARD_RADIUS * (getWidth() / 1920f);
            screenRect.set(r[0], r[1], r[2], r[3]);
            Frost.posterShadow(c, screenRect, rad, k);
            float[] sr = HeroLayout.posterSourceRect(art.getWidth(), art.getHeight());
            Rect src = new Rect(Math.round(sr[0]), Math.round(sr[1]), Math.round(sr[2]), Math.round(sr[3]));
            c.save();
            clip.reset();
            clip.addRoundRect(screenRect, rad, rad, Path.Direction.CW);
            c.clipPath(clip);
            nImg.setAlpha(alpha);
            c.drawBitmap(art, src, screenRect, nImg);
            nImg.setAlpha(255);
            c.restore();
            Frost.posterRing(c, screenRect, rad, k);
        } catch (RuntimeException | OutOfMemoryError e) {
            // fail open: the full-bleed background alone, as before
        }
    }

    /**
     * Full picture: the whole screen, with only a soft dark fade in the corner the words sit in, so they read
     * on a bright picture too (A Dog's Perfect Christmas, white snow); the rest of the picture is left as it is.
     * How dark it gets follows the picture: a dark one is hardly touched, a pale one gets a deeper corner and a
     * soft band along the top, so the clock and the story are never white on cream.
     */
    private void heroScrim(Canvas c, float w, float H) {
        float low = brightness(homeFrost, 0f, 0.5f, 0.6f, 1f), top = brightness(homeFrost, 0f, 0f, 1f, 0.2f);
        float deep = Math.max(0, Math.min(1, (low - 0.35f) / 0.4f)), band = Math.max(0, Math.min(1, (top - 0.45f) / 0.35f));
        int a0 = Math.round(0xA6 + deep * (0xEB - 0xA6)), a1 = Math.round(0x59 + deep * (0xA6 - 0x59));
        gFill.setColor(Color.WHITE);
        gFill.setShader(new RadialGradient(w * 0.08f, H * 0.82f, w * (0.62f + 0.1f * deep), new int[]{a0 << 24, a1 << 24, 0x00000000},
                new float[]{0, 0.55f, 1}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, H, gFill);
        if (band > 0) {
            gFill.setShader(new LinearGradient(0, 0, 0, H * 0.24f, Math.round(band * 0x8C) << 24, 0x00000000, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, H * 0.24f, gFill);
        }
        gFill.setShader(null);
    }

    private Bitmap brightOf;
    private final float[] brightMemo = new float[2];

    /** How light a part of the (blurred) picture is, 0 to 1; the part given as fractions of its width and height. */
    private float brightness(@Nullable Bitmap b, float l, float t, float r, float bt) {
        if (b == null || b.isRecycled()) return 0;
        int slot = t < 0.25f ? 1 : 0;
        if (b == brightOf && brightMemo[slot] >= 0) return brightMemo[slot];
        if (b != brightOf) {
            brightOf = b;
            brightMemo[0] = brightMemo[1] = -1;
        }
        float sum = 0;
        int n = 0;
        try {
            for (int y = 0; y < 6; y++) for (int x = 0; x < 10; x++) {
                int px = b.getPixel(Math.min(b.getWidth() - 1, Math.round(b.getWidth() * (l + (r - l) * (x + 0.5f) / 10))),
                        Math.min(b.getHeight() - 1, Math.round(b.getHeight() * (t + (bt - t) * (y + 0.5f) / 6))));
                sum += (0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px)) / 255f;
                n++;
            }
        } catch (RuntimeException e) {
            return 0;
        }
        return brightMemo[slot] = sum / n;
    }

    /** The top picture moves on by itself, unless you are on its buttons; the next one is fetched ahead of time. */
    private void heroTurn(long now, boolean live, List<Catalog.Title> feed) {
        if (!spotActive() || spotGeneration != Iptv.changes.get()) ensureSpotlight();   // a failed load retries on its short fuse, not the cache window
        int n = feed.size();
        if (n < 2) return;
        if (heroTurnedAt == 0) heroTurnedAt = now;
        // #84: the next title's backdrop (1280) and card (cardNeedPx), once per title — the exact keys its
        // bake will ask for, fire and forget (no callback, no bake, nothing redraws until rotation).
        Catalog.Title next = feed.get((posSel + 1) % n);
        int need = cardNeedPx();
        String curKey = feed.get(Math.max(0, Math.min(n - 1, posSel))).key();
        for (HeroPrefetch.Request r : heroPrefetch.plan(curKey, next.key(), next.heroBackdrop(),
                next.heroCardArt(need), next.heroBlurredPosterBackground(), need))
            ImageCache.get(r.url, null, null, r.width);
        ensureLogo(next);   // the next film's title art, ahead of time
        // The turn decision itself is Spotlight.shouldTurn: the spotlight turns even with the
        // focus on the hero row (the place you sit to watch it — refusing there froze it on its
        // first title, defect #17), and Lite mode slows it instead of freezing it; the fallback
        // shelf keeps its old rules (Lite freezes it, the hero row holds it).
        boolean spotlight = spotActive() && feed == spotlightFeed.cards;
        long fallbackMs = Math.max(HERO_MS, GlassBackdrop.intervalSeconds(prefs) * 1000L);
        if (!Spotlight.shouldTurn(spotlight, live, row == Row.ACTIONS, row == Row.NEW, Lite.on,
                now - lastInput, now - heroTurnedAt, fallbackMs)) return;
        posSel = (posSel + 1) % n;
        heroTurnedAt = now;
    }

    /** Left and Right at the ends of the hero's buttons: the previous or next title. */
    private void heroStep(int dir) {
        int n = feed().size();
        if (n == 0) return;
        posSel = Math.floorMod(posSel + dir, n);
        featSel = posSel;
        heroTurnedAt = SystemClock.uptimeMillis();
    }
    private long plateAt;

    /**
     * The chosen title's picture behind the whole of Home, and a small blurred copy for the glass. Made once per
     * title, away from the screen's own thread, so moving along the posters never stutters.
     */
    /** The picture asked for last: one that finishes after you've moved on is not shown. */
    private String homeArtWant;

    /**
     * #76/#78: prepares the hero background and card as two different pictures.
     * {@code bgKey} is a distinct wide backdrop by file address (never the
     * poster's address); when it is null and {@code blurBg} is set, the
     * background is a heavily blurred and darkened transform of the poster at
     * {@code cardKey} — a different bitmap from the sharp card, which is the
     * poster itself. #78 adds the content gate beside the address gate: a
     * sharp candidate whose loaded picture is the poster's picture (same art,
     * different file name) is blurred there too, in the bake below. With
     * neither key, the plain page shows. Live TV passes its still as both
     * keys (same address), so neither gate touches it, unchanged.
     */
    private void homeBackdropKey(@Nullable String bgKey, @Nullable String cardKey, boolean blurBg) {
        if (bgKey == null && cardKey != null) blurBg = true;
        String key = (bgKey == null ? "" : bgKey) + "\u0001" + (cardKey == null ? "" : cardKey) + "\u0001" + (blurBg ? 1 : 0);
        homeArtWant = key;
        if (bgKey == null && cardKey == null && homeArtFor != null) {
            homeArtFor = null;
            homeArtOld = null;
            homeArt = null;
            homeFrost = null;
            homeCard = null;
            GlassSheet.frost = null;
        }
        if (bgKey == null && cardKey == null) return;
        if (key.equals(homeArtFor) || key.equals(homeArtBaking)) return;
        String bgSource = blurBg ? cardKey : bgKey;
        Bitmap got = ImageCache.get(bgSource, this::imageArrived, null, 1280);
        if (got == null) return;
        Bitmap gotCard = cardKey == null || cardKey.equals(bgSource) ? got
                : ImageCache.get(cardKey, this::imageArrived, null, cardNeedPx());
        if (gotCard == null) return;
        homeArtBaking = key;
        final boolean blur = blurBg;
        new Thread(() -> {
            Bitmap full = null, blurred = null, cardBmp = null;
            try {
                // #78 content gate: a sharp candidate that is the poster's own picture under a
                // different file address is the poster too — blur it exactly like the poster-only
                // case. Only a candidate at a different address is compared, so live TV (its still
                // at both addresses) and the already-blurred poster fallback are untouched.
                boolean sameContent = !blur && bgKey != null && cardKey != null && gotCard != null
                        && !Artwork.samePicture(bgKey, cardKey)
                        && ArtworkContent.sameContent(got, gotCard);
                // #110: a decoded backdrop too small for the 1280x720 hero bake (a provider's
                // thumbnail-class wide picture) must never stretch sharp full-screen. With a
                // poster card to carry the hero it takes the blurred treatment instead (the
                // sharp card still shows); with no card, coverFill's own low-res fill treatment
                // (ArtStage.cover) is the fallback, so no second demotion is needed here.
                boolean lowBackdrop = !blur && cardKey != null
                        && PauseSaver.lowRes(got.getWidth(), got.getHeight(), 1280, 720);
                boolean useBlur = ArtworkContent.useBlurredBackground(blur, sameContent) || lowBackdrop;
                // The background fills the whole hero (#69): distinct wide art centre-cropped
                // sharp, or the poster's blurred and darkened transform (#76). See ArtStage.coverFill.
                full = ArtStage.coverFill(got);
                if (useBlur) full = blurredPosterBackground(full);
                blurred = WheelArt.glassCopy(full, 320, 1f);   // the plain picture, only blurred: what the glass shows
                cardBmp = cardKey == null ? null : gotCard;   // the sharp poster itself (#76), drawn framed over the background (#77)
            } catch (RuntimeException | OutOfMemoryError e) {
                android.util.Log.w("TVTown", "backdrop: " + Secrets.scrub(String.valueOf(e.getMessage())));
            }
            final Bitmap f = full, b = blurred, card = cardBmp;
            final int accent = b != null ? Frost.accent(b) : Frost.LILAC;
            post(() -> {
                if (f != null && key.equals(homeArtWant)) {   // still the one wanted
                    homeAccent = accent;
                    Frost.accentNow = accent;
                    if (homeArt != null) {
                        homeArtOld = homeArt;
                        homeFadeAt = SystemClock.uptimeMillis();
                        driveHeroFade();   // #83: frame-by-frame until the dissolve completes, then one steady invalidate
                    }
                    homeArt = f;
                    homeFrost = b;
                    GlassSheet.frost = b;
                    homeCard = card;
                    homeArtFor = key;
                }
                homeArtBaking = null;
                imageArrived();
            });
        }, "home-art").start();
    }

    /** #76: the blurred-poster background: the poster's fill heavily blurred and darkened (a different bitmap from the sharp card). */
    private static Bitmap blurredPosterBackground(Bitmap full) {
        Bitmap blurred = WheelArt.glassCopy(full, 640, 1f);
        Bitmap out = Bitmap.createBitmap(1280, 720, ImageCache.config(1280));
        Canvas cv = new Canvas(out);
        cv.drawBitmap(blurred, null, new Rect(0, 0, 1280, 720), new Paint(Paint.FILTER_BITMAP_FLAG));
        cv.drawColor(0x8C000000);
        blurred.recycle();
        return out;
    }

    /** Where the frosted plate belongs now (in screen pixels), or null when nothing on the glass is selected. */
    @Nullable
    private RectF plateTarget(boolean live, int[] zone, float[] rad) {
        if (!live) return null;
        switch (row) {
            case TOP:
                zone[0] = 0;
                rad[0] = TOP_H / 2f * k;
                if (navSel == 0 || navSel == 1) return null;   // search and mic show their own gold frames (#49, #50)
                return gr(topIconX(navSel), TOP_Y, TOP_ICON, TOP_H);
            case APPS:
                zone[0] = 1;
                rad[0] = 36 * k;
                return dockCell(appSlot(appSlots()));
            case CONT:
                if (inShelf()) return null;
                zone[0] = 2;
                rad[0] = 40 * k;
                return contPlate(contAt);
            case LIST:   // lifted into Continue's place while it has the focus
                if (inShelf()) return null;
                zone[0] = 5;
                rad[0] = 40 * k;
                RectF pp = posterPlate(listAtW, listFilms());   // the rows are lifted LIST_LIFT higher here
                if (!watchlist().isEmpty()) pp.offset(0, -LIST_LIFT * k);
                return pp;
            case RANDOM:
                zone[0] = 3;
                rad[0] = 36 * k;
                return homeTile(randSel);
            default:
                return null;
        }
    }

    /** The frosted plate on Home: it glides within a panel and appears at once when the selection enters another. */
    private void homePlate(Canvas c, long now, boolean live) {
        int[] zone = {-1};
        float[] rad = {32 * k};
        RectF target = plateTarget(live, zone, rad);
        if (target == null) {
            plateZone = -1;
            return;
        }
        if (zone[0] == 2 || zone[0] == 5) {   // Continue and My Watchlist: a crisp white frame round the picture, at once (no trail)
            plateZone = zone[0];
            plateA.set(target);
            plateB.set(target);
            c.save();
            if (zone[0] == 2) c.translate(0, REVEAL * k - revealShift);
            RectF ring = zone[0] == 5 && !watchlist().isEmpty()
                    ? new RectF(target.left + 17 * k, target.top + 11 * k, target.left + (27 + POSTER_W) * k, target.top + (21 + POSTER_H) * k)
                    : new RectF(target.left + 13 * k, target.top + 11 * k, target.right - 13 * k, target.bottom - 11 * k);
            gLine.setShader(null);
            gLine.setStrokeWidth(3.5f * k);
            gLine.setColor(Color.WHITE);
            c.drawRoundRect(ring, 20 * k, 20 * k, gLine);
            c.restore();
            return;
        }
        if (zone[0] != plateZone) {
            plateZone = zone[0];
            plateA.set(target);
            plateB.set(target);
            plateAt = 0;
        } else if (!target.equals(plateB)) {
            plateA.set(Frost.glide(plateA.left, plateB.left, now, plateAt), Frost.glide(plateA.top, plateB.top, now, plateAt),
                    Frost.glide(plateA.right, plateB.right, now, plateAt), Frost.glide(plateA.bottom, plateB.bottom, now, plateAt));
            plateB.set(target);
            plateAt = now;
        }
        plateNow.set(Frost.glide(plateA.left, plateB.left, now, plateAt), Frost.glide(plateA.top, plateB.top, now, plateAt),
                Frost.glide(plateA.right, plateB.right, now, plateAt), Frost.glide(plateA.bottom, plateB.bottom, now, plateAt));
        c.save();
        if (zone[0] == 1 || zone[0] == 3) c.translate(0, -revealShift);
        else if (zone[0] == 2) c.translate(0, REVEAL * k - revealShift);
        int tint = plateTint();
        if (tint != plateColB) {
            plateColA = (int) COLOURS.evaluate(Frost.glide(0, 1, now, plateColAt), plateColA, plateColB);
            plateColB = tint;
            plateColAt = now;
        }
        Frost.plate(c, plateNow, rad[0], k, (int) COLOURS.evaluate(Frost.glide(0, 1, now, plateColAt), plateColA, plateColB));
        c.restore();
    }

    // Home's plan, in design pixels: one margin of 80, the top capsule, the floating dock, and Continue below it.
    private static final int TOP_Y = 40, TOP_H = 72, TOP_ICON = 76, SEARCH_W = (int) TopSearch.ICON, CAPS_X = 1840 - 3 * TOP_ICON - 8, SEARCH_X = (int) TopSearch.leftOf(CAPS_X), MIC_X = (int) TopSearch.micLeft(SEARCH_X);   // #49/#50: search and mic icons stand on their own, left of the icons
    private static final int DOCK_TOP = 908, DOCK_H = 132, DOCK_GAP = 24, REVEAL = 340, CONT_TOP = 760, CONT_H = 272, CONT_FILM = 500, LIST_DROP = 330;   // My Watchlist sits LIST_DROP under Continue
    private static final float FOCUS_SCALE = 1.03f;
    private static final android.animation.ArgbEvaluator COLOURS = new android.animation.ArgbEvaluator();
    private int plateColA = Frost.LILAC, plateColB = Frost.LILAC, homeAccent = Frost.LILAC;
    private long plateColAt, revealAt;
    private float revealA, revealB, revealShift;

    private float topIconX(int i) {
        return 1840 - TOP_ICON * (5 - i);   // navSel 2, 3, 4: your button, Customize, your button (0 search, 1 mic stand left of the capsule)
    }

    /** How far Continue has come up (0 to 1): it shows while it has the focus. */
    private float revealNow(long now, boolean live) {
        float target = 0;   // Continue and My Watchlist are a shelf over the dock now (shelf()): nothing moves up
        if (target != revealB) {
            revealA = Frost.glide(revealA, revealB, now, revealAt);
            revealB = target;
            revealAt = now;
        }
        return Frost.glide(revealA, revealB, now, revealAt);
    }

    private float dockCellW() {
        return Math.min(200, (1760f - DOCK_GAP) / (appSlots().length + tilesOn().length));
    }

    private float dockX0() {
        return (1920 - dockCellW() * (appSlots().length + tilesOn().length) - DOCK_GAP) / 2;
    }

    private RectF dockBar() {
        return gr(dockX0(), DOCK_TOP, dockCellW() * (appSlots().length + tilesOn().length) + DOCK_GAP, DOCK_H);
    }

    private RectF dockCell(int j) {
        return gr(dockX0() + j * dockCellW(), DOCK_TOP, dockCellW(), DOCK_H);
    }

    /** The picture's own colour, which what is selected takes; each app has its brand's instead. */
    private int plateTint() {
        if (row == Row.APPS) {
            int[] slots = appSlots();
            if (slots.length > 0) return appTint(items.get(slots[appSlot(slots)]));
        }
        return homeAccent;
    }

    private int appTint(Item it) {
        String p = it.app != null ? it.app.pkg.toLowerCase(Locale.ROOT) : "";
        if (p.contains("appletv")) return 0xFF5C5C63;
        if (p.contains("graymatrix")) return 0xFF7B2CBF;
        if (p.contains("videolan")) return 0xFFD97400;
        return homeAccent;
    }

    /** The whole of a place in Continue, top to bottom, for the selected glass. */
    private RectF contPlate(int i) {
        return slotPlate(i - contScroll(), Integer.MAX_VALUE);   // the row slides: the chosen card stays in view
    }

    /** A place in a row of three wide cards and a small last tile, at Continue's height. */
    private RectF slotPlate(int i, int films) {
        return i >= films ? gr(80 + films * CONT_FILM, CONT_TOP, SEE_ALL_W, CONT_H) : gr(80 + i * CONT_FILM, CONT_TOP, CONT_FILM, CONT_H);
    }

    /** The See all tile: small, after the covers, and only when there are more than fit. */
    private static final int SEE_ALL_W = 240;

    /** My Watchlist's posters: big enough to read from the sofa on a large TV, with room between them. */
    /** Big enough to read from the sofa on a large TV (2:3), with room between them; the row lifts higher to fit them. */
    private static final int POSTER_W = 267, POSTER_H = 400, POSTER_STEP = POSTER_W + 44, LIST_LIFT = 120;

    private RectF posterPlate(int i, int films) {
        if (watchlist().isEmpty()) return slotPlate(0, 1);
        return gr(80 + (i - listScroll()) * POSTER_STEP, CONT_TOP, POSTER_STEP, POSTER_H + 32);
    }

    /** The first poster in view: the row slides so the chosen one is never past the fourth place. */
    private int listScroll() {
        return Math.max(0, Math.min(listAtW - 3, watchlist().size() - 5));
    }


    /** True while something is still moving, so the view keeps redrawing at full speed. */
    private boolean moving(long now) {
        if (plateZone >= 0 && now - plateAt < Frost.GLIDE_MS) return true;
        if (now - revealAt < Frost.GLIDE_MS) return true;
        if (homeArtOld != null) return true;
        if (sheet != null && ((sheet.open && sheet.t < 1) || !sheet.open || sheet.moving(now))) return true;
        return false;
    }

    private int contAt;

    /** Continue's places: up to three films, then a small tile (all of them, or the song playing). */
    private RectF contCell(int i) {
        RectF p = contPlate(i);
        return new RectF(p.left + 18 * k, p.top + 16 * k, p.right - 18 * k, p.bottom - 16 * k);
    }


    /** How much of Continue shows: up to three. */
    private int contShown() {
        return Math.min(3, contRow().size());
    }


    /** The first card in view: the row slides along so the chosen card is never past the third place. */
    private int contScroll() {
        return Math.max(0, Math.min(contAt - 2, contRow().size() - 3));
    }

    // ---- My Watchlist: what you saved in TV Town (Want to Watch) and in your apps; finished ones drop off ----

    /** One title on the watchlist: from TV Town (an entry) or from an app (a Cont to open). */
    private static final class WItem {
        Library.Entry entry;
        Cont app;

        String title() {
            return entry != null ? entry.title : app.title;
        }
    }

    private int listAtW;

    private List<WItem> watchlist() {
        if (watchlistFrame == drawFrame && watchlistMemo != null) return watchlistMemo;
        List<WItem> out = new ArrayList<>();
        if (Access.hidden(getContext(),"list")) { watchlistMemo = out; watchlistFrame = drawFrame; return out; }
        java.util.Set<String> have = new java.util.HashSet<>();
        for (Library.Entry e : myList()) {
            WItem w = new WItem();
            w.entry = e;
            out.add(w);
            if (e.title != null) have.add(e.title.trim().toLowerCase(Locale.ROOT));
        }
        java.util.Set<String> gone = prefs.getStringSet("wl_hidden", java.util.Collections.emptySet());
        for (Cont ct : appSaved) {
            if (ct.title == null || gone.contains(ct.title.trim().toLowerCase(Locale.ROOT)) || !have.add(ct.title.trim().toLowerCase(Locale.ROOT))) continue;
            WItem w = new WItem();
            w.app = ct;
            out.add(w);
        }
        watchlistMemo = out; watchlistFrame = drawFrame;
        return out;
    }

    private int listFilms() {
        return Math.max(1, watchlist().size());
    }

    /** The row: three covers with their names, then See all (where titles are removed or added). */
    private void homeWatchlist(Canvas c, List<WItem> wl) {
        float drop = LIST_DROP * k;
        rowHead(c, L10n.t("My Watchlist"), wl.size(), (CONT_TOP - 18) * k + drop);
        if (row == Row.LIST && wl.size() > 1) where(c, listAtW + 1, wl.size(), (CONT_TOP - 18) * k + drop);
        if (wl.isEmpty()) {
            RectF p = slotPlate(0, 1);
            upNext(c, new RectF(p.left + 18 * k, p.top + 16 * k + drop, p.right - 18 * k, p.bottom - 16 * k + drop), null);
            return;
        }
        int films = wl.size();
        for (int i = listScroll(); i < Math.min(films, listScroll() + 6); i++) {   // the sixth peeks in
            RectF p = posterPlate(i, films);
            RectF cell = new RectF(p.left + 22 * k, p.top + 16 * k + drop, p.left + 22 * k + POSTER_W * k, p.top + 16 * k + drop + POSTER_H * k);
            WItem w = wl.get(i);
            if (w.entry != null) posterCard(c, cell, w.entry.poster, w.entry.title, null);
            else posterCard(c, cell, w.app.image, w.app.title, source(w.app));
            Frost.posterRating(c,cell,MediaRating.label(w.entry != null ? w.entry.imdb : w.app.rating),k);
        }

    }

    private int contLast() {
        return Math.max(0, contRow().size() - 1);
    }

    private void homeContinue(Canvas c, boolean on) {
        List<Cont> cr = contRow();
        boolean own = contApp != null && cr != conts;
        rowHead(c, own ? L10n.t("Continue on ") + source(cr.get(0)) : L10n.t("Continue watching"), conts.isEmpty() ? 0 : cr.size(), (CONT_TOP - 18) * k);
        if (on && cr.size() > 1 && !conts.isEmpty()) where(c, contAt + 1, cr.size(), (CONT_TOP - 18) * k);
        if (conts.isEmpty()) {   // nothing half-watched yet
            RectF p = contCell(0);
            thumb(c, null, new RectF(p.left, p.top, p.right, p.top + 150 * k), WheelArt.Glyph.PLAY);
            c.drawText(fit(L10n.t("Nothing half-watched"), hCard, p.width()), p.left, p.bottom - 44 * k, hCard);
            c.drawText(fit("Start a movie or episode on IPTV", hSub, p.width()), p.left, p.bottom - 8 * k, hSub);
        } else for (int i = contScroll(); i < Math.min(cr.size(), contScroll() + 4); i++) homeWatch(c, contCell(i), cr.get(i));   // the fourth peeks in
    }

    /** A row's name, with how many there are in a small pill beside it. */
    private void rowHead(Canvas c, String name, int count, float base) {
        Paint head = new Paint(hHead);   // a soft shadow, so the name reads on a bright picture too
        head.setShadowLayer(8 * k, 0, 2 * k, 0xCC000000);
        c.drawText(name, 96 * k, base, head);
        if (count <= 0) return;
        String n = String.valueOf(count);
        Paint p = nk.inter(22, 700, 0, Color.WHITE);
        float x = 96 * k + hHead.measureText(name) + 16 * k, w = p.measureText(n) + 24 * k;
        RectF pill = new RectF(x, base - 26 * k, x + w, base + 4 * k);
        gFill.setShader(null);
        gFill.setColor(0x8C000000);
        c.drawRoundRect(pill, 15 * k, 15 * k, gFill);
        c.drawText(n, pill.left + 12 * k, base - 4 * k, p);
    }

    /** Where you are in a long row, at the right of its heading: "2 of 12". */
    private void where(Canvas c, int at, int of, float base) {
        Paint p = nk.inter(24, 600, 0, 0xD9FFFFFF);
        p.setShadowLayer(6 * k, 0, 2 * k, 0xCC000000);
        String w = at + L10n.t(" of ") + of;
        c.drawText(w, 1840 * k - p.measureText(w), base, p);
    }

    // ---- The shelf: Continue watching or My Watchlist above the dock, the title you're on filling the screen ----

    private long shelfAt;
    private List<Cont> warmedFor;
    private static final long SHELF_MS = 260;
    
    private final java.util.Map<String, String[]> shelfArt = new java.util.HashMap<>();
    private final java.util.Set<String> shelfAsked = new java.util.HashSet<>();

    /** #86: held TMDB season stills by episode number, read once per season from EpisodeStore. */
    private final java.util.Map<String, java.util.Map<Integer, String>> heldSeasonStills = new java.util.HashMap<>();

    /**
     * The held episode still for a Continue card's episode (#86): the TMDB season metadata
     * already stored when the series was opened ({@link EpisodeStore#readTmdbSeason}) —
     * never fetched here, so manual-only refresh holds. Null when not held: the series
     * backdrop stays the background. Sharpened toward the hero; the #78 content check
     * against the poster still applies at bake time.
     */
    @Nullable
    private String heldEpisodeStill(Catalog.Title resolved, Cont ct) {
        if (resolved == null || ct == null || ct.season <= 0 || ct.episode <= 0
                || resolved.iptvScope == null || resolved.id <= 0) return null;
        String key = resolved.iptvScope + "/" + resolved.id + "/" + ct.season;
        java.util.Map<Integer, String> stills = heldSeasonStills.get(key);
        if (stills == null) {
            stills = new java.util.HashMap<>();
            try {
                EpisodeStore.StoredSeason season = EpisodeStore.readTmdbSeason(
                        getContext(), resolved.iptvScope, resolved.id, ct.season);
                if (season != null) for (java.util.Map.Entry<Integer, Tmdb.Episode> e : season.episodes.entrySet())
                    if (ArtworkChoice.usable(e.getValue().still)) stills.put(e.getKey(), e.getValue().still);
            } catch (RuntimeException | OutOfMemoryError ignored) { }
            heldSeasonStills.put(key, stills);
        }
        String still = stills.get(ct.episode);
        return still == null ? null : Artwork.wideFull(still);   // #107: w1280 still behind the Continue shelf hero (was w780)
    }

    private boolean inShelf() {
        return row == Row.CONT || row == Row.LIST || row == Row.SMART;
    }

    /** The stored catalog title behind a Continue card (series resolve to the show), looked up once. */
    private Catalog.Title contTitle(Cont ct) {
        if (ct == null) return null;
        Catalog.Title held = ct.titleRef;
        if (held != null || ct.resolvedTried) return held;
        ct.resolvedTried = true;
        if (ct.stream == null) return null;
        IptvProgress p = ct.stream;
        String kind = p.seriesId > 0 ? Iptv.SERIES : ("series".equals(p.kind) ? Iptv.SERIES : p.kind);
        int id = p.seriesId > 0 ? p.seriesId : p.id;
        // #112: this runs from the draw paths (shelfPoster, shelved), so the lookup itself
        // must never touch the catalog on the calling thread — the first card used to open
        // the database (and may run its migrations) mid-frame on a cold start. Queue it
        // once per card on the work pool instead; until it lands the card draws from its
        // stored fields exactly as it did with no resolved title, and arrival redraws.
        Context ctx = getContext().getApplicationContext();
        work.execute(() -> {
            try { ct.titleRef = Iptv.get(ctx).cachedTitle(kind, id); }
            catch (Exception ignored) { ct.titleRef = null; }
            post(() -> { if (ct.titleRef != null) imageArrived(); });
        });
        return null;
    }

    /** What the shelf shows for one title: its words, its picture behind, its card. */
    private static final class Shelved {
        String title, app, picture, card, line, story, hint, details = "", cast = "";
        Catalog.Title resolvedTitle;   // Continue only (#76): the stored title behind the card, for the art split
        float frac = -1;
        int colour;
        boolean locked;   // #56: the title's item, category or containing list is locked
    }

    @Nullable
    private Shelved shelved() {
        if (row == Row.SMART) {
            SmartShelves.Shelf page = smartShelf(); if (page == null) return null;
            Catalog.Title t = smartTitle(); if (t == null) return null;
            Shelved card = new Shelved(); card.title = t.title; card.locked = titleLocked(t); card.app = L10n.t(page.label);
            card.line = L10n.t(Iptv.label(t.type));
            // #192: held OK offers Not interested / Watched here; Guest mode writes nothing, so its hint stays plain.
            card.hint = GuestMode.enabled(getContext()) ? L10n.t("OK to open")
                    : NotInterested.label(getContext(), "OK to open · hold OK for more");
            card.details = HeroText.detailsLine(t);
            card.story = card.locked ? "" : t.overview;   // #69: a locked title's story and cast stay off the hero
            card.cast = card.locked ? "" : HeroText.castLine(t.people, t.cast, 6);
            return card; // no backdrop fetch: cached poster is drawn on the card; stored details only, never an enrichment fetch
        }
        if (row == Row.CONT) {
            List<Cont> cr = contRow();
            if (cr.isEmpty()) return null;
            Cont ct = cr.get(Math.max(0, Math.min(contAt, cr.size() - 1)));
            Shelved s = new Shelved();
            s.title = HeroText.withEpisode(ct.title, ct.season, ct.episode);
            s.locked = contLocked(ct);
            s.app = source(ct);
            s.colour = tintFor(ct.pkg != null ? ct.pkg + " " + s.app : s.app);
            s.line = ct.line;
            s.story = ct.overview;
            s.card = ct.poster;
            // #69: the stored catalog title behind this card fills the hero — its
            // year, score, genres and story, its cast by name, and its clean wide
            // art behind the whole screen (replacing the burned-in app artwork the
            // old name lookup chased). The one displayed title may enrich once
            // through the existing per-title path; a locked title resolves
            // nothing and shows no story, details or cast.
            Catalog.Title resolved = s.locked ? null : contTitle(ct);
            s.resolvedTitle = resolved;
            if (resolved != null) {
                ensureDetails(resolved);
                s.details = HeroText.detailsLine(resolved);
                s.cast = HeroText.castLine(resolved.people, resolved.cast, 6);
                if (s.story == null || s.story.isEmpty()) s.story = resolved.overview;
                // #86: this episode's held still (a real scene from it) ahead of the series
                // backdrop; the card stays the poster. Locked titles never reach here
                // (resolved is null above), so no still is ever resolved for one.
                s.picture = Catalog.Title.withEpisodeStill(heldEpisodeStill(resolved, ct), resolved.heroBackdrop());
            }
            if (s.locked) s.story = "";
            if (s.picture == null) s.picture = ct.image;
            if ((s.picture == null || !ImageCache.canShow(s.picture)) && resolved == null) {
                String[] art = artByName(ct.title);
                if (art != null && art[0] != null) s.picture = art[0];
                if (!s.locked && art != null && art[1] != null && (s.story == null || s.story.isEmpty())) s.story = art[1];
            }
            if (s.card == null) s.card = s.picture;
            s.frac = ct.frac;
            s.hint = L10n.t("OK to resume  ·  hold OK for more");
            return s;
        }
        List<WItem> wl = watchlist();
        if (wl.isEmpty()) return null;
        WItem w = wl.get(Math.max(0, Math.min(listAtW, wl.size() - 1)));
        Shelved s = new Shelved();
        s.hint = L10n.t("OK to open");
        if (w.entry != null) {
            Library.Entry e = w.entry;
            s.title = e.title;
            s.locked = entryLocked(e);
            s.app = L10n.t("My Watchlist");
            s.colour = 0xFF9C84FF;
            s.card = e.poster;
            s.line = ("tv".equals(e.type) ? L10n.t("Series") : L10n.t("Film")) + (e.year > 0 ? " · " + e.year : "") + (e.imdb > 0 ? String.format(Lang.dates(), " · ★ %.1f", e.imdb) : "");   // #120: rating in the app locale
            String[] art = shelfArt.get(e.key);
            if (art == null) art = fixedArt(e.title);   // #108: a remembered picture fix for this saved title
            if (art == null) askArt(e);
            s.picture = art != null && art[0] != null ? art[0] : null;
            s.story = art != null ? art[1] : "";
        } else {
            s.title = w.app.title;
            s.app = source(w.app);
            s.colour = tintFor(w.app.pkg != null ? w.app.pkg + " " + s.app : s.app);
            s.picture = w.app.image;
            s.card = w.app.image;
            s.line = w.app.line;
            s.story = w.app.overview;
        }
        return s;
    }

    
    // ---- a wrong picture put right: the title you picked is remembered for that name ------------------------

    @Nullable
    private String[] fixedArt(String title) {
        String v = prefs.getString("fix:" + title.toLowerCase(Locale.ROOT), null);
        return v == null ? null : parseFixedArt(v);
    }

    /**
     * A remembered picture fix ("backdrop\u0001overview\u0001poster") as its three pieces,
     * empty ends reading as null; any other piece count reads as null. The separators are
     * found in place (#155): the stored string comes from a backup that may carry one of
     * ~20 MB, however many separators that makes. Pure.
     */
    @Nullable
    static String[] parseFixedArt(String v) {
        int first = v.indexOf('\u0001');
        if (first < 0) return null;
        int second = v.indexOf('\u0001', first + 1);
        if (second < 0 || v.indexOf('\u0001', second + 1) >= 0) return null;
        String head = v.substring(0, first), tail = v.substring(second + 1);
        return new String[]{head.isEmpty() ? null : head, v.substring(first + 1, second), tail.isEmpty() ? null : tail};
    }

    private String fixingTitle;
    private final List<Catalog.Title> fixFound = new ArrayList<>();

    
    private void fixTitle(String title) {
        if (title == null || title.isEmpty()) return;
        fixingTitle = title;
        listener.onAskText(L10n.t("The right title for ") + title, L10n.t("Its name, as on the app"), typed -> {
            if (typed == null || typed.trim().isEmpty()) return;
            Context ctx = getContext().getApplicationContext();
            new Thread(() -> {
                List<Catalog.Title> got = new ArrayList<>();
                try {
                    for (Catalog.Title t : Catalog.search(ctx, typed.trim(), 1).titles) if (got.size() < 8 && (t.poster() != null || t.backdropLarge() != null)) got.add(t);
                } catch (Exception ignored) {
                    // nothing found
                }
                post(() -> {
                    fixFound.clear();
                    fixFound.addAll(got);
                    if (got.isEmpty()) {
                        message(L10n.t("Nothing found. Try another name"));
                        return;
                    }
                    GlassSheet s = new GlassSheet(kit, L10n.t("Which one is it?"), WheelArt.Glyph.SEARCH, "fixpick");
                    s.popupW = 1000;
                    for (int i = 0; i < got.size(); i++) {
                        Catalog.Title t = got.get(i);
                        String line = t.title + (t.year > 0 ? "  (" + t.year + ")" : "") + "  ·  " + (t.isSeries() ? L10n.t("Series") : L10n.t("Film"));
                        s.rows.add(new GlassSheet.Row(GlassSheet.ACTION, line, kit.glyph(t.isSeries() ? WheelArt.Glyph.TV : WheelArt.Glyph.FILM, 38), "fixpick:" + i));
                    }
                    s.layout(getWidth(), getHeight(), 1000, Math.min(8, got.size()));
                    sheet = s;
                    invalidate();
                });
            }, "fix-search").start();
        });
    }

    private void fixPicked(int i) {
        if (fixingTitle == null || i < 0 || i >= fixFound.size()) return;
        Catalog.Title t = fixFound.get(i);
        String b = t.backdropLarge() != null ? t.backdropLarge() : "", p = t.poster() != null ? t.poster() : "";
        prefs.edit().putString("fix:" + fixingTitle.toLowerCase(Locale.ROOT), b + "\u0001" + (t.overview == null ? "" : t.overview) + "\u0001" + p).apply();
        shelfArt.remove("name:" + fixingTitle.toLowerCase(Locale.ROOT));
        shelfAsked.remove("name:" + fixingTitle.toLowerCase(Locale.ROOT));
        sheet = null;
        message(L10n.t("Fixed: ") + t.title);
        invalidate();
    }

    @Nullable
    private String[] artByName(String title) {
        String[] fixed = fixedArt(title);   // #108: a remembered picture fix wins over the guessed one
        if (fixed != null) return fixed;
        for (Cont ct : conts) if (title.equals(ct.title)) return new String[]{ct.image,"",ct.poster};
        return null;
    }

    
    @Nullable

    /** How many of the shorter name's words the other has (0..1); one-word names must match whole. */
    static float sharedWords(String a, String b) {
        java.util.Set<String> x = new java.util.HashSet<>(java.util.Arrays.asList(a.split(" "))), y = new java.util.HashSet<>(java.util.Arrays.asList(b.split(" ")));
        x.remove("");
        y.remove("");
        x.removeAll(java.util.Arrays.asList("the", "a", "an", "of", "and"));
        y.removeAll(java.util.Arrays.asList("the", "a", "an", "of", "and"));
        java.util.Set<String> small = x.size() <= y.size() ? x : y, big = small == x ? y : x;
        if (small.size() < 2) return 0;
        int n = 0;
        for (String w : small) if (big.contains(w)) n++;
        return n / (float) small.size();
    }

    /** A My Watchlist title as a wide card, like Continue's: its wide picture (else its poster, cropped wide). */
    private Cont asCard(WItem w) {
        if (w.entry == null) return w.app;
        Library.Entry e = w.entry;
        Cont ct = new Cont();
        ct.title = e.title;
        ct.titleRef = Library.fromEntry(e);
        ct.pkg = "watchlist";
        ct.rating = e.imdb;
        ct.app = L10n.t("My Watchlist");
        String[] art = shelfArt.get(e.key);
        if (art == null) art = fixedArt(e.title);   // #108
        if (art == null) askArt(e);
        ct.image = art != null && art[0] != null ? art[0] : e.poster;
        ct.poster = e.poster;
        ct.line = ("tv".equals(e.type) ? L10n.t("Series") : L10n.t("Film")) + (e.year > 0 ? " · " + e.year : "");
        return ct;
    }

    /** A saved title's wide picture and story, fetched once in the background. */
    private void askArt(Library.Entry e) {
        // Watchlist cards already carry the provider artwork.
    }

    @Nullable
    private String shelfPicture() {
        Shelved s = shelved();
        if (s == null) return null;
        return s.picture != null ? s.picture : s.card;   // no wide picture: its own card's, not someone else's
    }

    /**
     * The framed card's rendered width in px, for the sharp poster pick (#80: featured 493 at 1920,
     * shelf 369 — the TMDB ladder (Artwork.sharpen) picks w500 for both, the smallest size at or
     * above either width).
     */
    private int cardNeedPx() {
        return Math.max(1, Math.round(HeroLayout.CARD_W * (getWidth() / 1920f)));
    }

    private int shelfCardNeedPx() {
        return Math.max(1, Math.round(HeroLayout.SHELF_CARD_W * (getWidth() / 1920f)));
    }

    /**
     * The Continue shelf hero's art split (#76): {background, card, blur-flag}.
     * The background is wide art distinct from the card's poster; the card is
     * the resolved title's sharp poster (or the shelf card's own poster). A
     * wide picture that is the poster's own image never stays the background:
     * with no distinct wide art the background is the blurred poster.
     */
    private String[] shelfHeroPair() {
        Shelved s = shelved();
        if (s == null) return new String[]{null, null, null};
        int need = shelfCardNeedPx();   // #80: the shelf card stays 369 wide (w500 through the ladder, as featured)
        String card = s.resolvedTitle != null ? s.resolvedTitle.heroCardArt(need) : null;
        if (card == null && s.card != null) card = Artwork.sharpen(s.card, need);
        String bg = Artwork.fullBleed(s.picture, card);   // #107: the shelf background at full-screen size (w1280 wide, w780 poster-form), never a stretched thumbnail
        if (card != null && Artwork.samePicture(bg, card)) bg = null;
        boolean blur = bg == null && card != null;
        return new String[]{bg, card, blur ? "blur" : null};
    }

    /** How far the shelf has risen (0 to 1), smoothed. */
    private float shelfRise(long now) {
        if (Lite.on) return 1;
        float f = Math.max(0, Math.min(1, (now - shelfAt) / (float) SHELF_MS));
        if (f < 1) postInvalidateOnAnimation();
        return 1 - (1 - f) * (1 - f) * (1 - f);
    }

    // #190: shelfInfo's text layouts, reused across draws while the shelf title is unchanged.
    // shelfInfo is drawn directly (never in a recorded section) on every Home draw while the
    // shelf is up — the 140 ms tick and every glide frame — so its four StaticLayout builds
    // ran several times a second for as long as the shelf stayed open. The layouts (and the
    // paints they were built with) are rebuilt only when their key changes; the rise alpha
    // is re-applied to the cached paints each draw, exactly as it was set at build time.
    private StaticLayout shelfLineSl, shelfDetailsSl, shelfCastSl, shelfStoryLayout;
    private TextPaint shelfMetaTp, shelfStoryP;
    private int shelfStoryLines, shelfKeyRoom = -1;
    private float shelfKeyK = -1;
    private boolean shelfKeyFrac;
    private String shelfKeyLine, shelfKeyDetails, shelfKeyCast, shelfKeyStory;
    private int drawFrame, watchlistFrame = -1;
    private List<WItem> watchlistMemo;

    /** Whether the cached shelf layouts no longer match what this draw would build. Pure. */
    static boolean shelfLayoutsStale(String line, String details, String cast, String story, int roomPx, float k, boolean frac,
                                     String cLine, String cDetails, String cCast, String cStory, int cRoomPx, float cK, boolean cFrac) {
        return roomPx != cRoomPx || k != cK || frac != cFrac
                || !sameText(line, cLine) || !sameText(details, cDetails) || !sameText(cast, cCast) || !sameText(story, cStory);
    }

    private static boolean sameText(String a, String b) { return a == null ? b == null : a.equals(b); }

    /** The title you're on, on the left, as the top picture's words are: app, name, details, story, how far you got. */
    private void shelfInfo(Canvas c, long now) {
        Shelved s = shelved();
        if (s == null) return;
        float f = shelfRise(now);
        int a = Math.round(255 * f);
        float x = 80 * k, room = 960 * k;
        c.save();
        c.translate(0, (1 - f) * 16 * k);
        Paint name = nk.inter(64, 800, -0.02f, Color.WHITE);
        name.setShadowLayer(10 * k, 0, 2 * k, 0xB3000000);
        name.setAlpha(a);
        fitSize(name, s.title, room, 64, 40);
        // #81: the block starts at the top (SHELF_START) and flows down; #82: line, details and
        // cast wrap whole, never ellipsized. The tracking below mirrors HeroLayout.shelfBottom.
        String line = s.line == null ? "" : s.line.replace(" · " + s.app, "").replace(s.app, "").trim();
        if (line.endsWith("·")) line = line.substring(0, line.length() - 1).trim();
        String details = s.details == null ? "" : s.details;   // #69: year · score · genres · runtime
        String castText = s.cast == null || s.cast.isEmpty() ? "" : L10n.t("Cast") + ": " + s.cast;
        StaticLayout lineSl, detailsSl, castSl, storyLayout;
        int storyLines;
        if (shelfLayoutsStale(line, details, castText, s.story, Math.round(room), k, s.frac > 0,
                shelfKeyLine, shelfKeyDetails, shelfKeyCast, shelfKeyStory, shelfKeyRoom, shelfKeyK, shelfKeyFrac)) {
            Paint meta = nk.inter(24, 500, 0, Color.WHITE);
            meta.setShadowLayer(6 * k, 0, 1 * k, 0xCC000000);
            TextPaint metaTp = new TextPaint(meta);
            TextPaint story = new TextPaint(nk.inter(24, 400, 0, 0xE6FFFFFF));
            story.setShadowLayer(6 * k, 0, 1 * k, 0xCC000000);
            lineSl = line.isEmpty() ? null : wrapSl(line, metaTp, Math.round(room));
            detailsSl = details.isEmpty() ? null : wrapSl(details, metaTp, Math.round(room));
            castSl = castText.isEmpty() ? null : wrapSl(castText, metaTp, Math.round(room));
            float lineH = lineSl == null ? 0 : lineSl.getHeight() / k;
            float detailsH = detailsSl == null ? 0 : detailsSl.getHeight() / k;
            float castH = castSl == null ? 0 : castSl.getHeight() / k;
            boolean frc = s.frac > 0;
            // #73/#82: the story is laid out whole within the room; only a measured height that would
            // carry the pill past the 690 limit shortens it, line by line — never over the poster row.
            storyLayout = null;
            storyLines = 0;
            if (s.story != null && !s.story.isEmpty()) {
                storyLayout = storySl(s.story, story, Math.round(room), 0);
                storyLines = storyLayout.getLineCount();
                while (storyLines > 0 && HeroLayout.shelfBottom(lineH, detailsH, storyLayout.getHeight() / k, true, castH, frc)
                        > HeroLayout.SHELF_BOTTOM_LIMIT) {
                    storyLines--;
                    if (storyLines == 0) break;
                    storyLayout = storySl(wholeWords(s.story, story, Math.round(room), storyLines), story, Math.round(room), storyLines);
                }
            }
            shelfLineSl = lineSl; shelfDetailsSl = detailsSl; shelfCastSl = castSl; shelfStoryLayout = storyLayout;
            shelfMetaTp = metaTp; shelfStoryP = story; shelfStoryLines = storyLines;
            shelfKeyLine = line; shelfKeyDetails = details; shelfKeyCast = castText; shelfKeyStory = s.story;
            shelfKeyRoom = Math.round(room); shelfKeyK = k; shelfKeyFrac = frc;
        } else {
            lineSl = shelfLineSl; detailsSl = shelfDetailsSl; castSl = shelfCastSl; storyLayout = shelfStoryLayout;
            storyLines = shelfStoryLines;
        }
        shelfMetaTp.setAlpha(a);
        shelfStoryP.setAlpha(Math.round(0xE6 * f));
        float y = HeroLayout.SHELF_START * k;
        appTag(c, x, y, s.app, s.colour);
        y += (HeroLayout.SHELF_TITLE_DOWN) * k;   // the title baseline
        c.drawText(fit(s.title + lockSuffix(s.locked), name, room), x, y, name);
        if (lineSl != null) {
            c.save();
            c.translate(x, y + HeroLayout.SHELF_LINE_GAP * k);
            lineSl.draw(c);
            c.restore();
            y += (HeroLayout.SHELF_LINE_GAP * k) + lineSl.getHeight();
        }
        if (detailsSl != null) {
            c.save();
            c.translate(x, y + HeroLayout.SHELF_DETAILS_GAP * k);
            detailsSl.draw(c);
            c.restore();
            y += (HeroLayout.SHELF_DETAILS_GAP * k) + detailsSl.getHeight();
        }
        if (storyLayout != null && storyLines > 0) {
            c.save();
            c.translate(x, y + HeroLayout.SHELF_STORY_GAP * k);
            storyLayout.draw(c);
            c.restore();
            y += (HeroLayout.SHELF_STORY_GAP * k) + storyLayout.getHeight();
        }
        if (castSl != null) {   // #69/#82: the top-billed cast, by name, whole
            c.save();
            c.translate(x, y + HeroLayout.SHELF_CAST_GAP * k);
            castSl.draw(c);
            c.restore();
            y += (HeroLayout.SHELF_CAST_GAP * k) + castSl.getHeight();
        }
        if (s.frac > 0) {   // how far you got: a slim violet-to-pink line
            RectF track = new RectF(x, y + 18 * k, x + 260 * k, y + 26 * k);
            gFill.setShader(null);
            gFill.setColor(0x40FFFFFF);
            c.drawRoundRect(track, 4 * k, 4 * k, gFill);
            gFill.setColor(Color.WHITE);
            gFill.setShader(new LinearGradient(track.left, 0, track.right, 0, 0xFF8A6BFF, 0xFFD9468F, Shader.TileMode.CLAMP));
            c.drawRoundRect(track.left, track.top, track.left + track.width() * Math.min(1, s.frac), track.bottom, 4 * k, 4 * k, gFill);
            gFill.setShader(null);
            y += HeroLayout.SHELF_FRAC_H * k;
        }
        Paint hp = nk.inter(26, 700, 0, Color.WHITE);
        float hw = hp.measureText(s.hint) + 52 * k;
        RectF pill = new RectF(x, y + 12 * k, x + hw, y + 68 * k);
        c.saveLayerAlpha(pill.left - 10 * k, pill.top - 10 * k, pill.right + 10 * k, pill.bottom + 10 * k, a);
        Frost.hero(c, pill, pill.height() / 2, false, k);
        c.drawText(s.hint, pill.left + 26 * k, pill.centerY() + 9 * k, hp);
        c.restore();
        c.restore();
    }

    /** The shelf over the dock, on the right: both names above it, its cards sliding along, the chosen one framed. */
    private void shelf(Canvas c, long now) {
        boolean cont = row == Row.CONT;
        List<Cont> cr = contRow();
        List<WItem> wl = watchlist();
        int n = cont ? cr.size() : wl.size(), at = cont ? contAt : listAtW;
        if (n == 0) return;
        float f = shelfRise(now);
        float cw = 400, ch = 225, gap = 26, x0 = 80;   // from the left, as rows are; one card size for both rows, so swapping is smooth
        float top = DOCK_TOP - 40 - ch;
        c.save();
        c.translate(0, (1 - f) * 40 * k);
        int saved = c.saveLayerAlpha(0, (top - 70) * k, getWidth(), DOCK_TOP * k, Math.round(255 * f));
        // both names, the one showing bright; and where you are
        Paint on = nk.inter(30, 800, 0, Color.WHITE), off = nk.inter(30, 700, 0, 0x80FFFFFF), small = nk.inter(24, 600, 0, 0xCCFFFFFF);
        for (Paint p : new Paint[]{on, off, small}) p.setShadowLayer(8 * k, 0, 2 * k, 0xCC000000);
        float tx = x0 * k, ty = (top - 24) * k;
        String a1 = L10n.t("Continue watching"), a2 = L10n.t("My Watchlist");
        if (!conts.isEmpty()) {
            c.drawText(a1, tx, ty, cont ? on : off);
            tx += (cont ? on : off).measureText(a1) + 34 * k;
        }
        if (!wl.isEmpty()) {
            c.drawText(a2, tx, ty, cont ? off : on);
            tx += (cont ? off : on).measureText(a2) + 34 * k;
        }
        c.drawText("\u25BC " + (cont && !wl.isEmpty() ? "next" : "apps"), tx, ty, small);
        if (n > 1) {   // L10n.t("2 of 6"); nothing to count with one
            String where = (at + 1) + L10n.t(" of ") + n;
            c.drawText(where, 1840 * k - small.measureText(where), ty, small);
        }
        // the next titles' pictures, fetched ahead, so moving along doesn't wait for them
        for (int i = at - 1; i <= at + 2; i++) {
            if (i < 0 || i >= n || i == at) continue;
            String pic = cont ? cr.get(i).image : wl.get(i).entry != null ? null : wl.get(i).app.image;
            if (cont && ImageCache.canShow(pic)) {   // an app's title: its clean picture, looked up ahead
                String[] clean = artByName(cr.get(i).title);
                if (clean != null && clean[0] != null) pic = clean[0];
            }
            if (!cont && wl.get(i).entry != null) {
                String[] art = shelfArt.get(wl.get(i).entry.key);
                if (art == null) askArt(wl.get(i).entry);
                else pic = art[0];
            }
            if (pic != null) ImageCache.get(pic, null, null, 1280);
        }
        // the cards, sliding so the chosen one is never past the third in view
        int first = Math.max(0, at - 2);
        for (int i = first; i < Math.min(n, first + 5); i++) {
            float x = x0 + (i - first) * (cw + gap);
            if (x > 1920) break;
            RectF r = gr(x, top, cw, ch);
            homeWatch(c, r, cont ? cr.get(i) : asCard(wl.get(i)));
            if (i == at) {   // the chosen one: a crisp white frame
                gLine.setShader(null);
                gLine.setStrokeWidth(3.5f * k);
                gLine.setColor(Color.WHITE);
                c.drawRoundRect(r.left - 5 * k, r.top - 5 * k, r.right + 5 * k, r.bottom + 5 * k, 20 * k, 20 * k, gLine);
            }
        }
        c.restoreToCount(saved);
        c.restore();
    }

    /** Down in the corner: New this week → Continue watching → My Watchlist → the dock (rows with nothing are skipped). */
    private void coverDown() {   // Continue watching → My Watchlist → the app bar (pages with nothing are skipped)
        if (row == Row.CONT && !watchlist().isEmpty()) {
            listAtW = 0;
            setRow(Row.LIST);
        } else if ((row == Row.CONT || row == Row.LIST) && !smartPages().isEmpty()) {
            smartPage = smartAt = 0; setRow(Row.SMART);
        } else if (row == Row.SMART && smartPage + 1 < smartPages().size()) {
            smartPage++; smartAt = 0; floatRowOf = null; shelfAt = SystemClock.uptimeMillis();
        } else setRow(Row.APPS);
    }

    /** Down from the app bar: the first page of covers there is, or the "nothing yet" page. */
    private void openCovers() {
        contAt = 0;
        listAtW = 0;
        if (!conts.isEmpty()) setRow(Row.CONT);
        else if (!watchlist().isEmpty()) setRow(Row.LIST);
        else if (!smartPages().isEmpty()) { smartPage = smartAt = 0; setRow(Row.SMART); }
        else setRow(Row.NOTHING);
    }

    private long barAt;
    private static final long BAR_MS = 300;

    /** How much of the app bar shows (1 all, 0 none): it turns away as the covers come and back as they go. */
    private float barShown(long now) {
        boolean covers = inShelf() || row == Row.NOTHING;
        float f = Lite.on ? 1 : Math.max(0, Math.min(1, (now - barAt) / (float) BAR_MS));
        if (f < 1) postInvalidateOnAnimation();
        f = 1 - (1 - f) * (1 - f);
        return covers ? 1 - f : f;
    }

    /** The bar turning away: fading, and folding back toward its foot. */
    private int barLayer(Canvas c, float shown) {
        int saved = c.saveLayerAlpha(0, (DOCK_TOP - 12) * k, getWidth(), (DOCK_TOP + DOCK_H + 12) * k, Math.round(255 * shown));
        c.scale(1, 0.55f + 0.45f * shown, getWidth() / 2f, (DOCK_TOP + DOCK_H) * k);
        return saved;
    }

    /**
     * The covers in the app bar's place, with nothing behind them: the page's name, count and dots above; the chosen one
     * framed; a "+ Add more" tile after My Watchlist; a "nothing yet" line when there are none.
     */
    private void floatRow(Canvas c, long now) {
        float f = shelfRise(now);
        float cw = 200, ch = 300, gap = 24, x0 = 80, top = 736;   // tall covers, like Discover's
        int saved = c.saveLayerAlpha(0, (top - 50) * k, getWidth(), getHeight(), Math.round(255 * f));
        c.translate(0, (1 - f) * 46 * k);
        Paint head = nk.inter(28, 800, 0.01f, Color.WHITE), small = nk.inter(24, 700, 0, 0xD9FFFFFF);
        head.setShadowLayer(8 * k, 0, 2 * k, 0xCC000000);
        small.setShadowLayer(6 * k, 0, 2 * k, 0xCC000000);
        float base = (top - 16) * k;
        List<Row> pages = new ArrayList<>();
        if (!conts.isEmpty()) pages.add(Row.CONT);
        if (!watchlist().isEmpty()) pages.add(Row.LIST);
        for (SmartShelves.Shelf ignored : smartPages()) pages.add(Row.SMART);
        if (row == Row.NOTHING) {
            c.drawText(L10n.t("Continue watching and My Watchlist"), x0 * k, base, head);
            Paint line = nk.inter(26, 500, 0, Color.WHITE);
            line.setShadowLayer(8 * k, 0, 2 * k, 0xCC000000);
            String say = L10n.t("Films you start, and titles you save with + My List, appear here.");
            c.drawText(say, x0 * k, (top + 70) * k, line);
            Paint bp = nk.inter(24, 700, 0, Color.WHITE);
            float bx = x0 * k + line.measureText(say) + 32 * k, bw = bp.measureText(L10n.t("+ Browse Discover")) + 48 * k;
            RectF pill = new RectF(bx, (top + 34) * k, bx + bw, (top + 94) * k);
            Frost.hero(c, pill, pill.height() / 2, true, k);
            c.drawText(L10n.t("+ Browse Discover"), pill.left + 24 * k, pill.centerY() + 8 * k, bp);
            c.restoreToCount(saved);
            return;
        }
        boolean cont = row == Row.CONT;
        List<Cont> cr = contRow();
        List<WItem> wl = watchlist();
        boolean isSmart = row == Row.SMART;
        SmartShelves.Shelf smartPageShelf = isSmart ? smartShelf() : null;
        if (isSmart && smartPageShelf == null) { c.restoreToCount(saved); return; }
        List<Catalog.Title> smartTitles = isSmart ? smartItems() : java.util.Collections.emptyList();
        int n = isSmart ? smartTitles.size() : cont ? cr.size() : wl.size(), at = isSmart ? smartAt : cont ? contAt : listAtW;
        String name = isSmart ? L10n.t(smartPageShelf.label) : cont ? L10n.t("Continue watching") : L10n.t("My Watchlist");
        c.drawText(name, x0 * k, base, head);
        float hx = x0 * k + head.measureText(name) + 14 * k;
        String cnt = String.valueOf(n);
        Paint cp = nk.inter(21, 700, 0, Color.WHITE);
        RectF pillN = new RectF(hx, base - 26 * k, hx + cp.measureText(cnt) + 24 * k, base + 5 * k);
        gFill.setShader(null);
        gFill.setColor(0x8C000000);
        c.drawRoundRect(pillN, 15.5f * k, 15.5f * k, gFill);
        c.drawText(cnt, pillN.left + 12 * k, base - 3 * k, cp);
        float dx = pillN.right + 16 * k;
        int smartDot = 0;
        for (Row pg : pages) {   // which page of covers this is
            boolean selected = pg == row && (pg != Row.SMART || smartDot == smartPage);
            if (pg == Row.SMART) smartDot++;
            gFill.setColor(selected ? Color.WHITE : 0x66FFFFFF);
            float w = selected ? 22 * k : 9 * k;
            c.drawRoundRect(dx, base - 15 * k, dx + w, base - 6 * k, 4.5f * k, 4.5f * k, gFill);
            dx += w + 6 * k;
        }
        if (n > 1) {
            String where = Math.min(at + 1, n) + L10n.t(" of ") + n;
            c.drawText(where, 1840 * k - small.measureText(where), base, small);
        }
        // the same feel as the app bar: the frame glides to the next cover, the row slides after it
        float scrollTo = Math.max(0, at - 5);
        if (row != floatRowOf) {   // a new page: start in place
            floatRowOf = row;
            floatFrom = floatTo = at;
            floatScrollFrom = floatScrollTo = scrollTo;
            floatAt = 0;
        } else if (at != floatTo || scrollTo != floatScrollTo) {
            floatFrom = floatPos(now);
            floatScrollFrom = floatScroll(now);
            floatTo = at;
            floatScrollTo = scrollTo;
            floatAt = now;
        }
        float pos = floatPos(now), scroll = floatScroll(now);
        if (!Lite.on && now - floatAt < Theme.MOVE_MS) postInvalidateOnAnimation();
        int last = cont || isSmart ? n - 1 : n;   // My Watchlist ends with + Add more
        for (int i = Math.max(0, (int) Math.floor(scroll) - 1); i <= last; i++) {
            float x = x0 + (i - scroll) * (cw + gap);
            if (x > 1920) break;
            float gone = Math.max(0, Math.min(1, scroll - i));   // sliding off on the left: fading
            if (gone >= 1) continue;
            RectF r = gr(x, top, cw, ch);
            int fadeLayer = gone > 0 ? c.saveLayerAlpha(r.left - 10 * k, r.top - 10 * k, r.right + 10 * k, r.bottom + 20 * k, Math.round(255 * (1 - gone))) : -1;
            c.save();
            float lift = Math.max(0, 1 - Math.abs(i - pos));   // grows as the focus arrives, shrinks as it leaves
            if (lift > 0) {
                c.scale(1 + 0.07f * lift, 1 + 0.07f * lift, r.centerX(), r.centerY());
                if (lift > 0.5f) Frost.posterShadow(c, r, 18 * k, k);
            }
            if (i == n) {   // + Add more
                Frost.smoked(c, r, 18 * k, k);
                Paint ap = nk.inter(24, 700, 0, Color.WHITE);
                ap.setTextAlign(Paint.Align.CENTER);
                c.drawText("+", r.centerX(), r.centerY() - 4 * k, nk.inter(44, 300, 0, Color.WHITE));
                c.drawText(L10n.t("Add more"), r.centerX(), r.centerY() + 34 * k, ap);
            } else {
                gFill.setShader(null);   // a soft shadow under each cover, so it stands off the picture
                gFill.setColor(0x59000000);
                c.drawRoundRect(r.left + 4 * k, r.top + 10 * k, r.right + 4 * k, r.bottom + 14 * k, 18 * k, 18 * k, gFill);
                shelfPoster(c, r, isSmart ? smartCard(smartTitles.get(i)) : cont ? cr.get(i) : asCard(wl.get(i)));
            }
            if (lift > 0.5f) Frost.posterRing(c, r, 18 * k, k);   // the white edge hugs the chosen cover
            else Frost.posterDim(c, r, 18 * k);
            if (false) {
            }
            c.restore();
            if (fadeLayer >= 0) c.restoreToCount(fadeLayer);
        }
        c.restoreToCount(saved);
    }

    private Row floatRowOf;
    private float floatFrom, floatTo, floatScrollFrom, floatScrollTo;
    private long floatAt;

    /** Where the frame is now: a quick, soft glide (like the app bar's glass). */
    private float floatPos(long now) {
        if (Lite.on) return floatTo;
        float f = Math.max(0, Math.min(1, (now - floatAt) / 260f));
        f = 1 - (1 - f) * (1 - f) * (1 - f);
        return floatFrom + (floatTo - floatFrom) * f;
    }

    /** How far the row has slid: the app bar's own slide. */
    private float floatScroll(long now) {
        if (Lite.on) return floatScrollTo;
        return floatScrollFrom + (floatScrollTo - floatScrollFrom) * Theme.progress(now, floatAt, Theme.MOVE_MS);
    }




    /** One small poster: the picture, its name and a small tag at the foot, darker the further it is from the front. */
    private void coverCard(Canvas c, RectF r, String[] card, int ring) {
        float rad = 12 * k;
        Bitmap img = card[0] != null ? ImageCache.get(card[0], this::imageArrived, null, 300) : null;
        if (img != null) coverImage(c, img, r, rad, 255, 0.5f);
        else {
            gFill.setShader(null);
            gFill.setColor(0xFF1C1C22);
            c.drawRoundRect(r, rad, rad, gFill);
            icon(c, WheelArt.Glyph.FILM, 40, r.centerX(), r.top + r.height() * 0.38f, 180);
        }
        c.save();
        android.graphics.Path round = new android.graphics.Path();
        round.addRoundRect(r, rad, rad, android.graphics.Path.Direction.CW);
        c.clipPath(round);
        gFill.setColor(Color.WHITE);
        gFill.setShader(new LinearGradient(0, r.top + r.height() * 0.45f, 0, r.bottom, 0x00000000, 0xE0000000, Shader.TileMode.CLAMP));
        c.drawRect(r, gFill);
        gFill.setShader(null);
        if (!card[3].isEmpty()) {   // how far in: a thin line along the foot
            float f = Float.parseFloat(card[3]);
            gFill.setColor(0x40FFFFFF);
            c.drawRect(r.left, r.bottom - 5 * k, r.right, r.bottom, gFill);
            gFill.setColor(Color.WHITE);
            gFill.setShader(new LinearGradient(r.left, 0, r.right, 0, 0xFF8A6BFF, 0xFFD9468F, Shader.TileMode.CLAMP));
            c.drawRect(r.left, r.bottom - 5 * k, r.left + r.width() * Math.min(1, f), r.bottom, gFill);
            gFill.setShader(null);
        }
        if (ring > 0) {   // further away: darker
            gFill.setColor(ring == 1 ? 0x73000000 : 0xA6000000);
            c.drawRect(r, gFill);
        }
        c.restore();
        if (ring == 0) {
            Paint nm = nk.inter(17, 800, 0, Color.WHITE);
            nm.setShadowLayer(4 * k, 0, 1 * k, 0xCC000000);
            nm.setTextAlign(Paint.Align.CENTER);
            c.drawText(fit(card[1], nm, r.width() - 14 * k), r.centerX(), r.bottom - 34 * k, nm);
            Paint tg = nk.inter(13, 800, 0.06f, Color.WHITE);   // #116: was 11, the smallest live text in the app — unreadable from the sofa
            float tw = tg.measureText(L10n.t(card[2])) + 20 * k;
            RectF pill = new RectF(r.centerX() - tw / 2, r.bottom - 28 * k, r.centerX() + tw / 2, r.bottom - 8 * k);
            gFill.setColor(Color.WHITE);
            gFill.setShader(new LinearGradient(pill.left, 0, pill.right, 0, 0xFF5D45D6, 0xFF973A8C, Shader.TileMode.CLAMP));
            c.drawRoundRect(pill, pill.height() / 2, pill.height() / 2, gFill);
            gFill.setShader(null);
            c.drawText(L10n.t(card[2]), pill.left + 10 * k, pill.bottom - 5.5f * k, tg);
        }
    }


    /** A My Watchlist poster: the picture, tall, with the app it's on in a small tag at its foot. */
    private void posterCard(Canvas c, RectF r, @Nullable String image, String title, @Nullable String app) {
        float rad = 16 * k;
        int need = Math.round(r.width() * 1.1f);   // #70: the smallest TMDB size sharp at this poster's width
        Bitmap img = image != null ? ImageCache.get(Artwork.sharpen(image, need), this::imageArrived, null, need) : null;
        if (img != null) coverImage(c, img, r, rad, 255, 0.5f);
        else {   // no picture yet: its name on a dark card
            gFill.setShader(null);
            gFill.setColor(0x26FFFFFF);
            c.drawRoundRect(r, rad, rad, gFill);
            icon(c, WheelArt.Glyph.FILM, 44, r.centerX(), r.centerY() - 40 * k, 200);
            TextPaint tp = new TextPaint(hSub);
            tp.setColor(Color.WHITE);
            StaticLayout sl = StaticLayout.Builder.obtain(title, 0, title.length(), tp, Math.round(r.width() - 24 * k)).setMaxLines(3)
                    .setEllipsize(TextUtils.TruncateAt.END).setAlignment(android.text.Layout.Alignment.ALIGN_CENTER).build();
            c.save();
            c.translate(r.left + 12 * k, r.centerY());
            sl.draw(c);
            c.restore();
        }
        if (app != null) appTag(c, r.left + 10 * k, r.bottom - 44 * k, app, tintFor(app));
    }

    /** A small dark tag with the app's colour dot and name, on a picture. */
    private void appTag(Canvas c, float x, float top, String app, int colour) {
        Paint p = nk.inter(19, 700, 0, Color.WHITE);
        float w = p.measureText(app) + 46 * k, h = 34 * k;
        RectF t = new RectF(x, top, x + w, top + h);
        gFill.setShader(null);
        gFill.setColor(0xA6000000);
        c.drawRoundRect(t, h / 2, h / 2, gFill);
        gFill.setColor(colour | 0xFF000000);
        c.drawCircle(t.left + 17 * k, t.centerY(), 5 * k, gFill);
        c.drawText(app, t.left + 30 * k, t.centerY() + 7 * k, p);
    }

    
    private int tintFor(String app) {
        String a = app.toLowerCase(Locale.ROOT);
        if (a.contains("apple")) return 0xFFB0B0B8;
        if (a.contains("sony")) return 0xFFFF8A2B;
        if (a.contains("vlc") || a.contains("videolan")) return 0xFFFF8800;
        return 0xFF9C84FF;
    }

    private RectF homeTile(int i) {
        return gr(dockX0() + appSlots().length * dockCellW() + DOCK_GAP + Math.max(0, tilePos(i)) * dockCellW(), DOCK_TOP, dockCellW(), DOCK_H);
    }

    
    private int[] tilesOn() {
        Context c = getContext();
        boolean s = Features.on(c, Features.SURPRISE) && !Access.hidden(c,"live"), m = Features.on(c, Features.MOVIES) && !Access.hidden(c,"movie"), u = Features.on(c, Features.SERIES) && !Access.hidden(c,"tv");
        int key = (s ? 1 : 0) | (m ? 2 : 0) | (u ? 4 : 0);
        if (key == tilesKey && tilesMemo != null) return tilesMemo;
        int[] all = new int[4];
        int n = 0;
        if (s) all[n++] = 0;
        if (m) all[n++] = 1;
        if (u) all[n++] = 2;
        all[n++] = 3;
        tilesKey = key;
        return tilesMemo = Arrays.copyOf(all, n);
    }

    private int[] tilesMemo;
    private int tilesKey = -1;

    private int tilePos(int id) {
        int[] t = tilesOn();
        for (int i = 0; i < t.length; i++) if (t[i] == id) return i;
        return -1;
    }

    /** A picture filling a rectangle with rounded corners. */
    private void thumb(Canvas c, @Nullable Bitmap img, RectF r, WheelArt.Glyph blank) {
        if (img != null) coverImage(c, img, r, 20 * k, 255, 0.2f);
        else {
            gFill.setShader(null);
            gFill.setColor(0x1FFFFFFF);
            c.drawRoundRect(r, 20 * k, 20 * k, gFill);
            icon(c, blank, 56, r.centerX(), r.centerY(), 170);
        }
    }

    private static final WheelArt.Glyph[] TOP_GLYPHS = {WheelArt.Glyph.SEARCH, WheelArt.Glyph.TV, WheelArt.Glyph.SLIDERS, WheelArt.Glyph.GEAR};
    private void homeTop(Canvas c, boolean live) {
        Date d = new Date();
        String t = timeFmt.format(d) + " " + ampmFmt.format(d).toLowerCase(Locale.ROOT);
        Paint tp = nk.inter(40, 600, 0, Color.WHITE);
        tp.setShadowLayer(4 * k, 0, 1 * k, 0x8C000000);
        c.drawText(t, 80 * k, 90 * k, tp);
        float x = 80 * k + tp.measureText(t) + 28 * k;
        Paint dp = nk.inter(24, 500, 0, Color.WHITE);
        dp.setShadowLayer(4 * k, 0, 1 * k, 0x8C000000);
        String date = new SimpleDateFormat(Lang.datePattern(), Lang.dates()).format(d);
        c.drawText(date, x, 88 * k, dp);
        x += dp.measureText(date);
        Weather.Now w = Weather.current();
        if (w != null) {   // beside the date: the sky and the temperature
            x += 24 * k;
            c.drawText(w.symbol, x, 88 * k, dp);
            c.drawText(w.temperature, x + dp.measureText(w.symbol) + 8 * k, 88 * k, dp);
        }
        float cy = (TOP_Y + TOP_H / 2f) * k;
        RectF mf = gr(MIC_X, TOP_Y, SEARCH_W, TOP_H);   // #50: the microphone, beside the search icon — OK listens at once
        Frost.micIconButton(c, mf, k, live && row == Row.TOP && navSel == 1);
        RectF sf = gr(SEARCH_X, TOP_Y, SEARCH_W, TOP_H);   // #49: the search icon, left of the icons — OK opens search
        Frost.searchIconButton(c, sf, k, live && row == Row.TOP && navSel == 0);
        for (int i : new int[]{2, 4}) {   // your two buttons, Customize between them
            Bitmap b = LineIcon.icon(topIcon(topButton(i)), 34 * k);
            c.drawBitmap(b, (topIconX(i) + TOP_ICON / 2f) * k - b.getWidth() / 2f, cy - b.getHeight() / 2f, nImg);
        }
        icon(c, TOP_GLYPHS[2], 34, (topIconX(3) + TOP_ICON / 2f) * k, cy, 255);
    }

    // ---- the top bar's two buttons of your choice (Customize → Home) -------------------------------------

    static final String[] TOP_CHOICES = {"inputs", "settings", "bluetooth", "wifi", "screensaver", "memory", "control"};

    static String topName(String id) {
        switch (id) {
            case "inputs": return L10n.t("Inputs");
            case "settings": return L10n.t("TV settings");
            case "bluetooth": return L10n.t("Bluetooth");
            case "wifi": return L10n.t("Wi-Fi");
            case "screensaver": return L10n.t("Screensaver");
            case "memory": return L10n.t("Free up memory");
            case "control": return L10n.t("Control Center");
            default: return id;
        }
    }

    private static String topIcon(String id) {
        switch (id) {
            case "inputs": return "tv";
            case "settings": return "gear";
            case "bluetooth": return "bt";
            case "wifi": return "wifi";
            case "screensaver": return "moon";
            case "memory": return "chip";
            case "control": return "pulse";
            default: return "gear";
        }
    }

    /** Slot 2 (left of Customize) or 4 (right of it), in navSel numbers (#50). */
    private String topButton(int slot) {
        String v = prefs.getString(slot == 2 ? "top_left" : "top_right", slot == 2 ? "inputs" : "settings");
        return java.util.Arrays.asList(TOP_CHOICES).contains(v) ? v : slot == 2 ? "inputs" : "settings";
    }

    private void topAction(String id) {
        if (java.util.Arrays.asList("settings","wifi","bluetooth").contains(id)) gate("system",() -> runTopAction(id));
        else if ("memory".equals(id)) gate("apps",() -> runTopAction(id));   // #118: Cleanup disables apps
        else runTopAction(id);
    }
    private void runTopAction(String id) {
        Context c = getContext();
        switch (id) {
            case "inputs": openInputs(); break;
            case "settings": listener.onSystemSettings(); break;
            case "bluetooth": openBluetooth(null); invalidate(); break;
            case "wifi":
                try {
                    c.startActivity(new Intent(android.provider.Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Exception e) {
                    listener.onSystemSettings();
                }
                break;
            case "screensaver":
                if (!Screensavers.tryNow(c)) message(L10n.t("This TV can't start it from here: it starts on its own when the TV is idle"));
                break;
            case "memory": c.startActivity(new Intent(c, CleanupActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); break;
            case "control": openControlCenter(); break;
            default: break;   // a stored choice from a removed feature: nothing to open
        }
    }

    private final RectF wholeScreenRect = new RectF();

    /** The whole screen, which is what the blurred picture is laid over. */
    private RectF wholeScreen() {
        wholeScreenRect.set(0, 0, getWidth(), getHeight());
        return wholeScreenRect;
    }

    /** The hero's words: a small cyan label, the title large, details, two lines, Watch Now and More Info. */
    private void homeHero(Canvas c, @Nullable Catalog.Title t, boolean live) {
        // #81/#82: the info block starts at the top (FEATURED_TITLE_TOP) and text may run to
        // FEATURED_LIGHTER_W from x 80 — ending at 1267, a clear 80px margin left of the card (1347).
        float x = HeroLayout.FEATURED_X * k, wide = ((Frost.lighter || Frost.simple) ? HeroLayout.FEATURED_LIGHTER_W : HeroLayout.FEATURED_W) * k;   // #87: Simple draws no card, so its words take the card look's width
        boolean on = live && row == Row.ACTIONS;
        if (t == null) {
            if (!Access.hidden(getContext(),"featured")) {
                hTitle.setTextSize(64 * k);
                c.drawText(fit((IptvAccount.get(getContext()) == null ? "Connect your IPTV library" : freshLoading && fresh.isEmpty() ? "Loading your IPTV library…" : "Your IPTV library"), hTitle, wide), x, HeroLayout.FEATURED_TITLE_BASELINE * k, hTitle);
                hTitle.setTextSize(88 * k);
                String sub = (IptvAccount.get(getContext()) == null ? "Connect an IPTV source in Settings." : freshFailed ? "Could not reach the IPTV server." : "Explore movies, series and live TV.");
                c.drawText(fit(sub, hOver, wide), x, HeroLayout.FEATURED_META_BASELINE * k, hOver);
                float subH = wrapSl(sub, new TextPaint(hOver), Math.round(wide)).getHeight() / k;
                float btnTop = HeroLayout.featuredButtonsFoot(HeroLayout.FEATURED_TITLE_BLOCK, subH, 0, false, 0, false)
                        - HeroLayout.FEATURED_BUTTON_H;
                heroButton(c, gr(80, btnTop, 280, 72), (IptvAccount.get(getContext()) == null ? "Connect IPTV" : "Discover"), 0, true, on);
            }
            return;
        }
        boolean locked = titleLocked(t);
        String castNames = HeroLayout.heroCast(t, locked, 6);
        java.util.List<Services.Person> heads = HeroLayout.heroHeads(t, locked, HeroLayout.HEAD_MAX);   // #85: the same top-billed names, as portraits; none when locked
        float headH = HeroLayout.headBlockH(!heads.isEmpty());
        String ov = locked || t.overview == null ? "" : t.overview;   // #69: a locked title's story and cast stay off the hero
        // #81: the title (or its logo art) starts at FEATURED_TITLE_TOP in every case — no mid-screen
        // nudge when there is no story/cast. A logo is drawn from that same top, so it never reaches
        // up into the clock row; the meta flows below however tall the title block measured.
        float titleBlockH = HeroLayout.FEATURED_TITLE_BLOCK;
        Bitmap logo = t.logoUrl != null ? ImageCache.get(t.logoUrl, this::imageArrived, null, 500) : null;
        if (logoWaiting(t)) {
            // Its logo is on the way: the space stays empty rather than flashing the name in type first.
        } else if (logo != null && logo.getWidth() > 0 && !Frost.darkLogo(logo)) {   // the film's own title art; a dark one wouldn't read, so its name is set instead
            float sc = Math.min(Math.min(620 * k, wide) / logo.getWidth(), 170 * k / logo.getHeight());
            float lw = logo.getWidth() * sc, lh = logo.getHeight() * sc;
            c.drawBitmap(logo, null, new RectF(x, HeroLayout.FEATURED_TITLE_TOP * k, x + lw, HeroLayout.FEATURED_TITLE_TOP * k + lh), nImg);
            titleBlockH = lh / k;
        } else {
            fitSize(hTitle, t.title, wide * 0.97f, 88, 48);
            c.drawText(fit(t.title, hTitle, wide), x, HeroLayout.FEATURED_TITLE_BASELINE * k, hTitle);
            hTitle.setTextSize(88 * k);
        }
        List<String> meta = new ArrayList<>();
        meta.add(spotActive() ? Spotlight.sourceLabel(t) : "IPTV");
        meta.add(spotActive() ? Iptv.label(t.type) : spotlightFeed != null && !spotlightFeed.cards.isEmpty() ? topSourceName("new") : newLabel(t));   // a spotlight title names its kind; a shelf title names its shelf
        String rating = Spotlight.ratingText(t);   // #45: the TMDB score, when the title carries one
        if (rating != null) meta.add(rating);
        String aired = Spotlight.dateText(t);   // #45: full airing/release date, else the year
        if (aired != null) meta.add(aired);
        if (!t.genres.isEmpty()) meta.add(t.genres.replace(",", " ·"));
        if (t.runtime > 0) meta.add(t.runtime >= 60 ? t.runtime / 60 + " h " + t.runtime % 60 + L10n.t(" min") : t.runtime + L10n.t(" min"));
        if (locked) meta.add("🔒");   // #56: the hero title is locked (item, category or list)
        // #82: meta and cast are wrapping layouts — every line shown, never ellipsized. The flow
        // below mirrors HeroLayout.featuredTextBottom exactly.
        StaticLayout metaSl = wrapSl(TextUtils.join(" · ", meta), new TextPaint(hMeta), Math.round(wide));
        float metaH = metaSl.getHeight() / k;
        TextPaint cp = new TextPaint(hMeta);
        cp.setAlpha(230);
        String castText = castNames.isEmpty() ? "" : L10n.t("Cast") + ": " + castNames;
        StaticLayout castSl = castText.isEmpty() ? null : wrapSl(castText, cp, Math.round(wide));
        float castH = castSl == null ? 0 : castSl.getHeight() / k;
        TextPaint tp = new TextPaint(hOver);
        // #82: the synopsis is laid out whole at the full info width. Only a measured height whose
        // flowing buttons would pass the dock limit shortens it, line by line — never the cast/meta,
        // and never silently to one line as #72 did.
        String fullOv = ov;
        StaticLayout sl = storySl(fullOv, tp, Math.round(wide), 0);
        int storyLines = ov.isEmpty() ? 0 : sl.getLineCount();
        while (storyLines > 0 && HeroLayout.featuredButtonsFoot(titleBlockH, metaH, sl.getHeight() / k, true, castH, castSl != null, headH)
                > HeroLayout.FEATURED_BOTTOM_LIMIT) {
            storyLines--;
            if (storyLines == 0) break;
            sl = storySl(wholeWords(fullOv, tp, Math.round(wide), storyLines), tp, Math.round(wide), storyLines);
        }
        float bottom = (HeroLayout.FEATURED_TITLE_TOP + titleBlockH + HeroLayout.FEATURED_META_GAP) * k;
        c.save();
        c.translate(x, bottom);
        metaSl.draw(c);
        c.restore();
        bottom += metaSl.getHeight();
        if (storyLines > 0) {
            c.save();
            c.translate(x, bottom + HeroLayout.FEATURED_STORY_GAP * k);
            sl.draw(c);
            c.restore();
            bottom += (HeroLayout.FEATURED_STORY_GAP * k) + sl.getHeight();
        }
        if (castSl != null) {   // #69/#82: the top-billed cast, by name, whole, under the story
            float gap = (storyLines > 0 ? HeroLayout.FEATURED_CAST_GAP : HeroLayout.FEATURED_STORY_GAP) * k;
            c.save();
            c.translate(x, bottom + gap);
            castSl.draw(c);
            c.restore();
            bottom += gap + castSl.getHeight();
        }
        if (!heads.isEmpty()) {   // #85: cast headshots under the cast line (featured hero only — see HeroLayout)
            float hy = bottom + HeroLayout.HEAD_GAP_TOP * k;
            TextPaint cap = new TextPaint(hMeta);
            cap.setTextSize(20 * k);
            cap.setAlpha(230);
            Paint ini = nk.inter(44, 700, 0, 0xFFD4A64A);   // NoirKit gold initials on the placeholder plate
            ini.setShadowLayer(4 * k, 0, 1 * k, 0x8C000000);
            float rad = HeroLayout.HEAD_RADIUS * k;
            for (int i = 0; i < heads.size(); i++) {
                Services.Person person = heads.get(i);
                float hx = x + i * (HeroLayout.HEAD_W + HeroLayout.HEAD_GAP_X) * k;
                RectF cell = new RectF(hx, hy, hx + HeroLayout.HEAD_W * k, hy + HeroLayout.HEAD_H * k);
                Bitmap photo = person.photo != null && ArtworkChoice.usable(person.photo)
                        ? ImageCache.get(person.photo, this::imageArrived, null, Math.round(140 * k)) : null;   // #116: the head is 112*k wide; a fixed 185 decoded soft on a 4K set (224 wide shown)
                if (photo != null) {
                    Frost.posterShadow(c, cell, rad, k);
                    c.save();
                    clip.reset();
                    clip.addRoundRect(cell, rad, rad, Path.Direction.CW);
                    c.clipPath(clip);
                    float[] sr = HeroLayout.posterSourceRect(photo.getWidth(), photo.getHeight());
                    c.drawBitmap(photo, new Rect(Math.round(sr[0]), Math.round(sr[1]), Math.round(sr[2]), Math.round(sr[3])), cell, nImg);
                    c.restore();
                } else {   // no profile art held: a clean smoked plate with the person's initials, never a broken image
                    Frost.smoked(c, cell, rad, k);
                    String iniText = HeroText.initials(person.name);
                    c.drawText(iniText, cell.centerX() - ini.measureText(iniText) / 2, cell.centerY() + ini.getTextSize() * 0.36f, ini);
                }
                Frost.posterRing(c, cell, rad, k);
                c.drawText(fit(person.name.trim(), cap, cell.width()), cell.left, cell.bottom + 24 * k, cap);
            }
            bottom += HeroLayout.headBlockH(true) * k;
        }
        float buttonsTop = bottom + HeroLayout.FEATURED_BUTTON_GAP * k;   // #81: buttons flow below the cast
        String badge = Spotlight.badge(t);
        if (badge != null) {
            // Trending, but not his to play: one honest button (its info) and the badge beside
            // it — never a Watch now that goes nowhere.
            float wW = hBtn.measureText(L10n.t("More info")) + 112 * k;
            RectF w = new RectF(x, buttonsTop, x + wW, buttonsTop + HeroLayout.FEATURED_BUTTON_H * k);
            heroButton(c, w, L10n.t("More info"), 2, true, on && actSel == 0);
            float bw = hMeta.measureText(badge) + 48 * k;
            RectF pill = new RectF(w.right + 16 * k, buttonsTop, w.right + 16 * k + bw, buttonsTop + HeroLayout.FEATURED_BUTTON_H * k);
            smoked(c, pill, pill.height() / 2, 160);
            hMeta.setAlpha(255);
            c.drawText(badge, pill.left + 24 * k, pill.centerY() + hMeta.getTextSize() * 0.36f, hMeta);
            return;
        }
        float gap = 16 * k, wW = hBtn.measureText(L10n.t("Watch now")) + 112 * k, mW = hBtn.measureText(L10n.t("More info")) + 112 * k;
        RectF w = new RectF(x, buttonsTop, x + wW, buttonsTop + HeroLayout.FEATURED_BUTTON_H * k),
                m = new RectF(w.right + gap, buttonsTop, w.right + gap + mW, buttonsTop + HeroLayout.FEATURED_BUTTON_H * k);
        heroButton(c, w, L10n.t("Watch now"), 1, true, on && actSel == 0);
        heroButton(c, m, L10n.t("More info"), 2, false, on && actSel == 1);
    }

    /**
     * A spotlight title that is not in his library, opened: its info with the plain fact stated
     * and a watchlist alert offer — the same honest handling Discover gives its chart cards,
     * never a Play that goes nowhere.
     */
    private void showLibraryInfo(Catalog.Title t) {
        Context ctx = getContext();
        if (!(ctx instanceof android.app.Activity)) return;
        android.app.Activity a = (android.app.Activity) ctx;
        Access.gate(a, () -> {
            String message = "Not in your IPTV library" + (t.overview == null || t.overview.isEmpty() ? "" : "\n\n" + t.overview);
            android.app.AlertDialog.Builder info = Access.dialog(a).setTitle(t.title).setMessage(message)
                    .setPositiveButton("Close", null);
            IptvAccount account = IptvAccount.get(a);
            if (account != null && Access.permitted(a, "list")) info.setNegativeButton(
                    AvailabilityList.saved(a, account.scope, t) ? "Remove alert" : "Notify me",
                    (dialog, button) -> AvailabilityList.toggle(a, account.scope, t));
            if (account != null && Access.permitted(a, "list"))
                info.setNeutralButton(Reminders.savedTitle(a, account.scope, t) ? "Reminder set ✓" : "Remind me",
                        (dialog, button) -> Reminders.toggle(a, account.scope, t));
            info.show();
        }, "launcher", "discover", t.type);
    }

    /** Asks once for the title's logo; until it comes (or if it has none) the name is set in type. */
    private void ensureLogo(@Nullable Catalog.Title t) {
        if (t == null || titleLocked(t)) return;   // #86: a locked title is never enriched — no logo fetch either
        if (!t.logoAsked) {
            t.logoAsked = true;
            t.logoAskedAt = SystemClock.uptimeMillis();
            if (t.logoUrl != null) t.logoDone = true;
            else {
                Context ctx = getContext();
                work.execute(() -> {
                    t.logoUrl = Catalog.logo(ctx, t);
                    t.logoDone = true;
                    postInvalidate();
                });
            }
        }
        if (t.logoUrl != null) ImageCache.get(t.logoUrl, this::imageArrived, null, 500);   // fetched ahead, so it's ready when shown
    }

    /** The headshot row's cache signature (#85): who is held and at which profile addresses. */
    private static String headSig(Catalog.Title t) {
        StringBuilder sig = new StringBuilder("|h");
        for (Services.Person person : HeroLayout.heroHeads(t, false, HeroLayout.HEAD_MAX))
            sig.append(',').append(person.name).append('=').append(person.photo == null ? "" : person.photo);
        return sig.toString();
    }

    /** True while a logo may still arrive: for at most 2.5 seconds, then the name is set in type after all. */
    private boolean logoWaiting(Catalog.Title t) {
        if (SystemClock.uptimeMillis() - t.logoAskedAt > 2500) return false;
        if (!t.logoDone) return true;
        return t.logoUrl != null && ImageCache.get(t.logoUrl, this::imageArrived, null, 500) == null;
    }

    /** Watch now (neon) or More info (glass), with a play (1) or info (2) mark; selected, it lifts a little. */
    private void heroButton(Canvas c, RectF r, String label, int mark, boolean primary, boolean selected) {
        float rad = r.height() / 2;
        c.save();
        if (selected) c.scale(FOCUS_SCALE, FOCUS_SCALE, r.centerX(), r.centerY());
        if (primary) Frost.hero(c, r, rad, selected, k);   // Watch now: the main button's jewel, as everywhere
        else if (selected) Frost.plate(c, r, rad, k);       // More info: the clear glass of everything selected
        else Frost.smoked(c, r, rad, k);
        float tx = r.left + (mark != 0 ? 74 : 36) * k;
        hBtn.setAlpha(255);
        if (mark == 1) {
            Path pl = new Path();
            pl.moveTo(r.left + 36 * k, r.centerY() - 14 * k);
            pl.lineTo(r.left + 60 * k, r.centerY());
            pl.lineTo(r.left + 36 * k, r.centerY() + 14 * k);
            pl.close();
            gFill.setShader(null);
            gFill.setColor(Color.WHITE);
            c.drawPath(pl, gFill);
        } else if (mark == 2) {
            float ix = r.left + 50 * k, iy = r.centerY();
            gLine.setStrokeWidth(2.4f * k);
            gLine.setColor(0xFFF4F4F1);
            c.drawCircle(ix, iy, 14 * k, gLine);
            c.drawLine(ix, iy - 1 * k, ix, iy + 7 * k, gLine);
            gFill.setShader(null);
            gFill.setColor(0xFFF4F4F1);
            c.drawCircle(ix, iy - 7 * k, 1.8f * k, gFill);
        }
        c.drawText(label, tx, r.centerY() + hBtn.getTextSize() * 0.36f, hBtn);
        c.restore();
    }


    /** A glowing progress line: a dim track, the neon fill, a small bright knob. */
    private void neonProgress(Canvas c, float x, float y, float w, float frac, int a, int b) {
        gFill.setShader(null);
        gFill.setColor(0x38C4C4C4);
        c.drawRoundRect(x, y - 3 * k, x + w, y + 3 * k, 3 * k, 3 * k, gFill);
        gFill.setColor(Color.WHITE);
        gFill.setShader(new LinearGradient(x, 0, x + w, 0, a, b, Shader.TileMode.CLAMP));
        gFill.setShadowLayer(10 * k, 0, 0, (b & 0x00FFFFFF) | 0xCC000000);
        c.drawRoundRect(x, y - 3 * k, x + w * frac, y + 3 * k, 3 * k, 3 * k, gFill);
        gFill.setShader(null);
        if (frac > 0) {
            gFill.setColor(Color.WHITE);
            c.drawCircle(x + w * frac, y, 6 * k, gFill);
        }
        gFill.clearShadowLayer();
    }

    /** The largest size (from max down to min, design px) at which the text fits the room. */
    private void fitSize(Paint p, String text, float room, float max, float min) {
        p.setTextSize(max * k);
        float w = p.measureText(text == null ? "" : text);
        if (w > room) p.setTextSize(Math.max(min * k, max * k * room / w));
    }

    // ---- without a drive -------------------------------------------------------------------------------
    
    
    // Spotify…, else the Random Music picks). Continue Watching, with nothing half-watched, offers the next title on
    // your list.


    private List<Library.Entry> myList = new ArrayList<>();
    private long myListAt;

    /** Your Want to Watch titles, newest first (read again at most every few seconds). */
    private List<Library.Entry> myList() {
        long now = SystemClock.uptimeMillis();
        if (now - myListAt > 5000) {
            myListAt = now;
            List<Library.Entry> l = new ArrayList<>();
            for (Library.Entry e : Library.all(getContext())) if (e.status == Library.WANT) l.add(e);
            myList = l;
        }
        return myList;
    }


    private boolean wlEdit, wlOnEdit;   // removing titles; the focus is on the Remove titles button

    /** Off the watchlist: TV Town's own titles lose Want to Watch; an app's are hidden here (the app keeps its own list). */
    private void wlRemove(WItem w) {
        watchlistMemo = null;   // this removal changes what watchlist() builds next, even inside the same frame
        if (w.entry != null) {
            Library.setStatus(getContext(), Library.fromEntry(w.entry), Library.NONE);
            myListAt = 0;
        } else if (w.app != null && w.app.title != null) {
            java.util.Set<String> gone = new java.util.HashSet<>(prefs.getStringSet("wl_hidden", java.util.Collections.emptySet()));
            gone.add(w.app.title.trim().toLowerCase(Locale.ROOT));
            prefs.edit().putStringSet("wl_hidden", gone).apply();
        }
    }

    /** The watchlist: one row of cards (picture, name, where it's from) and Remove titles at the top right. */
    private void glassWishGrid(Canvas c) {
        List<WItem> items = watchlist();
        stripPanel(c, L10n.t("My Watchlist"), items.size(), items.isEmpty() ? L10n.t("Browse Discover") : wlEdit ? L10n.t("Done") : L10n.t("Remove titles"), wlOnEdit);
        for (int i = listTop; i < items.size() && i < listTop + STRIP_SHOWN + 1; i++) {
            WItem wi = items.get(i);
            RectF pic = stripCard(c, i, i == listSel, wlEdit ? 0xFFFF5A5A : 0);
            String img = wi.entry != null ? wi.entry.poster : wi.app.image;
            int need = Math.round(pic.width() * 1.1f);   // #116: sharpened like posterCard, never a stretched thumbnail
            thumb(c, img != null && !img.isEmpty() ? ImageCache.get(Artwork.sharpen(img, need), this::imageArrived, null, need) : null, pic, WheelArt.Glyph.FILM);
            if (!wlEdit && wi.entry != null) Frost.posterRating(c,pic,MediaRating.label(wi.entry.imdb),k);
            if (wlEdit) {   // a round ✕ on each card: OK takes it off
                gFill.setShader(null);
                gFill.setColor(0xCC000000);
                c.drawCircle(pic.right - 30 * k, pic.top + 30 * k, 22 * k, gFill);
                Paint xp = nk.inter(26, 700, 0, Color.WHITE);
                c.drawText("\u2715", pic.right - 30 * k - xp.measureText("\u2715") / 2, pic.top + 39 * k, xp);
            }
            String ln;
            if (wi.entry != null) {
                Library.Entry e = wi.entry;
                ln = ("tv".equals(e.type) ? L10n.t("Series") : L10n.t("Film")) + (e.year > 0 ? " · " + e.year : "") + (e.imdb > 0 ? String.format(Lang.dates(), " · ★ %.1f", e.imdb) : "") + "  ·  Fanous TV";   // #120
            } else ln = source(wi.app);
            stripText(c, pic, wi.title() + lockSuffix(wi.entry != null && entryLocked(wi.entry)), ln);
        }
    }

    /** Up to Remove titles, Down back to the cards, Left and Right along them. */
    private boolean wishKey(int keyCode) {
        int n = watchlist().size();
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) wlOnEdit = true;
        else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (n > 0) wlOnEdit = false;
        } else if (wlOnEdit) return keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
        else return stripKey(keyCode, n);
        invalidate();
        return true;
    }

    private void wishSelect() {
        if (wlOnEdit) {
            if (watchlist().isEmpty()) {   // nothing to remove: the button finds something to add instead
                if (listener != null) listener.onDiscover();
                return;
            }
            wlEdit = !wlEdit;
            if (wlEdit && !watchlist().isEmpty()) wlOnEdit = false;   // straight onto the cards to take some off
            invalidate();
            return;
        }
        List<WItem> items = watchlist();
        if (listSel >= items.size()) return;
        WItem w = items.get(listSel);
        if (wlEdit) {   // stays open, on the next title
            wlRemove(w);
            if (watchlist().isEmpty()) {
                wlOnEdit = true;
                wlEdit = false;
            }
            invalidate();
            return;
        }
        listAll = 0;
        if (w.entry != null) TitleActivity.open(getContext(), Library.fromEntry(w.entry));
        else openContinue(w.app);
    }

    

    /** A title from My List among Continue's places, or how to fill the list. */
    private void upNext(Canvas c, RectF p, @Nullable Library.Entry e) {
        RectF th = new RectF(p.left, p.top, p.right, p.top + 150 * k);
        float room = p.width();
        if (e == null) {
            thumb(c, null, th, WheelArt.Glyph.FILM);
            c.drawText(fit(L10n.t("Save something for tonight"), hCard, room), p.left, p.bottom - 44 * k, hCard);
            c.drawText(fit(L10n.t("Choose + My List on any film's page"), hSub, room), p.left, p.bottom - 8 * k, hSub);
            return;
        }
        Bitmap img = e.poster != null ? ImageCache.get(e.poster, this::imageArrived, null, 640) : null;
        thumb(c, img, th, WheelArt.Glyph.FILM);
        Frost.posterRating(c,th,MediaRating.label(e.imdb),k);
        c.drawText(fit(e.title + lockSuffix(entryLocked(e)), hCard, room), p.left, p.bottom - 44 * k, hCard);
        String line = ("tv".equals(e.type) ? L10n.t("Series") : L10n.t("Film")) + (e.year > 0 ? " · " + e.year : "")
                + (e.imdb > 0 ? String.format(Lang.dates(), " · ★ %.1f", e.imdb) : "");   // #120
        c.drawText(fit(line, hSub, room), p.left, p.bottom - 8 * k, hSub);
    }

    
    private void blankCover(Canvas c, RectF p, float rad, Cont ct, boolean wide) {
        String app = source(ct);
        int tint = tintFor(ct.pkg != null ? ct.pkg + " " + app : app);
        int deep = Color.rgb(Color.red(tint) / 4 + 8, Color.green(tint) / 4 + 8, Color.blue(tint) / 4 + 12);
        gFill.setColor(Color.WHITE);
        gFill.setShader(new LinearGradient(p.left, p.top, p.right, p.bottom, (tint & 0x00FFFFFF) | 0xB0000000, deep | 0xFF000000, Shader.TileMode.CLAMP));
        c.drawRoundRect(p, rad, rad, gFill);
        gFill.setShader(new android.graphics.RadialGradient(p.left + p.width() * 0.25f, p.top + p.height() * 0.2f, Math.max(p.width(), p.height()) * 0.7f,
                0x33FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));   // a soft light from the top corner
        c.drawRoundRect(p, rad, rad, gFill);
        gFill.setShader(null);
        if (wide) return;   // the wide card's own name and app are drawn over it
        Paint np = nk.inter(p.width() > 260 * k ? 30 : 25, 800, -0.01f, Color.WHITE);
        np.setTextAlign(Paint.Align.CENTER);
        List<String> lines = wrapLines(ct.title == null ? "" : ct.title, np, p.width() - 36 * k, 4);
        float lh = np.getTextSize() * 1.18f, y = p.centerY() - (lines.size() - 1) * lh / 2 + np.getTextSize() * 0.35f;
        for (String l : lines) {
            c.drawText(l, p.centerX(), y, np);
            y += lh;
        }
        Paint ap = nk.inter(19, 600, 0.02f, 0xCCFFFFFF);
        ap.setTextAlign(Paint.Align.CENTER);
        c.drawText(fit(app, ap, p.width() - 32 * k), p.centerX(), p.bottom - 26 * k, ap);
    }

    /** Words over at most `max` lines of `width`, the last cut short with an ellipsis. */
    static List<String> wrapLines(String text, Paint paint, float width, int max) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        // Words read in place on the trimmed text (#156): splitting it whole built a
        // piece per word on the draw path for a read that stops at `max` lines (the
        // last line's remainder is joined here exactly as the split joined it).
        String t = text.trim();
        int n = t.length(), i = 0;
        while (i < n) {
            while (i < n && isWrapSpace(t.charAt(i))) i++;
            if (i >= n) break;
            int start = i;
            while (i < n && !isWrapSpace(t.charAt(i))) i++;
            String word = t.substring(start, i);
            String tryLine = line.length() == 0 ? word : line + " " + word;
            if (paint.measureText(tryLine) <= width || line.length() == 0) {
                line.setLength(0);
                line.append(tryLine);
                continue;
            }
            out.add(line.toString());
            line.setLength(0);
            line.append(word);
            if (out.size() == max - 1) {   // the rest on the last line
                StringBuilder rest = new StringBuilder(line);
                while (i < n) {
                    while (i < n && isWrapSpace(t.charAt(i))) i++;
                    if (i >= n) break;
                    int restStart = i;
                    while (i < n && !isWrapSpace(t.charAt(i))) i++;
                    rest.append(' ').append(t, restStart, i);
                }
                line.setLength(0);
                line.append(android.text.TextUtils.ellipsize(rest, new android.text.TextPaint(paint), width, android.text.TextUtils.TruncateAt.END));
                break;
            }
        }
        if (line.length() > 0) out.add(line.toString());
        return out;
    }

    /** The {@code \\s} class the word split ran on, taken one char at a time (#156). */
    private static boolean isWrapSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\u000B' || c == '\f' || c == '\r';
    }

    /** A Continue card: a wide picture with its progress along the foot, then the name and the time left. */
    /** A shelf cover: the title's tall poster (found by name when the app gave only a wide picture), and how far in. */
    private void shelfPoster(Canvas c, RectF p, Cont ct) {
        float rad = 18 * k;
        String url = ct.poster;
        if (row != Row.SMART && url == null && ct.title != null) {
            String[] art = artByName(ct.title);
            if (art != null && art.length > 2) url = art[2];
        }
        int need = Math.round(p.width() * 1.1f);   // #70: sharp at the rendered width, focus growth included
        if (row != Row.SMART && ct.stream != null) {   // Continue: the stored title's sharp poster outranks the played-with icon
            Catalog.Title rt = contTitle(ct);
            String sharp = rt == null ? null : rt.posterSharp(need);
            if (sharp != null) url = sharp;
        }
        Bitmap img = url != null ? (row == Row.SMART ? ImageCache.local(url, this::imageArrived, Math.round(p.width())) : ImageCache.get(Artwork.sharpen(url, need), this::imageArrived, null, Math.round(p.width()))) : null;
        if (img == null && ct.image != null && (row == Row.SMART || ImageCache.canShow(ct.image))) img = row == Row.SMART ? ImageCache.local(ct.image, this::imageArrived, 640) : ImageCache.get(Artwork.sharpen(ct.image, 640), this::imageArrived, null, 640);
        if (img != null) coverImage(c, img, p, rad, 255, 0.2f);   // a wide picture is cropped to the middle
        else blankCover(c, p, rad, ct, false);
        if (ct.frac > 0) {   // how far in: a thin violet-to-pink line along the foot
            c.save();
            android.graphics.Path round = new android.graphics.Path();
            round.addRoundRect(p, rad, rad, android.graphics.Path.Direction.CW);
            c.clipPath(round);
            float h = 7 * k, w = p.width() * Math.min(1, ct.frac);
            gFill.setShader(null);
            gFill.setColor(0x66000000);
            c.drawRect(p.left, p.bottom - h, p.right, p.bottom, gFill);
            gFill.setColor(Color.WHITE);
            gFill.setShader(new LinearGradient(p.left, 0, p.left + Math.max(w, 1), 0, 0xFF8A6BFF, 0xFFD9468F, Shader.TileMode.CLAMP));
            c.drawRect(p.left, p.bottom - h, p.left + w, p.bottom, gFill);
            gFill.setShader(null);
            c.restore();
        }
        Frost.posterRating(c,p,MediaRating.label(ct.rating),k);
    }

    private void homeWatch(Canvas c, RectF p, @Nullable Cont ct) {
        float rad = 16 * k;
        int need = Math.round(p.width() * 1.1f);   // #70: sharp at the rendered width
        Bitmap img = ct.image != null ? ImageCache.get(Artwork.sharpen(ct.image, need), this::imageArrived, null, need) : null;
        if (img == null && !ImageCache.canShow(ct.image) && inShelf()) {   // the app gave none we can read: the fallback
            String[] art = artByName(ct.title);
            if (art != null && art[0] != null) img = ImageCache.get(Artwork.sharpen(art[0], need), this::imageArrived, null, need);
        }
        if (img != null) coverImage(c, img, p, rad, 255, 0.2f);
        else blankCover(c, p, rad, ct, true);
        c.save();   // a dark fade up from the foot, so the words read on any picture
        android.graphics.Path round = new android.graphics.Path();
        round.addRoundRect(p, rad, rad, android.graphics.Path.Direction.CW);
        c.clipPath(round);
        gFill.setColor(Color.WHITE);
        gFill.setShader(new LinearGradient(0, p.top + p.height() * 0.35f, 0, p.bottom, 0x00000000, 0xEB000000, Shader.TileMode.CLAMP));
        c.drawRect(p, gFill);
        gFill.setShader(null);
        if (ct.frac > 0) {   // how far in: a thin violet-to-pink line right along the foot
            float h = 6 * k, w = p.width() * Math.min(1, ct.frac);
            gFill.setColor(0x33FFFFFF);
            c.drawRect(p.left, p.bottom - h, p.right, p.bottom, gFill);
            gFill.setColor(Color.WHITE);
            gFill.setShader(new LinearGradient(p.left, 0, p.left + Math.max(w, 1), 0, 0xFF8A6BFF, 0xFFD9468F, Shader.TileMode.CLAMP));
            c.drawRect(p.left, p.bottom - h, p.left + w, p.bottom, gFill);
            gFill.setShader(null);
        }
        c.restore();
        String app = source(ct);
        appTag(c, p.left + 12 * k, p.top + 12 * k, app, tintFor(ct.pkg != null ? ct.pkg + " " + app : app));
        float room = p.width() - 36 * k;
        c.drawText(fit(ct.title + lockSuffix(contLocked(ct)), hCard, room), p.left + 18 * k, p.bottom - 52 * k, hCard);
        String line = ct.line != null ? ct.line.replace(" · " + app, "").replace(app, "").trim() : "";
        if (line.endsWith("·")) line = line.substring(0, line.length() - 1).trim();
        c.drawText(fit(line, hSub, room), p.left + 18 * k, p.bottom - 22 * k, hSub);
        Frost.posterRating(c,p,MediaRating.label(ct.rating),k);
    }

    // Without a drive (or nothing from it): what's playing in a music app (YouTube Music, Spotify…), else that app.
    private android.media.session.MediaController otherMusic;
    private long otherAt;

    @Nullable
    private android.media.session.MediaController otherMusic() {
        long now = SystemClock.uptimeMillis();
        if (now - otherAt > 3000) {
            otherAt = now;
            android.media.session.MediaController m = TvTools.nowPlaying(getContext());
            otherMusic = m != null && !getContext().getPackageName().equals(m.getPackageName()) ? m : null;
        }
        return otherMusic;
    }

    /**
     * The neon waveform (as in the reference picture): thin bars mirrored about a glowing centre line, shading
     * violet, pink, green, orange, cyan along it; two thin flowing waves through them. Moves while music plays.
     */
    private final Path[] waves = {new Path(), new Path()};


    private final java.util.Map<String, Boolean> lyricsHome = new java.util.HashMap<>();

    private void homeButtons(Canvas c, boolean live) {
        for (int i : tilesOn()) {
            RectF r = homeTile(i);
            boolean f = live && row == Row.RANDOM && randSel == i;
            c.save();
            if (f) c.scale(FOCUS_SCALE, FOCUS_SCALE, r.centerX(), r.centerY());
            String name = TILE_TEXT[i][0];
            icon(c, TILE_GLYPH[i], 50, r.centerX(), r.top + 52 * k, 255);
            String label = fit(name, hAppName, r.width() - 16 * k);
            c.drawText(label, r.centerX() - hAppName.measureText(label) / 2, r.top + 108 * k, hAppName);
            c.restore();
        }
    }

    /** An app's neon wordmark: its name in its brand colour, glowing, on clear glass. */

    private final java.util.Map<Bitmap, Integer> brandColours = new java.util.HashMap<>();

    private void homeApps(Canvas c, boolean live) {
        int[] slots = appSlots();
        int at = appSlot(slots);
        boolean inRow = live && row == Row.APPS;
        for (int j = 0; j < slots.length; j++) appTile(c, items.get(slots[j]), dockCell(j), inRow && j == at);
    }

    // The icon pack's picture per app (Customize → Home → Icon pack), loaded once off the main thread.
    private final java.util.Map<String, Bitmap> packIcons = new java.util.HashMap<>();
    private volatile int packGen;

    @Nullable
    private Bitmap packIcon(Apps.App a) {
        Context c = getContext().getApplicationContext();
        if (IconPacks.chosen(c).isEmpty()) return null;
        synchronized (packIcons) {
            if (packIcons.containsKey(a.pkg)) return packIcons.get(a.pkg);
            packIcons.put(a.pkg, null);
        }
        new Thread(() -> {
            Bitmap b = IconPacks.picture(c, a.pkg, a.component.getClassName());
            synchronized (packIcons) {
                packIcons.put(a.pkg, b);
            }
            packGen++;
            postInvalidate();
        }, "iconpack").start();
        return null;
    }

    /** One place in the dock: the app's mark, all at the same visual size, and its name below. */
    private void appTile(Canvas c, Item it, RectF r, boolean f) {
        c.save();
        if (f) c.scale(FOCUS_SCALE, FOCUS_SCALE, r.centerX(), r.centerY());
        float cx = r.centerX(), cy = r.top + 52 * k;
        if (it.kind == ALL_APPS) {
            icon(c, WheelArt.Glyph.GRID, 50, cx, cy, 255);
        } else if (it.app != null && packIcon(it.app) != null) {   // the icon pack's picture, at the marks' size
            Bitmap pi = packIcon(it.app);
            float ph = 64 * k, pw = Math.min(150 * k, ph * pi.getWidth() / (float) pi.getHeight());
            if (pw >= 150 * k) ph = pw * pi.getHeight() / (float) pi.getWidth();
            c.drawBitmap(pi, null, new RectF(cx - pw / 2, cy - ph / 2, cx + pw / 2, cy + ph / 2), nImg);
        } else if (it.app != null) {
            Bitmap mark = LineIcon.appMark(it.app.pkg, it.name, 124 * k, 60 * k, hAppName.getTypeface());
            float sc = Math.min(1, (float) Math.sqrt(2600 * k * k / (mark.getWidth() * (float) mark.getHeight())));
            float mw = mark.getWidth() * sc, mh = mark.getHeight() * sc;
            c.drawBitmap(mark, null, new RectF(cx - mw / 2, cy - mh / 2, cx + mw / 2, cy + mh / 2), nImg);
        } else if (it.disc != null) c.drawBitmap(it.disc, null, new RectF(cx - 28 * k, cy - 28 * k, cx + 28 * k, cy + 28 * k), nImg);
        String label = fit(it.kind == ALL_APPS ? L10n.t("All apps") : it.name, hAppName, r.width() - 16 * k);
        c.drawText(label, cx - hAppName.measureText(label) / 2, r.top + 108 * k, hAppName);
        c.restore();
    }

    /** Arrows: to the neighbour on screen. */
    private boolean glassKey(int keyCode) {
        boolean up = keyCode == KeyEvent.KEYCODE_DPAD_UP, down = keyCode == KeyEvent.KEYCODE_DPAD_DOWN,
                left = keyCode == KeyEvent.KEYCODE_DPAD_LEFT, right = keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
        if (!up && !down && !left && !right) return false;
        int[] slots = appSlots();
        int at = appSlot(slots);
        switch (row) {
            case TOP:
                if (left || right) {   // stops at the ends, like every other top bar (TopSearch.moveSlot, #126); left to right: mic, search, your button, Customize, your button (#50)
                    List<Integer> ord = new ArrayList<>();

                    for (int o : new int[]{1, 0, 2, 3, 4}) ord.add(o);
                    int[] order = new int[ord.size()];
                    for (int o = 0; o < order.length; o++) order[o] = ord.get(o);
                    int at2 = 0;
                    for (int i = 0; i < order.length; i++) if (order[i] == navSel) at2 = i;
                    navSel = order[TopSearch.moveSlot(at2, left ? -1 : 1, order.length)];
                } else if (up) {   // round to the bottom: the dock
                    setRow(Row.APPS);
                } else {
                    actSel = 0;
                    setRow(Row.ACTIONS);
                }
                return true;
            case ACTIONS:
                if (up) setRow(Row.TOP);
                else if (down) setRow(Row.APPS);
                else if (left) {
                    if (actSel == 1) actSel = 0;
                    else heroStep(-1);
                } else if (actSel == 0) actSel = 1;   // More info works without a TMDB key too (from the other sources)
                else heroStep(1);
                return true;
            case NEW: {
                int n = feed().size();
                if (left) {
                    if (posSel == 0) {
                        actSel = 1;
                        setRow(Row.ACTIONS);
                    } else posSel--;
                } else if (right) {
                    if (posSel < n - 1) posSel++;
                } else if (up) setRow(Row.TOP);
                else coverDown();   // the next row in the corner: Continue watching, My Watchlist, then the dock
                featSel = posSel;
                heroTurnedAt = SystemClock.uptimeMillis();
                return true;
            }
            case APPS:   // the dock is one row: its apps, then its four buttons
                if (up) {
                    actSel = 0;
                    setRow(Row.ACTIONS);
                } else if (down) {   // the covers in the bar's place: from an app with something half-watched, its titles first
                    contApp = dockAppWithConts();
                    openCovers();
                } else if (left) {
                    if (at > 0 && slots.length > 0) setFront(slots[at - 1]);
                    else {
                        randSel = tilesOn()[tilesOn().length - 1];
                        setRow(Row.RANDOM);
                    }
                } else if (right) {
                    if (at < slots.length - 1) setFront(slots[at + 1]);
                    else {
                        randSel = tilesOn()[0];
                        setRow(Row.RANDOM);
                    }
                }
                return true;
            case CONT:
                contAt = Math.min(contAt, contLast());
                if (up) setRow(Row.APPS);   // the app bar again
                else if (down) coverDown();
                else if (right) contAt = Math.min(contLast(), contAt + 1);
                else if (left) contAt = Math.max(0, contAt - 1);
                return true;
            case LIST:
                if (up) setRow(Row.APPS);
                else if (down) coverDown();
                else if (right) listAtW = Math.min(watchlist().size(), listAtW + 1);   // past the last: + Add more
                else if (left) listAtW = Math.max(0, listAtW - 1);
                return true;
            case SMART:
                if (up) setRow(Row.APPS);
                else if (down) coverDown();
                else if (right) smartAt = Math.min(smartItems().size()-1,smartAt+1);
                else if (left) smartAt = Math.max(0,smartAt-1);
                return true;
            case NOTHING:
                setRow(Row.APPS);
                return true;
            case RANDOM:
                if (tilePos(randSel) < 0) randSel = 3;   // switched off while chosen: Discover
                if (up) {
                    actSel = 0;
                    setRow(Row.ACTIONS);
                } else if (down) {
                    contApp = null;
                    openCovers();
                } else if (left) {
                    if (tilePos(randSel) > 0) randSel = tilesOn()[tilePos(randSel) - 1];
                    else {
                        if (slots.length > 0) setFront(slots[slots.length - 1]);
                        setRow(Row.APPS);
                    }
                } else if (right) {
                    if (tilePos(randSel) < tilesOn().length - 1) randSel = tilesOn()[tilePos(randSel) + 1];
                    else {
                        if (slots.length > 0) setFront(slots[0]);
                        setRow(Row.APPS);
                    }
                }
                return true;
            default:
                setRow(Row.APPS);
                return true;
        }
    }

    /** OK on the neon glass Home, for the rows that differ from the classic look; false for the others. */
    private boolean glassSelect() {
        List<Catalog.Title> f = feed();
        Catalog.Title t = f.isEmpty() ? null : f.get(Math.max(0, Math.min(f.size() - 1, featSel)));
        switch (row) {
            case TOP:
                if (navSel == 0) askSearch();
                else if (navSel == 1) askVoiceSearch();   // #50: listen at once, the dialog if it cannot
                else if (navSel == 3) openSettings();   // Customize TV Town
                else topAction(topButton(navSel));       // your buttons: Inputs and the TV's settings unless changed
                return true;
            case ACTIONS:
                if (t != null) {
                    if (!Spotlight.inLibrary(t)) showLibraryInfo(t);   // featured, but not his: info, never a dead Play
                    else if (actSel == 0) listener.onPlay(t);
                    else openInfo(t);
                } else if (IptvAccount.get(getContext()) == null) openSourceSetup();
                else listener.onDiscover();
                return true;
            case NEW:
                if (t != null) {
                    if (!Spotlight.inLibrary(t)) showLibraryInfo(t);
                    else listener.onPlay(t);
                }
                return true;
            case CONT:
                if (contAt < contRow().size()) openContDetails(contRow().get(contAt));
                else if (conts.isEmpty()) listener.onDiscover();
                return true;
            case NOTHING:
                if (listener != null) listener.onDiscover();
                return true;
            case LIST: {
                List<WItem> wl = watchlist();
                if (listAtW >= wl.size()) {   // + Add more: find something in Discover
                    if (listener != null) listener.onDiscover();
                    return true;
                }
                else if (wl.get(listAtW).entry != null) TitleActivity.open(getContext(), Library.fromEntry(wl.get(listAtW).entry));
                else openContinue(wl.get(listAtW).app);
                return true;
            }
            case SMART: {
                Catalog.Title chosen = smartTitle();
                if (chosen != null && Access.permitted(getContext(),Access.content(chosen.iptvScope,chosen.type,chosen.id,chosen.iptvGroup)))
                    TitleActivity.open(getContext(),chosen);
                return true;
            }
            case RANDOM:
                if (randSel == 0) listener.onLiveTv();
                else if (randSel == 1) listener.onMovies();
                else if (randSel == 2) listener.onSeries();
                else listener.onDiscover();
                return true;
            default:
                return false;
        }
    }

    // ---- Continue Watching and Continue Listening ------------------------------------------------------
    // Each card shows one at a time and moves on by itself every few seconds; OK lists them (at most five) in a
    // pop-up to choose from. Left and Right move between the two cards.

    private int listTop;          // the first row showing

    
    private String source(Cont c) {
        return "IPTV";
    }

    private static final long ROTATE_MS = 6000;

    /** The song the Continue Listening card shows now: the one playing, else each recent one in turn. */

    private void openList(int which,int at) {
        String k = which == 1 ? "resume" : which == 3 ? "list" : "apps";
        gate(k,() -> showList(which,at));
    }
    private void showList(int which,int at) {
        listAll = which;
        listSel = at;
        listTop = 0;
        invalidate();
    }

    /** The pop-up list (OK on a Continue card): up to five rows, Up and Down to choose, OK to play, Back to close. */

    /** See all for Continue watching: one row of cards (picture with progress, name, where) sliding sideways. */
    private void glassWatchGrid(Canvas c) {
        List<Cont> items = contRow();
        stripPanel(c, contApp != null && items != conts ? L10n.t("Continue on ") + source(items.get(0)) : L10n.t("Continue watching"), items.size(), null, false);
        for (int i = listTop; i < items.size() && i < listTop + STRIP_SHOWN + 1; i++) {
            Cont ct = items.get(i);
            RectF pic = stripCard(c, i, i == listSel, 0);
            int need = Math.round(pic.width() * 1.1f);   // #116: sharpened like posterCard, never a stretched thumbnail
            thumb(c, ct.image != null ? ImageCache.get(Artwork.sharpen(ct.image, need), this::imageArrived, null, need) : null, pic, WheelArt.Glyph.FILM);
            Frost.posterRating(c,pic,MediaRating.label(ct.rating),k);
            if (ct.frac > 0) {
                RectF strip = new RectF(pic.left + 10 * k, pic.bottom - 28 * k, pic.right - 10 * k, pic.bottom - 8 * k);
                gFill.setShader(null);
                gFill.setColor(0x99000000);
                c.drawRoundRect(strip, 10 * k, 10 * k, gFill);
                neonProgress(c, strip.left + 12 * k, strip.centerY(), strip.width() - 24 * k, Math.min(1, ct.frac), Frost.CYAN, Frost.CYAN);
            }
            String ln = ct.pkg != null && !ct.line.startsWith(source(ct)) ? source(ct) + "  \u00B7  " + ct.line : ct.line;
            stripText(c, pic, ct.title + lockSuffix(contLocked(ct)), ln);
        }
    }

    // The See all pop-ups (Continue watching, My Watchlist): a low panel with one row of cards that slides sideways.
    private static final int STRIP_SHOWN = 4;   // whole cards in view; the next peeks in at the edge
    private static final float STRIP_W = 1760, STRIP_PAD = 40, STRIP_GAP = 24;
    private final RectF stripRect = new RectF();

    private float stripCardW() {
        return (STRIP_W - 2 * STRIP_PAD - STRIP_GAP * STRIP_SHOWN) / (STRIP_SHOWN + 0.3f);
    }

    /** The panel, its title and count (and a button on the right, when given); keeps the chosen card in view. */
    private void stripPanel(Canvas c, String title, int total, @Nullable String button, boolean buttonOn) {
        listSel = Math.max(0, Math.min(Math.max(0, total - 1), listSel));
        if (listSel < listTop) listTop = listSel;
        if (listSel >= listTop + STRIP_SHOWN) listTop = listSel - STRIP_SHOWN + 1;
        float cw = stripCardW(), ih = cw * 9 / 16, h = 120 + ih + 100 + 30;
        screenRect.set(0, 0, getWidth(), getHeight());
        Frost.scrim(c, screenRect, 1, nImg);
        stripRect.set(gr((1920 - STRIP_W) / 2, (1080 - h) / 2, STRIP_W, h));
        RectF p = stripRect;
        Frost.panel(c, p, 40 * k, 1, k);
        Paint head = nk.inter(44, 500, -0.03f, Frost.INK), e2 = nk.inter(24, 500, 0, Frost.MUTE);
        c.drawText(title, p.left + 48 * k, p.top + 76 * k, head);
        if (total > 0) c.drawText((listSel + 1) + L10n.t(" of ") + total, p.left + 64 * k + head.measureText(title), p.top + 76 * k, e2);
        if (button != null) {
            Paint tp = nk.inter(26, 600, 0, Frost.INK);
            float bw = tp.measureText(button) + 92 * k;
            RectF eb = new RectF(p.right - 40 * k - bw, p.top + 30 * k, p.right - 40 * k, p.top + 90 * k);
            Frost.ghost(c, eb, 30 * k, buttonOn, k);
            icon(c, wlEdit ? WheelArt.Glyph.CHECK : listAll == 3 && watchlist().isEmpty() ? WheelArt.Glyph.TELESCOPE : WheelArt.Glyph.PENCIL, 26, eb.left + 36 * k, eb.centerY(), 255);
            c.drawText(button, eb.left + 62 * k, eb.centerY() + 9 * k, tp);
        }
        if (total == 0) {
            Paint e3 = nk.inter(28, 500, 0, Frost.MUTE);
            c.drawText(listAll == 3 ? L10n.t("Nothing saved yet. Choose + My List on any film's page") : L10n.t("Nothing half-watched"), p.left + 48 * k, p.top + 170 * k, e3);
        }
        c.save();
        c.clipRect(p.left + 8 * k, p.top, p.right - 8 * k, p.bottom);
    }

    /** Card i's picture place (its plate drawn when chosen); the caller fills it, then stripText. */
    private RectF stripCard(Canvas c, int i, boolean chosen, int plateColour) {
        float cw = stripCardW(), ih = cw * 9 / 16;
        float x = stripRect.left / k + STRIP_PAD + (i - listTop) * (cw + STRIP_GAP), y = stripRect.top / k + 120;
        if (chosen && !(listAll == 3 && wlOnEdit)) {
            RectF cell = gr(x - 10, y - 10, cw + 20, ih + 100);
            if (plateColour != 0) Frost.plate(c, cell, 28 * k, k, plateColour);
            else Frost.plate(c, cell, 28 * k, k);
        }
        return gr(x, y, cw, ih);
    }

    private void stripText(Canvas c, RectF pic, String title, String line) {
        Paint name = nk.inter(30, 600, -0.01f, Frost.INK), sub = nk.inter(23, 500, 0, Frost.MUTE);
        c.drawText(fit(title, name, pic.width()), pic.left, pic.bottom + 42 * k, name);
        c.drawText(fit(line, sub, pic.width()), pic.left, pic.bottom + 76 * k, sub);
    }

    /** Left and Right along the row of a See all pop-up. */
    private boolean stripKey(int keyCode, int n) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (listSel + 1 < n) listSel++;
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (listSel > 0) listSel--;
        } else if (keyCode != KeyEvent.KEYCODE_DPAD_UP && keyCode != KeyEvent.KEYCODE_DPAD_DOWN) return false;
        invalidate();
        return true;
    }

    private void glassListAll(Canvas c) {
        if (listAll == 4) {
            glassAppsEditor(c);
            return;
        }
        if (listAll == 3 || listAll == 1) {
            int save = c.getSaveCount();
            if (listAll == 3) glassWishGrid(c);
            else glassWatchGrid(c);
            c.restoreToCount(save);
            return;
        }
    }
    private boolean listAllKey(int keyCode) {
        if (listAll == 4) return appsKey(keyCode);
        if (listAll == 3) return wishKey(keyCode);
        if (listAll == 1) return stripKey(keyCode, contRow().size());
        return false;
    }

    private void listAllSelect() {
        if (listAll == 4) {
            appsOk();
            return;
        }
        if (listAll == 3) {
            wishSelect();
            return;
        }
        int which = listAll, at = listSel;
        List<Cont> items = which == 1 ? contRow() : null;
        listAll = 0;
        if (which == 1) {
            if (at < items.size()) openContDetails(items.get(at));
            return;
        }
    }

    /** OK in the sidebar. */
    private void openSide(int i) {
        switch (i) {
            case 1: listener.onDiscover(); return;
            case 2: listener.onLiveTv(); return;
            case 3: listener.onMovies(); return;
            case 4: listener.onSeries(); return;
            case 5: openInputs(); return;
            case SIDE_NOW: listener.onSeries(); return;
            case SIDE_SURPRISE: openRandom(0); return;
            default: setRow(Row.APPS);   // Home: already here
        }
    }

    private void drawTopBar(Canvas c) {
        Date now = new Date();
        float sh = 3 * k;
        timeText.set(timeFmt.format(now), timeP, 0xFFFFFFFF, sh);
        ampmText.set(ampmFmt.format(now).toLowerCase(Locale.ROOT), ampmP, 0xFFFFFFFF, sh);
        String dateLine = dateFormat().format(now).toUpperCase(Locale.ROOT);
        dateP.setLetterSpacing(NoirKit.spacedFor(dateLine, 0.2f));   // #120: never space joining text
        dateText.set(dateLine, dateP, 0xD9FFFFFF, sh);
        float x = Theme.MARGIN * k, top = 56 * k;
        bmp.setAlpha(255);
        timeText.drawTopLeft(c, x, top, bmp);
        ampmText.drawBaseline(c, x + timeText.textWidth() + 6 * k, top + timeText.baseline(), bmp);
        dateText.drawTopLeft(c, x + 2 * k, top + timeText.textHeight() + 6 * k, bmp);
        float s = 31 * k, right = getWidth() - Theme.MARGIN * k, iy = 66 * k, step = s + 34 * k;
        boolean bar = row == Row.TOP && noOverlay();
        topIcon(c, gearIcon, right - s, iy, s, 255, bar && topSel == T_SETTINGS);
        topIcon(c, wifiIcon, right - s - step, iy, s, online ? 255 : 110, bar && topSel == T_WIFI);
        topIcon(c, slidersIcon, right - s - 2 * step, iy, s, 255, bar && topSel == T_CUSTOMIZE);
        float searchRight = right - s - 2 * step - 40 * k;
        drawSearchPill(c, searchRight, bar && topSel == T_SEARCH);
        drawMicPill(c, searchRight - 64 * k - TopSearch.GAP * k, bar && topSel == T_MIC);   // #50: beside the search icon
        drawTabs(c, TABS_X * k, bar);
    }

    private static final float TABS_X = 520;

    
    private void drawTabs(Canvas c, float x, boolean bar) {
        float h = 58 * k, top = 66 * k + 31 * k / 2 - h / 2;
        for (int i = 0; i < TABS.length; i++) {
            String l = getContext().getString(TABS[i]);
            boolean music = false;
            float w = msgP.measureText(l) + 56 * k + (music ? 34 * k : 0);
            tmp.set(x, top, x + w, top + h);
            boolean focused = bar && topSel == T_HOME + i;
            if (i == 0) kit.pill(c, tmp, h / 2, 1);
            if (focused) kit.focus(c, tmp, h / 2, 1);
            msgP.setAlpha(focused || i == 0 ? 255 : 190);
            c.drawText(l, tmp.left + 28 * k, tmp.centerY() + 8 * k, msgP);
            if ((i == 3 || i == 4) && driveIn && !music) {   
                fill.setColor(0xFF3DDC97);
                c.drawCircle(tmp.right - 14 * k, tmp.top + 14 * k, 5 * k, fill);
            }
            if (music) {   // playing: three bars bouncing at the end of the tab
                long t = SystemClock.uptimeMillis();
                fill.setColor(0xFF3DDC97);
                for (int b = 0; b < 3; b++) {
                    float bh = (8 + 14 * (0.5f + 0.5f * (float) Math.sin(t / (160.0 + b * 45) + b * 1.9))) * k;
                    float bx = tmp.right - 44 * k + b * 9 * k;
                    c.drawRect(bx, tmp.centerY() + 11 * k - bh, bx + 5 * k, tmp.centerY() + 11 * k, fill);
                }
            }
            x += w + 10 * k;
        }
        msgP.setAlpha(255);
    }

    
    private void drawSearchPill(Canvas c, float right, boolean focused) {
        // #49: the same top-bar search icon as the glass Home — a proper glyph in dark
        // glass with the gold double frame when focused, never a worded pill.
        float h = 64 * k, top = 66 * k + 31 * k / 2 - h / 2;
        tmp.set(right - h, top, right, top + h);
        Frost.searchIconButton(c, tmp, k, focused);
    }

    /** The classic bar's microphone (#50): the search pill's pair, at its left, same glass and frame. */
    private void drawMicPill(Canvas c, float right, boolean focused) {
        float h = 64 * k, top = 66 * k + 31 * k / 2 - h / 2;
        tmp.set(right - h, top, right, top + h);
        Frost.micIconButton(c, tmp, k, focused);
    }

    private void topIcon(Canvas c, Bitmap b, float x, float y, float s, int alpha, boolean focused) {
        if (focused) {
            float mx = x + s / 2, my = y + s / 2, r = 30 * k;
            tint.setColor(Color.WHITE);
            tint.setAlpha(110);
            c.drawBitmap(iconGlow, mx - iconGlow.getWidth() / 2f, my - iconGlow.getHeight() / 2f, tint);
            art.circle(c, mx, my, r, 1);
            fill.setColor(0x9E0B0B0D);
            c.drawCircle(mx, my, r, fill);
            fill.setColor(0x26FFFFFF);
            c.drawCircle(mx, my, r, fill);
            edge.setStrokeWidth(Math.max(1f, 2 * k));
            edge.setAlpha(230);
            c.drawCircle(mx, my, r, edge);
        }
        bmp.setAlpha(alpha);
        float pad = (b.getWidth() - s) / 2f;
        c.drawBitmap(b, Math.round(x - pad), Math.round(y - pad), bmp);
        bmp.setAlpha(255);
    }

    /** Hero text on the left: badge and kicker, title, meta, synopsis and cast, from the top (#81/#82). */
    private void drawHero(Canvas c, long now) {
        if (titleLayout == null) return;
        float a = Theme.progress(now, heroChanged, Theme.FADE_MS);
        float x = Theme.MARGIN * k, y = HeroLayout.CLASSIC_KICKER_BASELINE * k, lift = (1 - a) * 14 * k;
        int alpha = Math.round(255 * a);
        if (hero.badge != null || !hero.kicker.isEmpty()) {
            float bx = x;
            if (hero.badge != null) {
                float bs = 34 * k;
                tmp.set(x, y - bs + 8 * k + lift, x + bs, y + 8 * k + lift);
                bmp.setAlpha(alpha);
                c.drawBitmap(hero.badge, null, tmp, bmp);
                bx += bs + 14 * k;
            }
            kickerP.setAlpha(Math.round(alpha * 0.92f));
            kickerP.setLetterSpacing(NoirKit.spacedFor(hero.kicker, 0.18f));   // #120
            c.drawText(hero.kicker, bx, y + lift, kickerP);
        }
        float ty = y + 26 * k + lift;
        c.save();
        c.translate(x, ty);
        heroTitleP.setAlpha(alpha);
        titleLayout.draw(c);
        c.restore();
        ty += titleLayout.getHeight();
        // #82: meta and cast are the wrapping layouts from layoutHeroText, drawn whole. The flow
        // below mirrors HeroLayout.classicTextBottom exactly.
        boolean hasMeta = !TextUtils.isEmpty(hero.meta) && metaLayout != null;
        if (hasMeta) {
            heroMetaP.setAlpha(Math.round(alpha * 0.85f));
            c.save();
            c.translate(x, ty + HeroLayout.CLASSIC_META_GAP * k);
            metaLayout.draw(c);
            c.restore();
            ty += (HeroLayout.CLASSIC_META_GAP * k) + metaLayout.getHeight();
        }
        if (synopsisLayout != null && !TextUtils.isEmpty(hero.synopsis)) {
            float gap = (hasMeta ? HeroLayout.CLASSIC_STORY_GAP : HeroLayout.CLASSIC_META_GAP) * k;
            c.save();
            c.translate(x, ty + gap);
            synopsisP.setAlpha(Math.round(alpha * 0.95f));
            synopsisLayout.draw(c);
            c.restore();
            ty += gap + synopsisLayout.getHeight();
        }
        if (!TextUtils.isEmpty(hero.cast) && castLayout != null) {   // #69/#82: the top-billed cast, by name, whole
            heroMetaP.setAlpha(Math.round(alpha * 0.85f));
            c.save();
            c.translate(x, ty + HeroLayout.CLASSIC_CAST_GAP * k);
            castLayout.draw(c);
            c.restore();
        }
    }

    /** Position along the carousel, gliding between steps. */
    private float carPos(long now) {
        return carFrom + (carTo - carFrom) * Theme.progress(now, carStart, Theme.MOVE_MS);
    }

    private void drawCarousel(Canvas c, long now) {
        int n = items.size();
        if (n == 0) return;
        float pos = carPos(now), cx = CAR_X * k, cy = CAR_Y * k;
        int reach = 2;
        // Back to front, so the front card is drawn last.
        List<float[]> order = new ArrayList<>();
        for (int i = -reach - 1; i <= reach + 1; i++) {
            int idx = Math.round(pos) + i;
            float d = idx - pos;
            if (Math.abs(d) > reach + 0.6f) continue;
            order.add(new float[]{Math.abs(d), d, Math.floorMod(idx, n)});
        }
        order.sort((p, q) -> Float.compare(q[0], p[0]));
        for (float[] o : order) {
            Item it = items.get((int) o[2]);
            if (it.card == null) continue;
            Bitmap card = it.card;
            float d = o[1], ad = Math.abs(d), sign = Math.signum(d);
            float x = sign * (ad <= 1 ? 210 * ad : 210 + 120 * (ad - 1)) * k;
            float rot = -sign * (ad <= 1 ? 42 * ad : 42 + 13 * (ad - 1));
            float z = 150 * ad * k;
            float alpha = Math.max(0, 1 - 0.38f * ad);
            boolean isFront = ad < 0.5f;
            matrix.reset();
            camera.save();
            camera.setLocation(0, 0, -18);
            camera.translate(0, 0, z);
            camera.rotateY(rot);
            camera.getMatrix(matrix);
            camera.restore();
            float w = card.getWidth(), h = card.getHeight();
            matrix.preTranslate(-w / 2, -h / 2);
            matrix.postTranslate(cx + x, cy);
            if (isFront) drawFrontExtras(c, it, cx + x, cy, w, h, now, true);
            bmp.setAlpha(Math.round(255 * alpha));
            c.drawBitmap(card, matrix, bmp);
            if (isFront) drawFrontExtras(c, it, cx + x, cy, w, h, now, false);
        }
        bmp.setAlpha(255);
    }

    /** Under the front card: its glow, reflection and frosted backing. Over it: white edge and light sweep. */
    private void drawFrontExtras(Canvas c, Item it, float x, float y, float w, float h, long now, boolean under) {
        boolean focused = row == Row.APPS && noOverlay();
        float r = Theme.RADIUS_CARD * k;
        tmp.set(x - w / 2, y - h / 2, x + w / 2, y + h / 2);
        if (under) {
            if (focused) {
                Bitmap g = WheelArt.roundGlow(w, h, r, 26 * k);
                tint.setColorFilter(new PorterDuffColorFilter(it.color, PorterDuff.Mode.SRC_IN));
                tint.setAlpha(170);
                c.drawBitmap(g, x - g.getWidth() / 2f, y - g.getHeight() / 2f, tint);
                tint.setColorFilter(null);
            }
               // a ticket: paper, no glass behind it
            if (it.reflection != null) {
                bmp.setAlpha(255);
                c.drawBitmap(it.reflection, x - w / 2, y + h / 2 + 8 * k, bmp);
            }
            art.round(c, tmp, r, 1);
            return;
        }
        if (focused) {
            edge.setStrokeWidth(Math.max(1f, 2 * k));
            edge.setAlpha(255);
            c.drawRoundRect(tmp, r, r, edge);
            drawSweep(c, tmp, r, now);
        }
    }

    /** A one-time diagonal band of light across a focused surface. */
    private void drawSweep(Canvas c, RectF r, float radius, long now) {
        float t = (now - sweepStart) / 700f;
        if (t < 0 || t > 1) return;
        float e = Theme.ease(t), bandW = r.width() * 0.45f;
        float x = r.left - bandW + (r.width() + 2 * bandW) * e;
        sweep.setShader(new LinearGradient(x, r.top, x + bandW, r.top + bandW * 0.6f,
                new int[]{0x00FFFFFF, 0x55FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
        c.save();
        clip.reset();
        clip.addRoundRect(r, radius, radius, Path.Direction.CW);
        c.clipPath(clip);
        c.drawRect(r, sweep);
        c.restore();
    }

    private void buildActions() {
        actions.clear();
        Context c = getContext();
        Item it = front();
        if (it == null) return;
        if (it.kind == ALL_APPS) {
            actions.add(new Action(c.getString(R.string.browse_all_apps), "allapps", true));
        } else if (it.kind == INPUTS) {
            actions.add(new Action(c.getString(R.string.choose_input), "inputs", true));
        } else if (it.feature != null) {
            actions.add(new Action(c.getString(R.string.play_now), "play", true));
            actions.add(new Action(c.getString(R.string.more_info), "info", false));
            if (it.kind == DISCOVER) actions.add(new Action(c.getString(R.string.open_discover), "discover", false));
        } else if (it.kind == DISCOVER) {
            actions.add(new Action(c.getString(R.string.open_discover), "discover", true));
        } else {
            actions.add(new Action(c.getString(R.string.open_app, it.name), "open", true));
        }
        actSel = Math.min(actSel, actions.size() - 1);
    }

    private void drawActions(Canvas c) {
        if (actions.isEmpty()) return;
        float h = Theme.PILL_H * k, gap = Theme.GAP * k, total = -gap;
        float[] widths = new float[actions.size()];
        for (int i = 0; i < actions.size(); i++) {
            widths[i] = pillP.measureText(actions.get(i).label) + 64 * k;
            total += widths[i] + gap;
        }
        float x = CAR_X * k - total / 2, y = ACT_Y * k;
        for (int i = 0; i < actions.size(); i++) {
            Action a = actions.get(i);
            boolean focused = row == Row.ACTIONS && actSel == i && noOverlay();
            tmp.set(x, y, x + widths[i], y + h);
            if (a.primary) {
                fill.setColor(focused ? 0xFFFFFFFF : 0xEBFFFFFF);
                if (focused) kit.focus(c, tmp, h / 2, 1);
                c.drawRoundRect(tmp, h / 2, h / 2, fill);
                float tw = pillDarkP.measureText(a.label);
                c.drawText(a.label, tmp.centerX() - tw / 2, tmp.centerY() + 8 * k, pillDarkP);
            } else {
                kit.pill(c, tmp, h / 2, 1);
                if (focused) kit.focus(c, tmp, h / 2, 1);
                float tw = pillP.measureText(a.label);
                pillP.setAlpha(focused ? 255 : 225);
                c.drawText(a.label, tmp.centerX() - tw / 2, tmp.centerY() + 8 * k, pillP);
            }
            x += widths[i] + gap;
        }
    }

    /** How far the row is slid so the focused card sits one card in from the left, without running past the end. */
    private float freshShift(int pos) {
        float step = (NEW_W + NEW_GAP) * k, visible = getWidth() - 2 * (Theme.MARGIN + 30) * k;
        float max = Math.max(0, fresh.size() * step - NEW_GAP * k - visible);
        return Math.max(0, Math.min((pos - 1) * step, max));
    }

    private float freshShiftNow(long now) {
        return shiftFrom + (shiftTo - shiftFrom) * Theme.progress(now, freshStart, Theme.MOVE_MS);
    }

    /**
     * New this week: a full-width glass panel with a row of 16:9 cards, about four and a half in view. It never moves
     * by itself; Left and Right move the focus and the row slides to keep it in view.
     */
    private void drawFresh(Canvas c, long now) {
        float left = Theme.MARGIN * k, right = getWidth() - Theme.MARGIN * k, top = NEW_TOP * k, bottom = top + NEW_H * k;
        tmp2.set(left, top, right, bottom);
        {
            kit.panel(c, tmp2, Theme.RADIUS_PANEL * k, 1, Theme.TINT_LOW);
            labelP.setAlpha(225);
            String newLabel = getContext().getString(R.string.new_this_week).toUpperCase(Locale.ROOT);
            labelP.setLetterSpacing(NoirKit.spacedFor(newLabel, 0.22f));   // #120
            c.drawText(newLabel, left + 30 * k, top + 40 * k, labelP);
        }
        boolean focused = row == Row.NEW && noOverlay();
        float w = NEW_W * k, h = NEW_HGT * k, step = (NEW_W + NEW_GAP) * k, cardTop = top + 74 * k;
        if (fresh.isEmpty()) {
            float cx = (left + right) / 2, cy = cardTop + h / 2;
            String s = freshLoading ? getContext().getString(R.string.loading)
                    : freshFailed ? getContext().getString(online ? R.string.hero_unreachable : R.string.hero_offline)   // #121: provider-down is not "offline"
                    : getContext().getString(R.string.new_none);
            if (freshLoading) drawSkeletons(c, left + 30 * k, cardTop, now);
            else {
                msgP.setAlpha(210);
                c.drawText(s, cx - msgP.measureText(s) / 2, cy + 8 * k, msgP);
            }
            if (focused) {   // nothing to pick: the panel itself shows focus
                edge.setStrokeWidth(Math.max(1f, 2 * k));
                edge.setAlpha(230);
                c.drawRoundRect(tmp2, Theme.RADIUS_PANEL * k, Theme.RADIUS_PANEL * k, edge);
            }
            return;
        }
        int n = fresh.size();
        String counter = (freshPos + 1) + " / " + n;
        c.drawText(counter, right - 30 * k - counterP.measureText(counter), top + 40 * k, counterP);
        float shift = freshShiftNow(now), x0 = left + 30 * k - shift;
        c.save();
        c.clipRect(left + 1, top + 52 * k, right - 1, bottom - 1);
        int first = Math.max(0, (int) Math.floor(shift / step) - 1), last = Math.min(n - 1, first + 7);
        for (int i = first; i <= last; i++) {
            if (i == freshPos && focused) continue;   // drawn last, on top
            drawFreshCard(c, fresh.get(i), x0 + i * step, cardTop, w, h, false, focused ? 0.72f : 0.92f);
        }
        if (focused) drawFreshCard(c, fresh.get(clampSmartPage(freshPos, n)), x0 + freshPos * step, cardTop, w, h, true, 1);
        c.restore();
        // Cards running off either end fade into the panel.
        float fw = 140 * k;
        if (shift > 1) {
            fadeEdge.setShader(new LinearGradient(left, 0, left + fw, 0, 0xD90B0B0D, 0x000B0B0D, Shader.TileMode.CLAMP));
            c.drawRect(left + 1, top + 52 * k, left + fw, bottom - 2, fadeEdge);
        }
        if (shift < freshShift(n - 1) - 1 || x0 + n * step > right) {
            fadeEdge.setShader(new LinearGradient(right - fw, 0, right, 0, 0x000B0B0D, 0xD90B0B0D, Shader.TileMode.CLAMP));
            c.drawRect(right - fw, top + 52 * k, right - 1, bottom - 2, fadeEdge);
        }
    }

    /** One New this week card; the focused one is lifted to 1.08x with a white edge, violet glow and play button. */
    private void drawFreshCard(Canvas c, Catalog.Title t, float x, float y, float w, float h, boolean focus, float alpha) {
        float r = 18 * k, cx = x + w / 2, cy = y + h / 2;
        float grow = focus ? 1 + 0.08f * Theme.progress(SystemClock.uptimeMillis(), freshStart, Theme.MOVE_MS) : 1;
        tmp.set(cx - w * grow / 2, cy - h * grow / 2, cx + w * grow / 2, cy + h * grow / 2);
        if (focus) {
            Bitmap g = WheelArt.roundGlow(tmp.width(), tmp.height(), r, 22 * k);
            tint.setColorFilter(new PorterDuffColorFilter(Theme.NEW_GLOW, PorterDuff.Mode.SRC_IN));
            tint.setAlpha(180);
            c.drawBitmap(g, cx - g.getWidth() / 2f, cy - g.getHeight() / 2f, tint);
            tint.setColorFilter(null);
        }
        Bitmap card = freshCard(t);
        
        if (card != null) {
            Paint p = bmp;
            p.setAlpha(Math.round(255 * alpha));
            c.drawBitmap(card, null, tmp, p);
            p.setAlpha(255);
        } else {
            fill.setColor(Color.argb(Math.round(50 * alpha), 255, 255, 255));
            c.drawRoundRect(tmp, r, r, fill);
            msgP.setAlpha(Math.round(200 * alpha));
            c.drawText(TextUtils.ellipsize(t.title + lockSuffix(titleLocked(t)), new TextPaint(msgP), tmp.width() - 30 * k, TextUtils.TruncateAt.END).toString(),
                    tmp.left + 16 * k, tmp.bottom - 18 * k, msgP);
        }
        Frost.posterRating(c,tmp,MediaRating.label(t.rating),k);
        if (!focus) return;
        edge.setStrokeWidth(Math.max(1f, 2.5f * k));
        edge.setAlpha(255);
        c.drawRoundRect(tmp, r, r, edge);
        float pr = 22 * k, px = tmp.right - 14 * k - pr, py = tmp.bottom - 12 * k - pr;
        fill.setColor(0x660B0B0D);
        c.drawCircle(px, py, pr, fill);
        fill.setColor(0x33FFFFFF);
        c.drawCircle(px, py, pr, fill);
        edge.setStrokeWidth(1);
        c.drawCircle(px, py, pr, edge);
        c.drawBitmap(playGlyph, px - playGlyph.getWidth() / 2f + 2 * k, py - playGlyph.getHeight() / 2f, bmp);
        drawSweep(c, tmp, r, SystemClock.uptimeMillis());
    }

    /** "today", "yesterday", "3 days ago". */
    private String age(String date) {
        try {
            long ms = dayMs(date);   // #168: strict, as daysOld above (see dayMs)
            if (ms < 0) return getContext().getString(R.string.this_week);
            long days = (System.currentTimeMillis() - ms) / 86_400_000L;
            if (days <= 0) return getContext().getString(R.string.today);
            if (days == 1) return getContext().getString(R.string.yesterday);
            return getContext().getString(R.string.days_ago, days);
        } catch (Exception e) {
            return getContext().getString(R.string.this_week);
        }
    }

    /** Loading placeholders with a slow shimmer. */
    private void drawSkeletons(Canvas c, float x, float y, long now) {
        float w = NEW_W * k, h = NEW_HGT * k, step = (NEW_W + NEW_GAP) * k;
        for (int i = 0; i < 5; i++) {
            float shimmer = 0.5f + 0.5f * (float) Math.sin(now / 300.0 - i * 0.6);
            fill.setColor(Color.argb(Math.round(28 + 22 * shimmer), 255, 255, 255));
            c.drawRoundRect(x + i * step, y, x + i * step + w, y + h, 18 * k, 18 * k, fill);
        }
    }

    /**
     * The classic section tiles, mirroring the glass dock tiles. #132: a tile whose
     * section is off (feature hidden or Access-hidden) is not drawn at all, as on
     * the glass dock — it could never be focused, so drawing it only promised a
     * destination the row could not take him to.
     */
    private void drawTiles(Canvas c, long now) {
        float tw = tileWidth(), h = RAND_H * k, y0 = RAND_TOP * k, x = Theme.MARGIN * k;
        int[] colours = {Theme.AMBER_B, Theme.VIOLET_B, Theme.MINT_B, Theme.ROSE_B, Theme.AMBER_B};
        for (int i = 0; i < tileCount; i++) {
            if (tilePos(i) < 0) continue;
            boolean focused = row == Row.RANDOM && randSel == i && noOverlay();
            float lift = focused ? 4 * k * Theme.progress(now, rowChanged, Theme.MOVE_MS) : 0;
            tmp.set(x, y0 - lift, x + tw, y0 - lift + h);
            float r = Theme.RADIUS_TILE * k;
            if (focused) {
                Bitmap g = WheelArt.roundGlow(tw, h, r, 20 * k);
                tint.setColorFilter(new PorterDuffColorFilter(colours[i], PorterDuff.Mode.SRC_IN));
                tint.setAlpha(150);
                c.drawBitmap(g, tmp.centerX() - g.getWidth() / 2f, tmp.centerY() - g.getHeight() / 2f, tint);
                tint.setColorFilter(null);
            }
            {
                kit.panel(c, tmp, r, 1, focused ? Theme.TINT_HIGH : Theme.TINT_LOW);
                if (focused) {
                    edge.setStrokeWidth(Math.max(1f, 2 * k));
                    edge.setAlpha(255);
                    c.drawRoundRect(tmp, r, r, edge);
                }
            }
            bmp.setAlpha(255);
            c.drawBitmap(tiles[i], tmp.left, tmp.top, bmp);
            if (focused) drawSweep(c, tmp, r, now);
            x += tw + 24 * k;
        }
    }

    // ---- overlays: All apps, More info, Inputs ---------------------------------------------------

    private static final int GRID_COLS = 5, GRID_ROWS = 3;

    private void drawAllApps(Canvas c) {
        float e = Theme.ease(allT);
        int per = GRID_COLS * GRID_ROWS, pages = Math.max(1, (apps.size() + per - 1) / per);
        int rows = pages > 1 ? GRID_ROWS : Math.max(1, (apps.size() + GRID_COLS - 1) / GRID_COLS);
        float cellW = 276 * k, cellH = 184 * k, w = GRID_COLS * cellW + 72 * k, h = 112 * k + rows * cellH + 28 * k;
        RectF p = new RectF((getWidth() - w) / 2, (getHeight() - h) / 2, (getWidth() + w) / 2, (getHeight() + h) / 2);
        screenRect.set(0, 0, getWidth(), getHeight());
        Frost.scrim(c, screenRect, e, nImg);
        Frost.panel(c, p, 40 * k, e, k);
        Paint head = nk.inter(46, 500, -0.03f, Frost.INK), name = nk.inter(28, 500, -0.012f, Frost.INK), count = nk.inter(26, 500, 0, Frost.MUTE);
        head.setAlpha(Math.round(255 * e));
        c.drawText(getContext().getString(R.string.all_apps), p.left + 48 * k, p.top + 76 * k, head);
        if (pages > 1) {
            String pg = (allPage + 1) + L10n.t(" of ") + pages;
            c.drawText(pg, p.right - 48 * k - count.measureText(pg), p.top + 74 * k, count);
        }
        for (int i = 0; i < per; i++) {
            int idx = allPage * per + i;
            if (idx >= apps.size()) break;
            Apps.App a = apps.get(idx);
            boolean f = allSel == i;
            float cx = p.left + 36 * k + (i % GRID_COLS + 0.5f) * cellW, top = p.top + 112 * k + (i / GRID_COLS) * cellH;
            RectF cell = new RectF(cx - cellW / 2 + 6 * k, top + 6 * k, cx + cellW / 2 - 6 * k, top + cellH - 6 * k);
            if (f) Frost.plate(c, cell, 30 * k, k);
            Bitmap mark = LineIcon.appMark(a.pkg, a.label, 150 * k, 76 * k, name.getTypeface());
            nImg.setAlpha(Math.round((f ? 255 : 225) * e));
            c.drawBitmap(mark, cx - mark.getWidth() / 2f, cell.top + 60 * k - mark.getHeight() / 2f, nImg);
            nImg.setAlpha(255);
            String lb = fit(a.label, name, cell.width() - 24 * k);
            name.setAlpha(Math.round((f ? 255 : 220) * e));
            c.drawText(lb, cx - name.measureText(lb) / 2, cell.bottom - 24 * k, name);
        }
    }

    private void drawInfo(Canvas c) {
        float e = Theme.ease(infoT), w = 1180 * k, h = 640 * k;
        tmp2.set((getWidth() - w) / 2, (getHeight() - h) / 2, (getWidth() + w) / 2, (getHeight() + h) / 2);
        c.save();
        float s = 0.94f + 0.06f * e;
        c.scale(s, s, tmp2.centerX(), tmp2.centerY());
        screenRect.set(0, 0, getWidth(), getHeight());
        Frost.scrim(c, screenRect, e, nImg);
        Frost.panel(c, tmp2, 40 * k, e, k);
        float x = tmp2.left + 48 * k, y = tmp2.top + 82 * k;
        infoTitleP.setAlpha(Math.round(255 * e));
        c.drawText(TextUtils.ellipsize(info.title, new TextPaint(infoTitleP), w - 96 * k, TextUtils.TruncateAt.END).toString(), x, y, infoTitleP);
        infoMetaP.setAlpha(Math.round(220 * e));
        String rating = info.rating > 0
                ? "  ·  " + getContext().getString(R.string.iptv_rating, info.rating) : "";
        c.drawText(info.meta() + rating, x, y + 44 * k, infoMetaP);
        String body = info.overview.isEmpty() ? getContext().getString(R.string.no_synopsis) : info.overview;
        StaticLayout l = StaticLayout.Builder.obtain(body, 0, body.length(), infoBodyP, Math.round(w - 96 * k)).setMaxLines(9)
                .setEllipsize(TextUtils.TruncateAt.END).setLineSpacing(6 * k, 1f).setAlignment(Layout.Alignment.ALIGN_NORMAL).build();
        c.save();
        c.translate(x, y + 76 * k);
        infoBodyP.setAlpha(Math.round(242 * e));
        l.draw(c);
        c.restore();
        String where = "IPTV";

        infoMetaP.setAlpha(Math.round(235 * e));
        c.drawText(where, x, tmp2.bottom - 118 * k, infoMetaP);
        String[] buttons = infoButtons();
        float bx = x, by = tmp2.bottom - 92 * k, bh = Theme.PILL_H * k;
        for (int i = 0; i < buttons.length; i++) {
            float bw = pillP.measureText(buttons[i]) + 64 * k;
            tmp.set(bx, by, bx + bw, by + bh);
            if (i == 0) {
                fill.setColor(0xF2FFFFFF);
                if (infoSel == 0) kit.focus(c, tmp, bh / 2, e);
                c.drawRoundRect(tmp, bh / 2, bh / 2, fill);
                c.drawText(buttons[i], tmp.centerX() - pillDarkP.measureText(buttons[i]) / 2, tmp.centerY() + 8 * k, pillDarkP);
            } else {
                kit.pill(c, tmp, bh / 2, e);
                if (infoSel == i) kit.focus(c, tmp, bh / 2, e);
                c.drawText(buttons[i], tmp.centerX() - pillP.measureText(buttons[i]) / 2, tmp.centerY() + 8 * k, pillP);
            }
            bx += bw + Theme.GAP * k;
        }
        c.restore();
    }

    private String[] infoButtons() {
        List<String> b = new ArrayList<>();
        b.add(getContext().getString(R.string.play_now));
        return b.toArray(new String[0]);
    }

    private void openInfo(Catalog.Title t) {
        TitleActivity.open(getContext(), t);
    }

    private void openInputs() { gate("inputs",this::showInputs); }
    private void showInputs() {
        inputs = Inputs.list(getContext());
        inputSel = 0;
        if (inputs.isEmpty()) {
            inputs = null;
            message(getContext().getString(R.string.no_inputs));
        }
    }

    private void drawInputs(Canvas c) {
        float rowH = 64 * k, w = 420 * k, h = rowH * inputs.size() + 32 * k;
        tmp2.set(CAR_X * k - w / 2, CAR_Y * k - h / 2, CAR_X * k + w / 2, CAR_Y * k + h / 2);
        screenRect.set(0, 0, getWidth(), getHeight());
        Frost.scrim(c, screenRect, 1, nImg);
        Frost.panel(c, tmp2, 40 * k, 1, k);
        for (int i = 0; i < inputs.size(); i++) {
            float top = tmp2.top + 16 * k + i * rowH;
            if (i == inputSel) {
                tmp.set(tmp2.left + 10 * k, top + 4 * k, tmp2.right - 10 * k, top + rowH - 4 * k);
                kit.focus(c, tmp, 14 * k, 1);
            }
            pillP.setAlpha(i == inputSel ? 255 : 210);
            c.drawText(inputs.get(i).label, tmp2.left + 32 * k, top + rowH / 2 + 8 * k, pillP);
        }
        pillP.setAlpha(255);
    }

    private void message(String text) {
        if (listener != null) listener.onMessage(text);
    }

    // ---- glass pages -----------------------------------------------------------------------------

    private GlassSheet newSheet(int title, WheelArt.Glyph glyph, String id) {
        return new GlassSheet(kit, getContext().getString(title), glyph, id);
    }

    private void openControlCenter() { gate("control",this::showControl); }
    private void showControl() {
        ControlCenter.open((android.app.Activity) getContext(), this::requestFocus, controlActions(true));
    }

    /** What Control Center's tiles open. fromCard: the pop-up card (Customize isn't open behind it). */
    private ControlCenter.Actions controlActions(boolean fromCard) {
        return new ControlCenter.Actions() {
            @Override
            public void sound() {
                if (fromCard) openSettings();
                activate(sheet, new GlassSheet.Row(GlassSheet.ACTION, "", null, "bluetooth"));
            }

            @Override
            public void inputs() {
                sheet = null;
                openInputs();
            }

            @Override
            public void setUpHome() {
                gate("settings",() -> { if (fromCard) settingsPage(); activate(sheet,new GlassSheet.Row(GlassSheet.ACTION,"",null,"helper")); });
            }

            @Override
            public void stockHome() {
                gate("system",() -> listener.onOpenStockHome());
            }
        };
    }

    /** One Settings page for everything: categories on the left, their rows on the right. */
    void closeProtectedPanels() {
        sheet=null; allAppsOpen=false; listAll=0; inputs=null; info=null;
        row=Row.APPS; contOptionsFor=null;
    }
    private void gate(String id,Runnable action) {
        Access.gate((android.app.Activity)getContext(),action,"launcher",id);
    }
    private void openSettings() { gate("settings",this::settingsPage); }
    private void settingsPage() {
        Context c = getContext();
        TvTools.audio(c, p -> btProxy = p);
        styleAtOpen = Style.get() + "/" + Style.country();
        GlassSheet s = new GlassSheet(kit, L10n.t("Customize Fanous TV"), WheelArt.Glyph.SLIDERS, "customize");
        // Provisional order: the requested reference layout was not supplied with this source.
        s.addSection(L10n.t("Home and appearance"), kit.glyph(WheelArt.Glyph.SLIDERS,34));
        s.add(GlassSheet.VALUE, L10n.t("Top picture"), kit.glyph(WheelArt.Glyph.FILM, 38), "appearance");
        s.add(GlassSheet.VALUE, L10n.t("Top picture shows"), kit.glyph(WheelArt.Glyph.STAR, 38), "topsource");
        s.add(GlassSheet.VALUE, L10n.t("Top bar: left button"), kit.glyph(WheelArt.Glyph.GRID, 38), "topleft");
        s.add(GlassSheet.VALUE, L10n.t("Top bar: right button"), kit.glyph(WheelArt.Glyph.GRID, 38), "topright");
        s.add(GlassSheet.VALUE, L10n.t("Icon pack"), kit.glyph(WheelArt.Glyph.STAR, 38), "iconpack");
        s.add(GlassSheet.ACTION, L10n.t("Apps on Home"), kit.glyph(WheelArt.Glyph.GRID, 38), "apps");
        s.add(GlassSheet.ACTION, c.getString(R.string.weather_row), kit.glyph(WheelArt.Glyph.SUN, 38), "weather");

        s.addSection(L10n.t("Shortcuts on Home"), kit.glyph(WheelArt.Glyph.GRID,34));
        s.add(GlassSheet.VALUE, L10n.t("Live TV"), kit.glyph(WheelArt.Glyph.TV,38), "f:" + Features.SURPRISE);
        s.add(GlassSheet.VALUE, L10n.t("Movies"), kit.glyph(WheelArt.Glyph.FILM,38), "f:" + Features.MOVIES);
        s.add(GlassSheet.VALUE, L10n.t("Series"), kit.glyph(WheelArt.Glyph.NOTE,38), "f:" + Features.SERIES);

        s.addSection(L10n.t("Library"),kit.glyph(WheelArt.Glyph.TV,34));
        s.add(GlassSheet.ACTION,L10n.t("IPTV sources"),kit.glyph(WheelArt.Glyph.TV,38),SOURCE_SETTING);
        s.add(GlassSheet.ACTION,L10n.t("TMDB connection"),kit.glyph(WheelArt.Glyph.STAR,38),"metadata");
        s.add(GlassSheet.ACTION,L10n.t("Refresh library"),kit.glyph(WheelArt.Glyph.REDO,38),SettingsCatalog.REFRESH_LIBRARY);
        s.add(GlassSheet.ACTION,NotInterested.label(c,"Not interested"),kit.glyph(WheelArt.Glyph.TV,38),SettingsCatalog.NOT_INTERESTED);   // #192: the way back

        s.addSection(L10n.t("Playback"),kit.glyph(WheelArt.Glyph.PLAY,34));
        s.add(GlassSheet.ACTION,L10n.t("Playback defaults"),kit.glyph(WheelArt.Glyph.SLIDERS,38),SettingsCatalog.PLAYBACK);
        s.add(GlassSheet.ACTION,L10n.t("Pause live TV"),kit.glyph(WheelArt.Glyph.TV,38),SettingsCatalog.PAUSE);

        s.addSection(L10n.t("Family and reminders"),kit.glyph(WheelArt.Glyph.KEY,34));
        s.add(GlassSheet.ACTION,L10n.t("Parental controls"),kit.glyph(WheelArt.Glyph.KEY,38),SettingsCatalog.ACCESS);
        // #130: the pattern rows sit directly in Settings, under Parental controls — the
        // owner looked here for a way to reset or remove the pattern and found only the
        // Parental controls entry (whose own list then hid Remove below its fold).
        if (Access.hasPin(c)) {
            s.add(GlassSheet.ACTION,L10n.t("Change lock pattern"),kit.glyph(WheelArt.Glyph.KEY,38),SettingsCatalog.CHANGE_PATTERN);
            s.add(GlassSheet.ACTION,L10n.t("Remove lock pattern"),kit.glyph(WheelArt.Glyph.KEY,38),SettingsCatalog.REMOVE_PATTERN);
        } else {
            s.add(GlassSheet.ACTION,L10n.t(Access.migrationPending(c) ? "Create a new lock pattern" : "Create lock pattern"),kit.glyph(WheelArt.Glyph.KEY,38),SettingsCatalog.CHANGE_PATTERN);
        }
        s.add(GlassSheet.ACTION,L10n.t("Guest mode"),kit.glyph(WheelArt.Glyph.KEY,38),SettingsCatalog.KIDS);
        s.add(GlassSheet.ACTION,L10n.t("Reminders"),kit.glyph(WheelArt.Glyph.NOTE,38),SettingsCatalog.REMINDERS);

        s.addSection(L10n.t("Screensaver"), kit.glyph(WheelArt.Glyph.TV,34));
        s.add(GlassSheet.ACTION, L10n.t("Screensaver"), kit.glyph(WheelArt.Glyph.TV,38), "dreamapp");
        if (!Screensavers.installed(c, Screensavers.AERIAL))
            s.add(GlassSheet.ACTION, L10n.t("Get Aerial Views (free)"), kit.glyph(WheelArt.Glyph.DOWN,38), "dreamget");
        s.add(GlassSheet.ACTION, L10n.t("Try it now"), kit.glyph(WheelArt.Glyph.PLAY,38), "dreamtry");
        s.add(GlassSheet.ACTION, L10n.t("TV's screensaver settings"), kit.glyph(WheelArt.Glyph.GEAR,38), "dreamsys");

        s.addSection(L10n.t("System and access"), kit.glyph(WheelArt.Glyph.KEY,34));
        s.add(GlassSheet.ACTION,L10n.t("Control Center"),kit.glyph(WheelArt.Glyph.PULSE,38),"control");
        s.add(GlassSheet.VALUE,L10n.t("Lite mode"),kit.glyph(WheelArt.Glyph.SLIDERS,38),"lite_mode");
        s.add(GlassSheet.VALUE, c.getString(R.string.app_language), kit.glyph(WheelArt.Glyph.NOTE,38), "applang");
        s.add(GlassSheet.VALUE, L10n.t("Voice search language"), kit.glyph(WheelArt.Glyph.NOTE,38), "voicelang");

        s.addSection(L10n.t("Files and backup"), kit.glyph(WheelArt.Glyph.DRIVE,34));
        s.add(GlassSheet.ACTION, c.getString(R.string.storage), kit.glyph(WheelArt.Glyph.DRIVE,38), "storage");
        s.add(GlassSheet.ACTION, c.getString(R.string.backup_row), kit.glyph(WheelArt.Glyph.UPLOAD,38), "backup");
        s.add(GlassSheet.ACTION, c.getString(R.string.restore_row), kit.glyph(WheelArt.Glyph.DOWN,38), "restore");
        s.markMore(SettingsCatalog.MORE);
        Customize.rememberSettings(s);
        s.layoutPage(getWidth(), getHeight(), 0);
        sheet = s;
    }

    
    void openSourceSetup() {
        if (getContext() instanceof android.app.Activity) IptvSettings.show((android.app.Activity)getContext());
    }

    // ---- #102 toggle-switch dialogs (Pause live TV, Guest mode) ------------------------------
    // Custom-view dialogs: a focused iPhone-style pill switch (ToggleSwitch) over the
    // setting's remaining rows. D-pad Up/Down moves row focus by hand (the Mi Box focus
    // search cannot be trusted with these keys, #100), OK activates the focused row, and
    // Left/Right on the switch row flips it too. The focused row carries the gold
    // double-frame (DoubleFrameDrawable / the pill's own frame) and gold text.

    private static android.widget.TextView toggleHint(android.app.Activity a, String text) {
        android.widget.TextView hint = new android.widget.TextView(a);
        hint.setText(text);
        hint.setTextSize(15);
        return hint;
    }

    /** One switch row: label (weighted), its On/Off state word, and the pill switch. */
    private android.widget.LinearLayout toggleRow(android.app.Activity a, String label,
            ToggleSwitch sw, android.widget.TextView state) {
        float d = a.getResources().getDisplayMetrics().density;
        android.widget.TextView name = new android.widget.TextView(a);
        name.setText(label);
        name.setTextSize(18);
        paintSwitchRow(name, state, sw.isOn(), false);
        android.widget.LinearLayout row = new android.widget.LinearLayout(a);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        int padX = Math.round(10 * d);
        row.setPadding(padX, Math.round(8 * d), padX, Math.round(8 * d));
        row.addView(name, new android.widget.LinearLayout.LayoutParams(0,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        state.setTextSize(17);
        android.widget.LinearLayout.LayoutParams stateParams =
                new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        stateParams.setMargins(0, 0, Math.round(12 * d), 0);
        row.addView(state, stateParams);
        row.addView(sw);
        // Focus reads through the pill's own gold double-frame plus the gold label;
        // framing the whole row as well would nest four gold lines around the switch.
        sw.setOnFocusChangeListener((v, focused) -> paintSwitchRow(name, state, sw.isOn(), focused));
        return row;
    }

    /** Switch-row colours: gold label while focused, state word gold when on, muted when off. */
    private static void paintSwitchRow(android.widget.TextView name, android.widget.TextView state,
            boolean on, boolean focused) {
        name.setTextColor(focused ? NoirKit.GOLD : NoirKit.IVORY);
        state.setText(on ? "On" : "Off");
        state.setTextColor(on ? NoirKit.GOLD : NoirKit.MUTED);
    }

    /** One plain choice row under a switch (buffer sizes, Guest mode subpages). */
    private android.widget.TextView choiceRow(android.app.Activity a, String label) {
        float d = a.getResources().getDisplayMetrics().density;
        android.widget.TextView row = new android.widget.TextView(a);
        row.setText(label);
        row.setTextSize(18);
        row.setTextColor(NoirKit.IVORY);
        row.setSingleLine(true);
        int padX = Math.round(10 * d);
        row.setPadding(padX, Math.round(10 * d), padX, Math.round(10 * d));
        row.setFocusable(true);
        row.setFocusableInTouchMode(false);
        row.setOnFocusChangeListener((v, focused) -> {
            row.setBackground(focused ? new DoubleFrameDrawable(d) : null);
            row.setTextColor(focused ? NoirKit.GOLD : NoirKit.IVORY);
        });
        return row;
    }

    /**
     * Row keys for a #102 dialog: Up/Down move focus between {@code rows} (first press or
     * held repeat alike — holding Down walks the rows), OK/ENTER activates the focused row
     * on its first press only, and Left/Right activate row 0 (the switch) when allowed.
     * Every other key (Back included) passes through so the dialog closes normally.
     */
    private static void wireToggleRows(java.util.List<android.view.View> rows,
            java.util.function.IntConsumer activate, boolean leftRightFlipsFirst) {
        android.view.View.OnKeyListener keys = (v, code, ev) -> {
            boolean confirm = code == android.view.KeyEvent.KEYCODE_DPAD_CENTER
                    || code == android.view.KeyEvent.KEYCODE_ENTER
                    || code == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER;
            boolean up = code == android.view.KeyEvent.KEYCODE_DPAD_UP;
            boolean down = code == android.view.KeyEvent.KEYCODE_DPAD_DOWN;
            boolean left = code == android.view.KeyEvent.KEYCODE_DPAD_LEFT;
            boolean right = code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT;
            if (!confirm && !up && !down && !left && !right) return false;
            if (ev.getAction() != android.view.KeyEvent.ACTION_DOWN) return true;   // swallow releases
            Object tag = v.getTag();
            int index = tag instanceof Integer ? (Integer) tag : 0;
            if (up || down) {
                int next = up ? Math.max(0, index - 1) : Math.min(rows.size() - 1, index + 1);
                rows.get(next).requestFocus();
            } else if ((left || right) && leftRightFlipsFirst && index == 0) {
                if (ev.getRepeatCount() == 0) activate.accept(0);
            } else if (confirm) {
                if (ev.getRepeatCount() == 0) activate.accept(index);   // #55: held OK never re-fires
            }
            return true;
        };
        for (int i = 0; i < rows.size(); i++) {
            android.view.View row = rows.get(i);
            row.setTag(i);
            row.setOnKeyListener(keys);
            final int at = i;
            row.setOnClickListener(x -> activate.accept(at));   // touch parity; D-pad goes through keys above
        }
    }

    private static android.widget.LinearLayout toggleDialogBox(android.app.Activity a) {
        android.widget.LinearLayout box = new android.widget.LinearLayout(a);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        float d = a.getResources().getDisplayMetrics().density;
        int pad = Math.round(16 * d);
        box.setPadding(pad, pad, pad, pad);
        box.setMinimumWidth(Math.round(300 * d));   // so the switch row's weighted label has room
        return box;
    }

    private static void addDialogRow(android.widget.LinearLayout box, android.view.View row) {
        box.addView(row, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** Only defaults backed by the player are offered; the player retains per-title overrides. */
    /** Pause live TV (#40, #94, #102): buffering pill switch plus the buffer size cap.
     *  Turning off applies at once to the channel now playing; turning on and a new size
     *  apply to the next channel. OK (or Left/Right) on the switch flips it; size rows stay
     *  behind it in the same dialog, and the state also rides in the title (#99). */
    private void pauseLiveSettings() {
        android.app.Activity a = (android.app.Activity) getContext();
        android.content.SharedPreferences p = a.getSharedPreferences("live_buffer", 0);
        final int[] sizes = {64, 128, 256, 512, 1024};
        android.widget.LinearLayout box = toggleDialogBox(a);
        box.addView(toggleHint(a, DialogConfirm.pauseHint() + " · OK flips the switch"));

        final ToggleSwitch sw = new ToggleSwitch(a);
        sw.setOn(p.getBoolean("enabled", true), false);
        final android.widget.TextView state = new android.widget.TextView(a);
        android.widget.LinearLayout switchRow = toggleRow(a, "Buffering", sw, state);
        addDialogRow(box, switchRow);

        // Size labels come from DialogConfirm.pauseRows (#94/#99), minus its toggle entry:
        // the switch itself now carries that row.
        final android.widget.TextView[] sizeRows = new android.widget.TextView[sizes.length];
        java.util.List<android.view.View> rows = new java.util.ArrayList<>();
        rows.add(sw);
        String[] labels = DialogConfirm.pauseRows(sw.isOn(), sizes, p.getInt("mb", 256));
        for (int i = 0; i < sizes.length; i++) {
            sizeRows[i] = choiceRow(a, labels[i + 1]);
            addDialogRow(box, sizeRows[i]);
            rows.add(sizeRows[i]);
        }

        final android.app.AlertDialog[] self = new android.app.AlertDialog[1];
        java.util.function.IntConsumer activate = index -> {
            if (index == 0) {
                boolean nowOn = !p.getBoolean("enabled", true);
                // #128: a refused write repaints the stored state — never a switch the disk denied.
                if (!p.edit().putBoolean("enabled", nowOn).commit()) {
                    boolean stored = p.getBoolean("enabled", true);
                    sw.setOn(stored, true);
                    state.setText(stored ? "On" : "Off");
                    state.setTextColor(stored ? NoirKit.GOLD : NoirKit.MUTED);
                    android.widget.Toast.makeText(a, L10n.t("Could not save the buffer setting."), android.widget.Toast.LENGTH_LONG).show();
                    return;
                }
                // #94: turning off is immediate — stop the running relay now and let its
                // player reload the same channel direct. Turning on applies from the next
                // channel (the hint says so); sizes likewise.
                if (!nowOn) LiveRelayManager.bufferingTurnedOff();
                sw.setOn(nowOn, true);
                state.setText(nowOn ? "On" : "Off");
                state.setTextColor(nowOn ? NoirKit.GOLD : NoirKit.MUTED);
                String[] fresh = DialogConfirm.pauseRows(nowOn, sizes, p.getInt("mb", 256));
                for (int i = 0; i < sizes.length; i++) sizeRows[i].setText(fresh[i + 1]);
                if (self[0] != null) self[0].setTitle(DialogConfirm.pauseTitle(nowOn, p.getInt("mb", 256)));
                android.widget.Toast.makeText(a, L10n.t(nowOn ? "Live buffering turned on." : "Live buffering turned off."), android.widget.Toast.LENGTH_LONG).show();
            } else if (index <= sizes.length) {
                int mb = sizes[index - 1];
                if (!p.edit().putInt("mb", mb).commit()) {   // #128: rows keep showing the stored size
                    android.widget.Toast.makeText(a, L10n.t("Could not save the buffer setting."), android.widget.Toast.LENGTH_LONG).show();
                    return;
                }
                String[] fresh = DialogConfirm.pauseRows(p.getBoolean("enabled", true), sizes, mb);
                for (int i = 0; i < sizes.length; i++) sizeRows[i].setText(fresh[i + 1]);
                if (self[0] != null) self[0].setTitle(DialogConfirm.pauseTitle(p.getBoolean("enabled", true), mb));
                android.widget.Toast.makeText(a, L10n.t("Buffer set to " + mb + " MB for the next channel."), android.widget.Toast.LENGTH_LONG).show();
            }
        };
        wireToggleRows(rows, activate, true);
        android.app.AlertDialog d = Access.dialog(a)
                .setTitle(DialogConfirm.pauseTitle(sw.isOn(), p.getInt("mb", 256)))
                .setView(box)
                .setNegativeButton("Back", null)
                .setOnDismissListener(x -> invalidate())   // #66: the row behind shows the new state at once
                .create();
        self[0] = d;
        d.show();
        sw.requestFocus();
    }

    /**
     * Guest mode (#39, #102 switch, #103 name): enter/leave behind the Access pattern,
     * approve whole categories, and manage the guest watch list. Approvals and the watch
     * list can only change in normal mode; in Guest mode this page is read-only apart
     * from leaving (which asks for the pattern again). OK on the switch dismisses this
     * dialog and asks for the pattern; a cancel reopens this dialog painted from the
     * stored state, so the switch never shows a state that isn't real (#102).
     */
    private void kidsSettings() {
        android.app.Activity a = (android.app.Activity) getContext();
        boolean guest = GuestMode.enabled(a);
        android.widget.LinearLayout box = toggleDialogBox(a);
        box.addView(toggleHint(a, DialogConfirm.kidsModeHint(guest)));   // #99: one short hint line

        final ToggleSwitch sw = new ToggleSwitch(a);
        sw.setOn(guest, false);
        final android.widget.TextView state = new android.widget.TextView(a);
        addDialogRow(box, toggleRow(a, "Guest mode", sw, state));

        java.util.List<android.view.View> rows = new java.util.ArrayList<>();
        rows.add(sw);
        android.widget.TextView approve = choiceRow(a, guest ? "Approved categories…" : "Approve categories…");
        addDialogRow(box, approve);
        rows.add(approve);
        android.widget.TextView watch = choiceRow(a, "Guest watch list…");
        addDialogRow(box, watch);
        rows.add(watch);

        final android.app.AlertDialog[] self = new android.app.AlertDialog[1];
        java.util.function.IntConsumer activate = index -> {
            if (index == 0) {
                boolean requested = !GuestMode.enabled(a);
                if (self[0] != null) self[0].dismiss();
                // #102: the pattern decides; cancel or failure reopens this dialog from the
                // stored state (true state), success recreates into the new mode.
                GuestMode.change(a, requested, () -> a.recreate(), () -> kidsSettings());
            } else if (index == 1) {
                if (self[0] != null) self[0].dismiss();
                kidsCategories(a);
            } else if (index == 2) {
                if (self[0] != null) self[0].dismiss();
                kidsWatchListDialog(a);
            }
        };
        wireToggleRows(rows, activate, true);
        android.app.AlertDialog d = Access.dialog(a)
                .setTitle(DialogConfirm.kidsModeTitle(guest))   // #99: state in the title
                .setView(box)
                .setNegativeButton("Back", null)
                .setOnDismissListener(x -> invalidate())   // #66: the row behind shows the new state at once
                .create();
        self[0] = d;
        d.show();
        sw.requestFocus();
    }

    private void kidsCategories(android.app.Activity a) {
        boolean kids = GuestMode.enabled(a);
        IptvAccount account = IptvAccount.get(a);
        if (account == null) { android.widget.Toast.makeText(a, "Connect an IPTV source first.", android.widget.Toast.LENGTH_LONG).show(); return; }
        String[] kinds = {Iptv.MOVIE, Iptv.SERIES, Iptv.LIVE};
        String[] kindNames = {"Movies", "Series", "Live TV"};
        Access.dialog(a).setTitle("Approve categories")
                .setItems(kindNames, (d, i) -> kidsCategoryKind(a, kinds[i], kindNames[i], kids))
                .setNegativeButton("Back", null).show();
    }

    private void kidsCategoryKind(android.app.Activity a, String kind, String kindName, boolean kidsLocked) {
        final IptvAccount account = IptvAccount.get(a);
        if (account == null) return;
        work.execute(() -> {
            java.util.List<String[]> rows = new ArrayList<>();
            try {
                Iptv db = Iptv.get(a);
                if (db.account == account) {
                    // Categories come from a hidden-inclusive read in normal mode so the
                    // parent can approve a hidden category back; visible() hides hidden
                    // ones, so fall back to groups present in the raw catalog query.
                    java.util.Map<String,String> cats = db.categories(kind);
                    for (java.util.Map.Entry<String,String> e : cats.entrySet())
                        rows.add(new String[]{e.getKey(), e.getValue()});
                }
            } catch (Exception ignored) { }
            post(() -> {
                if (account != IptvAccount.get(a)) return;
                if (rows.isEmpty()) {
                    Access.dialog(a).setTitle(kindName).setMessage("No categories in the stored library yet. Refresh data, then try again.")
                            .setNegativeButton("Back", null).show();
                    return;
                }
                android.app.AlertDialog.Builder b = Access.dialog(a).setTitle("Approve · " + kindName);
                if (!kidsLocked) {
                    String[] names = new String[rows.size()];
                    boolean[] checked = new boolean[rows.size()];
                    java.util.Set<String> approved = GuestMode.approvedCategories(a, account.scope, kind);
                    for (int j = 0; j < rows.size(); j++) { names[j] = rows.get(j)[1]; checked[j] = approved.contains(rows.get(j)[0]); }
                    b.setMultiChoiceItems(names, checked, (dialog, which, isChecked) -> {
                        // #129: a refused save (Guest turned on under this dialog, or a
                        // full disk) must not leave a tick standing for a change that
                        // never landed — say so and reopen from the stored truth.
                        if (!GuestMode.category(a, account.scope, kind, rows.get(which)[0], isChecked)) {
                            android.widget.Toast.makeText(a, L10n.t("Could not save the approval."), android.widget.Toast.LENGTH_LONG).show();
                            dialog.dismiss();
                            kidsCategoryKind(a, kind, kindName, GuestMode.enabled(a));
                            return;
                        }
                        Access.bumpRevision();
                    });
                    // #68: toggles already save as ticked, so say so and give the dialog a
                    // visible Done to finish on, instead of only Back over saved changes.
                    b.setCustomTitle(Access.listTitle(a, "Approve · " + kindName, DialogConfirm.KIDS_APPROVE_MESSAGE));
                    b.setPositiveButton(DialogConfirm.DONE, null);
                } else {
                    String[] names = new String[rows.size()];
                    java.util.Set<String> approved = GuestMode.approvedCategories(a, account.scope, kind);
                    for (int j = 0; j < rows.size(); j++) names[j] = (approved.contains(rows.get(j)[0]) ? "✓ " : "") + rows.get(j)[1];
                    // #68: read-only in Kids mode — picking a row reopens this list instead
                    // of silently closing it on an OK that can change nothing here.
                    // #99: read-only state in the title, one short line — rows stay visible.
                    b.setTitle("Approve · " + kindName + " · read-only");
                    b.setItems(names, (dialog, which) -> kidsCategoryKind(a, kind, kindName, kidsLocked));
                }
                // #131: Back steps back to the kind list (the step above), as in
                // Customize.choose — it used to dismiss the whole flow to Home.
                b.setNegativeButton("Back", (dialog, which) -> kidsCategories(a))
                    .setOnCancelListener(dialog -> kidsCategories(a)).show();
            });
        });
    }

    private void kidsWatchListDialog(android.app.Activity a) {
        IptvAccount account = IptvAccount.get(a);
        if (account == null) return;
        boolean kids = GuestMode.enabled(a);
        java.util.List<GuestMode.WatchEntry> entries = GuestMode.watchList(a, account.scope);
        if (entries.isEmpty()) {
            Access.dialog(a).setTitle("Guest watch list")
                    .setMessage(kids ? "Nothing here yet. Ask a grown-up to add films, series and channels from their title pages."
                            : "Empty. Open any title or channel and choose “Add to guest watch list”.")
                    .setNegativeButton("Back", null).show();
            return;
        }
        String[] names = new String[entries.size()];
        for (int j = 0; j < entries.size(); j++) names[j] = entries.get(j).title;
        Access.dialog(a).setCustomTitle(Access.listTitle(a, "Guest watch list", DialogConfirm.kidsWatchMessage(kids)))
                .setItems(names, (d, i) -> {
                    // #68: in Kids mode the list is read-only — a pick reopens it (the
                    // message says why) instead of silently closing on an OK that does nothing.
                    if (kids) { kidsWatchListDialog(a); return; }
                    GuestMode.WatchEntry w = entries.get(i);
                    Access.dialog(a).setTitle(w.title)
                            .setMessage("Remove from the guest watch list? The title stays approved only if its category is approved.")
                            .setPositiveButton("Remove", (dd, b) -> {
                                if (!GuestMode.watchRemove(a, account.scope, w.kind, w.id))   // #129: say so; the reopened list reads the stored truth
                                    android.widget.Toast.makeText(a, L10n.t("Could not change the guest watch list."), android.widget.Toast.LENGTH_LONG).show();
                                kidsWatchListDialog(a);
                            })
                            // #131: Back steps back to the watch list, as Remove already did.
                            .setNegativeButton("Back", (dd, b) -> kidsWatchListDialog(a))
                            .setOnCancelListener(dlg -> kidsWatchListDialog(a)).show();
                })
                .setNegativeButton("Back", null).show();
    }

    /** Reminders (#42): every stored reminder with its state; checks ride Refresh/open. */
    private void remindersSettings() {
        android.app.Activity a = (android.app.Activity) getContext();
        IptvAccount account = IptvAccount.get(a);
        if (account == null) { android.widget.Toast.makeText(a, "Connect an IPTV source first.", android.widget.Toast.LENGTH_LONG).show(); return; }
        final IptvAccount owner = account;
        work.execute(() -> {
            Iptv db = null;
            try { db = Iptv.get(a); } catch (Exception ignored) { }
            final Iptv dbReady = owner == IptvAccount.get(a) ? db : null;
            post(() -> {
                if (owner != IptvAccount.get(a)) return;
                java.util.List<Reminders.Entry> entries = Reminders.all(a, owner.scope);
                long now = System.currentTimeMillis();
                if (entries.isEmpty()) {
                    Access.dialog(a).setTitle("Reminders")
                            .setMessage("None yet. Choose “Remind me” on an upcoming or not-in-library title and this TV will tell you when it is released or lands in your library. Checks run on Refresh data and when the app opens — never in the background.")
                            .setNegativeButton("Back", null)
                            .setOnDismissListener(d -> invalidate())   // #66: the row behind shows the new state at once
                            .show();
                    return;
                }
                String[] names = new String[entries.size()];
                for (int j = 0; j < entries.size(); j++) {
                    Reminders.Entry e = entries.get(j);
                    names[j] = Reminders.stateOf(e, now) + " · " + e.name;   // the row summary counts these same states (#66)
                }
                Access.dialog(a).setTitle("Reminders")
                        .setItems(names, (d, i) -> {
                            Reminders.Entry e = entries.get(i);
                            android.app.AlertDialog.Builder item = Access.dialog(a).setTitle(e.name)
                                    .setMessage(e.arrivedNotified ? "In your IPTV library."
                                            : e.released(now) ? "Released. Not in your library yet — Refresh data checks again."
                                            : e.releaseMs > 0 ? "Waiting for " + Services.dateText(e.releaseMs) + ". Checks run on Refresh data and app open."
                                            : "Waiting for it to reach your library. Checks run on Refresh data and app open.")
                                    .setNeutralButton("Remove reminder", (dd, b) -> { Reminders.remove(a, owner.scope, e.key); remindersSettings(); })
                                    // #131: Back steps back to the list, as Remove now does.
                                    .setNegativeButton("Back", (dd, b) -> remindersSettings())
                                    .setOnCancelListener(dlg -> remindersSettings())
                                    .setOnDismissListener(dlg -> invalidate());   // #66: a removal shows on the row at once
                            if (e.arrivedNotified && dbReady != null) item.setPositiveButton("Open title", (dd, b) -> {
                                Services.Metadata m = new Services.Metadata(e.kind, e.tmdbId, e.name, e.name, e.year);
                                Catalog.Title t = dbReady.matchIndexed(m, dbReady.visible(e.kind));
                                if (t != null && owner == IptvAccount.get(a)) TitleActivity.open(a, t);
                            });
                            item.show();
                        })
                        .setNegativeButton("Back", null)
                        .setOnDismissListener(d -> invalidate())   // #66: the row behind shows the new state at once
                        .show();
            });
        });
    }

    /**
     * Refresh library (#71): the manual refresh from Customize Fanous TV — the exact
     * same {@link ManualRefresh#run} Discover's "Refresh data" calls (same R13
     * per-component toast, previous complete data kept wherever a fetch fails).
     * Manual-only: this tap is the only trigger; nothing schedules it. The row's
     * value re-reads the stored outcome on the next draw. Locking follows the
     * generic activate() gate above ("setting/refresh_library", #56), like the
     * other Library rows.
     */
    private void refreshLibrary() {
        android.app.Activity a = (android.app.Activity) getContext();
        IptvAccount account = IptvAccount.get(a);
        if (account == null) { android.widget.Toast.makeText(a, "Connect an IPTV source first.", android.widget.Toast.LENGTH_LONG).show(); return; }
        // #98: the row's value reads "Refreshing library…" from this press until done
        // (value() below); repeat OKs while running start nothing.
        if (!refreshFeedback.begin()) return;
        invalidate();
        work.execute(() -> {
            RefreshCore.Report report = ManualRefresh.run(a);
            refreshFeedback.end();   // #133: the shared flag clears here too, even if the UI post below is dropped with a destroyed view
            post(() -> {
                refreshFeedback.end();
                if (account != IptvAccount.get(a)) return;
                android.widget.Toast.makeText(a, report.summary(), android.widget.Toast.LENGTH_LONG).show();
                invalidate();   // #66/#71: the row shows the new last-refresh outcome at once
            });
        });
    }

    private void playbackDefaults(GlassSheet from) {
        GlassSheet panel = new GlassSheet(kit, L10n.t("Playback defaults"), WheelArt.Glyph.PLAY, "playback_defaults");
        panel.add(GlassSheet.ACTION, L10n.t("Subtitle size"), kit.glyph(WheelArt.Glyph.NOTE,38), SettingsCatalog.SUBTITLE_SIZE);
        panel.add(GlassSheet.ACTION, L10n.t("Subtitle background"), kit.glyph(WheelArt.Glyph.NOTE,38), SettingsCatalog.SUBTITLE_BACKGROUND);
        panel.add(GlassSheet.ACTION, L10n.t("Skip intro/outro buttons"), kit.glyph(WheelArt.Glyph.PLAY,38), SettingsCatalog.SKIP_SEGMENTS);
        panel.add(GlassSheet.ACTION, L10n.t("Intro skip length"), kit.glyph(WheelArt.Glyph.PLAY,38), SettingsCatalog.INTRO_LENGTH);
        panel.add(GlassSheet.ACTION, L10n.t("Remote shortcuts"), kit.glyph(WheelArt.Glyph.PLAY,38), SettingsCatalog.REMOTE_SHORTCUTS);
        panel.parent = from;
        panel.layout(getWidth(), getHeight(), 900, 9);
        sheet = panel;
    }

    /** Weather: the town typed on the remote; an empty answer turns it off. */
    private void openWeatherSetup(GlassSheet s) {
        Context c = getContext();
        listener.onAskText(c.getString(R.string.weather_title), c.getString(R.string.weather_hint), typed -> {
            if (typed == null) return;   // backed out: leave it as it was
            String town = typed.trim();
            if (town.isEmpty()) {
                Weather.off(c);
                s.say(c.getString(R.string.weather_off));
                invalidate();
                return;
            }
            new Thread(() -> {
                Weather.PlaceResult found = Weather.setPlaceResult(c, town);   // #129 (#121(f)): name the failed step
                post(() -> {
                    s.say(found.outcome == Weather.PlaceOutcome.SET ? c.getString(R.string.weather_set, found.full)
                            : found.outcome == Weather.PlaceOutcome.NOT_FOUND ? c.getString(R.string.weather_not_found, town)
                            : c.getString(R.string.weather_failed, town));
                    Weather.refresh(c, this::postInvalidate);
                    invalidate();
                });
            }, "place").start();
        });
    }

    /** Opens TV Town afresh (after a restore), so every screen reads the restored settings. */
    private void restart() {
        Context c = getContext();
        Intent i = c.getPackageManager().getLeanbackLaunchIntentForPackage(c.getPackageName());
        if (i == null) return;
        c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    private android.bluetooth.BluetoothA2dp btProxy;

    @Nullable
    private android.bluetooth.BluetoothDevice btDevice(String address) {
        for (android.bluetooth.BluetoothDevice d : TvTools.paired(getContext())) if (d.getAddress().equals(address)) return d;
        return null;
    }

    /**
     * Bluetooth: where the sound goes (the TV's speakers, or paired headphones and speakers: OK moves it there), then
     * the game controllers, remotes and keyboards, each with its battery when it says, and pairing a new one.
     */
    private void openBluetooth(GlassSheet from) {
        Context c = getContext();
        GlassSheet s = newSheet(R.string.bluetooth, WheelArt.Glyph.BT, "bluetooth");
        List<android.bluetooth.BluetoothDevice> list = TvTools.paired(c);
        s.add(GlassSheet.NOTE, L10n.t("Sound plays on"), null, null);
        s.add(GlassSheet.ACTION, L10n.t("TV speakers"), kit.glyph(WheelArt.Glyph.TV, 38), "bttv");
        // #131: pairing a new device leads the device rows — it used to sit last, below
        // the fold of the 9-row sheet whenever enough devices were paired to scroll.
        if (list.isEmpty()) s.add(GlassSheet.NOTE, c.getString(R.string.bt_none_paired), null, null);
        s.add(GlassSheet.ACTION, c.getString(R.string.bt_pair_new), kit.glyph(WheelArt.Glyph.GEAR, 38), "btsettings");
        int was = -1;
        for (android.bluetooth.BluetoothDevice d : list) {
            int kind = TvTools.kind(d);
            boolean sound = kind <= TvTools.BT_SPEAKER;
            if (!sound && was <= TvTools.BT_SPEAKER) s.add(GlassSheet.NOTE, L10n.t("Controllers, remotes and more"), null, null);
            was = Math.max(was, sound ? kind : TvTools.BT_CONTROLLER);
            WheelArt.Glyph g = kind == TvTools.BT_HEADPHONES ? WheelArt.Glyph.NOTE : kind == TvTools.BT_SPEAKER ? WheelArt.Glyph.NOTE
                    : kind == TvTools.BT_CONTROLLER ? WheelArt.Glyph.DICE : WheelArt.Glyph.BT;
            s.add(GlassSheet.ACTION, TvTools.name(d), kit.glyph(g, 38), "bt:" + d.getAddress());
        }
        s.layout(getWidth(), getHeight(), 900, 9);
        s.parent = from;
        sheet = s;
    }

    /** Now playing needs notification access (Android shows other apps' players only to such an app). */
    private boolean mediaAccess() {
        android.app.NotificationManager nm = getContext().getSystemService(android.app.NotificationManager.class);
        return nm != null && nm.isNotificationListenerAccessGranted(new android.content.ComponentName(getContext(), MediaWatch.class));
    }

    private static String clip(String t, int max) {
        return t.length() <= max ? t : t.substring(0, max - 1).trim() + "…";
    }


    private String styleAtOpen = "";   // style and country when Customize (or Welcome) opened

    /** The first start: what TV Town should suggest, already set from the TV's country; Start keeps it. */
    private void openWelcome() {
        GlassSheet s = newSheet(R.string.welcome, WheelArt.Glyph.SLIDERS, "welcome");
        s.add(GlassSheet.NOTE,"Choose Xtream or an M3U playlist with an optional XMLTV guide.", null, null);
        s.add(GlassSheet.ACTION,"IPTV source",kit.glyph(WheelArt.Glyph.KEY,38),SOURCE_SETTING);
        // The two switches TV Town needs, each opening the right screen of the TV's settings (no developer mode).
        s.add(GlassSheet.ACTION, getContext().getString(R.string.setup_home), kit.glyph(WheelArt.Glyph.TV, 38), "helper");
        s.add(GlassSheet.ACTION, getContext().getString(R.string.weather_row), kit.glyph(WheelArt.Glyph.SUN, 38), "weather");
        s.add(GlassSheet.ACTION, getContext().getString(R.string.welcome_start), kit.glyph(WheelArt.Glyph.PLAY, 38), "start");
        styleAtOpen = Style.get() + "/" + Style.country();
        s.layout(getWidth(), getHeight(), 900, 9);
        sheet = s;
    }

    private void openCustomize() {
        openSettings();
    }

    /** The red button's settings: which button, and where songs and videos go. */
    // ---- Apps on Home: the dock's apps in order on top, every other app below to add ----

    private static final int DOCK_APPS = 5, ED_COLS = 6, ED_ROWS = 3;
    @Nullable
    private GlassSheet appsFrom;
    private boolean appsInTop = true, appsMoving;
    private int appsTopSel, appsSel, appsScroll;
    private String appsNote;
    private long appsNoteUntil;

    /** The apps on the dock now, in order (All apps, always last, is not among them). */
    private List<String> dockIds() {
        List<String> out = new ArrayList<>();
        for (int i : appSlots()) if (items.get(i).kind != ALL_APPS) out.add(items.get(i).id);
        return out;
    }

    private List<Item> otherApps() {
        List<String> on = dockIds();
        List<Apps.App> sorted = new ArrayList<>(apps);
        java.util.Collections.sort(sorted, (a, b) -> a.label.compareToIgnoreCase(b.label));
        List<Item> out = new ArrayList<>();
        for (Apps.App a : sorted) {
            if (on.contains(a.pkg) || a.pkg.equals(getContext().getPackageName())) continue;
            Item it = makeItem(a.pkg);
            if (it != null && it.app != null) out.add(it);
        }
        return out;
    }

    private void saveDock(List<String> ids) {
        List<String> o = new ArrayList<>(ids);
        o.add("allapps");
        saveOrder(o);
        buildItems();
    }

    private void openAppsEditor(GlassSheet from) {
        appsFrom = from;
        sheet = null;
        appsInTop = true;
        appsMoving = false;
        appsTopSel = appsSel = appsScroll = 0;
        openList(4, 0);
    }

    /** As tall as it needs: the dock row, then up to three rows of other apps. */
    private RectF edPanel(int moreRows) {
        float w = 1560, h = 162 + 150 + 92 + Math.max(1, Math.min(ED_ROWS, moreRows)) * 166 + 30;
        return gr((1920 - w) / 2, (1080 - h) / 2, w, h);
    }

    private void edTile(Canvas c, Item it, RectF r, boolean focused, boolean moving) {
        if (moving) Frost.plate(c, r, 26 * k, k, Frost.LILAC);
        else if (focused) Frost.plate(c, r, 26 * k, k);
        else {
            gFill.setShader(null);
            gFill.setColor(0x14FFFFFF);
            c.drawRoundRect(r, 26 * k, 26 * k, gFill);
        }
        float cx = r.centerX(), cy = r.top + r.height() * 0.40f;
        if (it.kind == ALL_APPS) icon(c, WheelArt.Glyph.GRID, 50, cx, cy, 200);
        else if (it.app != null) {
            Bitmap mark = LineIcon.appMark(it.app.pkg, it.name, 124 * k, 60 * k, hAppName.getTypeface());
            float sc = Math.min(1, (float) Math.sqrt(2600 * k * k / (mark.getWidth() * (float) mark.getHeight())));
            float mw = mark.getWidth() * sc, mh = mark.getHeight() * sc;
            c.drawBitmap(mark, null, new RectF(cx - mw / 2, cy - mh / 2, cx + mw / 2, cy + mh / 2), nImg);
        }
        String label = fit(it.kind == ALL_APPS ? L10n.t("All apps") : it.name, hAppName, r.width() - 20 * k);
        c.drawText(label, cx - hAppName.measureText(label) / 2, r.bottom - 26 * k, hAppName);
        if (moving) {   // arrows either side: it can move
            Paint ap = nk.inter(30, 700, 0, Color.WHITE);
            c.drawText("\u2039", r.left + 14 * k, cy + 10 * k, ap);
            c.drawText("\u203A", r.right - 14 * k - ap.measureText("\u203A"), cy + 10 * k, ap);
        }
    }

    private void glassAppsEditor(Canvas c) {
        screenRect.set(0, 0, getWidth(), getHeight());
        Frost.scrim(c, screenRect, 1, nImg);
        List<Item> more = otherApps();
        RectF p = edPanel((more.size() + ED_COLS - 1) / ED_COLS);
        Frost.panel(c, p, 40 * k, 1, k);
        Paint head = nk.inter(46, 500, -0.03f, Frost.INK), sec = nk.inter(26, 600, 0, Frost.INK), hint = nk.inter(22, 500, 0, Frost.MUTE);
        c.drawText(L10n.t("Apps on Home"), p.left + 48 * k, p.top + 76 * k, head);
        float pad = 40, gap = 16, cw = (1560 - 2 * pad - (ED_COLS - 1) * gap) / ED_COLS, ch = 150;
        // On Home: the dock's apps, then All apps (always there, always last)
        List<String> dock = dockIds();
        c.drawText(L10n.t("On Home"), p.left + 48 * k, p.top + 140 * k, sec);
        String h1 = appsMoving ? "\u2190 \u2192 to move   \u2193 takes it off Home   OK when done" : L10n.t("OK on an app to move it or take it off");
        c.drawText(h1, p.right - 48 * k - hint.measureText(h1), p.top + 140 * k, hint);
        float y = p.top / k + 162;
        for (int i = 0; i <= dock.size(); i++) {
            RectF r = gr(p.left / k + pad + i * (cw + gap), y, cw, ch);
            Item it = i < dock.size() ? makeItemCached(dock.get(i)) : makeItemCached("allapps");
            if (it != null) edTile(c, it, r, appsInTop && i == appsTopSel && i < dock.size(), appsMoving && i == appsTopSel);
        }
        // More apps: everything else on the TV
        float y2 = y + ch + 70;
        c.drawText(L10n.t("More apps"), p.left + 48 * k, y2 * k, sec);
        String h2 = dock.size() >= DOCK_APPS ? L10n.t("Home holds ") + DOCK_APPS + L10n.t(" apps: take one off to add another") : L10n.t("OK adds it to Home");
        c.drawText(h2, p.right - 48 * k - hint.measureText(h2), y2 * k, hint);
        if (more.isEmpty()) {
            c.drawText(L10n.t("Every app is on Home"), p.left + 48 * k, (y2 + 70) * k, hint);
        }
        int selRow = appsSel / ED_COLS;
        if (selRow < appsScroll) appsScroll = selRow;
        if (selRow >= appsScroll + ED_ROWS) appsScroll = selRow - ED_ROWS + 1;
        for (int i = appsScroll * ED_COLS; i < more.size() && i < (appsScroll + ED_ROWS) * ED_COLS; i++) {
            int col = i % ED_COLS, rw = i / ED_COLS - appsScroll;
            RectF r = gr(p.left / k + pad + col * (cw + gap), y2 + 22 + rw * (ch + gap), cw, ch);
            edTile(c, more.get(i), r, !appsInTop && i == appsSel, false);
        }
        int rows = (more.size() + ED_COLS - 1) / ED_COLS;
        if (rows > ED_ROWS) {
            String w = (appsScroll + 1) + "\u2013" + Math.min(rows, appsScroll + ED_ROWS) + L10n.t(" of ") + rows + L10n.t(" rows");
            c.drawText(w, p.right - 48 * k - hint.measureText(w), p.top + 76 * k, hint);
        }
        if (appsNote != null && SystemClock.uptimeMillis() < appsNoteUntil) {
            Paint np = nk.inter(26, 600, 0, Color.WHITE);
            float nw = np.measureText(appsNote) + 60 * k;
            RectF nb = new RectF(p.centerX() - nw / 2, p.bottom - 90 * k, p.centerX() + nw / 2, p.bottom - 30 * k);
            Frost.plate(c, nb, 30 * k, k, 0xFFFF5A5A);
            c.drawText(appsNote, nb.left + 30 * k, nb.centerY() + 9 * k, np);
            postInvalidateDelayed(appsNoteUntil - SystemClock.uptimeMillis() + 20);
        }
    }

    private final Map<String, Item> edItems = new HashMap<>();

    @Nullable
    private Item makeItemCached(String id) {
        Item it = edItems.get(id);
        if (it == null) {
            it = makeItem(id);
            if (it != null) edItems.put(id, it);
        }
        return it;
    }

    private boolean appsKey(int keyCode) {
        boolean l = keyCode == KeyEvent.KEYCODE_DPAD_LEFT, r = keyCode == KeyEvent.KEYCODE_DPAD_RIGHT,
                u = keyCode == KeyEvent.KEYCODE_DPAD_UP, d = keyCode == KeyEvent.KEYCODE_DPAD_DOWN;
        if (!l && !r && !u && !d) return false;
        List<String> dock = dockIds();
        int nMore = otherApps().size();
        if (appsInTop) {
            if (appsMoving) {
                if (l || r) {   // swap with the neighbour
                    int j = appsTopSel + (r ? 1 : -1);
                    if (j >= 0 && j < dock.size()) {
                        java.util.Collections.swap(dock, appsTopSel, j);
                        appsTopSel = j;
                        saveDock(dock);
                    }
                } else if (d) {   // off Home
                    if (dock.size() <= 1) {
                        appsNote = L10n.t("Keep at least one app on Home");
                        appsNoteUntil = SystemClock.uptimeMillis() + 2400;
                    } else {
                        dock.remove(appsTopSel);
                        saveDock(dock);
                        appsMoving = false;
                        appsTopSel = Math.min(appsTopSel, dock.size() - 1);
                    }
                }
            } else if (l) appsTopSel = Math.max(0, appsTopSel - 1);
            else if (r) appsTopSel = Math.min(dock.size() - 1, appsTopSel + 1);
            else if (d && nMore > 0) {
                appsInTop = false;
                appsSel = Math.min(nMore - 1, Math.min(appsTopSel, ED_COLS - 1));
            }
        } else {
            if (u) {
                if (appsSel < ED_COLS) {
                    appsInTop = true;
                    appsTopSel = Math.min(dock.size() - 1, appsSel % ED_COLS);
                } else appsSel -= ED_COLS;
            } else if (d) {
                if (appsSel + ED_COLS < nMore) appsSel += ED_COLS;
                else if (appsSel / ED_COLS < (nMore - 1) / ED_COLS) appsSel = nMore - 1;
            } else if (r) {
                if (appsSel % ED_COLS < ED_COLS - 1 && appsSel + 1 < nMore) appsSel++;
            } else if (appsSel % ED_COLS > 0) appsSel--;
        }
        invalidate();
        return true;
    }

    private void appsOk() {
        List<String> dock = dockIds();
        if (appsInTop) {
            if (!dock.isEmpty()) appsMoving = !appsMoving;
        } else {
            List<Item> more = otherApps();
            if (appsSel >= more.size()) return;
            if (dock.size() >= DOCK_APPS) {
                appsNote = L10n.t("Home holds ") + DOCK_APPS + L10n.t(" apps: take one off first");
                appsNoteUntil = SystemClock.uptimeMillis() + 2400;
            } else {
                dock.add(more.get(appsSel).id);
                saveDock(dock);
                appsSel = Math.max(0, Math.min(appsSel, more.size() - 2));
                if (otherApps().isEmpty()) appsInTop = true;
            }
        }
        invalidate();
    }


    /** A short popup of choices: OK on one picks it (several, for languages). */
    private void openPicker(GlassSheet from, String title, String kind, String[] ids, String[] labels, java.util.Collection<String> now) {
        GlassSheet s = new GlassSheet(kit, title, WheelArt.Glyph.CHECK, "pick");
        s.popupW = 820;
        for (int i = 0; i < ids.length; i++) {
            GlassSheet.Row r = new GlassSheet.Row(GlassSheet.CHECK, labels[i], null, "pick:" + kind + ":" + ids[i]);
            r.checked = now.contains(ids[i]);
            s.rows.add(r);
        }
        s.layout(getWidth(), getHeight(), 900, 9);
        for (int i = 0; i < s.rows.size(); i++) {
            if (s.rows.get(i).checked) {
                s.sel = i;
                if (i >= s.visible) s.scroll = i - s.visible + 1;
                break;
            }
        }
        s.parent = from;
        sheet = s;
    }

    private void pickerFor(GlassSheet s, String tag) {
        Context c = getContext();
        if (tag.equals("dreamapp")) {
            List<Screensavers.Saver> all = Screensavers.all(c);
            String[] ids = new String[all.size()], names = new String[all.size()];
            for (int i = 0; i < all.size(); i++) {
                ids[i] = String.valueOf(i);
                names[i] = all.get(i).name;
            }
            int now = Screensavers.currentIndex(c, all);
            openPicker(s, L10n.t("Screensaver"), "saver", ids, names, java.util.Collections.singletonList(String.valueOf(now)));
        } else if (tag.equals("applang")) {
            String[] names = new String[Lang.CODES.length];
            for (int i = 0; i < names.length; i++) names[i] = Lang.name(Lang.CODES[i]);
            openPicker(s, c.getString(R.string.app_language), "applang", Lang.CODES, names, java.util.Collections.singletonList(Lang.chosen()));
        } else if (tag.equals("voicelang")) {
            String[] names = new String[VoiceLang.CHOICES.length];
            for (int i = 0; i < names.length; i++) names[i] = VoiceLang.choiceName(VoiceLang.CHOICES[i]);
            openPicker(s, L10n.t("Voice search language"), "voicelang", VoiceLang.CHOICES, names, java.util.Collections.singletonList(VoiceLang.setting(c)));
        } else if (tag.equals("topleft") || tag.equals("topright")) {
            String[] names = new String[TOP_CHOICES.length];
            for (int i = 0; i < names.length; i++) names[i] = topName(TOP_CHOICES[i]);
            openPicker(s, L10n.t(tag.equals("topleft") ? "Top bar: left button" : "Top bar: right button"), tag, TOP_CHOICES, names,
                    java.util.Collections.singletonList(topButton(tag.equals("topleft") ? 2 : 4)));
        } else if (tag.equals("topsource")) {
            String[] names = new String[TOP_SOURCES.length];
            for (int i = 0; i < names.length; i++) names[i] = topSourceName(TOP_SOURCES[i]);
            openPicker(s, L10n.t("Top picture shows"), "topsource", TOP_SOURCES, names, java.util.Collections.singletonList(topSource(c)));
        } else if (tag.equals("iconpack")) {
            List<String[]> ch = IconPacks.choices(c);
            String[] ids = new String[ch.size()], names = new String[ch.size()];
            for (int i = 0; i < ch.size(); i++) {
                ids[i] = ch.get(i)[0].isEmpty() ? "none" : ch.get(i)[0];
                names[i] = ch.get(i)[1];
            }
            String now = IconPacks.chosen(c);
            openPicker(s, L10n.t("Icon pack"), "iconpack", ids, names, java.util.Collections.singletonList(now.isEmpty() ? "none" : now));
        }
    }

    private void pickerChose(GlassSheet s, GlassSheet.Row r, String tag) {
        Context c = getContext();
        String[] p = tag.split(":", 3);
        if (p.length == 3 && (p[1].equals("subtitle_size") || p[1].equals("subtitle_background")
                || p[1].equals("skip_segments") || p[1].equals("intro_length") || p[1].equals("remote_shortcuts"))
                && !Access.permitted(c,"setting/" + SettingsCatalog.PLAYBACK)) {
            gate("setting/" + SettingsCatalog.PLAYBACK, () -> pickerChose(s,r,tag)); return;
        }
        if (p.length == 3 && p[1].equals("subtitle_size")) {
            int size;
            try { size = Integer.parseInt(p[2]); } catch (NumberFormatException bad) { return; }
            if (size < SubtitleStyle.SMALL || size > SubtitleStyle.EXTRA_LARGE) return;
            SubtitleStyles.saveGlobal(c,SubtitleStyles.global(c).withSize(size));
            closeSheet(); return;
        }
        if (p.length == 3 && p[1].equals("subtitle_background")) {
            if (!p[2].equals("none") && !p[2].equals("dark")) return;
            SubtitleStyles.saveGlobal(c,SubtitleStyles.global(c).withBackground(p[2].equals("dark")));
            closeSheet(); return;
        }
        if (p.length == 3 && p[1].equals("skip_segments")) {
            if (!p[2].equals("on") && !p[2].equals("off")) return;
            SkipSegments.setShown(c, p[2].equals("on"));
            closeSheet(); return;
        }
        if (p.length == 3 && p[1].equals("remote_shortcuts")) {
            if (!p[2].equals("on") && !p[2].equals("off")) return;
            RemoteShortcuts.setEnabled(c, p[2].equals("on"));
            closeSheet(); return;
        }
        if (p.length == 3 && p[1].equals("intro_length")) {
            int seconds;
            try { seconds = Integer.parseInt(p[2]); } catch (NumberFormatException bad) { return; }
            SkipSegments.setIntroSeconds(c, seconds);
            closeSheet(); return;
        }
        if (p.length < 2) return;   // #127 sweep: a colon-less tag carries no choice to apply
        if (p[1].equals("applang")) {
            String code = p.length > 2 ? p[2] : "";
            if (!code.equals(Lang.chosen())) {
                Lang.choose(c, code);
                langChanged = true;   // TV Town opens again in it when Customize closes
            }
        }
        else if (p[1].equals("voicelang") && p.length > 2) VoiceLang.choose(c, p[2]);
        else if (p[1].equals("topleft")) prefs.edit().putString("top_left", p[2]).apply();
        else if (p[1].equals("topright")) prefs.edit().putString("top_right", p[2]).apply();
        else if (p[1].equals("topsource")) {
            prefs.edit().putString("top_source", p[2]).apply();
            freshLoadedAt = 0;   // the top picture: the new choice
            fresh.clear();
            refresh(true);
        } else if (p[1].equals("iconpack") && p[2].equals("get")) IconPacks.getMore(c);   // the Play Store's icon packs
        else if (p[1].equals("iconpack")) {
            IconPacks.choose(c, p[2].equals("none") ? "" : p[2]);
            synchronized (packIcons) {
                packIcons.clear();
            }
            packGen++;
        }
        else if (p[1].equals("saver")) {
            List<Screensavers.Saver> all = Screensavers.all(c);
            int i;
            try { i = Integer.parseInt(p[2]); } catch (RuntimeException bad) { closeSheet(); return; }   // #127 sweep
            closeSheet();
            if (i >= 0 && i < all.size()) useSaver(s.parent != null ? s.parent : s, all.get(i));
            return;
        }
        closeSheet();
    }

    /** Makes it the screensaver: straight away when TV Town may, else the TV's own screen with what to pick. */
    private void useSaver(GlassSheet s, Screensavers.Saver next) {
        Context c = getContext();
        if (next.kind >= 0) TvTownDream.setKind(c, next.kind);
        if (Screensavers.use(c, next.comp)) {
            s.say(next.name + L10n.t(" is the screensaver"));
            return;
        }
        if (RemoteKeys.READY.equals(RemoteKeys.state())) {   // the debugging link is already allowed: TV Town asks for the switch itself
            Screensavers.askToAllow(c);
            s.say(L10n.t("Switching\u2026"));
            postDelayed(() -> {
                if (Screensavers.use(c, next.comp)) s.say(next.name + L10n.t(" is the screensaver"));
                invalidate();
            }, 1500);
            return;
        }
        // No prompts on a new TV: the TV's own screen, and what to choose there.
        String pick = next.kind >= 0 ? c.getString(R.string.dream_name) : next.name;
        boolean direct = Screensavers.openTvSettings(c);
        android.widget.Toast.makeText(c, direct ? "Choose \"" + pick + "\" here"
                : "Device Preferences \u2192 Screen saver \u2192 choose \"" + pick + "\"", android.widget.Toast.LENGTH_LONG).show();
    }


    private void closeSheet() {
        if (sheet == null) return;
        if (sheet.parent != null) {
            sheet = sheet.parent;
            return;
        }
        if (sheet.sectionRows != null && !sheet.inRail) {   // Back from the rows: to the categories first
            sheet.inRail = true;
            return;
        }
        sheet.open = false;
        if ("welcome".equals(sheet.id)) {   // Back or Start: the choice is kept, and not asked again
            Style.set(getContext(), Style.get());
            prefs.edit().putBoolean("welcomed", true).apply();
        }
        if ("customize".equals(sheet.id) || "welcome".equals(sheet.id)) {
            buildItems();
            // A new style or country: the featured titles and New this week are for the new country.
            if (!(Style.get() + "/" + Style.country()).equals(styleAtOpen)) refresh(true);
            if (langChanged) {   // a new language: TV Town opens again, every screen and every film's words in it
                langChanged = false;
                restart();
            }
        }
    }

    private boolean langChanged;

    @Override
    @Nullable
    public String value(GlassSheet.Row r) {
        Context c = getContext();
        if (r.tag == null) return null;
        String tag = String.valueOf(r.tag);
        if (tag.startsWith("bt:")) {
            android.bluetooth.BluetoothDevice d = btDevice(tag.substring(3));
            if (d == null) return null;
            int battery = TvTools.battery(d);
            String b = battery >= 0 ? "  ·  " + battery + "%" : "";
            if (TvTools.kind(d) <= TvTools.BT_SPEAKER)
                return TvTools.connected(btProxy, d) ? L10n.t("Playing here") + b : L10n.t("Tap to play here");
            return (TvTools.linked(d) ? c.getString(R.string.bt_connected) : L10n.t("Not connected")) + b;
        }
        if (tag.equals("bttv")) {
            for (android.bluetooth.BluetoothDevice d : TvTools.speakers(c)) if (TvTools.connected(btProxy, d)) return L10n.t("Tap to play here");
            return L10n.t("Playing here");
        }
        switch (tag) {
            // #66: rows that open a subpage show the same stored state the subpage reads
            // (re-read here on every draw, so a subpage change shows at once on return).
            case SettingsCatalog.PAUSE: {   // the live_buffer prefs pauseLiveSettings reads
                SharedPreferences p = c.getSharedPreferences("live_buffer", 0);
                // #128: show the buffer this TV can actually hold (#119 fit), not only the wish.
                int effective = LiveRelayManager.fitCapacity(LiveRelayManager.capacityBytes(c), c.getCacheDir().getUsableSpace());
                return SettingsValues.pauseEffective(p.getBoolean("enabled", true), p.getInt("mb", 256), effective);
            }
            case SettingsCatalog.KIDS:
                return SettingsValues.kids(GuestMode.enabled(c));
            case SettingsCatalog.REMINDERS: {   // this source's stored reminders; no source, no value
                IptvAccount account = IptvAccount.get(c);
                if (account == null) return null;
                int[] counts = Reminders.stateCounts(Reminders.all(c, account.scope), System.currentTimeMillis());
                return SettingsValues.reminders(counts[0], counts[1], counts[2]);
            }
            case SettingsCatalog.REFRESH_LIBRARY:   // #71/#66: last stored outcome, or nothing; #98 while running
                return refreshFeedback.running() ? RefreshCore.REFRESHING_LABEL : ManualRefresh.lastValue(c);
            case SettingsCatalog.NOT_INTERESTED: {   // #192: how many titles are dismissed right now
                int n = NotInterested.keys(c).size();
                return n > 0 ? String.valueOf(n) : null;
            }
            case SettingsCatalog.ACCESS:   // pattern state plus active-lock count; never the pattern
                return SettingsValues.parental(Access.hasPin(c), Access.migrationPending(c), Access.lockedCount(c));
            case "metadata":   // #115: the TMDB row shows its saved connection, like the source row shows its name
                return SettingsValues.tmdb(!Tmdb.token(c).isEmpty());
            case SettingsCatalog.PLAYBACK:   // #115: the panel's own two values, on the row that opens it
                return SettingsValues.playback(L10n.t(SubtitleStyle.SIZE_NAMES[SubtitleStyles.global(c).size]),
                        L10n.t(SubtitleStyles.global(c).darkBox ? "Dark box" : "None"));
            case SettingsCatalog.SUBTITLE_SIZE: return L10n.t(SubtitleStyle.SIZE_NAMES[SubtitleStyles.global(c).size]);
            case SettingsCatalog.SUBTITLE_BACKGROUND: return L10n.t(SubtitleStyles.global(c).darkBox ? "Dark box" : "None");
            case SettingsCatalog.SKIP_SEGMENTS: return L10n.t(SkipSegments.shown(c) ? "On" : "Off");
            case SettingsCatalog.INTRO_LENGTH: return SkipSegments.introSeconds(c) + "s";
            case SettingsCatalog.REMOTE_SHORTCUTS: return L10n.t(RemoteShortcuts.enabled(c) ? "On" : "Off");
            case "lite_mode": return Lite.on ? "On" : "Off";
            case SOURCE_SETTING: {   // the active source's name — the subtle indicator (.30, #59)
                IptvAccount.SourceInfo active = IptvAccount.activeSource(c);
                if (active == null) return "Set up";
                int saved = IptvAccount.sources(c).size();
                return saved > 1 ? active.name + " · " + saved + " sources" : active.name;
            }
            case "weather":
                return Weather.place(c).isEmpty() ? c.getString(R.string.weather_off) : Weather.place(c);
            case "helper":
                return c.getString(HomeKeyService.enabled(c) ? R.string.setup_done : R.string.setup_todo);
            case "storage":
                return TvTools.storage(c);
            case "dreamapp":
                return Screensavers.currentName(c);
            case "apps": {   // #132: installed apps on Home only — the carousel also holds the Discover/Inputs/All-apps tiles (a fresh install held 3 tiles and reported "3 apps")
                int n = 0;
                for (Item it : items) if (it.kind == APP) n++;
                return n + L10n.t(" apps");
            }
            case "appearance":
                return Frost.simple ? L10n.t("Simple") : Frost.lighter ? L10n.t("In a card") : L10n.t("Full screen");   // #87: the third choice, beside the two
            case "topsource":
                return topSourceName(topSource(c));
            case "topleft":
                return topName(topButton(2));
            case "topright":
                return topName(topButton(4));
            case "iconpack": {
                String pk = IconPacks.chosen(c);
                return pk.isEmpty() ? L10n.t("None") : IconPacks.installed(c).containsKey(pk) ? IconPacks.installed(c).get(pk) : L10n.t("None");
            }
            case "applang":
                return Lang.name(Lang.chosen());
            case "voicelang":
                return VoiceLang.choiceName(VoiceLang.setting(c));
            default:
                if (String.valueOf(r.tag).startsWith("f:")) return c.getString(Features.on(c, String.valueOf(r.tag).substring(2)) ? R.string.on : R.string.off);
                if (r.kind == GlassSheet.CHECK && r.checked && String.valueOf(r.tag).startsWith("item:")) {
                    int i = order().indexOf(String.valueOf(r.tag).substring(5));
                    return i >= 0 ? String.valueOf(i + 1) : null;
                }
                return null;
        }
    }

    @Override
    public void change(GlassSheet s, GlassSheet.Row r, int dir, boolean wrap) {
        String restriction = "setting/"+r.tag;
        if (Access.locked(getContext(),restriction) && !Access.permitted(getContext(),restriction)) {
            gate(restriction,() -> change(s,r,dir,wrap)); return;
        }
        Context c = getContext();
        String tag = String.valueOf(r.tag);
        switch (tag) {
            case "applang": {   // the next language; every screen opens again in it
                int at = java.util.Arrays.asList(Lang.CODES).indexOf(Lang.chosen());
                Lang.choose(c, Lang.CODES[Math.floorMod(at + (dir == 0 ? 1 : dir), Lang.CODES.length)]);
                langChanged = true;
                return;
            }
            case "voicelang": {   // Follow keyboard / Arabic / English (#57/#58); applies at the next listen
                int at = java.util.Arrays.asList(VoiceLang.CHOICES).indexOf(VoiceLang.setting(c));
                VoiceLang.choose(c, VoiceLang.CHOICES[Math.floorMod(at + (dir == 0 ? 1 : dir), VoiceLang.CHOICES.length)]);
                return;
            }
            case "appearance":   // #87: cycles Full screen → In a card → Simple → Full screen…
                Frost.setAppearance(c, Math.floorMod(Frost.appearance() + (dir == 0 ? 1 : dir), 3));
                homeArtFor = "";   // the blurred picture is made differently for each look
                return;
            case "lite_mode": Lite.set(c,!Lite.on); return;
            case "f:" + Features.SURPRISE:
            case "f:" + Features.MOVIES:
            case "f:" + Features.SERIES: {
                String f = tag.substring(2);
                Features.set(c, f, !Features.on(c, f));
                invalidate();
                return;
            }
            case "dreamapp": {
                List<Screensavers.Saver> all = Screensavers.all(c);
                if (all.isEmpty()) return;
                int at = Screensavers.currentIndex(c, all);
                useSaver(s, all.get(Math.floorMod(at + dir, all.size())));
                return;
            }
            default:
                if (tag.startsWith("item:") && r.checked) {   // Left/Right moves a chosen app earlier or later
                    List<String> o = order();
                    String id = tag.substring(5);
                    int i = o.indexOf(id), j = i + dir;
                    if (i < 0 || j < 0 || j >= o.size()) return;
                    o.set(i, o.get(j));
                    o.set(j, id);
                    saveOrder(o);
                }
        }
    }

    private static String step(String[] values, String current, int dir, boolean wrap) {
        int i = Math.max(0, Arrays.asList(values).indexOf(current));
        i = wrap ? Math.floorMod(i + dir, values.length) : Math.max(0, Math.min(values.length - 1, i + dir));
        return values[i];
    }

    @Override
    public void activate(GlassSheet s, GlassSheet.Row r) {
        String restriction = "setting/"+r.tag;
        if (Access.locked(getContext(),restriction) && !Access.permitted(getContext(),restriction)) {
            gate(restriction,() -> activate(s,r)); return;
        }
        String tag = String.valueOf(r.tag);
        if ((tag.equals(SettingsCatalog.SUBTITLE_SIZE) || tag.equals(SettingsCatalog.SUBTITLE_BACKGROUND)
                || tag.equals(SettingsCatalog.SKIP_SEGMENTS) || tag.equals(SettingsCatalog.INTRO_LENGTH)
                || tag.equals(SettingsCatalog.REMOTE_SHORTCUTS))
                && !Access.permitted(getContext(),"setting/" + SettingsCatalog.PLAYBACK)) {
            gate("setting/" + SettingsCatalog.PLAYBACK, () -> activate(s,r)); return;
        }
        if (tag.equals(SettingsCatalog.PLAYBACK)) { playbackDefaults(s); return; }
        if (tag.equals(SettingsCatalog.PAUSE)) {
            pauseLiveSettings(); return;
        }
        if (tag.equals(SettingsCatalog.KIDS)) {
            kidsSettings(); return;
        }
        if (tag.equals(SettingsCatalog.REMINDERS)) {
            remindersSettings(); return;
        }
        if (tag.equals(SettingsCatalog.REFRESH_LIBRARY)) {
            refreshLibrary(); return;
        }
        if (tag.equals(SettingsCatalog.NOT_INTERESTED)) {   // #192: bring a dismissed title back
            notInterestedSettings(); return;
        }
        if (tag.equals(SettingsCatalog.SUBTITLE_SIZE)) {
            String[] ids = {"0", "1", "2", "3"};
            openPicker(s, L10n.t("Subtitle size"), "subtitle_size", ids, L10n.labels(SubtitleStyle.SIZE_NAMES),
                    java.util.Collections.singletonList(String.valueOf(SubtitleStyles.global(getContext()).size)));
            return;
        }
        if (tag.equals(SettingsCatalog.SUBTITLE_BACKGROUND)) {
            openPicker(s, L10n.t("Subtitle background"), "subtitle_background", new String[]{"none","dark"},
                    L10n.labels(SubtitleStyle.BACKGROUND_NAMES),
                    java.util.Collections.singletonList(SubtitleStyles.global(getContext()).darkBox ? "dark" : "none"));
            return;
        }
        if (tag.equals(SettingsCatalog.SKIP_SEGMENTS)) {
            openPicker(s, L10n.t("Skip intro/outro buttons"), "skip_segments", new String[]{"on","off"},
                    L10n.labels(new String[]{"On","Off"}),
                    java.util.Collections.singletonList(SkipSegments.shown(getContext()) ? "on" : "off"));
            return;
        }
        if (tag.equals(SettingsCatalog.REMOTE_SHORTCUTS)) {
            openPicker(s, L10n.t("Remote shortcuts"), "remote_shortcuts", new String[]{"on","off"},
                    L10n.labels(new String[]{"On","Off"}),
                    java.util.Collections.singletonList(RemoteShortcuts.enabled(getContext()) ? "on" : "off"));
            return;
        }
        if (tag.equals(SettingsCatalog.INTRO_LENGTH)) {
            openPicker(s, L10n.t("Intro skip length"), "intro_length", new String[]{"60","85","120"},
                    new String[]{"60s","85s","120s"},
                    java.util.Collections.singletonList(String.valueOf(SkipSegments.introSeconds(getContext()))));
            return;
        }
        if (tag.equals("metadata")) {
            gate("account", () -> IptvSettings.discovery((android.app.Activity)getContext()));
            return;
        }
        if (tag.equals(SettingsCatalog.ACCESS)) {
            boolean hadPattern = Access.hasPin(getContext());
            Customize.open((android.app.Activity)getContext(), () -> {
                if (hadPattern != Access.hasPin(getContext())) settingsPage();
                else invalidate();
            });
            return;
        }
        if (tag.equals(SettingsCatalog.CHANGE_PATTERN)) {   // #130: verify, then choose + confirm a new pattern
            boolean wasSet = Access.hasPin(getContext());
            Access.changePattern((android.app.Activity)getContext(),
                    () -> { if (wasSet) invalidate(); else settingsPage(); }, () -> { });
            return;
        }
        if (tag.equals(SettingsCatalog.REMOVE_PATTERN)) {   // #130: verify, confirm, clear verifier + every lock
            Access.removePatternFlow((android.app.Activity)getContext(), this::settingsPage, () -> { });
            return;
        }
        if (tag.equals("control")) {
            openControlCenter();
            return;
        }
        if (tag.equals("dreamapp") || tag.equals("applang") || tag.equals("voicelang") || tag.equals("iconpack")
                || tag.equals("topsource") || tag.equals("topleft") || tag.equals("topright")) {
            pickerFor(s, tag);
            return;
        }
        if (tag.startsWith("fixpick:")) {
            int pick;
            try { pick = Integer.parseInt(tag.substring(8)); } catch (RuntimeException bad) { return; }   // #127 sweep
            fixPicked(pick);
            return;
        }
        if (tag.startsWith("cont:")) {
            contOption(tag.substring(5));
            return;
        }
        if (tag.startsWith("pick:")) {
            pickerChose(s, r, tag);
            return;
        }
        if (tag.equals("apps")) {
            openAppsEditor(s);
            return;
        }
        
        if (tag.equals("dreamtry")) {
            if (!Screensavers.tryNow(getContext())) s.say(L10n.t("This TV can't start it from here: it starts on its own when the TV is idle"));
            return;
        }
        if (tag.equals("dreamget")) {
            Screensavers.getFromStore(getContext(), Screensavers.AERIAL);
            return;
        }
        if (tag.equals("dreamsys")) {
            Screensavers.openTvSettings(getContext());
            return;
        }
        if (r.kind == GlassSheet.VALUE) {
            change(s, r, 1, true);
            return;
        }
        if (tag.equals("bttv")) {   // sound back on the TV: every Bluetooth speaker let go
            boolean any = false;
            for (android.bluetooth.BluetoothDevice d : TvTools.speakers(getContext()))
                if (TvTools.connected(btProxy, d)) any |= TvTools.connect(btProxy, d, false);
            s.say(any ? L10n.t("Sound back on the TV") : L10n.t("Sound is on the TV"));
            return;
        }
        if (tag.startsWith("bt:")) {   // sound to this speaker (the one playing now lets go); others: Android's own page
            android.bluetooth.BluetoothDevice d = btDevice(tag.substring(3));
            if (d == null) return;
            if (TvTools.kind(d) > TvTools.BT_SPEAKER) {
                s.say(TvTools.linked(d) ? L10n.t("Connected. To change it, open Pair a new device") : L10n.t("Turn it on to connect it"));
                return;
            }
            boolean on = TvTools.connected(btProxy, d);
            s.say(getContext().getString(TvTools.connect(btProxy, d, !on) ? (on ? R.string.bt_disconnecting : R.string.bt_connecting) : R.string.bt_failed));
            return;
        }
        switch (tag) {
            case "storage":
                s.say(TvTools.storage(getContext()));
                return;
            case SOURCE_SETTING:
                openSourceSetup();
                return;
            case "weather":
                openWeatherSetup(s);
                return;
            case "bluetooth":
                openBluetooth(s);
                return;
            case "btsettings":
                try {
                    getContext().startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (RuntimeException e) {
                    s.say(getContext().getString(R.string.not_available));
                }
                return;
            case "start": closeSheet(); return;
            case "wifi": listener.onWifi(); return;
            case "system": listener.onSystemSettings(); return;
            case "backup": {   // settings + IPTV watchlist/history/channel order; never account credentials
                String at = Backup.save(getContext());
                s.say(at != null ? getContext().getString(R.string.backup_saved, at)
                        + " Includes settings, watchlist, history, pins, order, favorites, resume points and reminders. No account passwords, TMDB token or lock pattern."
                        : Backup.placesFull(getContext())   // #119: say why, when low storage is why
                        ? "Could not save the backup — the TV is low on space. Free space, then try again."
                        : getContext().getString(R.string.export_failed));
                return;
            }
            case "restore": {
                int n = Backup.restore(getContext());
                if (n == -2) {
                    s.say("Restore could not be saved completely; some settings may already have changed.");
                    return;
                }
                if (n < 0) {   // no full backup: an older watched-list export still counts
                    int titles = Library.importFrom(getContext());
                    s.say(titles >= 0 ? getContext().getString(R.string.imported_n, titles) : getContext().getString(R.string.backup_none));
                    return;
                }
                s.say(getContext().getString(R.string.restored_n, n));
                postDelayed(this::restart, 1500);   // everything read again from the restored settings
                return;
            }
            case "helper":   // Android lets only the viewer switch an accessibility service on
                s.say(getContext().getString(R.string.helper_enable_hint));
                listener.onAccessibilitySettings();
                return;
            case "stockhome":
                // The TV's own home becomes the default until TV Town is opened from the app list again.
                HomeKeyService.setMode(getContext(), HomeKeyService.STOCK);
                if (!listener.onOpenStockHome()) {
                    HomeKeyService.setMode(getContext(), HomeKeyService.TV_TOWN);
                    s.say(getContext().getString(R.string.stock_home_off));
                } else {
                    sheet = null;
                }
                return;
            default:
        }
        if (tag.startsWith("item:")) {
            List<String> o = order();
            String id = tag.substring(5);
            if (o.contains(id)) {
                if (o.size() <= 1) return;
                o.remove(id);
                r.checked = false;
            } else if (o.size() >= MAX_ITEMS) {
                s.say(getContext().getString(R.string.carousel_full, MAX_ITEMS));
                return;
            } else {
                o.add("allapps".equals(o.get(o.size() - 1)) ? o.size() - 1 : o.size(), id);   // keep All apps last
                r.checked = true;
            }
            saveOrder(o);
        }
    }

    // ---- keys ------------------------------------------------------------------------------------

    /** Back: closes the topmost layer, else returns to the apps row. Always handled. */
    boolean back() {
        touch();
        if (listAll == 4 && appsMoving) {   // put the app down where it is
            appsMoving = false;
            invalidate();
            return true;
        }
        if (listAll == 4 && appsFrom != null) {   // Apps on Home: back to Customize
            listAll = 0;
            sheet = appsFrom;
            appsFrom = null;
            invalidate();
            return true;
        }
        if (listAll != 0) {   // Show all: back to Home
            listAll = 0;
            invalidate();
            return true;
        }
        if (sheet != null && sheet.open) closeSheet();
        else if (info != null) info = null;
        else if (allAppsOpen) allAppsOpen = false;
        else if (inputs != null) inputs = null;
        else setRow(Row.APPS);
        invalidate();
        return true;
    }

    // ---- resume place (#109): Home's row and selections, saved on exit and put back on a cold launch ----

    /** Home's focus place as it stands now (read on pause, written by {@link ResumeNav}). */
    ResumeNav.Home captureHomeNav() {
        ResumeNav.Home h = new ResumeNav.Home();
        h.row = row.name();
        h.topSel = topSel;
        h.actSel = actSel;
        h.randSel = randSel;
        h.freshPos = freshPos;
        h.contAt = contAt;
        h.listAtW = listAtW;
        h.smartPage = smartPage;
        h.smartAt = smartAt;
        h.carouselPos = carouselPos;
        return h;
    }

    /**
     * Puts a saved focus place back (cold launch only). Selections are kept as saved
     * and clamped by the loads that already clamp them (showFresh, the smart-shelf
     * load, findContinue) and by the guarded uses; the row goes through
     * {@link ResumeNav#decideHomeRow} with the same permitted checks setRow uses, so
     * a locked or hidden shelf is never restored open — it falls back to the app bar
     * and opens only when the viewer navigates to it (with its usual prompt).
     */
    void restoreHomeNav(ResumeNav.Home h) {
        if (h == null) return;
        carouselPos = Math.max(0, h.carouselPos);
        actSel = Math.max(0, h.actSel);
        randSel = Math.max(0, Math.min(tileCount - 1, h.randSel));
        freshPos = Math.max(0, h.freshPos);
        contAt = Math.max(0, h.contAt);
        listAtW = Math.max(0, h.listAtW);
        smartPage = Math.max(0, h.smartPage);
        smartAt = Math.max(0, h.smartAt);
        topSel = T_DISCOVER;
        for (int t : TOP_ORDER) if (t == h.topSel) topSel = h.topSel;
        String target = ResumeNav.decideHomeRow(h.row,
                Access.permitted(getContext(), "featured"),
                Access.permitted(getContext(), "resume"),
                Access.permitted(getContext(), "list"));
        Row r;
        try {
            r = Row.valueOf(target);
        } catch (Exception ignored) {
            r = Row.APPS;
        }
        changeRow(r);
        invalidate();
    }

    void reset() {
        ControlCenter.closeIfOpen();
        boolean setup = sheet != null && "welcome".equals(sheet.id) && !prefs.getBoolean("welcomed", false);
        if (!setup) sheet = null;   // Home in the middle of the first setup keeps the setup open
        info = null;
        allAppsOpen = false;
        allT = infoT = 0;
        inputs = null;
        listAll = 0;   // the Continue list, too
        setRow(Row.APPS);
        invalidate();
    }

    /**
     * Back from something played from the Random pop-up (within two hours): the same results again, on the same
     * card. True when they were shown.
     */
    /** A coloured button: that Random pop-up (0 Movie, 1 Series, 2 Music, 3 Extras), from anywhere. */
    
    void colourButton(int button) {
        Context fc = getContext();
        if (button == 0 && listener != null && Features.on(fc, Features.MOVIES)) listener.onMovies();
        else if (button == 1 && listener != null && Features.on(fc, Features.SERIES)) listener.onSeries();
        else if (button == 2 && Features.on(fc, Features.SURPRISE)) openRandom(0);
        else if (button == 3 && Features.on(fc, Features.SURPRISE)) openRandom(1);
    }

    void openRandom(int kind) { gate("random",() -> randomTitle(kind)); }
    private void randomTitle(int kind) {
        if (listener == null) return;
        if (IptvAccount.get(getContext()) == null) { openSourceSetup(); return; }
        work.execute(() -> {
            try {
                List<Catalog.Title> got = Iptv.get(getContext()).page(kind == 1 ? Iptv.SERIES : Iptv.MOVIE,null,null,"random",0,1);
                post(() -> { if (!got.isEmpty()) openInfo(got.get(0)); else message("This IPTV category is empty."); });
            } catch (java.io.IOException e) {
                post(() -> message(Secrets.isStorageFailure(e)   // #121: a full disk is not a connection problem
                        ? "Could not load the IPTV library — the TV is low on space."
                        : "Could not load the IPTV library."));
            }
        });
    }

    
    static int colourKind(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_PROG_RED: return 0;
            case KeyEvent.KEYCODE_PROG_GREEN: return 1;
            case KeyEvent.KEYCODE_PROG_YELLOW: return 2;
            case KeyEvent.KEYCODE_PROG_BLUE: return 3;
            default: return -1;
        }
    }


    private final Runnable snapBehind = () -> {
        if (noOverlay() && running && getContext() instanceof android.app.Activity) Frost.capture((android.app.Activity) getContext());
    };

    /** A moment after the screen comes to rest: keep the blurred picture for pop-ups up to date. */
    private void snapSoon() {
        removeCallbacks(snapBehind);
        postDelayed(snapBehind, 700);
    }

    private void touch() {
        snapSoon();
        lastInput = SystemClock.uptimeMillis();
        if (idlePaused) {
            idlePaused = false;
            schedule();
        }
    }

    private void setRow(Row r) {
        String k = r == Row.CONT ? "resume" : r == Row.LIST ? "list" : r == Row.NEW || r == Row.ACTIONS ? "featured" : null;
        if (k != null && !Access.permitted(getContext(),k)) {
            if (!Access.hidden(getContext(),k)) gate(k,() -> changeRow(r));
            return;
        }
        changeRow(r);
    }
    private void changeRow(Row r) {
        if (r == row) return;
        boolean wasCovers = row == Row.CONT || row == Row.LIST || row == Row.SMART || row == Row.NOTHING, covers = r == Row.CONT || r == Row.LIST || r == Row.SMART || r == Row.NOTHING;
        if (covers && !wasCovers) shelfAt = barAt = SystemClock.uptimeMillis();   // the bar turns away, the covers rise
        else if (covers) shelfAt = SystemClock.uptimeMillis();                     // the next page of covers rises
        if (wasCovers && !covers) barAt = SystemClock.uptimeMillis();               // the bar comes back
        row = r;
        rowChanged = sweepStart = SystemClock.uptimeMillis();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        touch();
        long t = SystemClock.uptimeMillis();
        
        if (keyCode == KeyEvent.KEYCODE_SEARCH || keyCode == KeyEvent.KEYCODE_VOICE_ASSIST) {   // the mic button
            if (event.getRepeatCount() == 0 && listener != null) listener.onVoice();
            return true;
        }
        if (colourKind(keyCode) >= 0) {   // without the home helper the coloured buttons still work here
            if (event.getRepeatCount() == 0) colourButton(colourKind(keyCode));   // #126: a held colour button acts once, like every other OK here
            return true;
        }
        if (isSelect(keyCode)) {
            if (event.getRepeatCount() == 0) {
                longPressed = false;
                event.startTracking();
            }
            return true;
        }
        boolean handled;
        if (sheet != null && sheet.open) handled = sheet.key(keyCode, this, event.getRepeatCount());
        else if (info != null) handled = infoKey(keyCode);
        else if (allAppsOpen) handled = gridKey(keyCode);
        else if (inputs != null) handled = inputKey(keyCode);
        else if (listAll != 0) handled = listAllKey(keyCode);
        else handled = glassKey(keyCode);
        if (handled) invalidate();
        return handled || super.onKeyDown(keyCode, event);
    }

    private boolean gridKey(int keyCode) {
        int per = GRID_COLS * GRID_ROWS, pages = Math.max(1, (apps.size() + per - 1) / per);
        int onPage = Math.min(per, apps.size() - allPage * per);
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (allSel % GRID_COLS > 0) allSel--;
                else if (allPage > 0) {
                    allPage--;
                    allSel = Math.min(allSel + GRID_COLS - 1, per - 1);
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (allSel % GRID_COLS < GRID_COLS - 1 && allSel + 1 < onPage) allSel++;
                else if (allPage < pages - 1) {
                    allPage++;
                    allSel = Math.min(allSel - allSel % GRID_COLS, Math.min(per, apps.size() - allPage * per) - 1);
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (allSel >= GRID_COLS) allSel -= GRID_COLS;
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (allSel + GRID_COLS < onPage) allSel += GRID_COLS;
                else if (allSel / GRID_COLS < (onPage - 1) / GRID_COLS) allSel = onPage - 1;   // a shorter last row: its last app
                return true;
            default:
                return false;
        }
    }

    private boolean infoKey(int keyCode) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) infoSel = Math.max(0, infoSel - 1);
        else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) infoSel = Math.min(infoButtons().length - 1, infoSel + 1);
        return isDpad(keyCode);
    }

    private boolean inputKey(int keyCode) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) inputSel = Math.max(0, inputSel - 1);
        else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) inputSel = Math.min(inputs.size() - 1, inputSel + 1);
        else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) inputs = null;
        return isDpad(keyCode);
    }

    @Override
    public boolean onKeyLongPress(int keyCode, KeyEvent event) {
        if (!isSelect(keyCode)) return super.onKeyLongPress(keyCode, event);
        longPressed = true;
        if (noOverlay() && row == Row.CONT && contAt < contRow().size()) {   // held: the same details pop-up as a press
            openContDetails(contRow().get(contAt));
            return true;
        }
        if (noOverlay() && !GuestMode.enabled(getContext())) {   // #192: held OK on a suggestion title
            Catalog.Title sug = suggestionTitle();
            if (sug != null && NotInterested.eligible(sug)) { suggestionActions(sug); return true; }
        }
        Apps.App app = null;
        if (allAppsOpen) {
            int idx = allPage * GRID_COLS * GRID_ROWS + allSel;
            if (idx < apps.size()) app = apps.get(idx);
        } else if (noOverlay() && row == Row.APPS && front() != null) {
            app = front().app;
        }
        if (app != null && listener != null) listener.onAppInfo(app);
        return true;
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (!isSelect(keyCode)) return super.onKeyUp(keyCode, event);
        if (!longPressed && !event.isCanceled() && event.isTracking()) select();
        invalidate();
        return true;
    }

    private void select() {
        if (listAll != 0) {   // Show all: play the one chosen
            listAllSelect();
            return;
        }
        if (listener == null) return;
        if (sheet != null && sheet.open) {
            if (sheet.sectionRows != null && sheet.inRail) sheet.railOk(this);
            else if (sheet.solo != null) {
                if (!sheet.solo.key(KeyEvent.KEYCODE_DPAD_CENTER)) closeSheet();
            } else if (sheet.hasPane()) sheet.key(KeyEvent.KEYCODE_DPAD_CENTER, this, 0);
            else if (sheet.sel >= 0 && sheet.sel < sheet.rows.size()) activate(sheet, sheet.rows.get(sheet.sel));   // #126: an empty page has no row to act on (GlassSheet's own #111 guard, at the OK door too)
            return;
        }
        if (info != null) {
            Catalog.Title t = info;
            if (infoSel == 0) listener.onPlay(t);
            info = null;
            return;
        }
        if (allAppsOpen) {
            int idx = allPage * GRID_COLS * GRID_ROWS + allSel;
            if (idx < apps.size()) {
                allAppsOpen = false;
                listener.onOpenApp(apps.get(idx), null);
            }
            return;
        }
        if (inputs != null) {
            Inputs.Source s = inputs.get(inputSel);
            inputs = null;
            listener.onInput(s);
            return;
        }
        if (glassSelect()) return;
        switch (row) {
            case TOP:
                switch (topSel) {
                    case T_SEARCH: askSearch(); return;
                    case T_MIC: askVoiceSearch(); return;
                    case T_CUSTOMIZE: openCustomize(); return;
                    case T_WIFI: listener.onWifi(); return;
                    case T_HOME: setRow(Row.APPS); return;   // already here: down to the apps
                    case T_DISCOVER: listener.onDiscover(); return;
                    case T_MUST: listener.onLiveTv(); return;
                    case T_MOVIES: listener.onMovies(); return;
                    case T_MUSIC: listener.onSeries(); return;
                    default: openSettings();
                }
                return;
            case APPS:
                openItem(front(), false);
                return;
            case ACTIONS:
                if (actSel < actions.size()) runAction(actions.get(actSel));
                return;
            case SIDE:
                openSide(sideSel);
                return;
            case NOWP:   // Now playing: the player
                listener.onSeries();
                return;
            case CONT:   // View all (above the rows), or the film
                if (contSel < 0) {
                    listAll = 1;
                    listSel = 0;
                } else if (contSel < contRow().size()) openContDetails(contRow().get(contSel));
                return;
            case NEW: {
                {
                    if (freshSel < 0) {
                        listener.onDiscover();
                        listSel = 0;
                    } else if (freshSel < fresh.size()) listener.onPlay(fresh.get(freshSel));
                    return;
                }
            }

            default:
                openRandom(randSel);
        }
    }

    /** OK on an app card opens the app itself; the actions row is for the featured title. */
    private void openItem(@Nullable Item it, boolean fromAction) {
        if (it == null) return;
        switch (it.kind) {
            case DISCOVER: listener.onDiscover(); return;
            case ALL_APPS: openAllApps(); return;
            case INPUTS: openInputs(); return;
            default:
                if (it.app != null) listener.onOpenApp(it.app, centre());
        }
    }

    private void runAction(Action a) {
        Item it = front();
        switch (a.kind) {
            case "play": if (it != null && it.feature != null) listener.onPlay(it.feature); break;
            case "info": if (it != null && it.feature != null) openInfo(it.feature); break;
            case "discover": listener.onDiscover(); break;
            case "allapps": openAllApps(); break;
            case "inputs": openInputs(); break;
            default: openItem(it, true);
        }
    }

    private void openAllApps() { gate("apps",this::showApps); }
    private void showApps() {
        allAppsOpen = true;
        allPage = 0;
        allSel = 0;
    }

    private Rect centre() {
        int[] loc = new int[2];
        getLocationOnScreen(loc);
        int x = Math.round(CAR_X * k) + loc[0], y = Math.round(CAR_Y * k) + loc[1], r = Math.round(120 * k);
        return new Rect(x - r, y - r, x + r, y + r);
    }

    private static boolean isSelect(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }

    private static boolean isDpad(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN;
    }
}
