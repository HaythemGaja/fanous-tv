package com.nareshjagriya.tvtown;

/**
 * The VOD player's playback speeds (.19, #28): the Smarters-style "Speed (1x)"
 * control cycles 0.5× → 0.75× → 1× → 1.25× → 1.5× → 2× and back to 0.5×. Speed is
 * a per-title choice — it starts at 1× for every new title and is never persisted.
 * Pure values and labels, unit-tested; the player applies the float to its engine.
 */
final class Speeds {

    private Speeds() { }

    static final float[] VALUES = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};
    static final float NORMAL = 1f;

    /** The index of a speed in the cycle (the closest step when it is not exact). */
    static int indexOf(float speed) {
        int best = 2;
        float gap = Float.MAX_VALUE;
        for (int i = 0; i < VALUES.length; i++) {
            float d = Math.abs(VALUES[i] - speed);
            if (d < gap) {
                gap = d;
                best = i;
            }
        }
        return best;
    }

    /** The next speed in the cycle, wrapping from 2× back to 0.5×. */
    static float next(float speed) {
        return VALUES[(indexOf(speed) + 1) % VALUES.length];
    }

    /** The button's wording for a speed: "Speed (1x)", "Speed (0.5x)", "Speed (1.25x)". */
    static String label(float speed) {
        return "Speed (" + text(speed) + ")";
    }

    /** A speed as the reference writes it: no trailing zeros, an "x" behind it. */
    static String text(float speed) {
        if (speed == Math.floor(speed)) return (int) speed + "x";
        String s = String.valueOf(speed);
        if (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        return s + "x";
    }
}
