package com.nareshjagriya.tvtown;

import android.animation.ObjectAnimator;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * The pause screensaver itself (#105, filled in #106): full-screen, over the paused picture and
 * its transport, crossfading the title's other known artwork every {@link PauseSaver#ROTATE_MS}
 * with a slow zoom on each piece, and a quiet caption (the series or movie name, the episode
 * under it, the title's logo beside the words when one is known). Every piece fills the whole
 * screen (#106): wide art full-bleed, and a portrait poster shown whole and uncropped over a
 * blurred, darkened fill of the same artwork baked into the piece itself — so no paused-video
 * frame and no black bars are ever visible at the sides, and the crossfade and zoom run across
 * the one composed picture. The next piece is prefetched while the current one shows, so a
 * transition never waits on a load. Sharpness selection (#110): a decoded piece too small for
 * the display ({@link PauseSaver#lowRes}) is skipped while an untried piece may yet be sharp,
 * so low-resolution provider art never stretches full-screen beside sharper TMDB art; when
 * every piece is low-resolution the first one is shown whole and smaller over a blurred,
 * darkened fill of itself instead — never pixelated full-bleed, never black. The first piece
 * fades in over the paused frame, so a slow load never shows black; if no piece can be shown
 * at all the view hides itself and the paused frame simply stays. Never focusable: the
 * activity owns every key while it is up.
 */
final class PauseSaverView extends FrameLayout {
    interface Listener { void exhausted(); }

    private final Activity activity;
    private final ImageView[] layers = new ImageView[2];
    private final ImageView logoView;
    private final TextView headline, subline;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private Listener listener;
    private List<String> art = java.util.Collections.emptyList();
    private boolean showing;
    private int front, index, failures, pendingIndex = -1;
    private ObjectAnimator kenX, kenY;
    // #110 sharpness selection: pieces decoded so far in this show, the first low-resolution
    // piece (held for the over-fill fallback if nothing sharp exists), and whether every piece
    // is already known low-resolution (later rotations then show each low piece over its fill
    // directly instead of searching again). The held bitmap stays cache-owned; only composites
    // baked from it belong to this view.
    private final java.util.Set<Integer> tried = new java.util.HashSet<>();
    private Bitmap lowFallback;
    private int lowFallbackIndex = -1;
    private boolean onlyLowRes;

    private final Runnable rotate = new Runnable() {
        @Override public void run() {
            if (!showing || art.size() < 2) return;
            loadInto(1 - front, (index + 1) % art.size());
        }
    };
    /** A piece whose load never answers (a refused address) must not stall the rotation. */
    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            if (showing && pendingIndex >= 0) fail(pendingIndex);
        }
    };

    PauseSaverView(Activity context) {
        super(context);
        activity = context;
        setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        setFocusable(false);
        setClickable(false);

        for (int i = 0; i < layers.length; i++) {
            layers[i] = new ImageView(context);
            layers[i].setScaleType(ImageView.ScaleType.CENTER_CROP);
            layers[i].setAlpha(0f);
            addView(layers[i], new FrameLayout.LayoutParams(-1, -1));
        }
        // The caption's own scrim (#63): clear over most of the picture, dark only at the bottom edge.
        View scrim = new View(context);
        scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x000A0910, 0x000A0910, 0x000A0910, 0x700A0910, 0xC00A0910}));
        addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout caption = new LinearLayout(context);
        caption.setGravity(Gravity.CENTER_VERTICAL);
        caption.setPadding(dp(48), dp(20), dp(48), dp(36));
        logoView = new ImageView(context);
        logoView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logoView.setVisibility(GONE);
        caption.addView(logoView, dp(120), dp(44));
        LinearLayout words = new LinearLayout(context);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPaddingRelative(dp(16), 0, 0, 0);
        headline = VodPanel.label(context, 34, Color.WHITE, true);
        subline = VodPanel.label(context, 16, NoirKit.IVORY_SOFT, false);
        words.addView(headline);
        words.addView(subline);
        caption.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        addView(caption, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        setVisibility(GONE);
    }

    void setListener(Listener listener) { this.listener = listener; }
    boolean showing() { return showing; }

    private int dp(int value) { return VodPanel.dp(activity, value); }

    void show(List<String> art, String headlineText, String sublineText, String logoUrl) {
        hide();   // clears any previous run (rotation, animators, layers)
        this.art = art == null ? java.util.Collections.emptyList() : art;
        headline.setText(headlineText == null ? "" : headlineText);
        subline.setText(sublineText == null ? "" : sublineText);
        subline.setVisibility(sublineText == null || sublineText.isEmpty() ? GONE : VISIBLE);
        loadLogo(logoUrl);
        if (this.art.isEmpty()) return;   // the caller checks too: no art, no screensaver
        showing = true;
        front = 0;
        index = 0;
        failures = 0;
        layers[0].setAlpha(0f);
        layers[1].setAlpha(0f);
        setVisibility(VISIBLE);
        loadInto(0, 0);
        if (this.art.size() == 1) {
            // One piece only: hold it with the slow breathing zoom until a key ends this.
        }
    }

    private void loadLogo(String logoUrl) {
        logoView.setImageDrawable(null);
        logoView.setVisibility(GONE);
        if (logoUrl == null || logoUrl.isEmpty()) return;
        int want = dp(120);   // #116: the logo box is 120dp wide; a fixed 240 decoded soft on denser sets
        Runnable ready = () -> {
            Bitmap b = ImageCache.get(logoUrl, null, null, want);
            if (b != null && showing) {
                logoView.setImageBitmap(b);
                logoView.setVisibility(VISIBLE);
            }
        };
        Bitmap b = ImageCache.get(logoUrl, ready, null, want);
        if (b != null) {
            logoView.setImageBitmap(b);
            logoView.setVisibility(VISIBLE);
        }
    }

    private void loadInto(final int layer, final int artIndex) {
        loadInto(layer, artIndex, art.get(artIndex), false);
    }

    /**
     * Loads one piece at full-screen decode width (#107: the addresses are already the large
     * sizes — wide art w1280, posters w780 — and asking at 1920 keeps a small cached decode
     * from standing in for the full-screen piece). A piece that still fails to load retries
     * once at poster size before giving up on it: a wide-size address for a poster file is
     * the one misclassification that can 404, and the poster size is the safe form of the
     * same picture.
     */
    private void loadInto(final int layer, final int artIndex, final String url, final boolean posterRetry) {
        pendingIndex = artIndex;
        handler.removeCallbacks(watchdog);
        handler.postDelayed(watchdog, PauseSaver.ROTATE_MS);
        Runnable ready = () -> {
            if (!showing) return;
            Bitmap b = ImageCache.get(url, null, null, 1920);
            if (b != null) present(layer, artIndex, b);
            else if (!posterRetry) {
                String poster = Artwork.posterFull(url);
                if (poster != null && !poster.equals(url)) { loadInto(layer, artIndex, poster, true); return; }
                fail(artIndex);
            } else fail(artIndex);
        };
        Bitmap b = ImageCache.get(url, ready, null, 1920);
        if (b != null) present(layer, artIndex, b);
    }

    private void present(int layer, int artIndex, Bitmap bitmap) {
        if (!showing) return;
        handler.removeCallbacks(watchdog);
        pendingIndex = -1;
        failures = 0;
        // #110: judge the decoded pixels against the display reference (the view's size capped
        // at the 1920 decode ceiling) before anything is shown. A sharp piece makes any held
        // low-resolution fallback moot. A low-resolution piece is skipped — the current picture
        // (or the paused frame, on the first piece) stays up — while an untried piece may yet
        // be sharp; once every piece has been tried and none was sharp, the first low-resolution
        // piece is shown over its fill (below) instead of stretched.
        int[] ref = referenceSize();
        boolean low = PauseSaver.lowRes(bitmap.getWidth(), bitmap.getHeight(), ref[0], ref[1]);
        tried.add(artIndex);
        if (!low) {
            onlyLowRes = false;
            lowFallback = null;
            lowFallbackIndex = -1;
            tried.clear();
            tried.add(artIndex);
        } else if (!onlyLowRes) {
            if (lowFallback == null) { lowFallback = bitmap; lowFallbackIndex = artIndex; }
            int next = PauseSaver.nextUntried(artIndex, art.size(), tried);
            if (next >= 0) {
                loadInto(1 - front, next);
                return;
            }
            onlyLowRes = true;
            bitmap = lowFallback;
            artIndex = lowFallbackIndex;
        }
        ImageView view = layers[layer];
        // #106/#110: sharp pieces fill the screen — wide art centre-cropped full-bleed, a portrait
        // piece baked whole over its own blurred, darkened fill (fillComposite) — so neither the
        // paused frame nor black bars ever show at the sides. A low-resolution-only piece is
        // baked whole and smaller over the same fill (lowResComposite), never stretched.
        Bitmap shown = low ? lowResComposite(bitmap)
                : PauseSaver.portraitPiece(bitmap.getWidth(), bitmap.getHeight())
                ? fillComposite(bitmap) : bitmap;
        view.setScaleType(ImageView.ScaleType.CENTER_CROP);
        view.setImageBitmap(shown);
        view.setTranslationX(0f);
        view.setScaleX(1f);
        view.setScaleY(1f);
        boolean first = artIndex == index && layers[front].getDrawable() == null;
        if (layer == front || first) {
            front = layer;
            index = artIndex;
            fadeTo(view, 1f);
        } else {
            fadeTo(view, 1f);
            fadeTo(layers[front], 0f);
            front = layer;
            index = artIndex;
        }
        startKenBurns(view);
        scheduleRotate();
        prefetchNext(artIndex);
    }

    /** #106: while this piece shows, fetch the next one, so the crossfade never waits on a load. Fire-and-forget through the usual cache; the piece itself loads as before when its turn comes. */
    private void prefetchNext(int artIndex) {
        if (art == null || art.size() < 2) return;
        String next = art.get((artIndex + 1) % art.size());
        if (next != null && !next.isEmpty()) ImageCache.get(next, null, null, 1920);   // #116: at the 1920 decode the load asks for, not the bare-url screen-width decode
    }

    /** The display reference every full-screen judgement and composite uses: the view's size capped at the 1920 decode ceiling (before layout: the display's size, capped the same way). */
    private int[] referenceSize() {
        if (getWidth() > 0 && getHeight() > 0) {
            int sw = Math.min(getWidth(), 1920);
            int sh = Math.max(1, Math.round(getHeight() * (sw / (float) getWidth())));
            return new int[]{sw, sh};
        }
        android.util.DisplayMetrics m = activity.getResources().getDisplayMetrics();
        int sw = Math.min(Math.max(1, m.widthPixels), 1920);
        int sh = Math.max(1, m.heightPixels > 0 ? Math.round(m.heightPixels * (sw / (float) Math.max(1, m.widthPixels))) : sw * 9 / 16);
        return new int[]{sw, sh};
    }

    /**
     * The #106 fill composition for one portrait piece: a screen-sized picture whose fill is
     * the piece itself, blurred and darkened (the app's frosted-glass treatment, as the hero's
     * blurred-poster background), with the piece drawn whole and uncropped centred over it
     * ({@link PauseSaver#posterRect}). Baked once per piece, so the crossfade, the slow zoom
     * and the single-piece breathing all run across the one composed picture. The source stays
     * cache-owned and is never recycled here; the composite is this view's alone.
     */
    private Bitmap fillComposite(Bitmap b) {
        return bakeFill(b, null);
    }

    /**
     * The #110 low-resolution composition: the same blurred, darkened fill of the piece itself,
     * with the piece drawn whole, uncropped and smaller over it
     * ({@link PauseSaver#containedRect} capped at {@link PauseSaver#SHARP_UPSCALE}) — shown
     * only when no sharper piece exists, so a small provider picture is never stretched
     * full-screen and never leaves black or the paused frame at the sides.
     */
    private Bitmap lowResComposite(Bitmap b) {
        int[] ref = referenceSize();
        float[] r = PauseSaver.containedRect(ref[0], ref[1], b.getWidth(), b.getHeight(), PauseSaver.SHARP_UPSCALE);
        return bakeFill(b, r);
    }

    /** The shared fill bake: the piece's blurred, darkened self as the fill, the piece whole over it at {@code rect} (or {@link PauseSaver#posterRect} when null). */
    private Bitmap bakeFill(Bitmap b, float[] rect) {
        int[] ref = referenceSize();
        int sw = ref[0], sh = ref[1];
        Bitmap out = Bitmap.createBitmap(sw, sh, ImageCache.config(1280));
        Canvas canvas = new Canvas(out);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        p.setDither(true);
        Bitmap blurred = WheelArt.glassCopy(b, 320, 1f);
        float want = sw / (float) sh, have = blurred.getWidth() / (float) blurred.getHeight();
        android.graphics.Rect from;
        if (have > want) {
            int w = Math.round(blurred.getHeight() * want), x = (blurred.getWidth() - w) / 2;
            from = new android.graphics.Rect(x, 0, x + w, blurred.getHeight());
        } else {
            int h = Math.round(blurred.getWidth() / want), y = Math.max(0, (blurred.getHeight() - h) / 2);
            from = new android.graphics.Rect(0, y, blurred.getWidth(), Math.min(blurred.getHeight(), y + h));
        }
        canvas.drawBitmap(blurred, from, new android.graphics.Rect(0, 0, sw, sh), p);
        blurred.recycle();
        canvas.drawColor(0x59000000);
        float[] r = rect != null ? rect : PauseSaver.posterRect(sw, sh, b.getWidth(), b.getHeight());
        Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        shadow.setColor(0x80000000);
        shadow.setShadowLayer(36, 0, 10, 0xCC000000);
        canvas.drawRect(r[0], r[1], r[2], r[3], shadow);
        canvas.drawBitmap(b, null, new android.graphics.RectF(r[0], r[1], r[2], r[3]), p);
        return out;
    }

    private void fadeTo(ImageView view, float alpha) {
        view.animate().cancel();
        if (Lite.on) { view.setAlpha(alpha); return; }
        view.animate().alpha(alpha).setDuration(Theme.BACKDROP_FADE_MS).start();
    }

    private void startKenBurns(ImageView view) {
        stopKenBurns();
        if (Lite.on) return;
        boolean hold = art.size() == 1;   // one piece: breathe back and forth instead of swapping
        kenX = zoom(view, "scaleX", hold);
        kenY = zoom(view, "scaleY", hold);
    }

    private ObjectAnimator zoom(ImageView view, String property, boolean hold) {
        ObjectAnimator anim = ObjectAnimator.ofFloat(view, property, 1f, 1.08f);
        anim.setDuration(PauseSaver.ROTATE_MS);
        anim.setInterpolator(new LinearInterpolator());
        if (hold) { anim.setRepeatMode(ObjectAnimator.REVERSE); anim.setRepeatCount(ObjectAnimator.INFINITE); }
        anim.start();
        return anim;
    }

    private void stopKenBurns() {
        if (kenX != null) { kenX.cancel(); kenX = null; }
        if (kenY != null) { kenY.cancel(); kenY = null; }
    }

    private void scheduleRotate() {
        handler.removeCallbacks(rotate);
        if (showing && art.size() > 1) handler.postDelayed(rotate, PauseSaver.ROTATE_MS);
    }

    private void fail(int artIndex) {
        if (!showing || artIndex != pendingIndex) return;
        pendingIndex = -1;
        handler.removeCallbacks(watchdog);
        failures++;
        if (failures >= art.size()) {
            // #110: a low-resolution piece that decoded earlier is still showable — show it over
            // its fill rather than giving up on the screensaver while it is in hand. present()
            // settles onlyLowRes and resets the failure streak.
            if (!onlyLowRes && lowFallback != null) {
                onlyLowRes = true;
                present(1 - front, lowFallbackIndex, lowFallback);
                return;
            }
            hide();   // nothing can be shown: the paused frame stays (#105)
            if (listener != null) listener.exhausted();
            return;
        }
        int next = (artIndex + 1) % art.size();
        if (layers[front].getDrawable() == null && next == artIndex) next = (next + 1) % art.size();
        loadInto(1 - front, next);
        scheduleRotate();
    }

    void hide() {
        showing = false;
        pendingIndex = -1;
        tried.clear();
        lowFallback = null;
        lowFallbackIndex = -1;
        onlyLowRes = false;
        handler.removeCallbacks(rotate);
        handler.removeCallbacks(watchdog);
        stopKenBurns();
        for (ImageView layer : layers) {
            layer.animate().cancel();
            layer.setImageDrawable(null);
            layer.setAlpha(0f);
            layer.setScaleX(1f);
            layer.setScaleY(1f);
            layer.setTranslationX(0f);
        }
        setVisibility(GONE);
    }

    @Override protected void onDetachedFromWindow() { hide(); super.onDetachedFromWindow(); }
}
