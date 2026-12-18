package com.nareshjagriya.tvtown;

import android.app.ActivityManager;
import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.StatFs;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Settings' tools for the TV itself: free memory, free space, Bluetooth speakers and headphones, what's playing, and
 * what your apps say you're in the middle of (Android TV's Watch Next list).
 */
final class TvTools {

    private TvTools() {
    }

    // ---- memory and storage ----------------------------------------------------------------------

    static long freeMemoryMb(Context c) {
        ActivityManager am = c.getSystemService(ActivityManager.class);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return mi.availMem / (1024 * 1024);
    }

    /** Stops apps waiting in the background (never system apps or TV Town); returns how many MB came back. Off the main thread. */
    static long freeUpMemory(Context c) {
        ActivityManager am = c.getSystemService(ActivityManager.class);
        long before = freeMemoryMb(c);
        for (ApplicationInfo ai : c.getPackageManager().getInstalledApplications(0)) {
            if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0 || ai.packageName.equals(c.getPackageName())) continue;
            am.killBackgroundProcesses(ai.packageName);
        }
        try {
            Thread.sleep(800);   // the memory shows up free a moment later
        } catch (InterruptedException ignored) {
            // report what is free now
        }
        return Math.max(0, freeMemoryMb(c) - before);
    }

    /** "3.2 GB free" for the TV, then "· drive 1.1 TB free" when a drive is in. */
    static String storage(Context c) {
        String s = free(new StatFs(c.getFilesDir().getAbsolutePath())) + L10n.t(" free");
        java.io.File drive = DriveStore.anyDrive(c);
        if (drive != null) {
            try {
                s += L10n.t("  ·  drive ") + free(new StatFs(drive.getAbsolutePath())) + L10n.t(" free");
            } catch (IllegalArgumentException ignored) {
                // the drive went
            }
        }
        return s;
    }

    private static String free(StatFs f) {
        double gb = f.getAvailableBytes() / 1e9;
        return gb >= 1000 ? String.format(Locale.US, "%.1f TB", gb / 1000) : String.format(Locale.US, "%.1f GB", gb);
    }

    // ---- Bluetooth -------------------------------------------------------------------------------

    private static BluetoothA2dp speakerLink;   // Android hands this over once, a moment after asking

    static BluetoothAdapter adapter(Context c) {
        BluetoothManager service = c.getSystemService(BluetoothManager.class);
        if (service == null) return null;
        return service.getAdapter();
    }

    /** Gives `done` the link to Bluetooth speakers, on the main thread; null when Bluetooth is off or not allowed. */
    static void audio(Context c, Consumer<BluetoothA2dp> done) {
        if (speakerLink != null) {
            done.accept(speakerLink);
            return;
        }
        BluetoothAdapter radio = adapter(c);
        if (radio == null || !radio.isEnabled()) {
            done.accept(null);
            return;
        }
        BluetoothProfile.ServiceListener handedOver = new BluetoothProfile.ServiceListener() {
            @Override
            public void onServiceConnected(int which, BluetoothProfile link) {
                speakerLink = (BluetoothA2dp) link;
                done.accept(speakerLink);
            }

            @Override
            public void onServiceDisconnected(int which) {
                speakerLink = null;
            }
        };
        boolean waiting = false;
        try {
            waiting = radio.getProfileProxy(c.getApplicationContext(), handedOver, BluetoothProfile.A2DP);
        } catch (SecurityException notAllowed) {
            // answered below
        }
        if (!waiting) done.accept(null);
    }

    /** What a paired device is, for the Bluetooth panel's groups. */
    static final int BT_HEADPHONES = 0, BT_SPEAKER = 1, BT_CONTROLLER = 2, BT_REMOTE = 3, BT_OTHER = 4;

    static int kind(BluetoothDevice d) {
        BluetoothClass k;
        try {
            k = d.getBluetoothClass();
        } catch (SecurityException e) {
            return BT_OTHER;
        }
        if (k == null) return BT_OTHER;
        int dc = k.getDeviceClass();
        if (dc == BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES || dc == BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET
                || dc == BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE) return BT_HEADPHONES;
        if (k.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO || k.hasService(BluetoothClass.Service.AUDIO)) return BT_SPEAKER;
        if (k.getMajorDeviceClass() == BluetoothClass.Device.Major.PERIPHERAL) return (dc & 0x3C) == 0x08 ? BT_CONTROLLER : BT_REMOTE;
        return BT_OTHER;
    }

    /** Every paired device: sound first (headphones, then speakers), then controllers, remotes and the rest. */
    static List<BluetoothDevice> paired(Context c) {
        List<BluetoothDevice> out = new ArrayList<>();
        BluetoothAdapter radio = adapter(c);
        if (radio == null) return out;
        try {
            out.addAll(radio.getBondedDevices());
        } catch (SecurityException notAllowed) {
            return out;
        }
        java.util.Collections.sort(out, (a, b) -> kind(a) != kind(b) ? kind(a) - kind(b) : name(a).compareToIgnoreCase(name(b)));
        return out;
    }

    /** Its battery, 0 to 100, or -1 when it doesn't say (Android has the call, though not in its public list). */
    static int battery(BluetoothDevice d) {
        try {
            Object v = BluetoothDevice.class.getMethod("getBatteryLevel").invoke(d);
            return v instanceof Integer ? (Integer) v : -1;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return -1;
        }
    }

    /** Connected right now (any kind of link). */
    static boolean linked(BluetoothDevice d) {
        try {
            Object v = BluetoothDevice.class.getMethod("isConnected").invoke(d);
            return Boolean.TRUE.equals(v);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    /** Paired devices that play sound; the remote and game controllers aren't speakers. */
    static List<BluetoothDevice> speakers(Context c) {
        List<BluetoothDevice> sound = new ArrayList<>();
        BluetoothAdapter radio = adapter(c);
        if (radio == null) return sound;
        try {
            for (BluetoothDevice device : radio.getBondedDevices()) {
                BluetoothClass kind = device.getBluetoothClass();
                boolean unknown = kind == null;
                if (unknown || kind.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO || kind.hasService(BluetoothClass.Service.AUDIO)) {
                    sound.add(device);
                }
            }
        } catch (SecurityException notAllowed) {
            // none to show
        }
        return sound;
    }

    static String name(BluetoothDevice d) {
        String shown = null;
        try {
            if (Build.VERSION.SDK_INT >= 30) shown = d.getAlias();
            if (shown == null || shown.isEmpty()) shown = d.getName();
        } catch (SecurityException notAllowed) {
            // its address will do
        }
        return shown == null || shown.isEmpty() ? d.getAddress() : shown;
    }

    static boolean connected(BluetoothA2dp link, BluetoothDevice d) {
        if (link == null) return false;
        try {
            return link.getConnectionState(d) == BluetoothProfile.STATE_CONNECTED;
        } catch (SecurityException notAllowed) {
            return false;
        }
    }

    /** Connecting a speaker isn't in Android's public list of calls, though the link itself can do it. */
    static boolean connect(BluetoothA2dp link, BluetoothDevice d, boolean on) {
        if (link == null) return false;
        String call = on ? "connect" : "disconnect";
        try {
            Object answer = BluetoothA2dp.class.getMethod(call, BluetoothDevice.class).invoke(link, d);
            return Boolean.TRUE.equals(answer);
        } catch (ReflectiveOperationException | RuntimeException refused) {
            return false;
        }
    }

    // ---- Now playing -----------------------------------------------------------------------------

    /** What's playing on the TV, else the latest paused thing with a title; null when nothing, or without notification access. */
    static MediaController nowPlaying(Context c) {
        MediaSessionManager sessions = c.getSystemService(MediaSessionManager.class);
        if (sessions == null) return null;
        List<MediaController> active;
        try {
            active = sessions.getActiveSessions(new ComponentName(c, MediaWatch.class));
        } catch (SecurityException noAccess) {
            return null;
        }
        if (active == null) return null;
        MediaController paused = null;
        for (MediaController one : active) {
            if (title(one).isEmpty()) continue;
            if (playing(one)) return one;
            if (paused == null) paused = one;
        }
        return paused;
    }


    static boolean playing(MediaController session) {
        PlaybackState now = session.getPlaybackState();
        if (now == null) return false;
        int state = now.getState();
        return state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING;
    }

    static String title(MediaController session) {
        return firstText(session.getMetadata(), MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_TITLE);
    }

    /** The picture the app gives for what's playing (album art), or null. */
    @androidx.annotation.Nullable
    static android.graphics.Bitmap art(MediaController session) {
        MediaMetadata about = session.getMetadata();
        if (about == null) return null;
        android.graphics.Bitmap picture = about.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (picture == null) picture = about.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (picture == null) picture = about.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        return picture;
    }

    // Music apps, in the order they're offered when nothing is playing.
    static String artist(MediaController session) {
        return firstText(session.getMetadata(), MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM);
    }

    private static String firstText(MediaMetadata about, String... wanted) {
        if (about == null) return "";
        for (String key : wanted) {
            CharSequence found = about.getText(key);
            String clean = found == null ? "" : found.toString().trim();
            if (!clean.isEmpty()) return clean;
        }
        return "";
    }

    // ---- Watch Next: what your apps say you're in the middle of ----------------------------------

}
