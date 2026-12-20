package com.nareshjagriya.tvtown;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import androidx.media3.common.MediaItem;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.DefaultLoadControl;

/** Only unowned players live here, during a short handoff between foreground screens. Main thread only. */
@androidx.media3.common.util.UnstableApi
final class LiveSession {
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static ExoPlayer spare;
    private static IptvAccount owner;
    private static int channel, parent;
    private static String kind;
    // #119: weak — a parked player must never pin its (possibly destroyed)
    // title page in memory; the only reader is abandon()'s identity check.
    private static java.lang.ref.WeakReference<TitleActivity> primingPage;
    private static final Runnable expire=LiveSession::clear;
    private static final java.util.Set<Object> players =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    static boolean busy() { return !players.isEmpty(); }
    static void opened(Object player) { players.add(player); }
    static void closed(Object player) {
        players.remove(player);
        ownership.release(player);
        LiveRelayManager.released(player);   // the timeshift relay stops with its player (#40)
    }

    // ---- R10/R8: one owned stream, pending lookups that survive parking ----
    private static final StreamOwnership ownership = new StreamOwnership();

    /**
     * Makes this player the one stream owner (preview, full-screen, mini or
     * parked are phases of the same ownership). A displaced previous owner is
     * released here, before the new stream starts, so the provider account
     * never sees two connections from us.
     */
    static long claim(Object player, IptvAccount a, String type, int id) {
        StreamOwnership.Claim c = ownership.claim(player, a == null ? null : a.scope, type, id);
        if (c.displaced != null) {
            if (c.displaced == spare) { spare = null; owner = null; channel = 0; kind = null; parent = 0; primingPage = null; }
            VlcLive.forget(c.displaced);
            releaseAny(c.displaced);
        }
        return c.generation;
    }
    static boolean ownsStream(Object player) { return ownership.isActive(player); }
    static void parkOwned(Object player) { ownership.park(player); }
    static void releaseAny(Object player) {
        if (player instanceof ExoPlayer) release((ExoPlayer) player);
        else if (player instanceof VlcLive.Player) ((VlcLive.Player) player).release();
        else closed(player);
    }
    /** Registers a playlist URL lookup as this player's pending start; -1 if it owns nothing. */
    static long beginPending(Object player, java.util.function.Consumer<String> start) {
        return ownership.beginPending(player, start);
    }
    static void resolvePending(Object player, long generation, String url) {
        ownership.resolve(player, generation, url);
    }
    static boolean hasPending(Object player) { return ownership.hasPending(player); }
    /**
     * Adopter rebinds a parked player's pending start. True when a pending
     * start existed (held resolution delivered now, or lookup rebound) — the
     * adopter must not start the source again itself.
     */
    static boolean adoptPending(Object player, java.util.function.Consumer<String> start) {
        return ownership.adopt(player, start);
    }
    static void release(ExoPlayer player) {
        try { player.release(); } finally { closed(player); }
    }
    static ExoPlayer create(Context c,boolean live) {
        DefaultLoadControl.Builder load = new DefaultLoadControl.Builder();
        if (live) {
            load.setBufferDurationsMs(3000, 12000, 350, 1000);
            load.setPrioritizeTimeOverSizeThresholds(true);
        } else {
            load.setBufferDurationsMs(20000, 50000, 1000, 3500);
        }
        DefaultLoadControl buffers = load.build();
        ExoPlayer player = new ExoPlayer.Builder(c.getApplicationContext()).setLoadControl(buffers)
                .setSeekBackIncrementMs(10000).setSeekForwardIncrementMs(10000)
                .setAudioAttributes(new androidx.media3.common.AudioAttributes.Builder()
                        .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                        .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(), true)
                .build();
        player.setVolume(VolumeKeys.capExo(1f));   // #200: unity, no boost
        opened(player);
        return player;
    }
    static void clear() {
        SleepHost.unregister(SleepPolicy.Surface.PARKED);
        main.removeCallbacks(expire);
        if(spare!=null)release(spare);
        spare=null;owner=null;channel=0;kind=null;parent=0;primingPage=null;
    }
    static void park(ExoPlayer p,IptvAccount a,int id) {
        park(p, a, Iptv.LIVE, id, 0, null, 5000);
    }
    private static void park(ExoPlayer p, IptvAccount a, String type, int id, int seriesId,
                             TitleActivity page, long duration) {
        if (spare != p) clear();
        if (!ownership.isActive(p)) claim(p, a, type, id);
        ownership.park(p);
        // Sleep policy (R3): a parked player holds a provider connection with
        // nothing on screen — sleep releases it (and any parked VLC preview).
        SleepHost.register(SleepPolicy.Surface.PARKED, () -> { clear(); VlcLive.clear(); });
        spare=p; owner=a; kind=type; channel=id; parent=seriesId;
        primingPage = page == null ? null : new java.lang.ref.WeakReference<>(page);
        main.removeCallbacks(expire);
        main.postDelayed(expire,duration);
    }
    static boolean audioOnly(ExoPlayer player) {
        androidx.media3.common.Tracks tracks = player.getCurrentTracks();
        return tracks.isTypeSelected(androidx.media3.common.C.TRACK_TYPE_AUDIO)
                && !tracks.isTypeSelected(androidx.media3.common.C.TRACK_TYPE_VIDEO);
    }
    static boolean isParked(IptvAccount a,int id) {
        return spare != null && owner == a && Iptv.LIVE.equals(kind) && channel == id;
    }
    static ExoPlayer take(IptvAccount a,int id) {
        return take(a, Iptv.LIVE, id, 0);
    }
    static ExoPlayer take(IptvAccount a, String type, int id, int seriesId) {
        if (owner!=a || !type.equals(kind) || channel!=id || parent!=seriesId) { clear(); return null; }
        ExoPlayer p=spare;spare=null;clear();return p;
    }
    static void warm(TitleActivity a,Catalog.Title t) {
        IptvProgress target = new IptvProgress(t.iptvScope, t.type, t.id, 0, t.title, t.extension, t.poster());
        target.category = t.iptvGroup;
        warm(a, target);
    }

