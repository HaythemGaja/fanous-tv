package com.nareshjagriya.tvtown;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;

/** A programme still fills the preview. A station logo keeps its own aspect ratio on a card. */
final class ChannelArt {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF card = new RectF(), picture = new RectF();
    private LinearGradient gradient;
    private float gradientWidth, gradientHeight;

    void draw(Canvas canvas, RectF pane, Catalog.Title channel, Runnable ready) {
        if (gradient == null || gradientWidth != pane.width() || gradientHeight != pane.height()) {
            gradientWidth = pane.width();
            gradientHeight = pane.height();
            gradient = new LinearGradient(0,0,gradientWidth,gradientHeight,
                    0xff283c55,0xff101019,Shader.TileMode.CLAMP);
        }
        canvas.save();
        canvas.translate(pane.left,pane.top);
        canvas.clipRect(0,0,gradientWidth,gradientHeight);
        Bitmap still = channel == null ? null : ImageCache.get(Artwork.sharpen(channel.backdropLarge(), Math.round(gradientWidth)),ready,null,Math.round(gradientWidth));   // #116: at the pane's own size, never a stretched thumbnail
        if (still != null && PauseSaver.lowRes(still.getWidth(), still.getHeight(),
                Math.max(1, (int) gradientWidth), Math.max(1, (int) gradientHeight))) {
            // #110: a programme still too small for this pane (the maximised preview) is never
            // stretched to fill it: whole and smaller over the pane's gradient ground.
            paint.setColor(0xffffffff);
            paint.setShader(gradient);
            canvas.drawRect(0, 0, gradientWidth, gradientHeight, paint);
            paint.setShader(null);
            float[] r = PauseSaver.containedRect((int) gradientWidth, (int) gradientHeight,
                    still.getWidth(), still.getHeight(), PauseSaver.SHARP_UPSCALE);
            canvas.drawBitmap(still, null, new RectF(r[0], r[1], r[2], r[3]), paint);
        } else if (still != null) {
            float scale = Math.max(gradientWidth/still.getWidth(),gradientHeight/still.getHeight());
            centered(still,scale);
            paint.setColor(0xffffffff);
            canvas.drawBitmap(still,null,picture,paint);
        } else {
            paint.setColor(0xffffffff);
            paint.setShader(gradient);
            canvas.drawRect(0,0,gradientWidth,gradientHeight,paint);
            paint.setShader(null);
            Bitmap logo = channel == null ? null : ImageCache.get(Artwork.sharpen(channel.poster(), Math.round(gradientWidth/2)),ready,null,Math.round(gradientWidth/2));   // #116: at the card's own width
            if (logo != null) {
                card.set(gradientWidth*.25f,gradientHeight*.2f,gradientWidth*.75f,gradientHeight*.8f);
                paint.setColor(0xff233044);
                canvas.drawRoundRect(card,gradientWidth/54f,gradientWidth/54f,paint);   // #116: the corner scales with the pane (was a literal 12px at every size)
                centered(logo,.84f*Math.min(card.width()/logo.getWidth(),card.height()/logo.getHeight()));
                paint.setColor(0xffffffff);
                canvas.drawBitmap(logo,null,picture,paint);
            }
        }
        canvas.restore();
    }
    private void centered(Bitmap b,float scale) {
        float w = b.getWidth()*scale/2, h = b.getHeight()*scale/2;
        picture.set(gradientWidth/2-w,gradientHeight/2-h,gradientWidth/2+w,gradientHeight/2+h);
    }
}
