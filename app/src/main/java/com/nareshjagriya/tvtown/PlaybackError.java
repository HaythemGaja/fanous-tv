package com.nareshjagriya.tvtown;

import androidx.media3.common.PlaybackException;

import java.lang.reflect.Field;

/**
 * The one pure reading of a playback failure (#122): what the engines actually
 * reported, said plainly — provider refusal (401/403), not found (404),
 * provider busy (429), server error (5xx), timeout, unreachable, unreadable
 * stream, unplayable sound, stopped-responding, ended — never raw exception text, never a
 * guessed cause. Built on the #121 {@link Secrets} classifier where the
 * failure is a throwable chain; the engine-only shapes (ExoPlayer error
 * codes, VLC's detail-less events, the first-frame watchdog, the stall
 * watch) map onto the same causes here, so every surface — full-screen
 * dialog, loading announcements, preview pane, mini-player toast — names
 * the same cause the same way.
 *
 * <p>An HTTP status beats an error code, and a named cause beats an unnamed
 * relay failure for the same stream URL ({@link #prefer}): the direct play
 * after a relay fail-open is the same provider address, so a status the
 * relay honestly saw upstream is not invented when the second engine
 * (libVLC) can only say "failed". Where neither engine can name a cause
 * the reading stays {@link Cause#UNKNOWN} — libVLC's public event carries
 * no code at all, and guessing "unreadable" there would be exactly the
 * lie #121 removed.
 */
final class PlaybackError {

    enum Cause { REFUSED, NOT_FOUND, BUSY, SERVER, HTTP, TIMEOUT, UNREACHABLE, SECURE,
            UNREADABLE, AUDIO, STALLED, ENDED, UNKNOWN }

    final Cause cause;
    final int status;

    private PlaybackError(Cause cause, int status) {
        this.cause = cause;
        this.status = status;
    }

    static PlaybackError of(Cause cause, int status) {
        return new PlaybackError(cause == null ? Cause.UNKNOWN : cause, status);
    }

    static PlaybackError unknown() { return of(Cause.UNKNOWN, 0); }
    static PlaybackError audio() { return of(Cause.AUDIO, 0); }
    static PlaybackError timeout() { return of(Cause.TIMEOUT, 0); }
    static PlaybackError stalled() { return of(Cause.STALLED, 0); }
    static PlaybackError ended() { return of(Cause.ENDED, 0); }
    /** libVLC EncounteredError: the engine says only that it failed. */
    static PlaybackError vlcError() { return unknown(); }

    /**
     * At audio-track exhaustion (#127, #122c): the sound-specific reading when the engine's own
     * code says an audio track failed (init/write), else null — the caller keeps the reading it
     * already recorded. Decoder init/query codes stay out on purpose: they name no track kind,
     * so an undecodable video track must not be misread as sound after the audio cycle ends.
     */
    static PlaybackError audioExhausted(int errorCode) {
        return errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED
                || errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED ? audio() : null;
    }

    boolean known() { return cause != Cause.UNKNOWN; }

    /** The direct reading wins; the fallback (same URL, earlier hop) fills an unnamed one. */
    static PlaybackError prefer(PlaybackError direct, PlaybackError fallback) {
        if (direct != null && direct.known()) return direct;
        if (fallback != null && fallback.known()) return fallback;
        return direct != null ? direct : unknown();
    }

    /** A cause from the #121 classifier's buckets (storage is not a stream cause). */
    static PlaybackError fromSecrets(Secrets.FailureKind kind, int status) {
        if (kind == null) return unknown();
        switch (kind) {
            case REFUSED: return of(Cause.REFUSED, status);
            case BUSY: return of(Cause.BUSY, status);
            case HTTP:
                if (status == 404) return of(Cause.NOT_FOUND, status);
                if (status >= 500) return of(Cause.SERVER, status);
                return of(Cause.HTTP, status);
            case TIMEOUT: return of(Cause.TIMEOUT, status);
            case UNREACHABLE: return of(Cause.UNREACHABLE, status);
            case SECURE: return of(Cause.SECURE, status);
            case JUNK: return of(Cause.UNREADABLE, status);
            default: return unknown();
        }
    }

    /** A throwable chain read through the #121 classifier. */
    static PlaybackError fromThrowable(Throwable t) {
        if (t == null) return unknown();
        return fromSecrets(Secrets.classify(t), httpStatus(t));
    }

