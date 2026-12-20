package com.nareshjagriya.tvtown;

import android.app.*;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.view.*;
import android.widget.*;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil;
import androidx.media3.ui.PlayerView;
import org.json.*;
import java.util.*;

@androidx.media3.common.util.UnstableApi
public final class IptvPlayback extends GuardActivity {
    static void open(Context c,Catalog.Title t) {
        open(c,t,false);
    }

    static void open(Context c, Catalog.Title t, boolean pickEpisodes) {
        IptvAccount active = IptvAccount.get(c);
        if (active == null || !active.scope.equals(t.iptvScope) || t.id <= 0) return;
        if(c instanceof GuardActivity && BrowsePlayer.same(t)){BrowsePlayer.full((GuardActivity)c);return;}
        BrowsePlayer.close();
        IptvProgress p = new IptvProgress(t.iptvScope,t.type,t.id,0,t.title,t.extension,t.poster());
        p.category = t.iptvGroup;
        p.rating = t.rating;
        p.backdrop = hero(t);
        snapshotSaverArt(p, t);   // #105: the title's already-resolved artwork, for the pause screensaver
        c.startActivity(new Intent(c,IptvPlayback.class).putExtra("item",p.json().toString())
                .putExtra("pickEpisodes",pickEpisodes));
    }

    /**
     * Snapshots a title's already-resolved artwork onto a playback record for the pause
     * screensaver (#105): the widescreen scene, wide/backdrop art and stored backdrop first,
     * posters last, plus the logo. Only addresses the title already holds — this fetches
     * nothing; the screensaver's bitmaps load through the usual image cache when it shows.
     * #107: each address is raised to its full-screen size here — wide art to w1280, posters
     * to w780 (the largest TMDB serves for each) — so a stored w342/w500 thumbnail is never
     * the piece that gets stretched full-screen; the sharpened address is a different cache
     * key, so no cached thumbnail can stand in for it.
     */
    static void snapshotSaverArt(IptvProgress p, Catalog.Title t) {
        if (p == null || t == null) return;
        p.saverArt.addAll(PauseSaver.collect(Artwork.wideFull(t.sceneArt), Artwork.wideFull(t.extraArt),
                Artwork.wideFull(t.backdropUrl), Artwork.posterFull(t.posterUrl),
                Artwork.posterFull(t.extraPoster), Artwork.posterFull(t.poster())));
        if (t.logoUrl != null && !t.logoUrl.isEmpty()) p.saverLogo = t.logoUrl;
    }

    /** The title's wide hero art (its backdrop, by the title page's own choice rules), or "" when it has none. */
    private static String hero(Catalog.Title t) {
        String wide = t.backdropLarge();
        return wide == null ? "" : wide;
    }

    static void launch(Context c,IptvProgress p,boolean startOver) {
        c.startActivity(new Intent(c,IptvPlayback.class).putExtra("item",p.json().toString()).putExtra("restart",startOver));
    }

    static void archive(Context c,Catalog.Title t,GuideData.Program p) {
        IptvAccount a=IptvAccount.get(c);
        if(a==null || a.playlist() || !a.scope.equals(t.iptvScope) || !p.catchup(t.archiveDays,System.currentTimeMillis()))return;
        IptvProgress item=new IptvProgress(t.iptvScope,Iptv.LIVE,t.id,0,p.title,"ts",t.poster());
        item.category=t.iptvGroup;
        item.backdrop = p.image == null || p.image.equals(t.poster()) ? "" : p.image;
        c.startActivity(new Intent(c,IptvPlayback.class).putExtra("item",item.json().toString())
                .putExtra("from",p.start).putExtra("until",p.end));
    }

    private IptvProgress item;
    private Player.Listener playbackListener;
    private FrameLayout loading;
    private ImageView artView;
    private TextView loadingLabel;
    private android.graphics.Bitmap artSource;
    private String loadingArtUrl = "";
    private LiveControls liveUi;   // the live transport (#29): the VOD player's design, for a channel
    private TitleCard titleCard;   // the brief "what is playing" card (.24, #32), for live and on-demand
    private String cardGroup = "", cardNow = "";   // the playing channel's group and programme, once the guide answers
    private boolean userPaused;     // VLC has no play-when-ready flag: the viewer's own pause, for the Pause/Play pill
    private boolean archived(){return getIntent().hasExtra("from");}
    private boolean live(){return item!=null && Iptv.LIVE.equals(item.kind) && !archived();}
    private IptvAccount account;
    private ExoPlayer player;
    private PlayerView screen;
    private VodControls vod;
    private VodOpening vodOpening;
    private boolean showTransportOnStart = true;

    // ---- the pause screensaver (#105, VOD only) --------------------------------------------------
    // Thirty continuous seconds paused (any interaction restarts the clock — PauseSaver) and
    // the player becomes a screensaver rotating the title's other known artwork. The first key
    // while it shows is consumed here to put it away; it never reaches its normal action.
    private final PauseSaver saver = new PauseSaver();
    private PauseSaverView saverView;
    private int saverSwallowKey = KeyEvent.KEYCODE_UNKNOWN;   // held repeats of the exit key stay swallowed until its release
    private final Runnable saverTick = new Runnable() {
        @Override public void run() {
            if (player == null || vod == null || isFinishing() || isDestroyed()) return;
            if (player.getPlayWhenReady() || player.getPlaybackState() == Player.STATE_ENDED) { saver.onResumed(); return; }
            long now = android.os.SystemClock.uptimeMillis();
            if (saver.tick(now)) showSaver();
            if (saver.waiting()) handler.postDelayed(this, 500);
        }
    };

    private void saverPaused() {
        if (vod == null || player == null || player.getPlaybackState() == Player.STATE_ENDED) return;
        saver.onPaused(android.os.SystemClock.uptimeMillis());
        handler.removeCallbacks(saverTick);
        handler.postDelayed(saverTick, 500);
    }

    private void saverResumed() {
        saver.onResumed();
        saverSwallowKey = KeyEvent.KEYCODE_UNKNOWN;
        handler.removeCallbacks(saverTick);
        hideSaverView();
    }

    private void hideSaverView() {
        if (saverView != null && saverView.showing()) {
            saverView.hide();
            KeepAwake.drive(getWindow(), awake, player != null && player.isPlaying(), false);   // #105: the hold ends with the saver
        }
    }

    /** Shows the screensaver over the paused picture; false (and deferred) when there is no art or no window focus. */
    private boolean showSaver() {
        long now = android.os.SystemClock.uptimeMillis();
        if (saverView == null || item == null || !hasWindowFocus()) { saver.defer(now); return false; }
        java.util.List<String> candidates = new java.util.ArrayList<>();
        for (String saved : item.saverArt) candidates.add(Artwork.fullBleed(saved, item.art));   // #107: pre-.53 records hold thumbnail sizes; raise them at show time
        // #107: the record's own addresses at full-screen size too — the backdrop at w1280
        // (w780 when it is the poster's own picture), the episode's still at w1280 (w780 when
        // it is the poster). Records persisted before #107 hold thumbnail sizes here; the
        // upgrade happens at show time, and PauseSaver.collect still dedupes by picture.
        candidates.add(Artwork.fullBleed(item.backdrop, item.art));
        candidates.add(PauseSaver.artFull(item.art, item.backdrop));   // an episode's still, or the poster's own address
        java.util.List<String> art = PauseSaver.collectFrom(candidates);
        if (art.isEmpty()) { saver.defer(now); return false; }   // no art: the paused frame stays, never a black screen
        String headline = VodPanel.headline(item);
        String subline = item.seriesId > 0
                ? TitleCardText.episode(VodPanel.title(item), item.season, item.episodeNumber, VodPanel.seriesName(item)).detail
                : TitleCardText.movie(VodPanel.title(item), item.rating).detail;
        if (subline == null || subline.isEmpty()) subline = VodPanel.metadata(item);
        saverView.show(art, headline, subline, item.saverLogo);
        if (!saverView.showing()) { saver.defer(now); return false; }
        KeepAwake.drive(getWindow(), awake, false, true);   // #105/#97: held while the saver shows, though paused
        return true;
    }

    private boolean onDemand() {
        return item != null && (Iptv.MOVIE.equals(item.kind) || Iptv.SERIES.equals(item.kind) || item.seriesId > 0);
    }

    private void positionCaptions(boolean controlsVisible) {
        if (screen == null || screen.getSubtitleView() == null || screen.getHeight() == 0) return;
        float padding = 0.08f;
        if (controlsVisible && vod != null) {
            int[] video = new int[2], controls = new int[2];
            screen.getLocationInWindow(video);
            vod.getLocationInWindow(controls);
            int overlap = video[1] + screen.getHeight() - controls[1];
            padding = Math.max(padding, Math.min(.8f, overlap / (float) screen.getHeight() + .025f));
        }
        screen.getSubtitleView().setBottomPaddingFraction(padding);
    }
    private Runnable episodeAction;

    // ---- live on libVLC (.18, #22) ---------------------------------------------------------
    // Full-screen live runs on VLC — the engine behind IPTV Smarters, which has sound on
    // the channels ExoPlayer plays silent. vlcMode is set only when the engine actually
    // starts here; otherwise every line below stays unused and the ExoPlayer path runs
    // exactly as before. The failover chain, the loading announcements, the art scene
    // and the audio store are shared — only the engine calls differ.
    private boolean vlcMode;
    private VlcLive.Player vlc;
    private android.view.SurfaceView vlcSurface;
    private final List<org.videolan.libvlc.MediaPlayer.TrackDescription> vlcAudio = new ArrayList<>();

    // ---- the .19 player surface (#26/#27/#28) ------------------------------------------------
    // The Smarters reference players' working surface, on both engines: an Aspect
    // Ratio choice remembered across plays, a Channels List + prev/next zapping and
    // Now/Next lines for live, Episodes + Next Episode + Speed for series, and a
    // blurred fill of the content's own art behind the picture where it leaves bars.
    private int aspectMode = Aspect.FIT;
    private ImageView fillView;
    private LinearLayout bottomBar;   // catch-up playback only; live uses liveUi
    private Button aspectButton, speedButton;
    private float speed = Speeds.NORMAL;
    private List<Catalog.Title> zapGroup;   // the playing channel's group, in his order
    // Number keys and Last (.24, #38): a channel's number is its place in the All channels order.
    private List<Catalog.Title> allChannelList;
    private boolean allLoading;
    private Runnable allPending;
    private int allLoadGeneration;
    private int zapLoadGeneration;
    private Runnable zapPending;
    private final ChannelNumber numberEntry = new ChannelNumber();
    private final LastChannel lastChannel = new LastChannel();
    private TextView numberView;
    private final Runnable numberTimeout = new Runnable() {
        @Override public void run() {
            int n = numberEntry.expire(android.os.SystemClock.uptimeMillis());
            if (n > 0) tuneToNumber(n);
            else if (numberEntry.entering()) handler.postDelayed(this, Math.max(50, numberEntry.timeLeft(android.os.SystemClock.uptimeMillis())));
            else hideNumber();
        }
    };
    private boolean zapLoading, episodesLoading;
    private final Handler handler = new Handler(android.os.Looper.getMainLooper());
    private boolean completed, restart, recorded, playWhenReady = true;
    private int consumedKey = KeyEvent.KEYCODE_UNKNOWN;
    // #199 remote shortcuts: a deferrable press (OK/Up/Down) whose tap waits for
    // release so a 600ms hold can take it instead; one action per hold, repeats
    // never machine-gun. Dialogs are separate windows and never reach here.
    private int holdKey = KeyEvent.KEYCODE_UNKNOWN;
    private long holdDownTime;
    private boolean holdFired;
    private Runnable holdRunnable, pendingTap;

    private void beginHold(int code, long downTime, Runnable tap, Runnable hold) {
        cancelHold();
        holdKey = code;
        holdDownTime = downTime;
        holdFired = false;
        pendingTap = tap;
        holdRunnable = () -> {
            if (holdKey == code && RemoteShortcuts.holdDue(holdDownTime,
                    android.os.SystemClock.uptimeMillis(), holdFired)) {
                holdFired = true;
                pendingTap = null;
                hold.run();
            }
        };
        handler.postDelayed(holdRunnable, RemoteShortcuts.HOLD_MS);
    }

    private void cancelHold() {
        if (holdRunnable != null) handler.removeCallbacks(holdRunnable);
        holdRunnable = null;
        pendingTap = null;
        holdKey = KeyEvent.KEYCODE_UNKNOWN;
        holdFired = false;
    }

    /** Release of a tracked press: the tap fires only if the hold never did. */
    private boolean releaseHold(int code) {
        if (holdKey != code) return false;
        Runnable tap = holdFired ? null : pendingTap;
        cancelHold();
        if (tap != null) tap.run();
        return true;
    }

    /** A repeat of a tracked press: fire the hold at the threshold even if the timer lagged. */
    private boolean holdRepeat(KeyEvent event) {
        if (holdKey != event.getKeyCode() || event.getRepeatCount() == 0) return false;
        if (!holdFired && RemoteShortcuts.holdDue(holdDownTime, event.getEventTime(), false)
                && holdRunnable != null) holdRunnable.run();
        return holdFired;
    }
    private long resumePosition = -1;
    private final Runnable tick = new Runnable() {
        public void run() { checkpoint(); handler.postDelayed(this,15000); }
    };

    // ---- source failover: other entries for the same content, tried in order when one fails ----
    private final List<IptvProgress> sources = new ArrayList<>();
    private IptvProgress launchedItem;
    private int sourceIndex, attempts, wantSeason, wantEpisode;
    private int chainGeneration;
    private long sourceGeneration;
    private long sleepGenerationAtStart;
    private boolean probing;
    private boolean chainResolved, advancePending, streamOk, warmedStart;
    // #95: an adopted (warmed) preview stream was already written to channel history by
    // the preview that first played it; this stays true only when the handoff adopted a
    // still-pending start that had produced no picture yet, so full screen records it.
    private boolean adoptedPendingUnrecorded;
    // #97: this window's keep-awake hold, driven by the engines' real playing state.
    private final KeepAwake.Gate awake = new KeepAwake.Gate();
    private long carryPosition = -1;
    private String contentKey = "";
    private List<Catalog.Title> pendingSeries;   // episode failover: duplicate series entries not yet probed
    private int pendingSeriesAt;
    // Relay fail-open (#61): the current source's direct URL and whether this play went
    // through the timeshift relay, so a relay failure replays the SAME source direct
    // (once) instead of advancing the failover chain through the same broken relay.
    private String liveDirectUrl;
    private boolean liveViaRelay, relayFallbackTried;
    // #122: the last failure's honest reading, and the cause the relay named
    // for this same URL before the direct replay (libVLC cannot name one).
    private PlaybackError lastFailure = PlaybackError.unknown();
    private PlaybackError relayFailure;

    /** The failure to announce: the direct reading, else the relay's for the same URL. */
    private PlaybackError effectiveFailure() {
        return PlaybackError.prefer(lastFailure, relayFailure);
    }

    // ---- audio tracks: every track the stream carries, the hearable ones first ----
    private Button audioButton;
    private Tracks currentTracks;
    private final List<AudioTracks.Track> audioTracks = new ArrayList<>();
    private final List<int[]> audioRefs = new ArrayList<>();   // per audioTracks entry: {group index, track index in group}
    private final Set<String> audioTried = new HashSet<>();    // track keys that already failed on this source
    /** No first frame within the generous window counts as a failed source, like a hard error does. */
    private final Runnable watchdog = new Runnable() {
        public void run() {
            if (streamOk || (player == null && vlc == null) || isFinishing() || isDestroyed()) return;
            // #114: no loading-scene visibility test here. An adopted VLC preview hides the
            // scene before its first output is known (no flash, #54), so the old test made
            // this fuse a no-op for exactly that handoff — a stream that died in the gap
            // froze forever. streamOk above is the real "already playing" guard.
            // A sleep expiry in between (generation moved) re-arms a fresh fuse instead of
            // firing a recovery the sleeping TV must not see (#114).
            if (SleepHost.generation() != sleepGenerationAtStart) {
                sleepGenerationAtStart = SleepHost.generation();
                handler.postDelayed(this, Failover.FIRST_FRAME_TIMEOUT_MS);
                return;
            }
            lastFailure = PlaybackError.timeout();   // #122: no frame in the window, said plainly
            if (tryRelayDirectFallback()) return;   // relay never produced a frame: same source, direct first (#61)
            if (!advanceSource()) showPlayError();
        }
    };

    // ---- mid-play stall watch (#114): a stream that framed, then stopped advancing -----------
    // The first-frame watchdog owns everything before markPlaying; after it, a silent stall
    // (provider sends nothing, TCP stays open) produced no error on either engine — ExoPlayer
    // buffered forever behind its spinner, VLC froze with no explanation at all. Polling the
    // real position every few seconds bounds that: 30 s without moving while meant to be
    // playing is a failed source, recovered exactly like a hard error below.
    private final StallWatch stallWatch = new StallWatch();
    private long stallGeneration;
    private final Runnable stallTick = new Runnable() {
        public void run() {
            if (!streamOk || isFinishing() || isDestroyed()) return;
            if (SleepHost.generation() != stallGeneration) {   // slept and woke: start the fuse afresh
                stallGeneration = SleepHost.generation();
                stallWatch.reset();
            }
            boolean intent;
            long position;
            if (vlcMode) {
                intent = vlc != null && !userPaused;
                position = vlc == null ? -1 : vlc.timeMs();
            } else {
                intent = player != null && player.getPlayWhenReady()
                        && player.getPlaybackState() != Player.STATE_ENDED;
                position = player == null ? -1 : player.getCurrentPosition();
            }
            if (stallWatch.poll(android.os.SystemClock.uptimeMillis(), position, intent)) { onStalled(); return; }
            handler.postDelayed(this, StallWatch.POLL_MS);
        }
    };

