package com.nareshjagriya.tvtown;

import android.content.Context;
import android.content.SharedPreferences;


final class Features {

    /** Parts of TV Town you can hide: their dock button, search results and remote buttons go. */
    static final String SURPRISE = "surprise", MOVIES = "mymovies", SERIES = "mymusic";

    private Features() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("features", Context.MODE_PRIVATE);
    }

    static boolean on(Context c, String what) {
        return prefs(c).getBoolean(what, true);
    }

    static void set(Context c, String what, boolean on) {
        prefs(c).edit().putBoolean(what, on).apply();
    }
}
