package com.nareshjagriya.tvtown;

import android.app.Application;
import android.content.Context;

/** Reads the content style and streaming country before any screen or service starts. */
public class TvTownApp extends Application {

    private static Context app;

    /** The app's context, for things that live outside any screen (Keys). */
    static Context context() {
        return app;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        app = this;
        Style.init(this);
        Lang.init(this);
        L10n.init(this);   // the chosen language's words (nothing to load for English)
        Frost.init(this);
        Lite.init(this);
        ServiceRepair.restoreSoon(this);   // the home helper, if a force stop switched it off (#119: off the cold-start path)
        // #128 (#119(a)): warm the two TV faces on the pool so the splash wordmark
        // usually finds them loaded. tvTypeface is synchronized, so the main
        // thread never waits longer than the load itself and the first paint
        // never swaps faces — it either finds the preload done or does the load.
        Work.pool(1).execute(() -> {
            try {
                NoirKit.tvTypeface(this, true);
                NoirKit.tvTypeface(this, false);
            } catch (Exception ignored) { }
        });
        freeOldLookups();
        dropPhonePairing();
    }

    /**
     * Phone sync is removed (.30, #60): the pairing key and file-transfer consent an earlier
     * build kept in the "save" prefs are deleted on first launch — no reader remains, and the
     * values are credentials, so they do not linger. Idempotent: later launches find nothing.
     */
    private void dropPhonePairing() {
        try {
            android.content.SharedPreferences p = getSharedPreferences("save", MODE_PRIVATE);
            // #119: nothing to drop (every launch after the first) must cost no
            // synchronous write on the cold-start path — commit() fsyncs.
            if (!p.contains("phone_key") && !p.contains("phone_files_until")) return;
            p.edit().remove("phone_key").remove("phone_files_until").commit();
        } catch (Exception ignored) { }
    }

    /**
     * Once: song details, lyrics and singers' lookups are kept on the drive now, so the answers an earlier version
     * kept in the TV's memory go (anything else there, like TMDB answers, simply loads again).
     */
    private void freeOldLookups() {
        android.content.SharedPreferences p = getSharedPreferences("home", MODE_PRIVATE);
        if (p.getBoolean("lookups_on_drive", false)) return;
        p.edit().putBoolean("lookups_on_drive", true).apply();
        new Thread(() -> {
            java.io.File[] old = new java.io.File(getCacheDir(), "http").listFiles();
            if (old != null) for (java.io.File f : old) //noinspection ResultOfMethodCallIgnored
                f.delete();
        }, "free").start();
    }
}