    /**
     * The HTTP status inside an engine failure chain: a Net failure's own, an
     * authored sentence's, or media3's InvalidResponseCodeException
     * (recognized by class name, the way {@link Secrets#isStorageFailure}
     * recognizes SQLite — no media3 type leaks into the reading).
     */
    static int httpStatus(Throwable t) {
        int fromSecrets = Secrets.httpStatus(t);
        if (fromSecrets > 0) return fromSecrets;
        for (Throwable x = t; x != null; x = x.getCause()) {
            if (!"InvalidResponseCodeException".equals(x.getClass().getSimpleName())) continue;
            try {
                Field f = x.getClass().getField("responseCode");
                Object v = f.get(x);
                if (v instanceof Number) return ((Number) v).intValue();
            } catch (ReflectiveOperationException ignored) { }
        }
        return 0;
    }

    private static PlaybackError byStatus(int status) {
        if (status == 401 || status == 403) return of(Cause.REFUSED, status);
        if (status == 404) return of(Cause.NOT_FOUND, status);
        if (status == 429) return of(Cause.BUSY, status);
        if (status >= 500) return of(Cause.SERVER, status);
        return of(Cause.HTTP, status);
    }

    /**
     * An ExoPlayer failure: its error code, with the cause chain (the
     * PlaybackException itself) read for a status or a classified cause
     * first — a 403 wrapped in ERROR_CODE_IO_BAD_HTTP_STATUS is a refusal,
     * not a bare HTTP error.
     */
    static PlaybackError fromExoCode(int errorCode, Throwable chain) {
        int status = httpStatus(chain);
        if (status > 0) return byStatus(status);
        PlaybackError classified = fromThrowable(chain);
        if (classified.known()) return classified;
        switch (errorCode) {
            case PlaybackException.ERROR_CODE_TIMEOUT:
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT:
                return timeout();
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED:
                return of(Cause.UNREACHABLE, 0);
            case PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND:
                return of(Cause.NOT_FOUND, 0);
            case PlaybackException.ERROR_CODE_IO_NO_PERMISSION:
            case PlaybackException.ERROR_CODE_AUTHENTICATION_EXPIRED:
            case PlaybackException.ERROR_CODE_PREMIUM_ACCOUNT_REQUIRED:
            case PlaybackException.ERROR_CODE_CONCURRENT_STREAM_LIMIT:
                return of(Cause.REFUSED, 0);
            case PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS:
                return of(Cause.HTTP, 0);
            case PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE:
            case PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED:
            case PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED:
            case PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED:
            case PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED:
            case PlaybackException.ERROR_CODE_DECODER_INIT_FAILED:
            case PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED:
            case PlaybackException.ERROR_CODE_DECODING_FAILED:
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES:
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED:
                return of(Cause.UNREADABLE, 0);
            default:
                return unknown();
        }
    }

    private String withCode(String words) {
        return status > 0 ? words + " (HTTP " + status + ")" : words;
    }

    /** One honest sentence for a dialog, pane or toast; never raw exception text. */
    String sentence() {
        switch (cause) {
            case REFUSED: return withCode("The provider refused this stream") + ".";
            case NOT_FOUND: return withCode("The provider could not find this stream") + ".";
            case BUSY: return withCode("The provider is busy right now") + ". Try again in a minute.";
            case SERVER: return withCode("The provider is unavailable right now") + ". Try again later.";
            case HTTP: return status > 0
                    ? "The provider returned HTTP " + status + " for this stream."
                    : "The provider returned an error for this stream.";
            case TIMEOUT: return "The provider took too long to respond. Try again.";
            case UNREACHABLE: return "This stream could not be reached. Try again when the connection is back.";
            case SECURE: return "The secure connection to the provider failed. Try again.";
            case UNREADABLE: return "This stream could not be read. It may not be a playable format.";
            case AUDIO: return "The stream's sound could not be played on this TV.";
            case STALLED: return "The stream stopped responding.";
            case ENDED: return "The stream ended before it could finish playing.";
            default: return "This stream could not be played.";
        }
    }

    /** Short cause phrase for a failover announcement or a status line; "" when unnamed. */
    String detail() {
        switch (cause) {
            case REFUSED: return withCode("the provider refused this stream");
            case NOT_FOUND: return withCode("the provider has no such stream");
            case BUSY: return withCode("the provider is busy right now");
            case SERVER: return withCode("the provider is unavailable right now");
            case HTTP: return status > 0 ? "the provider returned HTTP " + status : "";
            case TIMEOUT: return "the provider took too long to respond";
            case UNREACHABLE: return "the stream could not be reached";
            case SECURE: return "the secure connection to the provider failed";
            case UNREADABLE: return "the stream could not be read";
            case AUDIO: return "the stream's sound could not be played";
            case STALLED: return "the stream stopped responding";
            case ENDED: return "the stream ended";
            default: return "";
        }
    }
}
