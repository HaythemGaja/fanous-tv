package com.nareshjagriya.tvtown;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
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
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;

/**
 * Live TV (.17): a dedicated screen in the classic three-pane layout Haythem picked from
 * IPTV Smarters — categories down the left (All, Favourites, History, then his groups,
 * each with its channel count), the selected category's channels in the middle with the
 * current programme under each name, and a preview pane on the right, under the clock.
 * The data underneath is the same the rest of the app uses — his pins and order
 * (ChannelOrder), the live history (IptvProgress), the guide (GuideData) and the player
 * handoff (LiveSession → IptvPlayback).
 *
 * <p>#88: this is now the one Live TV screen. Since .47 the Home dock tile, Discover's
 * sidebar Live TV entry and a live channel chosen in Discover search all open this
 * screen (the last at its channel, {@link #openAt}); Discover's own Live TV section,
 * its shelves and its duplicated sticky-preview mechanism are gone. Play/resume
 * entries (the guide's tune button, Continue Watching, the hero Play) still go
 * straight to the one full-screen player ({@code IptvPlayback.open}), as the guide
 * always did — that is the player, not a second Live TV screen.
 *
 * <p>.18: the preview follows Discover's contract (#20) — it starts on OK, never on
 * focus; a second OK on the channel already previewing takes it full screen. Since
 * .24 (#34) browsing leaves the preview playing: switching category, searching and
 * reloading never stop it. The preview plays on libVLC (#22, VlcLive), with the
 * ExoPlayer path kept as the fallback when VLC cannot run. The category column itself
 * is arrangeable (#21): hold OK on a group to move it; the order is saved in
 * ChannelOrder's store, the same store the pins and channel order live in.
 */
