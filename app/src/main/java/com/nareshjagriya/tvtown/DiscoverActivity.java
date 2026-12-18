package com.nareshjagriya.tvtown;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;

/**
 * Discover. Down the left, one list: New, Trending, Top rated and Hidden gems, then the genres (DiscoverKinds). On the
 * right, a row for each of your apps: four covers in view, sliding sideways. Search, Movies / Series and the language
 * sit in the bar at the top (the last two drop down).
 *
 * The remote, everywhere the same: Right goes towards the covers, Left back towards the list, Up to the bar from the
 * top of either, Back steps out one level. Links can open it at a kind (EXTRA_KIND, e.g. "anime") or with a search.
 *
 * <p>#88: there is no Live TV section here any more. The sidebar's Live TV entry is a
 * launcher onto {@link LiveTvActivity} — the one three-pane Live TV screen the Home
 * dock tile also opens. (#193: top-level Back from there now lands on Home,
 * as it does from here; #88's return-to-this-screen is superseded.) A live
 * channel chosen in search results opens that same screen at its
 * channel. The retired section's shelves (My Channels, group shelves, the live
 * Continue Watching shelf), its sticky preview pane and its duplicated
 * preview/relay-fallback mechanism are removed; pins, order, history and guide data
 * live in shared storage and are read by the three-pane screen unchanged.
 *
 * <p>#92: under Live TV the sidebar carries two more actions — Refresh (the shared
 * manual refresh on OK, focus staying put) and Home (back to the main Home screen).
 * Like the Live TV entry they act on OK only and say so while highlighted.
 */
