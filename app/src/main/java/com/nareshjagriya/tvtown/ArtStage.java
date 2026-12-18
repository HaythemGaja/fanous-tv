package com.nareshjagriya.tvtown;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

import androidx.annotation.Nullable;

/**
 * The picture behind a screen: a title's art over the whole screen, dissolving into the next, with its blurred copy
 * for glass and its colour for what's selected. The same stage on every page, so they all feel like Home.
 */
final class ArtStage {

    private static final long FADE_MS = 450;

    private final View host;
    private final Paint bits = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final RectF screen = new RectF();
    @Nullable
    private Bitmap art, old, frost, oldFrost;
    @Nullable
    private String want, ready, baking;
    private long fadeAt;
    /** The wanted picture is portrait art standing in for a backdrop — or low-resolution art cover() already composed whole over its fill (#110): drawn whole, never shifted (#51). */
    private boolean portraitArt;
    @Nullable
    private Bitmap wantBitmap;

    ArtStage(View host) {
        this.host = host;
    }

    void show(@Nullable String url) {
        if (java.util.Objects.equals(want,url) && wantBitmap == null) return;
        if (url == null) {
            art = null; old = null; frost = null; oldFrost = null; ready = null; portraitArt = false;
        }
        want = url;
        wantBitmap = null;
        host.invalidate();
    }

    /** A picture already in memory (a song's cover), known by `key`. */
    void show(String key, Bitmap picture) {
        if (key.equals(want) && wantBitmap == picture) return;
        want = key;
        wantBitmap = picture;
        host.invalidate();
    }

    @Nullable
    Bitmap frost() {
        return frost;
    }

    RectF screen() {
        screen.set(0, 0, host.getWidth(), host.getHeight());
        return screen;
    }

    Paint bits() {
        return bits;
    }

    boolean moving(long now) {
        return old != null && now - fadeAt < FADE_MS;
    }

    boolean readyToDraw(String url) {
        if (url == null) return false;
        bake();
        return url.equals(ready) && art != null;
    }

    void draw(Canvas c, long now) {
        bake();
        c.drawColor(0xFF050506);
        RectF s = screen();
        if (art == null && old == null) Frost.page(c, s);   // no picture (yet, or at all): the shiny black page, not a void
        if (old != null && now - fadeAt < FADE_MS) c.drawBitmap(old, null, s, bits);
        else old = null;
        if (art != null) {
            bits.setAlpha(old != null ? Math.round(255f * (now - fadeAt) / FADE_MS) : 255);
            c.drawBitmap(art, null, s, bits);
            bits.setAlpha(255);
        }
    }

    /**
     * The full-screen hero background for Discover's Movies/Series sections (#51): the same
     * picture and crossfade as {@link #draw}, but landscape art is drawn slightly enlarged and
     * lifted — a 16:9 frame scaled up and shifted up — so the focal area (faces sit in the
     * upper part of a backdrop) stays in the open space above the poster row instead of
     * sinking behind it. The destination keeps the picture's own 16:9 ratio, and the part
     * that falls off the screen is clipped by the view, so nothing is ever stretched.
     * Portrait art (a poster standing in for a backdrop) is drawn whole by {@link #draw}
     * instead: shifting it would crop the poster the stage already took care to keep whole.
     */
    void drawHero(Canvas c, long now) {
        if (portraitArt) { draw(c, now); return; }
        bake();
        c.drawColor(0xFF050506);
        RectF s = screen();
        if (art == null && old == null) { Frost.page(c, s); return; }
        float[] hr = heroRect(s.width(), s.height(), heroBox);   // #116: reused, no per-draw allocation
        heroDest.set(s.left + hr[0], s.top + hr[1], s.left + hr[2], s.top + hr[3]);
        if (old != null && now - fadeAt < FADE_MS) c.drawBitmap(old, null, heroDest, bits);
        else old = null;
        if (art != null) {
            bits.setAlpha(old != null ? Math.round(255f * (now - fadeAt) / FADE_MS) : 255);
            c.drawBitmap(art, null, heroDest, bits);
            bits.setAlpha(255);
        }
    }

    /** How far the hero background is enlarged (its height against the screen's). */
    static final float HERO_SCALE = 1.2f;
    /** How far the enlarged frame is lifted, as a fraction of the screen height. */
    static final float HERO_LIFT = 0.12f;

