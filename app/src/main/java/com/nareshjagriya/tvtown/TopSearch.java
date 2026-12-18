package com.nareshjagriya.tvtown;

/**
 * The top bar's search and voice entry points (.27, #49; .28, #50): a search icon in every
 * section's top bar — Home, Discover (Highlights, Movies, Series, Live TV) and the Live TV
 * screen — instead of a search field sitting in the section, with a microphone icon beside
 * it since .28. OK on the search icon opens the existing search dialog (text field focused,
 * voice pill beside it); OK on the microphone starts the same voice search directly, failing
 * open into that dialog when recognition is unavailable. The screens draw the icons
 * themselves ({@code Frost.searchIconButton} / {@code Frost.micIconButton}) and own their
 * focus state. Pure geometry and focus steps, unit-tested; the values are in 1920x1080
 * design pixels, the app's canvas convention, so the icons are the same size and stand in
 * the same relation to their neighbours everywhere.
 */
final class TopSearch {
    private TopSearch() { }

    /** The icon's side: the full height of every top bar it sits in. */
    static final float ICON = 72f;
    /** The gap between the icon and the bar item it stands beside: it stands on its own. */
    static final float GAP = 16f;

    /** Left edge of an icon flush with a right edge (the Live TV screen's top bar). */
    static float flushLeft(float rightEdge) {
        return rightEdge - ICON;
    }

    /** Left edge of an icon standing GAP left of a neighbouring bar item (Home, Discover). */
    static float leftOf(float neighbourLeft) {
        return neighbourLeft - GAP - ICON;
    }

    /**
     * Left edge of the microphone icon standing GAP left of the search icon (#50): the mic
     * is the search icon's pair, the same size, on its left in every top bar.
     */
    static float micLeft(float searchLeft) {
        return searchLeft - GAP - ICON;
    }

    /** One step left/right across a top bar's slots, clamped at both ends: it never wraps. */
    static int moveSlot(int current, int delta, int count) {
        if (count <= 0) return current;
        return Math.max(0, Math.min(count - 1, current + delta));
    }

    /**
     * Down from Discover's top bar while the search icon is focused: back to where the
     * bar was entered from when that was the rows and they hold covers, else the rail.
     * Focus is never trapped in the bar — Down always leaves it.
     */
    static int searchDown(int focusBeforeBar, int rowsFocus, int railFocus, boolean hasCovers) {
        return focusBeforeBar == rowsFocus && hasCovers ? rowsFocus : railFocus;
    }

    /**
     * Up from the Live TV screen's category column reaches the top-bar search icon only
     * from its first row (rows are 1-based there: 1 is the first category); anywhere
     * else Up just moves up the list.
     */
    static boolean catsUpLeaves(int catRow) {
        return catRow <= 1;
    }

    /**
     * Up from the Live TV screen's channel column reaches the top-bar search icon only
     * from its first channel (#193), mirroring {@link #catsUpLeaves} and Discover's
     * up-from-the-top-row: the landing pane is the channel list, so search must be one
     * Up away from it instead of a walk left and up the whole category column.
     */
    static boolean chansUpLeaves(int chanSel) {
        return chanSel <= 0;
    }
}
