package com.nareshjagriya.tvtown;

/**
 * In-memory grant revision (R15): cached shelves and pending loads compare a
 * combined Access version that must move whenever grants change in RAM —
 * a pattern grant, a forget/relock, or a Kids-mode switch — not only when the
 * persisted restriction prefs change. Without this, smart shelves built under
 * one grant state kept serving titles the other state hides.
 */
final class AccessRevision {
    private long value;

    synchronized long bump() { return ++value; }
    synchronized long value() { return value; }

    /** Combines the persisted restriction version with the RAM grant revision. */
    static long combined(long persistedVersion, long ramRevision) {
        return (persistedVersion << 32) | (ramRevision & 0xffffffffL);
    }
}