    /** The playing stream stopped advancing: same bounded recovery as a hard error, announced. */
    private void onStalled() {
        if (isFinishing() || isDestroyed()) return;
        lastFailure = PlaybackError.stalled();   // #122: framed once, then stopped advancing
        if (tryRelayDirectFallback()) return;   // announces itself when a frame was up (#114)
        if (!advanceSource()) showPlayError();
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String startItem = state == null ? getIntent().getStringExtra("item")
                : state.getString("playingItem",getIntent().getStringExtra("item"));
        item = IptvProgress.read(startItem);
        account = IptvAccount.get(this);
        if (item == null || account == null || !account.scope.equals(item.scope)) { finish(); return; }
        launchedItem = item;
        sources.add(item);
        wantSeason = Failover.seasonOf(item);
        wantEpisode = Failover.episodeOf(item);
        if (Iptv.LIVE.equals(item.kind)) contentKey = Failover.liveContentKey(item.name);
        else if (Iptv.MOVIE.equals(item.kind)) contentKey = Failover.movieKey(item.name);
        restart = state == null && getIntent().getBooleanExtra("restart",false);
        if (state != null) {
            playWhenReady = state.getBoolean("play",true);
            resumePosition = state.getLong("position",-1);
            speed = Speeds.VALUES[Speeds.indexOf(state.getFloat("speed", Speeds.NORMAL))];   // #114: the chosen speed survives recreation, like position/play
        }
        if (Iptv.SERIES.equals(item.kind)) return;
        aspectMode = Aspect.clamp(getSharedPreferences("player", 0).getInt("aspect", Aspect.FIT));
        screen = new PlayerView(this);
        applySubtitleStyle();
        screen.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
        screen.setControllerShowTimeoutMs(4500);
        screen.setControllerHideOnTouch(false);
        screen.setShowNextButton(false);
        screen.setShowPreviousButton(false);
        screen.setShowFastForwardButton(!live());
        screen.setShowRewindButton(!live());
        FrameLayout frame=new FrameLayout(this);
        // The blurred fill (#28): the content's own art, blurred and darkened, behind
        // the picture — where Fit or a forced ratio leaves bars, the bars show this
        // instead of black. loadArt fills it with the loading scene's picture.
        fillView=new ImageView(this);
        fillView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        fillView.setVisibility(View.GONE);
        frame.addView(fillView,new FrameLayout.LayoutParams(-1,-1));
        if(live()) {
            // The VLC surface (#22) goes in under the ExoPlayer view: shown only while
            // VLC is the engine; if the engine cannot start it stays hidden forever
            // and the ExoPlayer path above it runs untouched.
            vlcSurface=new android.view.SurfaceView(this);
            vlcSurface.setFocusable(true);
            vlcSurface.setVisibility(View.GONE);
            frame.addView(vlcSurface);
        }
        frame.addView(screen);
        loading=loadingScene("Loading "+item.name);
        loading.setFocusable(false);
        frame.addView(loading,new FrameLayout.LayoutParams(-1,-1));
        if (onDemand()) {
            screen.setUseController(false);
            vod = new VodControls(this,new VodControls.Actions() {
                public void settings(){vodSettings();}
                public void aspect(){vodAspect();}
                public void speed(){vodSpeed();}
                public void episodes(){showEpisodesOverlay();}
                public void next(){playNextEpisode();}
                public void skipIntro(){skipIntroSegment();}
                public void skipOutro(){skipOutroSegment();}
                public void visibility(boolean shown) { positionCaptions(shown); }
                public void interacted(){ saver.onInteraction(android.os.SystemClock.uptimeMillis()); }   // #105: any transport interaction restarts the pause clock
            });
            frame.addView(vod,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
            vod.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> positionCaptions(vod.isShown()));
            screen.setOnClickListener(v -> {
                if (loading.getVisibility() != View.VISIBLE) {
                    if (vod.isShown()) vod.hide(); else vod.show();
                }
            });
            vod.item(item,false);
        } else if (live()) {
            // Live TV (#29): the same transport design as the movie and episode player — a title
            // block, a rounded pill row with the gold focus, the dark scrim — for a channel.
            screen.setUseController(false);
            liveUi = new LiveControls(this, new LiveControls.Actions() {
                public void previous() { zapStep(-1); }
                public void next() { zapStep(1); }
                public void toggle() { setLivePaused(!livePaused()); }
                public void channels() { showChannelsList(); }
                public void audio() { showAudioPicker(); }
                public void aspect() { showAspectPicker(); }
                public void options() { liveSettings(); }
                public void last() { recallLast(); }
                public boolean hasLast() { return lastChannel.available(); }
                public boolean paused() { return livePaused(); }
                public String timeshiftStatus() { return IptvPlayback.this.timeshiftStatus(); }
                public LiveScrub.Snapshot scrub() { return IptvPlayback.this.scrubSnapshot(); }
                public void scrubBy(long deltaMs) { IptvPlayback.this.scrubBy(deltaMs); }
                public void scrubToFraction(float fraction) { IptvPlayback.this.scrubToFraction(fraction); }
            });
            frame.addView(liveUi,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
            // The number being typed (#38): large digits at the top end, over the picture (#63, no card fill).
            numberView = VodPanel.label(this, 44, android.graphics.Color.WHITE, true);
            numberView.setGravity(Gravity.CENTER);
            numberView.setPadding(VodPanel.dp(this, 28), VodPanel.dp(this, 10), VodPanel.dp(this, 28), VodPanel.dp(this, 12));
            numberView.setVisibility(View.GONE);
            FrameLayout.LayoutParams numberLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            numberLp.setMarginEnd(VodPanel.dp(this, 32));
            numberLp.topMargin = VodPanel.dp(this, 28);
            frame.addView(numberView, numberLp);
            screen.setOnClickListener(v -> {
                if (liveUi.getVisibility() == View.VISIBLE) liveUi.hide(); else liveChrome(true);
            });
            liveUi.channel(item,"");
        } else {
            // Catch-up of a past programme (not live, and it has a timeline): the stock controller.
            // The audio-track picker (.15): shown only when the stream carries more than one track.
            audioButton=new Button(this);audioButton.setText("Audio");audioButton.setAllCaps(false);
            audioButton.setOnClickListener(v->showAudioPicker());
            audioButton.setVisibility(View.GONE);
            frame.addView(audioButton,new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.END));
            screen.setControllerVisibilityListener((PlayerView.ControllerVisibilityListener) visibility->{
                audioButton.setVisibility(visibility==View.VISIBLE && audioTracks.size()>=2 ? View.VISIBLE : View.GONE);
                if(bottomBar!=null)bottomBar.setVisibility(visibility);
            });
            buildChrome(frame);
        }
        if (vod != null || liveUi != null) {
            // On top of the picture and the transport, never focusable (.24, #32).
            titleCard = new TitleCard(this);
            frame.addView(titleCard, TitleCard.params(this));
        }
        if (vod != null) {
            // The pause screensaver (#105), VOD only: above everything, shown only after 30 s
            // continuously paused, and taken away by the first key. Live TV has no saver: a
            // channel carries only its logo — no wide art is ever resolved for it.
            saverView = new PauseSaverView(this);
            saverView.setListener(() -> {
                // No piece could be shown: the paused frame stays (never black), and the
                // hold is released; the clock simply runs again from here.
                saver.defer(android.os.SystemClock.uptimeMillis());
                KeepAwake.drive(getWindow(), awake, false, false);
                handler.removeCallbacks(saverTick);
                handler.postDelayed(saverTick, 500);
            });
            frame.addView(saverView, new FrameLayout.LayoutParams(-1, -1));
        }
        setContentView(frame);
        screen.requestFocus();
    }

    /** The title card for what is playing now: on start, on every channel change and next episode (.24, #32). */
    private void showTitleCard() {
        if (titleCard == null || item == null) return;
        titleCard.show(L10n.titleCard(TitleCardText.of(item, cardGroup, cardNow)));
    }