    /**
     * The hero destination frame {left, top, right, bottom} for a screen of w x h: the
     * picture's 16:9 frame scaled to cover the screen, enlarged by {@link #HERO_SCALE} and
     * lifted by {@link #HERO_LIFT} of the screen height, centred across. Pure geometry
     * (plain floats, no Android types) so it can be unit-tested off the View.
     */
    static float[] heroRect(float w, float h) {
        return heroRect(w, h, new float[4]);
    }

    /** As {@link #heroRect(float, float)} into a caller's own array (#116: the draw path reuses one, no per-frame allocation). */
    static float[] heroRect(float w, float h, float[] out) {
        float fh = Math.max(h, w * 9 / 16f) * HERO_SCALE;
        float fw = fh * 16 / 9f;
        float left = (w - fw) / 2;
        float top = -h * HERO_LIFT;
        out[0] = left; out[1] = top; out[2] = left + fw; out[3] = top + fh;
        return out;
    }

    private final float[] heroBox = new float[4];
    private final RectF heroDest = new RectF();

    private final android.graphics.Path clip = new android.graphics.Path();

    /**
     * For pages with a lot to read: the blurred picture behind everything, kept dark enough for white words on any
     * film, and the sharp picture in its own window.
     */
    /** drawSoft gives the shiny black page (Frost.page) instead of the blurred picture: My Movies, Discover. */
    boolean black;

    void drawSoft(Canvas c, long now, RectF window, float rad) {
        bake();
        c.drawColor(0xFF050506);
        RectF s = screen();
        boolean fading = old != null && now - fadeAt < FADE_MS;
        if (!fading) old = null;
        int a = fading ? Math.round(255f * (now - fadeAt) / FADE_MS) : 255;
        if (black) Frost.page(c, s);   // the shiny black page, no picture behind
        else {
            if (fading && oldFrost != null) c.drawBitmap(oldFrost, null, s, bits);
            if (frost != null) {
                bits.setAlpha(a);
                c.drawBitmap(frost, null, s, bits);
                bits.setAlpha(255);
            }
            c.drawColor(0x8C060607);
        }
        c.save();
        clip.reset();
        clip.addRoundRect(window, rad, rad, android.graphics.Path.Direction.CW);
        c.clipPath(clip);
        if (fading) c.drawBitmap(old, null, window, bits);
        if (art != null) {
            bits.setAlpha(a);
            c.drawBitmap(art, null, window, bits);
            bits.setAlpha(255);
        }
        c.restore();
    }

    /** Fetches and prepares the wanted picture off the main thread. */
    private void bake() {
        String key = want;
        if (key == null || key.equals(ready) || baking != null) return;
        Bitmap got = wantBitmap != null ? wantBitmap : ImageCache.get(key, host::postInvalidate, null, 1280);
        if (got == null) return;
        baking = key;
        // #110: low-resolution art is already composed whole over its fill by cover(), so the
        // hero draws it whole (draw) instead of enlarged and lifted (drawHero).
        portraitArt = portrait(got.getWidth(), got.getHeight())
                || PauseSaver.lowRes(got.getWidth(), got.getHeight(), 1280, 720);
        new Thread(() -> {
            Bitmap full = null, blurred = null;
            try {
                full = cover(got);
                blurred = WheelArt.glassCopy(full, 320, 1f);
            } catch (RuntimeException | OutOfMemoryError e) {
                android.util.Log.w("TVTown", "stage: " + Secrets.scrub(String.valueOf(e.getMessage())));
            }
            final Bitmap f = full, b = blurred;
            final int accent = b != null ? Frost.accent(b) : Frost.accentNow;
            host.post(() -> {
                baking = null;
                if (key.equals(want) && f != null) {
                    old = art;
                    oldFrost = frost;
                    fadeAt = SystemClock.uptimeMillis();
                    art = f;
                    frost = b;
                    GlassSheet.frost = b;
                    Frost.accentNow = accent;
                    ready = key;
                }
                host.invalidate();
            });
        }, "stage").start();
    }

    /** True when a picture is portrait (taller than wide): it must never be sliced into a wide band. */
    static boolean portrait(int w, int h) {
        return h > w;
    }

