package com.nareshjagriya.tvtown;

import android.app.ActivityOptions;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;


@androidx.media3.common.util.UnstableApi
public class MainActivity extends GuardActivity implements HomeView.Listener {

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Lang.wrap(base));   // the language chosen in Customize
    }

    /** Set when the home helper opened TV Town (so it is not taken as the viewer choosing TV Town again). */
    static final String EXTRA_FROM_HELPER = "from_helper";
    /** From the helper: Home was pressed (rather than Back out of an app). */
    static final String EXTRA_HOME_KEY = "home_key";
    /** From the helper: the mic button was pressed on TV Town. */
    static final String EXTRA_VOICE = "voice";
    private static final int ASK_VOICE = 7;
    /** Voice started from the top-bar microphone (#50): failure lands in the search dialog. */
    private boolean voiceFromTopBar;
    /** From the helper: a coloured button, the Random pop-up to open (0 to 3). */
    static final String EXTRA_RANDOM = "random";
    /** Screenshots (scripts/screenshots.sh): the screen to open, e.g. "surprise-me". */
    private boolean newIntent;   // onNewIntent came just before this onResume
    private static final long MINUTE_MS = 60_000L;
    private static final int ICON_DP = 84;

    private final java.util.concurrent.ExecutorService appLoader = Work.pool(1);
    private int appsGeneration;
    private HomeView wheel;
    private float density;
    private final Random random = new Random();

    private final Handler handler = new Handler(Looper.getMainLooper());
    /** At boot Wi-Fi often connects after Home is shown: refresh the Wi-Fi symbol then. */
    private final ConnectivityManager.NetworkCallback networkCallback = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(@NonNull Network network) {
            handler.post(MainActivity.this::updateWifi);
        }

        @Override
        public void onLost(@NonNull Network network) {
            handler.post(MainActivity.this::updateWifi);
        }
    };
    private final Runnable minuteTick = new Runnable() {
        @Override
        public void run() {
            updateWifi();
            handler.postDelayed(this, MINUTE_MS);
        }
    };

    /** Cold-launch resume target (#109): the browse screen to forward to once the gate passes; null stays Home. */
    private String resumeTarget;
    /** The saved place read at creation; Home's focus is put back from it when Home is shown. */
    private ResumeNav.Saved savedPlace;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        density = getResources().getDisplayMetrics().density;
        // #109 addendum: the initial route is resolved here, before any functional
        // screen is shown — never Home-first-then-forward, and never Discover
        // first. This creation shows only the themed splash; Home is inflated
        // later by showHome() (post-gate, first functional screen), or the
        // restored Discover/Live TV opens directly from accessReady over the
        // splash. The resolution itself is synchronous local state: the saved
        // place, the launch intent's explicit-arrival flags, the active account
        // scope, and whether the gate already permits the restored screen's
        // keys (a lock this cold launch holds no grant for falls back to Home,
        // whose own gate then runs as always — locked content is never shown).
        savedPlace = ResumeNav.load(this);
        Intent launch = getIntent();
        boolean explicit = launch != null && (launch.getBooleanExtra(EXTRA_HOME_KEY, false)
                || launch.getBooleanExtra(EXTRA_VOICE, false)
                || launch.getIntExtra(EXTRA_RANDOM, -1) >= 0);
        IptvAccount launchAccount = IptvAccount.get(this);
        String activeScope = launchAccount == null ? null : launchAccount.scope;
        String restored = ResumeNav.decideScreen(savedPlace.screen, savedPlace.scope, activeScope, explicit);
        boolean targetPermitted;
        if (ResumeNav.SCREEN_DISCOVER.equals(restored)) {
            // The plain resume intent is the one DiscoverActivity.accessKeys() reads bare.
            targetPermitted = Access.permitted(this, "launcher", "discover");
        } else if (ResumeNav.SCREEN_LIVE.equals(restored)) {
            targetPermitted = Access.permitted(this, "launcher", "live");
        } else {
            targetPermitted = true;   // Home's own gate runs on Home; the flag does not apply
        }
        String target = ResumeNav.initialRoute(savedPlace.screen, savedPlace.scope, activeScope,
                explicit, targetPermitted);
        if (!ResumeNav.SCREEN_HOME.equals(target)) resumeTarget = target;
        setContentView(splashView());
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        if (cm != null) cm.registerDefaultNetworkCallback(networkCallback);
        chosenFromAppList(getIntent());
        // Bing photos from the previous home screen are no longer used.
        new Thread(() -> deleteTree(new File(getFilesDir(), "walls")), "cleanup").start();
    }

    /**
     * The only thing a cold launch shows before its route resolves and the gate
     * passes: a themed splash in the app's own design (Noir ink, gold Fraunces
     * wordmark), not a functional screen. No Home, no Discover, nothing to
     * focus or read while the restored place is being put back.
     */
    private android.widget.FrameLayout splashView() {
        android.widget.FrameLayout splash = new android.widget.FrameLayout(this);
        splash.setBackgroundColor(NoirKit.INK);
        android.widget.TextView wordmark = new android.widget.TextView(this);
        wordmark.setText("Fanous TV");
        wordmark.setTextColor(NoirKit.GOLD);
        wordmark.setTypeface(NoirKit.tvTypeface(this, true));
        wordmark.setTextSize(30);
        splash.addView(wordmark, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.CENTER));
        return splash;
    }

    /**
     * Shows Home for the first time on this creation (or when a forwarded-to
     * screen above has been left): inflates it over the splash, puts the saved
     * focus place back, and records Home as the showing browse screen. Only
     * ever reached post-gate (from accessReady, or a bring-forward intent whose
     * own permitted check passed), so a locked Home is covered by the gate
     * long before this runs.
     */
    private void showHome() {
        if (wheel != null) return;
        setContentView(R.layout.activity_main);
        wheel = findViewById(R.id.home);
        wheel.setListener(this);
        wheel.restoreHomeNav(savedPlace.home);
        ResumeNav.saveScreen(this, ResumeNav.SCREEN_HOME);
        wheel.requestFocus();
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // #109 addendum: Home is the showing browse screen now only once it is
        // actually shown. A cold launch that forwarded to Discover/Live TV over
        // the splash must not overwrite the restored screen here (that screen
        // records itself), and HomeView does not exist yet to touch.
        if (wheel != null) ResumeNav.saveScreen(this, ResumeNav.SCREEN_HOME);
        AvailabilityList.check(this);
        final int generation = ++appsGeneration;
        appLoader.execute(() -> {
            List<Apps.App> installed = Apps.load(this,Math.round(ICON_DP*density));
            handler.post(() -> { if (!isDestroyed() && generation == appsGeneration && wheel != null) wheel.setApps(installed); });
        });
        if (wheel != null) {
            wheel.requestFocus();
            wheel.setRunning(true);
        }
        updateWifi();
        handler.postDelayed(minuteTick, MINUTE_MS);


    }

    @Override
    public void onMovies() {
        browse(Iptv.MOVIE);
    }

    @Override
    public void onSeries() {
        browse(Iptv.SERIES);
    }

    @Override
    public void onLiveTv() {
        // The Live TV tile opens the dedicated Live TV screen (.17, the three-pane layout).
        // Since #88 (.47) it is the one Live TV screen: Discover's sidebar Live TV entry
        // and live channels chosen in Discover search open it too.
        open(new Intent(this,LiveTvActivity.class),null);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(minuteTick);
        if (wheel != null) wheel.setRunning(false);   // nothing moves while an app is open
        // #109: leaving Home saves its focus place and records Home as the last browse
        // screen — but only the place, never a grant: re-entry still goes through the gate.
        if (wheel != null) ResumeNav.saveHome(this, wheel.captureHomeNav());
    }

    /**
     * The re-entry gate has passed on this cold launch (#109, #109 addendum): act on
     * the route resolved in onCreate, once — Discover/Live TV open directly over
     * the splash (Home was never shown), or Home is shown for the first time with
     * its saved place put back. A refused or cancelled gate never reaches here, so
     * a lock is never bypassed by resuming; when this Main resumes again after the
     * forwarded-to screen above it was left, the same pass shows Home instead.
     */
    @Override void accessReady() {
        String target = resumeTarget;
        resumeTarget = null;
        if (wheel != null || isFinishing() || isDestroyed()) return;
        if (ResumeNav.SCREEN_DISCOVER.equals(target)) onDiscover();
        else if (ResumeNav.SCREEN_LIVE.equals(target)) onLiveTv();
        else showHome();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (Access.hasPin(this)) { if (wheel != null) wheel.closeProtectedPanels(); ControlCenter.closeIfOpen(); TvKeyboard.closeIfOpen(); }
        if (wheel != null) wheel.releaseImages();     // another app is in front: give its memory back
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_UI_HIDDEN) { if (wheel != null) wheel.releaseImages(); }
        else if (level >= TRIM_MEMORY_RUNNING_LOW) ImageCache.trim();   // short of memory while TV Town is in front
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (!Access.permitted(this,"launcher")) return;
        // A bring-forward (Home key, voice, coloured button) while this creation
        // forwarded to Discover/Live TV over the splash: Home is the screen being
        // brought forward, so show it first — its handlers below need the wheel.
        if (wheel == null) showHome();
        newIntent = true;
        if (intent.getBooleanExtra(EXTRA_VOICE, false)) {
            onVoice();
            return;
        }
        int random = intent.getIntExtra(EXTRA_RANDOM, -1);
        boolean helper = intent.getBooleanExtra(EXTRA_FROM_HELPER, false);
        if (random >= 0) wheel.colourButton(random);                                     // a coloured button
        else if (!helper || intent.getBooleanExtra(EXTRA_HOME_KEY,false)) {   // Home: close whatever is open, Search too
            TvKeyboard.closeIfOpen();
            wheel.reset();
            ResumeNav.saveScreen(this, ResumeNav.SCREEN_HOME);   // #109: an explicit Home press ends the resume forward
        }
        chosenFromAppList(intent);
    }

    /** Opened from the TV's app list (e.g. the TV Town tile on Google TV): TV Town becomes the default home again. */
    private void chosenFromAppList(Intent intent) {
        if (intent == null || intent.getBooleanExtra(EXTRA_FROM_HELPER, false) || intent.getCategories() == null) return;
        boolean fromList = intent.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) || intent.hasCategory(Intent.CATEGORY_LAUNCHER);
        if (!fromList || HomeKeyService.tvTownIsHome(this)) return;
        HomeKeyService.setMode(this, HomeKeyService.TV_TOWN);
        Toast.makeText(this, HomeKeyService.enabled(this) ? R.string.tvtown_is_home_again : R.string.tvtown_home_needs_helper,
                Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onDestroy() {
        appLoader.shutdownNow();
        super.onDestroy();
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        if (cm != null) cm.unregisterNetworkCallback(networkCallback);
    }

    @Override
    public void onBackPressed() {
        if (wheel != null) wheel.back();   // Home screen: Back only closes things, never leaves
        else super.onBackPressed();
    }

    // ---- home ------------------------------------------------------------------------------------

    @Override
    public void onDiscover() {
        open(new Intent(this,DiscoverActivity.class),null);
    }

    private void browse(String kind) {
        open(new Intent(this,DiscoverActivity.class).putExtra(DiscoverActivity.EXTRA_KIND,kind),null);
    }

    /** Google's voice input (no microphone permission needed here); the words come back to onActivityResult. */
    @Override
    public void onVoice() {
        launchVoice(false);
    }

    /** The top-bar microphone (#50): the same recognizer, gated like search, failing open into the dialog. */
    @Override
    public void onVoiceSearch() {
        Access.gate(this, () -> launchVoice(true), "launcher", "search");
    }

    private void launchVoice(boolean fromTopBar) {
        voiceFromTopBar = fromTopBar;
        Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        // #57/#58: the recogniser listens in the keyboard's language (Settings can pin Arabic or
        // English); the prompt wording follows the resolved language.
        VoiceLang.apply(this, i, getString(R.string.voice_prompt), "قل اسم فيلم أو مسلسل أو قناة");
        try {
            startActivityForResult(i, ASK_VOICE);
        } catch (ActivityNotFoundException | SecurityException e) {
            voiceFromTopBar = false;
            // Fail open (#50, #57): no recogniser here — the typed dialog instead, never a dead end.
            searchKeysDialog();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != ASK_VOICE) return;
        boolean fromTopBar = voiceFromTopBar;
        voiceFromTopBar = false;
        if (resultCode != RESULT_OK || data == null) {
            // Heard nothing (or this TV's recogniser has no model for the asked language): the
            // dialog, field focused — fail open from every entry (#50, #57), never a dead end.
            searchKeysDialog();
            return;
        }
        List<String> said = data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
        if (said == null || said.isEmpty() || said.get(0).trim().isEmpty()) {
            searchKeysDialog();
            return;
        }
        List<Apps.App> apps = Apps.load(this, Math.round(ICON_DP * density));
        List<String> labels = new ArrayList<>();
        for (Apps.App a : apps) labels.add(a.label);
        Voice.Command c = Voice.parse(said.get(0), labels);
        Toast.makeText(this, "🎙  " + said.get(0), Toast.LENGTH_SHORT).show();
        switch (c.kind) {
            case Voice.APP:
                for (Apps.App a : apps) if (a.label.equals(c.text)) onOpenApp(a, null);
                break;
            case Voice.RANDOM:
                wheel.openRandom(Integer.parseInt(c.text));
                break;
            default:
                discoverSearch(c.text);   // spoken words: straight to Discover with them, as before
        }
    }

    @Override
    public void onOpenApp(Apps.App app, Rect from) {
        Intent i = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                .setComponent(app.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        Access.gate(this,() -> { if (!open(i, from)) Toast.makeText(this,getString(R.string.cant_open,app.label),Toast.LENGTH_SHORT).show(); },"launcher","apps","app/"+app.pkg);
    }

    @Override
    public void onAppInfo(Apps.App app) {
        Access.gate(this,() -> open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + app.pkg)), null),"system","apps","app/"+app.pkg);
    }

    @Override
    public void onInput(Inputs.Source source) {
        Access.gate(this,() -> open(new Intent(source.intent),null),"launcher","inputs");
    }

    @Override
    public void onMessage(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onAccessibilitySettings() {
        Access.gate(this,() -> open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),null),"launcher","system");
    }

    /** Opens the TV's own home screen (Google TV), never its recovery or fallback screens; false if it is turned off. */
    @Override
    public boolean onOpenStockHome() {
        if (!Access.permitted(this,"launcher","system")) { Access.gate(this,this::onOpenStockHome,"launcher","system"); return true; }
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (android.content.pm.ResolveInfo ri : getPackageManager().queryIntentActivities(home, 0)) {
            if (ri.activityInfo == null || getPackageName().equals(ri.activityInfo.packageName)) continue;
            if (HomeKeyService.isSafetyNet(ri.activityInfo.packageName, ri.activityInfo.name)) continue;
            if (ri.activityInfo.packageName.startsWith("com.nareshjagriya.tvtown")) continue;   // the other TV Town edition isn't the TV's own
            Intent i = new Intent(home).setClassName(ri.activityInfo.packageName, ri.activityInfo.name);
            if (open(i, null)) return true;
        }
        return false;
    }

    @Override
    public void onPlay(Catalog.Title t) {
        Access.gate(this,() -> IptvPlayback.open(this,t),"launcher","featured");
    }

    @Override
    public void onWifi() {
        Access.gate(this,() -> open(new Intent(Settings.ACTION_WIFI_SETTINGS),null),"launcher","system");
    }

    @Override
    public void onSystemSettings() {
        Access.gate(this,() -> open(new Intent(Settings.ACTION_SETTINGS),null),"launcher","system");
    }

    /** Home search: the words go to Discover, as they always have — only the typing changed. */
    private void discoverSearch(String words) {
        Access.gate(this, () -> {
            wheel.reset();
            open(new Intent(this, DiscoverActivity.class).putExtra(DiscoverActivity.EXTRA_QUERY, Services.capField(words.trim())), null);   // #157: bounded for the extra
        }, "launcher", "search");
    }

    /**
     * Home search typed on the TV's regular keyboard (.15): an EditText raising the standard
     * Android (Google) IME — the same treatment Discover's search got in .11 — with the voice
     * search kept as its own button. The old custom keyboard grid no longer appears here.
     */
    @Override
    public void onSearchKeys() {
        Access.gate(this, this::searchKeysDialog, "launcher", "search");
    }

    /** The dialog itself, already gated by the caller (search icon, or the microphone's fail-open). */
    private void searchKeysDialog() {
            int pad = Math.round(16 * density);
            android.widget.LinearLayout box = new android.widget.LinearLayout(this);
            box.setOrientation(android.widget.LinearLayout.VERTICAL);
            box.setPadding(pad, pad, pad, pad);
            android.widget.EditText input = new android.widget.EditText(this);
            input.setSingleLine(true);
            input.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
            input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                    | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            input.setHint("Channel, movie or series");
            final android.app.AlertDialog[] dialog = new android.app.AlertDialog[1];
            box.addView(SearchRow.build(this, input, () -> {   // the voice pill beside the field (#35)
                if (dialog[0] != null) dialog[0].dismiss();
                onVoice();
            }));
            android.app.AlertDialog d = Access.dialog(this).setTitle("Search IPTV").setView(box)
                    .setPositiveButton("Search", (x, y) -> {
                        String words = input.getText().toString().trim();
                        if (!words.isEmpty()) discoverSearch(words);
                        wheel.requestFocus();
                    })
                    .setNegativeButton("Cancel", (x, y) -> wheel.requestFocus())
                    .setOnCancelListener(x -> wheel.requestFocus())
                    .create();
            dialog[0] = d;
            input.setOnEditorActionListener((v, action, ev) -> {
                if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return false;
                String words = input.getText().toString().trim();
                d.dismiss();
                if (!words.isEmpty()) discoverSearch(words);
                wheel.requestFocus();
                return true;
            });
            d.setOnShowListener(x -> {
                Access.styleDialog(this, d);   // #116
                input.requestFocus();
                android.view.inputmethod.InputMethodManager imm =
                        (android.view.inputmethod.InputMethodManager) getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
            });
            d.show();
            if (d.getWindow() != null) d.getWindow().setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
    }

    /** A one-line box with the TV's keyboard. */
    @Override
    public void onAskText(String title, String hint, java.util.function.Consumer<String> done) {
        TextBox.ask(this, title, hint, null, getString(R.string.add), done);
    }

    @Override
    public void onAskText(String title, String hint, String ok, java.util.function.Consumer<String> done) {
        TextBox.ask(this, title, hint, null, ok, done);
    }

    
    /** My Mix, from a random song. */
    /** Random Music and Extras: about twelve songs, playlists or videos for a card, none shown before for it. */
    private boolean open(Intent i, Rect from) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            if (from != null) {
                View root = getWindow().getDecorView();
                startActivity(i, ActivityOptions.makeScaleUpAnimation(root, from.left, from.top,
                        from.width(), from.height()).toBundle());
            } else {
                startActivity(i);
            }
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            if (from == null) Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    /** The Wi-Fi symbol dims when the TV is offline. */
    private void updateWifi() {
        boolean online = false;
        try {
            ConnectivityManager cm = getSystemService(ConnectivityManager.class);
            online = cm != null && cm.getActiveNetwork() != null;
        } catch (Exception ignored) {
        }
        if (wheel != null) wheel.setOnline(online);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == Perms.ASK_TV_LISTINGS && wheel != null) wheel.findContinue();   // allowed: look again at once
    }
}
