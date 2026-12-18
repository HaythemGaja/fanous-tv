package com.nareshjagriya.tvtown;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * #102: the app gold double-frame as a background for focused dialog rows — two
 * concentric gold rounded strokes (wide outer, fine inner), matching the focused
 * pill drawn by {@link ToggleSwitch} and the gold focus language elsewhere.
 */
final class DoubleFrameDrawable extends Drawable {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF boundsRect = new RectF(), innerRect = new RectF();   // #116: reused per draw, no allocation in the draw path
    private final float density;
    private final float radiusDp;

    DoubleFrameDrawable(float density) { this(density, 10); }

    DoubleFrameDrawable(float density, float radiusDp) {
        this.density = density;
        this.radiusDp = radiusDp;
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(0xFFD4A64A);   // NoirKit gold
    }

    @Override public void draw(Canvas canvas) {
        boundsRect.set(getBounds());
        float r = radiusDp * density;
        paint.setStrokeWidth(Math.max(1f, 1.6f * density));
        canvas.drawRoundRect(boundsRect, r, r, paint);
        paint.setStrokeWidth(Math.max(1f, 1f * density));
        float inset = 3.5f * density;
        innerRect.set(boundsRect.left + inset, boundsRect.top + inset, boundsRect.right - inset, boundsRect.bottom - inset);
        if (innerRect.width() > 0 && innerRect.height() > 0)
            canvas.drawRoundRect(innerRect, Math.max(1f, r - inset), Math.max(1f, r - inset), paint);
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }

    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }

    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
