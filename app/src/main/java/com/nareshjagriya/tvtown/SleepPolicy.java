package com.nareshjagriya.tvtown;

/**
 * Explicit sleep-expiry policy (R3): what happens to each kind of session
 * when the sleep timer runs out, instead of every surface pausing its engine
 * directly and bypassing the live-pause rules.
 *
 * <ul>
 *   <li>Foreground VOD — pause the player. Wake: press play, resumes in place.</li>
 *   <li>Foreground live with buffer — pause INTO the local buffer (#40); the
 *       relay keeps recording. Wake: resumes behind live; scrubbing forward to the
 *       line's right end returns to live (#91 — no Jump to live button).</li>
 *   <li>Foreground live direct (no buffer) — pause the engine so the picture
 *       stops; the paused moment is not retained. Wake: resumes at the live edge.</li>
 *   <li>Preview / minimized — pause that player; the browsing screen stays up.</li>
 *   <li>Parked (warm player held for handoff, nothing on screen) — release it;
 *       parked sessions end at sleep instead of holding a provider connection.</li>
 * </ul>
 * Expiry also bumps the host generation, so any source start still in flight
 * (playlist lookup, pending exception) is dropped instead of firing after sleep.
 */
final class SleepPolicy {
    private SleepPolicy() { }

    enum Surface { FOREGROUND_VOD, FOREGROUND_LIVE_BUFFERED, FOREGROUND_LIVE_DIRECT, PREVIEW, MINIMIZED, PARKED }
    enum Action { PAUSE_ENGINE, PAUSE_INTO_BUFFER, STOP_AND_RELEASE }

    static Action decide(Surface surface) {
        if (surface == null) return Action.PAUSE_ENGINE;
        switch (surface) {
            case FOREGROUND_LIVE_BUFFERED: return Action.PAUSE_INTO_BUFFER;
            case PARKED: return Action.STOP_AND_RELEASE;
            default: return Action.PAUSE_ENGINE;
        }
    }

    /** Priority when several surfaces somehow hold a pauser: foreground first, parked last. */
    static int priority(Surface surface) {
        if (surface == null) return 0;
        switch (surface) {
            case FOREGROUND_VOD:
            case FOREGROUND_LIVE_BUFFERED:
            case FOREGROUND_LIVE_DIRECT: return 40;
            case PREVIEW: return 30;
            case MINIMIZED: return 20;
            case PARKED: return 10;
            default: return 0;
        }
    }

    static String wakeText(Action action) {
        if (action == null) return "";
        switch (action) {
            case PAUSE_INTO_BUFFER: return "Paused into the live buffer; resume continues behind live.";
            case STOP_AND_RELEASE: return "The parked preview ends; open the channel again to watch.";
            default: return "Paused. Press play to resume.";
        }
    }
}
