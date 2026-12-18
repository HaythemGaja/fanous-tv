package com.nareshjagriya.tvtown;

/**
 * Last-channel recall for the full-screen live player (.24, #38): remembers the channel before the
 * one playing, so the Last key or pill goes back to it and a second press returns — the two simply
 * swap. Pure. Kept for one visit to the player; there is no "last" until a second channel has played.
 */
final class LastChannel {
    private int current = -1;
    private int previous = -1;

    /** A channel started playing. Replaying the same one changes nothing. */
    void played(int id) {
        if (id < 0 || id == current) return;
        previous = current;
        current = id;
    }

    /** The channel Last would go to, or -1 when there is none yet. */
    int recall() { return previous; }

    boolean available() { return previous >= 0; }

    /** The channel playing now, or -1. */
    int current() { return current; }
}
