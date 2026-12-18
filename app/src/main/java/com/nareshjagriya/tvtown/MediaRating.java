package com.nareshjagriya.tvtown;

import org.json.JSONObject;

/** Public audience scores share a ten-point scale across IPTV, TMDB and JustWatch. */
final class MediaRating {
    private static final String[] labels = new String[101];
    static {
        for (int i = 0; i <= 100; i++) labels[i] = "★ " + (i / 10) + "." + (i % 10);
    }

    static double valid(double value) { return value > 0 && value <= 10 ? value : 0; }

    static double provider(JSONObject data) {
        if (data == null) return 0;
        double score = valid(data.optDouble("rating",0));
        return score > 0 ? score : valid(2 * data.optDouble("rating_5based",0));
    }

    static String label(double score) {
        int tenth = (int) Math.round(valid(score) * 10);
        return tenth <= 0 ? null : labels[tenth];   // #112: a sub-0.05 score rounds to "★ 0.0" otherwise; no score, no label
    }

    private MediaRating() {}
}
