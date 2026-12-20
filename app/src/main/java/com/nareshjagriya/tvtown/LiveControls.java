package com.nareshjagriya.tvtown;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.*;

/**
 * Full-screen live TV transport (#29): the same design as the movie and episode player
 * (VodControls) — a scrim that deepens toward the bottom edge (#63), a large title with a
 * gold caption line, rounded pill buttons with the gold double-frame focus — for a channel.
 * Live-appropriate content: the channel's logo, name and group, Now / Next lines, and since
 * #89 a playing line (seek bar) spanning the buffered window the relay holds — gold progress
 * on the scrim, the playhead at his position, the right end the live edge. When this stream
 * has no window to scrub (direct play, #61) the line is absent and the honest status line
 * below Now / Next says why; a bar that does nothing never shows. The pill row keeps
 * Prev / Pause / Next channel, Channels List, Audio (only when the stream carries more than
 * one track) and Aspect Ratio; Back 1 min retired with the line's arrival (#89) — the line
 * does its job — and the Jump to live button retired with it (#91): scrubbing forward to
 * the line's right end returns to live, where the line reads LIVE. Engine-independent:
 * the same view serves VLC and ExoPlayer, and the enlarged preview's overlay too (#54).
 */
final class LiveControls extends LinearLayout {
    interface Actions {
        void previous();
        void next();
        void toggle();
        void channels();
        void audio();
        void aspect();
        /** Playback options: the sleep timer for now, and anything else the player adds (#37). */
        void options();
        /** The channel before this one; a second press returns (#38). */
        void last();
        /** Whether there is a last channel to go back to (the pill dims until there is). */
        boolean hasLast();
        /** The viewer has paused the stream; the idle timer then leaves the controls up. */
        boolean paused();
        /** Live-buffer status line, or the honest unavailable text for this stream. */
        String timeshiftStatus();
        /** The buffered window to scrub (#89), or null when there is none (direct play): no bar then. */
        LiveScrub.Snapshot scrub();
        /** Scrub {@code deltaMs} inside the window, clamped at both edges; seeks stay in this channel. */
        void scrubBy(long deltaMs);
        /** Scrub to a fraction across the window (0 oldest edge, 1 live edge), clamped. */
        void scrubToFraction(float fraction);
    }

    private final Activity activity;
    private final Actions actions;
    private final TextView title, detail, nowLabel, nowText, nextLabel, nextText, sleepLine, hints;
    private final ImageView logo;
    private final Button toggle, audio, last;
    private final LinearLayout nowNextPanel, nowRow, nextRow;
    private final TextView timeshiftLine;
    private final LinearLayout timeline;
    private final TextView behindView, spanView;
    private final SeekBar track;
    private boolean dragging;
    private final Typeface heading;
    private String toggleLabel = "";
    private String artwork = "";
    private final Runnable logoReady = this::loadLogo;
    private final Runnable update = new Runnable() {
        @Override public void run() {
            if (getVisibility() != VISIBLE) return;
            sync();
            postDelayed(this, 500);
        }
    };
    private final Runnable idle = this::hideWhenPlaying;

