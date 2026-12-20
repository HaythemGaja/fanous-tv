package com.nareshjagriya.tvtown;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Toast;


import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;

/**
 * The film page, one for the whole launcher: the title's art over the whole screen, its logo, a glass panel with its
 * story and cast, where to watch it, and everything you can do with it. Replaces the separate pop-ups.
 */
@androidx.media3.common.util.UnstableApi
public class TitleActivity extends GuardActivity {

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Lang.wrap(base));   // the language chosen in Customize
    }

    /** The title being opened: too rich for an Intent, and only ever one at a time. */
    private static Catalog.Title pending;

    static void open(Context ctx, Catalog.Title t) {
        IptvAccount a = IptvAccount.get(ctx);
        if (a == null || !a.scope.equals(t.iptvScope)) return;
        pending = t;
        Intent i = new Intent(ctx, TitleActivity.class).putExtra("kind",t.type).putExtra("id",t.id).putExtra("scope",t.iptvScope).putExtra("group",Services.capField(t.iptvGroup));   // #157: bounded for the extra
        if (!(ctx instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
    }

    @Override String[] accessKeys() {
        // #115: the full playback gate keys (by-name category, containing lists too),
        // not only Access.content — a by-name lock/hide must gate this page as it gates play.
        Intent i=getIntent();
        return Access.gateKeys(this,i.getStringExtra("scope"),i.getStringExtra("kind"),i.getIntExtra("id",0),i.getStringExtra("group"),0).toArray(new String[0]);
    }
    private Page page;
    int warmRequest;
    private android.view.SurfaceView primeSurface;
    private VlcLive.Player primed;
    private IptvAccount primeOwner;
    private final android.os.Handler primeClock = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable expirePrime = () -> releasePrime(false);

    private void releasePrime(boolean handoff) {
        primeClock.removeCallbacks(expirePrime);
        if (primed == null) return;
        if (handoff && primeOwner == IptvAccount.get(this) && !primed.failed()) {
            primed.detach();
            VlcLive.park(primed, primeOwner, page.t.id);
        } else primed.release();
        primed = null;
        primeOwner = null;
    }

    // The pending target is the user's focused action. Repeated D-pad presses at a boundary
    // must not reopen the same stream after the warmup has expired.
    private String warmFocus;
    private IptvProgress warmEpisode;
    private final Runnable startPrime = () -> {
        if (page == null || page.handoff || !inFront() || !page.hasWindowFocus() || LiveSession.busy()) return;
        if (warmEpisode != null) LiveSession.warm(this, warmEpisode);
        else if (page.playFocused()) {
            if (Iptv.LIVE.equals(page.t.type)) warmChannel(page.t);
            else if (Iptv.MOVIE.equals(page.t.type)) LiveSession.warm(this, page.t);
        }
    };

    private void focusWarmup() {
        if (page == null || page.handoff || !inFront() || !hasWindowFocus()) return;
        IptvProgress episode = page.warmEpisode();
        String target = episode != null ? episode.key() : page.playFocused() && !page.t.isSeries() ? page.t.key() : null;
        if (java.util.Objects.equals(warmFocus, target)) return;
        primeClock.removeCallbacks(startPrime);
        warmRequest++;
        releasePrime(false);
        LiveSession.abandon(this);
        warmFocus = target;
        warmEpisode = episode;
        if (target != null) primeClock.postDelayed(startPrime, 1500);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) focusWarmup();
        else {
            warmFocus = null;
            warmEpisode = null;
            primeClock.removeCallbacks(startPrime);
            warmRequest++;
            if (page != null && !page.handoff) {
                releasePrime(false);
                LiveSession.abandon(this);
            }
        }
    }

    private void warmChannel(Catalog.Title t) {
        if (primeSurface == null || LiveSession.busy() || !inFront() || primed != null) return;
        IptvAccount account = IptvAccount.get(this);
        if (account == null || !account.scope.equals(t.iptvScope)) return;
        int ticket = ++warmRequest;
        java.util.function.Consumer<String> warm = url -> {
            if (url == null || url.isEmpty() || ticket != warmRequest || !inFront() ||
                    !page.playFocused() || !page.hasWindowFocus() || LiveSession.busy() || account != IptvAccount.get(this) || !Access.permitted(this,accessKeys())) return;
            primed = VlcLive.create(this, SubtitleStyles.effective(this, t));
            if (primed == null) { LiveSession.warm(this,t); return; }
            primeOwner = account;
            primed.attach(primeSurface);
            primed.muteForWarmup();
            VlcLive.Player opening = primed;
            opening.setListener(new VlcLive.Listener() {
                public void onPlaying() {}
                public void onTracksChanged() {}
                public void onError() {
                    if (opening != primed) return;
                    releasePrime(false);
                    if (ticket == warmRequest && inFront() && page.playFocused() && page.hasWindowFocus()
                            && account == IptvAccount.get(TitleActivity.this) && !LiveSession.busy())
                        LiveSession.warm(TitleActivity.this, t);
                }
            });
            opening.play(url);
            primeClock.postDelayed(expirePrime, 6000);
        };
        if (!account.playlist()) warm.accept(account.client.stream(Iptv.LIVE,t.id,account.liveExtension));
        else new Thread(() -> {
            try {
                Iptv db = Iptv.get(this);
                if (db.account == account) {
                    String url = db.streamUrl(t.id);
                    runOnUiThread(() -> warm.accept(url));
                }
            } catch (java.io.IOException ignored) { }
        }, "prime-channel").start();
    }

    @Override protected void onPause() {
        warmFocus = null;
        warmEpisode = null;
        primeClock.removeCallbacks(startPrime);
        warmRequest++;
        releasePrime(false);
        if (page != null && !page.handoff) LiveSession.abandon(this);
        super.onPause();
    }

    @Override void accessReady() {
        if (page != null) {page.handoff=false;page.removeCallbacks(page.guideTick);page.post(page.guideTick);focusWarmup();return;}
        IptvAccount a = IptvAccount.get(this);
        String scope = getIntent().getStringExtra("scope"), kind = getIntent().getStringExtra("kind");
        int id = getIntent().getIntExtra("id",0);
        if (a == null || !a.scope.equals(scope)) { finish(); return; }
        Catalog.Title t = pending;
        if (t != null && scope.equals(t.iptvScope) && id == t.id && t.type.equals(kind)) { show(t); return; }
        new Thread(() -> {
            Catalog.Title restored = null;
            try { restored = Iptv.get(this).find(kind,id); } catch (java.io.IOException ignored) { }
            final Catalog.Title title = restored;
            runOnUiThread(() -> { if (isDestroyed() || isFinishing() || !inFront() || !Access.permitted(this,accessKeys())) return; if (title == null) finish(); else show(title); });
        },"restore-title").start();
    }

    private void show(Catalog.Title t) {
        // Kids boundary (#39): authoritative catalog title decides, never the Intent extras.
        if (Access.playbackCheck(this,t.iptvScope,t.type,t.id,t.iptvGroup,0) == PlaybackGate.Decision.DENY_KIDS) {
            android.widget.Toast.makeText(this,"Not available in Guest mode.",android.widget.Toast.LENGTH_LONG).show();
            finish(); return;
        }
        page = new Page(this,t);
        if (Iptv.LIVE.equals(t.type)) {
            android.widget.FrameLayout stack = new android.widget.FrameLayout(this);
            primeSurface = new android.view.SurfaceView(this);
            primeSurface.setFocusable(false);
            stack.addView(primeSurface,new android.widget.FrameLayout.LayoutParams(2,2));
            stack.addView(page);
            setContentView(stack);
        } else setContentView(page);
        page.setFocusable(true);
        page.requestFocus();
        BrowsePlayer.attach(this);
        focusWarmup();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (page != null) page.refreshList();   // what you marked may have changed elsewhere
    }

    private static final class Page extends View {

        private static final int B_PLAY = 0, B_LIST = 1, B_GUIDE = 2, B_RESTRICT = 3, B_KIDS = 4, B_REMIND = 5, B_REFRESH_EP = 6;
        private static final float TEXT_L = 80, BTN_Y = 602, BTN_H = 76;

        private final TitleActivity act;
        private final Catalog.Title t;
        private final float k;
        private final ArtStage stage;
        private final Paint title, meta, body, label, btn;
        private final Paint scrim = new Paint(), controlPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        // The episodes section, below the story and cast on this same page (series only): season tabs,
        // then one large card per episode. epFocus: 0 the page's own controls, 1 the season tabs, 2 the episodes.
        private static final float EP_TOP = 1120, EP_ROW_H = 288, EP_CARD_H = 264;
        private final Paint epTitle, epMeta;
        private SortedMap<Integer, List<IptvProgress>> seasons;
        private final List<Integer> seasonKeys = new ArrayList<>();
        private final Map<Integer, List<IptvProgress>> visibleCache = new HashMap<>();
        // TMDB's episodes for seasons already asked about, by season number then episode number;
        // a season is fetched once, so tabbing back and forth never asks again.
        private final Map<Integer, Map<Integer, Tmdb.Episode>> tmdbSeasons = new HashMap<>();
        private final Set<Integer> tmdbAsked = new HashSet<>();
        private final Map<Long, StaticLayout> epOverviews = new HashMap<>();
        private boolean[] seasonWatched = new boolean[0];   // #195: per-season finished marks for the tabs, re-read on load/resume, never per frame
        private boolean episodesFailed;
        private boolean episodesUpdating;   // #198: fresh fetch in flight behind the stored list
        private String episodesNote;        // #198: small honest note (update failed, saved list shown)
        private int epLoadGen;              // #198: leaving the page ignores a late landing
        private int epSeason, epSel, epFocus;
        private float epFromY, epToY;
        private long epAt;
        private String cast = "";
        private int sel, personIndex=-1;
        private boolean handoff;
        private IptvProgress warmEpisode() {
            if (!t.isSeries()) return null;
            if (playFocused()) {
                IptvProgress parent = new IptvProgress(t.iptvScope, t.type, t.id, 0, t.title, t.extension, t.poster());
                IptvProgress unfinished = IptvProgress.unfinishedEpisode(act, parent);
                if (unfinished != null) return unfinished;
                if (seasons == null) return null;
                return IptvProgress.startingEpisode(seasons, IptvProgress.lastEpisode(act, t.iptvScope, t.id),
                        ep -> !Access.hidden(act, Access.title(ep.scope, "episode", ep.id)));
            }
            if (seasons == null || epFocus != 2) return null;
            List<IptvProgress> episodes = currentEpisodes();
            return epSel >= 0 && epSel < episodes.size() ? episodes.get(epSel) : null;
        }

        private boolean playFocused() { return epFocus == 0 && personIndex < 0 && sel == B_PLAY; }
        private final Runnable guideTick=()->{
            if(actVisible())new Thread(this::reloadGuide,"channel-guide").start();
        };
        private boolean actVisible(){return act!=null && act.inFront() && isAttachedToWindow();}
        private void reloadGuide(){
            if(!Iptv.LIVE.equals(t.type) || !Access.permitted(act,"guide"))return;
            try{
                Iptv db=Iptv.get(act);if(!db.account.scope.equals(t.iptvScope))return;
                db.guide.annotate(db,t,System.currentTimeMillis());
                post(() -> { if (actVisible()) { story = null; invalidate(); } });
                db.guide.refresh(db);
                db.guide.loadChannel(db,t);
                db.guide.annotate(db,t,System.currentTimeMillis());
            }catch(java.io.IOException ignored){}
            post(()->{if(actVisible()){story=null;invalidate();removeCallbacks(guideTick);postDelayed(guideTick,60000);}});
        }
        @Override protected void onDetachedFromWindow(){epLoadGen++;removeCallbacks(guideTick);super.onDetachedFromWindow();}
        private final Runnable imageChanged=this::postInvalidate;
        private final Paint gradient=new Paint();
        private boolean listed, returningSeries;
        private boolean okPending, longFired;   // a held OK on a button: short press vs the item menu (#65)
        private StaticLayout story;
        Page(TitleActivity act, Catalog.Title t) {
            super(act);
            this.act = act;
            this.t = t;
            k = act.getResources().getDisplayMetrics().widthPixels / 1920f;
            stage = new ArtStage(this);
            NoirKit nk = new NoirKit(act,k);
            refreshList();
            title = shade(nk.inter(88, 700, 0, Color.WHITE));
            scrim.setShader(new android.graphics.LinearGradient(0,0,0,1000*k,
                new int[]{0x100B0B0E,0x2A0B0B0E,0xDE0B0B0E,0xFF0B0B0E},new float[]{0,.30f,.56f,1},android.graphics.Shader.TileMode.CLAMP));
            meta = nk.inter(24, 500, 0, Color.WHITE);
            body = nk.inter(30, 400, 0, Color.WHITE);
            label = nk.inter(24, 400, 0, Frost.MUTE);
            btn = nk.inter(24, 500, 0, Color.WHITE);
            epTitle = nk.inter(32, 700, 0, Color.WHITE);
            epMeta = nk.inter(24, 500, 0, 0xCCFFFFFF);
            gradient.setShader(new android.graphics.LinearGradient(0,0,1800*k,900*k,0xff283c55,0xff101019,android.graphics.Shader.TileMode.CLAMP));
            String art = Artwork.fullBleed(t.backdropLarge(), t.poster());   // #107: full-screen stage art, never a stretched thumbnail
            stage.show(art);
            new Thread(this::load, "title").start();
        }

        private Paint shade(Paint p) {
            p.setShadowLayer(4 * k, 0, 1 * k, 0x8C000000);
            return p;
        }

        /** #116: this page's focus, in the app's gold double frame (DoubleFrameDrawable's geometry), over a warm dark fill — the player pills' language, not the old lilac stroke on white. */
        private void focusFrame(Canvas c, RectF r, float rad) {
            float inset = 3.5f * k;
            controlPaint.setStyle(Paint.Style.STROKE);
            controlPaint.setColor(NoirKit.GOLD);
            controlPaint.setStrokeWidth(Math.max(1f, 1.6f * k));
            c.drawRoundRect(r, rad, rad, controlPaint);
            controlPaint.setColor(NoirKit.GOLD_LIGHT);
            controlPaint.setStrokeWidth(Math.max(1f, 1f * k));
            c.drawRoundRect(r.left + inset, r.top + inset, r.right - inset, r.bottom - inset,
                    Math.max(1f, rad - inset), Math.max(1f, rad - inset), controlPaint);
            controlPaint.setStyle(Paint.Style.FILL);
        }

        /** #116: the bronze outline an unfocused button carries in NoirKit.button, so its edge reads over bright art. */
        private void buttonOutline(Canvas c, RectF r, float rad) {
            controlPaint.setStyle(Paint.Style.STROKE);
            controlPaint.setColor(NoirKit.CAPTION);
            controlPaint.setStrokeWidth(Math.max(1f, 1f * k));
            c.drawRoundRect(r, rad, rad, controlPaint);
            controlPaint.setStyle(Paint.Style.FILL);
        }

        private void load() {
            reloadGuide();
            Catalog.details(getContext(),t);
            post(() -> {
                cast = t.cast;
                story = null;
                String art = Artwork.fullBleed(t.backdropLarge(), t.poster());   // #107
                stage.show(art);
                invalidate();
            });
            if (t.isSeries()) loadEpisodes();
        }

        /**
         * #198: opening a series updates its episodes. The stored list shows
         * immediately (no blank wait), a fresh provider fetch runs behind it
         * on every open (the owner's per-title-on-open exception; library
         * refresh stays manual), and the merged list lands in place keeping
         * season tab, focused episode and focus zone. Toast only when the
         * count grew; a failed fetch keeps the stored list with a small note.
         */
        private void loadEpisodes() {
            if (!EpisodeOpenUpdate.shouldFetchOnOpen(t.isSeries())) return;
            IptvAccount a = IptvAccount.get(getContext());
            if (a == null) {
                episodesFailed = true;
                post(this::invalidate);
                return;
            }
            IptvProgress parent = new IptvProgress(t.iptvScope, t.type, t.id, 0, t.title, t.extension, t.poster());
            parent.category = t.iptvGroup;
            parent.rating = t.rating;
            String hero = t.backdropLarge();
            parent.backdrop = hero == null ? "" : hero;
            IptvPlayback.snapshotSaverArt(parent, t);   // #105: episodes built from this parent inherit the series' known art
            final int gen = ++epLoadGen;
            // Phase 1: stored episodes right away.
            EpisodeStore.Stored stored = EpisodeStore.read(getContext(), a.scope, t.id);
            final SortedMap<Integer, List<IptvProgress>> saved =
                    stored == null ? null : stored.seasons;
            if (saved != null && !saved.isEmpty()) post(() -> {
                if (gen != epLoadGen || !isAttachedToWindow()) return;
                seasons = saved;
                episodesFailed = false;
                episodesUpdating = true;
                seasonKeys.clear(); seasonKeys.addAll(saved.keySet());
                visibleCache.clear(); epOverviews.clear();
                refreshWatchMarks();
                selectLastEpisode();
                ensureTmdbSeason();
                openOnEpisodes();
                act.focusWarmup();
                invalidate();
            });
            // Phase 2: fresh fetch on every open, merged over stored by the loader.
            SortedMap<Integer, List<IptvProgress>> loaded = null;
            boolean failed = false;
            try {
                loaded = IptvPlayback.loadEpisodes(getContext(), a, parent, true);
                if (loaded == null) failed = true;
            } catch (Exception e) {
                failed = true;
            }
            final SortedMap<Integer, List<IptvProgress>> got = loaded;
            final boolean bad = failed;
            post(() -> {
                if (gen != epLoadGen || !isAttachedToWindow()) return;   // left the page: ignore landing
                if (a != IptvAccount.get(getContext())) return;           // account switched mid-fetch
                episodesUpdating = false;
                if (bad || got == null || got.isEmpty()) {
                    if (seasons == null || seasons.isEmpty()) {
                        seasons = got;
                        episodesFailed = bad;
                        seasonKeys.clear();
                        if (got != null) seasonKeys.addAll(got.keySet());
                    } else {
                        episodesNote = "Couldn't update episodes — showing saved list.";
                    }
                    invalidate();
                    return;
                }
                boolean grew = EpisodeOpenUpdate.countChanged(seasons, got);
                int seasonNumber = currentSeasonNumber();
                List<IptvProgress> focused = currentEpisodes();
                int focusedId = epSel >= 0 && epSel < focused.size() ? focused.get(epSel).id : -1;
                boolean firstLanding = seasons == null || seasons.isEmpty();
                seasons = got;
                episodesFailed = false;
                episodesNote = null;
                seasonKeys.clear(); seasonKeys.addAll(got.keySet());
                visibleCache.clear(); epOverviews.clear();
                epSeason = EpisodeOpenUpdate.restoreSeason(seasonKeys, seasonNumber, epSeason);
                epSel = EpisodeOpenUpdate.restoreSelection(currentEpisodes(), focusedId, epSel);
                refreshWatchMarks();
                if (firstLanding) { selectLastEpisode(); openOnEpisodes(); }
                ensureTmdbSeason();
                act.focusWarmup();
                invalidate();
                if (grew) Toast.makeText(act, L10n.t("Episodes updated: "
                        + EpisodeOpenUpdate.count(got) + " episodes."), Toast.LENGTH_LONG).show();
            });
        }

        /**
         * A series page opens on its episodes: once the list is in, the page glides down to the
         * section and the episode last left off takes the focus — no extra click to reach it.
         * The story, cast and buttons stay one Up-press away (episodes, then tabs, then the page).
         * When the load failed or no season has a playable episode, the page stays at the top,
         * exactly as it did before.
         */
        private void openOnEpisodes() {
            if (episodesFailed || seasonKeys.isEmpty()) return;
            int[] counts = new int[seasonKeys.size()];
            for (int i = 0; i < counts.length; i++) counts[i] = visibleEpisodes(seasonKeys.get(i)).size();
            int season = EpisodeCard.firstPresentedSeason(counts, epSeason);
            if (season < 0) return;
            if (season != epSeason) {
                epSeason = season;
                epSel = 0;
                ensureTmdbSeason();
            }
            epSel = Math.min(Math.max(epSel, 0), currentEpisodes().size() - 1);
            personIndex = -1;
            epFocus = 2;
            ensureEpVisible(epRowTop(epSel), epRowTop(epSel) + EP_CARD_H);
        }

        /** Opens the section where the viewer left off: the season and episode last played. */
        private void selectLastEpisode() {
            IptvProgress last = IptvProgress.lastEpisode(act, t.iptvScope, t.id);
            if (last == null) return;
            for (int i = 0; i < seasonKeys.size(); i++) {
                List<IptvProgress> eps = visibleEpisodes(seasonKeys.get(i));
                for (int j = 0; j < eps.size(); j++) if (eps.get(j).id == last.id) {
                    epSeason = i;
                    epSel = j;
                    return;
                }
            }
        }

        private boolean hasEpisodes() {
            return t.isSeries() && seasons != null && !seasonKeys.isEmpty();
        }

        /** A season's episodes with the hidden ones left out, as the player's picker also leaves them out. */
        private List<IptvProgress> visibleEpisodes(int season) {
            List<IptvProgress> cached = visibleCache.get(season);
            if (cached != null) return cached;
            List<IptvProgress> out = new ArrayList<>();
            List<IptvProgress> all = seasons == null ? null : seasons.get(season);
            if (all != null) for (IptvProgress ep : all)
                if (!Access.hidden(act, Access.title(ep.scope, "episode", ep.id))) out.add(ep);
            visibleCache.put(season, out);
            return out;
        }

        private List<IptvProgress> currentEpisodes() {
            return seasonKeys.isEmpty() ? new ArrayList<>() : visibleEpisodes(seasonKeys.get(Math.min(epSeason, seasonKeys.size() - 1)));
        }

        private int currentSeasonNumber() {
            return seasonKeys.isEmpty() ? -1 : seasonKeys.get(Math.min(epSeason, seasonKeys.size() - 1));
        }

        /**
         * Asks TMDB once for the chosen season's episodes (their stills, stories, scores and dates),
         * in the background; the cards gain them as they land. No saved TMDB connection, no match
         * for the series, or a failed fetch simply leaves the cards as the provider made them.
         */
        private void ensureTmdbSeason() {
            final int season = currentSeasonNumber();
            if (season < 0 || !tmdbAsked.add(season)) return;
            final Context ctx = getContext();
            new Thread(() -> {
                Map<Integer, Tmdb.Episode> data = null;
                // Persisted after first load (R6), same staleness rule as the episode
                // list itself; a stale copy is served if the refetch fails.
                EpisodeStore.StoredSeason stored =
                        EpisodeStore.readTmdbSeason(ctx, t.iptvScope, t.id, season);
                if (stored != null && !stored.stale) {
                    data = stored.episodes;
                } else {
                    try {
                        String token = Tmdb.token(ctx);
                        if (!token.isEmpty()) {
                            int id = t.tmdbId;
                            if (id <= 0) id = Tmdb.resolveId(ctx, token, t);
                            if (id > 0) data = Tmdb.season(ctx, token, id, season);
                        }
                    } catch (Exception ignored) {}
                    if (data != null && !data.isEmpty())
                        EpisodeStore.saveTmdbSeason(ctx, t.iptvScope, t.id, season, data);
                    else if (stored != null) data = stored.episodes;
                }
                final Map<Integer, Tmdb.Episode> got = data;
                if (got != null && !got.isEmpty()) post(() -> {
                    tmdbSeasons.put(season, got);
                    epOverviews.clear();
                    invalidate();
                });
            }, "tmdb-season").start();
        }

        /** TMDB's word on one of the chosen season's episodes, or null when it has none. */
        private Tmdb.Episode tmdbEpisode(IptvProgress ep) {
            return EpisodeCard.match(tmdbSeasons.get(currentSeasonNumber()), ep.episodeNumber);
        }

        private void refreshList() {
            Library.Entry entry = Library.get(act,t);
            returningSeries = t.isSeries() && IptvProgress.lastEpisode(act,t.iptvScope,t.id) != null;
            listed = entry != null && entry.status == Library.WANT;
            refreshWatchMarks();   // #195: a finish elsewhere marks its season here on return
            invalidate();
        }

        /** The season tabs' watched marks (#195): each season's visible episodes' saved records, guest-denied ones silent. */
        private void refreshWatchMarks() {
            if (seasons == null || seasonKeys.isEmpty()) { seasonWatched = new boolean[0]; return; }
            boolean[] marks = new boolean[seasonKeys.size()];
            for (int i = 0; i < seasonKeys.size(); i++) {
                List<IptvProgress> saved = new ArrayList<>();
                for (IptvProgress ep : visibleEpisodes(seasonKeys.get(i))) saved.add(IptvProgress.stored(act, ep));
                marks[i] = EpisodeCard.anyWatched(saved, p -> IptvProgress.kidsDenied(act, p));
            }
            seasonWatched = marks;
        }

        /** Button kinds in display order (#39 kids watch list, #42 remind me ride the same row). */
        private int[] buttonKinds() {
            java.util.List<Integer> kinds = new java.util.ArrayList<>();
            kinds.add(B_PLAY); kinds.add(B_LIST);
            if (t.isSeries() || Iptv.LIVE.equals(t.type) && !Access.hidden(act,"guide")) kinds.add(B_GUIDE);
            if (t.isSeries()) kinds.add(B_REFRESH_EP);   // #196: fetch this show's episodes now
            kinds.add(B_RESTRICT);
            if (!GuestMode.enabled(act) && t.id > 0 && t.iptvScope != null) kinds.add(B_KIDS);
            if (remindApplicable()) kinds.add(B_REMIND);
            int[] out = new int[kinds.size()];
            for (int i = 0; i < out.length; i++) out[i] = kinds.get(i);
            return out;
        }
        private int buttonKind(int b) { int[] kinds = buttonKinds(); return b < kinds.length ? kinds[b] : B_RESTRICT; }
        private boolean remindApplicable() {
            if (Iptv.LIVE.equals(t.type) || t.iptvScope == null) return false;
            long now = System.currentTimeMillis();
            return t.releaseMs > now || t.availability == Catalog.Availability.NO_MATCH || t.availability == Catalog.Availability.UNKNOWN;
        }
        private String buttonText(int b) {
            int kind = buttonKind(b);
            if (kind == B_PLAY) return t.isSeries() ? (returningSeries ? "Continue watching" : "Start watching") : Iptv.LIVE.equals(t.type) ? "Watch live" : "Play movie";
            if (kind == B_RESTRICT) return "Restrictions";
            if (kind == B_GUIDE) return t.isSeries() ? "Episodes" : "Guide";
            if (kind == B_REFRESH_EP) return "Refresh episodes";
            if (kind == B_KIDS) return GuestMode.watchContains(act,t.iptvScope,t.type,t.id) ? "✓ Guest watch list" : "Add to guest watch list";
            if (kind == B_REMIND) return Reminders.savedTitle(act,t.iptvScope,t) ? "✓ Reminder set" : "Remind me";
            return listed ? "✓ My List" : "+ My List";
        }

        private RectF buttonRect(int b) {
            float x = TEXT_L;
            for (int i = 0; i < b; i++) x += btnW(i) + 12;
            return new RectF(x * k, BTN_Y * k, (x + btnW(b)) * k, (BTN_Y + BTN_H) * k);
        }

        /** The one main button, in the jewel colour with an icon: Play, or Trailer when it isn't streaming anywhere. */
        private boolean main(int b) {
            return buttonKind(b) == B_PLAY;
        }

        private float btnW(int b) {
            return btn.measureText(buttonText(b)) / k + 64 + (main(b) ? 38 : 0);
        }

        @Override
        protected void onDraw(Canvas c) {
            Frost.frame(this);   // selections glide (Frost.plate)
            long now = SystemClock.uptimeMillis();
            String art = Artwork.fullBleed(t.backdropLarge(), t.poster());   // #107
            stage.show(art);
            if (Iptv.LIVE.equals(t.type) && !stage.readyToDraw(art)) {
                c.drawRect(0,0,getWidth(),getHeight(),gradient);
                RectF card=new RectF(80*k,75*k,450*k,315*k);
                controlPaint.setColor(0xff233044);c.drawRoundRect(card,20*k,20*k,controlPaint);
                int logoNeed=Math.round(338*k);   // #116: the card is 370*k wide with 32*k allowed to the logo; a fixed 360 decoded soft on a 4K set
                String logoUrl=t.posterSharp(logoNeed);
                Bitmap logo=logoUrl==null?null:ImageCache.get(logoUrl,imageChanged,null,logoNeed);
                if(logo!=null) {
                    float scale=Math.min((card.width()-32*k)/logo.getWidth(),(card.height()-32*k)/logo.getHeight());
                    float w=logo.getWidth()*scale/2,h=logo.getHeight()*scale/2;
                    c.drawBitmap(logo,null,new RectF(card.centerX()-w,card.centerY()-h,card.centerX()+w,card.centerY()+h),stage.bits());
                }
            } else stage.draw(c, now);
            c.drawRect(0,0,getWidth(),getHeight(),scrim);
            float scroll = Frost.glide(epFromY, epToY, now, epAt);   // the page glides up for the episodes
            c.save();
            c.translate(0, -scroll * k);
            float x = TEXT_L*k;
            float room = Math.min(getWidth()-2*x,1530*k);
            String fittedTitle = fit(t.title,title,room);
            c.drawText(fittedTitle,x,490*k,title);
            if (Favorites.isFavorite(act,t)) {   // the gold heart beside the title (#65)
                float hx = x + title.measureText(fittedTitle) + 26 * k;
                if (hx + 30 * k < x + room) Frost.heartGlyph(c, hx, 490 * k - 32 * k, 44 * k);
            }
            c.drawText(fit(metaLine(),meta,room),x,557*k,meta);
            String overview = t.onAir!=null ? "Now  "+t.onAir.title+(t.upNext==null?"":"   ·   Next  "+t.upNext.label()) : t.overview==null?"":t.overview;
            if (story == null) {
                story = StaticLayout.Builder.obtain(overview,0,overview.length(),new TextPaint(body),Math.round(room))
                        .setMaxLines(4).setEllipsize(TextUtils.TruncateAt.END).build();
            }
            c.save();
            c.translate(x,720*k);
            story.draw(c);
            c.restore();
            if (!t.people.isEmpty()) {
                drawCast(c,x);
            } else if (!cast.isEmpty()) {
                c.drawText(L10n.t("Cast"),x,935*k,label);
                c.drawText(fit(cast,body,room),x,987*k,body);
            }
            for (int b = 0; b <= lastButton(); b++) {
                RectF r = buttonRect(b);
                boolean on = personIndex<0 && sel == b;
                controlPaint.setColor(on ? 0xFF262019 : 0xDC151210);   // #116: the player pills' warm dark, focused or not
                c.drawRoundRect(r,14*k,14*k,controlPaint);
                if (on) focusFrame(c, r, 14*k);
                else buttonOutline(c, r, 14*k);
                btn.setColor(on ? NoirKit.GOLD_LIGHT : Color.WHITE);
                String text = (buttonKind(b) == B_PLAY ? "▶  " : "") + buttonText(b);
                c.drawText(text,r.centerX()-btn.measureText(text)/2,r.centerY()+btn.getTextSize()*.34f,btn);
            }
            drawEpisodes(c, x, room, scroll);
            c.restore();
            if (stage.moving(now) || now - epAt < Frost.GLIDE_MS) postInvalidateOnAnimation();
        }

        /** The episodes section: "Episodes", the season tabs, then one large card per episode of the chosen season. */
        private void drawEpisodes(Canvas c, float x, float room, float scroll) {
            if (!t.isSeries()) return;
            float right = x + room;
            c.drawText(L10n.t("Episodes"), x, (EP_TOP + 36) * k, label);
            String epStatus = episodesUpdating ? L10n.t("Updating episodes…")
                    : episodesNote == null ? null : L10n.t(episodesNote);
            if (epStatus != null)
                c.drawText(epStatus, x + label.measureText(L10n.t("Episodes")) + 28 * k, (EP_TOP + 36) * k, label);
            if (seasons == null) {
                c.drawText(episodesFailed ? L10n.t("Could not load episodes.") : L10n.t("Loading episodes…"), x, (EP_TOP + 96) * k, body);
                return;
            }
            if (seasonKeys.isEmpty()) {
                c.drawText(L10n.t("This provider lists no playable episodes."), x, (EP_TOP + 96) * k, body);
                return;
            }
            float tx = TEXT_L;
            for (int i = 0; i < seasonKeys.size(); i++) {
                String name = L10n.t("Season") + " " + seasonKeys.get(i)
                        + (i < seasonWatched.length && seasonWatched[i] ? " ✓" : "");   // #195: a finished episode in this season
                float w = btn.measureText(name) / k + 48;
                if (tx * k >= x + room) break;   // #189 perf: tabs past the right edge were measured and drawn (invisibly) every frame; tx only grows
                RectF r = new RectF(tx * k, (EP_TOP + 58) * k, (tx + w) * k, (EP_TOP + 114) * k);
                boolean on = epFocus == 1 && epSeason == i, chosen = epSeason == i;
                controlPaint.setColor(on ? 0xFF262019 : chosen ? NoirKit.LINE : 0xDC151210);   // #116
                c.drawRoundRect(r, 12 * k, 12 * k, controlPaint);
                if (on) focusFrame(c, r, 12*k);
                else if (!chosen) buttonOutline(c, r, 12*k);
                btn.setColor(on ? NoirKit.GOLD_LIGHT : Color.WHITE);
                c.drawText(name, r.centerX() - btn.measureText(name) / 2, r.centerY() + btn.getTextSize() * .34f, btn);
                tx += w + 12;
            }
            List<IptvProgress> eps = currentEpisodes();
            if (eps.isEmpty())   // #108: a season whose episodes are all hidden/removed said nothing — the tabs floated over a blank
                c.drawText(L10n.t("No episodes in this season."), x, (EP_TOP + 200) * k, body);
            // #189 perf: only the cards in (or beside) the viewport are painted — each card
            // parses its saved-position record and looks up its still, so a whole long season
            // was that much work per frame, on screen and off alike. Off-window cards drew
            // nothing visible, so the pixels are unchanged.
            int[] win = EpisodeCard.visibleWindow(EP_TOP + 140, EP_ROW_H, EP_CARD_H, eps.size(), scroll, getHeight() / k);
            float y = EP_TOP + 140 + win[0] * EP_ROW_H;
            for (int i = win[0]; i < win[1]; i++) {
                drawEpisodeCard(c, eps.get(i), x, y, right, epFocus == 2 && epSel == i);
                y += EP_ROW_H;
            }
        }

        /**
         * One large episode card: a big 16:9 still (408 x 229) on the left; on the right the
         * episode's heading, its facts in one line, and up to three lines of its story. TMDB
         * fills in what it knows; without it the card keeps the provider's still and name.
         */
        private void drawEpisodeCard(Canvas c, IptvProgress ep, float x, float y, float right, boolean on) {
            Tmdb.Episode info = tmdbEpisode(ep);
            RectF r = new RectF(x, y * k, right, (y + EP_CARD_H) * k);
            controlPaint.setColor(on ? 0xFF262019 : 0xB3151210);   // #116: warm dark either way; the words stay white now
            c.drawRoundRect(r, 16 * k, 16 * k, controlPaint);
            if (on) focusFrame(c, r, 16*k);
            RectF stillRect = new RectF(x + 16 * k, (y + 16) * k, x + 424 * k, (y + 245) * k);
            String stillUrl = EpisodeCard.bestStill(info == null ? null : info.still, ep.art, t.poster());
            // #107: the still at the card's own width (a stored w500 still was soft in the focused 440-wide card on large TVs)
            Bitmap still = stillUrl.isEmpty() ? null : ImageCache.get(Artwork.sharpen(stillUrl, Math.round(440 * k)), imageChanged, null, Math.round(440 * k));
            if (still != null) drawThumb(c, still, stillRect);
            else {
                controlPaint.setColor(on ? NoirKit.PANEL : NoirKit.LINE);   // #116: the warm panel, not neutral gray
                c.drawRoundRect(stillRect, 10 * k, 10 * k, controlPaint);
            }
            float textX = x + 452 * k, textRight = right - 28 * k;
            epTitle.setColor(Color.WHITE);
            c.drawText(fit(EpisodeCard.displayTitle(ep.name, currentSeasonNumber(), ep.episodeNumber,
                    info == null ? null : info.name, t.title), epTitle, textRight - textX), textX, (y + 54) * k, epTitle);
            IptvProgress saved = IptvProgress.stored(act, ep);
            // #195: the card's watched/resume state — guest-denied records stay silent, as on the shelves.
            EpisodeCard.Watch watch = EpisodeCard.watchOf(saved, IptvProgress.kidsDenied(act, saved));
            if (watch == EpisodeCard.Watch.WATCHED) {
                // A gold check badge on the still (#195): visible at TV distance, not a tint in a text line.
                RectF badge = new RectF(stillRect.left + 12 * k, stillRect.top + 12 * k,
                        stillRect.left + 64 * k, stillRect.top + 64 * k);
                controlPaint.setColor(NoirKit.GOLD);
                c.drawRoundRect(badge, 14 * k, 14 * k, controlPaint);
                controlPaint.setStyle(Paint.Style.STROKE);
                controlPaint.setColor(0xFF151210);
                controlPaint.setStrokeWidth(Math.max(2f, 5 * k));
                controlPaint.setStrokeCap(Paint.Cap.ROUND);
                android.graphics.Path tick = new android.graphics.Path();
                tick.moveTo(badge.left + 14 * k, badge.centerY());
                tick.lineTo(badge.centerX() - 4 * k, badge.centerY() + 12 * k);
                tick.lineTo(badge.right - 13 * k, badge.top + 15 * k);
                c.drawPath(tick, controlPaint);
                controlPaint.setStyle(Paint.Style.FILL);
                controlPaint.setStrokeCap(Paint.Cap.BUTT);
            }
            epMeta.setColor(0xCCFFFFFF);
            c.drawText(fit(episodeMetaLine(info, ep, saved, watch), epMeta, textRight - textX), textX, (y + 98) * k, epMeta);
            if (info != null && !info.overview.isEmpty()) {
                StaticLayout layout = episodeOverview(ep, info.overview, Math.round(textRight - textX), on);
                c.save();
                c.translate(textX, (y + 118) * k);
                layout.draw(c);
                c.restore();
            }
            if (watch == EpisodeCard.Watch.RESUME) {
                float frac = EpisodeCard.resumeFraction(saved);
                float bx = x + 16 * k, bw = right - 16 * k - bx;
                controlPaint.setColor(0x55FFFFFF);
                c.drawRoundRect(bx, (y + EP_CARD_H - 12) * k, bx + bw, (y + EP_CARD_H - 7) * k, 2.5f * k, 2.5f * k, controlPaint);
                controlPaint.setColor(NoirKit.GOLD);   // #195: NoirKit gold, readable focused or not (was lilac / near-black)
                c.drawRoundRect(bx, (y + EP_CARD_H - 12) * k, bx + bw * frac, (y + EP_CARD_H - 7) * k, 2.5f * k, 2.5f * k, controlPaint);
            }
        }

        /** The card's facts in one line: TMDB's score, the episode's length and air date, then where the viewer left it (#195: only for a guest-visible record). */
        private String episodeMetaLine(Tmdb.Episode info, IptvProgress ep, IptvProgress saved, EpisodeCard.Watch watch) {
            List<String> m = new ArrayList<>();
            if (info != null && info.rating > 0) m.add("★ " + String.format(Locale.US, "%.1f", info.rating));
            if (info != null && info.runtime > 0) m.add(info.runtime + L10n.t(" min"));
            if (info != null) {
                String date = EpisodeCard.formatAirDate(info.airDate);
                if (!date.isEmpty()) m.add(date);
            }
            if (watch == EpisodeCard.Watch.WATCHED) m.add(L10n.t("Watched"));
            else if (watch == EpisodeCard.Watch.RESUME)
                m.add(L10n.t("Resume") + " · " + Math.max(1, saved.position / 60000) + L10n.t(" min in"));
            if (m.isEmpty() && ep.episodeNumber > 0) m.add(L10n.t("Episode") + " " + ep.episodeNumber);
            return TextUtils.join(" · ", m);
        }

        /** An episode's story as a laid-out block of at most three lines, built once per episode and focus colour. */
        private StaticLayout episodeOverview(IptvProgress ep, String text, int width, boolean on) {
            long key = ep.id * 2L + (on ? 1 : 0);
            StaticLayout layout = epOverviews.get(key);
            if (layout == null) {
                TextPaint p = new TextPaint(body);
                p.setColor(0xE6FFFFFF);
                layout = StaticLayout.Builder.obtain(text, 0, text.length(), p, width)
                        .setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).build();
                epOverviews.put(key, layout);
            }
            return layout;
        }

        /** A still in its slot, centre-cropped to the slot's shape. */
        private void drawThumb(Canvas c, Bitmap b, RectF r) {
            float want = r.width() / r.height(), have = b.getWidth() / (float) b.getHeight();
            android.graphics.Rect from;
            if (have > want) {
                int w = Math.round(b.getHeight() * want), x0 = (b.getWidth() - w) / 2;
                from = new android.graphics.Rect(x0, 0, x0 + w, b.getHeight());
            } else {
                int h = Math.round(b.getWidth() / want), y0 = Math.round((b.getHeight() - h) * 0.2f);
                from = new android.graphics.Rect(0, y0, b.getWidth(), y0 + h);
            }
            android.graphics.Path mask = new android.graphics.Path();
            mask.addRoundRect(r, 8 * k, 8 * k, android.graphics.Path.Direction.CW);
            c.save();
            c.clipPath(mask);
            c.drawBitmap(b, from, r, stage.bits());
            c.restore();
        }

        private void drawCast(Canvas c,float x) {
            c.drawText("Cast and crew",x,906*k,label);
            List<Services.Person> people = t.people;
            for (int i=0; i<Math.min(8,people.size()); i++) {
                Services.Person person = people.get(i);
                float left = x + i*195*k, center = left+42*k;
                if(personIndex==i) {   // #116: gold double frame on the warm panel, as everywhere else
                    RectF cell=new RectF(left-6*k,912*k,left+184*k,1056*k);
                    controlPaint.setColor(NoirKit.PANEL);
                    c.drawRoundRect(cell,12*k,12*k,controlPaint);
                    focusFrame(c, cell, 12*k);
                }
                Bitmap face = person.photo == null ? null : ImageCache.get(person.photo,this::postInvalidate,null,Math.round(84*k));
                controlPaint.setColor(NoirKit.LINE);
                c.drawCircle(center,967*k,42*k,controlPaint);
                if (face != null) {
                    int side = Math.min(face.getWidth(),face.getHeight());
                    int sx=(face.getWidth()-side)/2, sy=(face.getHeight()-side)/4;
                    android.graphics.Path mask = new android.graphics.Path();
                    mask.addCircle(center,967*k,42*k,android.graphics.Path.Direction.CW);
                    c.save();
                    c.clipPath(mask);
                    c.drawBitmap(face,new android.graphics.Rect(sx,sy,sx+side,sy+side),
                            new RectF(left,925*k,left+84*k,1009*k),stage.bits());
                    c.restore();
                } else if (!person.name.isEmpty()) {
                    c.drawText(person.name.substring(0,person.name.offsetByCodePoints(0,1)),center-8*k,976*k,body);
                }
                c.drawText(fit(person.name,label,182*k),left,1045*k,label);
            }
        }

        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            if(e.getY()<900*k || e.getY()>1060*k || e.getX()<TEXT_L*k)return super.onTouchEvent(e);
            int i=(int)((e.getX()/k-TEXT_L)/195);
            if(i>=Math.min(8,t.people.size()))return super.onTouchEvent(e);
            if(e.getAction()==android.view.MotionEvent.ACTION_UP){personIndex=i;selectPerson();invalidate();}
            return true;
        }
        private void selectPerson(){
            Services.Person person=t.people.get(personIndex);
            act.startActivity(new Intent(act,DiscoverActivity.class).putExtra(DiscoverActivity.EXTRA_QUERY,person.name)
                    .putExtra("person",true).putExtra("personId",person.id));
        }
        private String metaLine() {
            List<String> m = new ArrayList<>();
            m.add(Iptv.LIVE.equals(t.type) ? "Live TV" : t.isSeries() ? "Series" : "Movie");
            if (t.year > 0) m.add(String.valueOf(t.year));
            if (!t.genres.isEmpty()) m.add(t.genres.replace(",", " ·"));
            if (t.runtime > 0) m.add(t.runtime >= 60 ? t.runtime / 60 + " h " + t.runtime % 60 + L10n.t(" min") : t.runtime + L10n.t(" min"));
            if (t.rating > 0) m.add("★ " + String.format(Locale.US, "%.1f", t.rating));
            if (t.tomato >= 0) m.add(L10n.t("Rotten Tomatoes ") + t.tomato + "%");
            return TextUtils.join(" · ", m);
        }

        /** Where else it streams, as a row of app marks above the buttons; choosing one changes what Play opens. */
        private static String fit(String s, Paint p, float room) {
            return TextUtils.ellipsize(s, new TextPaint(p), room, TextUtils.TruncateAt.END).toString();
        }

        @Override
        public boolean onKeyDown(int code, KeyEvent e) {
            if (epFocus > 0) {
                if (episodeKey(code, e)) {
                    act.focusWarmup();
                    invalidate();
                    return true;
                }
                return super.onKeyDown(code, e);
            }
            if (code == KeyEvent.KEYCODE_DPAD_DOWN && personIndex < 0 && t.people.isEmpty() && hasEpisodes()) enterEpisodes();
            else if (code==KeyEvent.KEYCODE_DPAD_DOWN && !t.people.isEmpty()) personIndex=Math.max(0,personIndex);
            else if(personIndex>=0) {
                if(code==KeyEvent.KEYCODE_DPAD_DOWN && hasEpisodes()) enterEpisodes();
                else if(code==KeyEvent.KEYCODE_DPAD_UP) personIndex=-1;
                else if(code==KeyEvent.KEYCODE_DPAD_LEFT) personIndex=Math.max(0,personIndex-1);
                else if(code==KeyEvent.KEYCODE_DPAD_RIGHT)personIndex=Math.min(Math.min(8,t.people.size())-1,personIndex+1);
                else if(code==KeyEvent.KEYCODE_BACK) personIndex=-1;   // #126: Back from the cast steps back to the buttons; it never finishes the page from inside a section
                else if(code==KeyEvent.KEYCODE_DPAD_CENTER || code==KeyEvent.KEYCODE_ENTER || code==KeyEvent.KEYCODE_NUMPAD_ENTER){
                    if(e.getRepeatCount()==0)selectPerson();
                }else return super.onKeyDown(code,e);
            }else if (code == KeyEvent.KEYCODE_DPAD_LEFT) sel = Math.max(0,sel-1);
            else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) sel = Math.min(lastButton(),sel+1);
            else if (isSelectKey(code)) {
                // A short OK presses on release now, so a long OK can open the item menu
                // (#65) instead; begin tracking and let onKeyUp tell the two apart.
                if (e.getRepeatCount() == 0) { okPending = true; longFired = false; e.startTracking(); }
            }
            else return super.onKeyDown(code,e);
            act.focusWarmup();
            invalidate();
            return true;
        }

        private static boolean isSelectKey(int code) {
            return code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                    || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
        }

        /**
         * Long OK on the page's own controls opens the item menu (.33, #65): Play (the Play
         * button's own route), the favorite toggle, and the item lock (#56) behind the
         * pattern. Inside the episodes section or on a cast face a long press stays as it
         * was — the menu belongs to the title, not to an episode. Back dismisses.
         */
        @Override public boolean onKeyLongPress(int code, KeyEvent e) {
            if (okPending && isSelectKey(code) && epFocus == 0 && personIndex < 0
                    && Favorites.eligible(t)) {
                okPending = false;
                longFired = true;
                itemActions();
                return true;
            }
            return super.onKeyLongPress(code, e);
        }

        @Override public boolean onKeyUp(int code, KeyEvent e) {
            if (!isSelectKey(code) || !okPending) return super.onKeyUp(code, e);
            boolean fire = !longFired && !e.isCanceled() && epFocus == 0 && personIndex < 0;
            okPending = false;
            longFired = false;
            if (fire) {
                press();
                act.focusWarmup();
                invalidate();
            }
            return true;
        }

        private void itemActions() {
            List<Favorites.Action> actions = Favorites.menuActions(
                    Favorites.isFavorite(act, t), Access.itemLocked(act, t));
            String[] names = new String[actions.size()];
            for (int i = 0; i < actions.size(); i++) names[i] = Favorites.menuLabel(actions.get(i));
            Access.dialog(act).setTitle(t.title).setItems(names, (dialog, i) -> {
                Favorites.Action what = actions.get(i);
                if (what == Favorites.Action.PLAY) {
                    handoff = true;
                    IptvPlayback.open(act, t);
                } else if (what == Favorites.Action.LOCK || what == Favorites.Action.UNLOCK)
                    Access.toggleItemLock(act, t, () -> {
                        Toast.makeText(act,
                                Access.itemLocked(act, t) ? "Locked." : "Unlocked.",
                                Toast.LENGTH_SHORT).show();
                        invalidate();
                    });
                else {
                    boolean now = Favorites.toggle(act, t);
                    Toast.makeText(act,
                            now ? "Added to favorites." : "Removed from favorites.",
                            Toast.LENGTH_SHORT).show();
                    refreshList();
                }
            }).show();
        }

        /** Into the episodes section: the page glides up and the season tabs take the focus. */
        private void enterEpisodes() {
            personIndex = -1;
            epFocus = 1;
            ensureTmdbSeason();
            ensureEpVisible(EP_TOP, EP_TOP + 130);
        }

        private void leaveEpisodes() {
            epFocus = 0;
            long now = SystemClock.uptimeMillis();
            epFromY = Frost.glide(epFromY, epToY, now, epAt);
            epToY = 0;
            epAt = now;
        }

        private float epRowTop(int i) {
            return EP_TOP + 140 + i * EP_ROW_H;
        }

        /** Glides the page just far enough that the given content span is on screen. */
        private void ensureEpVisible(float top, float bottom) {
            float target = epToY;
            if (top < target + 30) target = top - 30;
            if (bottom > target + 1080 - 24) target = bottom - 1080 + 24;
            float limit = Math.max(0, EP_TOP + 140 + currentEpisodes().size() * EP_ROW_H + 40 - 1080);
            target = Math.max(0, Math.min(target, limit));
            if (target != epToY) {
                long now = SystemClock.uptimeMillis();
                epFromY = Frost.glide(epFromY, epToY, now, epAt);
                epToY = target;
                epAt = now;
            }
        }

        /** The remote inside the episodes section: tabs choose the season, rows choose the episode. */
        private boolean episodeKey(int code, KeyEvent e) {
            List<IptvProgress> eps = currentEpisodes();
            if (code == KeyEvent.KEYCODE_BACK) {
                leaveEpisodes();
                return true;
            }
            if (epFocus == 1) {
                if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    if (epSeason > 0) { epSeason--; epSel = 0; ensureTmdbSeason(); }
                } else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (epSeason < seasonKeys.size() - 1) { epSeason++; epSel = 0; ensureTmdbSeason(); }
                } else if (code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                    if (!eps.isEmpty()) {
                        epFocus = 2;
                        epSel = Math.min(epSel, eps.size() - 1);
                        ensureEpVisible(epRowTop(epSel), epRowTop(epSel) + EP_CARD_H);
                    }
                } else if (code == KeyEvent.KEYCODE_DPAD_UP) leaveEpisodes();
                else return false;
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_UP) {
                if (epSel > 0) {
                    epSel--;
                    ensureEpVisible(epRowTop(epSel), epRowTop(epSel) + EP_CARD_H);
                } else {
                    epFocus = 1;
                    ensureEpVisible(EP_TOP, EP_TOP + 130);
                }
            } else if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (epSel < eps.size() - 1) {
                    epSel++;
                    ensureEpVisible(epRowTop(epSel), epRowTop(epSel) + EP_CARD_H);
                }
            } else if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                if (e.getRepeatCount() == 0 && epSel < eps.size()) {
                    handoff = true;
                    IptvPlayback.launch(act, eps.get(epSel), false);
                }
            } else if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                epFocus = 1;
                ensureEpVisible(EP_TOP, EP_TOP + 130);
            } else return false;
            return true;
        }

        private void press() {
            int kind = buttonKind(sel);
            if (kind == B_KIDS) {
                boolean in = GuestMode.watchContains(act,t.iptvScope,t.type,t.id);
                boolean ok = in ? GuestMode.watchRemove(act,t.iptvScope,t.type,t.id)
                        : GuestMode.watchAdd(act,t.iptvScope,t.type,t.id,t.iptvGroup,t.title);
                Toast.makeText(act, L10n.t(ok ? (in ? "Removed from the guest watch list." : "Added to the guest watch list.")
                        : "Could not change the guest watch list."), Toast.LENGTH_SHORT).show();
                invalidate(); return;
            }
            if (kind == B_REMIND) {
                Access.gate(act,() -> {
                    boolean set = Reminders.toggle(act,t.iptvScope,t);
                    Toast.makeText(act, L10n.t(set ? "Reminder set. Refresh data or reopen the app to check it."
                            : "Reminder removed."), Toast.LENGTH_LONG).show();
                    invalidate();
                },"launcher","list",t.type);
                return;
            }
            if (kind == B_REFRESH_EP) { refreshEpisodes(); return; }
            if (kind == B_PLAY) {
                handoff = true;
                if (Iptv.LIVE.equals(t.type)) act.releasePrime(true);
                IptvPlayback.open(act,t);
            }
            else if (kind == B_RESTRICT) Customize.content(act,t);
            else if (kind == B_GUIDE && t.isSeries()) {
                // Episodes live on this page now; the player's own picker is only the fallback
                // (still loading, or the section could not be built for this series).
                if (hasEpisodes()) enterEpisodes();
                else if (seasons == null && !episodesFailed) Toast.makeText(act, L10n.t("Loading episodes…"), Toast.LENGTH_SHORT).show();
                else IptvPlayback.open(act,t,true);
            }
            else if (kind == B_GUIDE) IptvPlayback.guide(act,t);
            else Access.gate(act,() -> {
                Library.Entry e = Library.get(act,t);
                Library.setStatus(act,t,e != null && e.status == Library.WANT ? Library.NONE : Library.WANT); refreshList();
            },"list");
        }

        /** #196: "Refresh episodes" — fetch this show's episode list from the provider now. */
        private void refreshEpisodes() {
            IptvAccount a = IptvAccount.get(getContext());
            if (a == null) return;
            Toast.makeText(act, L10n.t("Refreshing episodes…"), Toast.LENGTH_SHORT).show();
            IptvProgress parent = new IptvProgress(t.iptvScope, t.type, t.id, 0, t.title, t.extension, t.poster());
            parent.category = t.iptvGroup;
            parent.rating = t.rating;
            String hero = t.backdropLarge();
            parent.backdrop = hero == null ? "" : hero;
            IptvPlayback.snapshotSaverArt(parent, t);
            new Thread(() -> {
                SortedMap<Integer, List<IptvProgress>> loaded = null;
                try { loaded = IptvPlayback.loadEpisodes(getContext(), a, parent, true); }
                catch (Exception ignored) { }
                final SortedMap<Integer, List<IptvProgress>> got = loaded;
                post(() -> {
                    if (got == null || got.isEmpty()) {
                        Toast.makeText(act, L10n.t("Episodes could not be refreshed. Previous list kept."),
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    int before = 0, after = 0;
                    if (seasons != null) for (List<IptvProgress> eps : seasons.values()) before += eps.size();
                    for (List<IptvProgress> eps : got.values()) after += eps.size();
                    seasons = got;
                    episodesFailed = false;
                    seasonKeys.clear(); seasonKeys.addAll(got.keySet());
                    visibleCache.clear(); epOverviews.clear(); tmdbAsked.clear();
                    epSeason = Math.min(epSeason, Math.max(0, seasonKeys.size() - 1));
                    refreshWatchMarks(); ensureTmdbSeason(); invalidate();
                    Toast.makeText(act, L10n.t(after > before
                                    ? "Episodes updated: " + after + " episodes."
                                    : "Episodes up to date: " + after + " episodes."),
                            Toast.LENGTH_LONG).show();
                });
            }, "refresh-episodes").start();
        }

        private int lastButton() {
            return buttonKinds().length - 1;
        }
    }
}
