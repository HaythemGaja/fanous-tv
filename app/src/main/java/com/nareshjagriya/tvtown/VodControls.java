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
import androidx.media3.common.Player;
import java.util.Locale;

/** Movie and episode transport, independent of the dimensions of the video surface. */
final class VodControls extends LinearLayout {
    interface Actions {
        void settings();
        void aspect();
        void speed();
        void episodes();
        void next();
        void skipIntro();
        void skipOutro();
        void visibility(boolean shown);
        /** Any transport interaction (focus, click, seek): the host restarts its pause clock (#105). */
        void interacted();
    }
    private final Activity activity;
    private final Actions actions;
    private String toggleLabel = "";
    private final TextView title, detail, episodeLine, elapsed, total, sleepLine, hints;
    private final ImageView poster;
    private final SeekBar track;
    private final Button toggle, rewind, forward, episodes, next, skipIntro, skipOutro;
    private final Typeface heading;
    private Player player;
    private String artwork;
    private boolean dragging;
    private boolean episodeArtwork;
    private final Runnable pictureReady = this::loadPoster;
    private final Runnable update = new Runnable() {
        @Override public void run() {
            if (getVisibility() != VISIBLE || player == null) return;
            sync();
            postDelayed(this,500);
        }
    };
    private final Runnable idle = this::hideWhenPlaying;

