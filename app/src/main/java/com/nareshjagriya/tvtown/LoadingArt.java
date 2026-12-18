package com.nareshjagriya.tvtown;

/**
 * Which picture the player's loading screen shows full screen while a stream starts.
 * Pure string work, kept apart from the player so it can be tested without a screen.
 */
final class LoadingArt {

    private LoadingArt() {}

    /**
     * The title's hero — its wide backdrop, chosen by the same rules the title page uses
     * (enrichment's landscape art first) — when the title has one; otherwise the title's
     * own art (its poster, an episode's still, a channel's picture). Empty when the title
     * has no picture at all, and the loading screen keeps its plain dark ground.
     */
    static String choose(String backdrop, String art) {
        if (backdrop != null && !backdrop.isEmpty()) return backdrop;
        return art == null ? "" : art;
    }
}
