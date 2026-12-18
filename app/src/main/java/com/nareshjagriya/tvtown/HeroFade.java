package com.nareshjagriya.tvtown;

/**
 * The home hero art crossfade (#83), as pure arithmetic mirroring
 * {@code HomeView.glassHome}: when a bake swaps in new art, the old background
 * dissolves into the new one over {@link #FEATURED_MS} on the featured hero
 * ({@link #SHELF_MS} on the Continue shelf). The fade fraction is a function of
 * wall-clock time, so something must schedule the redraws that advance it —
 * {@link Driver} is that something, kept off the View so the start/stop rule
 * is unit-tested: {@code HomeView} starts the driver on every bake that begins
 * a fade, the driver asks for a frame-by-frame invalidation while the fade
 * runs, asks for exactly one final invalidation once the duration has elapsed
 * (the draw that records the steady-state art section at full brightness), and
 * then stops — no redraw loop while idle.
 *
 * <p>The card rule (#83): the framed poster card draws at full alpha as soon
 * as its bake has completed, while only the background dissolves. The card
 * bitmap is only ever swapped in by a finished bake, so a mid-fade card at the
 * background's alpha — a near-black {@code Frost.posterShadow} plate with a
 * faint poster under it — cannot occur at any point of the fade, on either
 * surface. {@link #cardAlpha} therefore holds at 255 for the whole timeline.
 */
final class HeroFade {

    /** Featured hero crossfade length (#83): the .44 duration, unchanged. */
    static final long FEATURED_MS = 700;
    /** Continue shelf crossfade length (#83): the .44 duration, unchanged. */
    static final long SHELF_MS = 280;

    private HeroFade() {
    }

    /** The fade length for the surface showing now: the shelf changes pictures quickly as you move along it. */
    static long durationMs(boolean shelf) {
        return shelf ? SHELF_MS : FEATURED_MS;
    }

    /** Fade progress 0 at the bake that started it, 1 once the duration has elapsed; clamped both ways. */
    static float progress(long startedAt, long now, long durationMs) {
        if (durationMs <= 0) return 1f;
        float f = (now - startedAt) / (float) durationMs;
        return f < 0 ? 0f : Math.min(1f, f);
    }

    /** Whether the dissolve is still running at {@code now} (strictly inside the duration). */
    static boolean stillFading(long startedAt, long now, long durationMs) {
        return now - startedAt < durationMs;
    }

    /** The incoming background's alpha at {@code now}: 0 when the fade starts, 255 when it completes. */
    static int backgroundAlpha(long startedAt, long now, long durationMs) {
        return Math.round(255 * progress(startedAt, now, durationMs));
    }

    /**
     * The framed card's alpha (#83): full from the moment its bake completes —
     * the bake is what puts the new card bitmap in place, and from that draw on
     * the card is never faded. Only the background dissolves.
     */
    static int cardAlpha(long startedAt, long now, long durationMs) {
        return 255;
    }

    /**
     * The fade driver state machine. {@link #start} is called when a bake swaps
     * the art and the crossfade begins; each {@link #tick} then decides what the
     * view should do: {@link #CONTINUE} (invalidate for the next frame and tick
     * again), {@link #FINAL} (invalidate once more — the steady-state draw —
     * and stop), or {@link #NONE} (nothing: never started, already stopped, or
     * the old art was cleared under the fade). A new bake restarts the driver
     * from its own start time, so quick shelf navigation always ends with the
     * last title's art driven to full visibility, never frozen mid-fade.
     */
    static final class Driver {
        static final int NONE = 0;
        static final int CONTINUE = 1;
        static final int FINAL = 2;

        private boolean active;
        private long startedAt;

        /** A bake just swapped the art: the driven frames start from {@code startedAt}. */
        void start(long startedAt) {
            this.startedAt = startedAt;
            active = true;
        }

        boolean active() {
            return active;
        }

        void stop() {
            active = false;
        }

        /**
         * One frame tick at {@code now} on the {@code shelf} surface. When
         * there is no old art any more ({@code hasOld} false — the plain page
         * took over) the driver stops silently; the interrupting draw already
         * showed the steady picture.
         */
        int tick(long now, boolean shelf, boolean hasOld) {
            if (!active) return NONE;
            if (!hasOld) {
                active = false;
                return NONE;
            }
            if (stillFading(startedAt, now, durationMs(shelf))) return CONTINUE;
            active = false;
            return FINAL;
        }
    }
}
