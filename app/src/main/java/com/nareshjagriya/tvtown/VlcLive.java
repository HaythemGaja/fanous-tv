package com.nareshjagriya.tvtown;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.SurfaceView;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.interfaces.IVLCVout;

import java.util.ArrayList;

/**
 * Live TV on libVLC (.18, #22). Some of his channels are silent in ExoPlayer but have
 * sound in IPTV Smarters on the same box, and Smarters' engine is VLC — so live
 * playback (the two preview panes and full-screen live) runs here, while movies and
 * series keep ExoPlayer and all of its machinery.
 *
 * <p>Each player owns its LibVLC instance, so new engines can apply new subtitle settings. If it cannot start on a box —
 * native load failure, an ABI the build does not carry — creation returns null
 * and callers fall back to the ExoPlayer live path, which stays in place for
 * exactly that. Nothing in here may throw into a caller.
 *
 * <p>The preview → full-screen handoff mirrors {@link LiveSession}: a healthy
 * preview player is parked (surface detached) and the full-screen screen takes it
 * over, so going full screen does not restart the stream.
 */
@androidx.media3.common.util.UnstableApi
final class VlcLive {

    private VlcLive() { }

    /** A fresh engine for each player; parked previews keep their engine through handoff. */
    static Player create(Context c, SubtitleStyle style) {
        LibVLC engine = null;
        MediaPlayer mediaPlayer = null;
        try {
            ArrayList<String> options = new ArrayList<>();
            options.add("--network-caching=800");
            options.add("--freetype-rel-fontsize=" + style.vlcRelativeSize());
            options.add("--freetype-background-opacity=" + style.vlcBackgroundOpacity());
            engine = new LibVLC(c.getApplicationContext(), options);
            mediaPlayer = new MediaPlayer(engine);
            Player player = new Player(mediaPlayer, engine);
            player.engineStyle = style;   // the style this engine was created with (R15)
            LiveSession.opened(player);
            return player;
        } catch (Throwable t) {
            if (mediaPlayer != null) try { mediaPlayer.release(); } catch (Throwable ignored) { }
            if (engine != null) try { engine.release(); } catch (Throwable ignored) { }
            return null;
        }
    }

    /** Player callbacks, always delivered on the main thread. */
    interface Listener {
        /** Playback is running — the source works. */
        void onPlaying();
        /** Playback paused or stopped (#97: the keep-awake hold releases). */
        default void onPaused() { }
        /** A hard failure — the caller fails over or reports. */
        void onError();
        /** The stream ended on its own (#122: an honest cause, distinct from a failure). */
        default void onEnded() { onError(); }
        /** The audio track list may have changed (tracks arrive after playback starts). */
        void onTracksChanged();
        /** The picture's display size is now known (or changed): resize the surface to fit it. */
        default void onVideoSizeChanged(int width, int height) { }
    }

    static final class Player {
        final MediaPlayer mp;
        /** The subtitle style baked into this engine at creation; null when unknown (legacy). */
        SubtitleStyle engineStyle;
        private final LibVLC engine;
        private final Handler main = new Handler(Looper.getMainLooper());
        private volatile Listener listener;
        private volatile boolean released;
        private volatile boolean mutedForWarmup;
        private int originalVolume = 100;
        private volatile boolean videoOutput;
        /** Display size from libVLC's own video-layout callback (visible size × SAR), or null. */
        private volatile int[] displaySize;
        void muteForWarmup() {
            try {
                int volume = mp.getVolume();
                if (volume >= 0) originalVolume = VolumeKeys.capVlc(volume);   // #200
                mp.setVolume(0);
                mutedForWarmup = true;
            } catch (RuntimeException ignored) { }
        }
        void restoreVolume() {
            if (!mutedForWarmup) return;
            mutedForWarmup = false;
            try { mp.setVolume(VolumeKeys.capVlc(originalVolume)); } catch (RuntimeException ignored) { }
        }
        boolean hasOutput() {
            if (videoOutput) return true;
            try { return mp.isPlaying() && mp.getVideoTracksCount() == 0 && mp.getAudioTrack() >= 0; }
            catch (RuntimeException unavailable) { return false; }
        }
        /**
         * The stream this player is carrying has failed or ended. Tracked here, in
         * the wrapper, so a parked player can be judged at handoff time (#25) even
         * though its screen-side listener has been replaced since the failure.
         */
        private volatile boolean failed;