    VodControls(Activity context, Actions actions) {
        super(context);
        activity=context;
        this.actions=actions;
        heading = NoirKit.tvTypeface(context, true);
        setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        setOrientation(VERTICAL);
        setPadding(dp(32), dp(30), dp(32), dp(22));
        // No gray band (#63): a scrim transparent at the top, deepening toward the bottom edge.
        setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, VodPanel.transportScrim()));
        LinearLayout header=new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        poster=new ImageView(context);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.setVisibility(GONE);
        GradientDrawable tile=new GradientDrawable();
        tile.setColor(NoirKit.PANEL); tile.setCornerRadius(dp(7));
        poster.setBackground(tile); poster.setClipToOutline(true);
        header.addView(poster,dp(46),dp(66));
        LinearLayout labels=new LinearLayout(context);
        labels.setOrientation(VERTICAL);
        labels.setPaddingRelative(dp(12),0,0,0);
        detail=text(13,NoirKit.GOLD_LIGHT);
        title=text(28,Color.WHITE); title.setTypeface(heading);
        // The episode's own title under the series name (#104); gone for movies and when it merely repeats the headline.
        episodeLine=text(16,NoirKit.IVORY_SOFT);
        episodeLine.setVisibility(GONE);
        labels.addView(detail);labels.addView(title);labels.addView(episodeLine);
        header.addView(labels,new LayoutParams(0,-2,1));
        // The sleep countdown (#37): shown only while a timer is armed — the one Control Center sets too.
        sleepLine=text(14,NoirKit.GOLD_LIGHT);
        sleepLine.setVisibility(GONE);
        header.addView(sleepLine,new LayoutParams(-2,-2));
        addView(header);
        LinearLayout timeline=new LinearLayout(context);
        timeline.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        timeline.setGravity(Gravity.CENTER_VERTICAL);
        elapsed=text(13,Color.WHITE);total=text(13,0xffc3ceda);
        timeline.addView(elapsed);
        track=new SeekBar(context);
        track.setMax(10000);
        track.setContentDescription("Playback position");
        track.setProgressTintList(ColorStateList.valueOf(NoirKit.GOLD));
        track.setSecondaryProgressTintList(ColorStateList.valueOf(NoirKit.CAPTION));
        track.setProgressBackgroundTintList(ColorStateList.valueOf(0xff4d4753));
        track.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        track.setThumbTintList(new ColorStateList(new int[][]{new int[]{android.R.attr.state_focused},new int[0]},
                new int[]{Color.WHITE,NoirKit.GOLD}));
        track.setOnKeyListener((v,key,e) -> {
            if (key!=KeyEvent.KEYCODE_DPAD_LEFT && key!=KeyEvent.KEYCODE_DPAD_RIGHT) return false;
            if (e.getAction()==KeyEvent.ACTION_DOWN) seekBy((key==KeyEvent.KEYCODE_DPAD_LEFT?-1:1)
                    * VodRemote.step(e.getRepeatCount()));
            return true;
        });
        track.setOnClickListener(v -> toggle());   // OK on the focused seek bar still plays or pauses (#36)
        track.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar bar){dragging=true; removeCallbacks(idle);}
            public void onProgressChanged(SeekBar bar,int value,boolean user){
                if (user && player!=null && player.getDuration()>0) {
                    long pos=(long)(player.getDuration()*(value/10000.0));
                    elapsed.setText(clock(pos));
                    if (!dragging && player.isCurrentMediaItemSeekable()) player.seekTo(pos);
                }
            }
            public void onStopTrackingTouch(SeekBar bar){
                if (player!=null && player.isCurrentMediaItemSeekable() && player.getDuration()>0)
                    player.seekTo((long)(player.getDuration()*(bar.getProgress()/10000.0)));
                dragging=false; interact();
            }
        });
        timeline.addView(track,new LayoutParams(0,dp(40),1));
        timeline.addView(total);addView(timeline);
        LinearLayout buttons=new LinearLayout(context);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        rewind = button(buttons, "10s", "Rewind 10 seconds", R.drawable.vod_rewind, () -> seekBy(-10_000));
        toggle = button(buttons, "Play", "Play", R.drawable.vod_play, this::toggle);
        forward = button(buttons, "10s", "Forward 10 seconds", R.drawable.vod_forward, () -> seekBy(10_000));
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        boolean stacked = metrics.widthPixels / metrics.density <
                830 * Math.max(1f, getResources().getConfiguration().fontScale);
        LinearLayout secondary = stacked ? new LinearLayout(context) : buttons;
        if (!stacked) buttons.addView(new View(context), new LayoutParams(0, 1, 1));
        LinearLayout episodeRow = stacked ? buttons : secondary;
        episodes = button(episodeRow, "Episodes", "Choose an episode", 0, actions::episodes);
        next = button(episodeRow, "Next", "Next episode", 0, actions::next);
        // #196: Skip intro/outro ride the same pill row, D-pad reachable like Next.
        skipIntro = button(secondary, L10n.t("Skip intro"), L10n.t("Skip intro"), 0, actions::skipIntro);
        skipOutro = button(secondary, L10n.t("Skip outro"), L10n.t("Skip outro"), 0, actions::skipOutro);
        button(secondary, "Aspect Ratio", "Aspect Ratio", 0, actions::aspect);
        button(secondary, "Speed", "Playback speed", 0, actions::speed);
        button(secondary, "Options", "Playback options", 0, actions::settings);
        track.setId(View.generateViewId());
        toggle.setId(View.generateViewId());
        track.setNextFocusDownId(toggle.getId());
        for (int i = 0; i < buttons.getChildCount(); i++) {
            buttons.getChildAt(i).setNextFocusUpId(track.getId());
        }
        addView(buttons);
        if (stacked) {
            LayoutParams params = new LayoutParams(-1, -2);
            params.topMargin = dp(4);
            addView(secondary, params);
        }
        // #199: shortcut hints ride the controls — shown and hidden with them,
        // under the pills so they never cover the seek bar or title.
        hints = text(14, NoirKit.IVORY_SOFT);
        LayoutParams hintLp = new LayoutParams(-1, -2);
        hintLp.topMargin = dp(8);
        addView(hints, hintLp);
        setVisibility(GONE);
    }

    /** The picture stays visible alongside a remote-navigable list of options or episodes. */
    void choose(String name,String[] entries,int selected,java.util.function.IntConsumer pick) {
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
        b.setText(label);
        b.setContentDescription(description);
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

    void bind(Player p){player=p;if(p==null)hide();}
    void item(IptvProgress item,boolean hasNext){
        // #104: an episode's headline is its series name, with the episode title under it; a movie's is its title.
        String headline=VodPanel.headline(item);
        title.setText(headline);
        String episodeTitle=VodPanel.title(item);
        boolean showEpisode=item.seriesId>0 && !episodeTitle.equals(headline);
        episodeLine.setText(episodeTitle);
        episodeLine.setVisibility(showEpisode?VISIBLE:GONE);
        boolean episode=item.seriesId>0;
        boolean changedType = episodeArtwork != episode;
        episodeArtwork = episode;
        detail.setText(VodPanel.metadata(item));
        episodes.setVisibility(episode?VISIBLE:GONE);next.setVisibility(episode && hasNext?VISIBLE:GONE);
        int skip = SkipSegments.shown(activity) ? VISIBLE : GONE;
        skipIntro.setVisibility(skip); skipOutro.setVisibility(skip);
        refreshHints(episode);
        if (changedType || !java.util.Objects.equals(artwork,item.art)) {
            artwork=item.art;poster.setImageDrawable(null);loadPoster();
        }
    }
    private void loadPoster(){
        Bitmap b=ImageCache.get(artwork,pictureReady,null,180);
        poster.setVisibility(b==null?GONE:VISIBLE);
        if (b != null) {
            boolean wide = episodeArtwork && b.getWidth() > b.getHeight();
            poster.setLayoutParams(new LayoutParams(dp(wide ? 100 : 46), dp(wide ? 56 : 66)));
            poster.setImageBitmap(b);
        }
    }
    /** #199: contextual shortcut hints; gone entirely when shortcuts are off. */
    private void refreshHints(boolean episode) {
        if (!RemoteShortcuts.enabled(activity)) { hints.setVisibility(GONE); return; }
        hints.setVisibility(VISIBLE);
        hints.setText(episode
                ? L10n.t("OK Play/Pause · Down Controls · Hold Down Next episode · Hold Up Previous episode · Left/Right Seek 10s, hold 30s")
                : L10n.t("OK Play/Pause · Down Controls · Hold OK Controls · Left/Right Seek 10s, hold 30s"));
    }
    void show(){
        if (player==null) return;
        boolean first=getVisibility()!=VISIBLE;
        refreshHints(episodeArtwork);
        setVisibility(VISIBLE);
        sync();
        if (first) {
            // OK raises the overlay with focus on the seek bar, so Left / Right still seek and Down reaches the pills (#36).
            if (!track.isEnabled() || !track.requestFocus()) toggle.requestFocus();
            actions.visibility(true);
        }
        removeCallbacks(update);post(update);interact();
    }
    void hide() {
        boolean visible = getVisibility() == VISIBLE;
        setVisibility(GONE);
        removeCallbacks(update);
        removeCallbacks(idle);
        if (visible) actions.visibility(false);
    }
    void interact(){rearm();actions.interacted();}
    /** The idle timer alone (#105): re-arming it while paused is not an interaction and must not restart the pause clock. */
    private void rearm(){removeCallbacks(idle);postDelayed(idle,5000);}
    private void hideWhenPlaying(){
        if (!dragging && player!=null && player.isPlaying() && activity.hasWindowFocus()) hide();
        else if(getVisibility()==VISIBLE) rearm();
    }
    void toggle(){
        if (player==null)return;
        if (player.getPlaybackState()==Player.STATE_ENDED){player.seekTo(0);player.play();}
        else if (player.getPlayWhenReady()) player.pause(); else player.play();
        show();
    }
    void seekBy(long delta){
        if (player!=null && player.isCurrentMediaItemSeekable()) {
            player.seekTo(VodRemote.position(player.getCurrentPosition(), player.getDuration(), delta));
        }
        // Arrows never summon the overlay (#36): a seek from the bare picture shows only the title card.
        if (getVisibility() == VISIBLE) interact();
    }
    static String clock(long millis){
        long n=Math.max(0,millis)/1000;
        // #151: Locale.ROOT, as LiveScrub and SleepTimer already read — the default locale
        // localizes %d digits (Arabic-Indic on an Arabic TV), mixing scripts on one screen.
        return n>=3600 ? String.format(Locale.ROOT,"%d:%02d:%02d",n/3600,n/60%60,n%60)
                : String.format(Locale.ROOT,"%d:%02d",n/60,n%60);
    }
    private void sync(){
        if (player==null) return;
        String countdown=SleepTimer.get().countdown();
        if (countdown==null) { if (sleepLine.getVisibility()!=GONE) sleepLine.setVisibility(GONE); }
        else { sleepLine.setText(L10n.sleepCountdown(countdown)); if (sleepLine.getVisibility()!=VISIBLE) sleepLine.setVisibility(VISIBLE); }
        boolean ended=player.getPlaybackState()==Player.STATE_ENDED;
        String label = ended ? "Replay" : player.getPlayWhenReady() ? "Pause" : "Play";
        if (!label.equals(toggleLabel)) {
            toggleLabel = label;
            toggle.setText(label);
            toggle.setContentDescription(label);
            icon(toggle, ended ? R.drawable.vod_replay :
                    player.getPlayWhenReady() ? R.drawable.vod_pause : R.drawable.vod_play);
        }
        long end=player.getDuration(),pos=player.getCurrentPosition();
        boolean seek=player.isCurrentMediaItemSeekable() && end>0;
        track.setEnabled(seek);
        rewind.setEnabled(seek); forward.setEnabled(seek);
        rewind.setAlpha(seek?1f:.45f);forward.setAlpha(seek?1f:.45f);
        total.setText(end>0?clock(end):"—");
        if (!dragging){
            elapsed.setText(clock(pos));
            track.setProgress(end>0?(int)Math.min(10000,pos*10000.0/end):0);
            track.setSecondaryProgress(end>0?(int)Math.min(10000,player.getBufferedPosition()*10000.0/end):0);
        }
    }
    @Override protected void onDetachedFromWindow(){hide();super.onDetachedFromWindow();}
}
