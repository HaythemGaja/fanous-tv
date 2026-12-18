package com.nareshjagriya.tvtown;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * #102: an iPhone-style pill switch for the Pause live TV and Guest mode settings —
 * a coloured track with a knob that sits right when on and left when off, sliding as
 * the state changes. The on-track is the app gold ({@code 0xFFD4A64A}, NoirKit), not
 * iOS green: gold reads as "on" everywhere else in this app (focus, accents), so the
 * switch speaks the same language. Off is a warm gray. The knob is ivory in both
 * states. When focused the pill draws the app gold double-frame around itself.
 *
 * <p>Pure helpers ({@link #knobFraction}, {@link #slideFraction}, {@link #lerpColor})
 * carry the geometry/colour decisions so they can be unit-tested off the TV; this
 * view only draws them.
 */
final class ToggleSwitch extends View {

    /** On-track: the NoirKit gold. */
    static final int ON_TRACK = 0xFFD4A64A;
    /** Off-track: warm gray, darker than the knob so the knob reads at a glance. */
    static final int OFF_TRACK = 0xFF6E6355;
    /** The knob (ivory, both states, as on iOS). */
    static final int KNOB = 0xFFF4EDE1;

    private static final long SLIDE_MS = 180;

    private boolean on;
    private float progress;   // 0 = knob fully left (off), 1 = fully right (on)
    private ValueAnimator animator;
    private final RectF pill = new RectF(), inner = new RectF();   // #116: reused per draw
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shade = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint frame = new Paint(Paint.ANTI_ALIAS_FLAG);

    ToggleSwitch(Context c) {
        super(c);
        setFocusable(true);
        setFocusableInTouchMode(false);
        track.setStyle(Paint.Style.FILL);
        knobPaint.setStyle(Paint.Style.FILL);
        knobPaint.setColor(KNOB);
        shade.setStyle(Paint.Style.FILL);
        shade.setColor(0x55000000);
        frame.setStyle(Paint.Style.STROKE);
        frame.setColor(ON_TRACK);
    }

    boolean isOn() { return on; }

    /** Sets the state; with {@code animate} the knob slides to its new side. */
    void setOn(boolean value, boolean animate) {
        on = value;
        float target = knobFraction(value);
        if (animator != null) { animator.cancel(); animator = null; }
        if (!animate || progress == target) {
            progress = target;
            invalidate();
            return;
        }
        final float from = progress;
        animator = ValueAnimator.ofFloat(from, target);
        animator.setDuration(SLIDE_MS);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a -> {
            progress = slideFraction(from, target, a.getAnimatedFraction());
            invalidate();
        });
        animator.start();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        float d = getResources().getDisplayMetrics().density;
        setMeasuredDimension(resolveSize(Math.round(68 * d), widthSpec),
                resolveSize(Math.round(38 * d), heightSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        float d = getResources().getDisplayMetrics().density;
        // Focus double-frame needs room that never shifts the pill: always inset.
        float inset = 7 * d;
        float w = getWidth() - 2 * inset, h = getHeight() - 2 * inset;
        if (w <= 0 || h <= 0) return;
        pill.set(inset, inset, inset + w, inset + h);
        float radius = h / 2f;
        track.setColor(lerpColor(OFF_TRACK, ON_TRACK, progress));
        canvas.drawRoundRect(pill, radius, radius, track);
        float knobR = radius - 3.5f * d;
        float leftX = inset + knobR + 3.5f * d;
        float rightX = inset + w - knobR - 3.5f * d;
        float kx = leftX + (rightX - leftX) * progress;
        float cy = inset + h / 2f;
        canvas.drawCircle(kx, cy + 1.5f * d, knobR, shade);   // soft drop shade
        canvas.drawCircle(kx, cy, knobR, knobPaint);
        if (hasFocus()) {
            frame.setStrokeWidth(Math.max(1f, 1.6f * d));
            canvas.drawRoundRect(pill, radius, radius, frame);
            frame.setStrokeWidth(Math.max(1f, 1f * d));
            inner.set(pill.left - 3.5f * d, pill.top - 3.5f * d,
                    pill.right + 3.5f * d, pill.bottom + 3.5f * d);
            canvas.drawRoundRect(inner, radius + 3.5f * d, radius + 3.5f * d, frame);
        }
    }

    /** Knob position for a settled state: right (1) when on, left (0) when off. Pure. */
    static float knobFraction(boolean on) { return on ? 1f : 0f; }

    /** Knob position part-way through a slide from {@code from} to {@code to}. Pure. */
    static float slideFraction(float from, float to, float t) {
        float clamped = Math.max(0f, Math.min(1f, t));
        return from + (to - from) * clamped;
    }

    /** Per-channel colour blend for the sliding track. Pure. */
    static int lerpColor(int a, int b, float t) {
        float clamped = Math.max(0f, Math.min(1f, t));
        int r = channel(a, 16) + Math.round((channel(b, 16) - channel(a, 16)) * clamped);
        int g = channel(a, 8) + Math.round((channel(b, 8) - channel(a, 8)) * clamped);
        int bl = channel(a, 0) + Math.round((channel(b, 0) - channel(a, 0)) * clamped);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    private static int channel(int colour, int shift) { return (colour >> shift) & 0xFF; }
}