    /**
     * The home hero's picture (#69): always a full-bleed 16:9 fill, centre-cropped
     * with the same top bias as wide art — including portrait art, when a poster
     * is the only art a title has. The owner asked for the media's own art behind
     * the whole hero instead of a dark page with the poster standing at the side;
     * the hero's gradient scrims keep the words readable over it, as on the
     * Movies/Series hero (#51). Discover and title pages keep using
     * {@link #cover}, which never slices a portrait poster into a band.
     */
    static Bitmap coverFill(Bitmap b) {
        if (!portrait(b.getWidth(), b.getHeight())) return cover(b);
        Bitmap out = Bitmap.createBitmap(1280, 720, ImageCache.config(1280));
        Canvas canvas = new Canvas(out);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        p.setColor(Color.WHITE);
        float want = 16 / 9f;
        int h = Math.round(b.getWidth() / want), y = Math.round((b.getHeight() - h) * 0.2f);
        canvas.drawBitmap(b, new Rect(0, y, b.getWidth(), y + h), new Rect(0, 0, 1280, 720), p);
        return out;
    }

    /**
     * The picture prepared for the screen at 1280 x 720. Sharp wide art is centre-cropped to
     * 16:9 as before. Portrait art (a poster standing in for a backdrop) is NEVER cropped into
     * a band: the frame is filled with a blurred, darkened blow-up of the same picture — the
     * frost treatment — and the poster itself is drawn whole, full height, towards the right
     * where the pages keep their text on the left. #110: a picture whose decoded pixels are
     * too few for the 1280x720 bake ({@link PauseSaver#lowRes} — a small provider piece) takes
     * the same fill treatment instead of a stretched crop (wide) or a full-height blow-up
     * (portrait): drawn whole, uncropped and smaller, centred, enlarged by at most
     * {@link PauseSaver#SHARP_UPSCALE} over its own blurred, darkened fill.
     */
    static Bitmap cover(Bitmap b) {
        Bitmap out = Bitmap.createBitmap(1280, 720, ImageCache.config(1280));
        Canvas canvas = new Canvas(out);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        p.setColor(Color.WHITE);
        float want = 16 / 9f, have = b.getWidth() / (float) b.getHeight();
        boolean low = PauseSaver.lowRes(b.getWidth(), b.getHeight(), 1280, 720);   // #110
        if (!portrait(b.getWidth(), b.getHeight()) && !low) {
            Rect from;
            if (have > want) {
                int w = Math.round(b.getHeight() * want), x = (b.getWidth() - w) / 2;
                from = new Rect(x, 0, x + w, b.getHeight());
            } else {
                int h = Math.round(b.getWidth() / want), y = Math.round((b.getHeight() - h) * 0.2f);
                from = new Rect(0, y, b.getWidth(), y + h);
            }
            canvas.drawBitmap(b, from, new Rect(0, 0, 1280, 720), p);
            return out;
        }
        // Blurred fill: a thumbnail of the picture, blown up to cover the frame, then darkened.
        Bitmap tiny = Bitmap.createScaledBitmap(b, 48, WheelArt.glassHeight(48, b.getWidth(), b.getHeight()), true);   // #158: bounded, as the glass copy's height is (#157) — an extreme-aspect strip asked for a 48 x 3.1M thumbnail and the bake died on it
        int sh = Math.max(1, Math.round(tiny.getWidth() / want)), sy = Math.max(0, (tiny.getHeight() - sh) / 2);
        canvas.drawBitmap(tiny, new Rect(0, sy, tiny.getWidth(), Math.min(tiny.getHeight(), sy + sh)),
                new Rect(0, 0, 1280, 720), p);
        canvas.drawColor(0x59000000);
        // The picture whole over the fill, with a soft shadow so it reads as a card: a sharp
        // portrait poster full height, right of centre (as before); a low-resolution piece
        // (#110) smaller, centred, never enlarged past the sharp boundary.
        float[] r;
        if (low) {
            r = PauseSaver.containedRect(1280, 720, b.getWidth(), b.getHeight(), PauseSaver.SHARP_UPSCALE);
        } else {
            float ph = 720f, pw = ph * b.getWidth() / b.getHeight();
            float left = 1280 - pw - 90;
            r = new float[]{left, 0, left + pw, ph};
        }
        Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        shadow.setColor(0x80000000);
        shadow.setShadowLayer(36, 0, 10, 0xCC000000);
        canvas.drawRect(r[0], r[1], r[2], r[3], shadow);
        canvas.drawBitmap(b, null, new RectF(r[0], r[1], r[2], r[3]), p);
        return out;
    }
}
