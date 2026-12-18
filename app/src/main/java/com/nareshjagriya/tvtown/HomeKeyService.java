package com.nareshjagriya.tvtown;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ResolveInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

import java.util.HashSet;
import java.util.Set;

/**
 * The TV Town home helper: keeps TV Town the default home without turning anything off. While TV Town is the chosen
 * home, it opens TV Town whenever the TV's own home screen would appear: Home on the remote, backing out of an app,
 * and start-up. When Google TV (or the TV's own launcher) is chosen instead, it does nothing.
 *
 * It looks only at the Home key and at which app's window came to the front, never at what is on screen. The
 * choice is switched in TV Town's Settings, and switched back by opening TV Town from the TV's app list.
 */
@androidx.media3.common.util.UnstableApi
public class HomeKeyService extends AccessibilityService {

    private static final String PREF_MODE = "home_mode";
    static final String TV_TOWN = "tvtown", STOCK = "stock";

    /**
     * Red, green, yellow and blue open the Random pop-ups from any app (not live TV). Off unless switched on in
     * Settings: those buttons belong to the TV's own features (teletext, apps) on many TVs.
     */
    static boolean colourKeys(Context ctx) {
        return false;   // removed: watching the buttons for them stopped held volume repeating on this TV
    }

    static void setColourKeys(Context ctx, boolean on) {
        ctx.getSharedPreferences("home", Context.MODE_PRIVATE).edit().putBoolean("colour_keys", on).apply();
        if (instance != null) instance.filterKeys();
    }

    private static HomeKeyService instance;


