package com.nareshjagriya.tvtown;

import android.app.Activity;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The player's title card (.24, #32): a brief text block at the top of the picture saying what is
 * playing — when playback starts and on every channel change or next episode — so the name does not
 * only exist while the transport is up. It carries the transport's own type over the picture with
 * no fill (#63): the gold caption, the Fraunces title and Outfit detail, kept readable by shadow.
 * It never takes focus, fades in and out
 * (no animation in Lite mode), and rests after a few seconds. The transport keeps the title too.
 */
final class TitleCard extends LinearLayout {
    static final long REST_MS = 4500;

    private final Activity activity;
    private final TextView caption, title, detail;
    private TitleCardText.Card shown = new TitleCardText.Card("", "", "");
    private final Runnable rest = this::fadeOut;

    TitleCard(Activity context) {
        super(context);
        activity = context;
        setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        setOrientation(VERTICAL);
        setFocusable(false);
        setClickable(false);
        setPadding(dp(20), dp(12), dp(24), dp(14));
        // No card fill (#63): the words float on the picture, shadowed by VodPanel.label.
        caption = VodPanel.label(context, 13, NoirKit.GOLD_LIGHT, false);
        title = VodPanel.label(context, 28, Color.WHITE, true);
        detail = VodPanel.label(context, 16, NoirKit.IVORY_SOFT, false);
        addView(caption);
        addView(title);
        addView(detail);
        setVisibility(GONE);
        setAlpha(0f);
    }

    private int dp(int value) { return VodPanel.dp(activity, value); }

    /** Where the card sits in a FrameLayout: top, start side, clear of the transport at the bottom. */
    static android.widget.FrameLayout.LayoutParams params(Activity a) {
        int w = a.getResources().getDisplayMetrics().widthPixels;
        android.widget.FrameLayout.LayoutParams lp =
                new android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        lp.setMarginStart(VodPanel.dp(a, 32));
        lp.topMargin = VodPanel.dp(a, 28);
        lp.width = Math.min(Math.round(w * 0.6f), VodPanel.dp(a, 760));
        return lp;
    }

    /** Show the card, or refresh the one already up (the guide answering after a zap) and restart its rest. */
    void show(TitleCardText.Card card) {
        if (card == null || card.title.isEmpty()) return;
        boolean visible = getVisibility() == VISIBLE && getAlpha() > 0f;
        shown = card;
        caption.setText(card.caption);
        caption.setVisibility(card.caption.isEmpty() ? GONE : VISIBLE);
        title.setText(card.title);
        detail.setText(card.detail);
        detail.setVisibility(card.detail.isEmpty() ? GONE : VISIBLE);
        setContentDescription(card.title + (card.detail.isEmpty() ? "" : ", " + card.detail));
        removeCallbacks(rest);
        animate().cancel();
        setVisibility(VISIBLE);
        if (Lite.on || visible) setAlpha(1f);
        else animate().alpha(1f).setDuration(220).start();
        postDelayed(rest, REST_MS);
    }

    TitleCardText.Card current() { return shown; }

    private void fadeOut() {
        animate().cancel();
        if (Lite.on) { setAlpha(0f); setVisibility(GONE); return; }
        animate().alpha(0f).setDuration(320).withEndAction(() -> { if (getAlpha() <= 0f) setVisibility(GONE); }).start();
    }

    /** Gone at once: a new loading scene, the screen stopping. */
    void hideNow() {
        removeCallbacks(rest);
        animate().cancel();
        setAlpha(0f);
        setVisibility(GONE);
    }

    @Override protected void onDetachedFromWindow() { hideNow(); super.onDetachedFromWindow(); }
}
