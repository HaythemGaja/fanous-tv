package com.nareshjagriya.tvtown;

import android.app.Activity;
import android.view.*;
import android.widget.*;

/** Recheck visible activities after the process or its foreground visit changes. */
public abstract class GuardActivity extends Activity {
    private boolean challenging, resumed;
    private View cover;
    String[] accessKeys() { return new String[]{"launcher"}; }
    void accessReady() { }
    boolean inFront() { return resumed; }
    private static final int PICK_FEED = 7614;
    private java.util.function.Consumer<String> picked;
    private Runnable afterPick;
    void pickFeed(java.util.function.Consumer<String> done) {
        android.content.Intent request = new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
                .setType("*/*").addCategory(android.content.Intent.CATEGORY_OPENABLE)
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION | android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        picked = done;
        try { startActivityForResult(request,PICK_FEED); }
        catch (android.content.ActivityNotFoundException e) {
            picked = null;
            done.accept(null);
            Toast.makeText(this,"This TV has no file picker. Enter a feed URL.",Toast.LENGTH_LONG).show();
        }
    }
    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    @Override protected void onActivityResult(int request,int result,android.content.Intent data) {
        super.onActivityResult(request,result,data);
        if (request != PICK_FEED) return;
        java.util.function.Consumer<String> done = picked;
        picked = null;
        if (done == null) return;
        String selection = null;
        if (result == RESULT_OK && data != null && data.getData() != null) {
            android.net.Uri uri = data.getData();
            if ("content".equals(uri.getScheme())) {
                try {
                    getContentResolver().takePersistableUriPermission(uri,android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    selection = uri.toString();
                } catch (SecurityException e) {
                    Toast.makeText(this,"Choose a file that grants read access.",Toast.LENGTH_LONG).show();
                }
            }
        }
        final String address = selection;
        afterPick = () -> done.accept(address);
        if (resumed) check();
    }
    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    private void cover() {
        if (cover != null) return;
        Button button = new Button(this);
        button.setText("Unlock Fanous TV");
        button.setBackgroundColor(0xff121620);
        button.setTextColor(-1);
        button.setOnClickListener(v -> check());
        FrameLayout parent = (FrameLayout)findViewById(android.R.id.content);
        if (parent == null) return;
        for (int i=0;i<parent.getChildCount();i++) parent.getChildAt(i).setVisibility(View.INVISIBLE);
        parent.addView(button,new FrameLayout.LayoutParams(-1,-1));
        cover = button; button.requestFocus();
    }
    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    private void check() {
        if (!resumed || isFinishing() || challenging) return;
        String[] keys = accessKeys();
        if (!Access.permitted(this,keys)) cover();
        challenging = true;
        Access.gate(this,() -> {
            challenging = false;
            if (!resumed || isFinishing()) return;
            if (cover != null) {
                FrameLayout p = (FrameLayout)cover.getParent();
                if (p != null) {
                    p.removeView(cover);
                    for (int i=0;i<p.getChildCount();i++) p.getChildAt(i).setVisibility(View.VISIBLE);
                }
                cover = null;
            }
            accessReady();
            BrowsePlayer.attach(this);
            if (afterPick != null) {
                Runnable action = afterPick;
                afterPick = null;
                action.run();
            }
        },() -> { challenging=false;
            if (this instanceof MainActivity) {
                if (coverAfterCancel(true, cover != null)) cover();   // #128 (#126(1)): a focusable landing, never Home
            } else finish();
        },keys);
    }
    /**
     * After a cancelled gate prompt, must the cover (with its focusable Unlock
     * button) stand (#128, #126(1))? On the launcher's own screen a cancel is a
     * no-op by design (it never finishes), so when no cover was shown before
     * the prompt — the gate still prompted despite the keys reading permitted
     * — the splash would keep no focusable view at all; the cover gives the
     * D-pad a landing that re-challenges. Pure; the screen ruling is the
     * Activity's own ({@code this instanceof MainActivity}).
     */
    static boolean coverAfterCancel(boolean launcherScreen, boolean coverShown) {
        return launcherScreen && !coverShown;
    }

    @Override protected void onStart() { super.onStart(); setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC); Access.started(); }
    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (Access.hasPin(this)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        check();
    }
    @Override protected void onPause() { resumed=false; super.onPause(); }
    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        // #200: remote volume always moves the media volume, with the system
        // volume UI, on every screen — never swallowed by a surface below.
        if (VolumeKeys.isVolumeKey(event.getKeyCode())) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                android.media.AudioManager audio =
                        (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
                if (audio != null) audio.adjustStreamVolume(
                        android.media.AudioManager.STREAM_MUSIC,
                        VolumeKeys.direction(event.getKeyCode()),
                        android.media.AudioManager.FLAG_SHOW_UI);
            }
            return true;
        }
        if(!(this instanceof DiscoverActivity) && BrowsePlayer.active() && event.getKeyCode()==KeyEvent.KEYCODE_MENU){
            if(event.getAction()==KeyEvent.ACTION_DOWN && event.getRepeatCount()==0)BrowsePlayer.menu(this);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }
    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    @Override protected void onStop() { BrowsePlayer.stopped(this);Access.closeDialogs(this); challenging = false; Access.stopped(isChangingConfigurations()); super.onStop(); }
}
