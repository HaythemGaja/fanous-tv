package com.nareshjagriya.tvtown;

/**
 * Right-hand values for the settings rows that open a subpage (#66). Pure
 * formatting of state the subpages already read — no new preferences and no
 * behavior change. {@code HomeView.value} re-reads the stored state on every
 * draw, so a change made inside a subpage is visible on its row at once.
 * A row whose feature exists never reports "Not available"; a value that
 * genuinely cannot be read is {@code null} (nothing drawn) instead.
 */
final class SettingsValues {
    private SettingsValues() { }

    /** Pause live TV: the {@code live_buffer} enabled flag and buffer cap. */
    static String pause(boolean on, int mb) {
        int shownMb = Math.max(32, Math.min(1024, mb));   // #142: as DialogConfirm.pauseTitle — the relay's own clamp bounds (LiveRelayManager.capacityBytes)
        return on ? "On · Buffer " + shownMb + " MB" : "Off";
    }

    /**
     * Pause live TV as it will actually run (#128 settings sweep): the relay
     * clamps the requested cap to the room this TV has and refuses outright
     * when even the smallest window does not fit (#119), so the row shows the
     * effective megabytes (or that there is no room) instead of promising the
     * requested size. Pure; the caller measures {@code effectiveMb} with
     * {@code LiveRelayManager.fitCapacity}.
     */
    static String pauseEffective(boolean on, int requestedMb, int effectiveMb) {
        if (!on) return "Off";
        if (effectiveMb <= 0) return "On · No room on this TV";
        int shown = Math.max(1, effectiveMb / (1024 * 1024));
        int requested = Math.max(32, Math.min(1024, requestedMb));   // #142: a stored size past the relay's bounds compares and displays clamped
        return shown < requested ? "On · Buffer " + shown + " MB (TV room)" : pause(true, requested);
    }

    /** Kids mode: {@code GuestMode.enabled}. */
    static String kids(boolean on) {
        return on ? "On" : "Off";
    }

    /** TMDB connection (#115): whether a credential is saved and reads back. */
    static String tmdb(boolean connected) {
        return connected ? "Connected" : "Not connected";
    }

    /** Playback defaults (#115): the same subtitle size/background the panel rows show. */
    static String playback(String sizeName, String backgroundName) {
        return sizeName + " · " + backgroundName;
    }

    /** Reminders: counts by the subpage's own states (see {@link Reminders#stateOf}). */
    static String reminders(int waiting, int released, int available) {
        StringBuilder b = new StringBuilder();
        if (waiting > 0) part(b, waiting + " waiting");
        if (released > 0) part(b, released + " released");
        if (available > 0) part(b, available + " available");
        return b.length() == 0 ? "None yet" : b.toString();
    }

    private static void part(StringBuilder b, String text) {
        if (b.length() > 0) b.append(" · ");
        b.append(text);
    }

    /**
     * Parental controls: whether a pattern is set (or an old-format verifier
     * still waits for a new one) and how many locks are active. The pattern
     * itself is never shown — only these booleans and the lock count.
     */
    static String parental(boolean patternSet, boolean migrationPending, int locks) {
        String base = migrationPending ? "New pattern needed" : patternSet ? "Pattern set" : "Off";
        if (locks > 0) base += " · " + locks + (locks == 1 ? " lock" : " locks");
        return base;
    }
}
