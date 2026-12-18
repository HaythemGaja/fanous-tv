package com.nareshjagriya.tvtown;

import java.util.List;

/**
 * Number-key channel entry for the full-screen live player (.24, #38). A channel's number is its
 * 1-based position in the "All channels" list, in the order the Live TV screen shows it, so
 * typing 12 tunes the twelfth channel there. Pure: the buffer, its timeout and the lookup, with
 * the time passed in so it is unit-testable; the player only feeds it keys and acts on what comes out.
 *
 * <p>Digits are collected for up to {@link #MAX_DIGITS}. OK confirms at once; with no OK, the number
 * is confirmed on its own once {@link #TIMEOUT_MS} passes since the last digit — the way a TV's own
 * number keys behave. Back cancels. A leading zero is ignored, there being no channel 0.
 */
final class ChannelNumber {
    static final long TIMEOUT_MS = 2000;
    static final int MAX_DIGITS = 4;

    private final StringBuilder buffer = new StringBuilder();
    private long lastAt;

    /** A digit 0-9 was pressed at this time. Returns false when it was not taken (not a digit, a leading zero, or full). */
    boolean press(int digit, long now) {
        if (digit < 0 || digit > 9) return false;
        if (buffer.length() > 0 && now - lastAt >= TIMEOUT_MS) buffer.setLength(0);   // a stale number is dropped, not extended
        if (buffer.length() == 0 && digit == 0) return false;
        if (buffer.length() >= MAX_DIGITS) return false;
        buffer.append(digit);
        lastAt = now;
        return true;
    }

    /** What has been typed so far; empty when nothing is being entered. */
    String text() { return buffer.toString(); }

    /** The number typed so far, or -1 when nothing has been. */
    int value() { return buffer.length() == 0 ? -1 : Integer.parseInt(buffer.toString()); }

    boolean entering() { return buffer.length() > 0; }

    /** Milliseconds until the entry confirms itself; 0 when nothing is being entered or it is already due. */
    long timeLeft(long now) { return buffer.length() == 0 ? 0 : Math.max(0, TIMEOUT_MS - (now - lastAt)); }

    /** OK: takes the number typed and clears the entry. -1 when nothing was typed. */
    int confirm() {
        int n = value();
        buffer.setLength(0);
        return n;
    }

    /** The timeout: the number if the wait is over (the entry is then cleared), otherwise -1 and nothing changes. */
    int expire(long now) {
        if (buffer.length() == 0 || now - lastAt < TIMEOUT_MS) return -1;
        return confirm();
    }

    /** Back: drops whatever was typed. */
    void cancel() { buffer.setLength(0); }

    /** The channel numbered {@code number} in a list, or null when there is none (0, negative, or past the end). */
    static <T> T lookup(List<T> all, int number) {
        if (all == null || number < 1 || number > all.size()) return null;
        return all.get(number - 1);
    }

    /** The 1-based number of the item at {@code index}; -1 when there is none. */
    static int numberOf(List<?> all, int index) {
        return all == null || index < 0 || index >= all.size() ? -1 : index + 1;
    }
}
