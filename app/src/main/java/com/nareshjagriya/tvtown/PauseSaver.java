package com.nareshjagriya.tvtown;

import java.util.ArrayList;
import java.util.List;

/**
 * The pause screensaver's timing and artwork rules (#105, filled and sharpened in #106/#107,
 * sharpness-selected in #110), kept pure so the clock and the selection can be unit-tested with
 * synthetic times and sizes: VOD that stays paused for 30 continuous seconds — any interaction
 * restarts the clock — becomes a screensaver rotating the title's other known artwork, one piece
 * every {@link #ROTATE_MS}. The first key while it shows exits it (the caller consumes that key,
 * so it cannot also resume or seek); resuming playback ends it. The artwork list is only what the
 * app already resolved for the title when playback opened ({@link #collect} dedupes by picture,
 * puts TMDB pieces first (#110), and drops empties): nothing here fetches metadata, and an empty
 * list means no screensaver — the paused frame simply stays. Sharp pieces fill the whole screen
 * (#106/#107): wide art full-bleed, a portrait poster whole over a blurred, darkened fill of
 * itself, so no paused frame and no black bars ever show at the sides. A piece whose decoded
 * pixels are too few for the display ({@link #lowRes}) is skipped while a sharper piece may
 * still exist; when every piece is low-resolution the first one is shown whole and smaller over
 * its own blurred fill instead of stretched — never a pixelated full-bleed image (#110). Pieces
 * are held at full quality (#107): wide/still art at w1280, posters at w780 (see {@link Artwork}).
 */
final class PauseSaver {
    static final long DELAY_MS = 30_000L;
    static final long ROTATE_MS = 10_000L;
    static final int MAX_ART = 8;   // #143: package-visible — IptvProgress.read caps its mirror at the writer's bound

    enum Phase { PLAYING, WAITING, SHOWING }

    private Phase phase = Phase.PLAYING;
    private long pauseStart;
    private long showStart;

    Phase phase() { return phase; }
    boolean showing() { return phase == Phase.SHOWING; }
    boolean waiting() { return phase == Phase.WAITING; }

    /** Playback paused (or a fresh source): the 30-second clock starts now. */
    void onPaused(long now) {
        if (phase == Phase.SHOWING) return;   // still paused under the screensaver: no restart
        phase = Phase.WAITING;
        pauseStart = now;
    }

    /** Playback resumed (or ended, or the source changed): no clock, no screensaver. */
    void onResumed() { phase = Phase.PLAYING; }

    /** Any interaction while merely paused restarts the continuous-pause clock. */
    void onInteraction(long now) {
        if (phase == Phase.WAITING) pauseStart = now;
    }

    /** The exit key: back to the paused player, clock restarted from this moment. */
    void onKeyExit(long now) {
        phase = Phase.WAITING;
        pauseStart = now;
    }

    /** No artwork could be shown: stay on the paused frame and re-check after a full delay. */
    void defer(long now) {
        phase = Phase.WAITING;
        pauseStart = now;
    }

    /** The periodic check; true only on the tick that starts the screensaver. */
    boolean tick(long now) {
        if (phase == Phase.WAITING && now - pauseStart >= DELAY_MS) {
            phase = Phase.SHOWING;
            showStart = now;
            return true;
        }
        return false;
    }

    /** Which piece is up {@code now} into the show, or -1 when there is no art to rotate. */
    int indexAt(long now, int count) {
        if (count <= 0 || phase != Phase.SHOWING) return -1;
        long step = Math.max(0L, now - showStart) / ROTATE_MS;
        return (int) (step % count);
    }

    /**
     * The rotation list: the given addresses, empties and repeats (the same picture at
     * another TMDB size counts as a repeat) dropped, capped, with TMDB pieces first (#110 —
     * a stable partition: TMDB addresses keep their caller's relative order, then provider
     * addresses keep theirs). TMDB art is sharpened to its largest served size (#107), so it
     * is the sharp art by construction; provider art is served at whatever size the provider
     * has and is judged on its decoded pixels at show time ({@link #lowRes}). Pure; never
     * touches the network.
     */
    static List<String> collect(String... candidates) {
        List<String> out = new ArrayList<>();
        if (candidates != null) for (String url : candidates) add(out, url);
        return preferTmdb(out);
    }

    static List<String> collectFrom(Iterable<String> candidates) {
        List<String> out = new ArrayList<>();
        if (candidates != null) for (String url : candidates) add(out, url);
        return preferTmdb(out);
    }

    /** TMDB pieces first, each group in its original order (#110). */
    private static List<String> preferTmdb(List<String> in) {
        List<String> out = new ArrayList<>(in.size());
        for (String url : in) if (Artwork.isTmdb(url)) out.add(url);
        for (String url : in) if (!Artwork.isTmdb(url)) out.add(url);
        return out;
    }

    private static void add(List<String> out, String url) {
        if (url == null || url.trim().isEmpty() || out.size() >= MAX_ART) return;
        String clean = url.trim();
        for (String kept : out) if (Artwork.samePicture(clean, kept)) return;
        out.add(clean);
    }