        Player(MediaPlayer mp, LibVLC engine) {
            this.mp = mp;
            this.engine = engine;
            mp.setEventListener(event -> {
                if (released || event == null) return;
                switch (event.type) {
                    case MediaPlayer.Event.Playing:
                    case MediaPlayer.Event.Vout:
                        if (event.type == MediaPlayer.Event.Vout) {
                            videoOutput = event.getVoutCount() > 0;
                            if (!videoOutput) break;
                        }
                        failed = false;
                        break;
                    case MediaPlayer.Event.EncounteredError:
                    case MediaPlayer.Event.EndReached:
                        failed = true;
                        break;
                    default:
                        break;
                }
                if (mutedForWarmup && event.type == MediaPlayer.Event.Playing) {
                    main.post(() -> {
                        if (mutedForWarmup && !released) mp.setVolume(0);
                    });
                }
                Listener l = listener;
                if (l == null) return;
                switch (event.type) {
                    case MediaPlayer.Event.Paused:
                    case MediaPlayer.Event.Stopped:
                        dispatch(l, l::onPaused);   // #97
                        break;
                    case MediaPlayer.Event.Playing:
                        dispatch(l, l::onPlaying);
                        break;
                    case MediaPlayer.Event.Vout:
                        if (event.getVoutCount() > 0) dispatch(l, l::onPlaying);
                        break;
                    case MediaPlayer.Event.EncounteredError:
                        dispatch(l, l::onError);
                        break;
                    case MediaPlayer.Event.EndReached:
                        dispatch(l, l::onEnded);   // #122: ended is its own honest cause
                        break;
                    case MediaPlayer.Event.ESAdded:
                        dispatch(l, l::onTracksChanged);
                        break;
                    default:
                        break;
                }
            });
        }

        private void dispatch(Listener owner,Runnable callback) {
            main.post(() -> {
                if (!released && listener == owner) callback.run();
            });
        }

        /** True when the carried stream errored or ended and was never restarted. */
        boolean failed() { return failed; }

        void setListener(Listener l) { listener = l; }

        /**
         * Show this player in the given view (a preview pane or the full-screen surface).
         * libVLC reports the picture's real display size through its video-layout callback
         * (attaching with a listener is what turns those reports on); the caller sizes the
         * surface from {@link #videoSize()} and tells the engine the surface's size back
         * through {@link #setWindowSize(int, int)} — the engine does NOT follow SurfaceView
         * resizes on its own (its surface-changed callback ignores them), so a resized
         * surface without a window-size update keeps rendering at the first size: cropped
         * in a shrunken pane, small in a maximized one (#46).
         */
        void attach(SurfaceView view) {
            try {
                IVLCVout vout = mp.getVLCVout();
                vout.setVideoView(view);
                vout.attachViews((v, width, height, visibleWidth, visibleHeight, sarNum, sarDen) -> {
                    int w = visibleWidth > 0 ? visibleWidth : width;
                    int h = visibleHeight > 0 ? visibleHeight : height;
                    if (w <= 0 || h <= 0) return;
                    if (sarNum > 0 && sarDen > 0 && sarNum != sarDen)
                        w = Math.round(w * (float) sarNum / sarDen);
                    displaySize = new int[]{w, h};
                    Listener l = listener;
                    if (l != null && !released) {
                        final int dw = w, dh = h;
                        main.post(() -> { if (!released && listener == l) l.onVideoSizeChanged(dw, dh); });
                    }
                });
            } catch (Throwable ignored) { }
        }

        /** The size, in surface pixels, the engine should render the picture into. */
        void setWindowSize(int width, int height) {
            if (width <= 0 || height <= 0 || released) return;
            try { mp.getVLCVout().setWindowSize(width, height); } catch (Throwable ignored) { }
        }

        void detach() {
            videoOutput = false;
            try { mp.getVLCVout().detachViews(); } catch (Throwable ignored) { }
        }

        void play(String url) {
            failed = false;
            videoOutput = false;
            try {
                Media media = new Media(mp.getLibVLC(), Uri.parse(url));
                mp.setMedia(media);
                media.release();
                mp.play();
                if (mutedForWarmup) mp.setVolume(0);
            } catch (Throwable t) {
                failed = true;
                Listener l = listener;
                if (l != null) dispatch(l, l::onError);
            }
        }

