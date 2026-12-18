package com.nareshjagriya.tvtown;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;

/** Non-focusable overlay. The TV remote stays with the channel list while a stream opens. */
final class ChannelLoading extends FrameLayout {
    private final ImageView logo;
    private String address;
    private final Runnable ready = this::showLogo;

    ChannelLoading(Context context,int width,int height) {
        super(context);
        setBackgroundColor(0xff172436);
        setFocusable(false);
        logo = new ImageView(context);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LayoutParams box = new LayoutParams(width/3,height/3,Gravity.CENTER);
        box.bottomMargin = height/6;
        addView(logo,box);
        LayoutParams spin = new LayoutParams(height/7,height/7,Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        spin.bottomMargin = height/7;
        addView(new ProgressBar(context),spin);
        setVisibility(GONE);
    }
    void start(Catalog.Title channel) {
        address = channel.poster();
        logo.setImageDrawable(null);
        setContentDescription("Loading " + channel.title);
        setVisibility(VISIBLE);
        showLogo();
    }
    private void showLogo() {
        if (address == null || getVisibility() != VISIBLE) return;
        int w = Math.max(300, getWidth() / 3);   // #116: the logo box is a third of the screen wide; a fixed 300 decoded soft
        Bitmap image = ImageCache.get(Artwork.sharpen(address, w),ready,null,w);
        if (image != null) logo.setImageBitmap(image);
    }
    void done() { address = null; setVisibility(GONE); }
}