    /** True when a piece is portrait (taller than wide): it is shown whole over its own blurred fill (#106), never centre-cropped and never letterboxed over the paused frame. */
    static boolean portraitPiece(int w, int h) { return ArtStage.portrait(w, h); }

    /**
     * Where a portrait piece stands whole on a screen-sized fill (#106): full screen height,
     * its own aspect kept, centred across (clamped inside the screen for a near-square source).
     * Pure {left, top, right, bottom} in screen pixels, so the composition is unit-tested
     * without a bitmap.
     */
    static float[] posterRect(int screenW, int screenH, int bmpW, int bmpH) {
        if (screenW <= 0 || screenH <= 0 || bmpW <= 0 || bmpH <= 0) return new float[]{0, 0, Math.max(0, screenW), Math.max(0, screenH)};
        float pw = screenH * (bmpW / (float) bmpH), ph = screenH;
        if (pw > screenW) { pw = screenW; ph = pw * (bmpH / (float) bmpW); }
        float left = (screenW - pw) / 2f, top = (screenH - ph) / 2f;
        return new float[]{left, top, left + pw, top + ph};
    }

    /**
     * The largest enlargement a piece may take to fill the display and still count as sharp
     * (#110): 1.5×. Chosen against the sizes the app already ships — TMDB's largest wide art
     * (w1280, #107) shown on a 1920-wide 1080p screen is enlarged exactly 1.5× and is the
     * sharp reference every full-screen surface already relies on, so the boundary sits there;
     * anything needing more than 1.5× interpolation is the soft, pixelated picture the owner
     * photographed (provider thumbnails commonly land at 2–4×). The boundary is inclusive:
     * exactly 1.5× is sharp.
     */
    static final float SHARP_UPSCALE = 1.5f;

    /**
     * True when a decoded piece's real pixels are too few for a screen of {@code screenW} ×
     * {@code screenH} (#110): judged on the bitmap the screensaver already loaded — no extra
     * fetch decides this. Wide art is centre-cropped to fill, so its enlargement is the larger
     * of the two axis ratios; a portrait piece is shown whole at full height, so its
     * enlargement is the height ratio. Low means that enlargement exceeds
     * {@link #SHARP_UPSCALE}. Callers pass the display size the piece would fill (the saver
     * caps its reference at its 1920 decode ceiling; the shared stage passes its 1280×720
     * bake size).
     */
    static boolean lowRes(int bmpW, int bmpH, int screenW, int screenH) {
        if (bmpW <= 0 || bmpH <= 0 || screenW <= 0 || screenH <= 0) return true;
        float upscale = portraitPiece(bmpW, bmpH)
                ? screenH / (float) bmpH
                : Math.max(screenW / (float) bmpW, screenH / (float) bmpH);
        return upscale > SHARP_UPSCALE;
    }

    /**
     * Where a low-resolution piece stands whole, uncropped and smaller, over its own blurred
     * fill (#110): the bitmap fitted inside the screen at its own aspect, enlarged by at most
     * {@code maxUpscale} (the caller passes {@link #SHARP_UPSCALE}, so even the fallback piece
     * is never enlarged past the sharp boundary), centred. Pure {left, top, right, bottom} in
     * screen pixels, so the composition is unit-tested without a bitmap.
     */
    static float[] containedRect(int screenW, int screenH, int bmpW, int bmpH, float maxUpscale) {
        if (screenW <= 0 || screenH <= 0 || bmpW <= 0 || bmpH <= 0) return new float[]{0, 0, Math.max(0, screenW), Math.max(0, screenH)};
        float scale = Math.min(screenW / (float) bmpW, screenH / (float) bmpH);
        if (maxUpscale > 0) scale = Math.min(scale, maxUpscale);
        float pw = bmpW * scale, ph = bmpH * scale;
        float left = (screenW - pw) / 2f, top = (screenH - ph) / 2f;
        return new float[]{left, top, left + pw, top + ph};
    }

    /**
     * The next piece to try after {@code from} when a low-resolution piece is skipped (#110):
     * the first index after {@code from} (wrapping) that has not been tried yet in this show,
     * or -1 when every piece has been tried — the caller then shows the remembered
     * low-resolution piece over its fill instead of searching further. Pure.
     */
    static int nextUntried(int from, int count, java.util.Set<Integer> tried) {
        if (count <= 0) return -1;
        for (int step = 1; step <= count; step++) {
            int next = Math.floorMod(from + step, count);
            if (tried == null || !tried.contains(next)) return next;
        }
        return -1;
    }

    /**
     * The episode's own art at full quality (#107), judged against the record's other picture
     * ({@code otherPicture}, the inherited backdrop): when the art is that picture's own image
     * it stays a poster (w780); a distinct still is wide art (w1280). A poster judged wide here
     * (a movie whose backdrop is distinct wide art) is still safe: the snapshot already holds
     * the same poster at w780 and dedupes this address out, and the saver view retries any
     * failed piece once at poster size.
     */
    static String artFull(String art, String otherPicture) { return Artwork.fullBleed(art, otherPicture); }
}
