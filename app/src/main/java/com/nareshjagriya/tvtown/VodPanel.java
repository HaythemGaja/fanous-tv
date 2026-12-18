package com.nareshjagriya.tvtown;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.function.IntConsumer;

/** TV typography and choice sheets shared by playback and the series entry screen. */
final class VodPanel {
    private VodPanel() {}

    static int dp(Context c, int value) {
        return Math.round(c.getResources().getDisplayMetrics().density * value);
    }

    static String title(IptvProgress item) {
        if (item.seriesId <= 0) return item.name;
        String clean = EpisodeCard.providerTitle(item.name);
        return clean.isEmpty() ? item.name : clean;
    }

    /** An episode's parent series name (#104), or "" when the record never carried one (older records resolve again at playback). */
    static String seriesName(IptvProgress item) {
        if (item == null || item.seriesId <= 0 || item.seriesName == null) return "";
        return item.seriesName.trim();
    }

    /**
     * The transport's headline (#104): the series name for an episode (the episode title sits
     * under it), the title itself for a movie. Falls back to the episode title when no series
     * name is known, exactly as before this field existed.
     */
    static String headline(IptvProgress item) {
        String series = seriesName(item);
        return series.isEmpty() ? title(item) : series;
    }

    static String metadata(IptvProgress item) {
        String text = item.seriesId > 0 || Iptv.SERIES.equals(item.kind) ? "TV series" : "Movie";
        // #113: the "S4 E9 ·" name prefix stands in when the fields were never set.
        int season = Failover.seasonOf(item), episode = Failover.episodeOf(item);
        if (item.seriesId > 0 && season > 0) text += "   ·   Season " + season;
        if (item.seriesId > 0 && episode > 0) text += "   ·   Episode " + episode;
        String rating = MediaRating.label(item.rating);
        return rating == null ? text : text + "   ·   " + rating;
    }

    /** The caption over a channel's name in the live player: "Live TV", then its group when known. */
    static String liveDetail(String group) {
        String name = group == null ? "" : group.trim();
        return name.isEmpty() ? "Live TV" : "Live TV   ·   " + name;
    }

    /**
     * A Now / Next line's programme name (#93): a missing listing is empty, and every
     * surface that draws Now / Next draws nothing for an empty name — no placeholder.
     */
    static String programme(String title) {
        return title == null ? "" : title.trim();
    }

    static TextView label(Context context, int size, int color, boolean heading) {
        TextView view = new TextView(context);
        view.setTypeface(NoirKit.tvTypeface(context, heading));
        view.setTextSize(size);
        view.setTextColor(color);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        // Player words float on the picture (#63): the shadow keeps them readable over bright frames.
        float density = context.getResources().getDisplayMetrics().density;
        view.setShadowLayer(5 * density, 0, 2 * density, 0xC8000000);
        return view;
    }

    /** Transport band scrim (#63): transparent at the top, deepening toward the bottom edge, never opaque — the video shows through. */
    static int[] transportScrim() {
        return new int[]{0x000A0910, 0x170A0910, 0x400A0910, 0x800A0910, 0xB80A0910};
    }

    /** Choice-sheet scrim (#63): transparent at the inner edge, dark toward the screen edge, never opaque. */
    static int[] sheetScrim() {
        return new int[]{0x000B0B0E, 0x2E0B0B0E, 0x730B0B0E, 0xA60B0B0E, 0xCC0B0B0E};
    }

    static void choose(Activity a, String context, String title, String[] entries, int selected,
                       IntConsumer pick, IntConsumer hold, Runnable back) {
        if (a.isFinishing() || a.isDestroyed() || entries.length == 0) return;
        LinearLayout panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        int inset = dp(a, 20);
        panel.setPadding(inset, inset, inset, inset);
        // No filled panel (#63): a scrim that is transparent at the inner edge and dark toward the screen edge.
        boolean rtl = a.getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        GradientDrawable sheet = new GradientDrawable(
                rtl ? GradientDrawable.Orientation.RIGHT_LEFT : GradientDrawable.Orientation.LEFT_RIGHT,
                sheetScrim());
        sheet.setCornerRadius(dp(a, 18));
        panel.setBackground(sheet);

        if (context != null && !context.isEmpty()) {
            TextView caption = label(a, 13, NoirKit.IVORY_SOFT, false);
            caption.setText(context);
            panel.addView(caption);
        }
        TextView heading = label(a, 24, Color.WHITE, true);
        heading.setText(title);
        panel.addView(heading);

        ListView list = new ListView(a);
        list.setDivider(null);
        list.setSelector(R.drawable.vod_focus);
        list.setAdapter(new BaseAdapter() {
            public int getCount() { return entries.length; }
            public String getItem(int i) { return entries[i]; }
            public long getItemId(int i) { return i; }

            public View getView(int i, View recycled, ViewGroup parent) {
                TextView row = (TextView) recycled;
                if (row == null) {
                    row = label(a, 16, Color.WHITE, false);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPaddingRelative(dp(a, 12), 0, dp(a, 12), 0);
                    row.setLayoutParams(new AbsListView.LayoutParams(-1, dp(a, 48)));
                }
                row.setText((i == selected ? "✓   " : "") + entries[i]);
                return row;
            }
        });
        int height = Math.min(dp(a, 48 * Math.min(entries.length, 8)),
                a.getResources().getDisplayMetrics().heightPixels * 3 / 5);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, height);
        lp.topMargin = dp(a, 12);
        panel.addView(list, lp);

        AlertDialog dialog = Access.dialog(a).setView(panel).create();
        if (back != null) dialog.setOnCancelListener(d -> back.run());
        list.setOnItemClickListener((parent, row, i, id) -> {
            dialog.dismiss();
            if (!a.isFinishing() && !a.isDestroyed()) pick.accept(i);
        });
        if (hold != null) list.setOnItemLongClickListener((parent, row, i, id) -> {
            hold.accept(i);
            return true;
        });
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            int width = a.getResources().getDisplayMetrics().widthPixels;
            window.setLayout(Math.min(width - dp(a, 24), Math.max(dp(a, 300), width * 2 / 5)), -2);
        }
        list.requestFocus();
        // A selected row the list does not carry (the sleep picker's end-of-episode row, armed
        // from VOD, read back on a live list that has no such row) ticks no row, as #111 left
        // it, and focus now lands on the first row with the other no-current-row calls (-1)
        // instead of highlighting the last row unticked (#112).
        list.setSelection(selected >= 0 && selected < entries.length ? selected : 0);
    }
}