@androidx.media3.common.util.UnstableApi
public class LiveTvActivity extends GuardActivity {

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Lang.wrap(base));   // the language chosen in Customize
    }

    @Override String[] accessKeys() { return new String[]{"launcher", "live"}; }

    static void open(Context c) {
        c.startActivity(new Intent(c, LiveTvActivity.class));
    }

    /** A channel to land on (#88: a live channel chosen in Discover search opens this screen at it). */
    static final String EXTRA_CHANNEL_ID = "live_channel_id";
    static final String EXTRA_CHANNEL_SCOPE = "live_channel_scope";

    static void openAt(Context c, Catalog.Title t) {
        Intent i = new Intent(c, LiveTvActivity.class);
        if (t != null) i.putExtra(EXTRA_CHANNEL_ID, t.id).putExtra(EXTRA_CHANNEL_SCOPE, t.iptvScope);
        c.startActivity(i);
    }

    private Page page;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        page = new Page(this);
        FrameLayout frame = new FrameLayout(this);
        frame.addView(page);
        setContentView(frame);
        page.setFocusable(true);
        page.requestFocus();
    }

    @Override void accessReady() {
        ResumeNav.saveScreen(this, ResumeNav.SCREEN_LIVE);   // #109: Live TV is the showing browse screen now
        if (page != null) page.start();
    }

    @Override
    public void onBackPressed() {
        if (page == null || !page.back()) goHome();
    }

    /**
     * Top-level Back (#193): land on Home however this screen was reached. The
     * launches from Home carry NEW_TASK (MainActivity.open), so a plain finish
     * here can surface the launcher instead of the Home screen that opened it;
     * bringing MainActivity forward explicitly (singleTask, CLEAR_TOP — the
     * pattern Discover's sidebar Home action uses) lands Home from any entry,
     * and finish() keeps this screen out of the way back. The helper extra
     * makes MainActivity bring itself forward without resetting its saved
     * place, so Home's focus is where he left it.
     */
    private void goHome() {
        Intent home = new Intent(this, MainActivity.class)
                .putExtra(MainActivity.EXTRA_FROM_HELPER, true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(home);
        finish();
    }

    private static final int VOICE_SEARCH = 814;

    /** Voice search (#49 pill, #50 top-bar microphone): the words filter the channels, as typed ones do. */
    @Override protected void onActivityResult(int code, int result, android.content.Intent data) {
        super.onActivityResult(code, result, data);
        if (code == VOICE_SEARCH && page != null) {
            java.util.List<String> words = result == RESULT_OK && data != null
                    ? data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS) : null;
            page.voiceSearchHeard(words != null && !words.isEmpty() ? words.get(0) : null);
        }
    }

    @Override
    protected void onStop() {
        if (page != null) page.savePlace();   // #109: category, channel and focus pane, as left
        if (page != null) page.quiet();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (page != null) page.shutdown();
        super.onDestroy();
    }

    /** A channel card's fallback initials: the first letters of its first two words ("?" when it has none). Pure. */
    static String monogram(String name) {
        if (name == null) return "?";
        // Words are letter/digit runs, read in place to two initials (#156): rewriting
        // and splitting the whole name built a piece per word on the card draw path
        // for a two-letter read. Every other char separated words, as the rewrite did.
        StringBuilder out = new StringBuilder();
        boolean inWord = false;
        for (int i = 0; i < name.length() && out.length() < 2; i++) {
            char c = name.charAt(i);
            boolean wordChar = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9');
            if (!wordChar) inWord = false;
            else if (!inWord) {
                out.append(Character.toUpperCase(c));
                inWord = true;
            }
        }
        return out.length() == 0 ? "?" : out.toString();
    }

    // ---- the page ---------------------------------------------------------------------------------

    private static final class Page extends View {
        // Geometry, in 1920×1080 design pixels (the app's canvas convention).
        private static final float CAT_X = 60, CAT_W = 485;
        // #49/#50: search is the top bar's icon (flush right, beside the clock) with the
        // microphone beside it, not a field at the top of the category column; the
        // categories take the field's old place.
        private static final float SEARCH_ICON_X = 1840 - TopSearch.ICON, SEARCH_ICON_Y = 28;
        private static final float MIC_ICON_X = TopSearch.micLeft(SEARCH_ICON_X);
        private static final float CAT_Y = 126, CAT_ROW = 62;
        private static final int CAT_ROWS = 13;
        private static final float CHAN_X = 585, CHAN_W = 590, CHAN_Y = 190, CHAN_ROW_H = 98;
        private static final int CHAN_ROWS = 8;
        private static final float PANE_X = 1210, PANE_Y = 126, PANE_W = 650, PANE_H = 366;

        private static final int CATS = 0, CHANS = 1, PREVIEW = 2, BAR = 3, BAR_MIC = 4;   // BAR/BAR_MIC: the top bar's search and microphone icons (#49, #50)

        private final Activity act;
        private final float k;
        private final Paint titlePaint, heading, rowName, chanName, meta, muted, countPaint, labelPaint, plain;
        private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final ExecutorService work = Work.pool(1);
        private final ExecutorService guideWork = Work.pool(1);
        private ChannelLoading previewLoading;
        private final ChannelArt channelArt = new ChannelArt();
        private final Runnable imageChanged = this::postInvalidate;

        private IptvAccount account;
        private String scope = "";
        private boolean loaded, loading, loadingChannels;
        private String issue;
        private int loadTicket, groupTicket;
        private volatile long guideTicket;

        private Map<String, String> groupsMap = new LinkedHashMap<>();
        private Map<String, Integer> countsMap = new HashMap<>();
        private List<LiveScreen.Category> categories = new ArrayList<>();
        private List<Catalog.Title> allList = new ArrayList<>(), favsList = new ArrayList<>(), histList = new ArrayList<>();
        // Bounded (#62): at most 4 groups / 2,000 titles retained. The old unbounded map
        // re-queried every visited group into fresh Title objects and kept them all for the
        // activity's life — on the owner's catalog that duplicates most of the 11,393-channel
        // list the ListCache already holds, on a 32-bit heap.
        private final ListCache groupCache = new ListCache(4, 2_000);

        private String groupStamp() {
            return scope + "/" + ChannelOrder.revision() + "/" + ChannelOrder.sortMode(act, scope);
        }
        private Map<String, Long> recentStats;
        private Map<String, Integer> countStats;

        private int col = CHANS;
        private int catRow = 1, catTop, catIndex;
        private List<Catalog.Title> channels = new ArrayList<>();
        private int chanSel, chanTop;
        private final Map<String, Integer> rememberedIndex = new HashMap<>();
        private String query = "";
        private int searchSeq;   // #194: bumped on every search stand/clear/category change, so a filter still running on the worker can never land results for a search that is already gone

        // The preview: one player, started by OK and only by OK (#20) — focus moving
        // over a channel changes the highlight and the pane's text lines, never the
        // stream. VLC plays it (#22); the ExoPlayer below is the fallback engine.
        private PlayerView previewView;
        private android.view.SurfaceView previewSurface;
        private TextView previewErrorView;
        private ExoPlayer previewPlayer;
        private VlcLive.Player vlcPreview;
        private Catalog.Title previewTitle;
        private boolean previewError;
        // Relay fail-open (#61): this preview's direct URL and whether it rode the
        // relay, so a relay failure replays the same channel direct in the same pane
        // instead of showing the dead "Couldn't play" pane.
        private String previewDirectUrl;
        private boolean previewViaRelay, previewFallbackTried;
        // #122: what the preview's failure actually was, and the cause the
        // relay named for this same URL before a direct replay.
        private PlaybackError previewFailure = PlaybackError.unknown();
        private PlaybackError previewRelayFailure;
        // #95: this preview start has been written to channel history (once, when the
        // picture first played); histTicket guards the async History-list reloads.
        private boolean previewRecorded;
        private int histTicket;
        private boolean histLoading;   // #112: one History rebuild in flight at a time (see refreshHistoryList)
        // #97: this window's keep-awake hold while a preview (pane or enlarged) plays.
        private final KeepAwake.Gate awake = new KeepAwake.Gate();
        // #98: a manual refresh is in flight — the heading says so, repeats refused.
        private final RefreshCore.Feedback refreshFeedback = RefreshCore.Feedback.SHARED;   // #133: one app-wide refresh flag
        /** The preview is enlarged over the whole screen (.24, #33): same views and stream, only their rectangle changed. */
        private boolean maximized;
        /** The enlarged preview's transport overlay (#54): the full player's own pills, over the preview. */
        private LiveControls maxOverlay;
        private boolean maxPaused;
        private Catalog.Title prevPreviewTitle;
        private android.graphics.drawable.Drawable previewRing;
        private final Runnable pulse = () -> {
            keepPreviewHonest();
            invalidate();
            annotateVisible();
            schedulePulse();
        };

        private void schedulePulse() {
            removeCallbacks(pulse);
            postDelayed(pulse, 60_000);
        }

        // Move mode (.16's, on this screen's lists): the channel being hand-arranged.
        private boolean moving;
        private List<Catalog.Title> moveBefore;
        private Catalog.Title pressedChannel;

        // Category Move (#21): the same gestures on the left column — a provider group
        // being hand-arranged. The specials never move; they stay pinned at the top.
        private boolean movingCat;
        private List<LiveScreen.Category> moveCatBefore;
        private LiveScreen.Category pressedCategory;

        Page(Activity act) {
            super(act);
            this.act = act;
            k = act.getResources().getDisplayMetrics().widthPixels / 1920f;
            NoirKit nk = new NoirKit(act, k);
            titlePaint = shade(nk.inter(46, 700, 0, Color.WHITE));
            heading = shade(nk.inter(30, 600, 0, Color.WHITE));
            rowName = shade(nk.inter(27, 500, 0, Color.WHITE));
            chanName = shade(nk.inter(27, 600, 0, Color.WHITE));
            meta = shade(nk.inter(22, 500, 0, Color.WHITE));
            muted = nk.inter(22, 500, 0, 0xB4FFFFFF);
            countPaint = nk.inter(24, 500, 0, 0xB4FFFFFF);
            labelPaint = nk.inter(20, 600, 0.08f, 0xA0FFFFFF);
            plain = new Paint(Paint.ANTI_ALIAS_FLAG);
        }

        private Paint shade(Paint p) {
            p.setShadowLayer(4 * k, 0, 1 * k, 0x8C000000);
            return p;
        }

        private SharedPreferences prefs() {
            return act.getSharedPreferences("live_tv_" + scope, 0);
        }

        // ---- loading --------------------------------------------------------------------------------

        /** The gate has passed (and on every return): load once per account, then just re-preview. */
        void start() {
            IptvAccount active = IptvAccount.get(act);
            if (active == null) {
                account = null;
                loaded = true;
                invalidate();
                return;
            }
            schedulePulse();
            if (account == active && loaded) {
                // #95: his History may have grown elsewhere (full screen, another visit)
                // since the list was loaded — re-read it rather than showing the snapshot.
                refreshHistoryList();
                annotateVisible();
                return;
            }
            stopPreview();   // a different account: nothing from the old one keeps playing (#34)
            account = active;
            scope = active.scope;
            loaded = false;
            loading = true;
            issue = null;
            query = "";   // #195: the old account's standing search dies with it; the load below restores this scope's saved words
            searchSeq++;   // #195: a filter still running for the old account must not land in this one's list
            groupCache.clear();
            rememberedIndex.clear();
            allList = new ArrayList<>();
            favsList = new ArrayList<>();
            histList = new ArrayList<>();
            invalidate();
            final int ticket = ++loadTicket;
            work.execute(() -> {
                try {
                    Iptv db = Iptv.get(act);
                    Map<String, String> groups = db.categories(Iptv.LIVE);
                    Map<String, Integer> counts = channelCounts(db);
                    List<Catalog.Title> favs = ChannelOrder.myChannels(db);
                    List<Catalog.Title> hist = IptvProgress.liveShelf(db, 100000);
                    List<Catalog.Title> all = db.liveChannels();
                    Map<String, Long> recent = new HashMap<>();
                    Map<String, Integer> watched = new HashMap<>();
                    ChannelOrder.watchStats(act, scope, recent, watched);
                    post(() -> {
                        if (ticket != loadTicket || account != IptvAccount.get(act)) return;
                        groupsMap = groups;
                        countsMap = counts;
                        favsList = favs;
                        histList = hist;
                        allList = all;
                        recentStats = recent;
                        countStats = watched;
                        orderedAllCache = null;
                        categories = LiveScreen.assemble(groups, counts, favs.size(), hist.size(),
                                ChannelOrder.categoryOrder(act, scope));
                        String last = prefs().getString("category", LiveScreen.ALL);
                        int idx = indexOfCategory(last);
                        int sel = idx < 0 ? 0 : idx;
                        int want = prefs().getInt("index", 0);
                        int wantCol = prefs().getInt("column", CHANS);   // #109: the focus pane he left in (read before selectCategory writes its own place)
                        String savedQuery = prefs().getString("query", "");   // #126: a standing search, with its filtered index, resumes as left
                        // #88: opened at a chosen channel (a live search result): land on it
                        // in All channels, its preview one OK away, whatever category he
                        // was last in. A channel from another account's scope is ignored.
                        int targetId = act.getIntent().getIntExtra(EXTRA_CHANNEL_ID, 0);
                        String targetScope = act.getIntent().getStringExtra(EXTRA_CHANNEL_SCOPE);
                        if (targetId > 0 && scope.equals(targetScope)) {
                            List<Catalog.Title> ordered = orderedAll();
                            for (int i = 0; i < ordered.size(); i++) {
                                if (ordered.get(i).id == targetId) {
                                    int allIdx = indexOfCategory(LiveScreen.ALL);
                                    if (allIdx >= 0) { sel = allIdx; want = i; }
                                    break;
                                }
                            }
                        }
                        selectCategory(sel, want);
                        // #109: back in the same pane — unless opened at a chosen channel above, whose landing stays in Channels as before.
                        if (!(targetId > 0 && scope.equals(targetScope)))
                            col = wantCol >= CATS && wantCol <= BAR_MIC ? wantCol : CHANS;
                        // #126: a search he left standing comes back with its filtered
                        // index (an explicit channel arrival above still wins, as before).
                        if (savedQuery != null && !savedQuery.isEmpty()
                                && !(targetId > 0 && scope.equals(targetScope))) {
                            query = savedQuery;
                            setChannels(LiveScreen.filter(allList, query), want);
                            savePlace();
                        }
                        loaded = true;
                        loading = false;
                        issue = null;   // #121: a successful load clears the stale failure line
                        invalidate();
                    });
                } catch (Exception ex) {
                    post(() -> {
                        if (ticket != loadTicket) return;
                        loading = false;
                        String why = Secrets.detail(ex);   // #121: name the failure, never blame the connection
                        issue = Secrets.isStorageFailure(ex)
                                ? "Could not load the channel list — the TV is low on space. Free space, then try again."
                                : why.isEmpty() ? "Could not load the channel list." : "Could not load the channel list — " + why + ".";
                        invalidate();
                    });
                }
            });
        }

        /** Per-group channel counts from the catalog index, with the same visibility the category list uses. */
        private Map<String, Integer> channelCounts(Iptv db) throws java.io.IOException {
            return db.channelCounts();   // generation-cached (#53): the same GROUP BY, once per data change
        }

        private int indexOfCategory(String id) {
            for (int i = 0; i < categories.size(); i++) if (categories.get(i).id.equals(id)) return i;
            return -1;
        }

        /**
         * The category under the highlight (#195): the index clamped into the
         * column as it stands, so a list that shrank under a stale index (a
         * refresh landing, a search clear during the first load) reads as the
         * nearest real category instead of throwing on the draw/UI path.
         */
        private LiveScreen.Category currentCategory() {
            if (categories.isEmpty()) return null;
            catIndex = Math.max(0, Math.min(catIndex, categories.size() - 1));
            return categories.get(catIndex);
        }

        private String currentCategoryId() {
            LiveScreen.Category cat = currentCategory();
            return cat == null ? LiveScreen.ALL : cat.id;
        }

        /**
         * #95: re-reads only the History list after a preview (or a return, or opening
         * History itself) recorded a watch, keeping his category and channel place. The
         * History category reads this list, so a just-watched channel appears without an
         * app restart; the ticket drops stale reloads from rapid zapping.
         */
        private void refreshHistoryList() {
            if (account == null || !loaded) return;
            final int ticket = ++histTicket;
            // #112: every preview stop used to queue a full History rebuild (parse the
            // watched store, one catalog lookup per record) on the single work thread,
            // behind which group loads waited; rapid zapping stacked them. One rebuild
            // in flight at a time now: later asks only move the ticket, and the landing
            // load re-runs once for the newest ask instead of applying a stale list.
            if (histLoading) return;
            histLoading = true;
            final IptvAccount owner = account;
            try {
                work.execute(() -> {
                    List<Catalog.Title> hist = null;
                    try { hist = IptvProgress.liveShelf(Iptv.get(act), 100000); }
                    catch (Exception ignored) { }
                    final List<Catalog.Title> got = hist;
                    post(() -> {
                        histLoading = false;
                        if (ticket != histTicket) { refreshHistoryList(); return; }
                        if (got == null || account != owner || account != IptvAccount.get(act)) return;
                        histList = got;
                        String currentId = currentCategoryId();
                        categories = LiveScreen.assemble(groupsMap, countsMap, favsList.size(), got.size(),
                                ChannelOrder.categoryOrder(act, scope));
                        int idx = indexOfCategory(currentId);
                        catIndex = idx < 0 ? 0 : idx;
                        catRow = catIndex + 1;
                        if (query.isEmpty() && LiveScreen.HISTORY.equals(currentId)) setChannels(histList, -1);
                        invalidate();
                    });
                });
            } catch (RuntimeException rejected) {
                histLoading = false;   // the pool is going away (screen closing): fail open, keep the list as shown
            }
        }

        /** A pin changed: Favourites, History and the counts are read again, his place kept. */
        private void refreshPersonal() {
            if (account == null) return;
            final int ticket = ++loadTicket;
            work.execute(() -> {
                try {
                    Iptv db = Iptv.get(act);
                    List<Catalog.Title> favs = ChannelOrder.myChannels(db);
                    List<Catalog.Title> hist = IptvProgress.liveShelf(db, 100000);
                    Map<String, Integer> counts = channelCounts(db);
                    post(() -> {
                        if (ticket != loadTicket || account != IptvAccount.get(act)) return;
                        String currentId = currentCategoryId();
                        favsList = favs;
                        histList = hist;
                        countsMap = counts;
                        categories = LiveScreen.assemble(groupsMap, counts, favs.size(), hist.size(),
                                ChannelOrder.categoryOrder(act, scope));
                        int idx = indexOfCategory(currentId);
                        catIndex = idx < 0 ? 0 : idx;
                        catRow = catIndex + 1;
                        if (query.isEmpty()) {
                            if (LiveScreen.FAVOURITES.equals(currentId)) setChannels(favsList, -1);
                            else if (LiveScreen.HISTORY.equals(currentId)) setChannels(histList, -1);
                        }
                        invalidate();
                    });
                } catch (Exception ignored) {
                }
            });
        }

        // ---- categories and channels ------------------------------------------------------------------

        private void selectCategory(int idx, int wantIndex) {
            if (categories.isEmpty()) return;
            // Browsing never touches the preview (.24, #34): it goes on playing across categories,
            // searches and reloads. Only Access or an account change can end it.
            keepPreviewHonest();
            idx = Math.max(0, Math.min(idx, categories.size() - 1));
            catIndex = idx;
            catRow = idx + 1;
            if (catRow - 1 < catTop) catTop = Math.max(0, catRow - 1);
            if (catRow - 1 >= catTop + CAT_ROWS) catTop = catRow - CAT_ROWS;
            query = "";
            searchSeq++;   // #194: browsing to a category drops any search filter still running for the old words
            savePlace();
            LiveScreen.Category cat = categories.get(idx);
            List<Catalog.Title> list;
            boolean pending = false;
            if (LiveScreen.ALL.equals(cat.id)) list = orderedAll();
            else if (LiveScreen.FAVOURITES.equals(cat.id)) list = favsList;
            else if (LiveScreen.HISTORY.equals(cat.id)) list = histList;
            else {
                list = groupCache.peek(cat.id, groupStamp());
                if (list == null) {
                    pending = true;
                    loadGroup(cat.id);
                }
            }
            loadingChannels = pending;
            setChannels(list == null ? new ArrayList<>() : list, wantIndex);
            invalidate();
            // #95: opening History re-reads it, so watches made since the load (previews
            // here, full screen elsewhere) are already listed, newest first.
            if (LiveScreen.HISTORY.equals(cat.id) && loaded) refreshHistoryList();
        }

        /**
         * The one reason browsing may end a preview (.24, #34): Access no longer permits the channel,
         * or the account is not the one it started under. Everything else leaves the stream alone.
         */
        private void keepPreviewHonest() {
            if (previewTitle == null) return;
            IptvAccount active = IptvAccount.get(act);
            // #128 (#118(b)): the full playback gate, not only the content key — a category
            // lock set here, a by-name hide, or Guest mode turning on mid-preview now stops
            // the pane at once (and at the next pulse) instead of up to a minute later.
            boolean permitted = Access.playbackAllowed(act, previewTitle.iptvScope, Iptv.LIVE,
                    previewTitle.id, previewTitle.iptvGroup, 0);
            if (!PreviewRule.keep(true, previewTitle.iptvScope, active == null ? null : active.scope, permitted))
                stopPreview();
        }

        private List<Catalog.Title> orderedAllCache;
        private int orderedAllMode = -1;

        /** All channels, in the section's chosen order (his hand order is per group, so it does not apply here). */
        private List<Catalog.Title> orderedAll() {
            int mode = ChannelOrder.sortMode(act, scope);
            if (orderedAllCache != null && orderedAllMode == mode) return orderedAllCache;
            orderedAllCache = LiveScreen.allChannels(allList, mode, recentStats, countStats);
            orderedAllMode = mode;
            return orderedAllCache;
        }

        private void loadGroup(String groupId) {
            final int ticket = ++groupTicket;
            final String stamp = groupStamp();
            work.execute(() -> {
                try {
                    Iptv db = Iptv.get(act);
                    List<Catalog.Title> ordered = groupCache.get(groupId, stamp, l -> l.size(), () -> {
                        List<Catalog.Title> all = db.page(Iptv.LIVE, groupId, null, "catalog", 0, 100000);
                        int mode = ChannelOrder.sortMode(act, scope);
                        List<String> hand = ChannelOrder.groupOrder(act, scope, groupId);
                        return LiveScreen.orderGroup(all, mode, hand, recentStats, countStats);
                    });
                    if (ordered == null) ordered = new ArrayList<>();
                    final List<Catalog.Title> loaded = ordered;
                    post(() -> {
                        if (ticket != groupTicket || account != IptvAccount.get(act)) return;
                        if (groupId.equals(currentCategoryId()) && query.isEmpty()) {
                            loadingChannels = false;
                            setChannels(loaded, -1);
                        }
                        invalidate();
                    });
                } catch (Exception ignored) {
                    post(() -> {
                        if (groupId.equals(currentCategoryId())) loadingChannels = false;
                        invalidate();
                    });
                }
            });
        }

        private void setChannels(List<Catalog.Title> list, int wantIndex) {
            channels = list == null ? new ArrayList<>() : list;
            int want = wantIndex >= 0 ? wantIndex : rememberedIndex.getOrDefault(currentCategoryId(), 0);
            chanSel = channels.isEmpty() ? 0 : Math.max(0, Math.min(want, channels.size() - 1));
            fixChanTop();
            annotateVisible();
        }

        private void fixChanTop() {
            if (chanSel < chanTop) chanTop = chanSel;
            if (chanSel >= chanTop + CHAN_ROWS) chanTop = chanSel - CHAN_ROWS + 1;
            if (chanTop < 0) chanTop = 0;
        }

        private Catalog.Title focusedChannel() {
            return channels.isEmpty() ? null : channels.get(Math.max(0, Math.min(chanSel, channels.size() - 1)));
        }

        private void savePlace() {
            if (account == null) return;
            // #109/#126: column and search words too, so the focus pane and a standing
            // search resume as left — the saved index then reads against the filtered
            // list it was taken from, not the bare category list.
            prefs().edit().putString("category", currentCategoryId()).putInt("index", chanSel).putInt("column", col)
                    .putString("query", query).apply();
        }

        private void afterChanMove() {
            fixChanTop();
            rememberedIndex.put(currentCategoryId(), chanSel);
            savePlace();
            annotateVisible();
            invalidate();
        }

        // ---- the guide ---------------------------------------------------------------------------------

        /** Now/next for the channels on screen, the way Discover's Live TV section fills them in. */
        private void annotateVisible() {
            if (account == null || channels.isEmpty()) return;
            if (!Access.permitted(act, "guide", "live")) return;
            final long ticket = ++guideTicket;
            int from = Math.max(0, Math.min(chanTop, channels.size() - 1));
            final List<Catalog.Title> visible = new ArrayList<>(
                    channels.subList(from, Math.min(channels.size(), from + CHAN_ROWS)));
            if (visible.isEmpty()) return;
            guideWork.execute(() -> {
                try {
                    Iptv db = Iptv.get(act);
                    if (ticket != guideTicket || db.account != IptvAccount.get(act)) return;
                    for (Catalog.Title t : visible) {
                        if (db.account.scope.equals(t.iptvScope)
                                && Access.permitted(act, Access.content(t.iptvScope, t.type, t.id, t.iptvGroup)))
                            db.guide.annotate(db, t, System.currentTimeMillis());
                    }
                    postInvalidate();
                    db.guide.refresh(db);
                    for (Catalog.Title t : visible) {
                        if (ticket != guideTicket || Thread.currentThread().isInterrupted()) return;
                        if (!db.account.scope.equals(t.iptvScope)
                                || !Access.permitted(act, Access.content(t.iptvScope, t.type, t.id, t.iptvGroup))) continue;
                        db.guide.loadChannel(db, t);
                        db.guide.annotate(db, t, System.currentTimeMillis());
                        postInvalidate();
                    }
                } catch (java.io.IOException ignored) {
                }
            });
        }

        // ---- the preview --------------------------------------------------------------------------------

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            layoutPreview();   // the screen is measured now: the enlarged rectangle needs it (#33)
        }

        private void ensurePreviewView() {
            if (previewView != null) return;
            if (!(getParent() instanceof ViewGroup)) return;
            // The VLC surface sits under the ExoPlayer view; only one is ever visible.
            previewSurface = new android.view.SurfaceView(act);
            previewSurface.setFocusable(false);
            FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                    Math.round(PANE_W * k), Math.round(PANE_H * k));
            slp.leftMargin = Math.round(PANE_X * k);
            slp.topMargin = Math.round(PANE_Y * k);
            ((ViewGroup) getParent()).addView(previewSurface, slp);
            previewSurface.setVisibility(View.GONE);
            previewView = new PlayerView(act);
            previewView.setUseController(false);
            previewView.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT);   // the whole picture, never cropped (#33)
            previewView.setFocusable(false);
            previewView.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            android.graphics.drawable.GradientDrawable ring = new android.graphics.drawable.GradientDrawable();
            ring.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
            ring.setColor(0x00000000);
            ring.setStroke(Math.max(2, Math.round(3 * k)), 0xFFFFFFFF);
            ring.setCornerRadius(24 * k);
            previewRing = ring;
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    Math.round(PANE_W * k), Math.round(PANE_H * k));
            lp.leftMargin = Math.round(PANE_X * k);
            lp.topMargin = Math.round(PANE_Y * k);
            ((ViewGroup) getParent()).addView(previewView, lp);
            previewView.setVisibility(View.GONE);   // on screen only while a channel is previewing
            previewLoading = new ChannelLoading(act,lp.width,lp.height);
            ((android.view.ViewGroup)getParent()).addView(previewLoading,new android.widget.FrameLayout.LayoutParams(lp));
            previewErrorView = new TextView(act);
            previewErrorView.setText("Couldn't play this channel");
            previewErrorView.setTextColor(0xFFFFFFFF);
            previewErrorView.setTextSize(18);
            previewErrorView.setGravity(android.view.Gravity.CENTER);
            // No filled pane (#63): the message floats over the picture, kept readable by its shadow.
            float errDensity = act.getResources().getDisplayMetrics().density;
            previewErrorView.setShadowLayer(5 * errDensity, 0, 2 * errDensity, 0xD9000000);
            previewErrorView.setFocusable(false);
            ((ViewGroup) getParent()).addView(previewErrorView, new FrameLayout.LayoutParams(lp));
            previewErrorView.setVisibility(View.GONE);
        }

        /** First OK on a channel: start it in the pane. VLC first (#22), ExoPlayer behind it. */
        private void startPreview(Catalog.Title t) {
            IptvAccount active = IptvAccount.get(act);
            if (active == null || !active.scope.equals(t.iptvScope)) return;
            // R1/#39/#56: the preview crosses the same playback gate as full play — hidden and
            // kids-unapproved channels never preview; locked ones (item, whole category, or a
            // containing list) offer their pattern prompt here (R12). Denial changes nothing:
            // a preview already playing keeps playing while browsing. The grant rechecks the
            // account and the decision inside gatePlayback before anything starts.
            Access.gatePlayback(act,t.iptvScope,Iptv.LIVE,t.id,t.iptvGroup,0,() -> {
                IptvAccount now = IptvAccount.get(act);
                if (now != null) startPreviewGranted(t, now);
            });
        }

        /** Records how this preview started so a relay failure can fall back direct (#61). */
        private String notePreviewStart(Object owner, String directUrl, String playable) {
            previewDirectUrl = directUrl;
            previewViaRelay = playable != null && !playable.equals(directUrl);
            previewFallbackTried = false;
            // #94: buffering turned off in settings stops the relay at once and this
            // hook reloads the same preview channel direct (see bufferOffPreviewToDirect).
            if (previewViaRelay) LiveRelayManager.watchBufferOff(owner, () -> post(this::bufferOffPreviewToDirect));
            return playable;
        }

        /**
         * Buffering was turned off in settings while this preview relayed (#94): the
         * relay is already stopped; replay the same channel from its direct provider
         * URL in this pane. No failover advance, no session blacklist, pause kept.
         */
        private void bufferOffPreviewToDirect() {
            if (!previewViaRelay || previewDirectUrl == null) return;
            previewViaRelay = false;
            previewFallbackTried = true;
            if (vlcPreview != null) {
                vlcPreview.play(previewDirectUrl);
                if (maxPaused) vlcPreview.pause();
            } else if (previewPlayer != null) {
                previewPlayer.setMediaItem(MediaItem.fromUri(previewDirectUrl));
                previewPlayer.prepare();
                previewPlayer.setPlayWhenReady(!maxPaused);
            }
            // #133: the pane must say it is reconnecting direct, not hold the frozen
            // frame in silence — the same loading restart the watchdog replay does.
            if (previewTitle != null && previewLoading != null) previewLoading.start(previewTitle);
            previewWatchSince = android.os.SystemClock.uptimeMillis();
            previewStall.reset();
        }

        /** Relayed VLC preview failed: replay the same channel direct in this pane, once (#61). */
        private boolean tryPreviewRelayFallbackVlc(VlcLive.Player p, Catalog.Title t) {
            if (!previewViaRelay || previewFallbackTried || previewDirectUrl == null || vlcPreview != p) return false;
            previewFallbackTried = true;
            previewViaRelay = false;
            LiveRelay relayNow = LiveRelayManager.current();   // #122: keep the relay's named cause
            previewRelayFailure = relayNow != null ? relayNow.upstreamFailure() : null;
            LiveRelayManager.noteFailure(p, t.iptvScope, Iptv.LIVE, t.id, previewDirectUrl);
            p.play(previewDirectUrl);
            // #133: after a first frame the loading pane is gone, so this replay must
            // bring it back (and restart the first-frame fuse) instead of freezing.
            if (previewLoading != null) previewLoading.start(t);
            previewWatchSince = android.os.SystemClock.uptimeMillis();
            previewStall.reset();
            return true;
        }

        /** Relayed ExoPlayer preview failed: replay the same channel direct in this pane, once (#61). */
        private boolean tryPreviewRelayFallbackExo(ExoPlayer player, Catalog.Title t) {
            if (!previewViaRelay || previewFallbackTried || previewDirectUrl == null || previewPlayer != player) return false;
            previewFallbackTried = true;
            previewViaRelay = false;
            LiveRelay relayNow = LiveRelayManager.current();   // #122: keep the relay's named cause
            previewRelayFailure = relayNow != null ? relayNow.upstreamFailure() : null;
            LiveRelayManager.noteFailure(player, t.iptvScope, Iptv.LIVE, t.id, previewDirectUrl);
            player.setMediaItem(MediaItem.fromUri(previewDirectUrl));
            player.prepare();
            player.play();
            // #133: after a first frame the loading pane is gone, so this replay must
            // bring it back (and restart the first-frame fuse) instead of freezing.
            if (previewLoading != null) previewLoading.start(t);
            previewWatchSince = android.os.SystemClock.uptimeMillis();
            previewStall.reset();
            return true;
        }

        /** #122: the honest preview pane — name the cause, never a bare "Couldn't play". */
        private void previewFail(PlaybackError cause) {
            previewFailure = PlaybackError.prefer(cause, previewRelayFailure);
            previewError = true;
            if (previewErrorView != null) previewErrorView.setText(previewFailure.sentence());
            if (previewErrorView != null) previewErrorView.setVisibility(View.VISIBLE);
            invalidate();
        }

        /**
         * #95: the preview actually played — write it to channel history, once per preview
         * start, under the active source's scope (the gate in startPreview already passed,
         * so locked/kids rules are unchanged; a locked channel in History still gates on
         * the next play). Zapping reaches here through startPreview, so every channel he
         * settles on counts; merely highlighting one never starts a preview, never records.
         */
        private void recordPreviewWatch(Catalog.Title t) {
            if (previewRecorded || t == null) return;
            IptvAccount active = IptvAccount.get(act);
            if (active == null || !active.scope.equals(t.iptvScope)) return;
            previewRecorded = true;
            previewFailure = PlaybackError.unknown();   // #122: framed — the failure story is over
            previewRelayFailure = null;
            IptvProgress.rememberLive(act, IptvProgress.liveProgress(t));
            refreshHistoryList();
        }

        private void startPreviewGranted(Catalog.Title t, IptvAccount active) {
            BrowsePlayer.close();   // one in-page player at a time
            if (previewTitle != null && previewTitle.id != t.id) prevPreviewTitle = previewTitle;
            stopPreviewPlayer();
            previewTitle = t;
            previewRecorded = false;
            maxPaused = false;
            previewError = false;
            previewFailure = PlaybackError.unknown();   // #122
            previewRelayFailure = null;
            previewDirectUrl = null;
            previewViaRelay = false;
            previewFallbackTried = false;
            ensurePreviewView();
            if (previewLoading != null) previewLoading.start(t);
            armPreviewWatchdog();   // #114: bounded first frame + stall for whichever engine starts
            if (startVlcPreview(t, active)) {
                focusChanged();
                invalidate();
                return;
            }
            if (previewView == null) return;
            final ExoPlayer player = LiveSession.create(act, true);
            LiveSession.claim(player, active, Iptv.LIVE, t.id);
            previewPlayer = player;
            registerPreviewSleep();
            player.addListener(new Player.Listener() {
                @Override public void onPlayerError(PlaybackException error) {
                    if (previewPlayer != player) return;
                    if (tryPreviewRelayFallbackExo(player, t)) return;   // same channel direct (#61)
                    stopPreviewPlayer(); // release the failed engine and its session registration
                    // #122: a failure against the relay's URL is the relay's to name.
                    previewFail(previewViaRelay ? PlaybackError.unknown()
                            : PlaybackError.fromExoCode(error.errorCode, error));
                }

                @Override public void onIsPlayingChanged(boolean playing) {
                    if (previewPlayer == player) KeepAwake.drive(act.getWindow(), awake, playing);   // #97
                }
                @Override public void onRenderedFirstFrame() {
                    if (previewPlayer == player) previewLoading.done();
                    if (previewPlayer == player && previewViaRelay) LiveRelayManager.noteProven(player);
                    if (previewPlayer == player) recordPreviewWatch(t);   // #95: watched in preview counts
                }
                @Override public void onPlaybackStateChanged(int state) {
                    if (previewPlayer != player) return;
                    // #114: an ended preview (relay EOF, provider closed the stream) is a
                    // failure like onPlayerError — same channel direct once (#61), else the
                    // honest error pane, never a frozen last frame.
                    if (state == Player.STATE_ENDED) {
                        if (tryPreviewRelayFallbackExo(player, t)) return;
                        stopPreviewPlayer();
                        previewFail(PlaybackError.ended());   // #122
                        return;
                    }
                    if (state == Player.STATE_READY && LiveSession.audioOnly(player)) previewLoading.done();
                    if (state == Player.STATE_READY && LiveSession.audioOnly(player)) recordPreviewWatch(t);   // #95
                    if (state == Player.STATE_READY && previewError) {
                        previewError = false;
                        if (previewErrorView != null) previewErrorView.setVisibility(View.GONE);
                        invalidate();
                    }
                }
            });
            SubtitleStyles.apply(previewView.getSubtitleView(), SubtitleStyles.effective(act, t));
            previewView.setPlayer(player);
            previewView.setVisibility(View.VISIBLE);
            if (previewErrorView != null) previewErrorView.setVisibility(View.GONE);
            player.setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, true);
            if (!active.playlist()) {
                String direct = active.client.stream(Iptv.LIVE, t.id, active.liveExtension);
                player.setMediaItem(MediaItem.fromUri(notePreviewStart(player, direct, LiveRelayManager.playable(act, player, t.iptvScope, Iptv.LIVE, t.id, direct))));
                player.prepare();
                player.play();
            } else {
                // R8: the lookup is the player's pending start. It survives parking
                // for full-screen handoff; a fast second OK no longer drops it.
                final long sleepGen = SleepHost.generation();
                final long pending = LiveSession.beginPending(player, stream -> {
                    if (previewPlayer != player || SleepHost.generation() != sleepGen || active != IptvAccount.get(act)) return;
                    if (stream == null || stream.isEmpty()) {
                        previewFail(PlaybackError.unknown());   // #122: no address resolved
                        if (previewPlayer == player) previewPlayer = null;
                        LiveSession.release(player);
                        if (previewView != null) {
                            previewView.setPlayer(null);
                            previewView.setVisibility(View.GONE);
                        }
                        if (previewErrorView != null) previewErrorView.setVisibility(View.VISIBLE);
                        if (previewLoading != null) previewLoading.done();
                        invalidate();
                        return;
                    }
                    player.setMediaItem(MediaItem.fromUri(notePreviewStart(player, stream, LiveRelayManager.playable(act, player, t.iptvScope, Iptv.LIVE, t.id, stream))));
                    player.prepare();
                    player.play();
                });
                new Thread(() -> {
                    String url = "";
                    try { url = Iptv.get(act).streamUrl(t.id); } catch (java.io.IOException ignored) { }
                    final String stream = url;
                    post(() -> LiveSession.resolvePending(player, pending, stream));
                }, "livetv-preview-stream").start();
            }
            focusChanged();
            invalidate();
        }

        /**
         * The preview on libVLC (#22). False when the engine cannot run on this box —
         * the caller then takes the ExoPlayer path, so a channel never meets a dead pane.
         */
        private boolean startVlcPreview(Catalog.Title t, IptvAccount active) {
            VlcLive.Player p = VlcLive.create(act, SubtitleStyles.effective(act, t));
            if (p == null) return false;
            if (previewSurface == null) { p.release(); return false; }
            LiveSession.claim(p, active, Iptv.LIVE, t.id);
            vlcPreview = p;
            registerPreviewSleep();
            previewSurface.setVisibility(View.VISIBLE);
            p.attach(previewSurface);
            p.setListener(new VlcLive.Listener() {
                @Override public void onPaused() {
                    if (vlcPreview == p) KeepAwake.drive(act.getWindow(), awake, false);   // #97
                }

                @Override public void onPlaying() {
                    if (vlcPreview != p) return;
                    if (p.hasOutput()) KeepAwake.drive(act.getWindow(), awake, true);   // #97
                    if (p.hasOutput()) previewLoading.done();
                    if (p.hasOutput() && previewViaRelay) LiveRelayManager.noteProven(p);
                    if (p.hasOutput()) recordPreviewWatch(t);   // #95: watched in preview counts
                    layoutPreview();   // the picture's size is known now: fit it to the pane (#33)
                    if (previewError) {
                        previewError = false;
                        if (previewErrorView != null) previewErrorView.setVisibility(View.GONE);
                        invalidate();
                    }
                }

                @Override public void onError() {
                    if (vlcPreview != p) return;
                    if (tryPreviewRelayFallbackVlc(p, t)) return;   // same channel direct (#61)
                    stopPreviewPlayer(); // release the failed engine and its session registration
                    previewFail(PlaybackError.vlcError());   // #122
                }

                @Override public void onEnded() {
                    if (vlcPreview != p) return;
                    if (tryPreviewRelayFallbackVlc(p, t)) return;   // same channel direct (#61)
                    stopPreviewPlayer();
                    previewFail(PlaybackError.ended());   // #122
                }

                @Override public void onTracksChanged() {
                    if (vlcPreview == p) layoutPreview();
                }

                @Override public void onVideoSizeChanged(int w, int h) {
                    if (vlcPreview == p) layoutPreview();   // the picture's real size: fit it now (#46)
                }
            });
            layoutPreview();   // the engine starts at the pane's size, not a stale fitted one (#46)
            if (!active.playlist()) {
                String direct = active.client.stream(Iptv.LIVE, t.id, active.liveExtension);
                p.play(notePreviewStart(p, direct, LiveRelayManager.playable(act, p, t.iptvScope, Iptv.LIVE, t.id, direct)));
            } else {
                final long sleepGen = SleepHost.generation();
                final long pending = LiveSession.beginPending(p, stream -> {
                    if (vlcPreview != p || SleepHost.generation() != sleepGen || active != IptvAccount.get(act)) return;
                    if (stream == null || stream.isEmpty()) {
                        vlcPreview = null;
                        p.release();
                        previewSurface.setVisibility(View.GONE);
                        previewFail(PlaybackError.unknown());   // #122: no address resolved
                        if (previewErrorView != null) previewErrorView.setVisibility(View.VISIBLE);
                        if (previewLoading != null) previewLoading.done();
                        invalidate();
                        return;
                    }
                    p.play(notePreviewStart(p, stream, LiveRelayManager.playable(act, p, t.iptvScope, Iptv.LIVE, t.id, stream)));
                });
                new Thread(() -> {
                    String url = "";
                    try { url = Iptv.get(act).streamUrl(t.id); } catch (java.io.IOException ignored) { }
                    final String stream = url;
                    post(() -> LiveSession.resolvePending(p, pending, stream));
                }, "livetv-preview-stream").start();
            }
            return true;
        }

        /** Sleep policy (R3): a playing preview pauses when the timer expires. */
        private void registerPreviewSleep() {
            SleepHost.register(SleepPolicy.Surface.PREVIEW, () -> {
                if (previewPlayer != null) previewPlayer.pause();
                if (vlcPreview != null) vlcPreview.pause();
                // #114: the overlay's Pause pill reads maxPaused — a sleep pause it does
                // not know about left the pill saying "Pause" over a paused preview, and
                // the first post-wake press paused again instead of resuming.
                if (previewPlayer != null || vlcPreview != null) maxPaused = true;
            });
        }

        // ---- preview first-frame + stall watch (#114) ----------------------------------------
        // The pane used to spin forever on a stream that never framed (and freeze forever
        // on one that stalled after framing): only hard error events reached the error
        // pane. This poll bounds both — 30 s to the first frame (the full player's fuse),
        // then the same position-stall rule — with the one relay-to-direct replay first,
        // exactly like the full player, and the honest error pane after it.
        private final StallWatch previewStall = new StallWatch();
        private long previewWatchSince, previewWatchGen;
        private final Runnable previewWatchdog = new Runnable() {
            @Override public void run() {
                Catalog.Title t = previewTitle;
                if (t == null || previewError) return;
                long now = android.os.SystemClock.uptimeMillis();
                if (SleepHost.generation() != previewWatchGen) {   // slept and woke: fresh fuses, no recovery in between
                    previewWatchGen = SleepHost.generation();
                    previewWatchSince = now;
                    previewStall.reset();
                    postDelayed(this, StallWatch.POLL_MS);
                    return;
                }
                boolean loadingUp = previewLoading != null && previewLoading.getVisibility() == android.view.View.VISIBLE;
                boolean failed;
                PlaybackError watchCause;   // #122: a dead pane says which fuse fired
                if (loadingUp) {
                    failed = now - previewWatchSince >= Failover.FIRST_FRAME_TIMEOUT_MS;
                    watchCause = PlaybackError.timeout();
                } else {
                    long pos = vlcPreview != null ? vlcPreview.timeMs()
                            : previewPlayer != null ? previewPlayer.getCurrentPosition() : -1;
                    boolean intent = vlcPreview != null ? !maxPaused
                            : previewPlayer != null && previewPlayer.getPlayWhenReady();
                    failed = previewStall.poll(now, pos, intent);
                    watchCause = PlaybackError.stalled();
                }
                if (!failed) { postDelayed(this, StallWatch.POLL_MS); return; }
                boolean replayed = vlcPreview != null ? tryPreviewRelayFallbackVlc(vlcPreview, t)
                        : previewPlayer != null && tryPreviewRelayFallbackExo(previewPlayer, t);
                if (replayed) {
                    previewWatchSince = now;
                    previewStall.reset();
                    if (previewLoading != null) previewLoading.start(t);
                    postDelayed(this, StallWatch.POLL_MS);
                    return;
                }
                stopPreviewPlayer();
                previewFail(watchCause);   // #122
            }
        };

        private void armPreviewWatchdog() {
            removeCallbacks(previewWatchdog);
            previewStall.reset();
            previewWatchSince = android.os.SystemClock.uptimeMillis();
            previewWatchGen = SleepHost.generation();
            postDelayed(previewWatchdog, StallWatch.POLL_MS);
        }

        private void stopPreviewPlayer() {
            removeCallbacks(previewWatchdog);   // #114
            maxPaused = false;
            KeepAwake.drive(act.getWindow(), awake, false);   // #97
            previewRecorded = false;   // #95: the next preview start records afresh
            SleepHost.unregister(SleepPolicy.Surface.PREVIEW);
            if (previewLoading != null) previewLoading.done();
            if (vlcPreview != null) {
                vlcPreview.release();
                vlcPreview = null;
            }
            if (previewSurface != null) {
                previewSurface.setForeground(null);
                previewSurface.setVisibility(View.GONE);
            }
            if (previewPlayer != null) {
                LiveSession.release(previewPlayer);
                previewPlayer = null;
            }
            if (previewView != null) {
                previewView.setPlayer(null);
                previewView.setForeground(null);
                previewView.setVisibility(View.GONE);
            }
            if (previewErrorView != null) previewErrorView.setVisibility(View.GONE);
            if (maximized) {   // nothing left to enlarge: the lists come back
                maximized = false;
                layoutPreview();
                invalidate();
            }
        }

        /** The preview stops and lets go: another screen in front, or this one going away. */
        void stopPreview() {
            hideMaxOverlay();
            stopPreviewPlayer();
            previewTitle = null;
            prevPreviewTitle = null;
            previewError = false;
        }

        private static void place(View v, int[] r) {
            if (v == null || !(v.getLayoutParams() instanceof FrameLayout.LayoutParams)) return;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
            if (lp.leftMargin == r[0] && lp.topMargin == r[1] && lp.width == r[2] && lp.height == r[3]) return;
            lp.leftMargin = r[0];
            lp.topMargin = r[1];
            lp.width = r[2];
            lp.height = r[3];
            v.setLayoutParams(lp);
        }

        /** The player's remembered Aspect choice (#26), the same pref the full-screen player reads. */
        private int aspectMode() {
            return Aspect.clamp(act.getSharedPreferences("player", 0).getInt("aspect", Aspect.FIT));
        }

        /**
         * Puts every preview view where it belongs (#33, #46): the pane, or the whole screen when
         * maximized. The pane always fits the whole picture (letterboxed, never cropped); the
         * maximized preview follows the chosen Aspect mode across the full display, Fit included.
         * The VLC surface takes the picture's box and the engine is told that box's size every
         * time it changes — libVLC does not follow SurfaceView resizes by itself, which is what
         * cropped the pane and left the maximized picture small (#46). Only rectangles change;
         * the stream keeps playing.
         */
        private void layoutPreview() {
            if (previewView == null) return;
            int[] pane = PreviewLayout.pane(k, PANE_X, PANE_Y, PANE_W, PANE_H);
            int[] box = PreviewLayout.container(maximized, pane, getWidth(), getHeight());
            int[] size = vlcPreview == null ? null : vlcPreview.videoSize();
            int vw = size == null ? 0 : size[0], vh = size == null ? 0 : size[1];
            int mode = maximized ? aspectMode() : Aspect.FIT;
            int[] picture = PreviewLayout.aspectBoxed(box, mode, vw, vh);
            place(previewSurface, picture);
            if (vlcPreview != null) {
                vlcPreview.setWindowSize(picture[2], picture[3]);
                vlcPreview.setAspectRatio(Aspect.vlcRatio(mode, box[2], box[3]));
                vlcPreview.setScale(mode == Aspect.FILL && size != null
                        ? Aspect.fillScale(vw, vh, box[2], box[3]) : 0f);
            }
            place(previewView, box);
            previewView.setResizeMode(mode == Aspect.FILL
                    ? androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    : mode == Aspect.FIT
                    ? androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                    : androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL);
            place(previewLoading, box);
            place(previewErrorView, box);
        }

        // ---- the enlarged preview's transport overlay (#54) ------------------------------------------
        // OK on the enlarged picture raises this (the full player's own LiveControls);
        // its pills drive the preview itself — pause into the relay buffer, zap, Last,
        // Channels List (shrink to the pane), Aspect, and Options (sleep, or his explicit
        // choice of the full-screen player). Nothing here restarts the stream.

        private boolean maxOverlayVisible() {
            return maxOverlay != null && maxOverlay.getVisibility() == View.VISIBLE;
        }

        private void ensureMaxOverlay() {
            if (maxOverlay != null || !(getParent() instanceof ViewGroup)) return;
            maxOverlay = new LiveControls(act, new LiveControls.Actions() {
                public void previous() { zapMaxPreview(-1); }
                public void next() { zapMaxPreview(1); }
                public void toggle() { setMaxPaused(!maxPaused); }
                public void channels() { maxChannelsList(); }
                public void audio() { }   // never offered here: the pill stays hidden (no picker on this surface)
                public void aspect() { maxAspect(); }
                public void options() { maxOptions(); }
                public void last() { maxLast(); }
                public boolean hasLast() { return prevPreviewTitle != null && previewTitle != null && prevPreviewTitle.id != previewTitle.id; }
                public boolean paused() { return maxPaused; }
                public String timeshiftStatus() { return maxTimeshiftStatus(); }
                public LiveScrub.Snapshot scrub() { return maxScrubSnapshot(); }
                public void scrubBy(long deltaMs) { maxScrubBy(deltaMs); }
                public void scrubToFraction(float fraction) { maxScrubToFraction(fraction); }
            });
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM);
            ((ViewGroup) getParent()).addView(maxOverlay, lp);
        }

        private void showMaxOverlay() {
            if (previewTitle == null) return;
            if (previewError || (vlcPreview == null && previewPlayer == null)) {
                previewFullScreen();   // nothing healthy playing: the full player's own recovery (#54 keeps this path)
                return;
            }
            ensureMaxOverlay();
            if (maxOverlay == null) return;
            maxOverlay.channel(maxProgress(previewTitle), previewTitle.iptvGroup);
            maxOverlay.nowNext(previewTitle.onAir == null ? null : previewTitle.onAir.title,
                    previewTitle.upNext == null ? null : previewTitle.upNext.label());
            maxOverlay.show();
        }

        private void hideMaxOverlay() {
            if (maxOverlay != null) maxOverlay.hide();
            if (getVisibility() == View.VISIBLE) requestFocus();
        }

        private IptvProgress maxProgress(Catalog.Title t) {
            IptvProgress p = new IptvProgress(t.iptvScope, t.type, t.id, 0, t.title, t.extension, t.poster());
            p.category = t.iptvGroup;
            String wide = t.backdropLarge();
            p.backdrop = wide == null ? "" : wide;
            return p;
        }

        /** The running timeshift relay for whichever preview engine is showing, or null. */
        private LiveRelay maxRelay() {
            LiveRelay r = LiveRelayManager.current();
            if (r == null || r.failed()) return null;
            Object owner = vlcPreview != null ? vlcPreview : previewPlayer;
            return owner != null && LiveRelayManager.activeFor(owner) ? r : null;
        }

        private boolean canMaxTimeshift() {
            if (maxRelay() != null) return true;
            return vlcPreview == null && previewPlayer != null
                    && previewPlayer.isCurrentMediaItemSeekable() && previewPlayer.getDuration() > 0;
        }

        private String maxTimeshiftStatus() {
            LiveRelay r = maxRelay();
            if (r != null) {
                long behind = r.behindLiveMs();
                String where = behind < 5000 ? "Live" : "Behind live by " + SleepTimer.clockText(behind);
                return maxPaused ? "Paused · " + where + " · buffering on this TV" : where + " · buffering on this TV";
            }
            LiveRelay failed = LiveRelayManager.current();
            if (failed != null && failed.failed() && failed.failureText() != null && !failed.failureText().isEmpty())
                return failed.failureText();
            if (previewTitle != null && previewDirectUrl != null) {
                String unavailable = LiveRelayManager.unavailableReason(previewTitle.iptvScope, Iptv.LIVE, previewTitle.id, previewDirectUrl);
                if (unavailable != null) return unavailable;   // playing direct after a relay failure (#61)
            }
            if (canMaxTimeshift()) {
                long behind = Math.max(0, previewPlayer.getDuration() - previewPlayer.getCurrentPosition());
                return maxPaused ? "Paused · behind live by " + SleepTimer.clockText(behind)
                        : "Behind live by " + SleepTimer.clockText(behind);
            }
            return "Pause live TV buffering is not available for this stream.";
        }

        private void setMaxPaused(boolean pause) {
            if (pause) {
                if (!canMaxTimeshift()) { if (maxOverlay != null) maxOverlay.show(); return; }
                if (vlcPreview != null) vlcPreview.pause();
                else if (previewPlayer != null) previewPlayer.pause();
                maxPaused = true;
            } else {
                if (vlcPreview != null) vlcPreview.resume();
                else if (previewPlayer != null) previewPlayer.play();
                maxPaused = false;
            }
            if (maxOverlay != null) maxOverlay.show();   // refresh the Pause/Play pill
        }

        // No Jump to live button or jump helper here either (#91): scrubbing the
        // enlarged preview's playing line to its right end returns to live.

        // ---- the enlarged preview's playing line (#89): the same surface as the full player ----
        // Same window, same clamps, same one upstream connection: a scrub reloads the preview
        // engine from a relay offset (or seeks its HLS timeline) and keeps the pause state.
        // Paused past the oldest edge reads expired here too, and resume continues from there.

        private LiveScrub.Snapshot maxScrubSnapshot() {
            LiveRelay r = maxRelay();
            if (r != null) return r.scrubSnapshot();
            if (vlcPreview == null && previewPlayer != null
                    && previewPlayer.isCurrentMediaItemSeekable() && previewPlayer.getDuration() > 0)
                return new LiveScrub.Snapshot(0, previewPlayer.getDuration(), previewPlayer.getCurrentPosition(), false);
            return null;
        }

        private boolean canMaxScrub() {
            LiveScrub.Snapshot s = maxScrubSnapshot();
            return s != null && s.spanMs() > 0;
        }

        private void reloadMaxFromRelayAt(LiveRelay r, long offset, boolean paused) {
            String url = r.urlFrom(offset);
            if (vlcPreview != null) {
                maxPaused = paused;
                vlcPreview.play(url);
                if (paused) vlcPreview.pause();
            } else if (previewPlayer != null) {
                previewPlayer.setMediaItem(MediaItem.fromUri(url));
                previewPlayer.prepare();
                previewPlayer.setPlayWhenReady(!paused);
                maxPaused = paused;
            }
        }

        private void maxScrubBy(long deltaMs) {
            LiveRelay r = maxRelay();
            if (r != null) {
                LiveScrub.Snapshot s = r.scrubSnapshot();
                if (s == null) return;
                reloadMaxFromRelayAt(r, r.offsetAtWall(s.scrubTargetMs(deltaMs)), maxPaused);
                return;
            }
            if (canMaxTimeshift() && previewPlayer != null && previewPlayer.getDuration() > 0)
                previewPlayer.seekTo(LiveScrub.clamp(
                        previewPlayer.getCurrentPosition() + deltaMs, 0, previewPlayer.getDuration()));
        }

        private void maxScrubToFraction(float fraction) {
            LiveRelay r = maxRelay();
            if (r != null) {
                LiveScrub.Snapshot s = r.scrubSnapshot();
                if (s == null) return;
                reloadMaxFromRelayAt(r, r.offsetAtWall(s.targetAtFraction(fraction)), maxPaused);
                return;
            }
            if (canMaxTimeshift() && previewPlayer != null && previewPlayer.getDuration() > 0)
                previewPlayer.seekTo(LiveScrub.clamp(
                        Math.round(fraction * (double) previewPlayer.getDuration()), 0, previewPlayer.getDuration()));
        }

        /** Prev/Next inside the enlarged picture: the neighbouring channel in his current list. */
        private void zapMaxPreview(int step) {
            if (channels.isEmpty() || previewTitle == null) return;
            int at = -1;
            for (int i = 0; i < channels.size(); i++)
                if (channels.get(i).id == previewTitle.id
                        && java.util.Objects.equals(channels.get(i).iptvScope, previewTitle.iptvScope)) { at = i; break; }
            if (at < 0) at = chanSel;
            int to = Math.max(0, Math.min(channels.size() - 1, at + step));
            if (to == at) return;
            Catalog.Title target = channels.get(to);
            startPreview(target);   // gates run inside; the enlarged picture stays enlarged below
            if (previewTitle == target) {
                maximized = true;
                layoutPreview();
                if (maxOverlay != null) {
                    maxOverlay.channel(maxProgress(target), target.iptvGroup);
                    maxOverlay.nowNext(target.onAir == null ? null : target.onAir.title,
                            target.upNext == null ? null : target.upNext.label());
                    maxOverlay.show();
                }
            }
        }

        private void maxLast() {
            Catalog.Title back = prevPreviewTitle;
            if (back == null || previewTitle == null || back.id == previewTitle.id) return;
            startPreview(back);
            if (previewTitle == back) {
                maximized = true;
                layoutPreview();
                if (maxOverlay != null) {
                    maxOverlay.channel(maxProgress(back), back.iptvGroup);
                    maxOverlay.nowNext(back.onAir == null ? null : back.onAir.title,
                            back.upNext == null ? null : back.upNext.label());
                    maxOverlay.show();
                }
            }
        }

        /** Channels List: shrink to the pane and land on the playing channel in the list. */
        private void maxChannelsList() {
            hideMaxOverlay();
            restorePreview();
            col = CHANS;
            if (previewTitle != null) {
                for (int i = 0; i < channels.size(); i++)
                    if (channels.get(i).id == previewTitle.id
                            && java.util.Objects.equals(channels.get(i).iptvScope, previewTitle.iptvScope)) {
                        chanSel = i;
                        break;
                    }
            }
            fixChanTop();
            focusChanged();
            invalidate();
        }

        private void maxAspect() {
            if (maxOverlay == null) return;
            maxOverlay.choose("Aspect Ratio", Aspect.NAMES, aspectMode(), i -> {
                act.getSharedPreferences("player", 0).edit().putInt("aspect", Aspect.clamp(i)).apply();
                layoutPreview();
                if (maxOverlay != null) maxOverlay.show();
            });
        }

        private void maxOptions() {
            Access.dialog(act).setTitle(L10n.t("Playback options"))
                    .setItems(new String[]{L10n.t("Full-screen player"), L10n.t("Sleep timer")}, (d, i) -> {
                        if (i == 0) previewFullScreen();
                        else maxSleep();
                    }).show();
        }

        private void maxSleep() {
            if (maxOverlay == null) return;
            String[] rows = L10n.labels(SleepTimer.pickerLabels(false));
            maxOverlay.choose(L10n.t("Sleep timer"), rows, SleepTimer.get().pickerIndex(), i -> {
                SleepHost.pick(act, i, false);
                if (maxOverlay != null) maxOverlay.show();
            });
        }

        /** Second OK on the channel already previewing: enlarge it over the screen, in place (#33). */
        private void maximizePreview() {
            if (previewTitle == null) return;
            if (previewError || (vlcPreview == null && previewPlayer == null)) {
                previewFullScreen();   // nothing healthy to enlarge: the full player runs its own recovery
                return;
            }
            hideMaxOverlay();
            maximized = true;
            layoutPreview();
            focusChanged();
            invalidate();
        }

        /** Back from the enlarged preview: the same stream, shrunk to the pane, with the lists drawn again. */
        private void restorePreview() {
            hideMaxOverlay();
            maximized = false;
            layoutPreview();
            focusChanged();
            invalidate();
        }

        /**
         * Opens the channel in the full-screen player. A healthy preview hands its running player
         * over (the VLC player through VlcLive's park, the ExoPlayer fallback through LiveSession's);
         * a failed one is not handed over. Since .24 (#33) the second OK enlarges the preview in
         * place instead; since #54 the enlarged picture's OK shows its own transport overlay,
         * so this runs only from that overlay's Options ("Full-screen player", his explicit
         * choice) and when a failed preview is asked to enlarge.
         */
        private void previewFullScreen() {
            hideMaxOverlay();
            if (previewLoading != null) previewLoading.done();
            Catalog.Title t = previewTitle;
            if (t == null) return;
            IptvAccount active = IptvAccount.get(act);
            if (vlcPreview != null) {
                if (!previewError) {
                    VlcLive.Player running = vlcPreview;
                    vlcPreview = null;
                    running.detach();
                    if (previewSurface != null) {
                        previewSurface.setForeground(null);
                        previewSurface.setVisibility(View.GONE);
                    }
                    if (active != null) VlcLive.park(running, active, t.id);
                    else running.release();
                } else {
                    stopPreviewPlayer();
                }
            } else if (previewPlayer != null) {
                if (!previewError) {
                    ExoPlayer running = previewPlayer;
                    previewPlayer = null;
                    if (previewView != null) {
                        previewView.setPlayer(null);
                        previewView.setForeground(null);
                        previewView.setVisibility(View.GONE);
                    }
                    if (active != null) LiveSession.park(running, active, t.id);
                    else LiveSession.release(running);
                } else {
                    stopPreviewPlayer();
                }
            }
            previewTitle = null;
            previewError = false;
            if (previewErrorView != null) previewErrorView.setVisibility(View.GONE);
            maximized = false;
            layoutPreview();   // the views are empty now; leave them in the pane for the next preview
            IptvPlayback.open(act, t);
        }

        private void focusChanged() {
            if (previewView != null)
                previewView.setForeground(col == PREVIEW && !maximized && previewPlayer != null ? previewRing : null);
            if (previewSurface != null)
                previewSurface.setForeground(col == PREVIEW && !maximized && vlcPreview != null ? previewRing : null);
        }

        /** The screen goes quiet: another activity is in front. */
        void quiet() {
            removeCallbacks(pulse);
            guideTicket++;
            stopPreview();
        }

        void shutdown() {
            quiet();
            work.shutdownNow();
            guideWork.shutdownNow();
        }

        // ---- channel actions and Move -------------------------------------------------------------------

        private boolean canMoveCurrent() {
            if (!query.isEmpty() || channels.size() < 2 || categories.isEmpty()) return false;
            String id = currentCategoryId();
            if (LiveScreen.FAVOURITES.equals(id)) return true;
            if (LiveScreen.ALL.equals(id) || LiveScreen.HISTORY.equals(id)) return false;
            return ChannelOrder.sortMode(act, scope) == ChannelOrder.SORT_PROVIDER;
        }

        /**
         * A channel's action rows, shared by its long-OK menu and the MENU options
         * (#194): codes 0 pin/unpin, 1 Move, 2 details, 3 guest watch list. Callers
         * offset the codes when their own rows share the list (MENU adds 10).
         */
        private void channelRows(Catalog.Title card, boolean pinned, List<String> names, List<Integer> acts, int base) {
            names.add(pinned ? "Remove from favorites" : "Add to favorites");   // #194: the owner's words for the pin; the store is still ChannelOrder's pins, shown in the Favorites category
            acts.add(base);
            if (canMoveCurrent() && focusedChannel() == card) {
                names.add("Move");
                acts.add(base + 1);
            }
            if (!GuestMode.enabled(act)) {
                boolean inKids = GuestMode.watchContains(act, card.iptvScope, card.type, card.id);
                names.add(inKids ? "Remove from guest watch list" : "Add to guest watch list");
                acts.add(base + 3);
            }
            names.add("Channel details");
            acts.add(base + 2);
        }

        /** Runs one {@link #channelRows} pick (code without any caller's offset), as the long-OK menu always did. */
        private void channelAction(int what, Catalog.Title card, boolean pinned, IptvAccount active) {
            if (what == 0) Access.gate(act, () -> {
                if (active != IptvAccount.get(act)) return;
                if (pinned) ChannelOrder.unpin(act, active.scope, card);
                else ChannelOrder.pin(act, active.scope, card);
                refreshPersonal();
            }, "list");
            else if (what == 1) startMove();
            else if (what == 3) {
                boolean inKids = GuestMode.watchContains(act, card.iptvScope, card.type, card.id);
                boolean ok = inKids ? GuestMode.watchRemove(act, card.iptvScope, card.type, card.id)
                        : GuestMode.watchAdd(act, card.iptvScope, card.type, card.id, card.iptvGroup, card.title);
                android.widget.Toast.makeText(act, ok ? (inKids ? "Removed from the guest watch list." : "Added to the guest watch list.") : "Could not change the guest watch list.", android.widget.Toast.LENGTH_SHORT).show();
            }
            else { stopPreview(); TitleActivity.open(act, card); }
        }

        /**
         * A channel's actions, on long OK (.16): pin it into My Channels (or unpin it),
         * rearrange the list it sits in, or open its page. The store underneath is
         * ChannelOrder's, shared with the Favourites category here — the one place
         * pins are made since #88 retired Discover's Live TV section. Since #194 the
         * same rows also stand at the top of MENU whenever a channel is focused, so
         * the actions never depend on a held OK alone.
         */
        private void channelActions(Catalog.Title card) {
            IptvAccount active = IptvAccount.get(act);
            if (active == null) return;
            final boolean pinned = ChannelOrder.pinned(act, active.scope, card);
            List<String> names = new ArrayList<>();
            List<Integer> acts = new ArrayList<>();
            channelRows(card, pinned, names, acts, 0);
            Access.dialog(act).setTitle(card.title).setItems(names.toArray(new String[0]), (dialog, i) -> {
                channelAction(acts.get(i), card, pinned, active);
                requestFocus();
            }).show();
        }

        /** Move begins: the list on screen is copied, so Back can put it back exactly as it was. */
        private void startMove() {
            if (!canMoveCurrent()) return;
            moving = true;
            moveBefore = channels;
            channels = new ArrayList<>(channels);
            invalidate();
        }

        private void swapMove(int dir) {
            int j = chanSel + dir;
            if (j < 0 || j >= channels.size()) return;
            Collections.swap(channels, chanSel, j);
            chanSel = j;
            fixChanTop();
            invalidate();
        }

        private void commitMove() {
            List<String> keys = new ArrayList<>();
            for (Catalog.Title t : channels) keys.add(ChannelOrder.key(t));
            String id = currentCategoryId();
            if (LiveScreen.FAVOURITES.equals(id)) {
                ChannelOrder.reorderPins(act, scope, keys);
                favsList = channels;
            } else {
                ChannelOrder.reorderGroup(act, scope, id, keys);
                groupCache.put(id, groupStamp(), channels.size(), channels);
            }
            moving = false;
            moveBefore = null;
            rememberedIndex.put(id, chanSel);
            savePlace();
            invalidate();
        }

        private void cancelMove() {
            if (moveBefore != null) {
                Catalog.Title was = focusedChannel();
                channels = moveBefore;
                if (was != null) {
                    int at = channels.indexOf(was);
                    if (at >= 0) chanSel = at;
                }
                fixChanTop();
            }
            moving = false;
            moveBefore = null;
            invalidate();
        }

        // ---- category actions and Move (#21) -----------------------------------------------------

        /**
         * A category's actions, on long OK: Move arrangement, and locking the whole category
         * (.30, #56) behind the pattern (Access.admin: a first lock with no pattern set creates
         * one, exactly like an item lock). The specials stay pinned at the top — All and History
         * lock nothing (they are views, not lists), while Favourites is My Channels, a lockable
         * list. Unlocking a category never unlocks its items or lists, and the reverse.
         */
        private void categoryActions(LiveScreen.Category cat) {
            final IptvAccount active = IptvAccount.get(act);
            if (active == null) return;
            if (cat.special()) {
                if (!LiveScreen.FAVOURITES.equals(cat.id)) return;
                boolean locked = Access.locked(act, Access.list(active.scope, LockRules.MYCHANNELS));
                Access.dialog(act).setTitle(cat.name)
                        .setItems(new String[]{locked ? "Unlock My Channels" : "Lock My Channels"}, (dialog, i) -> {
                            Access.admin(act, () -> {
                                if (active != IptvAccount.get(act)) return;
                                Runnable apply = () -> {
                                    Access.setListLock(act, active.scope, LockRules.MYCHANNELS, !locked);
                                    keepPreviewHonest();   // #128 (#118(b)): re-check the playing pane at once
                                    refreshPersonal();
                                    invalidate();
                                    requestFocus();
                                };
                                // #118: a first lock with no pattern set creates one (toggleItemLock mirror)
                                if (!locked && !Access.hasPin(act) && !Access.migrationPending(act)) Access.setPin(act, apply);
                                else apply.run();
                            });
                        }).show();
                return;
            }
            boolean locked = Access.categoryLocked(act, active.scope, Iptv.LIVE, cat.id, cat.name);
            List<String> names = new ArrayList<>();
            names.add(locked ? "Unlock category" : "Lock category");
            if (categories.size() > 4) names.add("Move");
            Access.dialog(act).setTitle(cat.name)
                    .setItems(names.toArray(new String[0]), (dialog, i) -> {
                        if (i == 0) {
                            Access.admin(act, () -> {
                                if (active != IptvAccount.get(act)) return;
                                Runnable apply = () -> {
                                    Access.setCategoryLock(act, active.scope, Iptv.LIVE, cat.id, cat.name, !locked);
                                    keepPreviewHonest();   // #128 (#118(b)): re-check the playing pane at once
                                    refreshPersonal();
                                    invalidate();
                                    requestFocus();
                                };
                                // #118: a first lock with no pattern set creates one (toggleItemLock mirror)
                                if (!locked && !Access.hasPin(act) && !Access.migrationPending(act)) Access.setPin(act, apply);
                                else apply.run();
                            });
                        } else {
                            startCatMove();
                            requestFocus();
                        }
                    }).show();
        }

        /** The lock mark a category row/header carries while its category (or list) is locked (#56). */
        private String categoryLockSuffix(LiveScreen.Category cat) {
            if (account == null || cat == null) return "";
            if (LiveScreen.FAVOURITES.equals(cat.id))
                return Access.locked(act, Access.list(account.scope, LockRules.MYCHANNELS)) ? " 🔒" : "";
            if (!cat.special() && Access.categoryLocked(act, account.scope, Iptv.LIVE, cat.id, cat.name)) return " 🔒";
            return "";
        }

        /** Category Move begins: the column on screen is copied, so Back restores it exactly. */
        private void startCatMove() {
            if (categories.size() <= 4) return;   // the specials plus one group: nothing to arrange
            movingCat = true;
            moveCatBefore = categories;
            categories = new ArrayList<>(categories);
            invalidate();
        }

        private void swapCatMove(int dir) {
            int j = catIndex + dir;
            if (j < 3 || j >= categories.size()) return;   // positions 0–2 are the pinned specials
            Collections.swap(categories, catIndex, j);
            catIndex = j;
            catRow = j + 1;
            savePlace();
            invalidate();
        }

        /** Commit: the groups in their new order go to ChannelOrder's store, keyed by group id. */
        private void commitCatMove() {
            List<ChannelOrder.CatRef> shown = new ArrayList<>();
            for (int i = 3; i < categories.size(); i++) {
                LiveScreen.Category c = categories.get(i);
                shown.add(new ChannelOrder.CatRef(c.id, c.name));
            }
            ChannelOrder.reorderCategories(act, scope, shown);
            movingCat = false;
            moveCatBefore = null;
            savePlace();
            invalidate();
        }

        private void cancelCatMove() {
            if (moveCatBefore != null) {
                String wasId = currentCategoryId();
                categories = moveCatBefore;
                int idx = indexOfCategory(wasId);
                catIndex = idx < 0 ? 0 : idx;
                catRow = catIndex + 1;
            }
            movingCat = false;
            moveCatBefore = null;
            savePlace();
            invalidate();
        }

        // ---- this screen's options (MENU) -----------------------------------------------------------

        /**
         * MENU: the focused channel's actions first when a channel is focused (#194 —
         * the same rows long OK offers, so Add/Remove favorites, Move, the guest watch
         * list and Channel details are reachable by D-pad alone, with no held OK), then
         * a forced refresh of the data (#23), the channel order, and the guide.
         */
        private void optionsDialog() {
            if (account == null) return;
            List<String> names = new ArrayList<>();
            List<Integer> acts = new ArrayList<>();
            final Catalog.Title chanCard = col == CHANS || col == PREVIEW ? focusedChannel() : null;
            final boolean chanPinned = chanCard != null && ChannelOrder.pinned(act, account.scope, chanCard);
            final IptvAccount chanAccount = account;
            if (chanCard != null) channelRows(chanCard, chanPinned, names, acts, 10);
            names.add("Refresh data");
            acts.add(0);
            names.add("Channel order: " + ChannelOrder.sortName(ChannelOrder.sortMode(act, scope)));
            acts.add(1);
            if (!Access.hidden(act,"guide")) { names.add("Programme guide"); acts.add(2); }
            names.add("Search channels");   // #193: the dialog the top-bar icon opens, from MENU too
            acts.add(3);
            IptvAccount.SourceInfo activeSource = IptvAccount.activeSource(act);
            Access.dialog(act).setCustomTitle(Access.listTitle(act, "Live TV", activeSource == null ? "" : "Source: " + activeSource.name))
                .setItems(names.toArray(new String[0]), (dialog, i) -> {
                if (acts.get(i) >= 10 && chanCard != null) channelAction(acts.get(i) - 10, chanCard, chanPinned, chanAccount);
                else if (acts.get(i) == 0) refreshData();
                else if (acts.get(i) == 1) channelOrderDialog();
                else if (acts.get(i) == 3) searchDialog();
                else openGuide();
                requestFocus();
            }).show();
        }

        private void openGuide() {
            Access.gate(act, () -> GuideActivity.open(act,focusedChannel()), "launcher","guide","live");
        }

        private void channelOrderDialog() {
            // #68: same staged treatment as the restriction editor — picking moves only
            // the radio, the visible Done saves and rebuilds, Back changes nothing.
            DialogConfirm.StagedChoice staged =
                    new DialogConfirm.StagedChoice(ChannelOrder.sortMode(act, scope));
            Access.dialog(act).setTitle("Channel order")
                    .setSingleChoiceItems(ChannelOrder.SORT_NAMES, staged.applied(), (dialog, i) ->
                            staged.pick(i))
                    .setPositiveButton(DialogConfirm.DONE, (dialog, button) -> {
                        int i = staged.apply();
                        if (i != ChannelOrder.sortMode(act, scope)) {
                            ChannelOrder.saveSortMode(act, scope, i);
                            groupCache.clear();
                            selectCategory(catIndex, -1);
                        }
                        requestFocus();
                    })
                    .setNegativeButton("Back", (dialog, button) -> { staged.discard(); requestFocus(); })
                    .setOnCancelListener(dialog -> { staged.discard(); requestFocus(); })
                    .show();
        }

        /**
         * The manual Refresh (#23; since #24 the ONLY refresh there is): catalog and
         * guide fetched now, on the worker — and the TMDB/discovery side cleared with
         * them (chart cache + every shelf snapshot), same as Discover's Refresh data,
         * so both Refresh options refresh everything. The result is swapped in
         * through the same load the screen opened with — his category and channel
         * are restored, so the refresh never costs him his place.
         */
        private void refreshData() {
            // #98: the heading shows "Refreshing library…" from this moment until done;
            // repeat OKs while running start nothing (and must not bump the load ticket).
            if (!refreshFeedback.begin()) return;
            invalidate();
            final int ticket = ++loadTicket;
            final String catId = currentCategoryId();
            final int wantIndex = chanSel;
            work.execute(() -> {
                // #71: the one shared manual refresh (ManualRefresh.run) — same code
                // as Discover's Refresh data and the Settings "Refresh library" row.
                RefreshCore.Report report = ManualRefresh.run(act);
                refreshFeedback.end();   // #133: the shared flag clears here too, even if a UI post below is dropped with a destroyed view
                try {
                    Iptv db = Iptv.get(act);
                    Map<String, String> groups = db.categories(Iptv.LIVE);
                    Map<String, Integer> counts = channelCounts(db);
                    List<Catalog.Title> favs = ChannelOrder.myChannels(db);
                    List<Catalog.Title> hist = IptvProgress.liveShelf(db, 100000);
                    List<Catalog.Title> all = db.liveChannels();
                    Map<String, Long> recent = new HashMap<>();
                    Map<String, Integer> watched = new HashMap<>();
                    ChannelOrder.watchStats(act, scope, recent, watched);
                    post(() -> {
                        refreshFeedback.end();   // #98: done (the toast and rebuild below are unchanged)
                        if (ticket != loadTicket || account != IptvAccount.get(act)) return;
                        android.widget.Toast.makeText(act, report.summary(),
                                android.widget.Toast.LENGTH_LONG).show();
                        groupsMap = groups;
                        countsMap = counts;
                        favsList = favs;
                        histList = hist;
                        allList = all;
                        recentStats = recent;
                        countStats = watched;
                        orderedAllCache = null;
                        groupCache.clear();
                        categories = LiveScreen.assemble(groups, counts, favs.size(), hist.size(),
                                ChannelOrder.categoryOrder(act, scope));
                        int idx = indexOfCategory(catId);
                        selectCategory(idx < 0 ? 0 : idx, wantIndex);
                        loaded = true;
                        loading = false;
                        issue = null;   // #121: no restart needed — success clears the failure line
                        invalidate();
                    });
                } catch (Exception ex) {
                    post(() -> {
                        refreshFeedback.end();   // #98
                        if (ticket != loadTicket) return;
                        String why = Secrets.detail(ex);   // #121: provider down / refused / timed out, each named
                        issue = Secrets.isStorageFailure(ex)   // #119: a full disk is not a connection problem
                                ? "Refresh failed — the TV is low on space. Free space, then try again."
                                : why.isEmpty() ? "Refresh failed. Try again." : "Refresh failed — " + why + ".";
                        invalidate();
                    });
                }
            });
        }

        // ---- search -------------------------------------------------------------------------------------

        /**
         * Search typed on the TV's regular keyboard — an EditText, so the standard Android
         * TV IME comes up, the .15 pattern from Discover and the main screen. The words
         * filter every group's channels by name.
         */
        private void searchDialog() {
            int pad = Math.round(16 * act.getResources().getDisplayMetrics().density);
            LinearLayout box = new LinearLayout(act);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(pad, pad, pad, pad);
            EditText input = new EditText(act);
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_TEXT);
            input.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            input.setHint("Channel name");
            if (!query.isEmpty()) {
                input.setText(query);
                input.setSelection(query.length());
            }
            final boolean[] confirmed = {false};   // #195: one confirm applies once — an IME that sends both a raw key and an editor action for one press must not apply (and re-filter) twice
            final AlertDialog[] dialog = new AlertDialog[1];
            box.addView(SearchRow.build(act, input, () -> {   // the voice pill beside the field (#49, #35)
                if (dialog[0] != null) dialog[0].dismiss();
                speechSearch();
            }));
            AlertDialog.Builder builder = Access.dialog(act).setTitle("Search channels").setView(box)
                    .setPositiveButton("Search", (x, y) -> {
                        confirmed[0] = true;   // #195: the button is this dialog's one confirm
                        applySearch(input.getText() == null ? "" : input.getText().toString().trim());
                        requestFocus();
                    })
                    .setNegativeButton("Cancel", (x, y) -> requestFocus())
                    .setOnCancelListener(x -> requestFocus());   // Back: same screen, focus back where it was
            if (!query.isEmpty())
                builder.setNeutralButton("Clear", (x, y) -> {
                    clearSearch();
                    requestFocus();
                });
            AlertDialog d = builder.create();
            dialog[0] = d;
            input.setOnEditorActionListener((v, action, ev) -> {
                // #194: SEARCH is the action this field asks for, but TV keyboards variously
                // confirm with DONE or GO — accept all three, or the typed words never
                // reach the filter and the list never changes (the dialog's own Search
                // button below is the other confirm, as on Discover).
                if (action != EditorInfo.IME_ACTION_SEARCH && action != EditorInfo.IME_ACTION_DONE
                        && action != EditorInfo.IME_ACTION_GO) return false;
                if (confirmed[0]) return true;   // #195: this press already applied (raw-key path below)
                confirmed[0] = true;
                String words = input.getText() == null ? "" : input.getText().toString().trim();
                d.dismiss();
                applySearch(words);
                requestFocus();
                return true;
            });
            // #194: a keyboard that hands the remote's confirm back as a raw key to the
            // field (OK/ENTER/SEARCH while its own keys are not taking it) confirms the
            // same way — typed words must not sit unapplied behind a dead press.
            input.setOnKeyListener((v, keyCode, ev) -> {
                if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
                        || keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_SEARCH) {
                    if (confirmed[0]) return true;   // #195: this press already applied (editor-action path above)
                    confirmed[0] = true;
                    String words = input.getText() == null ? "" : input.getText().toString().trim();
                    d.dismiss();
                    applySearch(words);
                    requestFocus();
                    return true;
                }
                return false;
            });
            d.setOnShowListener(x -> {
                Access.styleDialog(act, d);   // #116
                input.requestFocus();
                InputMethodManager imm = (InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            });
            d.show();
            if (d.getWindow() != null)
                d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }

        /** Voice search for the channel filter (#49): the same recognizer Discover uses. */
        private void speechSearch() {
            speechSearch(false);
        }

        /** The top-bar microphone (#50): voice straight away; failure lands in the dialog. */
        private void speechSearchFromMic() {
            speechSearch(true);
        }

        private boolean voiceFromMic;

        private void speechSearch(boolean fromMic) {
            voiceFromMic = fromMic;
            android.content.Intent request = new android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            // #57/#58: same language rule as Home and Discover — the keyboard's language.
            VoiceLang.apply(act, request, "Say a channel name", "قل اسم قناة");
            try { act.startActivityForResult(request, VOICE_SEARCH); }
            catch (android.content.ActivityNotFoundException missing) { voiceFromMic = false; searchDialog(); }
        }

        /** The recognizer's answer, or null when it failed or heard nothing. */
        void voiceSearchHeard(String words) {
            boolean fromMic = voiceFromMic;
            voiceFromMic = false;
            if (words != null && !words.trim().isEmpty()) {
                applySearch(words.trim());
                requestFocus();
            } else if (fromMic) {
                searchDialog();   // no recognizer or nothing heard: the dialog, field focused (#50)
            } else requestFocus();
        }

        /**
         * The words now stand as the search (#194): the heading and the saved place take
         * them at once, and the full-catalog filter runs on the worker instead of the UI
         * thread — cleaning every channel name over an 11k catalog stalled the screen
         * for seconds on the TV after the dialog had already gone, long enough to read
         * as "search does nothing" (and for keys pressed meanwhile to land on the fresh
         * results, Back among them, wiping the search they meant to use). The landing
         * is ticketed: a clear, a category change or a newer search bumps {@link #searchSeq}
         * and a stale result set is dropped instead of resurrecting a gone search.
         */
        private void applySearch(String words) {
            if (words == null || words.isEmpty()) {
                clearSearch();
                return;
            }
            query = words;
            col = CHANS;
            savePlace();   // #126: the search is part of the place, from the moment it stands
            invalidate();
            final int seq = ++searchSeq;
            final List<Catalog.Title> base = allList;
            final IptvAccount owner = account;   // #195: results for one account never land in another's list
            try {
                work.execute(() -> {
                    List<Catalog.Title> got = LiveScreen.filter(base, words);
                    post(() -> {
                        if (seq != searchSeq || owner != account || owner != IptvAccount.get(act)) return;   // cleared, re-browsed, re-searched or account-switched while filtering (#194/#195)
                        setChannels(got, 0);
                        invalidate();
                    });
                });
            } catch (RuntimeException rejected) {
                // The pool is going away (screen closing): filter here rather than drop the search.
                setChannels(LiveScreen.filter(base, words), 0);
                invalidate();
            }
        }

        private void clearSearch() {
            searchSeq++;   // #194: a filter still running for the cleared words must not land
            if (query.isEmpty()) return;   // #195: …and an already-empty clear (confirming blank words) still invalidates one
            query = "";
            selectCategory(catIndex, -1);
        }

        // ---- the remote -----------------------------------------------------------------------------------

        private static boolean isSelect(int code) {
            return code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                    || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
        }

        @Override
        public boolean onKeyDown(int code, KeyEvent ev) {
            boolean ok = isSelect(code);
            boolean up = code == KeyEvent.KEYCODE_DPAD_UP, down = code == KeyEvent.KEYCODE_DPAD_DOWN,
                    left = code == KeyEvent.KEYCODE_DPAD_LEFT, right = code == KeyEvent.KEYCODE_DPAD_RIGHT;
            if (maximized) {
                // The enlarged preview owns the remote (#33, #54): OK raises its transport
                // overlay, Back hides the overlay then shrinks, media keys pause into the
                // buffer — no key here opens the separate player (that reload read as a
                // restart); the overlay's Options offers the full player by choice. While
                // the overlay's pills hold focus, keys dispatch to them and never reach here.
                switch (MaxPreview.action(code, maxOverlayVisible(), canMaxScrub(), ev.getRepeatCount())) {
                    case SHOW -> showMaxOverlay();
                    case REFOCUS -> { if (maxOverlay != null) maxOverlay.show(); }
                    case HIDE -> hideMaxOverlay();
                    case BACKWARD -> maxScrubBy(-VodRemote.step(ev.getRepeatCount()));   // bare-picture scrub: overlay stays away (#89)
                    case FORWARD -> maxScrubBy(VodRemote.step(ev.getRepeatCount()));
                    case SHRINK -> { return super.onKeyDown(code, ev); }   // the activity's back() shrinks it
                    case TOGGLE_PAUSE -> setMaxPaused(!maxPaused);
                    case PLAY -> setMaxPaused(false);
                    case PAUSE -> setMaxPaused(true);
                    case HOLD -> { }
                    case PASS -> { return super.onKeyDown(code, ev); }   // #200 volume keys
                }
                return true;
            }
            if (movingCat) {
                if (VolumeKeys.isVolumeKey(code)) return super.onKeyDown(code, ev);   // #200
                if (code == KeyEvent.KEYCODE_BACK) return super.onKeyDown(code, ev);   // Back cancels, via the activity
                if (ev.getRepeatCount() == 0) {
                    if (ok) commitCatMove();
                    else if (up) swapCatMove(-1);
                    else if (down) swapCatMove(1);
                }
                return true;
            }
            if (moving) {
                if (VolumeKeys.isVolumeKey(code)) return super.onKeyDown(code, ev);   // #200
                if (code == KeyEvent.KEYCODE_BACK) return super.onKeyDown(code, ev);   // Back cancels, via the activity
                if (ev.getRepeatCount() == 0) {
                    if (ok) commitMove();
                    else if (up) swapMove(-1);
                    else if (down) swapMove(1);
                }
                return true;
            }
            if (code == KeyEvent.KEYCODE_SEARCH) {   // the remote's search button, as on Discover (#193)
                if (ev.getRepeatCount() == 0) searchDialog();
                return true;
            }
            if (code == KeyEvent.KEYCODE_VOICE_ASSIST) {   // the remote's microphone button (#193)
                if (ev.getRepeatCount() == 0) speechSearchFromMic();
                return true;
            }
            if (code == KeyEvent.KEYCODE_GUIDE) {
                if (ev.getRepeatCount() == 0) openGuide();
                return true;
            }
            if (code == KeyEvent.KEYCODE_MENU) {
                if (ev.getRepeatCount() == 0) optionsDialog();
                return true;
            }
            Catalog.Title card = col == CHANS || col == PREVIEW ? focusedChannel() : null;
            if (ok && card != null) {
                if (ev.getRepeatCount() == 0) {
                    pressedChannel = card;
                    ev.startTracking();
                }
                return true;
            }
            if (ok && col == PREVIEW && card == null && previewTitle != null) {
                // The category now showing may be empty or still loading, but a preview survives
                // browsing (#34): OK on the pane itself still enlarges what is playing.
                if (ev.getRepeatCount() == 0) maximizePreview();
                return true;
            }
            if (ok && col == CATS && catRow >= 1 && !categories.isEmpty()) {
                // A category's OK is deferred to key-up, like a channel's, so a long
                // press can offer Move (#21); the short press still just opens it.
                if (ev.getRepeatCount() == 0) {
                    pressedCategory = categories.get(catRow - 1);
                    ev.startTracking();
                }
                return true;
            }
            if (!ok && !up && !down && !left && !right) return super.onKeyDown(code, ev);
            if (col == BAR || col == BAR_MIC) {   // the top bar's icons (#49, #50): OK acts, Left/Right switch, Down returns — never trapped
                if (ok && ev.getRepeatCount() == 0) {
                    if (col == BAR_MIC) speechSearchFromMic();
                    else searchDialog();
                } else if (down) {
                    col = CATS;
                    invalidate();
                } else if (left || right) {
                    int slot = TopSearch.moveSlot(col == BAR_MIC ? 0 : 1, left ? -1 : 1, 2);
                    col = slot == 1 ? BAR : BAR_MIC;
                    invalidate();
                }
                focusChanged();
                return true;
            }
            if (ok) okKey();
            else if (col == CATS) catsKey(up, down, right);
            else if (col == CHANS) chansKey(up, down, left, right);
            else previewColKey(down, left);
            focusChanged();
            return true;
        }

        @Override
        public boolean onKeyLongPress(int code, KeyEvent ev) {
            if (pressedCategory != null && isSelect(code) && col == CATS && catRow >= 1
                    && catRow - 1 < categories.size() && categories.get(catRow - 1) == pressedCategory) {
                LiveScreen.Category cat = pressedCategory;
                pressedCategory = null;
                if (!moving && !movingCat) {
                    categoryActions(cat);
                    return true;
                }
            }
            if (pressedChannel != null && pressedChannel == focusedChannel() && isSelect(code)) {
                Catalog.Title card = pressedChannel;
                pressedChannel = null;
                if (!moving) {
                    channelActions(card);
                    return true;
                }
            }
            return super.onKeyLongPress(code, ev);
        }

        @Override
        public boolean onKeyUp(int code, KeyEvent ev) {
            if (!isSelect(code)) return super.onKeyUp(code, ev);
            if (pressedCategory != null) {
                LiveScreen.Category cat = pressedCategory;
                pressedCategory = null;
                if (!ev.isCanceled() && col == CATS && catRow >= 1
                        && catRow - 1 < categories.size() && categories.get(catRow - 1) == cat) {
                    col = CHANS;   // the short press on a category: into its channels
                    focusChanged();
                    invalidate();
                }
                return true;
            }
            Catalog.Title card = pressedChannel;
            pressedChannel = null;
            if (!ev.isCanceled() && card != null && card == focusedChannel()) {
                if (col == PREVIEW) {
                    // #126: with nothing playing the pane's OK previews the highlighted
                    // channel — the hint under the pane never promises a dead enlarge.
                    if (PreviewRule.paneOk(previewTitle != null) == PreviewRule.PaneOk.ENLARGE) maximizePreview();
                    else startPreview(card);
                } else if (col == CHANS) {
                    // Discover's contract (#20): the first OK starts the preview; a second OK
                    // on the channel already previewing enlarges it in place (#33).
                    if (previewTitle != null
                            && PreviewRule.sameChannel(previewTitle.iptvScope, previewTitle.id, card.iptvScope, card.id))
                        maximizePreview();
                    else startPreview(card);
                }
            }
            return true;
        }

        private void okKey() {
            if (col != CATS) return;
            col = CHANS;
            invalidate();
        }

        private void catsKey(boolean up, boolean down, boolean right) {
            if (up) {
                if (TopSearch.catsUpLeaves(catRow)) {   // first category row: Up reaches the top-bar search icon (#49)
                    col = BAR;
                    invalidate();
                } else {
                    catRow--;
                    selectCategory(catRow - 1, -1);
                    invalidate();
                }
            } else if (down) {
                if (catRow < categories.size()) {
                    catRow++;
                    selectCategory(catRow - 1, -1);
                }
            } else if (right) {
                col = CHANS;
                invalidate();
            }
        }

        private void chansKey(boolean up, boolean down, boolean left, boolean right) {
            if (up) {
                if (TopSearch.chansUpLeaves(chanSel)) {   // first channel: Up reaches the top-bar search icon (#193)
                    col = BAR;
                    invalidate();
                } else {
                    chanSel--;
                    afterChanMove();
                }
            } else if (down) {
                if (chanSel < channels.size() - 1) {
                    chanSel++;
                    afterChanMove();
                }
            } else if (left) {
                col = CATS;
                invalidate();
            } else if (right) {
                col = PREVIEW;
                invalidate();
            }
        }

        private void previewColKey(boolean down, boolean left) {
            if (left || down) {
                col = CHANS;
                invalidate();
            }
        }

        /**
         * Back steps out of an open sub-state one level at a time — the enlarged
         * preview's overlay, the preview, a hand move, a standing search — and
         * otherwise leaves for Home (#193, {@link LiveScreen#backAction}). The
         * focus panes (categories / channels / preview / top bar) are all the
         * top level: one Back from any of them goes Home, instead of collapsing
         * pane by pane and stranding the press in the screen.
         */
        boolean back() {
            switch (LiveScreen.backAction(maximized && maxOverlayVisible(), maximized,
                    movingCat, moving, !query.isEmpty())) {
                case HIDE_OVERLAY -> hideMaxOverlay();
                case SHRINK -> restorePreview();
                case CANCEL_CATEGORY_MOVE -> cancelCatMove();
                case CANCEL_MOVE -> cancelMove();
                case CLEAR_SEARCH -> {
                    clearSearch();
                    col = CHANS;   // out of the search, back to the channel list (#193)
                    focusChanged();
                    invalidate();
                }
                case GO_HOME -> { return false; }
            }
            return true;
        }

        // ---- drawing ---------------------------------------------------------------------------------------

        private RectF gr(float x, float y, float w, float h) {
            return new RectF(x * k, y * k, (x + w) * k, (y + h) * k);
        }

        private static String fit(String s, Paint p, float room) {
            if (s == null) return "";
            return TextUtils.ellipsize(s, new TextPaint(p), room, TextUtils.TruncateAt.END).toString();
        }

        private void drawCover(Canvas c, Bitmap b, RectF r, float rad) {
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
            android.graphics.Path clip = new android.graphics.Path();
            clip.addRoundRect(r, rad, rad, android.graphics.Path.Direction.CW);
            c.clipPath(clip);
            c.drawBitmap(b, from, r, bitmapPaint);
            c.restore();
        }

        @Override
        protected void onDraw(Canvas c) {
            c.drawColor(0xFF0B0E14);
            if (maximized) return;   // the enlarged preview covers everything; the lists are not drawn (#33)
            long now = System.currentTimeMillis();
            // Header: the screen's name on the left, the clock over the preview pane, as in the photo.
            c.drawText("Live TV", 60 * k, 92 * k, titlePaint);
            String clock = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(new java.util.Date(now))
                    + "   " + new java.text.SimpleDateFormat(Lang.datePattern(), Lang.dates()).format(new java.util.Date(now));   // #116: Home's date words (country order, app language), not a hardcoded US format
            c.drawText(clock, (MIC_ICON_X - 24) * k - titlePaint.measureText(clock), 92 * k, titlePaint);
            Frost.micIconButton(c, gr(MIC_ICON_X, SEARCH_ICON_Y, TopSearch.ICON, TopSearch.ICON), k, col == BAR_MIC);   // #50: beside the search icon
            Frost.searchIconButton(c, gr(SEARCH_ICON_X, SEARCH_ICON_Y, TopSearch.ICON, TopSearch.ICON), k, col == BAR);

            drawCategories(c);
            drawChannels(c, now);
            drawPreview(c);
        }

        private void drawCategories(Canvas c) {
            if (catRow - 1 < catTop) catTop = Math.max(0, catRow - 1);
            if (catRow - 1 >= catTop + CAT_ROWS) catTop = catRow - CAT_ROWS;
            int end = Math.min(categories.size(), catTop + CAT_ROWS);
            for (int i = catTop; i < end; i++) {
                LiveScreen.Category cat = categories.get(i);
                float y = CAT_Y + (i - catTop) * CAT_ROW;
                RectF r = gr(CAT_X, y, CAT_W, CAT_ROW - 8);
                if (i == catIndex) {
                    plain.setColor(0x26FFFFFF);
                    plain.setStyle(Paint.Style.FILL);
                    c.drawRoundRect(r, 14 * k, 14 * k, plain);
                }
                if (col == CATS && catRow == i + 1) Frost.plate(c, r, 14 * k, k);
                c.drawText(fit(cat.name + categoryLockSuffix(cat), rowName, (CAT_W - 130) * k), (CAT_X + 24) * k, (y + 38) * k, rowName);
                String n = String.valueOf(cat.count);
                c.drawText(n, (CAT_X + CAT_W - 24) * k - countPaint.measureText(n), (y + 38) * k, countPaint);
            }
        }

        private void drawChannels(Canvas c, long now) {
            String head;
            LiveScreen.Category cur = currentCategory();   // #195: clamped read — a stale index draws the nearest category, never throws
            if (movingCat && cur != null) head = "Moving " + cur.name + " · ▲ ▼ shift · OK to set down · Back to cancel";
            else if (moving) head = "Moving · ▲ ▼ shift · OK to set down · Back to cancel";
            else if (!query.isEmpty()) head = "Search · " + query;
            else if (cur != null) head = cur.name + categoryLockSuffix(cur);
            else head = "";
            if (refreshFeedback.running()) head = head.isEmpty() ? RefreshCore.REFRESHING_LABEL   // #98
                    : head + " · " + RefreshCore.REFRESHING_LABEL;
            c.drawText(fit(head, labelPaint, CHAN_W * k), CHAN_X * k, 168 * k, labelPaint);
            if (account == null) {
                c.drawText("Choose an IPTV source in Settings.", CHAN_X * k, (CHAN_Y + 60) * k, meta);
                return;
            }
            if (loading || loadingChannels && channels.isEmpty()) {
                c.drawText("Loading channels…", CHAN_X * k, (CHAN_Y + 60) * k, meta);
                return;
            }
            if (issue != null && channels.isEmpty()) {
                c.drawText(issue, CHAN_X * k, (CHAN_Y + 60) * k, meta);
                return;
            }
            if (channels.isEmpty()) {
                String empty = !query.isEmpty() ? "No channels match your search."   // #195: a zero-result search says so, whatever category stands under it
                        : LiveScreen.FAVOURITES.equals(currentCategoryId())
                        ? "Nothing favorited yet — hold OK on a channel to add it here."
                        : "No channels here.";
                c.drawText(fit(empty, meta, CHAN_W * k), CHAN_X * k, (CHAN_Y + 60) * k, meta);
                return;
            }
            int end = Math.min(channels.size(), chanTop + CHAN_ROWS);
            for (int i = chanTop; i < end; i++) {
                Catalog.Title t = channels.get(i);
                float y = CHAN_Y + (i - chanTop) * CHAN_ROW_H;
                RectF r = gr(CHAN_X, y, CHAN_W, CHAN_ROW_H - 10);
                if (col == CHANS && i == chanSel) Frost.plate(c, r, 16 * k, k);
                RectF logo = gr(CHAN_X + 16, y + 11, 66, 66);
                String poster = t.poster();
                Bitmap b = poster != null ? ImageCache.get(poster, imageChanged, null, Math.round(90 * k)) : null;
                if (b != null) drawCover(c, b, logo, 12 * k);
                else {
                    Frost.surface(c, logo, 12 * k, k);
                    String mono = monogram(t.title);
                    plain.set(chanName);
                    c.drawText(mono, logo.centerX() - chanName.measureText(mono) / 2,
                            logo.centerY() + 10 * k, chanName);
                }
                float x = (CHAN_X + 102) * k, room = (CHAN_W - 130) * k;
                c.drawText(fit(t.title + (Access.effectivelyLocked(act,t) ? " 🔒" : ""), chanName, room), x, (y + 29) * k, chanName);
                if (Access.permitted(act, "guide")) {
                    // #93: a line with no listing is not drawn; the rows close up.
                    float ly = y + 55;
                    if (t.onAir != null) {
                        c.drawText(fit("Now · " + t.onAir.title, muted, room), x, ly * k, muted);
                        ly = y + 80;
                    }
                    if (t.upNext != null)
                        c.drawText(fit("Next · " + t.upNext.label(), muted, room), x, ly * k, muted);
                }
            }
        }

        private static String monogram(String name) {
            return LiveTvActivity.monogram(name);
        }

        private void drawPreview(Canvas c) {
            RectF pane = gr(PANE_X, PANE_Y, PANE_W, PANE_H);
            Catalog.Title t = focusedChannel();
            if (previewPlayer == null && vlcPreview == null) {
                Frost.surface(c, pane, 24 * k, k);
                channelArt.draw(c,pane,t,imageChanged);
                if (col == PREVIEW) Frost.posterRing(c, pane, 24 * k, k);
            }
            if (t == null) return;
            float x = PANE_X * k;
            c.drawText(fit(t.title, heading, PANE_W * k), x, (PANE_Y + PANE_H + 64) * k, heading);
            // #93: no listing, no line; Next closes up into Now's slot when Now is absent.
            float ly = PANE_Y + PANE_H + 108;
            if (t.onAir != null) {
                c.drawText(fit("Now · " + t.onAir.title, meta, PANE_W * k), x, ly * k, meta);
                ly = PANE_Y + PANE_H + 148;
            }
            if (t.upNext != null)
                c.drawText(fit("Next · " + t.upNext.label(), meta, PANE_W * k), x, ly * k, meta);
            String hint;
            if (moving) hint = "Moving a channel · OK to set it down";
            else if (movingCat) hint = "Moving a category · OK to set it down";
            else if (col == CHANS) hint = previewTitle == null ? "OK to preview · hold OK for options · MENU for more"
                    : PreviewRule.sameChannel(previewTitle.iptvScope, previewTitle.id, t.iptvScope, t.id)
                    ? "OK to enlarge · Hold OK for options" : PreviewRule.playingHint(previewTitle.title) + " · hold OK for options";
            else if (col == PREVIEW) hint = PreviewRule.paneHint(previewTitle != null);
            else if (col == BAR) hint = "OK to search · ◀ ▶ to switch · ▼ to categories";
            else if (col == BAR_MIC) hint = "OK for voice search · ◀ ▶ to switch · ▼ to categories";
            else hint = "▶ to channels · OK on a category opens it · Hold OK to move it · ▲ for search";
            c.drawText(hint, x, 1028 * k, labelPaint);
        }
    }
}
