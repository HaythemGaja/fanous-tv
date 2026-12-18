package com.nareshjagriya.tvtown;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;

/**
 * The search dialogs' input row (.24, #35): the text field and, beside it, a round voice pill
 * carrying a microphone icon — one row, instead of the field with a wide "🎤 Voice search" button
 * under it. The pill is the player's own: the same vod_action background, the gold focus frame and
 * the ivory-to-gold ink, so it looks like every other pill in the app. Its job is unchanged — it
 * runs the voice search the caller hands in.
 */
final class SearchRow {
    private SearchRow() { }

    /** The pill's side, in dp: the same height as the player's pills. */
    static final int PILL_DP = 48;

    /**
     * One horizontal row: {@code input} stretching, then the voice pill. {@code voice} is what the pill
     * does when pressed. Returns the row; the pill is its second child.
     */
    static LinearLayout build(Activity a, EditText input, Runnable voice) {
        int pill = VodPanel.dp(a, PILL_DP);
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(input, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams side = new LinearLayout.LayoutParams(pill, pill);
        side.setMarginStart(VodPanel.dp(a, 10));
        row.addView(pill(a, voice), side);
        return row;
    }

    static Button pill(Activity a, Runnable voice) {
        Button b = new Button(a);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setStateListAnimator(null);
        b.setBackgroundResource(R.drawable.vod_action);
        ColorStateList ink = a.getColorStateList(R.color.vod_action_ink);
        Drawable mic = a.getDrawable(R.drawable.ic_mic);
        mic.setBounds(0, 0, VodPanel.dp(a, 24), VodPanel.dp(a, 24));
        mic.setTintList(ink);
        int side = VodPanel.dp(a, 12);
        b.setPadding(side, 0, side, 0);
        b.setCompoundDrawablesRelative(mic, null, null, null);
        b.setCompoundDrawableTintList(ink);
        b.setContentDescription(a.getString(R.string.voice_search));
        b.setFocusable(true);
        b.setOnClickListener(v -> voice.run());
        return b;
    }
}
