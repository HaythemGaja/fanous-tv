package com.nareshjagriya.tvtown;

import android.content.Context;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * The words TV Town draws itself, in the language chosen in Customize. English is written in the code and comes
 * back as it is (no lookup at all); another language is one file in assets (English → that
 * language), read once at start and only when that language is chosen. A text it doesn't have stays English.
 */
final class L10n {

    @Nullable
    private static Map<String, String> words;

    private L10n() {
    }

    static void init(Context c) {
        words = null;
        String code = Lang.code();
        if ("en".equals(code)) return;
        try (InputStream in = c.getAssets().open("lang/" + code + ".json")) {
            byte[] b = new byte[in.available()];
            int n = 0;
            while (n < b.length) {
                int r = in.read(b, n, b.length - n);
                if (r < 0) break;
                n += r;
            }
            JSONObject o = new JSONObject(new String(b, 0, n, java.nio.charset.StandardCharsets.UTF_8));
            Map<String, String> m = new HashMap<>(o.length() * 2);
            for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                m.put(k, o.optString(k, k));
            }
            words = m;
        } catch (Exception e) {
            android.util.Log.w("TVTown", "language " + code + ": " + Secrets.scrub(String.valueOf(e.getMessage())));
        }
    }

    /** The text in the language in use. */
    static String t(@Nullable String english) {
        Map<String, String> m = words;
        if (m == null || english == null) return english;
        String v = m.get(english);
        return v != null ? v : english;
    }

    /** Translate labels at presentation time without changing model constants or IDs. */
    static String[] labels(String[] keys) {
        String[] out = new String[keys.length];
        for (int i = 0; i < keys.length; i++) out[i] = t(keys[i]);
        return out;
    }

    static String sleepCountdown(String value) {
        if (value == null) return null;
        if (value.equals("Sleep at end of episode")) return t(value);
        String prefix = "Sleep in ";
        return value.startsWith(prefix) ? t(prefix) + value.substring(prefix.length()) : value;
    }

    /** Translate only app-authored title-card fragments, never provider titles or guide text. */
    static TitleCardText.Card titleCard(TitleCardText.Card card) {
        return titleCard(card, L10n::t);
    }

    /** The same, over a supplied translator (unit-testable off the TV). */
    static TitleCardText.Card titleCard(TitleCardText.Card card, java.util.function.Function<String, String> tr) {
        if (card == null) return null;
        String caption = card.caption;
        String dot = "   \u00b7   ";
        if (caption.equals("Live TV")) caption = tr.apply("Live TV");
        else if (caption.startsWith("Live TV" + dot)) caption = tr.apply("Live TV") + caption.substring("Live TV".length());
        else if (caption.equals("TV series") || caption.equals("Movie")) caption = tr.apply(caption);
        String detail = card.detail;
        if (detail.startsWith("Now" + dot)) detail = tr.apply("Now") + detail.substring(3);
        else if (card.caption.equals("TV series")) {
            if (detail.startsWith("Season ")) detail = tr.apply("Season ") + detail.substring("Season ".length());
            if (detail.startsWith("Episode ")) detail = tr.apply("Episode ") + detail.substring("Episode ".length());
            // #113: with an episode title leading ("<title> · Season 2 · Episode 4") both
            // fragments sit mid-string; the Season half was left in English.
            detail = detail.replace(dot + "Season ", dot + tr.apply("Season "));
            detail = detail.replace(dot + "Episode ", dot + tr.apply("Episode "));
        }
        return new TitleCardText.Card(caption, card.title, detail);
    }

    /** A switch's value: On (in English or the language in use). */
    static boolean isOn(@Nullable String v) {
        return "On".equals(v) || t("On").equals(v);
    }

    static boolean isOff(@Nullable String v) {
        return "Off".equals(v) || t("Off").equals(v);
    }

    /** True while TV Town speaks a language other than English. */
    static boolean translated() {
        return words != null;
    }
}