    LiveControls(Activity context, Actions actions) {
        super(context);
        activity = context;
        this.actions = actions;
        heading = NoirKit.tvTypeface(context, true);
        setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        setOrientation(VERTICAL);
        setPadding(dp(32), dp(30), dp(32), dp(22));
        // No gray band (#63): a scrim transparent at the top, deepening toward the bottom edge.
        setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, VodPanel.transportScrim()));

        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        logo = new ImageView(context);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logo.setPadding(dp(6), dp(6), dp(6), dp(6));
        logo.setVisibility(GONE);
        GradientDrawable tile = new GradientDrawable();
        tile.setColor(NoirKit.PANEL);
        tile.setCornerRadius(dp(7));
        logo.setBackground(tile);
        logo.setClipToOutline(true);
        header.addView(logo, dp(78), dp(52));
        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(VERTICAL);
        labels.setPaddingRelative(dp(12), 0, 0, 0);
        detail = text(13, NoirKit.GOLD_LIGHT);
        title = text(28, Color.WHITE);
        title.setTypeface(heading);
        labels.addView(detail);
        labels.addView(title);
        header.addView(labels, new LayoutParams(0, -2, 1));
        // The sleep countdown (#37): a gold line at the header's end, shown only while a timer is armed.
        sleepLine = text(14, NoirKit.GOLD_LIGHT);
        sleepLine.setVisibility(GONE);
        header.addView(sleepLine, new LayoutParams(-2, -2));
        addView(header);

        // Now / Next: programme names from the local guide under the title, floating on the picture (#63, no panel fill).
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(VERTICAL);
        panel.setPadding(dp(16), dp(10), dp(18), dp(10));
        nowLabel = text(13, NoirKit.GOLD_LIGHT);
        nowLabel.setText(L10n.t("Now"));
        nowText = text(16, Color.WHITE);
        nextLabel = text(13, NoirKit.GOLD_LIGHT);
        nextLabel.setText(L10n.t("Next"));
        nextText = text(16, NoirKit.IVORY_SOFT);
        nowRow = line(nowLabel, nowText);
        nextRow = line(nextLabel, nextText);
        panel.addView(nowRow);
        panel.addView(nextRow);
        nowNextPanel = panel;
        LayoutParams panelLp = new LayoutParams(-2, -2);
        panelLp.topMargin = dp(12);
        panelLp.bottomMargin = dp(12);
        addView(panel, panelLp);
        timeshiftLine = text(14, NoirKit.GOLD_LIGHT);
        timeshiftLine.setText("Pause live TV buffering is not available for this stream.");
        addView(timeshiftLine);
        nowNext(null, null);

        // The playing line (#89): the movie player's timeline row, floating on the scrim —
        // how far behind live, the gold bar across the buffered window, the span it offers.
        // Absent on direct play (no window): sync() shows it only with a snapshot to scrub.
        timeline = new LinearLayout(context);
        timeline.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        timeline.setGravity(Gravity.CENTER_VERTICAL);
        timeline.setVisibility(GONE);
        behindView = text(13, Color.WHITE);
        spanView = text(13, 0xffc3ceda);
        timeline.addView(behindView);
        track = new SeekBar(context);
        track.setMax(10000);
        track.setContentDescription("Playback position");
        track.setProgressTintList(ColorStateList.valueOf(NoirKit.GOLD));
        track.setSecondaryProgressTintList(ColorStateList.valueOf(NoirKit.CAPTION));
        track.setProgressBackgroundTintList(ColorStateList.valueOf(0xff4d4753));
        track.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        track.setThumbTintList(new ColorStateList(new int[][]{new int[]{android.R.attr.state_focused}, new int[0]},
                new int[]{Color.WHITE, NoirKit.GOLD}));
        track.setOnKeyListener((v, key, e) -> {
            if (key != KeyEvent.KEYCODE_DPAD_LEFT && key != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
            if (e.getAction() == KeyEvent.ACTION_DOWN)
                scrubBy((key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1) * VodRemote.step(e.getRepeatCount()));
            return true;
        });
        track.setOnClickListener(v -> { interact(); actions.toggle(); });   // OK on the line still pauses or resumes
        track.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar bar) { dragging = true; removeCallbacks(idle); }
            public void onProgressChanged(SeekBar bar, int value, boolean user) {
                if (!user) return;
                LiveScrub.Snapshot s = actions.scrub();
                if (s != null) behindView.setText(LiveScrub.behindLabel(
                        Math.round((1f - value / 10000f) * s.spanMs())));
                if (!dragging) scrubTo(value / 10000f);
            }
            public void onStopTrackingTouch(SeekBar bar) {
                scrubTo(bar.getProgress() / 10000f);
                dragging = false;
                interact();
            }
        });
        timeline.addView(track, new LayoutParams(0, dp(40), 1));
        timeline.addView(spanView);
        LayoutParams timelineLp = new LayoutParams(-1, -2);
        timelineLp.topMargin = dp(4);
        addView(timeline, timelineLp);

        LinearLayout buttons = new LinearLayout(context);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        button(buttons, "Prev", "Previous channel", R.drawable.vod_prev, actions::previous);
        toggle = button(buttons, "Pause", "Pause", R.drawable.vod_pause, actions::toggle);
        button(buttons, "Next", "Next channel", R.drawable.vod_next, actions::next);
        last = button(buttons, "Last", "Last channel", 0, actions::last);
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        boolean stacked = metrics.widthPixels / metrics.density <
                830 * Math.max(1f, getResources().getConfiguration().fontScale);
        LinearLayout secondary = stacked ? new LinearLayout(context) : buttons;
        if (!stacked) buttons.addView(new View(context), new LayoutParams(0, 1, 1));
        LinearLayout channelRow = stacked ? buttons : secondary;
        button(channelRow, "Channels List", "Channels List", 0, actions::channels);
        // No Jump to live button (#91): scrubbing the playing line forward to its right
        // end reaches the live edge, where the line reads LIVE.
        audio = button(secondary, "Audio", "Audio track", 0, actions::audio);
        audio.setVisibility(GONE);
        button(secondary, "Aspect Ratio", "Aspect Ratio", 0, actions::aspect);
        button(secondary, "Options", "Playback options", 0, actions::options);   // sleep timer (#37), as VOD's Options pill
        addView(buttons);
        if (stacked) {
            LayoutParams params = new LayoutParams(-1, -2);
            params.topMargin = dp(4);
            addView(secondary, params);
        }
        // #199: shortcut hints under the pills, shown/hidden with the transport.
        hints = text(14, NoirKit.IVORY_SOFT);
        LayoutParams hintLp = new LayoutParams(-1, -2);
        hintLp.topMargin = dp(8);
        addView(hints, hintLp);
        toggle.setId(View.generateViewId());
        track.setId(View.generateViewId());
        track.setNextFocusDownId(toggle.getId());
        for (int i = 0; i < buttons.getChildCount(); i++)
            buttons.getChildAt(i).setNextFocusUpId(track.getId());
        if (stacked) for (int i = 0; i < secondary.getChildCount(); i++)
            secondary.getChildAt(i).setNextFocusUpId(track.getId());
        setVisibility(GONE);
    }

    private LinearLayout line(TextView label, TextView value) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(label, dp(56), -2);
        row.addView(value, new LayoutParams(-2, -2));
        return row;
    }

    /** The side sheet for Channels List, Audio and Aspect Ratio: the picture stays visible beside it. */
    void choose(String name, String[] entries, int selected, java.util.function.IntConsumer pick) {
        VodPanel.choose(activity, title.getText().toString(), name, entries, selected, pick, null, null);
    }

    private int dp(int value) { return VodPanel.dp(activity, value); }

    private TextView text(int size, int color) { return VodPanel.label(activity, size, color, false); }

    private Button button(LinearLayout row, String label, String description, int icon, Runnable action) {
        Button b = new Button(activity);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(dp(48));
        b.setPadding(dp(10), 0, dp(10), 0);
        b.setTextSize(14);
        b.setSingleLine(true);
        b.setText(L10n.t(label));
        b.setContentDescription(L10n.t(description));
        b.setTypeface(NoirKit.tvTypeface(activity, false));
        b.setStateListAnimator(null);
        b.setBackgroundResource(R.drawable.vod_action);
        ColorStateList ink = activity.getColorStateList(R.color.vod_action_ink);
        b.setTextColor(ink);
        b.setCompoundDrawableTintList(ink);
        b.setCompoundDrawablePadding(dp(4));
        if (icon != 0) icon(b, icon);
        b.setOnClickListener(v -> { interact(); action.run(); });
        b.setOnFocusChangeListener((v, focused) -> { if (focused) interact(); });
        LayoutParams lp = new LayoutParams(-2, dp(48));
        lp.setMarginEnd(dp(4));
        row.addView(b, lp);
        return b;
    }

    private void icon(Button button, int resource) {
        android.graphics.drawable.Drawable drawable = activity.getDrawable(resource);
        drawable.setBounds(0, 0, dp(19), dp(19));
        button.setCompoundDrawablesRelative(drawable, null, null, null);
    }

    /** The channel on air: its logo, name and group. Now / Next are cleared until the guide answers. */
    void channel(IptvProgress item, String group) {
        title.setText(item.name);
        detail.setText(VodPanel.liveDetail(group));
        String art = item.art == null ? "" : item.art;
        if (!art.equals(artwork)) {
            artwork = art;
            logo.setImageDrawable(null);
        }
        loadLogo();
    }

    private void loadLogo() {
        int want = dp(78);   // #116: the logo box is 78dp wide; a fixed 160 decoded soft on denser sets
        Bitmap b = artwork.isEmpty() ? null : ImageCache.get(Artwork.sharpen(artwork, want), logoReady, null, want);
        logo.setVisibility(b == null ? GONE : VISIBLE);
        if (b != null) logo.setImageBitmap(b);
    }

    /**
     * The Now / Next lines (#93): a line with no listing is not drawn at all — no
     * placeholder text, and the panel itself goes away when neither line has a
     * programme, so the layout closes up. A real listing shows exactly as before.
     */
    void nowNext(String now, String next) {
        String n = VodPanel.programme(now);
        String x = VodPanel.programme(next);
        nowText.setText(n);
        nextText.setText(x);
        nowRow.setVisibility(n.isEmpty() ? GONE : VISIBLE);
        nextRow.setVisibility(x.isEmpty() ? GONE : VISIBLE);
        nowNextPanel.setVisibility(n.isEmpty() && x.isEmpty() ? GONE : VISIBLE);
    }

    /** The Audio pill appears only when there is a choice to make. */
    void audio(boolean available) {
        audio.setVisibility(available ? VISIBLE : GONE);
    }

    void show() {
        boolean first = getVisibility() != VISIBLE;
        setVisibility(VISIBLE);
        sync();
        // OK raises the overlay with focus on the playing line when there is one to scrub,
        // so Left / Right still scrub and Down reaches the pills (the movie player's rule, #36).
        if (first && (!track.isEnabled() || !track.requestFocus())) toggle.requestFocus();
        removeCallbacks(update);
        post(update);
        interact();
    }

    void hide() {
        setVisibility(GONE);
        removeCallbacks(update);
        removeCallbacks(idle);
    }

    void interact() {
        removeCallbacks(idle);
        postDelayed(idle, 5000);
    }

    private void hideWhenPlaying() {
        if (!dragging && !actions.paused() && activity.hasWindowFocus()) hide();
        else if (getVisibility() == VISIBLE) interact();
    }

    /** A scrub step from the line itself: the window clamps it, the idle timer restarts. */
    private void scrubBy(long deltaMs) {
        actions.scrubBy(deltaMs);
        interact();
        sync();
    }

    private void scrubTo(float fraction) {
        actions.scrubToFraction(fraction);
        interact();
        sync();
    }

    private void sync() {
        String countdown = SleepTimer.get().countdown();   // the one timer Control Center sets too (#37)
        if (countdown == null) {
            if (sleepLine.getVisibility() != GONE) sleepLine.setVisibility(GONE);
        } else {
            sleepLine.setText(L10n.sleepCountdown(countdown));
            if (sleepLine.getVisibility() != VISIBLE) sleepLine.setVisibility(VISIBLE);
        }
        boolean hasLast = actions.hasLast();
        if (last.isEnabled() != hasLast) {
            last.setEnabled(hasLast);
            last.setAlpha(hasLast ? 1f : .45f);
        }
        // The playing line (#89): shown only with a window to scrub — a snapshot with a
        // span. Direct play keeps the honest status line and no bar. There is no Jump
        // to live button (#91): scrubbing to the line's right end reaches the edge.
        LiveScrub.Snapshot s = actions.scrub();
        boolean showBar = s != null && s.spanMs() > 0;
        if (timeline.getVisibility() != (showBar ? VISIBLE : GONE))
            timeline.setVisibility(showBar ? VISIBLE : GONE);
        if (showBar) {
            track.setEnabled(true);
            if (!dragging) {
                behindView.setText(LiveScrub.behindLabel(s.behindMs()));
                track.setProgress((int) Math.min(10000, s.fraction() * 10000f));
            }
            spanView.setText(LiveScrub.spanLabel(s.spanMs()));
        } else {
            track.setEnabled(false);
        }
        // #199: contextual shortcut hints; scrub named only when a window exists.
        if (!RemoteShortcuts.enabled(activity)) hints.setVisibility(GONE);
        else {
            hints.setVisibility(VISIBLE);
            hints.setText(showBar
                    ? L10n.t("OK Pause/Play · Up/Down Channel · Hold Down Next channel · Hold Up Previous channel · Left/Right Scrub")
                    : L10n.t("OK Pause/Play · Up/Down Channel · Hold Down Next channel · Hold Up Previous channel"));
        }
        String shift = actions.timeshiftStatus();
        if (shift != null && !shift.equals(timeshiftLine.getText().toString())) timeshiftLine.setText(shift);
        String label = actions.paused() ? "Play" : "Pause";
        if (label.equals(toggleLabel)) return;
        toggleLabel = label;
        toggle.setText(L10n.t(label));
        toggle.setContentDescription(L10n.t(label));
        icon(toggle, actions.paused() ? R.drawable.vod_play : R.drawable.vod_pause);
    }

    @Override protected void onDetachedFromWindow() { hide(); super.onDetachedFromWindow(); }
}