    /**
     * Watching the remote's buttons makes this TV stop repeating a held one (holding volume changes it only once),
     * so the helper watches them only when the coloured buttons are switched on. Home doesn't need it: the TV's
     * own home coming to the front is noticed (onAccessibilityEvent) and replaced with TV Town.
     */
    private void filterKeys() {
        android.accessibilityservice.AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) return;
        int f = android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
        boolean on = colourKeys(this);
        if (on == filtering) return;
        filtering = on;
        info.flags = on ? info.flags | f : info.flags & ~f;
        setServiceInfo(info);
    }

    // ---- the red button: save what's playing -----------------------------------------------------------
    private boolean filtering;
    private boolean isScreen(String pkg, CharSequence name) {
        if (name == null) return false;
        try {
            return getPackageManager().getActivityInfo(new ComponentName(pkg, name.toString()), 0) != null;
        } catch (Exception e) {
            return false;
        }
    }

    /** Only here are the buttons watched, so held volume keeps working everywhere else (see filterKeys). */
    static void note(String text, long ms) {
        HomeKeyService s = instance;
        if (s != null) s.main.post(() -> android.widget.Toast.makeText(s, text, android.widget.Toast.LENGTH_LONG).show());
    }
    static boolean sleepNow() {
        HomeKeyService s = instance;
        return s != null && s.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
    }


    /** "Save what's playing"; false when nothing is. */
    /** ok, noaccess (TV Town can't see other apps' playback) or nothing. */

    /** Which home the viewer chose: TV Town (the default) or the TV's own. */
    static String mode(Context ctx) {
        return ctx.getSharedPreferences("home", Context.MODE_PRIVATE).getString(PREF_MODE, TV_TOWN);
    }

    static boolean tvTownIsHome(Context ctx) {
        return TV_TOWN.equals(mode(ctx));
    }

    static void setMode(Context ctx, String mode) {
        ctx.getSharedPreferences("home", Context.MODE_PRIVATE).edit().putString(PREF_MODE, mode).apply();
    }

    /** True when the helper is switched on in the TV's accessibility settings. */
    static boolean enabled(Context ctx) {
        String on = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (TextUtils.isEmpty(on)) return false;
        String me = new ComponentName(ctx, HomeKeyService.class).flattenToString();
        String shortName = ctx.getPackageName() + "/." + HomeKeyService.class.getSimpleName();
        for (String s : on.split(":")) if (me.equalsIgnoreCase(s) || shortName.equalsIgnoreCase(s)) return true;
        return false;
    }

    /**
     * The TV's own launchers: everything else that answers Home, except the system's safety nets (FallbackHome,
     * Settings, Google TV's setup/recovery screen).
     */
    static Set<String> stockLaunchers(Context ctx) {
        Set<String> out = new HashSet<>();
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (ResolveInfo ri : ctx.getPackageManager().queryIntentActivities(home, 0)) {
            if (ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName, name = ri.activityInfo.name;
            if (pkg.equals(ctx.getPackageName()) || isSafetyNet(pkg, name)) continue;
            if (pkg.startsWith("com.nareshjagriya.tvtown")) continue;   // the other TV Town edition: never pushed aside
            out.add(pkg);
        }
        return out;
    }

    static boolean isSafetyNet(String pkg, String activity) {
        return activity.endsWith("FallbackHome") || activity.endsWith("RecoveryActivity") || pkg.contains("setupwraith")
                || pkg.contains("setupwizard") || pkg.equals("com.android.settings") || pkg.equals("com.android.tv.settings");
    }

    private Set<String> launchers = new HashSet<>();
    private long lastOpen;
    private String front = "";   // the app in front, to leave the coloured buttons to live TV

    /** Live TV apps: their coloured buttons (teletext, guide) are left alone. */
    static boolean liveTv(String pkg) {
        return pkg.startsWith("org.droidtv") || pkg.equals("com.mediatek.wwtv.tvcenter") || pkg.equals("com.google.android.tv")
                || pkg.equals("com.sony.dtv.tvx") || pkg.equals("com.android.tv");
    }

    /**
     * At power-on: TV Town every time the TV wakes from standby (on by default), or only after a restart (the TV then
     * brings back the last HDMI input or app). Pressing a button as it wakes keeps what's on screen.
     */
    static boolean wakeHome(Context ctx) {
        return ctx.getSharedPreferences("home", Context.MODE_PRIVATE).getBoolean("wake_home", true);
    }

    static void setWakeHome(Context ctx, boolean on) {
        ctx.getSharedPreferences("home", Context.MODE_PRIVATE).edit().putBoolean("wake_home", on).apply();
    }

    private static final long WAKE_DELAY_MS = 800;   // after the TV has put its last input or app back
    private long keyAt;
    private BroadcastReceiver screenOn, homePress;
    /** When Android last said the Home button was pressed (it tells apps, with the reason "homekey"). */
    private long homePressedAt;
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override
    protected void onServiceConnected() {
        launchers = stockLaunchers(this);
        instance = this;
        filterKeys();

        ServiceRepair.connected(this);
        // Connected at start-up (or when switched on): show TV Town straight away if it is the chosen home.
        if (tvTownIsHome(this)) openTvTown();
        if (screenOn == null) {
            screenOn = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    if (!wakeHome(c) || !tvTownIsHome(c)) return;
                    long on = SystemClock.elapsedRealtime();
                    main.postDelayed(() -> {
                        if (keyAt < on) openTvTown();   // not if a button was pressed meanwhile
                    }, WAKE_DELAY_MS);
                }
            };
            Perms.listen(this, screenOn, new IntentFilter(Intent.ACTION_SCREEN_ON));
        }
        if (homePress == null) {
            // Home pressed anywhere (TV Town's own screens too): Android says so straight away, before its own home
            // shows. TV Town opens at once, as a real Home: pop-ups close and its other screens go. Without this, Home
            // was only noticed once the TV's own home appeared, and looked the same as backing out of an app.
            homePress = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    if (!"homekey".equals(i.getStringExtra("reason")) || !tvTownIsHome(c)) return;
                    homePressedAt = SystemClock.uptimeMillis();
                    lastOpen = 0;
                    open(true, -1);
                    guardTries = 0;
                    main.removeCallbacks(guard);
                    main.postDelayed(guard, GUARD_MS);
                }
            };
            Perms.listen(this, homePress, new IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS));
        }
    }

    @Override
    public boolean onUnbind(Intent intent) {
        instance = null;
        main.removeCallbacks(guard);
        ServiceRepair.disconnected(this);   // switched off on purpose: not put back
        if (homePress != null) {
            unregisterReceiver(homePress);
            homePress = null;
        }
        if (screenOn != null) {
            unregisterReceiver(screenOn);
            screenOn = null;
        }
        return super.onUnbind(intent);
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        keyAt = SystemClock.elapsedRealtime();
        int k = event.getKeyCode();
        boolean mic = k == KeyEvent.KEYCODE_SEARCH || k == KeyEvent.KEYCODE_VOICE_ASSIST || k == KeyEvent.KEYCODE_ASSIST;
        if (mic && getPackageName().equals(front) && tvTownIsHome(this)) {   // on TV Town the mic is TV Town's voice
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                startActivity(new Intent(this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                        .putExtra(MainActivity.EXTRA_FROM_HELPER, true).putExtra(MainActivity.EXTRA_VOICE, true));
            }
            return true;
        }
        int random = HomeView.colourKind(k);
        if (random >= 0 && colourKeys(this) && tvTownIsHome(this) && !liveTv(front)) {   // red, green, yellow, blue: a Random pop-up
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) open(true, random);
            return true;
        }
        if (event.getKeyCode() != KeyEvent.KEYCODE_HOME || !tvTownIsHome(this)) return false;
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) open(true, -1);
        return true;   // both press and release, so the TV's own home does not open as well
    }

    /** The TV's own home came to the front (backing out of an app, a Home press the key filter missed): replace it. */
    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || event.getPackageName() == null) return;
        String pkg = event.getPackageName().toString();

        if (!pkg.equals("com.android.systemui") && !pkg.equals(front) && isScreen(pkg, event.getClassName())) {
            front = pkg;
            filterKeys();
        }
        if (!launchers.contains(pkg) || !tvTownIsHome(this)) return;
        // The TV's own home: after a Home press (said just before), a real Home; else Back out of an app landed here
        open(SystemClock.uptimeMillis() - homePressedAt < 3000, -1);
        guardTries = 0;
        main.removeCallbacks(guard);
        main.postDelayed(guard, GUARD_MS);
    }

    // Two things can leave the TV's own launcher on screen after Home. It can open itself a second time, on top of
    // TV Town, inside open()'s 700 ms window. And Android holds back other apps for 5 seconds after Home, unless the
    // launcher lifts that by opening itself. So keep taking the screen back for longer than those 5 seconds.
    private static final long GUARD_MS = 700;
    private static final int GUARD_MAX = 12;
    private int guardTries;
    private final Runnable guard = new Runnable() {
        @Override
        public void run() {
            if (front == null || !launchers.contains(front) || !tvTownIsHome(HomeKeyService.this) || guardTries++ >= GUARD_MAX) return;
            lastOpen = 0;
            open(false, -1);
            main.postDelayed(this, GUARD_MS);
        }
    };

    private void openTvTown() {
        open(false, -1);
    }

    /** Opens TV Town: after Home (homeKey), after Back out of an app, or with a Random pop-up (random 0 to 3). */
    private void open(boolean homeKey, int random) {
        long now = SystemClock.uptimeMillis();
        if (random < 0 && now - lastOpen < 700) return;   // one Home press can produce several events
        lastOpen = now;
        Intent i = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                .putExtra(MainActivity.EXTRA_FROM_HELPER, true)
                .putExtra(MainActivity.EXTRA_HOME_KEY, homeKey)
                .putExtra(MainActivity.EXTRA_RANDOM, random);
        try {   // sent this way, it isn't held back for the 5 seconds after Home
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(this, 1, i, android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
            if (android.os.Build.VERSION.SDK_INT >= 34) {   // Android 14: the sender says it may start an activity from the background
                android.app.ActivityOptions o = android.app.ActivityOptions.makeBasic();
                o.setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                pi.send(this, 0, null, null, null, null, o.toBundle());
            } else pi.send();
        } catch (android.app.PendingIntent.CanceledException e) {
            startActivity(i);
        }
    }

    @Override
    public void onInterrupt() {
    }
}
