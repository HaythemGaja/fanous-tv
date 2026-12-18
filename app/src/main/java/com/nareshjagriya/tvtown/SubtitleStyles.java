package com.nareshjagriya.tvtown;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import androidx.media3.ui.CaptionStyleCompat;
import androidx.media3.ui.SubtitleView;

/** Persistence and Media3 adapter; episode overrides belong to their parent series. */
@androidx.media3.common.util.UnstableApi
final class SubtitleStyles {
    private SubtitleStyles() { }
    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("subtitle_style", 0); }
    private static String key(IptvProgress p) {
        return p == null ? null : SubtitleStyle.titleKey(p.scope, p.kind, p.id, p.seriesId);
    }
    private static String key(Catalog.Title t) {
        return t == null ? null : SubtitleStyle.titleKey(t.iptvScope, t.type, t.id, 0);
    }
    private static SubtitleStyle read(SharedPreferences p, String prefix) {
        try {
            return new SubtitleStyle(p.getInt(prefix + "size", SubtitleStyle.NORMAL),
                    p.getBoolean(prefix + "box", false));
        } catch (ClassCastException corrupt) { return new SubtitleStyle(SubtitleStyle.NORMAL, false); }
    }
    static SubtitleStyle global(Context c) { return read(prefs(c), "global/"); }
    private static SubtitleStyle effective(Context c, String k) {
        SharedPreferences p = prefs(c);
        String prefix = "title/" + k + "/";
        SubtitleStyle override = k != null && p.contains(prefix + "size") && p.contains(prefix + "box")
                ? read(p, prefix) : null;
        return SubtitleStyle.resolve(global(c), override);
    }
    static SubtitleStyle effective(Context c, IptvProgress p) { return effective(c, key(p)); }
    static SubtitleStyle effective(Context c, Catalog.Title t) { return effective(c, key(t)); }
    static void saveGlobal(Context c, SubtitleStyle style) { write(prefs(c), "global/", style); }
    static void saveTitle(Context c, IptvProgress p, SubtitleStyle style) {
        String k = key(p);
        if (k != null) write(prefs(c), "title/" + k + "/", style);
    }
    static void resetTitle(Context c, IptvProgress item) {
        String k = key(item);
        if (k != null) prefs(c).edit().remove("title/" + k + "/size").remove("title/" + k + "/box").apply();
    }
    private static void write(SharedPreferences p, String prefix, SubtitleStyle s) {
        p.edit().putInt(prefix + "size", s.size).putBoolean(prefix + "box", s.darkBox).apply();
    }
    static void apply(SubtitleView view, SubtitleStyle style) {
        if (view == null) return;
        // Embedded sizes/colors otherwise override the viewer's choice for styled text cues.
        // Bitmap subtitles cannot be restyled by SubtitleView.
        view.setApplyEmbeddedStyles(false);
        view.setApplyEmbeddedFontSizes(false);
        view.setStyle(new CaptionStyleCompat(Color.WHITE, style.darkBox ? 0xc0000000 : Color.TRANSPARENT,
                Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, Typeface.DEFAULT));
        view.setFractionalTextSize(style.textFraction());
    }
}
