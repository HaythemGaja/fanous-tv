package com.nareshjagriya.tvtown;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/** Opening and retry states share the title's backdrop and keep navigation in the player. */
final class VodOpening extends LinearLayout {
    private final TextView metadata, title, status;
    private final Button retry, back;
    private final ProgressBar progress;
    private final LinearLayout actions;

    VodOpening(Context c) {
        super(c);
        setLayoutDirection(LAYOUT_DIRECTION_LOCALE);
        setOrientation(VERTICAL);
        int side = VodPanel.dp(c, 36);
        setPadding(side, 0, side, VodPanel.dp(c, 32));
        metadata = VodPanel.label(c, 14, NoirKit.GOLD_LIGHT, false);
        title = VodPanel.label(c, 34, Color.WHITE, true);
        title.setSingleLine(false);
        title.setMaxLines(2);
        addView(metadata);
        addView(title);
        LinearLayout line = new LinearLayout(c);
        line.setGravity(Gravity.CENTER_VERTICAL);
        progress = new ProgressBar(c);
        progress.setIndeterminateTintList(ColorStateList.valueOf(NoirKit.GOLD));   // #116: gold, as the player's bar; not lilac
        LinearLayout.LayoutParams spot = new LinearLayout.LayoutParams(VodPanel.dp(c, 22), VodPanel.dp(c, 22));
        spot.setMarginEnd(VodPanel.dp(c, 10));
        line.addView(progress, spot);
        status = VodPanel.label(c, 16, NoirKit.IVORY_SOFT, false);   // #116: ivory soft, not lavender-white
        status.setSingleLine(false);
        status.setMaxLines(3);
        line.addView(status);
        addView(line);
        actions = new LinearLayout(c);
        retry = action(c, "Retry");
        back = action(c, "Back");
        LinearLayout.LayoutParams buttons = new LinearLayout.LayoutParams(-2, -2);
        buttons.topMargin = VodPanel.dp(c, 12);
        addView(actions, buttons);
    }

    private Button action(Context c, String name) {
        Button view = new Button(c);
        view.setText(name);
        view.setAllCaps(false);
        view.setTextSize(16);
        view.setStateListAnimator(null);
        view.setTypeface(NoirKit.tvTypeface(c, false));
        view.setBackgroundResource(R.drawable.vod_action);
        view.setTextColor(c.getColorStateList(R.color.vod_action_ink));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(VodPanel.dp(c, 100), VodPanel.dp(c, 48));
        lp.setMarginEnd(VodPanel.dp(c, 8));
        actions.addView(view, lp);
        return view;
    }

    void prepare(IptvProgress item, String message) {
        title.setText(VodPanel.title(item));
        metadata.setText(VodPanel.metadata(item));
        status.setText(message);
        actions.setVisibility(GONE);
        progress.setVisibility(VISIBLE);
    }

    void readyToChoose() {
        progress.setVisibility(GONE);
        status.setText("");
    }

    void failure(String message, Runnable tryAgain, Runnable leave) {
        status.setText(message);
        progress.setVisibility(GONE);
        actions.setVisibility(VISIBLE);
        retry.setVisibility(tryAgain == null ? GONE : VISIBLE);
        retry.setOnClickListener(v -> { if (tryAgain != null) tryAgain.run(); });
        back.setOnClickListener(v -> leave.run());
        (tryAgain == null ? back : retry).requestFocus();
    }

}
