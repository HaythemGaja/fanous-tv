package com.nareshjagriya.tvtown;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Drives the one SleepTimer (.24, #37) and applies the sleep policy (R3): a
 * once-a-second tick that runs only while something is armed, the one-minute
 * warning, and the expiry. On expiry the highest-priority registered surface
 * pauses first (foreground, then preview, mini-player, parked), the sleep
 * generation bumps so pending async starts are dropped, and only then does
 * the existing turn-off path run — so the picture is already still when the
 * TV sleeps, and a failed power-off still leaves everything paused.
 * Lives for the process; holds only the application context and the playing
 * surfaces' pause actions, which each surface registers while it is on and
 * clears when it goes.
 */
final class SleepHost {
    private SleepHost() { }

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Context app;
    private static final Map<SleepPolicy.Surface, Runnable> pausers = new EnumMap<>(SleepPolicy.Surface.class);
    private static final AtomicLong generation = new AtomicLong();

    private static final Runnable loop = new Runnable() {
        @Override public void run() {
            Context c = app;
            if (c == null) return;
            switch (SleepTimer.get().tick()) {
                case WARN:
                    Toast.makeText(c, L10n.t("The TV goes to sleep in 1 minute"), Toast.LENGTH_LONG).show();
                    break;
                case EXPIRE:
                    expire();
                    return;
                default:
                    break;
            }
            if (SleepTimer.get().armed()) main.postDelayed(this, 1000);
        }
    };

    /** Start ticking if a timer is armed (safe to call any time; one loop only). */
    static void start(Context ctx) {
        app = ctx.getApplicationContext();
        main.removeCallbacks(loop);
        if (SleepTimer.get().armed()) main.postDelayed(loop, 1000);
    }

    /** A countdown of this many minutes (0 = off), with the tick running. */
    static void setMinutes(Context ctx, int minutes) {
        SleepTimer.get().setMinutes(minutes);
        start(ctx);
    }

    /** Control Center's tile: the next choice in its cycle. */
    static void cycle(Context ctx) {
        SleepTimer.get().cycle();
        start(ctx);
    }

    /** A picker row from a player's side sheet. */
    static void pick(Context ctx, int row, boolean vod) {
        SleepTimer.get().pick(row, vod);
        start(ctx);
    }

    /** Registers one surface's sleep action; null clears it. One per surface. */
    static synchronized void register(SleepPolicy.Surface surface, Runnable action) {
        if (action == null) pausers.remove(surface);
        else pausers.put(surface, action);
    }

    static synchronized void unregister(SleepPolicy.Surface surface) { pausers.remove(surface); }


    /** Bumped on every expiry; async starts capture it and drop when it moves. */
    static long generation() { return generation.get(); }

    /** The playing film or episode reached its end. */
    static void episodeEnded(Context ctx) {
        app = ctx.getApplicationContext();
        if (SleepTimer.get().episodeEnded()) expire();
    }

    /** The playing screen is leaving: "end of episode" belonged to this viewing and goes with it. */
    static void viewingEnded() {
        if (SleepTimer.get().endOfEpisode()) SleepTimer.get().cancel();
    }

    private static Runnable pickPauser() {
        synchronized (SleepHost.class) {
            SleepPolicy.Surface best = null;
            for (Map.Entry<SleepPolicy.Surface, Runnable> e : pausers.entrySet()) {
                if (e.getValue() == null) continue;
                if (best == null || SleepPolicy.priority(e.getKey()) > SleepPolicy.priority(best)) best = e.getKey();
            }
            return best == null ? null : pausers.get(best);
        }
    }

    private static void expire() {
        generation.incrementAndGet();   // pending async starts from before sleep must never fire after it
        Context c = app;
        Runnable pause = pickPauser();
        if (pause != null) {
            try { pause.run(); } catch (RuntimeException ignored) { }   // a failed pause must not stop the TV sleeping
        }
        if (c != null) {
            try { ControlCenter.turnOff(c); } catch (RuntimeException ignored) { }
        }
    }
}
