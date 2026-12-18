package com.nareshjagriya.tvtown;

/**
 * The player's aspect-ratio choice (.19, #26): how the picture sits on the screen —
 * Fit keeps the whole picture visible, Fill crops it to cover the screen, Stretch
 * bends it to the screen's own ratio, and 16:9 / 4:3 force that display ratio.
 *
 * The mode is remembered in the player prefs and applied on both engines. Everything
 * here is pure arithmetic (which box a ratio takes on a screen, the zoom that crops
 * a picture to fill, the ratio string VLC wants) so it is unit-tested; the player
 * itself only translates a mode into each engine's calls.
 */
final class Aspect {

    private Aspect() { }

    static final int FIT = 0, FILL = 1, STRETCH = 2, RATIO_16_9 = 3, RATIO_4_3 = 4;
    static final int COUNT = 5;
    static final String[] NAMES = {"Fit", "Fill", "Stretch", "16:9", "4:3"};

    /** The mode a stored value means: anything out of range is Fit, the safe default. */
    static int clamp(int mode) {
        return mode >= 0 && mode < COUNT ? mode : FIT;
    }

    static String name(int mode) {
        return NAMES[clamp(mode)];
    }

    /** The next mode in the cycle, wrapping from the last back to Fit. */
    static int next(int mode) {
        return (clamp(mode) + 1) % COUNT;
    }

    /** True when the picture cannot cover the whole screen in this mode, so the blurred fill shows. */
    static boolean showsFill(int mode) {
        return clamp(mode) != FILL && clamp(mode) != STRETCH;
    }

    /**
     * The largest box of ratio rw:rh that fits a sw x sh screen, centred:
     * {left, top, width, height}. A non-positive ratio or screen gives the full screen.
     */
    static int[] box(int sw, int sh, int rw, int rh) {
        if (sw <= 0 || sh <= 0 || rw <= 0 || rh <= 0) return new int[]{0, 0, Math.max(0, sw), Math.max(0, sh)};
        int w, h;
        if ((long) sw * rh > (long) sh * rw) {   // the screen is wider than the ratio: height binds
            h = sh;
            w = (int) ((long) sh * rw / rh);
        } else {                                 // the screen is taller: width binds
            w = sw;
            h = (int) ((long) sw * rh / rw);
        }
        return new int[]{(sw - w) / 2, (sh - h) / 2, w, h};
    }

    /** The box a mode puts a picture of vw x vh (display size) into on a sw x sh screen. */
    static int[] boxFor(int mode, int sw, int sh, int vw, int vh) {
        switch (clamp(mode)) {
            case RATIO_16_9:
                return box(sw, sh, 16, 9);
            case RATIO_4_3:
                return box(sw, sh, 4, 3);
            case FIT:
                return vw > 0 && vh > 0 ? box(sw, sh, vw, vh) : new int[]{0, 0, sw, sh};
            default:   // Fill and Stretch take the whole screen
                return new int[]{0, 0, sw, sh};
        }
    }

    /**
     * The zoom factor that makes a vw x vh picture CROP to fill a sw x sh screen
     * (VLC's scale on top of its fit): 1 when the ratios already agree, more when
     * the fit would leave bars. 0 when either size is unknown — the caller then
     * leaves the engine's own fit alone until the size arrives.
     */
    static float fillScale(int vw, int vh, int sw, int sh) {
        if (vw <= 0 || vh <= 0 || sw <= 0 || sh <= 0) return 0f;
        double video = vw / (double) vh, screen = sw / (double) sh;
        return (float) Math.max(video / screen, screen / video);
    }

    /**
     * The aspect-ratio string VLC is told for a mode: the fixed ratios by name,
     * Stretch as the screen's own ratio reduced, and null (the picture's own ratio)
     * for Fit and Fill.
     */
    static String vlcRatio(int mode, int sw, int sh) {
        switch (clamp(mode)) {
            case RATIO_16_9:
                return "16:9";
            case RATIO_4_3:
                return "4:3";
            case STRETCH:
                if (sw <= 0 || sh <= 0) return null;
                int g = gcd(sw, sh);
                return (sw / g) + ":" + (sh / g);
            default:
                return null;
        }
    }

    private static int gcd(int a, int b) {
        while (b != 0) {
            int t = a % b;
            a = b;
            b = t;
        }
        return Math.max(1, a);
    }
}
