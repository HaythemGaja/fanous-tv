package com.nareshjagriya.tvtown;

/**
 * The one sleep timer (.24, #37). Control Center and the players both read this single object, so
 * what one sets the other shows. It holds only state and arithmetic, on an injectable clock, and
 * knows nothing of Android: SleepHost drives it once a second and acts on what {@link #tick} says.
 *
 * <p>Two kinds of timer: a countdown of 15, 30, 60, 90 or 120 minutes, and — for a film or an
 * episode only — "end of episode", which fires when the playing title finishes. Setting either
 * replaces the other. The state is in memory only, as it always was: a process restart clears it.
 */
final class SleepTimer {
    interface Clock { long now(); }

    /** What the host must do after a {@link #tick}. */
    enum Event { NONE, WARN, EXPIRE }

    static final int[] MINUTES = {15, 30, 60, 90, 120};
    static final long WARN_MS = 60_000L;

    private static SleepTimer shared;

    /** The app-wide timer. */
    static synchronized SleepTimer get() {
        if (shared == null) shared = new SleepTimer(() -> System.nanoTime() / 1_000_000L);
        return shared;
    }

    private final Clock clock;
    private long deadline;          // countdown end on the clock; 0 = no countdown
    private int chosenMinutes;      // the countdown's length as chosen, for the picker's highlight
    private boolean endOfEpisode;
    private boolean warned;

    SleepTimer(Clock clock) { this.clock = clock; }

    // ---- setting ---------------------------------------------------------------------------------

    /** A countdown of this many minutes from now; zero or less turns the timer off. */
    synchronized void setMinutes(int minutes) {
        cancel();
        if (minutes <= 0) return;
        chosenMinutes = minutes;
        deadline = Math.max(1L, clock.now() + minutes * 60_000L);
        warned = false;
    }

    /** Sleep when the playing film or episode ends. */
    synchronized void setEndOfEpisode() {
        cancel();
        endOfEpisode = true;
    }

    synchronized void cancel() {
        deadline = 0;
        chosenMinutes = 0;
        endOfEpisode = false;
        warned = false;
    }

    /** Control Center's tile: Off, 15, 30, 60, 90, 120, then Off again; "end of episode" goes to Off. */
    synchronized void cycle() {
        if (endOfEpisode || deadline == 0) {
            if (endOfEpisode) { cancel(); return; }
            setMinutes(MINUTES[0]);
            return;
        }
        int i = indexOf(chosenMinutes);
        if (i < 0 || i + 1 >= MINUTES.length) cancel();
        else setMinutes(MINUTES[i + 1]);
    }

    private static int indexOf(int minutes) {
        for (int i = 0; i < MINUTES.length; i++) if (MINUTES[i] == minutes) return i;
        return -1;
    }

    // ---- reading ---------------------------------------------------------------------------------

    synchronized boolean armed() { return deadline != 0 || endOfEpisode; }

    synchronized boolean endOfEpisode() { return endOfEpisode; }

    /** Milliseconds left on a countdown (never negative), or -1 when there is none. */
    synchronized long remainingMs() {
        return deadline == 0 ? -1 : Math.max(0, deadline - clock.now());
    }

    /** Whole minutes left, never below 1 while armed; 0 when there is no countdown. */
    synchronized int minutesLeft() {
        long ms = remainingMs();
        return ms < 0 ? 0 : Math.max(1, Math.round(ms / 60_000f));
    }

    /** The countdown for the transport, or null when nothing is armed. */
    synchronized String countdown() {
        if (endOfEpisode) return "Sleep at end of episode";
        long ms = remainingMs();
        return ms < 0 ? null : "Sleep in " + clockText(ms);
    }

    /** m:ss, or h:mm:ss from an hour up; a fraction of a second counts as the whole second. */
    static String clockText(long ms) {
        long clamped = Math.max(0, ms);
        long s = clamped / 1000 + (clamped % 1000 == 0 ? 0 : 1);   // #153: adding 999 first wrapped at the ceiling
        if (s >= 3600) return String.format(java.util.Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
        return String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    // ---- the picker ------------------------------------------------------------------------------

    /** The sleep choices as the side sheet lists them; "End of episode" only for a film or episode. */
    static String[] pickerLabels(boolean vod) {
        String[] base = {"Off", "15 minutes", "30 minutes", "1 hour", "90 minutes", "2 hours"};
        if (!vod) return base;
        String[] out = java.util.Arrays.copyOf(base, base.length + 1);
        out[base.length] = "End of episode";
        return out;
    }

    /** Which picker row is current. */
    synchronized int pickerIndex() {
        if (endOfEpisode) return MINUTES.length + 1;
        if (deadline == 0) return 0;
        int i = indexOf(chosenMinutes);
        return i < 0 ? 0 : i + 1;
    }

    /** Applies a picker row. A row beyond the live list is ignored, so a stale index cannot arm anything. */
    synchronized void pick(int row, boolean vod) {
        if (row == 0) cancel();
        else if (row >= 1 && row <= MINUTES.length) setMinutes(MINUTES[row - 1]);
        else if (vod && row == MINUTES.length + 1) setEndOfEpisode();
    }

    // ---- driving ---------------------------------------------------------------------------------

    /**
     * Called about once a second by the host. EXPIRE is returned once and the timer is then off; WARN
     * is returned once, when a minute remains. A countdown that was already past its end when first
     * looked at expires without a warning.
     */
    synchronized Event tick() {
        if (deadline == 0) return Event.NONE;
        long left = remainingMs();
        if (left == 0) {
            cancel();
            return Event.EXPIRE;
        }
        if (!warned && left <= WARN_MS) {
            warned = true;
            return Event.WARN;
        }
        return Event.NONE;
    }

    /** The playing film or episode finished: true exactly when "end of episode" was armed (and is now spent). */
    synchronized boolean episodeEnded() {
        if (!endOfEpisode) return false;
        cancel();
        return true;
    }
}