@androidx.media3.common.util.UnstableApi
public class DiscoverActivity extends GuardActivity {

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Lang.wrap(base));   // the language chosen in Customize
    }

    /** A search to run straight away (voice, or a suggestion from the keyboard). */
    static final String EXTRA_QUERY = "query";
    /** A kind to open at: an id from DiscoverKinds ("anime", "top-rated") or loose words ("K Drama"). */
    static final String EXTRA_KIND = "kind";

    /** The Favorites section's id (.33, #65): its own sidebar entry between Highlights and Movies. */
    static final String FAVORITES = "favorites";

    /** The sidebar's Refresh action id (#92): under Live TV, runs the shared manual refresh on OK. */
    static final String REFRESH = "refresh";
    /** The sidebar's Home action id (#92): under Refresh, leaves for the main Home screen on OK. */
    static final String HOME = "home";

    /**
     * Movies/Series show one poster row at a time with the hero above it (#47). Highlights joins
     * them (.33, #64) — the same single-row shape, one shelf at a time with its place in the
     * header — and so does Favorites (#65), which lists the owner's movies and series together.
     */
    static boolean singleRowSection(String entryId) {
        return Iptv.MOVIE.equals(entryId) || Iptv.SERIES.equals(entryId)
                || "popular".equals(entryId) || FAVORITES.equals(entryId);
    }

    /**
     * One title's cross-shelf identity (#128, #123(a)): the library row when the
     * title is in the library (scope, kind, id — a chart card for the same film
     * carries no library id and keys by its TMDB id instead, so the two forms
     * meet), else its TMDB id by kind, else its storage key. Pure.
     */
    static String shelfIdentity(Catalog.Title t) {
        if (t == null) return "";
        if (t.iptvScope != null && t.id > 0) return "iptv:" + t.iptvScope + ":" + t.type + ":" + t.id;
        if (t.tmdbId > 0) return "tmdb:" + t.type + ":" + t.tmdbId;
        return t.key();
    }

    /**
     * Every identity one title answers to (#128, #123(a)): its library row and
     * its TMDB id are both listed when known, so the chart form of a film meets
     * its library form on the other shelf. Pure.
     */
    static List<String> shelfIdentities(Catalog.Title t) {
        List<String> out = new ArrayList<>();
        if (t == null) return out;
        if (t.iptvScope != null && t.id > 0) out.add("iptv:" + t.iptvScope + ":" + t.type + ":" + t.id);
        if (t.tmdbId > 0) out.add("tmdb:" + t.type + ":" + t.tmdbId);
        out.add(t.key());
        return out;
    }

    /**
     * The Discover options rows, in menu order (#131): "Refresh data" sits second,
     * never last — it used to close the list, below the fold of the small dialog
     * beside the mini-player rows, and refresh is the one action this menu must
     * always show (manual-only, #23/#24). The Live TV options lead with it already.
     * Pure, so the order is unit-testable without a dialog.
     */
    /**
     * Whether the cached hero-overview layout no longer matches what the draw
     * would lay out (#189, performance): the trimmed text, the layout width and
     * the design scale (line spacing is set in design pixels) must all match,
     * or the layout is rebuilt. Pure, so the cache key is unit-testable; the
     * layout itself is built at most once per key instead of once per draw.
     */
    static boolean overviewStale(String text, int widthPx, float k, String cachedText, int cachedWidthPx, float cachedK) {
        return cachedText == null || widthPx != cachedWidthPx || k != cachedK || !text.equals(cachedText);
    }

    static List<String> optionsLabels(String hideLabel, boolean browseActive) {
        List<String> names = new ArrayList<>();
        names.add(hideLabel);
        names.add("Refresh data");
        names.add("Notify me watchlist");names.add("TV guide");names.add("Voice search");
        names.add("Follow all unmatched chart titles");
        if (browseActive) { names.add("Full-screen channel"); names.add("Close mini-player"); }
        return names;
    }

    /**
     * Highlights first-load rows minus the titles an earlier-loaded shelf already
     * shows (#128, #123(a) as proposed there): the same film no longer repeats
     * across the chart, Airing Today, a smart shelf, For You and Recently Added.
     * A shelf that would be emptied by the exclusion keeps its rows — each shelf
     * still answers its own question, and a scrolled-to shelf never vanishes.
     * Pure; the caller passes only already-loaded earlier shelves' titles.
     */
    static List<Catalog.Title> excludingEarlierRepeats(List<Catalog.Title> rows, List<Catalog.Title> earlier) {
        if (rows == null || rows.isEmpty() || earlier == null || earlier.isEmpty()) return rows;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Catalog.Title t : earlier) if (t != null) seen.addAll(shelfIdentities(t));
        java.util.List<Catalog.Title> kept = new ArrayList<>();
        for (Catalog.Title t : rows) {
            boolean repeat = false;
            if (t != null) for (String id : shelfIdentities(t)) if (seen.contains(id)) { repeat = true; break; }
            if (!repeat) kept.add(t);
        }
        return kept.isEmpty() && !rows.isEmpty() ? rows : kept;
    }

    /**
     * The sidebar's order (.33, #65; #92): search results when searching, then Highlights, then
     * Favorites, then each visible kind, then the Refresh and Home actions under Live TV.
     * Refresh and Home are always present — they are actions, not kinds, so the hide flags
     * (kids mode / Access) never remove them; Home stays reachable in every mode (#92).
     * Pure, so the placement can be unit-tested off the TV.
     */
    /**
     * One BACK press on Discover (#193), in priority order: an open drop-down
     * closes first, then a standing search clears back to the sections, and
     * anything else — every focus pane (rail, covers, top bar) is the screen's
     * top level — leaves for Home. Pure, so the ladder is unit-testable.
     */
    enum BackAction { CLOSE_MENU, CLEAR_SEARCH, GO_HOME }

    static BackAction backAction(boolean menuOpen, boolean searching) {
        if (menuOpen) return BackAction.CLOSE_MENU;
        if (searching) return BackAction.CLEAR_SEARCH;
        return BackAction.GO_HOME;
    }

    static java.util.List<String> sidebarIds(boolean hasQuery, boolean hideMovie, boolean hideSeries, boolean hideLive) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (hasQuery) out.add("results");
        out.add("popular");
        out.add(FAVORITES);
        if (!hideMovie) out.add(Iptv.MOVIE);
        if (!hideSeries) out.add(Iptv.SERIES);
        if (!hideLive) out.add(Iptv.LIVE);
        out.add(REFRESH);
        out.add(HOME);
        return out;
    }

    @Override String[] accessKeys() {
        String kind=getIntent().getStringExtra(EXTRA_KIND);
        if (kind != null && java.util.Arrays.asList(Iptv.KINDS).contains(kind)) return new String[]{"launcher","discover",kind};
        return getIntent().hasExtra(EXTRA_QUERY) ? new String[]{"launcher","discover","search"} : new String[]{"launcher","discover"};
    }
    private long revision, historyVersion, catalogVersion, dismissedVersion;
    private IptvAccount displayedAccount;
    private String shownAirDate = "";
    private long metadataRevision = -1;
    private final Runnable dayCheck = new Runnable() {
        public void run() {
            if (!inFront() || page == null) return;
            String date = Services.airDateKey(java.time.ZonedDateTime.now());
            boolean dateChanged = !date.equals(shownAirDate);
            shownAirDate = date;
            page.refreshAiring(dateChanged);
            page.postDelayed(this, 60000);
        }
    };
    private Page page;
    private android.widget.FrameLayout frame;
    private static final int SPEECH=814;
    /** Voice started from the top-bar microphone (#50): a failed or cancelled listen fails open into the search dialog, never a dead end. */
    private boolean speechFromMic;
    private void speech(){
        speech(false);
    }
    /** The top-bar microphone (#50): voice search directly, with the dialog as the fail-open landing. */
    void speechFromMic(){
        speech(true);
    }
    private void speech(boolean fromMic){
        speechFromMic=fromMic;
        android.content.Intent request=new android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        // #57/#58: same language rule as Home — the keyboard's language (Settings can pin it).
        VoiceLang.apply(this,request,"Say a title, channel, actor or director","قل اسم فيلم أو مسلسل أو قناة");
        try{startActivityForResult(request,SPEECH);}catch(android.content.ActivityNotFoundException missing){speechFromMic=false;page.searchBox();}
    }
    @Override protected void onActivityResult(int code,int result,android.content.Intent data){
        super.onActivityResult(code,result,data);
        if(code==SPEECH){
            boolean fromMic=speechFromMic;
            speechFromMic=false;
            List<String> words=data!=null?data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS):null;
            if(result==RESULT_OK && words!=null && !words.isEmpty() && !words.get(0).trim().isEmpty()){
                Access.gate(this,()->page.search(words.get(0)),"launcher","search");
            } else if(fromMic && page!=null){
                page.searchBox();   // recognition unavailable or heard nothing: the dialog, field focused (#50)
            }
        }
    }
    @Override protected void onNewIntent(android.content.Intent i){
        super.onNewIntent(i);setIntent(i);
        if(i.hasExtra("mini") && inFront())attachMini();
    }
    @Override void accessReady(){
        if(frame==null)return;
        attachMini();
        String scope=getIntent().getStringExtra("showAlerts");
        if(scope!=null){
            getIntent().removeExtra("showAlerts");
            IptvAccount account=IptvAccount.get(this);
            if(account!=null && account.scope.equals(scope)) Access.gate(this,()->{
                try{AvailabilityList.show(this,Iptv.get(this));}catch(java.io.IOException ignored){}
            },"launcher","list");
        }
    }
    private void attachMini(){
        String value=getIntent().getStringExtra("mini");
        if(value==null)return;
        getIntent().removeExtra("mini");
        BrowsePlayer.begin(this,IptvProgress.read(value));
        page.requestFocus();
    }
    private void tuneFromBrowse(Catalog.Title card){
        if(BrowsePlayer.same(card)){BrowsePlayer.full(this);return;}
        BrowsePlayer.close();IptvPlayback.open(this,card);
    }
    @Override protected void onStop(){
        if(page!=null){page.removeCallbacks(dayCheck);}
        super.onStop();
    }

    @Override protected void onPause() {
        super.onPause();
        // #109: the place on disk too, not only in the saved-state bundle — Back-finish
        // discards the bundle, and the process may die while this screen is stopped.
        if (page != null) ResumeNav.saveDiscoverPosition(this, page.capturePosition().encode());
    }

    @Override protected void onResume() {
        super.onResume();
        ResumeNav.saveScreen(this, ResumeNav.SCREEN_DISCOVER);   // #109: Discover is the showing browse screen now
        IptvAccount account = IptvAccount.get(this);
        long version = Iptv.changes.get();
        long connectionRevision = Tmdb.revision(this);
        if (revision != Access.version(this) || account != displayedAccount || catalogVersion != version || connectionRevision != metadataRevision) {
            metadataRevision = connectionRevision;
            displayedAccount = account;
            catalogVersion = version;
            revision = Access.version(this);
            PositionMemory keep = page.capturePosition();   // a rebuild must not cost the user their place
            page.buildKinds();
            page.restorePosition(keep);
            page.focusChanged();
        }
        long history = IptvProgress.historyVersion.get();
        long dismissed = NotInterested.revision();
        if (dismissed != dismissedVersion) {
            dismissedVersion = dismissed;
            historyVersion = history;
            // A dismissal or undo elsewhere changes every suggestion shelf (and its smart cache):
            // rebuild the section in place, keeping the row, card and scroll as pin changes do.
            page.rebuildSection();
        } else if (history != historyVersion) {
            historyVersion = history;
            // Watching something changed the history: refresh only the shelves that read it, in place.
            // Rebuilding the sections here used to throw away the row, card and scroll the user was on.
            page.refreshForYou();
        }
        page.removeCallbacks(dayCheck);
        dayCheck.run();
        AvailabilityList.check(this);
    }

    /** The browsing place, carried in the saved-state bundle so it survives the activity itself. */
    private static final String STATE_POSITION = "discover_position";

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        // Opening a title page is the heaviest thing this app does; on a small TV box the system can
        // destroy this stopped activity underneath it, and without this the recreation on Back starts
        // over at Highlights — every in-page rebuild already kept the place, this keeps it across that.
        if (page != null) state.putString(STATE_POSITION, page.capturePosition().encode());
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        page = new Page(this);
        frame=new android.widget.FrameLayout(this);frame.addView(page);setContentView(frame);
        page.setFocusable(true);
        page.requestFocus();
        boolean restored = false;
        if (state != null) {   // recreated after being destroyed under another screen: take the place back
            PositionMemory back = PositionMemory.decode(state.getString(STATE_POSITION));
            if (back.kindId != null) { page.restorePosition(back); restored = true; }
        }
        if (!restored && getIntent().getStringExtra(EXTRA_KIND) == null
                && getIntent().getStringExtra(EXTRA_QUERY) == null) {   // #109: no bundle (Back-finish, or a cold resume forward): the place saved on disk. An explicit tile/search arrival names its own start and wins, as it always has.
            String kept = ResumeNav.loadDiscoverPosition(this);
            if (kept != null) {
                PositionMemory back = PositionMemory.decode(kept);
                if (back.kindId != null) { page.restorePosition(back); restored = true; }
            }
        }
        // The launch intent's kind/query describe where a FRESH session starts, nothing more. When a
        // saved place was just restored they are stale: the Home category tiles launch Discover with
        // EXTRA_KIND (MainActivity.browse), and re-applying it here after a recreation under a title
        // page or the player threw away the restored section and landed the user on the tile's
        // section (defect #16: Back from any media always went to Movies).
        if (!restored) {
            String q = getIntent().getStringExtra(EXTRA_QUERY);
            if (q != null && !q.trim().isEmpty()) { page.search(q.trim(),getIntent().getBooleanExtra("person",false),getIntent().getIntExtra("personId",0)); }
            String kind = getIntent().getStringExtra(EXTRA_KIND);
            if (kind != null) page.openAt(kind);
        }
    }

    @Override
    public void onBackPressed() {
        if (!TvKeyboard.back() && !page.back()) goHome();
    }

    /**
     * Top-level Back (#193): land on Home however this screen was reached. The
     * launches from Home carry NEW_TASK (MainActivity.open), so a plain finish
     * here can surface the launcher instead of the Home screen that opened it;
     * bringing MainActivity forward explicitly (singleTask, CLEAR_TOP — the
     * same arrival as the sidebar's Home action) lands Home from any entry,
     * and finish() keeps this screen out of the way back. Unlike that action
     * the helper extra skips MainActivity's reset: Back preserves the place
     * he left Home in. The keyboard check above still runs first, so a key
     * press opening search keeps its own Back.
     */
    private void goHome() {
        android.content.Intent home = new android.content.Intent(this, MainActivity.class);
        home.putExtra(MainActivity.EXTRA_FROM_HELPER, true)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(home);
        finish();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        page.net.shutdownNow();
        page.artwork.shutdownNow();
    }

    private interface Loader {
        List<Catalog.Title> load(int offset) throws Exception;
    }

    /** A synchronous peek at a shelf's page in the generation cache (#53); null means "load async". */
    private interface ShelfPeek { List<Catalog.Title> peek(int offset); }

    /** One app's row of titles on the right. */
    private static final class Shelf {
        final String name;
        @Nullable
        final Loader loader;   // null: filled already (search results)
        @Nullable ShelfPeek peek;   // catalog shelves only: instant re-entry from cache (#53)
        final List<Catalog.Title> items = new ArrayList<>();
        IptvAccount sourceAccount;
        boolean asked, loaded, more;
        String emptyHint;
        boolean chart, airing, smart;
        boolean favorites;   // the Favorites section's one shelf (#65): kept (with its hint) even empty
        String group;        // a category shelf: its catalog category key (.30: also the lock mark's key)
        String catKind;      // a category shelf's kind, so its header can carry the lock mark (#56)
        long retryAiringAt;
        long chartVersion;
        String chartSummary;
        int sel;
        float fromX, toX;      // the first cover in view, gliding
        long at;

        Shelf(String name, @Nullable Loader loader) {
            this.name = name;
            this.loader = loader;
            if (loader == null) asked = loaded = true;
        }
    }

    /** A kind on the left with its rows on the right, built the first time you stop on it. */
    private static final class Entry {
        final String id, name;
        final boolean genre;
        final List<Shelf> rows = new ArrayList<>();
        String error;
        boolean built, searched;   // searched: the search's answer came (results only)
        int row;
        float fromY, toY;
        long at;

        Entry(String id, String name, boolean genre) {
            this.id = id;
            this.name = name;
            this.genre = genre;
        }
    }

    private static final class Page extends View {

        private static final String RESULTS = "results";
        private static final String[] TYPES = {L10n.t("Movies and series"), L10n.t("Movies"), L10n.t("Series")};
        // The top bar, left to right: search icon, microphone icon (#50), Options. Focus
        // indexes increase rightward and clamp at both ends (TopSearch.moveSlot).
        private static final int CAP_SEARCH = 0, CAP_MIC = 1, CAP_TYPE = 2, CAPS = 3;
        private static final int RAIL = 0, ROWS = 1, BAR = 2;   // where the focus is
        // Layout, in design pixels: the list on the left, the rows from ROWS_X to the screen's edge.
        private static final float LEFT = 60, RAIL_W = 285, TOP = 150, ITEM_H = 64, GENRES_GAP = 58, ROWS_X = 400,
                ROWS_R = 1840, GAP = 20, COLS = 7, HEAD_H = 52, TEXT_H = 108, MENU_ROW = 70;
        private static final int MENU_ROWS = 9;

        final ExecutorService net = Work.pool(4);
        final ExecutorService artwork = Work.pool(2);
        private boolean personOnly;
        private int personId;
        // #98: a manual refresh is in flight — the Refresh entry says so, repeats refused.
        private final RefreshCore.Feedback refreshing = RefreshCore.Feedback.SHARED;   // #133: one app-wide refresh flag
        private final Runnable imageChanged = this::postInvalidate;

        private boolean smartShown() {
            if (shown == null || kinds.isEmpty()) return false;
            Entry e = kinds.get(kindSel);
            for (Shelf shelf : e.rows) if (shelf.items.contains(shown)) return shelf.smart;
            return false;
        }
        private void showStage(Catalog.Title t) {
            if (t == null) { stage.show(null); return; }
            // #107: the full-screen stage art at full-screen size (w1280 wide, w780 when the
            // backdrop is the poster's own picture) — smart shelves keep their cache-only
            // address, since local() must never fetch the sharpened form.
            String url = smartShown() ? t.backdropLarge() : Artwork.fullBleed(t.backdropLarge(), t.poster());
            if (smartShown()) {
                Bitmap cached = ImageCache.local(url, imageChanged, 1280);
                if (cached == null) stage.show(null); else stage.show("smart:" + url, cached);
            } else stage.show(url);
        }

        // Browsing is not consent to refresh title metadata. Opened titles retain
        // their existing initial-enrichment path; use stored art on shelf cards.
        private void fillArtwork(Catalog.Title t) { }
        private final Activity act;
        private final float k;
        private final ArtStage stage;
        private final Paint heroShade = new Paint();
        /** Movies/Series (#51): the full-screen hero's scrims — darker toward the bottom, and toward the left. */
        private final Paint heroShadeDown = new Paint(), heroShadeLeft = new Paint();
        private final Paint heroTitle, availabilityText;
        /** Movies/Series (#51): the highlighted item's title and overview, at the title page's sizes. */
        private final Paint heroBigTitle, heroOver;
        // #189 perf: the hero overview's laid-out block, rebuilt only when its key changes
        // (it was re-laid-out on every draw — every glide frame re-measured the text).
        private android.text.StaticLayout heroOverviewLayout;
        private String heroOverviewText;
        private int heroOverviewWidth = -1;
        private float heroOverviewK = -1;
        private static final float SHELF_TOP = 416;
        // Movies/Series (#47): one poster row at a time, lower down, so the freed space
        // above it carries the highlighted item's hero (artwork, title, rating, year, overview).
        private static final float SINGLE_SHELF_TOP = 540;
        private float shelfTop = SHELF_TOP;
        private final GlassKit kit;
        private final Paint heading, meta, coverName, rowHead, rowCount, capText, railText, label;
        private final Paint plain = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Runnable settle = this::settled;
        private final List<Entry> kinds = new ArrayList<>();
        private int focus = RAIL, focusBeforeBar = RAIL;
        private int kindSel, cap, type, lang;
        private float railFrom, railTo;
        private long railAt;
        private int menu = -1, menuSel, menuTop;   // a drop-down under Movies / Series or the language
        private int shownKind = -1;                // the kind whose rows are loading or loaded
        private PositionMemory pendingRestore;     // a place to hand back after a rebuild, applied as rows land
        private boolean enterWhenLoaded;           // Right pressed before the rows came: go in when they do
        @Nullable
        private String query;
        @Nullable
        private Catalog.Title shown;

        Page(Activity act) {
            super(act);
            this.act = act;
            k = act.getResources().getDisplayMetrics().widthPixels / 1920f;
            stage = new ArtStage(this);
            stage.black = true;
            NoirKit nk = new NoirKit(act, k);
            kit = new GlassKit(act, null, k);
            heroShade.setShader(new android.graphics.LinearGradient(0,0,0,SHELF_TOP*k,
                    new int[]{0x9009080B,0x3D09080B,0xFF0B0B0E}, new float[]{0,0.38f,1},
                    android.graphics.Shader.TileMode.CLAMP));
            // Movies/Series (#51): the artwork is the section's full-screen background, so the
            // scrim covers the whole screen and only deepens — it never goes opaque and cuts
            // the picture off above the poster row (the .27 banner). Darker toward the bottom
            // (behind the row and its words) and toward the left (behind the rail and hero text).
            heroShadeDown.setShader(new android.graphics.LinearGradient(0, 0, 0, 1080 * k,
                    new int[]{0x3309080B, 0x5C09080B, 0xD90B0B0E, 0xF20B0B0E},
                    new float[]{0, 0.45f, 0.8f, 1},
                    android.graphics.Shader.TileMode.CLAMP));
            heroShadeLeft.setShader(new android.graphics.LinearGradient(0, 0, 1920 * k, 0,
                    new int[]{0xB30B0B0E, 0x000B0B0E}, new float[]{0, 1},
                    android.graphics.Shader.TileMode.CLAMP));
            heroTitle = shade(nk.inter(54,700,0,Color.WHITE));
            heroBigTitle = shade(nk.inter(80,700,0,Color.WHITE));   // the title page's title, sized for the hero area
            heroOver = shade(nk.inter(28,400,0,Color.WHITE));
            availabilityText = nk.inter(19,600,0,Color.WHITE);
            heading = shade(nk.inter(40, 600, 0, Color.WHITE));
            meta = shade(nk.inter(24, 500, 0, Color.WHITE));
            coverName = shade(nk.inter(28, 600, 0, Color.WHITE));
            rowHead = shade(nk.inter(30, 600, 0, Color.WHITE));
            rowCount = shade(nk.inter(24, 500, 0, 0xB4FFFFFF));
            capText = nk.inter(24, 500, 0, Color.WHITE);
            railText = nk.inter(27, 500, 0, Color.WHITE);
            label = nk.inter(21, 600, 0.08f, 0xA0FFFFFF);
            buildKinds();
            focusChanged();   // the first kind's rows start loading
        }

        private Paint shade(Paint p) {
            p.setShadowLayer(4 * k, 0, 1 * k, 0x8C000000);
            return p;
        }

        // ---- the kinds and their rows ------------------------------------------------------------------

        private void refreshForYou() {
            for (Entry e : kinds) {
                for (Shelf s : e.rows) {
                    if (("For You".equals(s.name) || "Continue Watching".equals(s.name)) && !s.asked) {
                        s.items.clear(); s.sel = 0; s.fromX = s.toX = 0; s.loaded = false;
                        if (kinds.get(kindSel) == e) ask(e,s);
                    }
                }
            }
        }

        private void refreshAiring(boolean dateChanged) {
            long now = SystemClock.elapsedRealtime();
            for (Entry e : kinds) for (Shelf shelf : e.rows) {
                if (!shelf.airing || !dateChanged && (shelf.retryAiringAt == 0 || now < shelf.retryAiringAt)) continue;
                shelf.retryAiringAt = 0;
                shelf.items.clear();
                shelf.sel = 0;
                shelf.fromX = shelf.toX = 0;
                shelf.loaded = false;
                shelf.chartSummary = shelf.emptyHint = null;
                if (e == kinds.get(kindSel)) ask(e,shelf);
                invalidate();
            }
        }

        private void buildKinds() {
            kinds.clear();
            shownKind = -1;
            shown = null;
            pendingRestore = null;   // a fresh build forgets any older snapshot; restorePosition re-arms it
            for (String id : sidebarIds(query != null, Access.hidden(act, Iptv.MOVIE),
                    Access.hidden(act, Iptv.SERIES), Access.hidden(act, Iptv.LIVE))) {
                if (id.equals(RESULTS)) kinds.add(new Entry(id, "“" + query + "”", false));
                else if (id.equals("popular")) kinds.add(new Entry(id, "Highlights", false));
                else if (id.equals(FAVORITES)) kinds.add(new Entry(id, "Favorites", false));
                else if (id.equals(REFRESH)) kinds.add(new Entry(id, "Refresh", false));   // #92 action
                else if (id.equals(HOME)) kinds.add(new Entry(id, "Home", false));         // #92 action
                else kinds.add(new Entry(id, Iptv.label(id), false));
            }
            kindSel = Math.max(0, Math.min(kindSel, kinds.size() - 1));
            invalidate();
        }

        void search(String q) {
            java.util.regex.Matcher person=java.util.regex.Pattern.compile(
                    "(?i)^(?:actor|actress|director|directed by|(?:films|movies|shows|series) (?:with|starring|directed by))[: ]+(.+)$").matcher(q.trim());
            if(person.matches())search(person.group(1),true,0);else search(q,false,0);
        }
        void search(String q,boolean people,int id) {
            query=q;personOnly=people;personId=id;
            buildKinds();
            kindSel = 0;
            focus = RAIL;
            enterWhenLoaded = true;
            settled();
            invalidate();
        }

        /** Opens on a kind, its rows loading. */
        void openAt(String id) {
            for (int i = 0; i < kinds.size(); i++) if (kinds.get(i).id.equals(id)) kindSel = i;
            focus = RAIL;
            focusChanged();
        }

        // ---- keeping your place across a rebuild -------------------------------------------------

        /** Everything a rebuild would throw away: the section, the focus, and every row/card/scroll. */
        PositionMemory capturePosition() {
            PositionMemory m = new PositionMemory();
            if (!kinds.isEmpty()) m.kindId = kinds.get(Math.max(0, Math.min(kindSel, kinds.size() - 1))).id;
            m.focus = focus;
            m.query = query; m.personOnly = personOnly; m.personId = personId;   // #126: the results section only exists with its words
            for (Entry e : kinds) {
                PositionMemory.EntryPos ep = m.entry(e.id);
                ep.row = e.row;
                ep.fromY = e.fromY;
                ep.toY = e.toY;
                for (Shelf s : e.rows) {
                    // A shelf with nothing in it yet has no live place worth telling: its card index
                    // is still the default 0, and recording it would overwrite a real saved place.
                    if (s.items.isEmpty()) continue;
                    PositionMemory.ShelfPos sp = new PositionMemory.ShelfPos();
                    sp.sel = s.sel;
                    sp.fromX = s.fromX;
                    sp.toX = s.toX;
                    ep.shelves.put(s.name, sp);
                }
            }
            // A restore may still be waiting for rows that have not landed (above all on recreation,
            // where onResume's rebuild captures before the restored section has loaded anything).
            // What this capture could not see, the pending snapshot still knows — keep it.
            m.absorb(pendingRestore);
            return m;
        }

        /**
         * Hands a captured place back after buildKinds(): the section and entry rows at once, and the
         * shelf positions as each shelf's rows and items land (see applyEntryRestore/applyShelfRestore).
         */
        void restorePosition(PositionMemory m) {
            if (m == null) return;
            pendingRestore = m;
            // #126: a saved search can only resolve once its section exists again —
            // rebuild the kinds with the saved words standing (and keep the snapshot
            // armed: buildKinds forgets it, so it is handed back right after).
            if (m.query != null) {
                personOnly = m.personOnly; personId = m.personId;
                if (!m.query.equals(query)) {
                    query = m.query;
                    buildKinds();
                    pendingRestore = m;
                }
            }
            List<String> ids = new ArrayList<>();
            for (Entry e : kinds) ids.add(e.id);
            int at = m.kindIndex(ids);
            if (at >= 0) kindSel = at;
            for (Entry e : kinds) {
                PositionMemory.EntryPos ep = m.entries.get(e.id);
                if (ep == null) continue;
                e.row = ep.row;
                e.fromY = e.toY = ep.toY;
                // Shelves already holding items take their place back now, not whenever they next
                // happen to load: a shelf that is never re-asked would otherwise keep the default.
                for (Shelf s : e.rows) {
                    if (s.items.isEmpty()) continue;
                    PositionMemory.ShelfPos sp = m.shelf(e.id, s.name);
                    if (sp == null) continue;
                    s.sel = PositionMemory.clampSel(sp.sel, s.items.size());
                    s.fromX = s.toX = PositionMemory.clampScroll(sp.toX, s.items.size(), (int) COLS);
                    s.at = SystemClock.uptimeMillis();
                }
            }
            if (m.focus == RAIL || m.focus == ROWS || m.focus == BAR) focus = m.focus;
            invalidate();
        }

        /** Once an entry's rows exist again, its row and vertical scroll are clamped back into range. */
        private void applyEntryRestore(Entry e) {
            if (pendingRestore == null) return;
            PositionMemory.EntryPos ep = pendingRestore.entries.get(e.id);
            if (ep == null) return;
            e.row = PositionMemory.clampRow(ep.row, e.rows.size());
            e.fromY = e.toY = PositionMemory.clampRowScroll(ep.toY, e.rows.size());
            e.at = SystemClock.uptimeMillis();
        }

        /**
         * The user moved by hand: the pending snapshot learns the new place, so a shelf load that
         * lands late re-applies where the user actually is instead of snapping the focus back to
         * the restored card. The snapshot itself stays armed — other shelves may still be loading.
         */
        private void syncPending(Entry e, Shelf s) {
            if (pendingRestore == null || s == null) return;
            PositionMemory.ShelfPos sp = pendingRestore.shelf(e.id, s.name);
            if (sp == null) return;
            sp.sel = s.sel;
            sp.fromX = sp.toX = s.toX;
        }

        /** Once a shelf's items exist again, its focused card and horizontal scroll go back where they were. */
        private void applyShelfRestore(Entry e, Shelf s) {
            if (pendingRestore == null) return;
            PositionMemory.ShelfPos sp = pendingRestore.shelf(e.id, s.name);
            if (sp == null) return;
            s.sel = PositionMemory.clampSel(sp.sel, s.items.size());
            s.fromX = s.toX = PositionMemory.clampScroll(sp.toX, s.items.size(), (int) COLS);
            s.at = SystemClock.uptimeMillis();
        }

        private WheelArt.Glyph glyphOf(Entry e) {
            switch (e.id) {
                case RESULTS: return WheelArt.Glyph.SEARCH;
                case "new": return WheelArt.Glyph.SUN;
                case "popular": return WheelArt.Glyph.PULSE;
                case "favorites": return WheelArt.Glyph.HEART;
                case Iptv.MOVIE: return WheelArt.Glyph.STAR;
                case Iptv.LIVE: return WheelArt.Glyph.TV;
                case REFRESH: return WheelArt.Glyph.REDO;   // #92
                case HOME: return WheelArt.Glyph.GRID;      // #92
                default: return WheelArt.Glyph.TELESCOPE;
            }
        }

        /** The rows for a kind: one per app (search results: by the app each is on). */
        private static final int CHUNK = 48;

        private void build(Entry e) {
            if (e.built) return;
            e.built = true;
            final String words = e.id.equals(RESULTS) ? query : null;
            final boolean peopleSearch=personOnly;
            final int requestedPerson=personId;
            final IptvAccount buildingAccount = IptvAccount.get(act);
            // Instant path (#53): when this generation already holds the category
            // map / smart shelves, the rows are created right here — no pool hop
            // and no blank placeholder rows behind a loading state.
            List<Shelf> fast = tryFastShelves(e, words, peopleSearch, requestedPerson);
            if (fast != null) { finishBuild(e, fast, null, buildingAccount); return; }
            net.execute(() -> {
                List<Shelf> shelves = new ArrayList<>();
                String issue = null;
                try {
                    Iptv db = Iptv.get(act);
                    if (db.account != buildingAccount) throw new java.io.IOException();
                    shelves = createShelves(e, db, words, peopleSearch, requestedPerson, null, null);
                } catch (Exception ex) {
                    issue = Secrets.isStorageFailure(ex)   // #121: a full disk is not a connection problem
                            ? "Could not load the IPTV library — the TV is low on space."
                            : "Could not load the IPTV library.";
                }
                final String error = issue;
                final List<Shelf> made = shelves;
                post(() -> finishBuild(e, made, error, buildingAccount));
            });
        }

        /** Lands a built section's rows: shared by the instant path and the loader pool. */
        private void finishBuild(Entry e, List<Shelf> shelves, String error, IptvAccount buildingAccount) {
            if (!kinds.contains(e) || act.isDestroyed()) return;
            if (buildingAccount != IptvAccount.get(act)) { PositionMemory keep = capturePosition(); buildKinds(); restorePosition(keep); focusChanged(); return; }
            for (Shelf shelf : shelves) shelf.sourceAccount = buildingAccount;
            e.rows.addAll(shelves);
            e.error = error;
            e.searched = true;
            applyEntryRestore(e);
            loadNearby(e);
            loaded();
        }

        /** The section's shelves from cache alone, or null when any needed list is not cached yet. */
        private List<Shelf> tryFastShelves(Entry e, String words, boolean peopleSearch, int requestedPerson) {
            try {
                Iptv db = Iptv.get(act);
                if (db.account != IptvAccount.get(act)) return null;
                java.util.EnumMap<SmartShelves.Shelf,List<Catalog.Title>> smart = null;
                Map<String,String> groups = null;
                if (e.id.equals("popular")) {
                    smart = db.peekSmartShelves();
                    if (smart == null) return null;
                } else if (Iptv.LIVE.equals(e.id) || REFRESH.equals(e.id) || HOME.equals(e.id)) {
                    // #88/#92: the Live TV entry is a launcher onto LiveTvActivity and Refresh/Home
                    // are actions; none has shelves here, so nothing to peek and nothing to load.
                } else if (!e.id.equals(RESULTS)) {
                    groups = db.peekCategories(e.id);
                    if (groups == null) return null;
                }
                return createShelves(e, db, words, peopleSearch, requestedPerson, groups, smart);
            } catch (Exception ex) { return null; }
        }

        /**
         * The rows for a section: loaders created, nothing fetched (the chart, personal
         * and page loaders run later through ask()). The category map and smart shelves
         * come from the caller — queried on the pool thread, or peeked from the
         * generation cache on the instant path (#53).
         */
        private List<Shelf> createShelves(Entry e, Iptv db, String words, boolean peopleSearch, int requestedPerson,
                Map<String,String> groups, java.util.EnumMap<SmartShelves.Shelf,List<Catalog.Title>> smartMap) throws Exception {
            List<Shelf> shelves = new ArrayList<>();
            // #88: Live TV has no section here — its sidebar entry opens LiveTvActivity.
            // #92: Refresh and Home are actions on OK, likewise section-less.
            if (Iptv.LIVE.equals(e.id) || REFRESH.equals(e.id) || HOME.equals(e.id)) return shelves;
            {
                    if (e.id.equals("popular")) {
                        for (String kind : new String[]{Iptv.MOVIE,Iptv.SERIES}) {
                            if (Access.hidden(act,kind)) continue;
                            String label = Iptv.MOVIE.equals(kind) ? "Trending Movies" : "Trending Series";
                            Shelf chart = new Shelf(label, offset -> Services.chartWithAvailability(db, kind));
                            chart.chart = true;
                            shelves.add(chart);
                        }
                        if (!Access.hidden(act, Iptv.SERIES)) {
                            Shelf airing = new Shelf(L10n.t("Airing Today"),
                                    offset -> Services.airingToday(db, java.time.ZonedDateTime.now()));
                            airing.chart = airing.airing = true;
                            shelves.add(airing);
                        }
                        for (java.util.Map.Entry<SmartShelves.Shelf,List<Catalog.Title>> entry : (smartMap != null ? smartMap : db.smartShelves()).entrySet()) {
                            if (entry.getValue().isEmpty()) continue;
                            Shelf smart = new Shelf(L10n.t(entry.getKey().label), null);
                            smart.smart = true;
                            smart.items.addAll(entry.getValue());
                            shelves.add(smart);
                        }
                        if(Access.permitted(act,"resume")) shelves.add(new Shelf("Continue Watching",offset->offset==0?IptvProgress.shelf(db,CHUNK-1):Collections.emptyList()));
                        shelves.add(new Shelf("For You", offset -> offset == 0
                                ? Services.forYou(db, CHUNK - 1) : java.util.Collections.emptyList()));
                        shelves.add(new Shelf("Recently Added", offset -> offset == 0
                                ? db.featured("new", CHUNK - 1) : java.util.Collections.emptyList()));
                    } else if (e.id.equals(FAVORITES)) {
                        // Favorites (.33, #65): every liked movie and series together in the
                        // section's one row, newest first, resolved to live catalog titles.
                        // An empty shelf stays (with its hint from ask()), never an error.
                        Shelf fav = new Shelf("Favorites", offset -> Favorites.titles(db, offset, CHUNK));
                        fav.favorites = true;
                        shelves.add(fav);
                    } else if (e.id.equals(RESULTS)) {
                        for (String kind : Iptv.KINDS) {
                            if (Access.hidden(act,kind)) continue;
                            Shelf shelf = new Shelf(Iptv.label(kind),
                                    offset -> peopleSearch ? db.person(kind,words,requestedPerson,offset,CHUNK) : db.page(kind,null,words,"catalog",offset,CHUNK));
                            if (!peopleSearch) shelf.peek = offset -> db.peekPage(kind,null,words,"catalog",offset,CHUNK);
                            shelves.add(shelf);
                        }
                    } else {
                        // Every category opens with its own Continue Watching and Watchlist,
                        // filtered to the category's kind, before its catalog shelves (.15).
                        // A shelf that loads empty is dropped by ask(), so an unused one
                        // never shows as an empty row. (Live TV never reaches this branch:
                        // its entry returns no shelves above, #88.)
                        if (Access.permitted(act,"resume"))
                            shelves.add(new Shelf("Continue Watching",
                                    offset -> offset == 0 ? IptvProgress.shelf(db,e.id,CHUNK-1) : Collections.emptyList()));
                        shelves.add(new Shelf("Watchlist",
                                offset -> offset == 0 ? PersonalShelves.watchlist(db,e.id,CHUNK-1) : Collections.emptyList()));
                        Map<String,String> groupMap = groups != null ? groups : db.categories(e.id);
                        for (Map.Entry<String,String> g : groupMap.entrySet()) {
                            Shelf shelf = new Shelf(g.getValue(), offset -> db.page(e.id,g.getKey(),null,"catalog",offset,CHUNK));
                            shelf.group = g.getKey();
                            shelf.catKind = e.id;
                            shelf.peek = offset -> db.peekPage(e.id,g.getKey(),null,"catalog",offset,CHUNK);
                            shelves.add(shelf);
                        }
                    }
            }
            return shelves;
        }

        private void loadNearby(Entry e) {
            if (act.isFinishing() || act.isDestroyed()) return;
            for (int i=e.row; i<Math.min(e.row+4,e.rows.size()); i++) {
                Shelf s = e.rows.get(i);
                if (!s.loaded || s.chart && s.chartVersion != Iptv.changes.get() || s.more && s.sel >= s.items.size()-6) ask(e,s);
            }
        }

        /** Titles already showing on earlier loaded Highlights shelves (#128, #123(a)). */
        private List<Catalog.Title> earlierHighlights(Entry e, Shelf s) {
            List<Catalog.Title> earlier = new ArrayList<>();
            int at = e.rows.indexOf(s);
            for (int i = 0; i < at; i++) {
                Shelf o = e.rows.get(i);
                if (o.loaded && (o.chart || o.airing || o.smart)) earlier.addAll(o.items);
            }
            return earlier;
        }

        /** Whether cross-shelf exclusion applies to this load (#128, #123(a)): Highlights' own first loads only. */
        private boolean dedupeAgainstEarlier(Entry e, Shelf s, int offset) {
            return offset == 0 && "popular".equals(e.id)
                    && ("For You".equals(s.name) || "Recently Added".equals(s.name));
        }

        private void ask(Entry e,Shelf s) {
            if (s.asked) return;
            // Instant path (#53): a catalog shelf whose page this generation already
            // holds lands synchronously — revisiting a section shows it at once,
            // with no loading state at all. Chart/airing/For You shelves keep their
            // async paths (their results refresh in place by design).
            if (s.peek != null && !s.chart && !s.airing) {
                List<Catalog.Title> hit = null;
                try { hit = s.peek.peek(s.items.size()); } catch (RuntimeException ignored) { }
                if (hit != null) {
                    s.loaded = true;
                    s.more = hit.size() == CHUNK;
                    s.items.addAll(hit);
                    if (s.items.isEmpty()) {
                        int at = e.rows.indexOf(s);
                        e.rows.remove(s);
                        if (pendingRestore != null) pendingRestore.forget(e.id, s.name);
                        if (e.row > at) e.row--;
                        e.row = Math.max(0,Math.min(e.row,e.rows.size()-1));
                        e.toY = e.fromY = e.row;
                        loadNearby(e);
                    }
                    applyShelfRestore(e, s);
                    loaded();
                    return;
                }
            }
            s.asked = true;
            int offset = s.chart ? 0 : s.items.size();
            long chartVersion = Iptv.changes.get();
            String airDate = s.airing ? Services.airDateKey(java.time.ZonedDateTime.now()) : "";
            net.execute(() -> {
                IptvAccount account = s.sourceAccount;
                long revision = Access.version(act);
                List<Catalog.Title> result = new ArrayList<>();
                boolean failed = false;
                boolean suggestions = offset == 0 && "For You".equals(s.name);
                long historyAtStart = IptvProgress.historyVersion.get();
                if (suggestions) {
                    try {
                        Iptv db = Iptv.get(act);
                        if (db.account == account) {
                            List<Catalog.Title> local = Services.forYou(db,CHUNK-1,true);
                            if (!local.isEmpty()) post(() -> {
                                if (!kinds.contains(e) || act.isDestroyed() || account != IptvAccount.get(act)
                                        || revision != Access.version(act) || historyAtStart != IptvProgress.historyVersion.get()
                                        || !s.items.isEmpty()) return;
                                s.items.addAll(dedupeAgainstEarlier(e, s, offset)
                                        ? excludingEarlierRepeats(local, earlierHighlights(e, s)) : local);   // #128 (#123(a))
                                loaded();
                            });
                        }
                    } catch (java.io.IOException ignored) { }
                }
                try { result = s.loader.load(offset); } catch (Exception ex) { failed = true; }
                String hint = null;
                if (result.isEmpty() && s.name.equals("For You")) {
                    IptvAccount active = IptvAccount.get(act);
                    if (active == null || IptvProgress.history(act,active.scope).isEmpty())
                        hint = "Watch a movie or episode to get recommendations.";
                    else hint = "No matching recommendations in your IPTV library yet.";
                }
                if (s.airing && result.isEmpty()) {
                    hint = Tmdb.token(act).isEmpty() ? L10n.t("Connect TMDB in Settings → Library to see Airing Today.")
                            : failed ? L10n.t("TMDB could not load today’s schedule.")
                            : L10n.t("TMDB lists no series airing today.");
                }
                if (s.favorites && result.isEmpty() && !failed)
                    hint = L10n.t("No favorites yet. Long-press a movie or series and choose Add to favorites.");
                final String emptyHint = hint;
                final List<Catalog.Title> rows = result;
                final boolean error = failed;
                post(() -> {
                    if (!kinds.contains(e) || act.isDestroyed()) return;
                    if (account != IptvAccount.get(act) || revision != Access.version(act)) {
                        PositionMemory keep = capturePosition(); buildKinds(); restorePosition(keep); focusChanged(); return;
                    }
                    s.asked = false;
                    if (suggestions && historyAtStart != IptvProgress.historyVersion.get()) {
                        s.items.clear(); s.sel = 0; s.fromX = s.toX = 0; s.loaded = false;
                        if (kinds.get(kindSel) == e) ask(e,s);
                        return;
                    }
                    if (s.airing && !airDate.equals(Services.airDateKey(java.time.ZonedDateTime.now()))) {
                        s.loaded = false;
                        if (e == kinds.get(kindSel)) ask(e,s);
                        return;
                    }
                    s.loaded = true;
                    // #128 (#123(a)): For You / Recently Added drop titles an earlier-loaded
                    // Highlights shelf already shows; a shelf emptied by this keeps its rows.
                    List<Catalog.Title> shown = dedupeAgainstEarlier(e, s, offset)
                            ? excludingEarlierRepeats(rows, earlierHighlights(e, s)) : rows;
                    if (s.airing) s.retryAiringAt = error ? SystemClock.elapsedRealtime() + 300_000L : 0;
                    s.more = !s.chart && rows.size() == CHUNK;
                    if (s.chart) {
                        s.items.clear();
                        s.chartVersion = chartVersion;
                        s.chartSummary = null;
                        s.sel = Math.min(s.sel, Math.max(0,rows.size()-1));
                        s.toX = Math.min(s.toX, Math.max(0,rows.size()-COLS));
                        s.fromX = s.toX;
                    }
                    if (suggestions && !shown.isEmpty()) {
                        String key = s.sel < s.items.size() ? s.items.get(s.sel).key() : null;
                        s.items.clear();
                        s.sel = 0;
                        if (key != null) for (int i=0; i<shown.size(); i++)
                            if (key.equals(shown.get(i).key())) { s.sel = i; break; }
                        s.fromX = s.toX = Math.max(0,Math.min(s.sel,shown.size()-COLS));
                    }
                    if(s.chart && account!=null && AvailabilityList.filtered(act,account.scope)){
                        for(Catalog.Title t:rows) if(t.availability==Catalog.Availability.IN_LIBRARY)s.items.add(t);
                        s.sel=Math.min(s.sel,Math.max(0,s.items.size()-1));s.fromX=s.toX=Math.min(s.toX,Math.max(0,s.items.size()-COLS));
                    }else s.items.addAll(shown);
                    if (s.chart && !rows.isEmpty()) {
                        int matched = 0, unknown = 0;
                        for (Catalog.Title t : rows) {
                            if (t.availability == Catalog.Availability.IN_LIBRARY) matched++;
                            if (t.availability == Catalog.Availability.UNKNOWN) unknown++;
                        }
                        s.chartSummary = rows.get(0).chartSource + "  ·  " + matched + " of " + rows.size() + " in IPTV"
                                + (unknown > 0 ? "  ·  " + unknown + " unchecked" : "");
                    }
                    if (error && !s.airing) e.error = "Could not load the IPTV library.";
                    s.emptyHint = s.chart && s.items.isEmpty() && !rows.isEmpty() ? "No chart titles match the current filter." : emptyHint;
                    if (s.items.isEmpty() && s.emptyHint == null) {
                        int at = e.rows.indexOf(s);
                        e.rows.remove(s);
                        if (pendingRestore != null) pendingRestore.forget(e.id, s.name);   // the shelf is gone; its saved place goes with it
                        if (e.row > at) e.row--;
                        e.row = Math.max(0,Math.min(e.row,e.rows.size()-1));
                        e.toY = e.fromY = e.row;
                        loadNearby(e);
                    }
                    applyShelfRestore(e, s);
                    loaded();
                });
            });
        }

        /** Something arrived: Right pressed while loading goes in now; with nothing at all, the focus stays left. */
        private void loaded() {
            Entry e = kinds.get(kindSel);
            if (enterWhenLoaded && hasCovers(e)) {
                enterWhenLoaded = false;
                enterRows();
            }
            // While the rows are still on their way in — above all right after a restore, when the
            // place was handed back before any covers landed — the focus stays in the rows; only a
            // section that has finished loading and truly has nothing sends it back to the list.
            if (focus == ROWS && !hasCovers(e) && !stillLoading(e)) focus = RAIL;
            focusChanged();
        }

        private static boolean hasCovers(Entry e) {
            for (Shelf s : e.rows) if (!s.items.isEmpty()) return true;
            return false;
        }

        private static boolean stillLoading(Entry e) {
            if (!e.built || !e.searched) return true;
            for (Shelf s : e.rows) if (!s.loaded) return true;
            return false;
        }

        // ---- the title in focus -----------------------------------------------------------------------

        @Nullable
        private Shelf focusedRow() {
            Entry e = kinds.get(kindSel);
            return e.rows.isEmpty() ? null : e.rows.get(Math.min(e.row, e.rows.size() - 1));
        }

        @Nullable
        private Catalog.Title focused() {
            Shelf s = focusedRow();
            return s == null || s.items.isEmpty() ? null : s.items.get(Math.min(s.sel, s.items.size() - 1));
        }

        private void focusChanged() {
            removeCallbacks(settle);
            postDelayed(settle, 260);   // while you move quickly, nothing is fetched for what you pass
            invalidate();
        }

        private void settled() {
            if (shownKind != kindSel) {   // the kind you stopped on: its rows load
                shownKind = kindSel;
                Entry e = kinds.get(kindSel);
                build(e);
                loadNearby(e);
            }
            loadNearby(kinds.get(kindSel));
            Catalog.Title t = focus == ROWS ? focused() : null;
            if (t == null) t = firstCover(kinds.get(kindSel));   // the picture behind: the focused cover, else the kind's first
            if (t == null && shown != null) { shown = null; stage.show(null); }
            if (t != null && t != shown) {
                shown = t;
                showStage(t);
            }
            invalidate();
        }

        @Nullable
        private static Catalog.Title firstCover(Entry e) {
            for (Shelf s : e.rows) if (!s.items.isEmpty()) return s.items.get(0);
            return null;
        }

        /** Movies, Series, Highlights and Favorites show one poster row at a time (#47, #64, #65). */
        private boolean singleRowMode() {
            return !kinds.isEmpty()
                    && DiscoverActivity.singleRowSection(kinds.get(Math.max(0, Math.min(kindSel, kinds.size() - 1))).id);
        }

        private void openDetails(Catalog.Title card) {
            TitleActivity.open(act,card);
        }

        // ---- drawing -----------------------------------------------------------------------------------

        private RectF gr(float x, float y, float w, float h) {
            return new RectF(x * k, y * k, (x + w) * k, (y + h) * k);
        }

        @Override
        protected void onDraw(Canvas c) {
            Frost.frame(this);   // selections glide (Frost.plate)
            long now = SystemClock.uptimeMillis();
            if (shown != null) {
                String art = shown.backdropLarge();
                if (!smartShown() && (art == null || art.equals(shown.poster()))) fillArtwork(shown);
                showStage(shown);
            }
            if (singleRowMode()) {
                // Movies/Series (#51): the highlighted item's artwork is the section's
                // full-screen background — behind the rail, the top bar and the poster row —
                // under scrims that deepen toward the bottom and the left. With no artwork
                // the stage draws the dark page and the scrims leave it dark (fail open).
                stage.drawHero(c,now);
                c.drawRect(0,0,getWidth(),getHeight(),heroShadeDown);
                c.drawRect(0,0,getWidth(),getHeight(),heroShadeLeft);
            } else {
                stage.draw(c,now);
                c.drawRect(0,0,getWidth(),getHeight(),heroShade);
            }
            shelfTop = singleRowMode() ? SINGLE_SHELF_TOP : SHELF_TOP;
            if (shown != null && shownKind == kindSel) {
                    // Movies/Series (#51): the highlighted item's information over the
                    // full-screen artwork — its title at the title page's size, then the
                    // existing meta with rating, date and resume state. Unknown fields are
                    // omitted, never faked. Other sections keep the .27 hero text.
                    Paint titlePaint = singleRowMode() ? heroBigTitle : heroTitle;
                    c.drawText(fit(shown.title,titlePaint,(ROWS_R-ROWS_X)*k),ROWS_X*k,312*k,titlePaint);
                    String details = shown.meta();
                    if (singleRowMode()) {
                        // The Movies/Series hero (#47, #51): rating and airing year/date join the
                        // meta, and the overview follows — omitted when unknown, never faked.
                        String rating = Spotlight.ratingText(shown);
                        if (rating != null) details += "  ·  " + rating;
                        if (shown.year <= 0) {   // meta() already carries the year when known
                            String aired = Spotlight.dateText(shown);
                            if (aired != null) details += "  ·  " + aired;
                        }
                        if (shown.resumeItem != null)
                            details += "  ·  " + L10n.t("Resume") + " · " + Math.max(1, shown.resumeItem.position / 60000) + L10n.t(" min");   // #134: a sub-minute resume never reads "0 min" (TitleActivity floors at 1)
                    }
                    if (shown.availability != null)
                        details = shown.availability.description + "  ·  " + details;
                    boolean shownFavorite = Favorites.isFavorite(act, shown);
                    if (shownFavorite) details += "  ·  " + L10n.t("Favorite");
                    if (focus == ROWS && shown.iptvScope != null)
                        details += kinds.get(kindSel).id.equals(RESULTS) ? "  ·  OK to play  ·  Hold OK for details"
                                : !GuestMode.enabled(act) && NotInterested.eligible(shown)
                                ? "  ·  Hold OK for options"   // #192: the menu there carries Not interested / Watched
                                : "  ·  Hold OK to play";
                    String fittedDetails = fit(details,meta,(ROWS_R-ROWS_X)*k);
                    c.drawText(fittedDetails,ROWS_X*k,362*k,meta);
                    if (shownFavorite) {   // the drawn heart after the hero meta (#65)
                        float hx = ROWS_X * k + meta.measureText(fittedDetails) + 22 * k;
                        if (hx + 20 * k < ROWS_R * k) Frost.heartGlyph(c, hx, 362 * k - 9 * k, 26 * k);
                    }
                    if (singleRowMode() && shown.overview != null && !shown.overview.trim().isEmpty()) {
                        String text = shown.overview.trim();
                        int widthPx = Math.round((ROWS_R - ROWS_X) * k);
                        if (overviewStale(text, widthPx, k, heroOverviewText, heroOverviewWidth, heroOverviewK)) {
                            heroOverviewLayout = android.text.StaticLayout.Builder
                                    .obtain(text, 0, text.length(),
                                            new android.text.TextPaint(heroOver), widthPx)
                                    .setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END)
                                    .setLineSpacing(4 * k, 1).build();
                            heroOverviewText = text;
                            heroOverviewWidth = widthPx;
                            heroOverviewK = k;
                        }
                        c.save();
                        c.translate(ROWS_X * k, 392 * k);
                        heroOverviewLayout.draw(c);
                        c.restore();
                    }
            }
            c.drawText(L10n.t("Discover"), LEFT * k, 92 * k, heading);
            Entry e = kinds.get(kindSel);
            drawRail(c, now);
            drawRows(c, e, now);
            drawBar(c);
            if (menu >= 0) drawMenu(c);
            boolean moving = stage.moving(now) || now - railAt < Frost.GLIDE_MS || now - e.at < Frost.GLIDE_MS;
            for (Shelf sh : e.rows) moving |= now - sh.at < Frost.GLIDE_MS;
            if (moving) postInvalidateOnAnimation();
        }

        /** Where a kind sits in the list, before scrolling: the first ones together, the genres after a heading. */
        private float itemY(int i) {
            float y = TOP + i * ITEM_H;
            int firstGenre = -1;
            for (int j = 0; j < kinds.size(); j++) if (kinds.get(j).genre) {
                firstGenre = j;
                break;
            }
            return firstGenre >= 0 && i >= firstGenre ? y + GENRES_GAP : y;
        }

        /** The list down the left: one column, scrolling to keep the chosen kind in view. */
        private void drawRail(Canvas c, long now) {
            float want = railTo, y = itemY(kindSel);
            if (y - want > 1000 - ITEM_H) want = y - (1000 - ITEM_H);
            if (y - want < TOP + (kindSel == 0 ? 0 : ITEM_H)) want = Math.max(0, y - TOP - (kindSel == 0 ? 0 : ITEM_H));
            if (want != railTo) {
                railFrom = Frost.glide(railFrom, railTo, now, railAt);
                railTo = want;
                railAt = now;
            }
            float scroll = Frost.glide(railFrom, railTo, now, railAt);
            // The rail is one piece of Home's smoked glass, from the title to the foot of the screen
            RectF panel = gr(LEFT - 18, 132, RAIL_W + 36, 1040 - 132);
            Frost.smoked(c, panel, 36 * k, k);
            c.save();
            c.clipRect(panel.left, panel.top + 8 * k, panel.right, panel.bottom - 8 * k);
            for (int i = 0; i < kinds.size(); i++) {
                Entry e = kinds.get(i);
                float top = itemY(i) - scroll;
                if (top + ITEM_H < 120 || top > 1080) continue;
                if (e.genre && (i == 0 || !kinds.get(i - 1).genre)) {   // a fine line, then the heading
                    plain.setColor(0x26FFFFFF);
                    c.drawRect((LEFT + 18) * k, (top - 50) * k, (LEFT + RAIL_W - 18) * k, (top - 50) * k + Math.max(1, k), plain);
                    c.drawText(L10n.t("GENRES"), (LEFT + 22) * k, (top - 16) * k, label);
                }
                RectF r = gr(LEFT, top, RAIL_W, ITEM_H - 6);
                boolean on = i == kindSel, here = on && focus == RAIL && menu < 0;
                if (here) Frost.plate(c, r, 22 * k, k);   // the focus: the clear glass every list in TV Town has
                else if (on) {   // chosen, but the focus is on the posters: a quiet pill
                    plain.setColor(0x1FFFFFFF);
                    c.drawRoundRect(r, 22 * k, 22 * k, plain);
                }
                if (on) {   // the chosen kind's mark: a short jewel bar at the left edge
                    plain.setShader(new android.graphics.LinearGradient(0, r.top, 0, r.bottom, 0xFF8A6BFF, 0xFFD9468F, android.graphics.Shader.TileMode.CLAMP));
                    plain.setAlpha(here ? 255 : 200);
                    float bh = r.height() * 0.46f;
                    c.drawRoundRect(r.left + 8 * k, r.centerY() - bh / 2, r.left + 13 * k, r.centerY() + bh / 2, 3 * k, 3 * k, plain);
                    plain.setShader(null);
                    plain.setAlpha(255);
                }
                railText.setAlpha(on ? 255 : 190);
                railText.setFakeBoldText(on);
                float tx = r.left + 30 * k;
                if (!e.genre) {
                    kit.drawGlyph(c, kit.glyph(glyphOf(e), 28), r.left + 48 * k, r.centerY(), on ? 255 : 190);
                    tx = r.left + 80 * k;
                } else {   // a genre: a small dot in place of an icon, so the column lines up
                    plain.setColor(on ? 0xFFE7DCFF : 0x66FFFFFF);
                    c.drawCircle(r.left + 48 * k, r.centerY(), 4.5f * k, plain);
                    tx = r.left + 80 * k;
                }
                c.drawText(fit(e.id.equals(REFRESH) && refreshing.running() ? "Refreshing…" : e.name, railText, r.right - tx - 20 * k), tx, r.centerY() + 10 * k, railText);   // #98
            }
            railText.setAlpha(255);
            railText.setFakeBoldText(false);
            c.restore();
        }

        private static float cardW() {
            return (ROWS_R - ROWS_X - (COLS - 1) * GAP) / COLS;
        }

        private static float cardH() {
            return cardW() * 1.45f;
        }

        private static float rowStep() {
            return HEAD_H + cardH() + TEXT_H + GAP;
        }

        /** A row for each app: its name and count, then its covers, four in view and the next peeking in at the edge. */
        private void drawRows(Canvas c, Entry e, long now) {
            float w = cardW(), h = cardH();
            c.save();
            c.clipRect((ROWS_X - 20) * k, (shelfTop-16) * k, getWidth(), getHeight());
            if (shownKind != kindSel || e.rows.isEmpty() && stillLoading(e)) {   // on its way
                for (int i = 0; i < COLS; i++) blank(c, gr(ROWS_X + i * (w + GAP), shelfTop + HEAD_H, w, h));
                c.restore();
                return;
            }
            if (e.rows.isEmpty() && !stillLoading(e)) {
                boolean narrowed = type != 0 || lang != 0;
                // #92: Refresh/Home are actions like the Live TV entry (#88) — highlighting
                // says what OK does and nothing happens until OK (never on highlight).
                c.drawText(e.id.equals(REFRESH) && refreshing.running() ? RefreshCore.REFRESHING_LABEL : e.error != null ? e.error : e.id.equals(RESULTS) ? L10n.t("Nothing found") : Iptv.LIVE.equals(e.id) ? "Live TV" : REFRESH.equals(e.id) ? "Refresh" : HOME.equals(e.id) ? "Home" : "This IPTV category is empty", ROWS_X * k, (shelfTop + 40) * k, rowHead);   // #98
                c.drawText(e.id.equals(REFRESH) && refreshing.running() ? "Please wait…" : e.error != null ? (IptvAccount.get(act) == null ? "Press OK to connect your account" : "Press OK to retry") : e.id.equals(RESULTS) ? "Try other words" : Iptv.LIVE.equals(e.id) ? "Press OK to open Live TV" : REFRESH.equals(e.id) ? "Press OK to refresh" : HOME.equals(e.id) ? "Press OK to go Home" : "Try another kind on the left",
                        ROWS_X * k, (shelfTop + 84) * k, meta);
                c.restore();
                return;
            }
            float first = Frost.glide(e.fromY, e.toY, now, e.at);
            boolean single = singleRowMode();   // Movies/Series: the focused category's row only (#47)
            int r0 = single ? Math.min(e.row, e.rows.size() - 1) : Math.max(0, (int) Math.floor(first));
            int rEnd = single ? r0 + 1 : e.rows.size();
            for (int r = r0; r < rEnd; r++) {
                float y = single ? shelfTop : shelfTop + (r - first) * rowStep();
                if (y > 1080) break;
                Shelf sh = e.rows.get(r);
                String head = sh.name + shelfLockSuffix(sh);
                c.drawText(head, ROWS_X * k, (y + 34) * k, rowHead);
                if (sh.emptyHint != null && sh.items.isEmpty()) {
                    c.drawText(sh.emptyHint, ROWS_X*k, (y+100)*k, meta);
                    continue;
                }
                if (sh.loaded && !sh.items.isEmpty()) {
                    String n = sh.items.size() + (sh.more ? "+" : "") + (sh.items.size() == 1 ? L10n.t(" title") : L10n.t(" titles"));
                    if (sh.chartSummary != null) n = sh.chartSummary;
                    else if (single) n += "  ·  " + (r + 1) + L10n.t(" of ") + e.rows.size() + L10n.t(" categories");
                    c.drawText(n, ROWS_X * k + rowHead.measureText(head) + 18 * k, (y + 34) * k, rowCount);
                }
                if (!sh.loaded) {
                    for (int i = 0; i < COLS; i++) blank(c, gr(ROWS_X + i * (w + GAP), y + HEAD_H, w, h));
                    continue;
                }
                float scroll = Frost.glide(sh.fromX, sh.toX, now, sh.at);
                for (int i = Math.max(0, (int) Math.floor(scroll)); i < sh.items.size() && i < scroll + COLS + 1; i++) {
                    RectF rc = gr(ROWS_X + (i - scroll) * (w + GAP), y + HEAD_H, w, h);
                    Catalog.Title t = sh.items.get(i);
                    boolean chosen = focus == ROWS && r == e.row && i == sh.sel, rowOn = focus == ROWS && r == e.row;
                    RectF pr = chosen ? Frost.posterGrown(rc, Frost.POSTER_GROW) : rc;   // the chosen poster grows; no frame round it
                    if (chosen) Frost.posterShadow(c, pr, 24 * k, k);
                    String poster = t.poster();
                    if (!sh.smart && (poster == null || t.rating <= 0)) fillArtwork(t);
                    // #107: a card's poster at the card's own width (posterSharp prefers the
                    // enrichment poster and raises a stored w342 to w500/w780 as the card
                    // needs) — never the raw stored thumbnail stretched into the card. Smart
                    // shelves stay cache-only (local), so their address is untouched.
                    String pic = sh.smart ? (poster != null ? poster : t.backdropCard())
                            : poster != null ? t.posterSharp(Math.round(rc.width()))
                            : Artwork.sharpen(t.backdropCard(), Math.round(rc.width()));
                    Bitmap b = pic != null ? (sh.smart ? ImageCache.local(pic, imageChanged, Math.round(rc.width()))
                            : ImageCache.get(pic, imageChanged, null, Math.round(rc.width()))) : null;
                    if (b != null) drawCover(c, b, pr);
                    else blank(c, pr);
                    if (chosen) Frost.posterRing(c, pr, 24 * k, k);
                    else if (rowOn) Frost.posterDim(c, rc, 24 * k);
                    if (sh.chart && t.availability != null) drawAvailability(c,pr,t.availability);
                    Frost.posterRating(c,pr,MediaRating.label(t.rating),k);
                    if (Favorites.isFavorite(act,t)) Frost.heartBadge(c,pr,k);   // #65: the gold heart, top-left
                    coverName.setAlpha(chosen || !rowOn ? 255 : 170);
                    meta.setAlpha(chosen || !rowOn ? 255 : 150);
                    float ty = chosen ? pr.bottom - rc.bottom : 0;   // the words move down with the grown poster
                    // #56: a card whose item, category or containing list is locked carries the mark here.
                    c.drawText(fit((t.event!=null?t.event.title:t.title) + (Access.effectivelyLocked(act,t) ? " 🔒" : ""), coverName, rc.width()), rc.left, rc.bottom + 38 * k + ty, coverName);
                    List<String> line = new ArrayList<>();
                    line.add(t.type.equals(Iptv.LIVE) ? "Live TV" : t.isSeries() ? L10n.t("Series") : L10n.t("Film"));
                    if (t.year > 0) line.add(String.valueOf(t.year));
                    if(t.event!=null){line.clear();line.add((t.event.current(System.currentTimeMillis())?"Live now":t.event.clock())+" · "+t.title);}
                    else if(Iptv.LIVE.equals(t.type) && Access.permitted(act,"guide")){
                        // #93: no listing, no line — Now and Next are drawn only when the
                        // guide has them, closing up (Next takes Now's slot when Now is absent).
                        line.clear();
                        if(t.onAir!=null)line.add("Now · "+t.onAir.title);
                        if(t.upNext!=null&&line.isEmpty())line.add("Next · "+t.upNext.label());
                        else if(t.upNext!=null)c.drawText(fit("Next · "+t.upNext.label(),meta,rc.width()),rc.left,rc.bottom+95*k+ty,meta);
                    }else if(t.resumeItem!=null){line.clear();line.add("Resume · "+Math.max(1,t.resumeItem.position/60000)+" min");}   // #134: never "0 min", as TitleActivity reads it
                    if(!line.isEmpty())c.drawText(fit(TextUtils.join("  ·  ", line), meta, rc.width()), rc.left, rc.bottom + 70 * k + ty, meta);
                    coverName.setAlpha(255);
                    meta.setAlpha(255);
                }
            }
            c.restore();
        }

        private void drawAvailability(Canvas c, RectF poster, Catalog.Availability status) {
            float left = poster.left + 8*k, bottom = poster.bottom - 10*k;
            float width = availabilityText.measureText(status.badge) + 18*k;
            plain.setColor(status == Catalog.Availability.IN_LIBRARY ? 0xF1265849 : 0xF12B2836);
            c.drawRoundRect(left,bottom-34*k,left+width,bottom,9*k,9*k,plain);
            c.drawText(status.badge,left+9*k,bottom-9*k,availabilityText);
        }

        private void blank(Canvas c, RectF r) {
            Frost.surface(c, r, 24 * k, k);
        }

        private String capWord(int i) {
            switch (i) {
                case CAP_SEARCH: return query != null ? query : L10n.t("Search");
                case CAP_TYPE: return "Options  ▾";
                default: return (lang == 0 ? L10n.t("All languages") : Catalog.languages()[lang][0]) + "  ▾";
            }
        }

        private RectF capRect(int i) {
            float right = 1840;
            for (int j = CAPS - 1; j > i; j--) right -= capW(j);
            // Each icon stands on its own (#49, #50): a GAP left of the search icon and a
            // GAP left of the microphone, so the pair reads as two buttons beside Options.
            right -= TopSearch.GAP * Math.max(0, CAP_MIC - i + 1);
            return new RectF((right - capW(i)) * k, 40 * k, right * k, 112 * k);
        }

        private float capW(int i) {
            if (i == CAP_SEARCH || i == CAP_MIC) return TopSearch.ICON;   // #49/#50: icons, not fields — the same on every page
            return capText.measureText(capWord(i)) / k + 60;
        }

        private void drawBar(Canvas c) {
            RectF opt=capRect(CAP_TYPE);Frost.surface(c,opt,28*k,k);
            if(focus==BAR && cap==CAP_TYPE)Frost.posterRing(c,opt,28*k,k);
            c.drawText(capWord(CAP_TYPE),opt.left+24*k,opt.centerY()+8*k,capText);
            Frost.micIconButton(c,capRect(CAP_MIC),k,focus == BAR && cap==CAP_MIC);   // #50: beside the search icon
            Frost.searchIconButton(c,capRect(CAP_SEARCH),k,focus == BAR && cap==CAP_SEARCH);
        }

        private void options(){
            DiscoverActivity host=(DiscoverActivity)act;
            IptvAccount account=IptvAccount.get(act);if(account==null){IptvSettings.show(act);return;}
            List<String> names = optionsLabels(
                    (AvailabilityList.filtered(act,account.scope)?"✓ ":"")+"Hide titles not in my IPTV",
                    BrowsePlayer.active());
            final int refreshAt = 1;   // #131: Refresh leads (see optionsLabels), never closes the list
            IptvAccount.SourceInfo activeSource = IptvAccount.activeSource(act);
            Access.dialog(act).setTitle("Discover options")
                .setMessage(activeSource == null ? "" : "Source: " + activeSource.name)
                .setItems(names.toArray(new String[0]),(dialog,i)->{
                if(account!=IptvAccount.get(act))return;
                if(i==refreshAt){refreshData();return;}
                if(i==0){AvailabilityList.filter(act,account.scope);PositionMemory keep=capturePosition();buildKinds();restorePosition(keep);focusChanged();}
                if(i==2) Access.gate(act,()->{try{AvailabilityList.show(act,Iptv.get(act));}catch(java.io.IOException ignored){}},"list");
                if(i==3) Access.gate(act,()->GuideActivity.open(act,null),"live","guide");
                if(i==4) Access.gate(act,host::speech,"search");
                if(i==5) Access.gate(act,()->AvailabilityList.followMissing(host,account),"launcher","list");
                if(i==6)BrowsePlayer.full(host);if(i==7)BrowsePlayer.close();
            }).show();
        }

        /**
         * The manual Refresh (#23; since #24 the ONLY refresh there is): the IPTV
         * catalog and guide are fetched now, and the TMDB/discovery side is cleared
         * with them — chart cache dropped, every shelf snapshot deleted — so the
         * sections rebuild around the place he was standing from fresh data on both
         * sides, never from a stored shelf the refresh was supposed to replace.
         */
        private void refreshData(){
            IptvAccount account=IptvAccount.get(act);
            if(account==null)return;
            // #98: feedback from the moment OK is pressed (the Refresh entry and its page
            // show it until done, plus an immediate toast); repeat OKs start nothing.
            if (!refreshing.begin()) return;
            android.widget.Toast.makeText(act, RefreshCore.REFRESHING_LABEL,
                    android.widget.Toast.LENGTH_LONG).show();
            invalidate();
            net.execute(() -> {
                // #71: the one shared manual refresh (ManualRefresh.run) — the same
                // code the Settings "Refresh library" row runs, R13 report included.
                RefreshCore.Report report = ManualRefresh.run(act);
                refreshing.end();   // #133: the shared flag clears here too, even if the UI post below is dropped with a destroyed view
                post(() -> {
                    refreshing.end();
                    if (act.isDestroyed() || account != IptvAccount.get(act)) return;
                    android.widget.Toast.makeText(act, report.summary(),
                            android.widget.Toast.LENGTH_LONG).show();
                    PositionMemory keep = capturePosition();
                    buildKinds();
                    restorePosition(keep);
                    focusChanged();
                });
            });
        }

        private String[] menuItems() {
            if (menu == CAP_TYPE) return TYPES;
            String[][] l = Catalog.languages();
            String[] out = new String[l.length];
            for (int i = 0; i < l.length; i++) out[i] = i == 0 ? L10n.t("All languages") : l[i][0];
            return out;
        }

        /** Movies / Series or the language: a list dropping from its button, the current one ticked. */
        private void drawMenu(Canvas c) {
            String[] it = menuItems();
            int n = Math.min(MENU_ROWS, it.length);
            if (menuSel < menuTop) menuTop = menuSel;
            if (menuSel >= menuTop + n) menuTop = menuSel - n + 1;
            RectF from = capRect(menu);
            float rowH = MENU_ROW * k, w = Math.max(from.width(), 400 * k);
            RectF box = new RectF(from.right - w, 124 * k, from.right, 124 * k + n * rowH + 24 * k);
            Frost.dropdown(c, box, 30 * k, new RectF(0, 0, getWidth(), getHeight()), stage.bits(), k);
            int now = menu == CAP_TYPE ? type : lang;
            for (int v = 0; v < n; v++) {
                int i = menuTop + v;
                RectF r = new RectF(box.left + 12 * k, box.top + 12 * k + v * rowH, box.right - 12 * k, box.top + 12 * k + (v + 1) * rowH);
                if (i == menuSel) Frost.lift(c, r, 20 * k, k);
                c.drawText(fit(it[i], railText, r.width() - 90 * k), r.left + 26 * k, r.centerY() + 10 * k, railText);
                if (i == now) Frost.tick(c, r.right - 32 * k, r.centerY(), 13 * k, k);
            }
        }

        private final android.graphics.Path clip = new android.graphics.Path();

        private void drawCover(Canvas c, Bitmap b, RectF r) {
            float want = r.width() / r.height(), have = b.getWidth() / (float) b.getHeight();
            android.graphics.Rect from;
            if (have > want) {
                int w = Math.round(b.getHeight() * want), x0 = (b.getWidth() - w) / 2;
                from = new android.graphics.Rect(x0, 0, x0 + w, b.getHeight());
            } else {
                int h = Math.round(b.getWidth() / want), y0 = Math.round((b.getHeight() - h) * 0.2f);
                from = new android.graphics.Rect(0, y0, b.getWidth(), y0 + h);
            }
            c.save();
            clip.reset();
            clip.addRoundRect(r, 24 * k, 24 * k, android.graphics.Path.Direction.CW);
            c.clipPath(clip);
            c.drawBitmap(b, from, r, stage.bits());
            c.restore();
        }

        private static String fit(String s, Paint p, float room) {
            return TextUtils.ellipsize(s, new TextPaint(p), room, TextUtils.TruncateAt.END).toString();
        }

        // ---- the remote -----------------------------------------------------------------------------------

        @Override
        public boolean onKeyDown(int code, KeyEvent ev) {
            if(code==KeyEvent.KEYCODE_MENU){if(ev.getRepeatCount()==0)options();return true;}
            if(code==KeyEvent.KEYCODE_VOICE_ASSIST){if(ev.getRepeatCount()==0)Access.gate(act,((DiscoverActivity)act)::speech,"search");return true;}
            if (code == KeyEvent.KEYCODE_SEARCH) {
                if (ev.getRepeatCount() == 0) askSearch();
                return true;
            }
            Catalog.Title card = focus == ROWS && menu < 0 ? focused() : null;
            if (card != null && (code == KeyEvent.KEYCODE_MEDIA_PLAY || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)) {
                if (ev.getRepeatCount() == 0) playFocused(card);
                return true;
            }
            if (card != null && code == KeyEvent.KEYCODE_INFO && card.iptvScope != null) {
                if (ev.getRepeatCount() == 0) openDetails(card);
                return true;
            }
            boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
            boolean up = code == KeyEvent.KEYCODE_DPAD_UP, down = code == KeyEvent.KEYCODE_DPAD_DOWN,
                    left = code == KeyEvent.KEYCODE_DPAD_LEFT, right = code == KeyEvent.KEYCODE_DPAD_RIGHT;
            if (!ok && !up && !down && !left && !right) return super.onKeyDown(code, ev);
            // #126: a held OK acts once — on a card it is deferred to key-up below, and
            // everywhere else (rail, bar, a closing drop-down) its auto-repeats are
            // swallowed here instead of re-firing the action under the thumb.
            if (ok && ev.getRepeatCount() > 0) return true;
            if (ok && card != null) {
                if (ev.getRepeatCount() == 0) {
                    pressedCard = card;
                    ev.startTracking();
                }
                return true;
            }
            long now = SystemClock.uptimeMillis();
            if (menu >= 0) menuKey(ok, up, down);
            else if (focus == BAR) barKey(ok, down, left, right);
            else if (focus == ROWS) rowsKey(ok, up, down, left, now);
            else railKey(ok, up, down, right);
            focusChanged();
            return true;
        }

        private Catalog.Title pressedCard;

        @Override public boolean onKeyLongPress(int code,KeyEvent ev) {
            if (pressedCard != null && pressedCard == focused() && isSelect(code)) {
                Catalog.Title card = pressedCard;
                pressedCard = null;
                if (Favorites.eligible(card)) { itemActions(card); return true; }   // movies/series, anywhere (#65)
                if (kinds.get(kindSel).id.equals(RESULTS) || Iptv.LIVE.equals(card.type)) openDetails(card);
                else playFocused(card);
                return true;
            }
            return super.onKeyLongPress(code,ev);
        }

        /**
         * A movie or series' actions on long OK (.33, #65), wherever the card appears: Play
         * (the same route a long press took before — resume, guide event, or straight to the
         * player), the favorite toggle, and the item lock (#56) behind the pattern. Back
         * dismisses; removing a favorite while standing in Favorites rebuilds the section at
         * once so the row is honest immediately. #192 adds Not interested and Watched for
         * eligible cards (never in Guest mode), rebuilding the section so the title leaves
         * the suggestion shelves at once.
         */
        private void itemActions(Catalog.Title card) {
            List<Favorites.Action> actions = Favorites.menuActions(
                    Favorites.isFavorite(act, card), Access.itemLocked(act, card));
            // #192: the same long-press menu gains Not interested / Watched on suggestion
            // cards; in Guest mode neither owner's list may be written, so no rows show.
            boolean suggest = !GuestMode.enabled(act) && NotInterested.eligible(card);
            String[] names = new String[actions.size() + (suggest ? 2 : 0)];
            for (int i = 0; i < actions.size(); i++) names[i] = Favorites.menuLabel(actions.get(i));
            if (suggest) {
                names[actions.size()] = NotInterested.label(act, "Not interested");
                names[actions.size() + 1] = NotInterested.label(act, "Watched");
            }
            Access.dialog(act).setTitle(card.title).setItems(names, (dialog, i) -> {
                if (suggest && i == actions.size()) {
                    boolean ok = NotInterested.hide(act, card);
                    if (ok) {
                        try { Iptv.get(act).invalidateSmartCache(); } catch (Exception ignored) { }   // #192
                        if (act instanceof DiscoverActivity) {
                            DiscoverActivity host = (DiscoverActivity) act;
                            host.dismissedVersion = NotInterested.revision();
                            host.historyVersion = IptvProgress.historyVersion.get();
                        }
                    }
                    android.widget.Toast.makeText(act, NotInterested.label(act,
                            ok ? "Hidden from suggestions" : "Could not save that"),
                            android.widget.Toast.LENGTH_SHORT).show();
                    if (ok) rebuildSection();
                    return;
                }
                if (suggest && i == actions.size() + 1) {
                    boolean ok = card.iptvScope != null && card.id > 0
                            ? IptvProgress.markWatched(act, card) : NotInterested.dismissWatched(act, card);
                    if (ok) {
                        try { Iptv.get(act).invalidateSmartCache(); } catch (Exception ignored) { }   // #192
                        if (act instanceof DiscoverActivity) {
                            DiscoverActivity host = (DiscoverActivity) act;
                            host.dismissedVersion = NotInterested.revision();
                            host.historyVersion = IptvProgress.historyVersion.get();
                        }
                    }
                    android.widget.Toast.makeText(act, NotInterested.label(act,
                            ok ? "Marked watched" : "Could not save that"),
                            android.widget.Toast.LENGTH_SHORT).show();
                    if (ok) rebuildSection();
                    return;
                }
                Favorites.Action what = actions.get(i);
                if (what == Favorites.Action.PLAY) playFocused(card);
                else if (what == Favorites.Action.LOCK || what == Favorites.Action.UNLOCK)
                    Access.toggleItemLock(act, card, () -> {
                        android.widget.Toast.makeText(act,
                                Access.itemLocked(act, card) ? "Locked." : "Unlocked.",
                                android.widget.Toast.LENGTH_SHORT).show();
                        invalidate();
                    });
                else {
                    boolean now = Favorites.toggle(act, card);
                    android.widget.Toast.makeText(act,
                            now ? "Added to favorites." : "Removed from favorites.",
                            android.widget.Toast.LENGTH_SHORT).show();
                    if (FAVORITES.equals(kinds.get(kindSel).id)) rebuildSection();
                    else invalidate();
                }
            }).show();
        }

        /** The lock mark a shelf header carries while its category (or list) is locked (.30, #56). */
        private String shelfLockSuffix(Shelf sh) {
            IptvAccount account = IptvAccount.get(act);
            if (account == null || sh == null) return "";
            if ("Watchlist".equals(sh.name)) return Access.locked(act, Access.list(account.scope, LockRules.WATCHLIST)) ? " 🔒" : "";
            if (sh.group != null && sh.catKind != null
                    && Access.categoryLocked(act, account.scope, sh.catKind, sh.group, sh.name)) return " 🔒";
            return "";
        }

        /** The sections rebuilt in place after a pin change, his browsing place kept. */
        private void rebuildSection() {
            PositionMemory keep = capturePosition();
            buildKinds();
            restorePosition(keep);
            focusChanged();
        }

        @Override public boolean onKeyUp(int code,KeyEvent ev) {
            if (!isSelect(code)) return super.onKeyUp(code,ev);
            Catalog.Title card = pressedCard;
            pressedCard = null;
            if (!ev.isCanceled() && card != null && focus == ROWS && card == focused()) {
                if (kinds.get(kindSel).id.equals(RESULTS)) playFocused(card);
                else rowsKey(true,false,false,false,SystemClock.uptimeMillis());
                focusChanged();
            }
            return true;
        }

        private static boolean isSelect(int key) {
            return key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_NUMPAD_ENTER;
        }

        private void playFocused(Catalog.Title card) {
            if(card.event!=null && !card.event.current(System.currentTimeMillis())){GuideActivity.select(act,card,card.event);return;}
            // #88: a live channel chosen in search results opens the one three-pane
            // Live TV screen at that channel (preview on OK there, gated like every
            // Live TV door). Live cards elsewhere (Continue Watching) keep play
            // semantics and go straight to the one full-screen player below.
            if(Iptv.LIVE.equals(card.type) && RESULTS.equals(kinds.get(kindSel).id)){LiveTvActivity.openAt(act,card);return;}
            if(card.resumeItem!=null){Access.gate(act,()->IptvPlayback.launch(act,card.resumeItem,false),"resume");return;}
            if (card.iptvScope != null) ((DiscoverActivity)act).tuneFromBrowse(card);
            else rowsKey(true,false,false,false,SystemClock.uptimeMillis());
        }

        /**
         * Back (#193, {@link DiscoverActivity#backAction}): a drop-down closes,
         * a standing search clears back to the sections, and otherwise — from
         * the rail, the covers or the top bar alike — the press leaves for
         * Home instead of collapsing pane by pane inside the screen.
         */
        boolean back() {
            switch (backAction(menu >= 0, query != null)) {
                case CLOSE_MENU -> menu = -1;
                case CLEAR_SEARCH -> clearSearch();
                case GO_HOME -> { return false; }
            }
            invalidate();
            return true;
        }

        /** Out of a standing search (#193): the sections as they were, rail focused. */
        private void clearSearch() {
            query = null;
            personOnly = false;
            personId = 0;
            enterWhenLoaded = false;
            buildKinds();
            kindSel = 0;
            focus = RAIL;
            settled();
        }

        private void toBar() {
            focusBeforeBar = focus;
            focus = BAR;
        }

        private void railKey(boolean ok, boolean up, boolean down, boolean right) {
            enterWhenLoaded = false;
            if (up) {
                if (kindSel > 0) kindSel--;
                else toBar();
            } else if (down) {
                if (kindSel < kinds.size() - 1) kindSel++;
            } else if (right || ok) {
                Entry e = kinds.get(kindSel);
                // #92: Home is always reachable — checked before the account door, and
                // only OK performs it (highlighting, and Right, never act).
                if (HOME.equals(e.id)) { if (ok) openHome(); return; }
                if (IptvAccount.get(act) == null) { IptvSettings.show(act); return; }
                // #92: Refresh runs the one shared manual refresh on OK only, exactly like
                // Discover Options → Refresh data (refreshData): same toast, same
                // keep-previous-on-failure, focus stays on Refresh. No extra Access gate,
                // as on that entry; Discover itself is gated at launch.
                if (REFRESH.equals(e.id)) { if (ok) refreshData(); return; }
                if (Iptv.LIVE.equals(e.id)) { openLiveTv(); return; }
                if (e.error != null && !hasCovers(e)) {
                    e.error = null; e.built = false; e.searched = false; e.rows.clear(); build(e);
                }
                enterRows();
            }
        }

        /**
         * The sidebar's Live TV entry (#88): not a section here — it opens the one
         * three-pane Live TV screen, gated by the "live" key fail-closed like every
         * Live TV door. The launch is a plain startActivity with no task flags.
         * (#193 supersedes #88's return-here: top-level Back from Live TV now
         * lands on Home; this screen's place still survives underneath via
         * STATE_POSITION and the saved position, for the next entry.)
         */
        private void openLiveTv() {
            if (!Access.permitted(act, Iptv.LIVE)) { Access.gate(act, this::openLiveTv, Iptv.LIVE); return; }
            LiveTvActivity.open(act);
        }

        /**
         * The sidebar's Home action (#92): leaves Discover for the main Home screen
         * (hero + dock), landing as the Home button does — MainActivity is singleTask,
         * so this brings its one instance forward and its onNewIntent resets to Home.
         * No account or Access gate stands in front of it: Home is always reachable.
         */
        private void openHome() {
            android.content.Intent home = new android.content.Intent(act, MainActivity.class);
            home.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
            act.startActivity(home);
        }

        /** Into the covers: at once when they're there, else as soon as they come. */
        private void enterRows() {
            Entry target=kinds.get(kindSel);
            if (Iptv.LIVE.equals(target.id)) { openLiveTv(); return; }
            // #92: the actions are section-less; entering one performs it (OK path).
            if (REFRESH.equals(target.id)) { refreshData(); return; }
            if (HOME.equals(target.id)) { openHome(); return; }
            if (java.util.Arrays.asList(Iptv.KINDS).contains(target.id) && !Access.permitted(act,target.id)) {
                Access.gate(act,this::enterRows,target.id); return;
            }
            if (shownKind != kindSel) settled();
            Entry e = kinds.get(kindSel);
            if (!hasCovers(e)) {
                enterWhenLoaded = stillLoading(e);
                return;
            }
            focus = ROWS;
            if (e.rows.get(Math.min(e.row, e.rows.size() - 1)).items.isEmpty())
                for (int i = 0; i < e.rows.size(); i++) if (!e.rows.get(i).items.isEmpty()) {
                    rowTo(e, i, SystemClock.uptimeMillis());
                    break;
                }
        }

        private void rowsKey(boolean ok, boolean up, boolean down, boolean left, long now) {
            Entry e = kinds.get(kindSel);
            Shelf sh = focusedRow();
            if (sh == null) {
                focus = RAIL;
                return;
            }
            if (ok) {
                Catalog.Title t = focused();
                if (t == null) return;
                if(t.resumeItem!=null || t.event!=null || Iptv.LIVE.equals(t.type)){
                    playFocused(t);
                }else if (t.iptvScope != null) {
                    openDetails(t);
                } else if (t.availability != null) {
                    Access.gate(act,() -> {
                        String message = t.availability.description + (t.overview.isEmpty() ? "" : "\n\n" + t.overview);
                        android.app.AlertDialog.Builder info = Access.dialog(act).setTitle(t.title).setMessage(message)
                                .setPositiveButton("Close",null);
                        if (t.availability == Catalog.Availability.UNKNOWN) {
                            info.setNeutralButton("Check again",(dialog,button) -> {
                                ask(e,sh);
                                focusChanged();
                            });
                        }
                        IptvAccount a=IptvAccount.get(act);
                        if(a!=null && Access.permitted(act,"list"))info.setNegativeButton(
                                AvailabilityList.saved(act,a.scope,t)?"Remove alert":"Notify me",(dialog,button)->AvailabilityList.toggle(act,a.scope,t));
                        if(a!=null && Access.permitted(act,"list") && t.availability != Catalog.Availability.UNKNOWN)
                            info.setNeutralButton(Reminders.savedTitle(act,a.scope,t)?"Reminder set ✓":"Remind me",
                                    (dialog,button)->Reminders.toggle(act,a.scope,t));
                        info.show();
                    },"launcher","discover",t.type);
                }
            } else if (up) {
                if (e.row > 0) rowTo(e, e.row - 1, now);
                else toBar();
            } else if (down) {
                if (e.row < e.rows.size() - 1) rowTo(e, e.row + 1, now);
            } else if (left) {
                if (sh.sel == 0) focus = RAIL;   // back to the list
                else { selTo(sh, sh.sel - 1, now); syncPending(e, sh); }
            } else if (sh.sel + 1 < sh.items.size()) { selTo(sh, sh.sel + 1, now); syncPending(e, sh); }
        }

        /** Another row, the focus staying in the same place across the screen. */
        private void rowTo(Entry e, int r, long now) {
            Shelf from = focusedRow(), to = e.rows.get(r);
            int col = from == null ? 0 : from.sel - Math.round(from.toX);
            if (!to.items.isEmpty()) to.sel = Math.max(0, Math.min(to.items.size() - 1, Math.round(to.toX) + col));
            e.fromY = Frost.glide(e.fromY, e.toY, now, e.at);
            e.row = r;
            e.toY = r;
            e.at = now;
            if (pendingRestore != null) {   // the hand move is the newer word for the snapshot too
                PositionMemory.EntryPos ep = pendingRestore.entries.get(e.id);
                if (ep != null) { ep.row = r; ep.fromY = ep.toY = r; }
            }
            syncPending(e, to);
        }

        /** A cover chosen in its row, the row sliding so it shows. */
        private void selTo(Shelf sh, int to, long now) {
            sh.fromX = Frost.glide(sh.fromX, sh.toX, now, sh.at);
            sh.sel = to;
            float first = sh.toX;
            if (to < first) first = to;
            if (to > first + COLS - 1) first = to - COLS + 1;
            sh.toX = first;
            sh.at = now;
        }

        private void barKey(boolean ok, boolean down, boolean left, boolean right) {
            if (left) cap = TopSearch.moveSlot(cap, -1, CAPS);
            else if (right) cap = TopSearch.moveSlot(cap, 1, CAPS);
            else if (down) {
                // Down leaves the bar from either icon (#49, #50) — focus is never trapped up here.
                if (cap == CAP_SEARCH || cap == CAP_MIC) focus = TopSearch.searchDown(focusBeforeBar, ROWS, RAIL, hasCovers(kinds.get(kindSel)));
                else options();
            } else if (ok) {
                if (cap == CAP_SEARCH) askSearch();
                else if (cap == CAP_MIC) askVoice();   // #50: voice search directly, dialog on failure
                else options();
            }
        }


        private void menuKey(boolean ok, boolean up, boolean down) {
            int n = menuItems().length;
            if (up) {
                if (menuSel > 0) menuSel--;
                else menu = -1;   // up off the top: closed, back on its button
            } else if (down) menuSel = Math.min(n - 1, menuSel + 1);
            else if (ok) {
                boolean changed = menu == CAP_TYPE ? type != menuSel : lang != menuSel;
                if (menu == CAP_TYPE) type = menuSel;
                else lang = menuSel;
                menu = -1;
                if (changed) {   // everything loads again for the new choice, on the same kind, in the same place
                    PositionMemory keep = capturePosition();
                    buildKinds();
                    restorePosition(keep);
                    focus = BAR;
                }
            } else menu = -1;   // Left or Right: closed
        }

        private void askSearch() { Access.gate(act,this::searchBox,"search"); }

        /** The top-bar microphone (#50): the same gate as typed search, then voice straight away. */
        private void askVoice() { Access.gate(act,((DiscoverActivity)act)::speechFromMic,"search"); }

        /**
         * Search typed on the TV's regular keyboard — an EditText, so the standard Android TV IME comes
         * up (its own mic included) — with Voice search as a visible button of its own, the same voice
         * search the Options menu offers. The old custom letter grid and QR phone panel are gone from here.
         */
        private void searchBox() {
            DiscoverActivity host = (DiscoverActivity) act;
            int pad = Math.round(16 * act.getResources().getDisplayMetrics().density);
            LinearLayout box = new LinearLayout(act);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(pad, pad, pad, pad);
            EditText input = new EditText(act);
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_TEXT);
            input.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            input.setHint("Title, channel, actor or director");
            if (query != null) {
                input.setText(query);
                input.setSelection(query.length());
            }
            final android.app.AlertDialog[] dialog = new android.app.AlertDialog[1];
            box.addView(SearchRow.build(act, input, () -> {   // the voice pill beside the field (#35)
                if (dialog[0] != null) dialog[0].dismiss();
                host.speech();
            }));
            android.app.AlertDialog d = Access.dialog(act).setTitle("Search IPTV").setView(box)
                    .setPositiveButton("Search", (x, y) -> {
                        String words = input.getText().toString().trim();
                        if (!words.isEmpty()) search(words);
                        requestFocus();
                    })
                    .setNegativeButton("Cancel", null)
                    .setOnCancelListener(x -> requestFocus())   // Back out of search: same section, focus back on its bar (#49)
                    .create();
            dialog[0] = d;
            input.setOnEditorActionListener((v, action, ev) -> {
                if (action != EditorInfo.IME_ACTION_SEARCH) return false;
                String words = input.getText().toString().trim();
                d.dismiss();
                if (!words.isEmpty()) search(words);
                requestFocus();
                return true;
            });
            d.setOnShowListener(x -> {
                Access.styleDialog(act, d);   // #116
                input.requestFocus();
                InputMethodManager imm = (InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            });
            d.show();
            d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
    }
}