    private SortedMap<Integer,List<IptvProgress>> episodeCache;
    private Integer lastSeason;
    private boolean episodeListOpened;
    private int episodeRequest;
    @Override String[] accessKeys() {
        if (item == null) return super.accessKeys();
        // #115: the full playback gate keys (by-name category, containing lists, episode),
        // so no entry path plays past a by-name/list lock the Guard never asked about.
        String kind = item.kind.equals("series") ? Iptv.SERIES : item.kind;
        int parentId = item.seriesId > 0 ? item.seriesId : item.id;
        return Access.gateKeys(this,item.scope,kind,parentId,item.category,item.seriesId > 0 ? item.id : 0).toArray(new String[0]);
    }
    @Override void accessReady() {
        if (item == null) return;
        BrowsePlayer.close();
        IptvAccount active = IptvAccount.get(this);
        if (active == null || !active.scope.equals(item.scope)) { finish(); return; }
        account = active;
        // Kids boundary (R1/#39): GuardActivity gated the Access keys; a target
        // Kids mode denies must never reach an engine, however it was launched.
        // Episodes resolve to their parent series.
        {
            String kind = item.seriesId > 0 ? Iptv.SERIES : (item.kind.equals("series") ? Iptv.SERIES : item.kind);
            int id = item.seriesId > 0 ? item.seriesId : item.id;
            PlaybackGate.Decision decision = Access.playbackCheck(this,item.scope,kind,id,item.category,item.seriesId > 0 ? item.id : 0);
            if (decision == PlaybackGate.Decision.DENY_KIDS) {
                Toast.makeText(this,"Not available in Guest mode.",Toast.LENGTH_LONG).show();
                finish(); return;
            }
            // #128 (#118(b)): a framed stream whose target was hidden mid-play stops on
            // the next gate pass (a warm return) instead of playing on to the end.
            if (decision == PlaybackGate.Decision.DENY_HIDDEN && streamOk) {
                Toast.makeText(this,"This title is hidden.",Toast.LENGTH_LONG).show();
                finish(); return;
            }
        }
        registerSleepPauser();   // the sleep timer pauses this screen before the TV sleeps (#37, R3)
        SleepHost.start(this);
        if (Iptv.SERIES.equals(item.kind)) {
            if (!episodeListOpened) {
                episodeListOpened = true;
                boolean quick = !getIntent().getBooleanExtra("pickEpisodes",false);
                if (quick) {
                    IptvProgress unfinished = IptvProgress.unfinishedEpisode(this,item);
                    if (unfinished != null) {
                        unfinished.category = item.category;
                        playEpisode(unfinished);
                        return;
                    }
                }
                if (episodeCache == null) chooseEpisode();
                else if (quick) startSeries(episodeCache);
                else if (lastSeason == null) showSeasons(episodeCache);
                else showEpisodes(episodeCache,lastSeason);
            }
            return;
        }
        if (screen == null || vlc != null || player != null) return;
        if (live() && !LiveSession.isParked(account,item.id)) {
            vlcMode = true;
            if (startVlcLive()) return;
            vlcMode = false;   // the engine died between the check and the start: ExoPlayer below
        }
        if (player != null) return;
        boolean live = live();
        ExoPlayer warmed = archived() ? null : LiveSession.take(account, item.kind, item.id, item.seriesId);
        if (archived()) LiveSession.clear();
        player=warmed==null ? LiveSession.create(this,live) : warmed;
        LiveSession.claim(player, account, item.kind, item.id);
        // R8: a parked preview whose playlist lookup was still in flight hands
        // its pending start over; adopting it here starts the stream when the
        // lookup lands (or now, if it landed while parked) instead of stalling.
        final ExoPlayer adoptedPlayer = player;
        boolean pendingStart = warmed != null && LiveSession.adoptPending(player, stream -> {
            if (player != adoptedPlayer || isFinishing() || isDestroyed()) return;
            if (stream == null || stream.isEmpty()) { lastFailure = PlaybackError.unknown(); if (!advanceSource()) showPlayError(); return; }   // #122: no address resolved; no cause named
            // Through the relay like every other live start (#52): a handoff must not
            // silently drop the buffer (and the one-connection rule) at full screen.
            adoptedPlayer.setMediaItem(MediaItem.fromUri(noteLiveStart(adoptedPlayer, item, stream)));
            adoptedPlayer.prepare();
            adoptedPlayer.setPlayWhenReady(playWhenReady);
        });
        adoptedPendingUnrecorded = pendingStart;   // #95: no picture in the preview yet
        loading.setVisibility(View.VISIBLE);
        player.setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, true);
        playbackListener=new Player.Listener() {
            @Override public void onRenderedFirstFrame(){markPlaying();}
            @Override public void onTracksChanged(androidx.media3.common.Tracks tracks){
                audioSnapshot(tracks);
                applyAudioPreference();
                applyTextPreference();
                if (player != null && player.getPlaybackState() == Player.STATE_READY &&
                        tracks.isTypeSelected(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSelected(C.TRACK_TYPE_VIDEO))
                    markPlaying();
            }
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_ENDED) {
                    if (live()) {
                        lastFailure = PlaybackError.ended();   // #122
                        if (tryRelayDirectFallback()) return;
                        if (!advanceSource()) showPlayError();
                        return;
                    }
                    if (!streamOk) {   // #122 resume truth: ended without ever framing is a failed source, not a watched ending
                        lastFailure = PlaybackError.ended();
                        if (!advanceSource()) showPlayError();
                        return;
                    }
                    completed = true;
                    item.ended = true;
                    item.remember(IptvPlayback.this);
                    // #195: keep the finished record, ended, instead of removing it — removing
                    // it erased the only per-episode watched mark the title page reads, so a
                    // finished episode showed no sign it had been watched. The resume shelves
                    // already skip ended records, and resumePosition replays one from the start.
                    item.saveFinished(IptvPlayback.this, player.getCurrentPosition(), player.getDuration());
                    if (vod != null) vod.show();
                    if (!live()) SleepHost.episodeEnded(IptvPlayback.this);   // "end of episode" sleeps here (#37)
                }
                else if (state == Player.STATE_READY) {
                    completed = false; item.ended = false;
                    if ((vod == null && !live()) || (player != null && LiveSession.audioOnly(player))) markPlaying();
                }
            }
            @Override public void onPlayWhenReadyChanged(boolean ready, int reason) {
                if (!ready && vod != null && streamOk) { saverPaused(); vod.show(); }   // #105: the 30 s clock starts at the pause
                else if (!ready && liveUi != null && streamOk) liveUi.show();
                else if (ready) saverResumed();   // resuming ends the screensaver (and its clock) at once
            }
            @Override public void onIsPlayingChanged(boolean playing) {
                KeepAwake.drive(getWindow(), awake, playing);   // #97 (was the PlayerView flag, Exo only)
                if (!playing) checkpoint();
            }
            @Override public void onPlayerError(PlaybackException error) {
                if (isFinishing() || isDestroyed()) return;
                // #122: name the cause. A failure against the relay's own URL is
                // the relay's to name (captured in tryRelayDirectFallback below).
                if (!liveViaRelay) lastFailure = PlaybackError.fromExoCode(error.errorCode, error);
                // The relay could not serve this source: replay the same source direct,
                // once, before any failover advance (#61) — advancing would only put the
                // next source through the same broken relay.
                if (tryRelayDirectFallback()) return;
                // A track the box cannot decode is not a dead source: another audio track of
                // the SAME source comes first (.15); only then is the source itself given up on.
                if (audioError(error)) {
                    if (tryNextAudioTrack()) return;
                    // #127 (#122c): every track tried — the chain-end must name the sound, not
                    // inherit the decoder shape, when the engine's code says audio.
                    PlaybackError sound = PlaybackError.audioExhausted(error.errorCode);
                    if (sound != null) lastFailure = sound;
                }
                // A dead source is not the end: the same content usually has another entry.
                if (!advanceSource()) showPlayError();
            }
        };
        player.addListener(playbackListener);
        screen.setPlayer(player);
        if (vod != null) vod.bind(player);
        applyAspect();
        if (item.seriesId > 0) loadEpisodeMap(null);   // the Episodes overlay and Next Episode arm themselves
        audioSnapshot(player.getCurrentTracks());   // a warmed player already knows its tracks
        applyAudioPreference();
        applyTextPreference();
        resolveChain();
        int state = player.getPlaybackState();
        if (warmed != null && player.getPlayerError() == null && (pendingStart || state != Player.STATE_IDLE && state != Player.STATE_ENDED)) {
            warmedStart = live;   // VOD still honours a remembered source while the first frame is pending.
            attempts = 1;
            if (!live) {
                if (restart) item.remove(this);
                long position = restart ? 0 : resumePosition >= 0 ? resumePosition : item.resume(this);
                if (position != player.getCurrentPosition()) player.seekTo(position);
                restart = false;
                player.setPlaybackSpeed(speed);
                handler.removeCallbacks(tick);
                handler.postDelayed(tick,15000);
            }
            // An adopted player that is already READY rendered its first frame in the
            // preview: no listener event will fire again for it here, so say so now
            // instead of leaving the loading scene up until the watchdog reloads
            // the channel (#54).
            if (LiveSession.audioOnly(player) || state == Player.STATE_READY) markPlaying();
            else armWatchdog();
            player.setPlayWhenReady(playWhenReady);
            KeepAwake.drive(getWindow(), awake, player.isPlaying());   // #97: adopted playback may fire no event
            return;
        }
        if(archived()){
            final ExoPlayer requested=player;
            new Thread(()->{
                int stage=2;   // #128 (#122(b)): which lookup step failed, for an honest toast (0 zone, 1 no archive, 2 other)
                try {
                    JSONObject info=Iptv.object(account.client,"").optJSONObject("server_info");
                    String zone=Iptv.clean(info,"timezone");
                    if(zone.isEmpty())throw new java.io.IOException();
                    java.time.ZoneId.of(zone);   // a junk zone fails here, with the zone step
                    stage=1;
                    long start=getIntent().getLongExtra("from",0),end=getIntent().getLongExtra("until",0);
                    JSONArray listings=null;
                    try { listings=Iptv.object(account.client,"get_simple_data_table","stream_id",String.valueOf(item.id)).optJSONArray("epg_listings"); }
                    catch(java.io.IOException ignored) { /* Some panels expose archive windows only on the channel. */ }
                    if(!archiveOffered(listings,start))throw new java.io.IOException();
                    stage=2;
                    String url=account.client.archive(item.id,start,end,java.time.ZoneId.of(zone));
                    runOnUiThread(()->{if(player==requested && account==IptvAccount.get(this))startStream(url);});
                }catch(Exception e){
                    final String text=catchUpFailureText(stage,e);
                    runOnUiThread(()->{if(player==requested){Toast.makeText(this,text,Toast.LENGTH_LONG).show();finish();}});
                }
            },"catchup").start();
        } else startSource(0);
    }

    /**
     * Full-screen live on libVLC (#22): the parked preview player when a preview handed
     * one over (the stream does not restart), else a fresh player. False only when the
     * engine fails to produce a player at all — the caller then runs the ExoPlayer path,
     * so live TV never meets a dead screen for want of an engine.
     */
    private void installVlcListener() {
        vlc.setListener(new VlcLive.Listener() {
            @Override public void onPlaying() {
                if (vlc == null || !vlc.hasOutput()) return;
                KeepAwake.drive(getWindow(), awake, true);   // #97: VLC full screen (the PlayerView is gone there)
                vlcAudioSnapshot();
                applyAspect();   // the video size is known now: Fit/Fill can size themselves
                markPlaying();
            }
            @Override public void onPaused() {
                KeepAwake.drive(getWindow(), awake, false);   // #97
            }
            @Override public void onError() {
                vlcFailed(PlaybackError.vlcError());   // #122: libVLC names no cause; say only that
            }
            @Override public void onEnded() {
                vlcFailed(PlaybackError.ended());   // #122: ended is its own honest cause
            }
            @Override public void onTracksChanged() {
                vlcAudioSnapshot();
                applyVlcAudioPreference();
                applyAspect();
            }
            @Override public void onVideoSizeChanged(int w, int h) {
                applyAspect();   // the picture's real size is known: fit the surface to it (#46)
            }
        });
    }

    /**
     * Per-channel subtitle style on VLC (R15): libVLC bakes freetype size and
     * background into engine options with no runtime setter, so a zap to a
     * channel whose effective style differs restarts the ENGINE (old player
     * released first — still one provider connection, and the zap's loading
     * scene already announces the source change). Returns false when the new
     * engine cannot start; the caller then plays on the old engine and says so.
     */
    /** A VLC failure (#122): record its reading, then the usual bounded recovery. */
    private void vlcFailed(PlaybackError failure) {
        KeepAwake.drive(getWindow(), awake, false);   // #97
        if (isFinishing() || isDestroyed()) return;
        lastFailure = failure;
        if (tryRelayDirectFallback()) return;   // same source direct first (#61)
        if (!advanceSource()) showPlayError();
    }

    private boolean restartVlcForStyle(IptvProgress src) {
        SubtitleStyle want = SubtitleStyles.effective(this, src);
        if (vlc == null || want.sameEngine(vlc.engineStyle)) return true;
        VlcLive.Player old = vlc;
        VlcLive.Player fresh = VlcLive.create(this, want);   // no stream until play(): safe to build first
        if (fresh == null) return false;                      // old engine keeps playing the old style
        vlc = null;
        old.release();   // also stops its relay; the new source starts a fresh buffer
        vlc = fresh;
        LiveSession.claim(vlc, account, Iptv.LIVE, src.id);
        vlc.attach(vlcSurface);
        vlcSurface.setVisibility(View.VISIBLE);
        installVlcListener();
        return true;
    }

    private boolean startVlcLive() {
        LiveSession.clear();   // a warmed ExoPlayer is no use to VLC; do not leave it prepared
        VlcLive.Player parked = VlcLive.take(account, item.id);
        if (parked != null && parked.failed()) {
            // The one case a fresh start is allowed (#25): the handed-over player
            // already errored or ended before the handoff. A healthy one is adopted
            // unconditionally below — no timer ever restarts it.
            parked.release();
            parked = null;
        }
        vlc = parked != null ? parked : VlcLive.create(this, SubtitleStyles.effective(this, launchedItem));
        if (vlc == null) return false;
        LiveSession.claim(vlc, account, Iptv.LIVE, item.id);
        screen.setVisibility(View.GONE);
        vlcSurface.setVisibility(View.VISIBLE);
        vlc.attach(vlcSurface);
        vlc.restoreVolume();
        vlcSurface.requestFocus();
        loading.setVisibility(View.VISIBLE);
        userPaused = false;
        installVlcListener();
        resolveChain();
        if (parked != null) {
            // Adopted (#25): the same player carrying the same media — no setMedia, no
            // play() restart, no chain re-resolution; only the surface changed size.
            // R8: if its playlist lookup was still pending at handoff, the pending
            // start is adopted here and plays when the lookup lands (or now).
            final VlcLive.Player adopted = vlc;
            boolean pendingStart = LiveSession.adoptPending(vlc, stream -> {
                if (vlc != adopted || isFinishing() || isDestroyed()) return;
                if (stream == null || stream.isEmpty()) { lastFailure = PlaybackError.unknown(); if (!advanceSource()) showPlayError(); return; }   // #122
                // Through the relay like every other live start (#52).
                adopted.play(noteLiveStart(adopted, item, stream));
            });
            // An adopted player is already carrying the channel: no loading flash
            // over the picture (that flash read as a reload, #54). A still-pending
            // playlist lookup keeps the loading scene until its start lands.
            if (!pendingStart) loading.setVisibility(View.GONE);
            adoptedPendingUnrecorded = pendingStart;   // #95: no picture in the preview yet
            warmedStart = true;
            attempts = 1;
            applyAspect();
            KeepAwake.drive(getWindow(), awake, vlc.isPlaying());   // #97: adopted playback may fire no event
            if (vlc.hasOutput()) markPlaying();
            else armWatchdog();
        } else {
            startSource(0);
        }
        return true;
    }

    // ---- the live transport (#29) ------------------------------------------------------------

    /** The live transport: shown on a key press and at each channel start, gone again after a rest. */
    private void liveChrome(boolean show) {
        if (liveUi == null) return;
        if (show) liveUi.show(); else liveUi.hide();
    }

    /** Whether the viewer has paused the channel (VLC keeps no play-when-ready flag of its own). */
    private boolean livePaused() {
        if (vlcMode) return vlc != null && userPaused;
        return player != null && !player.getPlayWhenReady();
    }

    /** The running timeshift relay for whichever engine is showing, or null. */
    private LiveRelay relay() {
        LiveRelay r = LiveRelayManager.current();
        if (r == null || r.failed()) return null;
        Object owner = vlcMode ? vlc : player;
        return owner != null && LiveRelayManager.activeFor(owner) ? r : null;
    }

    boolean canTimeshift() {
        if (relay() != null) return true;
        return !vlcMode && player != null && player.isCurrentMediaItemSeekable() && player.getDuration() > 0;
    }

    String timeshiftStatus() {
        LiveRelay r = relay();
        if (r != null) {
            long behind = r.behindLiveMs();
            String where = behind < 5000 ? "Live" : "Behind live by " + SleepTimer.clockText(behind);
            return livePaused() ? "Paused · " + where + " · buffering on this TV"
                    : where + " · buffering on this TV";
        }
        LiveRelay failed = LiveRelayManager.current();
        if (failed != null && failed.failed() && failed.failureText() != null && !failed.failureText().isEmpty())
            return failed.failureText();
        if (item != null && liveDirectUrl != null) {
            String unavailable = LiveRelayManager.unavailableReason(item.scope, Iptv.LIVE, item.id, liveDirectUrl);
            if (unavailable != null) return unavailable;   // playing direct after a relay failure (#61)
        }
        if (canTimeshift()) {
            long pos = player.getCurrentPosition(), dur = player.getDuration();
            long behind = Math.max(0, dur - pos);
            return livePaused() ? "Paused · behind live by " + SleepTimer.clockText(behind)
                    : "Behind live by " + SleepTimer.clockText(behind);
        }
        return "Pause live TV buffering is not available for this stream.";
    }

    // No Jump to live button or jump helper (#91): scrubbing the playing line forward
    // to its right end is how the viewer returns to live — the clamped target is the
    // window's end, and playback resumes at the edge from there.

    // ---- the playing line (#89): scrubbing inside the buffered window -----------------------
    // The relay keeps its one upstream connection; a scrub only reloads the current engine
    // from a window offset (or seeks the seekable HLS timeline), clamped at both edges, so
    // it can never leave this channel's buffer or advance the failover chain. Paused stays
    // paused. Paused past the window's oldest edge, the snapshot reads expired (playhead at
    // the oldest edge) and a resume continues from there — the relay resyncs a lagging
    // reader to the window start, the honest floor; evicted content is not pretended played.

    /** The window reading for the playing line, or null on direct play (no window, no bar). */
    LiveScrub.Snapshot scrubSnapshot() {
        LiveRelay r = relay();
        if (r != null) return r.scrubSnapshot();
        if (!vlcMode && player != null && player.isCurrentMediaItemSeekable() && player.getDuration() > 0)
            return new LiveScrub.Snapshot(0, player.getDuration(), player.getCurrentPosition(), false);
        return null;
    }

    private boolean canScrub() {
        LiveScrub.Snapshot s = scrubSnapshot();
        return s != null && s.spanMs() > 0;
    }

    /** Reloads the current engine from a relay offset, keeping the viewer's pause state. */
    private void reloadFromRelayAt(LiveRelay r, long offset, boolean paused) {
        String url = r.urlFrom(offset);
        if (vlcMode && vlc != null) {
            userPaused = paused;
            vlc.play(url);
            if (paused) vlc.pause();
        } else if (!vlcMode && player != null) {
            player.setMediaItem(MediaItem.fromUri(url));
            player.prepare();
            player.setPlayWhenReady(!paused);
        }
    }

    private void scrubBy(long deltaMs) {
        LiveRelay r = relay();
        if (r != null) {
            LiveScrub.Snapshot s = r.scrubSnapshot();
            if (s == null) return;
            reloadFromRelayAt(r, r.offsetAtWall(s.scrubTargetMs(deltaMs)), livePaused());
            return;
        }
        if (canTimeshift() && player != null && player.getDuration() > 0)
            player.seekTo(LiveScrub.clamp(player.getCurrentPosition() + deltaMs, 0, player.getDuration()));
    }

    private void scrubToFraction(float fraction) {
        LiveRelay r = relay();
        if (r != null) {
            LiveScrub.Snapshot s = r.scrubSnapshot();
            if (s == null) return;
            reloadFromRelayAt(r, r.offsetAtWall(s.targetAtFraction(fraction)), livePaused());
            return;
        }
        if (canTimeshift() && player != null && player.getDuration() > 0)
            player.seekTo(Math.round(LiveScrub.clamp(Math.round(fraction * (double) player.getDuration()),
                    0, player.getDuration())));
    }

    private void setLivePaused(boolean pause) {
        if (pause) {
            // Real local timeshift (#40): with the relay running, pausing the engine
            // keeps the one upstream recording into the buffer. Without a buffer the
            // pause is refused honestly — a direct live connection would resume at
            // the live edge and lose the paused moment. ExoPlayer's own seekable
            // HLS timeline is the one other legitimate pause.
            if (relay() == null && !canTimeshift()) { liveChrome(true); return; }
            if (vlcMode) {
                if (vlc == null) return;
                userPaused = true;
                vlc.pause();
            } else if (player != null) {
                player.pause();
            }
            liveChrome(true);
            return;
        }
        if (vlcMode) {
            if (vlc == null) return;
            userPaused = false;
            vlc.resume();
        } else if (player != null) {
            player.play();
        }
        liveChrome(true);
    }

    private void liveMinimize() {
        if (vlcMode) vlcMinimize(); else minimize();
    }

    /** Puts focus back on the picture once the transport is put away. */
    private void liveFocusPicture() {
        View picture = vlcMode && vlcSurface != null ? vlcSurface : screen;
        if (picture != null) picture.requestFocus();
    }

    // ---- the .19 chrome: bottom row, centre cluster, Now/Next ---------------------------------

    /**
     * The stock-controller chrome for a catch-up replay of a past programme (it has a timeline, so
     * it stays on the PlayerView's own seek bar). Live channels have LiveControls instead (#29).
     */
    private void buildChrome(FrameLayout frame) {
        float density = getResources().getDisplayMetrics().density;
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        aspectButton = chromeButton("Aspect Ratio", v -> showAspectPicker());
        bottomBar.addView(aspectButton);
        speedButton = chromeButton(Speeds.label(speed), v -> cycleSpeed());
        bottomBar.addView(speedButton);
        bottomBar.addView(chromeButton("Options", v -> catchupSettings()));
        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        barLp.leftMargin = Math.round(24 * density);
        barLp.bottomMargin = Math.round(20 * density);
        bottomBar.setVisibility(View.GONE);
        frame.addView(bottomBar, barLp);
    }

    private Button chromeButton(String text, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(click);
        return b;
    }

    // ---- aspect ratio (#26) ---------------------------------------------------------------------

    /** The picker: every mode, the current one marked; the choice is remembered for later plays. */
    private void showAspectPicker() {
        if (liveUi != null) {
            liveUi.choose("Aspect Ratio", Aspect.NAMES, aspectMode, i -> {
                aspectMode = Aspect.clamp(i);
                getSharedPreferences("player", 0).edit().putInt("aspect", aspectMode).apply();
                applyAspect();
            });
            return;
        }
        String[] names = new String[Aspect.NAMES.length];
        for (int i = 0; i < names.length; i++) names[i] = (i == aspectMode ? "▶ " : "") + Aspect.NAMES[i];
        AlertDialog dialog = Access.dialog(this).setTitle("Aspect Ratio").setItems(names, (d, i) -> {
            aspectMode = Aspect.clamp(i);
            getSharedPreferences("player", 0).edit().putInt("aspect", aspectMode).apply();
            applyAspect();
        }).create();
        dialog.show();
        // #131: focus lands on the current mode, as the zap/episode lists already did.
        if (dialog.getListView() != null) dialog.getListView().setSelection(aspectMode);
    }

    /** Puts the remembered aspect mode on whichever engine is showing. */
    private void applyAspect() {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int sw = dm.widthPixels, sh = dm.heightPixels;
        if (fillView != null)
            fillView.setVisibility(Aspect.showsFill(aspectMode) && fillView.getDrawable() != null
                    ? View.VISIBLE : View.GONE);
        if (vlcMode && vlcSurface != null) {
            int[] size = vlc == null ? null : vlc.videoSize();
            int[] box = Aspect.boxFor(aspectMode, sw, sh,
                    size == null ? 0 : size[0], size == null ? 0 : size[1]);
            setSurfaceBox(vlcSurface, box);
            if (vlc != null) {
                vlc.setWindowSize(box[2], box[3]);   // the engine must follow surface resizes (#46)
                vlc.setAspectRatio(Aspect.vlcRatio(aspectMode, sw, sh));
                vlc.setScale(aspectMode == Aspect.FILL && size != null
                        ? Aspect.fillScale(size[0], size[1], sw, sh) : 0f);
            }
        } else if (screen != null) {
            switch (aspectMode) {
                case Aspect.FILL:
                    setSurfaceBox(screen, new int[]{0, 0, sw, sh});
                    screen.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM);
                    break;
                case Aspect.STRETCH:
                    setSurfaceBox(screen, new int[]{0, 0, sw, sh});
                    screen.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL);
                    break;
                case Aspect.RATIO_16_9:
                    setSurfaceBox(screen, Aspect.box(sw, sh, 16, 9));
                    screen.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL);
                    break;
                case Aspect.RATIO_4_3:
                    setSurfaceBox(screen, Aspect.box(sw, sh, 4, 3));
                    screen.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL);
                    break;
                default:
                    setSurfaceBox(screen, new int[]{0, 0, sw, sh});
                    screen.setResizeMode(androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT);
                    break;
            }
        }
    }

    /** Sizes a video view to a box inside the frame; a full-screen box restores the plain fill. */
    private void setSurfaceBox(View view, int[] box) {
        if (view == null || box == null) return;
        ViewGroup.LayoutParams lp = view.getLayoutParams();
        if (!(lp instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams) lp;
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        if (box[2] >= dm.widthPixels && box[3] >= dm.heightPixels) {
            flp.width = -1;
            flp.height = -1;
            flp.leftMargin = 0;
            flp.topMargin = 0;
        } else {
            flp.width = box[2];
            flp.height = box[3];
            flp.leftMargin = box[0];
            flp.topMargin = box[1];
        }
        flp.gravity = Gravity.TOP | Gravity.START;
        view.setLayoutParams(flp);
    }

    /** The blurred, darkened blow-up of a picture that fills the bars in Fit (#28). */
    private static android.graphics.Bitmap blurredFill(android.graphics.Bitmap b) {
        android.graphics.Bitmap tiny = android.graphics.Bitmap.createScaledBitmap(b, 48,
                WheelArt.glassHeight(48, b.getWidth(), b.getHeight()), true);   // #158: bounded, as the glass copy's height is (#157)
        android.graphics.Bitmap out = android.graphics.Bitmap.createBitmap(1280, 720, ImageCache.config(1280));
        android.graphics.Canvas canvas = new android.graphics.Canvas(out);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);
        float scale = Math.max(1280f / tiny.getWidth(), 720f / tiny.getHeight());
        int w = Math.round(tiny.getWidth() * scale), h = Math.round(tiny.getHeight() * scale);
        canvas.drawBitmap(tiny, null, new android.graphics.Rect((1280 - w) / 2, (720 - h) / 2,
                (1280 + w) / 2, (720 + h) / 2), p);
        canvas.drawColor(0x66000000);
        return out;
    }

    // ---- Now/Next (#27) --------------------------------------------------------------------------

    /** The playing channel's title block and Now/Next lines, from the local guide store only. */
    private void updateNowNext() {
        if (!live() || liveUi == null || item == null) return;
        final IptvProgress forItem = item;
        liveUi.channel(forItem, "");
        liveUi.nowNext(null, null);
        new Thread(() -> {
            String now = null, next = null, group = "";
            try {
                Iptv db = Iptv.get(this);
                if (db.account == account) {
                    Catalog.Title t = db.cachedTitle(Iptv.LIVE, forItem.id);
                    if (t != null) {
                        db.guide.annotate(db, t, System.currentTimeMillis());
                        if (t.onAir != null) now = t.onAir.title;
                        if (t.upNext != null) next = t.upNext.title;
                        if (t.iptvGroupName != null) group = t.iptvGroupName;
                    }
                }
            } catch (Exception ignored) { }
            final String n = now, x = next, g = group;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || item != forItem || liveUi == null) return;
                liveUi.channel(forItem, g);
                liveUi.nowNext(n, x);
                cardGroup = g == null ? "" : g;
                cardNow = n == null ? "" : n;
                if (titleCard != null && titleCard.getVisibility() == View.VISIBLE) showTitleCard();   // the guide answered while the card is up
            });
        }, "now-next").start();
    }

    // ---- channel zapping (#27) -------------------------------------------------------------------

    /** The playing channel's group in his order, loaded once and kept for the session. */
    private void loadZapGroup(Runnable then) {
        if (zapGroup != null) {
            if (then != null) then.run();
            return;
        }
        if (then != null) zapPending = then;
        if (zapLoading) return;
        zapLoading = true;
        final int ticket = ++zapLoadGeneration;
        final IptvProgress forItem = item;
        new Thread(() -> {
            List<Catalog.Title> group = new ArrayList<>();
            try {
                Iptv db = Iptv.get(this);
                if (db.account == account && forItem != null) {
                    List<Catalog.Title> all = db.page(Iptv.LIVE, forItem.category, null, "catalog", 0, 100000);
                    int mode = ChannelOrder.sortMode(this, account.scope);
                    List<String> hand = ChannelOrder.groupOrder(this, account.scope, forItem.category);
                    Map<String, Long> recent = new HashMap<>();
                    Map<String, Integer> counts = new HashMap<>();
                    if (mode == ChannelOrder.SORT_RECENT || mode == ChannelOrder.SORT_MOST)
                        ChannelOrder.watchStats(this, account.scope, recent, counts);
                    group = LiveScreen.orderGroup(all, mode, hand, recent, counts);
                }
            } catch (Exception ignored) { }
            final List<Catalog.Title> got = group;
            runOnUiThread(() -> {
                if (ticket != zapLoadGeneration) return;
                zapLoading = false;
                if (isFinishing() || isDestroyed() || forItem != item || account != IptvAccount.get(this)) {
                    zapPending = null;
                    return;
                }
                zapGroup = got;
                Runnable pending = zapPending;
                zapPending = null;
                if (pending != null) pending.run();
            });
        }, "zap-group").start();
    }

    /** One step through the group, wrapping at the ends; the new channel plays in place. */
    private void zapStep(int direction) {
        if (!live() || item == null) return;
        cancelNumber();   // #180: a deliberate zap supersedes a typed number — its pending timeout must not tune the typed channel over this zap
        loadZapGroup(() -> {
            if (zapGroup == null || zapGroup.isEmpty() || item == null) return;
            List<Integer> ids = new ArrayList<>();
            for (Catalog.Title t : zapGroup) ids.add(t.id);
            int target = ChannelZap.stepId(ids, item.id, direction);
            if (target < 0 || target == item.id) return;
            for (Catalog.Title t : zapGroup) if (t.id == target) {
                zapTo(t);
                return;
            }
        });
    }

    /** The Channels List overlay: the group in his order, the playing channel marked. */
    private void showChannelsList() {
        if (!live() || item == null) return;
        cancelNumber();   // #181: opening the list supersedes a typed number, as a zap does (#180) — its pending timeout must not tune over the pick
        loadZapGroup(() -> {
            if (zapGroup == null || zapGroup.isEmpty() || item == null) return;
            String[] names = new String[zapGroup.size()];
            int current = -1;
            String groupName = "Channels";
            for (int i = 0; i < zapGroup.size(); i++) {
                Catalog.Title t = zapGroup.get(i);
                if (t.id == item.id) {
                    current = i;
                    if (t.iptvGroupName != null && !t.iptvGroupName.isEmpty()) groupName = t.iptvGroupName;
                }
                names[i] = (t.id == item.id ? "▶ " : "") + t.title;
            }
            if (liveUi != null) {
                String[] plain = new String[zapGroup.size()];
                for (int i = 0; i < plain.length; i++) plain[i] = zapGroup.get(i).title;
                liveUi.choose(groupName, plain, current, i -> {
                    if (i < zapGroup.size() && item != null && zapGroup.get(i).id != item.id) zapTo(zapGroup.get(i));
                });
                return;
            }
            AlertDialog dialog = Access.dialog(this).setTitle(groupName)
                    .setItems(names, (d, i) -> {
                        if (zapGroup.get(i).id != item.id) zapTo(zapGroup.get(i));
                    }).create();
            dialog.show();
            if (current >= 0 && dialog.getListView() != null) dialog.getListView().setSelection(current);
        });
    }

    // ---- number keys and Last (.24, #38) -----------------------------------------------------------

    /**
     * The whole catalog's channels in the order the Live TV screen shows under "All channels" — the same
     * LiveScreen.allChannels the screen calls, with the same sort mode and watch statistics — loaded once
     * per visit, so number 12 here is channel 12 there.
     */
    private void loadAllChannels(Runnable then) {
        if (allChannelList != null) {
            if (then != null) then.run();
            return;
        }
        if (then != null) allPending = then;
        if (allLoading) return;
        allLoading = true;
        final int ticket = ++allLoadGeneration;
        final IptvAccount forAccount = account;
        new Thread(() -> {
            List<Catalog.Title> ordered = new ArrayList<>();
            try {
                Iptv db = Iptv.get(this);
                if (db.account == forAccount) {
                    List<Catalog.Title> all = db.liveChannels();
                    int mode = ChannelOrder.sortMode(this, forAccount.scope);
                    Map<String, Long> recent = new HashMap<>();
                    Map<String, Integer> counts = new HashMap<>();
                    ChannelOrder.watchStats(this, forAccount.scope, recent, counts);
                    ordered = LiveScreen.allChannels(all, mode, recent, counts);
                }
            } catch (Exception ignored) { }
            final List<Catalog.Title> got = ordered;
            runOnUiThread(() -> {
                if (ticket != allLoadGeneration) return;
                allLoading = false;
                if (isFinishing() || isDestroyed() || forAccount != IptvAccount.get(this)) {
                    allPending = null;
                    return;
                }
                allChannelList = got;
                Runnable pending = allPending;
                allPending = null;
                if (pending != null) pending.run();
            });
        }, "all-channels").start();
    }

    private void typeDigit(int digit) {
        if (!live() || item == null) return;
        allPending = null; // a new entry supersedes any unfulfilled tune
        loadAllChannels(null);   // ready by the time the number is confirmed
        if (!numberEntry.press(digit, android.os.SystemClock.uptimeMillis())) return;
        showNumber();
        handler.removeCallbacks(numberTimeout);
        handler.postDelayed(numberTimeout, ChannelNumber.TIMEOUT_MS);
    }

    /** The on-screen entry: the digits typed, and the channel they would tune once the list is known. */
    private void showNumber() {
        if (numberView == null) return;
        String text = numberEntry.text();
        Catalog.Title match = allChannelList == null ? null : ChannelNumber.lookup(allChannelList, numberEntry.value());
        numberView.setText(match == null || allChannelList == null ? text : text + "  " + match.title);
        numberView.setVisibility(View.VISIBLE);
    }

    private void hideNumber() {
        handler.removeCallbacks(numberTimeout);
        if (numberView != null) numberView.setVisibility(View.GONE);
    }

    private void confirmNumber() {
        int n = numberEntry.confirm();
        handler.removeCallbacks(numberTimeout);
        if (n > 0) tuneToNumber(n);
        else hideNumber();
    }

    private void cancelNumber() {
        allPending = null;
        numberEntry.cancel();
        hideNumber();
    }

    /** Tune to channel number {@code n}; a number with no channel says so and changes nothing. */
    private void tuneToNumber(int n) {
        loadAllChannels(() -> {
            Catalog.Title target = ChannelNumber.lookup(allChannelList, n);
            if (target == null) {
                if (numberView != null) {
                    numberView.setText(n + "  " + getString(R.string.no_such_channel));
                    numberView.setVisibility(View.VISIBLE);
                    handler.removeCallbacks(numberTimeout);
                    handler.postDelayed(this::hideNumber, 1500);
                }
                return;
            }
            hideNumber();
            // zapTo is the common gated boundary (R1): hidden/locked/kids-denied
            // targets never play; a locked one prompts, with account rechecked.
            if (item != null && target.id != item.id) zapTo(target);
        });
    }

    /** The Last key and pill: back to the channel before this one; pressed again, it returns. */
    private void recallLast() {
        if (!live() || item == null || !lastChannel.available()) return;
        cancelNumber();   // #180: Last is a channel change like a zap — a typed number must not outlive it
        final int id = lastChannel.recall();
        loadAllChannels(() -> {
            for (Catalog.Title t : allChannelList) if (t.id == id) {
                zapTo(t);   // gated at the common boundary (R1)
                return;
            }
        });
    }

    /**
     * The common zap boundary (R1): channel stepping, the Channels List, number
     * entry and Last all land here. Hidden, locked-without-pattern and
     * kids-unapproved channels never play — a locked one prompts first, and the
     * prompt completion rechecks account and decision before the zap runs.
     */
    private void zapTo(Catalog.Title channel) {
        if (!live() || channel == null || item == null || channel.id == item.id) return;
        final Catalog.Title target = channel;
        Access.gatePlayback(this, target.iptvScope, Iptv.LIVE, target.id, target.iptvGroup, 0, () -> {
            if (live() && item != null && target.id != item.id) playLiveInPlace(progressFor(target));
        });
    }

    /**
     * A channel change inside the player: the live chain restarts for the new channel
     * exactly as a fresh play of it would — failover, announcements, history — without
     * leaving the player. The engine (VLC or the ExoPlayer fallback) is untouched;
     * only the source changes.
     */
    private void playLiveInPlace(IptvProgress next) {
        allPending = null; // a newer channel change supersedes a pending number/Last action
        zapGroup = null;
        zapPending = null;
        zapLoading = false;
        zapLoadGeneration++;
        handler.removeCallbacks(watchdog);
        handler.removeCallbacks(tick);
        sources.clear();
        sources.add(next);
        launchedItem = next;
        item = next;
        applySubtitleStyle();
        sourceIndex = 0;
        attempts = 0;
        advancePending = false;
        chainResolved = false;
        pendingSeries = null;
        pendingSeriesAt = 0;
        streamOk = false;
        warmedStart = false;
        carryPosition = -1;
        resumePosition = -1;
        recorded = false;
        completed = false;
        audioTried.clear();
        vlcAudio.clear();
        userPaused = false;
        // An arrow zap from the bare picture shows the title card and nothing else; a zap made from the
        // transport (or the Channels List) brings the transport back with the new channel (#36).
        showTransportOnStart = LiveRemote.transportAfterStart(false,
                showTransportOnStart || liveUi != null && liveUi.getVisibility() == View.VISIBLE);   // sticky across quick zaps
        cardGroup = "";
        cardNow = "";
        if (liveUi != null) { liveUi.channel(next, ""); liveUi.nowNext(null, null); }
        contentKey = Failover.liveContentKey(next.name);
        showLoading("Loading " + next.name);
        resolveChain();
        startSource(0);
    }

    // ---- series in the player (#28) ---------------------------------------------------------------

    /** The playing series' episode map, loaded once in the background for the overlay and Next. */
    private void loadEpisodeMap(Runnable then) {
        if (episodeCache != null) {
            if (then != null) then.run();
            return;
        }
        if (item == null || item.seriesId <= 0) return;
        if (then != null) episodeAction = then;
        if (episodesLoading) return;
        episodesLoading = true;
        final IptvProgress episode = item;
        new Thread(() -> {
            SortedMap<Integer, List<IptvProgress>> loaded = null;
            String foundSeries = null, foundLogo = "";
            java.util.List<String> foundArt = new java.util.ArrayList<>();
            try {
                String name = episode.name, art = episode.art;
                Catalog.Title found = null;
                try {
                    Iptv db = Iptv.get(this);
                    Catalog.Title t = db.cachedTitle(Iptv.SERIES, episode.seriesId);
                    if (t != null) {
                        found = t;
                        foundSeries = t.title;
                        name = t.title;
                        if (t.poster() != null) art = t.poster();
                    }
                } catch (Exception ignored) { }
                IptvProgress parent = new IptvProgress(episode.scope, "tv", episode.seriesId, 0,
                        name, "", art == null ? "" : art);
                parent.category = episode.category;
                parent.backdrop = episode.backdrop;
                parent.seriesName = !episode.seriesName.isEmpty() ? episode.seriesName
                        : (foundSeries == null ? "" : foundSeries);   // #104
                snapshotSaverArt(parent, found);   // #105: episodes built below inherit the series' known art
                if (found != null) {
                    foundArt.addAll(parent.saverArt);
                    foundLogo = parent.saverLogo;
                }
                loaded = loadEpisodes(this, account, parent);
            } catch (Exception ignored) { }
            final SortedMap<Integer, List<IptvProgress>> got = loaded;
            final String seriesName = foundSeries;
            final String saverLogo = foundLogo;
            final java.util.List<String> saverArt = foundArt;
            runOnUiThread(() -> {
                episodesLoading = false;
                if (isFinishing() || isDestroyed()) return;
                // #104/#105: an older episode record (or a deep link) may carry neither the
                // series name nor the series' art — the local catalog row supplies both here,
                // on the overlay's next bind, without any fetching.
                if (item != null && item.seriesId > 0) {
                    if (item.seriesName.isEmpty() && seriesName != null && !seriesName.isEmpty()) item.seriesName = seriesName;
                    if (item.saverArt.isEmpty()) item.saverArt.addAll(saverArt);
                    if (item.saverLogo.isEmpty()) item.saverLogo = saverLogo;
                }
                if (got != null && !got.isEmpty()) {
                    episodeCache = got;
                    updateNextEpisodeButton();
                }
                Runnable action = episodeAction;
                episodeAction = null;
                if (action != null && inFront() && account == IptvAccount.get(this)) {
                    if (episodeCache != null) action.run();
                    else Toast.makeText(this,"Episodes could not be loaded. Select Episodes to retry.",Toast.LENGTH_LONG).show();
                }
            });
        }, "player-episodes").start();
    }

    /** The episode after the playing one (across a season boundary), or null at the end. */
    private IptvProgress nextEpisode() {
        if (episodeCache == null || launchedItem == null) return null;
        boolean afterCurrent = false;
        for (List<IptvProgress> season : episodeCache.values()) {
            for (IptvProgress ep : season) {
                if (afterCurrent && !Access.hidden(this, Access.title(ep.scope, "episode", ep.id))) return ep;
                if (ep.id == launchedItem.id) afterCurrent = true;
            }
        }
        return null;
    }

    /** The episode before the playing one (across a season boundary), or null at the start. */
    private IptvProgress prevEpisode() {
        if (episodeCache == null || launchedItem == null) return null;
        IptvProgress before = null;
        for (List<IptvProgress> season : episodeCache.values()) {
            for (IptvProgress ep : season) {
                if (ep.id == launchedItem.id) return before;
                if (!Access.hidden(this, Access.title(ep.scope, "episode", ep.id))) before = ep;
            }
        }
        return null;
    }

    /** Next Episode shows only while there is a next episode; at the last one it is hidden. */
    private void updateNextEpisodeButton() {
        if (vod != null && launchedItem != null) vod.item(launchedItem,nextEpisode()!=null);
    }

    /** #196 Skip intro: jump the chosen intro length forward from here, announced. */
    private void skipIntroSegment() {
        if (player == null || !player.isCurrentMediaItemSeekable()) return;
        int seconds = SkipSegments.introSeconds(this);
        player.seekTo(SkipSegments.introTarget(player.getCurrentPosition(), player.getDuration(), seconds));
        Toast.makeText(this, L10n.t("Skipped intro") + " · " + seconds + "s", Toast.LENGTH_SHORT).show();
        if (vod != null) vod.interact();
    }

    /**
     * #196 Skip outro: with a next episode, play it (current episode is not
     * marked watched — only reaching its end does that, as with Next);
     * otherwise jump to the last stretch of credits and let it play out.
     */
    private void skipOutroSegment() {
        if (item != null && item.seriesId > 0 && nextEpisode() != null) {
            Toast.makeText(this, L10n.t("Skipped outro"), Toast.LENGTH_SHORT).show();
            playNextEpisode();
            return;
        }
        if (player == null || !player.isCurrentMediaItemSeekable()) return;
        player.seekTo(SkipSegments.outroTarget(player.getCurrentPosition(), player.getDuration()));
        Toast.makeText(this, L10n.t("Skipped outro"), Toast.LENGTH_SHORT).show();
        if (vod != null) vod.interact();
    }

    private void playNextEpisode() {
        if (item == null || item.seriesId <= 0) {
            Toast.makeText(this, L10n.t("No next episode"), Toast.LENGTH_SHORT).show();
            return;
        }
        if (episodeCache == null) {
            loadEpisodeMap(() -> {
                IptvProgress next = nextEpisode();
                if (next != null) playEpisodeInPlace(next);
                else Toast.makeText(this, L10n.t("No next episode"), Toast.LENGTH_SHORT).show();
            });
            return;
        }
        IptvProgress next = nextEpisode();
        if (next != null) playEpisodeInPlace(next);
        else Toast.makeText(this, L10n.t("No next episode"), Toast.LENGTH_SHORT).show();
    }

    /** #199: the previous episode, mirroring Next; honest toast at the start / on a movie. */
    private void playPrevEpisode() {
        if (item == null || item.seriesId <= 0) {
            Toast.makeText(this, L10n.t("No previous episode"), Toast.LENGTH_SHORT).show();
            return;
        }
        if (episodeCache == null) {
            loadEpisodeMap(() -> {
                IptvProgress prev = prevEpisode();
                if (prev != null) playEpisodeInPlace(prev);
                else Toast.makeText(this, L10n.t("No previous episode"), Toast.LENGTH_SHORT).show();
            });
            return;
        }
        IptvProgress prev = prevEpisode();
        if (prev != null) playEpisodeInPlace(prev);
        else Toast.makeText(this, L10n.t("No previous episode"), Toast.LENGTH_SHORT).show();
    }

    /** The Episodes overlay: seasons first when there are several, then the episode list. */
    private void showEpisodesOverlay() {
        if (item == null || item.seriesId <= 0) return;
        if (episodeCache == null) {
            loadEpisodeMap(this::showEpisodesOverlay);
            return;
        }
        List<Integer> seasons = new ArrayList<>(episodeCache.keySet());
        if (seasons.isEmpty()) return;
        if (seasons.size() == 1) {
            showEpisodeList(seasons.get(0));
            return;
        }
        String[] names = new String[seasons.size()];
        for (int i = 0; i < seasons.size(); i++) names[i] = seasonName(seasons.get(i), episodeCache.get(seasons.get(i)));
        if (vod != null) {
            vod.choose("Seasons",names,seasons.indexOf(item.season),i -> showEpisodeList(seasons.get(i)));
            return;
        }
        AlertDialog dialog = Access.dialog(this).setTitle("Episodes").setItems(names,
                (d, i) -> showEpisodeList(seasons.get(i))).create();
        dialog.show();
        // #131: focus lands on the current season, as the overlay sheet already did.
        int currentSeason = seasons.indexOf(item.season);
        if (currentSeason >= 0 && dialog.getListView() != null) dialog.getListView().setSelection(currentSeason);
    }

    /** An episode picker's row label (#195): the episode's name plus its watched/resume state, guest-denied records silent. */
    private String episodeLabel(IptvProgress ep) {
        IptvProgress saved = IptvProgress.stored(this, ep);
        return ep.name + EpisodeCard.watchSuffix(
                EpisodeCard.watchOf(saved, IptvProgress.kidsDenied(this, saved)), saved == null ? 0 : saved.position);
    }

    /** A season picker's row label (#195): "Season N", with a check when any episode in it is finished and guest-visible. */
    private String seasonName(int season, List<IptvProgress> eps) {
        boolean watched = false;
        if (eps != null) {
            java.util.List<IptvProgress> saved = new ArrayList<>();
            for (IptvProgress ep : eps) saved.add(IptvProgress.stored(this, ep));
            watched = EpisodeCard.anyWatched(saved, p -> IptvProgress.kidsDenied(this, p));
        }
        return "Season " + season + (watched ? " ✓" : "");
    }

    private void showEpisodeList(int season) {
        if (episodeCache == null || item == null) return;
        List<IptvProgress> group = new ArrayList<>();
        List<IptvProgress> all = episodeCache.get(season);
        if (all != null) for (IptvProgress ep : all)
            if (!Access.hidden(this, Access.title(ep.scope, "episode", ep.id))) group.add(ep);
        if (group.isEmpty()) return;
        String[] names = new String[group.size()];
        int current = -1;
        for (int i = 0; i < group.size(); i++) {
            if (launchedItem != null && group.get(i).id == launchedItem.id) current = i;
            names[i] = episodeLabel(group.get(i));   // #195: watched/resume state, as the title page's cards show it
        }
        if (vod != null) {
            vod.choose("Season " + season,names,current,i -> playEpisodeInPlace(group.get(i)));
            return;
        }
        AlertDialog dialog = Access.dialog(this).setTitle("Season " + season)
                .setItems(names, (d, i) -> {
                    if (group.get(i).id != item.id) playEpisodeInPlace(group.get(i));
                }).create();
        dialog.show();
        if (current >= 0 && dialog.getListView() != null) dialog.getListView().setSelection(current);
    }

    /**
     * An episode change inside the player: the chosen episode plays here — its own
     * failover chain, its own resume point — with no trip back to the title page.
     * The episode being left is checkpointed first, and the speed resets to 1×,
     * as it does for every new title.
     */
    private void playEpisodeInPlace(IptvProgress ep) {
        if (player == null || ep == null || launchedItem == null || ep.id == launchedItem.id) return;
        // Parent series keys + the episode key, kids approval on the parent (R1/#39);
        // the prompt completion rechecks account and decision inside gatePlayback.
        Access.gatePlayback(this,ep.scope,Iptv.SERIES,ep.seriesId,ep.category,ep.id,() -> {
            if (player != null && inFront() && account == IptvAccount.get(this)) switchEpisode(ep);
        });
    }

    private void switchEpisode(IptvProgress ep) {
        saverResumed();   // #105: a new source never inherits the old pause (or its screensaver)
        checkpoint();
        player.stop();
        player.clearMediaItems();
        playWhenReady = true;
        handler.removeCallbacks(watchdog);
        handler.removeCallbacks(tick);
        sources.clear();
        sources.add(ep);
        launchedItem = ep;
        showTransportOnStart = true;
        item = ep;
        applySubtitleStyle();
        if (titleCard != null) titleCard.hideNow();
        getIntent().putExtra("item",ep.json().toString());
        getIntent().removeExtra("restart");
        sourceIndex = 0;
        attempts = 0;
        advancePending = false;
        chainResolved = false;
        pendingSeries = null;
        pendingSeriesAt = 0;
        streamOk = false;
        warmedStart = false;
        carryPosition = -1;
        resumePosition = -1;
        recorded = false;
        completed = false;
        audioTried.clear();
        wantSeason = Failover.seasonOf(ep);
        wantEpisode = Failover.episodeOf(ep);
        contentKey = "";
        setSpeed(Speeds.NORMAL);
        showLoading("Loading " + ep.name);
        updateNextEpisodeButton();
        resolveChain();
        startSource(0);
    }

    // ---- playback speed (#28) ----------------------------------------------------------------------

    private void setSpeed(float value) {
        speed = value;
        if (speedButton != null) speedButton.setText(Speeds.label(speed));
        if (player != null) player.setPlaybackSpeed(speed);
    }

    private void vodSpeed() {
        String[] labels = new String[Speeds.VALUES.length];
        for (int i=0; i<labels.length; i++) labels[i] = Speeds.text(Speeds.VALUES[i]);
        vod.choose("Playback speed", labels, Speeds.indexOf(speed), i -> setSpeed(Speeds.VALUES[i]));
    }

    private void vodAspect() {
        vod.choose("Aspect Ratio", Aspect.NAMES, aspectMode, i -> {
            aspectMode = Aspect.clamp(i);
            getSharedPreferences("player",0).edit().putInt("aspect",aspectMode).apply();
            applyAspect();
        });
    }

    private void vodSettings() {
        if (player == null) return;
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (audioTracks.size()>1) {
            labels.add("Audio track");
            actions.add(this::showAudioPicker);
        }
        if (player.getCurrentTracks().containsType(C.TRACK_TYPE_TEXT)) {
            labels.add("Subtitles"); actions.add(this::vodSubtitles);
        }
        addSubtitleStyleOptions(labels, actions);
        labels.add(L10n.t("Sleep timer")); actions.add(() -> showSleepPicker(true));   // (#37)
        vod.choose(L10n.t("Playback options"),labels.toArray(new String[0]),-1,i->actions.get(i).run());
    }

    /** Apply to Media3 immediately; libVLC reads its options when its engine is created. */
    private void applySubtitleStyle() {
        if (screen != null) SubtitleStyles.apply(screen.getSubtitleView(), SubtitleStyles.effective(this, launchedItem));
    }

    private void chooseOptions(String title, String[] rows, int selected, java.util.function.IntConsumer action) {
        if (liveUi != null) liveUi.choose(title, rows, selected, action);
        else if (vod != null) vod.choose(title, rows, selected, action);
        else VodPanel.choose(this, item == null ? "" : item.name, title, rows, selected, action, null, null);
    }

    private void catchupSettings() {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (player != null && player.getCurrentTracks().containsType(C.TRACK_TYPE_TEXT)) {
            labels.add("Subtitles"); actions.add(this::vodSubtitles);
        }
        addSubtitleStyleOptions(labels, actions);
        chooseOptions(L10n.t("Playback options"), labels.toArray(new String[0]), -1, i -> actions.get(i).run());
    }

    private void liveSettings() {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        addSubtitleStyleOptions(labels, actions);
        labels.add(L10n.t("Sleep timer")); actions.add(() -> showSleepPicker(false));
        chooseOptions(L10n.t("Playback options"), labels.toArray(new String[0]), -1, i -> actions.get(i).run());
    }

    private void addSubtitleStyleOptions(List<String> labels, List<Runnable> actions) {
        String suffix = vlcMode ? L10n.t(" (VLC: next engine start)") : "";
        labels.add(L10n.t("Subtitle size") + suffix); actions.add(() -> subtitleScope(true));
        labels.add(L10n.t("Subtitle background") + suffix); actions.add(() -> subtitleScope(false));
    }

    /** Global changes leave explicit title overrides intact; title changes snapshot both settings. */
    private void subtitleScope(boolean size) {
        String title = L10n.t(size ? "Subtitle size" : "Subtitle background");
        boolean canOverride = launchedItem != null && SubtitleStyle.titleKey(launchedItem.scope,launchedItem.kind,launchedItem.id,launchedItem.seriesId) != null;
        String[] choices = canOverride ? new String[]{"Global default", "This title", "Use global for this title"}
                : new String[]{"Global default"};
        chooseOptions(title + (vlcMode ? L10n.t(" · VLC: next engine start") : ""), L10n.labels(choices), -1, i -> {
            if (i == 2) {
                SubtitleStyles.resetTitle(this, launchedItem);
                applySubtitleStyle();
                return;
            }
            boolean global = i == 0;
            SubtitleStyle current = global ? SubtitleStyles.global(this) : SubtitleStyles.effective(this, launchedItem);
            chooseOptions(title, L10n.labels(size ? SubtitleStyle.SIZE_NAMES : SubtitleStyle.BACKGROUND_NAMES),
                    size ? current.size : current.darkBox ? 1 : 0, selected -> {
                SubtitleStyle next = size ? current.withSize(selected) : current.withBackground(selected == 1);
                if (global) SubtitleStyles.saveGlobal(this, next); else SubtitleStyles.saveTitle(this, launchedItem, next);
                applySubtitleStyle();
            });
        });
    }

    /** The sleep timer's side sheet, for the live and the movie / episode transports alike (#37). */
    private void showSleepPicker(boolean vodTitle) {
        String[] rows = L10n.labels(SleepTimer.pickerLabels(vodTitle));
        java.util.function.IntConsumer pick = i -> {
            SleepHost.pick(this, i, vodTitle);
            if (liveUi != null) liveUi.show();
            else if (vod != null) vod.show();
        };
        if (liveUi != null) liveUi.choose(L10n.t("Sleep timer"), rows, SleepTimer.get().pickerIndex(), pick);
        else if (vod != null) vod.choose(L10n.t("Sleep timer"), rows, SleepTimer.get().pickerIndex(), pick);
    }

    private void vodSubtitles() {
        if (player == null) return;
        List<String> names = new ArrayList<>(); names.add("Off");
        List<TrackSelectionOverride> choices = new ArrayList<>();
        List<String> choiceKeys = new ArrayList<>();   // #113: each pick's remembered key
        int selected = 0;
        for (Tracks.Group group : player.getCurrentTracks().getGroups()) {
            if (group.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int index=0; index<group.length; index++) {
                if (!group.isTrackSupported(index)) continue;
                Format format = group.getTrackFormat(index);
                String name = format.label != null ? format.label : format.language;
                names.add(name != null ? name : "Subtitle track " + (choices.size()+1));
                choices.add(new TrackSelectionOverride(group.getMediaTrackGroup(),index));
                choiceKeys.add(textKeyOf(format));
                if (group.isTrackSelected(index)) selected=choices.size();
            }
        }
        chooseOptions("Subtitles",names.toArray(new String[0]),selected,index -> {
            if (player==null) return;
            androidx.media3.common.TrackSelectionParameters.Builder params = player.getTrackSelectionParameters()
                    .buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT,index==0);
            if (index>0) params.setOverrideForType(choices.get(index-1));
            player.setTrackSelectionParameters(params.build());
            rememberText(index==0 ? AudioTracks.TEXT_OFF : choiceKeys.get(index-1));   // #113: keep the pick
        });
    }

    private void cycleSpeed() {
        setSpeed(Speeds.next(speed));
    }

    /**
     * Browse-with-mini-player from VLC live: the mini-player is an ExoPlayer surface, so
     * the channel is re-warmed on one and parked for it, the way LiveSession.warm does —
     * the picture changes engine at the mini-player, never goes dark.
     */
    private void vlcMinimize() {
        if (vlc == null || !live()) return;
        final IptvProgress current = item;
        handler.removeCallbacks(watchdog);
        vlc.release();
        vlc = null;
        final ExoPlayer warm = LiveSession.create(this, true);
        // R10: the warm player owns the stream from creation (VLC just released
        // it), so no other screen can start a second connection meanwhile.
        LiveSession.claim(warm, account, Iptv.LIVE, current.id);
        warm.setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, true);
        if (!account.playlist()) {
            warm.setMediaItem(MediaItem.fromUri(livePlayable(warm, current, account.client.stream(Iptv.LIVE, current.id, account.liveExtension))));
            warm.prepare();
            LiveSession.park(warm, account, current.id);
            openMiniDiscover(current);
        } else {
            final IptvAccount owner = account;
            final long pending = LiveSession.beginPending(warm, stream -> {
                // Revalidate before parking/opening: same account, still the owner.
                if (!LiveSession.ownsStream(warm) || owner != IptvAccount.get(this)
                        || stream == null || stream.isEmpty()) { LiveSession.release(warm); return; }
                warm.setMediaItem(MediaItem.fromUri(livePlayable(warm, current, stream)));
                warm.prepare();
                LiveSession.park(warm, owner, current.id);
                openMiniDiscover(current);
            });
            new Thread(() -> {
                String url = "";
                try { url = Iptv.get(this).streamUrl(current.id); } catch (java.io.IOException ignored) { }
                final String stream = url;
                runOnUiThread(() -> LiveSession.resolvePending(warm, pending, stream));
            }, "vlc-mini-warm").start();
        }
    }

    private void openMiniDiscover(IptvProgress current) {
        startActivity(new Intent(this,DiscoverActivity.class).setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("mini",current.json().toString()).putExtra(DiscoverActivity.EXTRA_KIND,Iptv.LIVE));
        finish();
    }

    /**
     * The catch-up lookup's failure toast (#128, #122(b)): the step that failed
     * says what is actually unavailable — no server timezone, or no archive for
     * this programme — and any other failure (the panel calls themselves) keeps
     * the old generic sentence unless the failure itself names a known cause,
     * which is then appended. Never raw exception text. Pure.
     */
    static String catchUpFailureText(int stage, Throwable failure) {
        if (stage == 0) return "Catch-up is unavailable: this provider does not report a server timezone.";
        if (stage == 1) return "Catch-up is unavailable for this programme: the provider offers no archive for it.";
        String base = "Catch-up is unavailable for this programme.";
        if (failure == null) return base;
        PlaybackError cause = PlaybackError.fromThrowable(failure);
        return cause.cause == PlaybackError.Cause.UNKNOWN ? base : base + " " + cause.sentence();
    }

    static boolean archiveOffered(JSONArray rows,long start) {
        for(int i=0;rows!=null && i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(row==null || !row.has("has_archive") || Math.abs(GuideData.epochMsFromSeconds(row.optLong("start_timestamp"))-start)>30000)continue;   // #146: as GuideData's reader (#145) — a seconds value past the ceiling wraps into the slot raw, and adjudicated catch-up for a programme it did not name
            String flag=Iptv.clean(row,"has_archive");
            return GuideData.archiveFlag(flag) != 0;
        }
        return true;
    }
    /**
     * The loading scene, shared by the stream's start and the series episode hunt: the title's
     * picture over the whole screen, a dark scrim so the words stay readable, then the spinner
     * and the loading label centred on top. With no picture the scene keeps the plain dark
     * ground it always had.
     */
    private FrameLayout loadingScene(String text) {
        FrameLayout scene = new FrameLayout(this);
        scene.setBackgroundColor(onDemand() ? 0xff171421 : 0xff141b28);
        artSource = null;
        artView = new ImageView(this);
        artView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        scene.addView(artView, new FrameLayout.LayoutParams(-1,-1));
        View scrim = new View(this);
        scrim.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                onDemand() ? new int[]{0x19130e19, 0x45100e17, 0xf20d0a12} :
                        new int[]{0x59000000, 0xA6000000}));
        scene.addView(scrim, new FrameLayout.LayoutParams(-1,-1));
        if (onDemand()) {
            vodOpening = new VodOpening(this);
            vodOpening.prepare(launchedItem, Iptv.SERIES.equals(item.kind) ? text : "Opening stream…");
            scene.addView(vodOpening, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
            loadArt();
            return scene;
        }
        LinearLayout column = new LinearLayout(this);
        column.setGravity(Gravity.CENTER);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(new ProgressBar(this));
        loadingLabel = new TextView(this);
        loadingLabel.setText(text);
        loadingLabel.setTextColor(-1);
        loadingLabel.setGravity(Gravity.CENTER);
        column.addView(loadingLabel);
        scene.addView(column, new FrameLayout.LayoutParams(-1,-1));
        loadArt();
        return scene;
    }

    /**
     * The loading scene's picture: the title's hero (its backdrop) when it has one, else its own
     * art — a movie's poster, an episode's still, a channel's picture — prepared by
     * ArtStage.cover, so wide art fills the screen and a poster stands whole over a blurred
     * fill, never sliced. Only what the image cache already holds or fetches in the background:
     * the stream never waits for the picture, and a late or missing one simply leaves the
     * scene's plain ground.
     */
    private void loadArt() {
        if (item == null || artView == null) return;
        String url = LoadingArt.choose(item.backdrop, item.art);
        boolean logo = live() && (item.backdrop == null || item.backdrop.isEmpty() || Artwork.sameImage(item.backdrop,item.art));
        // #107: the full-screen loading picture at full-screen size (w1280 wide/still, w780
        // poster-form — never a stretched stored thumbnail). The small live-logo card keeps
        // its own address and size.
        if (!logo) url = Artwork.fullBleed(url, item.seriesId > 0 ? item.backdrop : item.art);
        final String shownUrl = url;
        if (logo) {
            artView.setScaleType(ImageView.ScaleType.FIT_CENTER);
            FrameLayout.LayoutParams card = new FrameLayout.LayoutParams(
                    getResources().getDisplayMetrics().widthPixels / 5, getResources().getDisplayMetrics().heightPixels / 6);
            card.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            card.topMargin = getResources().getDisplayMetrics().heightPixels / 6;
            artView.setLayoutParams(card);
        } else {
            artView.setScaleType(ImageView.ScaleType.CENTER_CROP);
            artView.setLayoutParams(new FrameLayout.LayoutParams(-1,-1));
        }
        if (!url.equals(loadingArtUrl)) {
            loadingArtUrl = url;
            artSource = null;
            artView.setImageDrawable(null);
            if (fillView != null) {
                fillView.setImageDrawable(null);
                fillView.setVisibility(View.GONE);
            }
        }
        if (url.isEmpty()) return;
        android.graphics.Bitmap image = ImageCache.get(url, this::loadArt, null, 1280);
        if (image == null || image == artSource || isDestroyed()) return;
        artSource = image;
        if (logo) { artView.setImageBitmap(image); return; }
        new Thread(() -> {
            android.graphics.Bitmap covered = null, fill = null;
            try { covered = ArtStage.cover(image); } catch (RuntimeException | OutOfMemoryError ignored) {}
            try { fill = blurredFill(image); } catch (RuntimeException | OutOfMemoryError ignored) {}
            final android.graphics.Bitmap out = covered, fillOut = fill;
            runOnUiThread(() -> {
                if (isDestroyed() || !shownUrl.equals(loadingArtUrl) || artSource != image) return;
                if (out != null && artView != null) artView.setImageBitmap(out);
                if (fillOut != null && fillView != null) {
                    fillView.setImageBitmap(fillOut);
                    applyAspect();   // the fill shows only where the mode leaves bars
                }
            });
        }, "loading-art").start();
    }
    private void minimize(){
        if(player==null || !live())return;
        player.removeListener(playbackListener);screen.setPlayer(null);
        LiveSession.park(player,account,item.id);player=null;
        startActivity(new Intent(this,DiscoverActivity.class).setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("mini",item.json().toString()).putExtra(DiscoverActivity.EXTRA_KIND,Iptv.LIVE));
        finish();
    }
    /** The current source works: stop the watchdog, hide the loading scene, remember the source. */
    private void markPlaying() {
        if (streamOk) return;
        streamOk = true;
        lastFailure = PlaybackError.unknown();   // #122: this source framed; its failure story is over
        relayFailure = null;
        stallWatch.reset();   // #114: from the first frame on, a silent stall is a failed source
        stallGeneration = SleepHost.generation();
        handler.removeCallbacks(stallTick);
        handler.postDelayed(stallTick, StallWatch.POLL_MS);
        // #105: a player adopted already paused fires no pause event — arm its clock here.
        if (vod != null && player != null && !player.getPlayWhenReady()) saverPaused();
        handler.removeCallbacks(watchdog);
        if (loading != null) loading.setVisibility(View.GONE);
        showTitleCard();   // the name stays on screen after the transport rests (#32)
        if (vod != null && showTransportOnStart) {
            showTransportOnStart = false;
            vod.show();
        }
        Failover.rememberSource(this, contentKey, item);
        if (liveViaRelay) LiveRelayManager.noteProven(vlcMode ? vlc : player);   // the relay served this channel well (#61)
        if (live()) {
            lastChannel.played(item.id);               // Last goes back to the channel before this one (#38)
            // #95: one continuous viewing counts once — a warmed preview stream was
            // recorded by its preview; a still-pending adopted start records here.
            if (!warmedStart || adoptedPendingUnrecorded) IptvProgress.rememberLive(this, item);
            adoptedPendingUnrecorded = false;
            updateNowNext();                          // the chrome's Now/Next lines follow the channel (#27)
            if (liveUi != null && showTransportOnStart) {   // the title block and pills appear with the channel (#29)
                showTransportOnStart = false;
                liveUi.show();
            }
        }
    }

    private void armWatchdog() {
        handler.removeCallbacks(watchdog);
        handler.postDelayed(watchdog, Failover.FIRST_FRAME_TIMEOUT_MS);
    }

    // ---- audio tracks (.15) ------------------------------------------------------------------
    // Every audio track in the stream is loaded and listed; the one that plays is the user's
    // remembered pick for this content when there is one, else the most hearable track the box
    // can decode (plain stereo before surround formats it may not handle). A pick that proves
    // undecodable falls to the next track of the same source before the source itself is
    // given up on — the silent-channel fix, kept inside the .14 failover chain's rules.

    /** The current item's audio tracks, in stream order, with a way back to each player track. */
    private void audioSnapshot(Tracks tracks) {
        currentTracks = tracks;
        audioTracks.clear();
        audioRefs.clear();
        if (tracks != null) {
            List<Tracks.Group> groups = tracks.getGroups();
            for (int g = 0; g < groups.size(); g++) {
                Tracks.Group group = groups.get(g);
                if (group.getType() != C.TRACK_TYPE_AUDIO) continue;
                for (int t = 0; t < group.length; t++) {
                    Format f = group.getTrackFormat(t);
                    audioTracks.add(new AudioTracks.Track(f.sampleMimeType, f.language, f.channelCount, decodable(f)));
                    audioRefs.add(new int[]{g, t});
                }
            }
        }
        updateAudioButton();
    }

    /** A decoder for this format exists on the box (unknown counts as yes: never demote on a guess). */
    private static boolean decodable(Format f) {
        if (f.sampleMimeType == null) return true;
        try { return !MediaCodecUtil.getDecoderInfos(f.sampleMimeType, false, false).isEmpty(); }
        catch (Exception ignored) { return true; }
    }

    /** The snapshot index of the audio track currently selected, or -1. */
    private int selectedAudio() {
        if (currentTracks == null) return -1;
        for (int i = 0; i < audioRefs.size(); i++) {
            int[] ref = audioRefs.get(i);
            List<Tracks.Group> groups = currentTracks.getGroups();
            if (ref[0] < groups.size() && groups.get(ref[0]).isTrackSelected(ref[1])) return i;
        }
        return -1;
    }

    /** Where a remembered audio pick lives: the failover content keys, in their own prefs file. */
    private String audioKey() {
        if (!contentKey.isEmpty()) return contentKey;
        return item == null ? "" : item.kind + "/" + (item.seriesId > 0 ? item.seriesId : item.id);
    }

    private String rememberedAudioKey() {
        if (item == null) return "";
        return getSharedPreferences("iptv_audio_" + item.scope, 0).getString(audioKey(), "");
    }

    private void rememberAudio(AudioTracks.Track track) {
        if (item == null) return;
        getSharedPreferences("iptv_audio_" + item.scope, 0).edit()
                .putString(audioKey(), AudioTracks.keyOf(track)).apply();
    }

    /** Puts the remembered / most hearable track on, when the player's own pick is a worse one. */
    private void applyAudioPreference() {
        if (player == null || audioTracks.size() < 2) return;
        List<Integer> order = AudioTracks.order(audioTracks, rememberedAudioKey());
        if (order.isEmpty() || order.get(0) == selectedAudio()) return;
        selectAudio(order.get(0));
    }

    // ---- remembered subtitle track (#113): the picker's choice (a track, or Off) is kept
    // beside the audio pick, under a "text:" key in the same per-source store, and put
    // back on when the same content plays again. No remembered pick leaves the player's
    // own default untouched, exactly as with audio.

    private String textPrefsKey() { return "text:" + audioKey(); }

    private static String textKeyOf(Format f) {
        return AudioTracks.textKeyOf(f.language, f.label, f.sampleMimeType);
    }

    private void rememberText(String key) {
        if (item == null) return;
        getSharedPreferences("iptv_audio_" + item.scope, 0).edit()
                .putString(textPrefsKey(), key).apply();
    }

    /** Puts the remembered subtitle track (or Off) on, when the player's own pick differs. */
    private void applyTextPreference() {
        if (player == null || item == null || currentTracks == null) return;
        String want = getSharedPreferences("iptv_audio_" + item.scope, 0).getString(textPrefsKey(), "");
        if (want.isEmpty()) return;
        if (AudioTracks.TEXT_OFF.equals(want)) {
            if (!currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT)) return;
            player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build());
            return;
        }
        for (Tracks.Group group : currentTracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int t = 0; t < group.length; t++) {
                if (!group.isTrackSupported(t) || !want.equals(textKeyOf(group.getTrackFormat(t)))) continue;
                if (group.isTrackSelected(t)) return;
                player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .setOverrideForType(new TrackSelectionOverride(group.getMediaTrackGroup(), t)).build());
                return;
            }
        }
    }

    // ---- audio tracks on VLC (#22) ---------------------------------------------------------
    // VLC enumerates its own audio tracks once playback starts. The pick is remembered in
    // the same store as the ExoPlayer picks, under a "vlc:" key (the track's name), so the
    // two engines never mistake each other's keys. There is no decodability ranking here —
    // decoding what ExoPlayer could not is the whole point of the engine — so the default
    // is VLC's own choice, and only a remembered pick overrides it.

    private void vlcAudioSnapshot() {
        if (vlc == null) return;
        vlcAudio.clear();
        Collections.addAll(vlcAudio, vlc.audioTracks());
        updateAudioButton();
    }

    private static String vlcAudioKey(org.videolan.libvlc.MediaPlayer.TrackDescription td) {
        return "vlc:" + (td == null || td.name == null ? "" : td.name);
    }

    private void applyVlcAudioPreference() {
        if (vlc == null || vlcAudio.size() < 2) return;
        String want = rememberedAudioKey();
        if (!want.startsWith("vlc:")) return;
        for (org.videolan.libvlc.MediaPlayer.TrackDescription td : vlcAudio)
            if (vlcAudioKey(td).equals(want) && td.id != vlc.audioTrack()) vlc.setAudioTrack(td.id);
    }

    private int selectedVlcAudio() {
        if (vlc == null) return -1;
        int id = vlc.audioTrack();
        for (int i = 0; i < vlcAudio.size(); i++) if (vlcAudio.get(i).id == id) return i;
        return -1;
    }

    private String vlcTrackLabel(int i) {
        org.videolan.libvlc.MediaPlayer.TrackDescription td = vlcAudio.get(i);
        String name = td.name == null ? "" : td.name.trim();
        return name.isEmpty() ? "Audio track " + (i + 1) : name;
    }

    private void showVlcAudioPicker() {
        if (vlc == null || vlcAudio.size() < 2) return;
        int selected = selectedVlcAudio();
        String[] names = new String[vlcAudio.size()];
        for (int i = 0; i < names.length; i++)
            names[i] = (i == selected ? "▶ " : "") + vlcTrackLabel(i);
        if (liveUi != null) {
            for (int i = 0; i < names.length; i++) names[i] = vlcTrackLabel(i);
            liveUi.choose("Audio track", names, selected, i -> {
                if (vlc == null || i >= vlcAudio.size()) return;
                vlc.setAudioTrack(vlcAudio.get(i).id);
                if (item != null) getSharedPreferences("iptv_audio_" + item.scope, 0).edit()
                        .putString(audioKey(), vlcAudioKey(vlcAudio.get(i))).apply();
                updateAudioButton();
            });
            return;
        }
        AlertDialog dialog = Access.dialog(this).setTitle("Audio track").setItems(names, (d, i) -> {
            vlc.setAudioTrack(vlcAudio.get(i).id);
            if (item != null) getSharedPreferences("iptv_audio_" + item.scope, 0).edit()
                    .putString(audioKey(), vlcAudioKey(vlcAudio.get(i))).apply();
            updateAudioButton();
        }).create();
        dialog.show();
        // #131: focus lands on the playing track, as the overlay sheets already did.
        if (selected >= 0 && dialog.getListView() != null) dialog.getListView().setSelection(selected);
    }

    private void selectAudio(int snapshotIndex) {
        if (player == null || currentTracks == null || snapshotIndex < 0 || snapshotIndex >= audioRefs.size()) return;
        int[] ref = audioRefs.get(snapshotIndex);
        List<Tracks.Group> groups = currentTracks.getGroups();
        if (ref[0] >= groups.size()) return;
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .setOverrideForType(new TrackSelectionOverride(groups.get(ref[0]).getMediaTrackGroup(), ref[1]))
                .build());
    }

    /** A failure that belongs to an audio track, not to the source carrying it. */
    private static boolean audioError(PlaybackException error) {
        int code = error.errorCode;
        return code == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                || code == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED
                || code == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED
                || code == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED;
    }

    /**
     * The playing (or chosen) audio track cannot be decoded: mark it, and put the next track
     * of the SAME source on, in preference order. False when no untried track is left — the
     * failure is then the source's, and the failover chain takes it.
     */
    private boolean tryNextAudioTrack() {
        if (player == null || audioTracks.size() < 2) return false;
        int current = selectedAudio();
        if (current >= 0) audioTried.add(AudioTracks.keyOf(audioTracks.get(current)));
        for (int candidate : AudioTracks.order(audioTracks, rememberedAudioKey())) {
            if (audioTried.contains(AudioTracks.keyOf(audioTracks.get(candidate)))) continue;
            long position = live() ? -1 : player.getCurrentPosition();
            if (position > 0) carryPosition = Math.max(carryPosition, position);
            streamOk = false;
            selectAudio(candidate);
            showLoading("That audio track didn't work — trying " + AudioTracks.label(audioTracks.get(candidate)) + "…");
            if (position > 0) player.seekTo(position);
            player.prepare();
            armWatchdog();
            return true;
        }
        return false;
    }

    private void updateAudioButton() {
        if (liveUi != null) liveUi.audio(vlcMode ? vlcAudio.size() >= 2 : audioTracks.size() >= 2);
        if (audioButton == null) return;
        int selected = selectedAudio();
        audioButton.setText("Audio" + (selected >= 0 ? ": " + AudioTracks.label(audioTracks.get(selected)) : ""));
        if (audioTracks.size() < 2) audioButton.setVisibility(View.GONE);
        else if (screen != null && screen.isControllerFullyVisible()) audioButton.setVisibility(View.VISIBLE);
    }

    /** The picker: every audio track the stream carries, the playing one marked. */
    private void showAudioPicker() {
        if (vlcMode) { showVlcAudioPicker(); return; }
        if (audioTracks.size() < 2 || player == null) return;
        int selected = selectedAudio();
        String[] names = new String[audioTracks.size()];
        for (int i = 0; i < names.length; i++)
            names[i] = (i == selected ? "▶ " : "") + AudioTracks.label(audioTracks.get(i));
        if (vod != null) {
            for (int i=0;i<names.length;i++) names[i]=AudioTracks.label(audioTracks.get(i));
            vod.choose("Audio track",names,selected,i -> {
                if (i >= audioTracks.size()) return;
                selectAudio(i); rememberAudio(audioTracks.get(i));
            });
            return;
        }
        if (liveUi != null) {
            for (int i = 0; i < names.length; i++) names[i] = AudioTracks.label(audioTracks.get(i));
            liveUi.choose("Audio track", names, selected, i -> {
                if (i >= audioTracks.size()) return;
                selectAudio(i); rememberAudio(audioTracks.get(i));
                updateAudioButton();
            });
            return;
        }
        AlertDialog dialog = Access.dialog(this).setTitle("Audio track").setItems(names, (d, i) -> {
            selectAudio(i);
            rememberAudio(audioTracks.get(i));
            updateAudioButton();
        }).create();
        dialog.show();
        // #131: focus lands on the playing track, as the overlay sheets already did.
        if (selected >= 0 && dialog.getListView() != null) dialog.getListView().setSelection(selected);
    }

    private void showLoading(String text) {
        if (vod != null) vod.hide();
        if (liveUi != null) liveUi.hide();
        if (titleCard != null) titleCard.hideNow();
        if (vodOpening != null) vodOpening.prepare(launchedItem, text);
        else if (loadingLabel != null) loadingLabel.setText(text);
        if (loading != null) loading.setVisibility(View.VISIBLE);
        loadArt();
    }

    /**
     * How many sources this content has, once the chain is known: the ones already in hand plus
     * one for each duplicate series entry still to probe (each holds this same episode once).
     * -1 while the hunt is still running — the announcement then leaves the total out.
     */
    private int totalSources() {
        if (!chainResolved) return -1;
        int total = sources.size();
        if (pendingSeries != null) total += pendingSeries.size() - pendingSeriesAt;
        return total;
    }

    /**
     * What the loading scene says while a source starts. Every attempt is announced from the
     * first (.15): "Trying source 1 of 8", then "Source 1 didn't work — trying source 2 of 8…".
     * A switch after playback already started returns this same scene, so the notice is the
     * one the user sees — never a silent restart.
     */
    private String sourceLabel(IptvProgress src) {
        if (attempts <= 1) return vodOpening != null ? Failover.tryingLabel(1, totalSources()) :
                Failover.firstLabel(src.name, totalSources());
        return Failover.nextLabel(attempts, totalSources(), effectiveFailure().detail());   // #122: say why
    }

    /** The playback decision for one chain source (R1): episodes resolve to their parent. */
    private PlaybackGate.Decision sourceDecision(IptvProgress src) {
        String kind = src.seriesId > 0 ? Iptv.SERIES : ("series".equals(src.kind) ? Iptv.SERIES : src.kind);
        int id = src.seriesId > 0 ? src.seriesId : src.id;
        return Access.playbackCheck(this,src.scope,kind,id,src.category,src.seriesId > 0 ? src.id : 0);
    }

    /**
     * Failover boundary (R1): a source that is hidden, kids-denied, or locked
     * without a grant is skipped — never prompted for mid-chain, never played.
     * Only the very first start may prompt (the launch gate normally already did).
     * Returns true when the caller must stop starting this source.
     */
    private boolean sourceBlocked(int index, IptvProgress src) {
        PlaybackGate.Decision d = sourceDecision(src);
        if (PlaybackGate.allowed(d)) return false;
        if (d == PlaybackGate.Decision.NEED_PATTERN && index == 0 && attempts == 0 && sourceIndex == 0) {
            String kind = src.seriesId > 0 ? Iptv.SERIES : ("series".equals(src.kind) ? Iptv.SERIES : src.kind);
            int id = src.seriesId > 0 ? src.seriesId : src.id;
            Access.gatePlayback(this,src.scope,kind,id,src.category,src.seriesId > 0 ? src.id : 0,
                    () -> startSource(index));
            return true;
        }
        if (!advanceSource()) showPlayError();
        return true;
    }

    /** Starts one source of the chain: the launched item first, an equivalent entry after a failure. */
    private void startSource(int index) {
        if (vlcMode) { startSourceVlc(index); return; }
        if (index < 0 || index >= sources.size()) return;   // #112: no such source — never index the chain bare
        sourceIndex = index;
        if (index < sources.size() && sourceBlocked(index, sources.get(index))) return;
        if (player != null) LiveSession.claim(player, account, sources.get(index).kind, sources.get(index).id);
        IptvProgress src = sources.get(index);
        final long request = ++sourceGeneration;
        item = src;
        streamOk = false;
        attempts++;
        audioTried.clear();   // a new source gets its own audio tracks judged afresh
        if (player != null) player.setTrackSelectionParameters(player.getTrackSelectionParameters()
                .buildUpon().clearOverridesOfType(C.TRACK_TYPE_AUDIO).build());
        if (carryPosition >= 0) resumePosition = carryPosition;
        showLoading(sourceLabel(src));
        sleepGenerationAtStart = SleepHost.generation();
        if (account.playlist()) {
            final ExoPlayer requested = player;
            new Thread(() -> {
                String url = "";
                try { url = Iptv.get(this).streamUrl(src.id); } catch (java.io.IOException ignored) { }
                final String stream = url;
                runOnUiThread(() -> {
                    if (sourceGeneration != request || SleepHost.generation() != sleepGenerationAtStart || player != requested || item != src || account != IptvAccount.get(this) || isFinishing() || isDestroyed()) return;
                    if (stream == null || stream.isEmpty()) { lastFailure = PlaybackError.unknown(); if (!advanceSource()) showPlayError(); }   // #122
                    else startStream(noteLiveStart(requested, src, stream));
                });
            }, "playlist-stream").start();
        } else {
            String ext = live() ? account.liveExtension : src.extension;
            startStream(noteLiveStart(player, src, account.client.stream(src.kind, src.id, ext)));
        }
        armWatchdog();
    }

    /** Live sources play through the timeshift relay when it can run (#40); else direct. */
    private String livePlayable(Object owner, IptvProgress src, String url) {
        return live() ? LiveRelayManager.playable(this, owner, src.scope, Iptv.LIVE, src.id, url) : url;
    }

    /**
     * Starts one live source and remembers how it started (#61): the direct URL for a
     * possible relay fail-open, whether the relay carried this play, and a fresh
     * one-shot fallback budget for the play.
     */
    private String noteLiveStart(Object owner, IptvProgress src, String url) {
        String playable = livePlayable(owner, src, url);
        if (live()) {
            liveDirectUrl = url;
            relayFailure = null;   // #122: a fresh play, a fresh failure story
            liveViaRelay = playable != null && !playable.equals(url);
            relayFallbackTried = false;
            // #94: if buffering is turned off in settings while this channel relays,
            // the manager stops the relay and this hook reloads the same channel direct.
            if (liveViaRelay) LiveRelayManager.watchBufferOff(owner, () -> runOnUiThread(this::bufferOffToDirect));
        }
        return playable;
    }

    /**
     * The relayed play failed before it could serve: stop this player's relay and
     * replay the SAME source from its direct provider URL, once (#61). The failover
     * chain is not advanced and the transport then reads buffering as unavailable
     * for this channel (see {@link #timeshiftStatus}). False when this play did not
     * come through the relay or the one fallback is spent — the caller fails over.
     */
    private boolean tryRelayDirectFallback() {
        if (!live() || !liveViaRelay || relayFallbackTried || liveDirectUrl == null || item == null) return false;
        Object owner = vlcMode ? vlc : player;
        if (owner == null) return false;
        relayFallbackTried = true;
        liveViaRelay = false;
        LiveRelay relayNow = LiveRelayManager.current();   // #122: keep the cause the relay named for this URL
        relayFailure = relayNow != null ? relayNow.upstreamFailure() : null;
        LiveRelayManager.noteFailure(owner, item.scope, Iptv.LIVE, item.id, liveDirectUrl);
        boolean wasPlaying = streamOk;   // #114: a fallback mid-play must say so over the frozen frame
        streamOk = false;
        if (vlcMode && vlc != null) {
            vlc.play(liveDirectUrl);
        } else if (player != null) {
            player.setMediaItem(MediaItem.fromUri(liveDirectUrl));
            player.prepare();
            player.setPlayWhenReady(true);
        } else {
            return false;
        }
        if (wasPlaying) showLoading("Live buffering stopped — trying this channel direct…");
        armWatchdog();   // a direct play that also never frames still fails over, on time
        return true;
    }

    /**
     * Buffering was turned off in settings mid-play (#94): the relay is already stopped
     * by {@link LiveRelayManager#bufferingTurnedOff}; reload the SAME channel from its
     * direct provider URL so it continues in direct mode (brief interruption, no pause/
     * scrub/playing line — the transport's honest wording covers it, #61). No failover
     * advance and no session blacklist: unlike the failure fallback above, turning
     * buffering back on relays this channel again. The pause state is kept.
     */
    private void bufferOffToDirect() {
        if (!live() || !liveViaRelay || liveDirectUrl == null || item == null) return;
        boolean paused = livePaused();
        boolean wasPlaying = streamOk;   // #133: same announcement as the failure fallback below
        liveViaRelay = false;
        relayFallbackTried = true;
        streamOk = false;
        if (vlcMode && vlc != null) {
            vlc.play(liveDirectUrl);
            if (paused) vlc.pause();
        } else if (player != null) {
            player.setMediaItem(MediaItem.fromUri(liveDirectUrl));
            player.prepare();
            player.setPlayWhenReady(!paused);
        } else {
            return;
        }
        // #133: a playing channel reloading direct must say so over the frozen frame,
        // exactly like tryRelayDirectFallback — silently swapping the source read as a hang.
        if (wasPlaying) showLoading("Live buffering stopped — trying this channel direct…");
        armWatchdog();   // a direct play that also never frames still fails over, on time
        liveChrome(true);
    }

    /** One source of the chain on VLC: same bookkeeping, same announcements, VLC's play call. */
    private void startSourceVlc(int index) {
        if (index < 0 || index >= sources.size()) return;   // #112: no such source — never index the chain bare
        sourceIndex = index;
        if (index < sources.size() && sourceBlocked(index, sources.get(index))) return;
        if (index < sources.size()) restartVlcForStyle(sources.get(index));
        if (vlc != null) LiveSession.claim(vlc, account, Iptv.LIVE, sources.get(index).id);
        IptvProgress src = sources.get(index);
        final long request = ++sourceGeneration;
        item = src;
        streamOk = false;
        attempts++;
        vlcAudio.clear();
        updateAudioButton();
        showLoading(sourceLabel(src));
        sleepGenerationAtStart = SleepHost.generation();
        if (account.playlist()) {
            final VlcLive.Player requested = vlc;
            new Thread(() -> {
                String url = "";
                try { url = Iptv.get(this).streamUrl(src.id); } catch (java.io.IOException ignored) { }
                final String stream = url;
                runOnUiThread(() -> {
                    if (sourceGeneration != request || SleepHost.generation() != sleepGenerationAtStart || vlc != requested || item != src || account != IptvAccount.get(this) || isFinishing() || isDestroyed()) return;
                    if (stream == null || stream.isEmpty()) { lastFailure = PlaybackError.unknown(); if (!advanceSource()) showPlayError(); }   // #122
                    else vlc.play(noteLiveStart(requested, src, stream));
                });
            }, "playlist-stream").start();
        } else {
            vlc.play(noteLiveStart(vlc, src, account.client.stream(src.kind, src.id, account.liveExtension)));
        }
        armWatchdog();
    }

    /**
     * The current source failed: move to the next source of the SAME content, if one is left.
     * Returns false when the chain is exhausted and the error surface should show instead.
     */
    private boolean advanceSource() {
        if (archived() || (player == null && vlc == null) || isFinishing() || isDestroyed()) return false;
        // Once a source has failed, no pending URL lookup from it may start later,
        // including while probing alternatives or showing an exhausted-chain error.
        sourceGeneration++;
        if (!live() && player != null && player.getCurrentPosition() > 0)
            carryPosition = Math.max(carryPosition, player.getCurrentPosition());
        handler.removeCallbacks(watchdog);
        // No cap (.15): every source found for this content gets its try.
        if (sourceIndex + 1 < sources.size()) { startSource(sourceIndex + 1); return true; }
        if (pendingSeries != null && pendingSeriesAt < pendingSeries.size()) { probeNextSeries(); return true; }
        if (!chainResolved) {   // the candidate hunt is still running: wait for it on the loading scene
            advancePending = true;
            showLoading(Failover.tryingLabel(attempts + 1, -1));
            return true;
        }
        return false;
    }

    /** Every source failed: the existing error surface, its Retry now restarting the whole chain. */
    private void showPlayError() {
        if (isFinishing() || isDestroyed()) return;
        handler.removeCallbacks(watchdog);
        // #122: name the cause the engines actually reported, and how many
        // sources were tried — never speculate about why (the old dialog
        // guessed "offline, or your account may have reached its limit").
        PlaybackError failure = effectiveFailure();
        String tried = attempts > 0 ? " Tried " + attempts + (attempts == 1 ? " source" : " sources") + " for this content." : "";
        if (vodOpening != null) {
            vod.hide();
            loading.setVisibility(View.VISIBLE);
            vodOpening.failure(failure.sentence() + tried, this::restartChain, this::finish);
            return;
        }
        if (loading != null) loading.setVisibility(View.GONE);
        Access.dialog(this).setTitle("Could not play this stream")
                .setMessage(failure.sentence() + tried)
                .setPositiveButton("Retry",(d,i) -> restartChain())
                .setNegativeButton("Back",(d,i) -> finish()).setOnCancelListener(d -> finish()).show();
    }

    private void restartChain() {
        if ((player == null && vlc == null) || sources.isEmpty()) return;
        lastFailure = PlaybackError.unknown();   // #122: a fresh chain, a fresh failure story
        relayFailure = null;
        attempts = 0;
        advancePending = false;
        pendingSeriesAt = 0;
        startSource(0);
    }


    private IptvProgress progressFor(Catalog.Title t) {
        IptvProgress p = new IptvProgress(item.scope, t.type, t.id, 0, t.title, t.extension, t.poster());
        p.category = t.iptvGroup;
        p.rating = t.rating;
        p.backdrop = hero(t);
        return p;
    }

    /**
     * Builds the failover chain off the main thread, from the local catalog only: equivalent
     * entries for a movie or channel, duplicate series entries for an episode (their episode
     * lists are probed later, one at a time, only if a failure actually needs them). The source
     * that worked last time for this content goes first.
     */
    private void resolveChain() {
        if (archived()) { chainResolved = true; return; }
        final IptvProgress launched = launchedItem;
        final int generation = ++chainGeneration;
        final int seasonNumber = wantSeason, episodeNumber = wantEpisode;
        probing = false;
        new Thread(() -> {
            List<IptvProgress> alternates = new ArrayList<>();
            List<Catalog.Title> series = null;
            String key = contentKey;
            IptvProgress remembered = null;
            try {
                Iptv db = Iptv.get(this);
                if (launched.seriesId > 0) {
                    Catalog.Title parent = db.cachedTitle(Iptv.SERIES, launched.seriesId);
                    String parentName = parent != null ? parent.title : "";
                    String idKey = "episode:id" + launched.seriesId + ":" + seasonNumber + ":" + episodeNumber;
                    key = parentName.isEmpty() ? idKey : Failover.episodeKey(parentName, seasonNumber, episodeNumber);
                    java.util.List<Catalog.Title> parents = db.equivalents(Iptv.SERIES, launched.seriesId);
                    series = new ArrayList<>();
                    for (Catalog.Title p : parents)
                        if (Access.playbackAllowed(this,p.iptvScope,p.type,p.id,p.iptvGroup,0)) series.add(p);
                    remembered = Failover.remembered(this, launched.scope, key);
                    if (remembered == null && !parentName.isEmpty())
                        remembered = Failover.remembered(this, launched.scope, idKey);
                    // Old remembered entries may have been saved by the former loose matcher.
                    // Do not start a different episode when its season cannot be established.
                    if (remembered != null && !Failover.sameSource(launched, remembered)
                            && !Failover.sameEpisode(launched, remembered)) remembered = null;
                } else {
                    String kind = Iptv.LIVE.equals(launched.kind) ? Iptv.LIVE : Iptv.MOVIE;
                    // R1: the chain only ever holds sources this TV may play right now —
                    // hidden, kids-denied and locked-without-grant entries are left out.
                    for (Catalog.Title t : db.equivalents(kind, launched.id))
                        if (Access.playbackAllowed(this,t.iptvScope,t.type,t.id,t.iptvGroup,0)) alternates.add(progressFor(t));
                    remembered = Failover.remembered(this, launched.scope, key);
                }
            } catch (java.io.IOException ignored) { /* No catalog, no chain: the launched source plays alone. */ }
            final List<IptvProgress> alts = alternates;
            final List<Catalog.Title> seriesFinal = series;
            final String keyFinal = key;
            final IptvProgress rem = remembered;
            runOnUiThread(() -> {
                if (generation != chainGeneration || isFinishing() || isDestroyed() || (player == null && vlc == null)) return;
                contentKey = keyFinal;
                pendingSeries = seriesFinal;
                chainResolved = true;
                List<IptvProgress> ordered = Failover.order(launched, rem, alts);
                boolean swapped = false;
                if (!advancePending && !warmedStart && !streamOk && sourceIndex == 0 && attempts <= 1
                        && rem != null && !Failover.sameSource(rem, item) && sources.size() == 1) {
                    // Nothing has played yet: the remembered source takes the first try after all.
                    // #133: the preempted first start announced and counted an attempt that
                    // never failed — reset both, so the remembered source is announced as
                    // source 1 (not "Source 1 didn't work — trying source 2") and the
                    // exhausted-chain count never includes the phantom try.
                    attempts = 0;
                    lastFailure = PlaybackError.unknown();
                    sources.clear();
                    sources.addAll(ordered);
                    startSource(0);
                    swapped = true;
                }
                if (!swapped) {
                    List<IptvProgress> merged = new ArrayList<>(sources.subList(0, sourceIndex + 1));
                    for (IptvProgress p : ordered) {
                        boolean seen = false;
                        for (IptvProgress q : merged) if (Failover.sameSource(q, p)) { seen = true; break; }
                        if (!seen) merged.add(p);
                    }
                    sources.clear();
                    sources.addAll(merged);
                }
                if (advancePending) {
                    advancePending = false;
                    if (!advanceSource()) showPlayError();
                } else if (!streamOk && loading != null && loading.getVisibility() == View.VISIBLE) {
                    // The total is known now: the announcement on screen gains its "of N".
                    showLoading(sourceLabel(item));
                    applyAudioPreference();   // the content key is final now too: a remembered track can land
                    applyTextPreference();
                    applyVlcAudioPreference();
                }
            });
        }, "failover-chain").start();
    }

    /**
     * Episode failover, one duplicate series entry at a time: load its episodes (the same call
     * the episode picker makes) and keep the one that is the SAME season and episode — never
     * the next episode, never a different one.
     */
    private void probeNextSeries() {
        showLoading(Failover.tryingLabel(attempts + 1, totalSources()));
        final IptvAccount forAccount = account;
        if (probing) return;
        probing = true;
        final int generation = chainGeneration;
        final List<Catalog.Title> alternatives = pendingSeries;
        final int first = pendingSeriesAt;
        final IptvProgress wanted = launchedItem;
        new Thread(() -> {
            IptvProgress found = null;
            int at = first;
            while (at < alternatives.size() && found == null) {
                Catalog.Title seriesTitle = alternatives.get(at++);
                IptvProgress parent = new IptvProgress(wanted.scope, Iptv.SERIES, seriesTitle.id, 0,
                        seriesTitle.title, seriesTitle.extension, seriesTitle.poster());
                parent.category = seriesTitle.iptvGroup;
                parent.backdrop = hero(seriesTitle);
                try {
                    SortedMap<Integer,List<IptvProgress>> seasons = loadEpisodes(this, forAccount, parent);
                    for (List<IptvProgress> episodes : seasons.values()) {
                        for (IptvProgress ep : episodes) if (Failover.sameEpisode(wanted, ep)) { found = ep; break; }
                        if (found != null) break;
                    }
                } catch (Exception ignored) { /* That entry cannot even list its episodes: try the next. */ }
            }
            final IptvProgress ep = found;
            final int next = at;
            runOnUiThread(() -> {
                if (generation != chainGeneration || isFinishing() || isDestroyed() || (player == null && vlc == null)) return;
                probing = false;
                pendingSeriesAt = next;
                if (ep != null) { sources.add(ep); startSource(sources.size() - 1); }
                else if (!advanceSource()) showPlayError();
            });
        }, "failover-episodes").start();
    }

    private void startStream(String url) {
        handler.removeCallbacks(tick);
        player.setMediaItem(MediaItem.fromUri(url));
        player.setPlaybackSpeed(speed);   // the title's chosen speed (#28); 1× for a new title
        if (!Iptv.LIVE.equals(item.kind)) {
            // #114: capture the resume target once, from the LAUNCHED entry, and reuse it
            // for every later source. Failover alternates are different catalog entries
            // with records of their own (usually none), so seeking item.resume() per source
            // silently restarted at 0 whenever the remembered source swapped in or the
            // first source died before its position was ever read — and "start over" only
            // cleared the launched entry's record. A played position still wins: carry
            // logic in startSource/advanceSource fills resumePosition first.
            if (restart) { item.remove(this); if (resumePosition < 0) resumePosition = 0; }
            if (resumePosition < 0)
                resumePosition = launchedItem != null ? launchedItem.resume(this) : item.resume(this);
            player.seekTo(resumePosition);
        }
        restart = false;
        player.setPlayWhenReady(playWhenReady);
        player.prepare();
        handler.postDelayed(tick,15000);
    }
    private void checkpoint() {
        if (player == null || completed || Iptv.LIVE.equals(item.kind)) return;
        long position = player.getCurrentPosition();
        // #122 resume truth: only a stream that framed may move the resume
        // point or mark watched. A failover source that dies before its
        // first frame sits at the carried seek position in BUFFERING and
        // must not save it (or remember the never-played source).
        if (!IptvProgress.shouldCheckpoint(streamOk, completed, Iptv.LIVE.equals(item.kind), position,
                player.getPlaybackState() == Player.STATE_IDLE)) return;
        item.save(this,position,player.getDuration());
        if (!recorded && IptvProgress.shouldRememberWatched(streamOk, position)) {
            item.remember(this);
            recorded = true;
        }
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (launchedItem != null) state.putString("playingItem",launchedItem.json().toString());
        state.putBoolean("play",player == null ? playWhenReady : player.getPlayWhenReady());
        state.putLong("position",player == null ? resumePosition : player.getCurrentPosition());
        state.putFloat("speed", speed);   // #114: saved beside position/play, restored in onCreate
    }
    /** Registers this screen's sleep surface (R3): live gets its own slot, VOD its own. */
    private void registerSleepPauser() {
        SleepHost.unregister(SleepPolicy.Surface.FOREGROUND_VOD);
        SleepHost.unregister(SleepPolicy.Surface.FOREGROUND_LIVE_BUFFERED);
        SleepHost.unregister(SleepPolicy.Surface.FOREGROUND_LIVE_DIRECT);
        SleepPolicy.Surface surface = live() ? SleepPolicy.Surface.FOREGROUND_LIVE_DIRECT
                : SleepPolicy.Surface.FOREGROUND_VOD;
        SleepHost.register(surface, this::pauseForSleep);
    }

    /**
     * The sleep timer ran out (R3 policy): VOD pauses in place; buffered live
     * pauses INTO the buffer (the relay keeps recording, wake resumes behind
     * live); direct live pauses the engine (wake resumes at the live edge —
     * the paused moment is not retained, and the transport says so).
     * Pending async starts are invalidated first so nothing fires after sleep.
     */
    private void pauseForSleep() {
        sourceGeneration++;
        chainGeneration++;
        if (!live()) {
            if (player != null) {
                player.pause();
                checkpoint();   // #114: save now, don't rely on the pause listener — a buffering player fires no isPlaying change, and the TV goes dark at once
            }
            return;
        }
        if (relay() != null || canTimeshift()) { setLivePaused(true); return; }
        if (vlcMode && vlc != null) { userPaused = true; vlc.pause(); }
        if (player != null) player.pause();
    }

    @Override protected void onStop() {
        saverResumed();   // #105: no screensaver (or ticking clock) outlives this showing
        KeepAwake.drive(getWindow(), awake, false);   // #97: leaving releases (a mini-player re-holds on its host)
        SleepHost.unregister(SleepPolicy.Surface.FOREGROUND_VOD);
        SleepHost.unregister(SleepPolicy.Surface.FOREGROUND_LIVE_BUFFERED);
        SleepHost.unregister(SleepPolicy.Surface.FOREGROUND_LIVE_DIRECT);
        SleepHost.viewingEnded();   // "end of episode" belonged to this viewing
        hideNumber();
        numberEntry.cancel();
        chainGeneration++;
        sourceGeneration++;
        allLoadGeneration++;
        zapLoadGeneration++;
        allPending = null;
        zapPending = null;
        allLoading = false;
        zapLoading = false;
        allChannelList = null;
        zapGroup = null;
        cancelHold();   // #199: no tap/hold lands after the player leaves
        episodeListOpened = false;
        episodeAction = null;
        if (vod != null) { vod.bind(null); showTransportOnStart = true; }
        handler.removeCallbacks(tick);
        handler.removeCallbacks(watchdog);
        handler.removeCallbacks(stallTick);   // #114
        if (liveUi != null) { liveUi.hide(); showTransportOnStart = true; }
        if (titleCard != null) titleCard.hideNow();
        if (vlc != null) {
            vlc.release();
            vlc = null;
        }
        if (player != null) {
            checkpoint();
            resumePosition = completed ? 0 : player.getCurrentPosition();
            playWhenReady = player.getPlayWhenReady();
            screen.setPlayer(null);
            if(playbackListener!=null)player.removeListener(playbackListener);
            LiveSession.release(player);
            player = null;
        }
        super.onStop();
    }
    /**
     * The remote in full-screen live (#29), on either engine. The key rules live in LiveRemote:
     * OK or Info raises the transport, arrows then walk its pills and the playing line, Back
     * puts it away first and leaves second, Channel up/down zap, Menu browses with the
     * mini-player, and Left/Right scrub inside the buffered window when there is one (#89).
     * True when the key was consumed here.
     */
    private boolean runLiveAction(LiveRemote.Action action, int code, int repeats) {
        switch (action) {
            case DISMISS -> { liveUi.hide(); liveFocusPicture(); }
            case MINIMIZE -> liveMinimize();
            case TOGGLE -> setLivePaused(!livePaused());
            case PLAY -> setLivePaused(false);
            case PAUSE -> setLivePaused(true);
            case ZAP_NEXT -> zapStep(1);
            case ZAP_PREV -> zapStep(-1);
            case BACKWARD -> { scrubBy(-VodRemote.step(repeats)); showTitleCard(); }
            case FORWARD -> { scrubBy(VodRemote.step(repeats)); showTitleCard(); }
            case SHOW -> liveChrome(true);
            case IGNORE -> { }
            case DIGIT -> typeDigit(LiveRemote.digit(code));
            case CONFIRM_NUMBER -> confirmNumber();
            case CANCEL_NUMBER -> cancelNumber();
            case RECALL -> recallLast();
            case CONSUME -> { return true; }
            case PASS -> { return false; }
        }
        return true;
    }

    private boolean liveKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_UP && releaseHold(code)) {
            consumedKey = KeyEvent.KEYCODE_UNKNOWN;
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_UP && consumedKey == code) {
            consumedKey = KeyEvent.KEYCODE_UNKNOWN;
            return true;
        }
        if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
        boolean visible = liveUi.getVisibility() == View.VISIBLE;
        boolean loadingUp = loading != null && loading.getVisibility() == View.VISIBLE;
        if (visible) liveUi.interact();
        boolean shortcuts = RemoteShortcuts.enabled(this);
        // #199: tap OK/Up/Down waits for release; a 600ms hold takes the press.
        // Never while a channel number is being typed or the loading card is up.
        if (shortcuts && RemoteShortcuts.deferrable(code) && !numberEntry.entering()
                && !(loadingUp && !visible)) {
            if (event.getRepeatCount() > 0 && holdKey == code) {
                if (holdRepeat(event) || !visible) { consumedKey = code; return true; }
                // controls up, hold not due yet: repeats keep walking focus below
            } else if (event.getRepeatCount() == 0) {
                LiveRemote.Action hold = LiveRemote.holdAction(code, visible, true);
                if (hold != LiveRemote.Action.PASS) {
                    if (visible) {
                        beginHold(code, event.getDownTime(), null, () -> runLiveAction(hold, code, 0));
                    } else {
                        LiveRemote.Action tap = LiveRemote.action(code, 0, false, consumedKey,
                                false, canScrub(), true);
                        beginHold(code, event.getDownTime(), () -> runLiveAction(tap, code, 0),
                                () -> runLiveAction(hold, code, 0));
                        consumedKey = code;
                        return true;
                    }
                }
            }
        }
        LiveRemote.Action action = LiveRemote.action(code, event.getRepeatCount(), visible, consumedKey, numberEntry.entering(), canScrub(), shortcuts);
        // While the loading card is up there is nothing to control yet: the transport stays down
        // (zapping, Menu and Back still work), and OK / arrows / play keys are left alone.
        if (loadingUp && !visible && (action == LiveRemote.Action.SHOW || action == LiveRemote.Action.TOGGLE
                || action == LiveRemote.Action.PLAY || action == LiveRemote.Action.PAUSE
                || action == LiveRemote.Action.BACKWARD || action == LiveRemote.Action.FORWARD)) return false;
        // Overlay up but focus outside it (it fell back to the picture surface):
        // OK puts the pills back under the thumb and is consumed here — falling
        // through would click the surface/screen and hide the overlay again (#54).
        if (visible && action == LiveRemote.Action.PASS && liveUi.findFocus() == null
                && (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                    || code == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
            liveChrome(true);
            consumedKey = code;
            return true;
        }
        if (!runLiveAction(action, code, event.getRepeatCount())) return false;
        consumedKey = code;
        return true;
    }

    private boolean runVodAction(VodRemote.Action action, int repeats) {
        switch (action) {
            case DISMISS -> { vod.hide(); screen.requestFocus(); }
            case TOGGLE -> vod.toggle();
            case PLAY -> {
                if (player.getPlaybackState() == Player.STATE_ENDED) player.seekTo(0);
                player.play();
                vod.show();
            }
            case PAUSE -> { player.pause(); vod.show(); }
            case BACKWARD -> { vod.seekBy(-VodRemote.step(repeats)); showTitleCard(); }
            case FORWARD -> { vod.seekBy(VodRemote.step(repeats)); showTitleCard(); }
            case SHOW -> vod.show();
            case IGNORE -> { }
            case OPTIONS -> { vod.show(); vodSettings(); }
            case NEXT_EPISODE -> playNextEpisode();
            case PREV_EPISODE -> playPrevEpisode();
            case CONSUME -> { return true; }
            case PASS -> { return false; }
        }
        return true;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (VolumeKeys.isVolumeKey(event.getKeyCode())) return super.dispatchKeyEvent(event);   // #200: never swallowed (saver included)
        if (liveUi != null && (vlc != null || player != null)) {
            if (liveKeyEvent(event)) return true;
            return super.dispatchKeyEvent(event);
        }
        if (player == null || screen == null) return super.dispatchKeyEvent(event);
        if (vodOpening != null && loading.getVisibility() == View.VISIBLE) {
            return super.dispatchKeyEvent(event);
        }
        int code = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_UP && releaseHold(code)) {
            consumedKey = KeyEvent.KEYCODE_UNKNOWN;
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_UP && consumedKey == code) {
            consumedKey = KeyEvent.KEYCODE_UNKNOWN;
            if (code == saverSwallowKey) saverSwallowKey = KeyEvent.KEYCODE_UNKNOWN;   // #105: the exit key's repeats end with its release
            return true;
        }
        if (event.getAction() != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event);
        if (vod != null) {
            boolean visible = vod.getVisibility() == View.VISIBLE;
            // #105: the first key while the pause screensaver shows only puts it away — consumed
            // here, before any normal handling, so OK cannot resume and arrows cannot seek.
            // Held repeats of that same press stay swallowed until it is released.
            if (saver.showing()) {
                saver.onKeyExit(android.os.SystemClock.uptimeMillis());
                saverSwallowKey = code;
                hideSaverView();
                vod.show();   // back to the paused transport overlay, still paused at the same position
                handler.removeCallbacks(saverTick);
                handler.postDelayed(saverTick, 500);
                consumedKey = code;
                return true;
            }
            if (event.getRepeatCount() > 0 && code == saverSwallowKey) { consumedKey = code; return true; }
            saver.onInteraction(android.os.SystemClock.uptimeMillis());   // #105: any key restarts the 30 s clock
            if (visible) vod.interact();
            boolean shortcuts = RemoteShortcuts.enabled(this);
            // #199: tap OK/Up/Down waits for release; a 600ms hold takes the press.
            if (shortcuts && RemoteShortcuts.deferrable(code)) {
                if (event.getRepeatCount() > 0 && holdKey == code) {
                    if (holdRepeat(event) || !visible) { consumedKey = code; return true; }
                } else if (event.getRepeatCount() == 0) {
                    VodRemote.Action hold = VodRemote.holdAction(code, visible, true);
                    if (hold != VodRemote.Action.PASS) {
                        if (visible) {
                            beginHold(code, event.getDownTime(), null, () -> runVodAction(hold, 0));
                        } else {
                            VodRemote.Action tap = VodRemote.action(code, 0, false, consumedKey, true);
                            beginHold(code, event.getDownTime(), () -> runVodAction(tap, 0),
                                    () -> runVodAction(hold, 0));
                            consumedKey = code;
                            return true;
                        }
                    }
                }
            }
            if (!runVodAction(VodRemote.action(code, event.getRepeatCount(), visible, consumedKey, shortcuts),
                    event.getRepeatCount()))
                return super.dispatchKeyEvent(event);
            consumedKey = code;
            return true;
        }
        boolean visible = screen.isControllerFullyVisible();
        boolean center = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER;   // #126: every OK key, even on this legacy controller path
        boolean left = code == KeyEvent.KEYCODE_DPAD_LEFT, right = code == KeyEvent.KEYCODE_DPAD_RIGHT;
        if (event.getRepeatCount() > 0 && consumedKey == code && !left && !right) return true;
        if (code == KeyEvent.KEYCODE_BACK && visible) {
            screen.hideController();
        } else if ((!visible && center) || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            if (player.getPlaybackState() == Player.STATE_ENDED) { player.seekTo(0); player.play(); }
            else if (player.getPlayWhenReady()) { player.pause(); screen.showController(); }
            else player.play();
        } else if (code == KeyEvent.KEYCODE_MEDIA_PLAY) {
            player.play();
        } else if (code == KeyEvent.KEYCODE_MEDIA_PAUSE) {
            player.pause();
        } else if ((!visible && (left || right)) || code == KeyEvent.KEYCODE_MEDIA_REWIND || code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
            if (!live() && player.isCurrentMediaItemSeekable()) {
                long delta = event.getRepeatCount() > 2 ? 30_000L : 10_000L;
                if (left || code == KeyEvent.KEYCODE_MEDIA_REWIND) delta = -delta;
                long target = Math.max(0,player.getCurrentPosition() + delta);
                long end = player.getDuration();
                player.seekTo(end > 0 ? Math.min(target,end) : target);
            } else screen.showController();
        } else if (!visible && (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN)) {
            screen.showController();
        } else {
            // One dispatch through the normal focus chain lets arrows operate the visible controls.
            return super.dispatchKeyEvent(event);
        }
        consumedKey = code;
        return true;
    }

    /**
     * A series' episodes by season, from the playlist or the Xtream panel — the one loader, shared with
     * the title page's own episodes section so both always agree.
     */
    static SortedMap<Integer,List<IptvProgress>> loadEpisodes(Context c,IptvAccount account,IptvProgress parent) throws Exception {
        return loadEpisodes(c, account, parent, false);
    }

    /**
     * The one episode loader. R6: persisted episodes are served on reopen; only
     * Refresh data (which marks the store stale) refetches, once, with the stale
     * list as fallback. force fetches now regardless of staleness/attempts:
     * the title page's "Refresh episodes" tap (#196) and, since #198, every
     * series title-page open (owner's per-title-on-open exception; library
     * refresh stays manual). A forced fetch that fails or returns empty
     * throws, so the page can keep its stored list with an honest note; the
     * stored copy in EpisodeStore is untouched either way. Concurrent forced
     * fetches for one show dedupe: a second caller with a stored list gets
     * that list instead of a second provider request. The fetch attempt is
     * claimed HERE and nowhere else — the title page used to claim it too, so
     * this loader saw its own claim as "already tried" and served the stale
     * list forever; new episodes never appeared after a library refresh.
     */
    private static final Set<String> episodeFetches = Collections.synchronizedSet(new HashSet<>());

    static SortedMap<Integer,List<IptvProgress>> loadEpisodes(Context c,IptvAccount account,IptvProgress parent,boolean force) throws Exception {
        EpisodeStore.Stored stored = EpisodeStore.read(c, account.scope, parent.id);
        if (!force && stored != null && !stored.stale) return stored.seasons;
        if (!force && stored != null && !EpisodeStore.claimFetchAttempt(c, account.scope, parent.id))
            return stored.seasons;
        if (force) EpisodeStore.clearFetchAttempt(c, account.scope, parent.id);
        String fetchKey = account.scope + "/" + parent.id;
        if (!episodeFetches.add(fetchKey) && stored != null) return stored.seasons;   // #198 dedupe
        try {
            SortedMap<Integer,List<IptvProgress>> seasons;
            try {
                seasons = fetchEpisodes(c, account, parent);
            } catch (Exception failure) {
                if (!force && stored != null) return stored.seasons;
                throw failure;
            }
            if (seasons.isEmpty()) {
                if (force) throw new java.io.IOException("provider returned no episodes");
                return stored != null ? stored.seasons : seasons;
            }
            // Re-read: a concurrent fetch may have merged newer episodes meanwhile.
            EpisodeStore.Stored latest = EpisodeStore.read(c, account.scope, parent.id);
            SortedMap<Integer,List<IptvProgress>> merged = EpisodeStore.mergeSeasons(
                    latest == null ? (stored == null ? null : stored.seasons) : latest.seasons, seasons);
            EpisodeStore.save(c, account.scope, parent.id, merged);
            return merged;
        } finally {
            episodeFetches.remove(fetchKey);
        }
    }

    private static SortedMap<Integer,List<IptvProgress>> fetchEpisodes(Context c,IptvAccount account,IptvProgress parent) throws Exception {
        SortedMap<Integer,List<IptvProgress>> seasons = new TreeMap<>();
        if (account.playlist()) Iptv.get(c).playlistEpisodes(parent,seasons);
        else {
            JSONObject response = Iptv.object(account.client,"get_series_info","series_id",String.valueOf(parent.id));
            JSONObject bySeason = response.optJSONObject("episodes");
            if (bySeason != null) {
                Iterator<String> keys = bySeason.keys();
                while (keys.hasNext()) { String k = keys.next(); parseEpisodes(parent,seasons,bySeason.optJSONArray(k),k); }
            } else parseEpisodes(parent,seasons,response.optJSONArray("episodes"),"1");
        }
        for (List<IptvProgress> episodes : seasons.values()) {
            episodes.sort(Comparator.comparingInt(ep -> ep.episodeNumber < 0 ? Integer.MAX_VALUE : ep.episodeNumber));
        }
        return seasons;
    }

    private void chooseEpisode() {
        int request = ++episodeRequest;
        setContentView(loadingScene("Loading episodes…"));
        new Thread(() -> {
            SortedMap<Integer,List<IptvProgress>> loaded = new TreeMap<>();
            String failure = null;
            try { loaded = loadEpisodes(this,account,item); }
            catch (Exception e) { failure = "Could not load episodes."; }   // #121: never blame the connection for an unnamed failure
            final SortedMap<Integer,List<IptvProgress>> seasons = loaded;
            final String error = failure;
            runOnUiThread(() -> {
                if (request != episodeRequest || isFinishing() || isDestroyed() || !inFront() || account != IptvAccount.get(this) || !Access.permitted(this,accessKeys())) return;
                if (!seasons.isEmpty()) episodeCache=seasons;
                if (seasons.isEmpty()) {
                    vodOpening.failure(error == null ? "This provider lists no playable episodes." : error,
                            error == null ? null : this::chooseEpisode, this::finish);
                } else {
                    vodOpening.readyToChoose();
                    if (getIntent().getBooleanExtra("pickEpisodes",false)) showSeasons(seasons);
                    else startSeries(seasons);
                }
            });
        },"xtream-episodes").start();
    }

    static void parseEpisodes(IptvProgress parent,Map<Integer,List<IptvProgress>> seasons,JSONArray list,String fallback) {
        List<JSONObject> ordered = new ArrayList<>();
        for (int i=0; list != null && i<list.length(); i++) if (list.optJSONObject(i) != null) ordered.add(list.optJSONObject(i));
        ordered.sort(Comparator.comparingInt(o -> o.optInt("episode_num")));
        for (JSONObject o : ordered) {
            int id = o.optInt("id");
            if (id <= 0) continue;
            int season = o.optInt("season",-1);
            if (season < 0) try { season = Integer.parseInt(fallback); } catch (NumberFormatException ignored) { season = 1; }
            season = Math.max(0, season);   // #148: as IptvProgress.read floors it (#142) — a negative provider season otherwise headed the picker's "Season -2" dialog and the episode's own name raw
            String name = "S" + season + " E" + Math.max(0, o.optInt("episode_num")) + " · " + o.optString("title",parent.name);   // #148: the label floors like the reader; the recorded episodeNumber below keeps its < 0 unknown
            JSONObject info = o.optJSONObject("info");
            String still = info == null ? "" : Iptv.clean(info,"movie_image");
            if (still.isEmpty() && info != null) still = Iptv.clean(info,"image");
            String art = still.isEmpty() ? parent.art : Iptv.artwork(still);
            IptvProgress episode = new IptvProgress(parent.scope,"series",id,parent.id,name,
                    Iptv.clean(o,"container_extension"),art.isEmpty() ? parent.art : art);
            episode.category = parent.category;
            episode.backdrop = parent.backdrop;
            // #104/#105: the parent series' name and known artwork ride along on every episode it builds.
            episode.seriesName = parent.seriesName != null && !parent.seriesName.isEmpty()
                    ? parent.seriesName : parent.name;
            episode.saverArt.addAll(parent.saverArt);
            episode.saverLogo = parent.saverLogo == null ? "" : parent.saverLogo;
            episode.episodeNumber = o.optInt("episode_num",-1);
            episode.season = season;
            episode.rating = MediaRating.provider(info);
            seasons.computeIfAbsent(season,k -> new ArrayList<>()).add(episode);
        }
    }
    private void playEpisode(IptvProgress episode) {
        launch(this,episode,false);
        finish();
    }

    private void startSeries(SortedMap<Integer,List<IptvProgress>> seasons) {
        IptvProgress last = IptvProgress.lastEpisode(this,item.scope,item.id);
        IptvProgress next = IptvProgress.startingEpisode(seasons,last,
                ep -> !Access.hidden(this,Access.title(ep.scope,"episode",ep.id)));
        if (next != null) playEpisode(next);
        else {
            getIntent().putExtra("pickEpisodes",true);
            showSeasons(seasons);
        }
    }

    private void showSeasons(SortedMap<Integer,List<IptvProgress>> seasons) {
        lastSeason = null;
        List<Integer> keys = new ArrayList<>(seasons.keySet());
        String[] names = new String[keys.size()];
        for (int i=0;i<names.length;i++) names[i] = seasonName(keys.get(i), seasons.get(keys.get(i)));   // #195: the same season mark as the overlay above
        VodPanel.choose(this, item.name, "Seasons", names, -1,
                i -> showEpisodes(seasons, keys.get(i)), null, this::finish);
    }

    private void showEpisodes(SortedMap<Integer,List<IptvProgress>> seasons, int season) {
        lastSeason = season;
        List<IptvProgress> group = new ArrayList<>();
        for (IptvProgress ep : seasons.get(season)) {
            if (!Access.hidden(this, Access.title(ep.scope, "episode", ep.id))) group.add(ep);
        }
        Runnable back = () -> showSeasons(seasons);
        String header = "Season " + season;
        if (group.isEmpty()) {
            VodPanel.choose(this, "No visible episodes in " + header, item.name,
                    new String[]{"Back to seasons"}, -1, i -> back.run(), null, back);
            return;
        }
        String[] names = new String[group.size()];
        for (int i = 0; i < names.length; i++) names[i] = episodeLabel(group.get(i));   // #195: watched/resume state, as the title page's cards show it
        VodPanel.choose(this, item.name, header, names, -1,
                i -> launch(this, group.get(i), false), i -> Customize.episode(this, group.get(i)), back);
    }

    static void guide(Activity a,Catalog.Title t) {
        Access.gate(a,()->GuideActivity.open(a,t),"launcher","guide","live");
    }
}
