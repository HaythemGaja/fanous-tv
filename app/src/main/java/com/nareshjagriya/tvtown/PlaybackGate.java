package com.nareshjagriya.tvtown;

/**
 * The one playback decision (R1 + #39): every route that can put a stream on
 * screen — stepping, the Channels List, number entry, Last, preview,
 * failover sources, mini-player and episode changes — asks this gate first.
 * A locked channel must never play without its pattern, and in Kids mode a
 * title the parent has not approved must never play at all.
 *
 * <p>Pure logic: callers read the three facts (hidden, locked-but-ungranted,
 * kids-denied) from prefs/policy and this class only decides. Denials are
 * terminal for a target; {@link #NEED_PATTERN} is the only promptable state.
 */
final class PlaybackGate {
    private PlaybackGate() { }

    enum Decision { ALLOW, NEED_PATTERN, DENY_HIDDEN, DENY_KIDS }

    static Decision decide(boolean hidden, boolean lockedUngranted, boolean kidsDenied) {
        if (hidden) return Decision.DENY_HIDDEN;
        if (kidsDenied) return Decision.DENY_KIDS;
        if (lockedUngranted) return Decision.NEED_PATTERN;
        return Decision.ALLOW;
    }

    /** Failover may skip a denied source and try the next source of the same content. */
    static boolean skippable(Decision d) {
        return d == Decision.DENY_HIDDEN || d == Decision.DENY_KIDS;
    }

    static boolean allowed(Decision d) { return d == Decision.ALLOW; }
}
