package com.nareshjagriya.tvtown;

import android.content.Context;

/**
 * Skip intro / Skip outro (#196, owner order Dec 19): the provider carries no
 * intro/outro timestamps, so these are honest fixed jumps, not detection.
 * Skip intro seeks forward the chosen intro length from the current position;
 * Skip outro on an episode with a next episode plays that next episode (the
 * current one is NOT marked watched — only actually reaching its end does
 * that), and otherwise seeks to the last stretch of credits. Both buttons
 * show by default; Playback defaults can hide them and pick the intro length.
 */
final class SkipSegments {
    private SkipSegments() {}

    private static final String PREFS = "skip_segments";
    static final int[] INTRO_CHOICES = {60, 85, 120};
    static final int DEFAULT_INTRO_SECONDS = 85;
    /** Credits jump lands this far before the end, so the ending still plays out. */
    static final long OUTRO_TAIL_MS = 30_000;

    static boolean shown(Context c) {
        return c.getSharedPreferences(PREFS, 0).getBoolean("shown", true);
    }

    static void setShown(Context c, boolean shown) {
        c.getSharedPreferences(PREFS, 0).edit().putBoolean("shown", shown).apply();
    }

    static int introSeconds(Context c) {
        return clampIntro(c.getSharedPreferences(PREFS, 0).getInt("intro_seconds", DEFAULT_INTRO_SECONDS));
    }

    static void setIntroSeconds(Context c, int seconds) {
        c.getSharedPreferences(PREFS, 0).edit().putInt("intro_seconds", clampIntro(seconds)).apply();
    }

    /** Only the offered lengths are ever stored/served; anything else reads as the default. Pure. */
    static int clampIntro(int seconds) {
        for (int choice : INTRO_CHOICES) if (choice == seconds) return seconds;
        return DEFAULT_INTRO_SECONDS;
    }

    /**
     * Where Skip intro lands: intro length past the current position, clamped
     * to stay inside the title (never past the end, so the seek alone can
     * never trigger the ended/watched path). Unknown duration: plain jump. Pure.
     */
    static long introTarget(long positionMs, long durationMs, int introSeconds) {
        long target = Math.max(0, positionMs) + clampIntro(introSeconds) * 1000L;
        if (durationMs > 0) target = Math.min(target, Math.max(0, durationMs - 5_000));
        return Math.max(Math.max(0, positionMs), target);
    }

    /**
     * Where Skip outro lands when there is no next episode to play: the last
     * {@link #OUTRO_TAIL_MS} of credits. Already inside that tail (or unknown
     * duration): stays put rather than jumping backwards. Pure.
     */
    static long outroTarget(long positionMs, long durationMs) {
        long pos = Math.max(0, positionMs);
        if (durationMs <= 0) return pos;
        return Math.max(pos, Math.max(0, durationMs - OUTRO_TAIL_MS));
    }
}