    static void warm(TitleActivity a, IptvProgress target) {
        IptvAccount source = IptvAccount.get(a);
        boolean live = Iptv.LIVE.equals(target.kind);
        if (busy() || source == null || !source.scope.equals(target.scope) || !a.inFront()
                || (!live && !Iptv.MOVIE.equals(target.kind) && target.seriesId <= 0)) return;
        // Kids boundary (#39): never warm a stream Kids mode denies (episodes via parent).
        {
            String kind = target.seriesId > 0 ? Iptv.SERIES : target.kind;
            int id = target.seriesId > 0 ? target.seriesId : target.id;
            if (!Access.playbackAllowed(a,target.scope,kind,id,target.category,target.seriesId > 0 ? target.id : 0)) return;
        }
        int ticket = ++a.warmRequest;
        final long sleepGen = SleepHost.generation();
        java.util.function.Consumer<String> prepare = url -> {
            if (url == null || url.isEmpty() || SleepHost.generation() != sleepGen || ticket != a.warmRequest || busy() || !a.inFront()
                    || !a.hasWindowFocus() || a.isFinishing() || source != IptvAccount.get(a)
                    || !Access.permitted(a, a.accessKeys()) || (target.seriesId > 0 &&
                    !Access.permitted(a, Access.title(target.scope, "episode", target.id)))) return;
            ExoPlayer p = create(a, live);
            claim(p, source, target.kind, target.id);
            try {
                p.setPlayWhenReady(false);
                // A warmed live stream rides the same relay as every other live start (#52).
                p.setMediaItem(MediaItem.fromUri(live ? LiveRelayManager.playable(a, p, target.scope, target.kind, target.id, url) : url));
                if (!live) p.seekTo(target.resume(a));
                p.prepare();
                park(p, source, target.kind, target.id, target.seriesId, a, live ? 6000 : 15000);
            } catch (RuntimeException failed) {
                release(p);
            }
        };
        if (!source.playlist()) {
            prepare.accept(source.client.stream(target.kind, target.id, live ? source.liveExtension : target.extension));
        } else new Thread(() -> {
            try {
                Iptv db = Iptv.get(a);
                if (db.account != source) return;
                String url = db.streamUrl(target.id);
                a.runOnUiThread(() -> prepare.accept(url));
            } catch (java.io.IOException | RuntimeException ignored) {}   // #119: a full catalog DB must not kill this thread (warm-up fails open)
        }, "prime-stream").start();
    }

    static void abandon(TitleActivity page) {
        if (primingPage != null && primingPage.get() == page) clear();
    }
}