        /**
         * The playing video's display size {width, height} — coded size corrected by
         * the sample aspect ratio — or null while no video track is known. The player
         * screen sizes the surface and the crop zoom from it (#26).
         */
        int[] videoSize() {
            int[] sized = displaySize;   // the layout callback's display size wins (#46)
            if (sized != null) return sized.clone();
            try {
                org.videolan.libvlc.interfaces.IMedia.VideoTrack track = mp.getCurrentVideoTrack();
                if (track == null || track.width <= 0 || track.height <= 0) return null;
                int w = track.width;
                if (track.sarNum > 0 && track.sarDen > 0 && track.sarNum != track.sarDen)
                    w = Math.round(w * (float) track.sarNum / track.sarDen);
                int h = track.height;
                if (track.orientation == 90 || track.orientation == 270) { int t = w; w = h; h = t; }
                return new int[]{w, h};
            } catch (Throwable t) {
                return null;
            }
        }

        /** VLC's forced display ratio ("16:9", "4:3"…), or null for the picture's own. */
        void setAspectRatio(String ratio) { try { mp.setAspectRatio(ratio); } catch (Throwable ignored) { } }

        /** VLC's zoom on top of its fit: 0 leaves the fit alone, >1 crops towards Fill. */
        void setScale(float scale) { try { mp.setScale(scale); } catch (Throwable ignored) { } }

        void pause() { try { mp.pause(); } catch (Throwable ignored) { } }
        void resume() { try { mp.play(); } catch (Throwable ignored) { } }
        boolean isPlaying() { try { return mp.isPlaying(); } catch (Throwable t) { return false; } }

        /** The engine's playback position in ms (-1 while unknown): the stall watch's eyes (#114). */
        long timeMs() { try { return mp.getTime(); } catch (Throwable t) { return -1; } }

        MediaPlayer.TrackDescription[] audioTracks() {
            try {
                MediaPlayer.TrackDescription[] tracks = mp.getAudioTracks();
                return tracks == null ? new MediaPlayer.TrackDescription[0] : tracks;
            } catch (Throwable t) {
                return new MediaPlayer.TrackDescription[0];
            }
        }

        int audioTrack() { try { return mp.getAudioTrack(); } catch (Throwable t) { return -1; } }

        void setAudioTrack(int id) { try { mp.setAudioTrack(id); } catch (Throwable ignored) { } }

        void release() {
            if (released) return;
            released = true;
            LiveSession.closed(this);
            listener = null;
            main.removeCallbacksAndMessages(null);
            try { mp.setEventListener(null); } catch (Throwable ignored) { }
            try { mp.stop(); } catch (Throwable ignored) { }
            detach();
            try { mp.release(); } catch (Throwable ignored) { }
            try { engine.release(); } catch (Throwable ignored) { }
        }
    }

    // ---- preview -> full-screen handoff, the LiveSession pattern -----------------------------

    private static Player parked;
    private static IptvAccount parkOwner;
    private static int parkChannel;
    private static final Handler parkClock = new Handler(Looper.getMainLooper());
    private static final Runnable parkExpiry = () -> clear();

    /** Keep a healthy preview player alive for the full-screen screen to take over. */
    static void park(Player p, IptvAccount owner, int channelId) {
        if (parked != p) clear();
        if (!LiveSession.ownsStream(p)) LiveSession.claim(p, owner, Iptv.LIVE, channelId);
        LiveSession.parkOwned(p);
        // Sleep policy (R3): parked previews end at sleep, freeing the connection.
        SleepHost.register(SleepPolicy.Surface.PARKED, () -> { clear(); LiveSession.clear(); });
        p.setListener(null);
        parked = p;
        parkOwner = owner;
        parkChannel = channelId;
        parkClock.removeCallbacks(parkExpiry);
        parkClock.postDelayed(parkExpiry, 5_000);
    }

    /** The parked player for this channel, or null when there is none / it expired. */
    static Player take(IptvAccount owner, int channelId) {
        if (parked == null) return null;
        if (parkOwner != owner || parkChannel != channelId) { clear(); return null; }
        Player p = parked;
        parked = null;
        parkOwner = null;
        parkClock.removeCallbacks(parkExpiry);
        return p;
    }

    /** Drops the park record without releasing (ownership displaced this player). */
    static void forget(Object player) {
        if (parked == player) {
            parkClock.removeCallbacks(parkExpiry);
            parked = null;
            parkOwner = null;
        }
    }

    /** Release any parked player (the full-screen screen fell back, or it expired). */
    static void clear() {
        parkClock.removeCallbacks(parkExpiry);
        Player p = parked;
        parked = null;
        parkOwner = null;
        if (p != null) p.release();
    }
}
