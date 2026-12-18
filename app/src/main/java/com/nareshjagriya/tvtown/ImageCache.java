package com.nareshjagriya.tvtown;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;

/**
 * Posters, backdrops and thumbnails: a memory cache capped at an eighth of the app's heap, a disk cache
 * capped at 100 MB, and downloads limited to the hosts TV Town uses. Images are decoded as RGB_565 (half the
 * memory of full colour; artwork has no transparency).
 */
final class ImageCache {

    private static long DISK_CAP = 100L * 1024 * 1024;   // lowered at init on low-heap TVs (#62)

    /** Free space a cached picture must leave for the catalog DB, preferences and backups (#119). */
    static final long DISK_RESERVE = 16L * 1024 * 1024;

    /**
     * Whether {@code incomingBytes} can be written while keeping the reserve
     * free. Pure, so the low-storage decision is unit-testable (#119).
     */
    static boolean fitsOnDisk(long usableBytes, long incomingBytes) {
        return usableBytes >= Math.max(0, incomingBytes) + DISK_RESERVE;
    }

    /**
     * Writes a cached picture beside its target and renames it over, so an
     * interrupted or full-disk write never leaves a half-written file under
     * the picture's own name (a corrupt file there poisons the disk-only
     * {@code local()} path, which never refetches). The caller returns the
     * decoded picture either way; only the disk copy is expendable (#119).
     */
    private static void storeBytes(File f, byte[] bytes) {
        File tmp = new File(f.getPath() + ".tmp");
        try (OutputStream o = new FileOutputStream(tmp)) {
            o.write(bytes);
        } catch (IOException | RuntimeException e) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return;
        }
        if (!tmp.renameTo(f)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }
    private static final Set<String> HOSTS = new HashSet<>(Arrays.asList(
            "image.tmdb.org","images.justwatch.com","www.bing.com","a.espncdn.com","s.espncdn.com","thumb.wikimedia.org",
            "upload.wikimedia.org","images-assets.nasa.gov"));

    /** Decoded images: 1/16 of the app's memory on a low-memory TV (12 MB on a 1 GB Philips), else 1/8. */
    private static final LruCache<String, Bitmap> memory = new LruCache<String, Bitmap>(
            (int) Math.min(Integer.MAX_VALUE, Runtime.getRuntime().maxMemory() / 16)) {
        @Override
        protected int sizeOf(String key, Bitmap b) {
            return b.getByteCount();
        }
    };
    private static final ExecutorService pool = Work.pool(3);
    /** Images are decoded no wider than this (the screen's width; half of it for YouTube thumbnails). */
    private static int maxWidth = 1920;
    private static final Handler main = new Handler(Looper.getMainLooper());
    /** Images being loaded, each with whoever is waiting for it. */
    private static final java.util.Map<String, java.util.List<Runnable>> pending = new java.util.HashMap<>();
    private static File dir;
    /** A TV with memory to spare: large pictures keep their full colour (no bands in dark scenes and skies). */
    private static boolean rich;

    /** The colour depth for a picture this wide (0: the usual, large size). Small cards stay light. */
    static Bitmap.Config config(int width) {
        return rich && !Lite.on && (width == 0 || width >= 780) ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565;
    }

    private static int writes;

    private ImageCache() {
    }

    static void init(Context ctx) {
        if (dir != null) return;
        maxWidth = Math.max(640, ctx.getResources().getDisplayMetrics().widthPixels);
        android.app.ActivityManager am = ctx.getSystemService(android.app.ActivityManager.class);
        // Low-heap 32-bit TVs count as low-RAM for artwork even when the system flag misses
        // them (#62): under 256 MB of heap, keep the 1/16 memory cache, RGB_565 copies and a
        // 48 MB disk cache. A full-screen ARGB_8888 backdrop is ~8 MB; a few of those plus
        // libVLC's native heap is the swap pressure the owner saw.
        boolean lowHeap = Runtime.getRuntime().maxMemory() < 256L * 1024 * 1024;
        boolean lowRam = lowHeap || am == null || am.isLowRamDevice();
        if (!lowRam && !Lite.on) memory.resize((int) Math.min(Integer.MAX_VALUE, Runtime.getRuntime().maxMemory() / 8));
        rich = !lowRam && Runtime.getRuntime().maxMemory() >= 256L * 1024 * 1024;
        DISK_CAP = lowRam ? 48L * 1024 * 1024 : 100L * 1024 * 1024;
        dir = new File(ctx.getCacheDir(), "img");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        final File sweepDir = dir;
        pool.execute(() -> sweepTmp(sweepDir));   // #128 (#119(f)): death residue, off the cold-start path
    }

    /** The image if it is in memory; otherwise starts loading it (disk, then network) and calls ready when done. */
    @Nullable
    static Bitmap get(@Nullable String url, @Nullable Runnable ready) {
        return get(url, ready, null);
    }

    /**
     * The same, keeping the file in `store` (a folder on the drive, for pictures of your own songs and films)
     * instead of the TV's memory; the TV's is used when store is null.
     */
    @Nullable
    static Bitmap get(@Nullable String url, @Nullable Runnable ready, @Nullable File store) {
        return get(url, ready, store, 0);
    }

    /**
     * The same, made no wider than `width` pixels (0: the usual size). Small cards ask for small copies: a TV with
     * little memory then holds many of them at once, instead of dropping and reloading large ones (flicker).
     */
    @Nullable
    static Bitmap get(@Nullable String url, @Nullable Runnable ready, @Nullable File store, int asked) {
        if (url == null) return null;
        final int width = Lite.on ? (asked > 0 ? Math.max(160, asked * 3 / 4) : 960) : asked;   // Lite: smaller copies
        String key = width > 0 ? url + "@" + width : url;
        Bitmap hit = memory.get(key);
        if (hit == null && width > 0) {   // put() keeps pictures at one size — but only a copy at least as wide as asked for may stand in (#70)
            Bitmap bare = memory.get(url);
            if (bare != null && sharpEnough(bare.getWidth(), width)) hit = bare;
        }
        if (hit != null) return hit;
        if (!ArtworkChoice.usable(url)) return null;
        if (!allowed(url) && !onDisk(url)) return null;   // an app's own picture is only on disk, never fetched
        synchronized (pending) {
            java.util.List<Runnable> waiting = pending.get(key);
            if (waiting != null) {   // already on its way: just wait for it too
                if (ready != null && waiting.size() < 24 && !waiting.contains(ready)) waiting.add(ready);
                return null;
            }
            waiting = new java.util.ArrayList<>();
            if (ready != null) waiting.add(ready);
            pending.put(key, waiting);
        }
        pool.execute(() -> {
            Bitmap b;
            try { b = load(url, store, width); }
            catch (Throwable burst) { b = null; }   // #129: an Error must still free the pending slot below
            java.util.List<Runnable> waiting;
            synchronized (pending) {
                waiting = pending.remove(key);
            }
            if (b == null) ArtworkChoice.failed(url);
            else memory.put(key, b);
            if (waiting != null) for (Runnable r : waiting) main.post(r);
        });
        return null;
    }

    /** Cached artwork only: a smart shelf must never fetch a provider image. */
    @Nullable static Bitmap local(@Nullable String url, @Nullable Runnable ready, int asked) {
        if (url == null) return null;
        final int width = Lite.on ? (asked > 0 ? Math.max(160, asked * 3 / 4) : 960) : asked;
        String key = width > 0 ? url + "@" + width : url;
        Bitmap hit = memory.get(key);
        if (hit == null && width > 0) {
            Bitmap bare = memory.get(url);
            if (bare != null && sharpEnough(bare.getWidth(), width)) hit = bare;
        }
        if (hit != null) return hit;
        File file = dir == null ? null : new File(dir, Net.sha1(url));
        if (file == null || !file.exists()) return null;
        String pendingKey = "local:" + key;
        synchronized (pending) {
            java.util.List<Runnable> waiting = pending.get(pendingKey);
            if (waiting != null) {
                if (ready != null && waiting.size() < 24 && !waiting.contains(ready)) waiting.add(ready);
                return null;
            }
            waiting = new java.util.ArrayList<>();
            if (ready != null) waiting.add(ready);
            pending.put(pendingKey, waiting);
        }
        pool.execute(() -> {
            Bitmap image;
            try { image = decode(file, url, width); } // disk only, including if the file disappears
            catch (Throwable burst) { image = null; }   // #129: same pending-slot guarantee as get()
            if (image != null) memory.put(key, image);
            java.util.List<Runnable> waiting;
            synchronized (pending) { waiting = pending.remove(pendingKey); }
            if (waiting != null) for (Runnable callback : waiting) main.post(callback);
        });
        return null;
    }

    /** Lite on: fewer pictures kept in memory; off: as many as the TV allows. */
    static void liteChanged(Context ctx) {
        android.app.ActivityManager am = ctx.getSystemService(android.app.ActivityManager.class);
        long max = Runtime.getRuntime().maxMemory();
        memory.resize((int) Math.min(Integer.MAX_VALUE, Lite.on || max < 256L * 1024 * 1024 || am == null || am.isLowRamDevice() ? max / 16 : max / 8));
        memory.evictAll();
    }

    /**
     * A picture read elsewhere (an app's own artwork, from an address only that app can open), kept under its address:
     * in memory, and on disk so it is still there after leaving Home or a restart.
     */
    static void put(String url, Bitmap b) {
        memory.put(url, b);
        if (dir == null || onDisk(url)) return;
        File f = new File(dir, Net.sha1(url));
        pool.execute(() -> {
            // Under disk pressure the cache evicts first and otherwise keeps
            // the picture in memory only (#119) — never a half-written file.
            if (!fitsOnDisk(dir.getUsableSpace(), 0)) trimDisk();
            if (!fitsOnDisk(dir.getUsableSpace(), 0)) return;
            File tmp = new File(f.getPath() + ".tmp");
            try (OutputStream o = new FileOutputStream(tmp)) {
                if (!b.compress(Bitmap.CompressFormat.JPEG, 88, o)) throw new IOException("compress");
            } catch (IOException | RuntimeException e) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                return;
            }
            if (!tmp.renameTo(f)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        });
    }

    /** Whether this picture can be shown: fetched from the web, or kept in memory or on disk. */
    static boolean canShow(@Nullable String url) {
        return url != null && (allowed(url) || memory.get(url) != null || onDisk(url));
    }

    private static boolean onDisk(String url) {
        return dir != null && new File(dir, Net.sha1(url)).exists();
    }

    @Nullable
    static Bitmap peek(String url) {
        return memory.get(url);
    }

    /** Starts fetching an image so it is ready later (next page, next backdrop). */
    static void prefetch(@Nullable String url) {
        get(url, null);
    }

    /** Leaving Home: drop decoded images; the disk cache keeps them for next time. */
    static void releaseMemory() {
        memory.evictAll();
    }

    /** Memory is getting short while TV Town is in front: keep only the most recent half. */
    static void trim() {
        memory.trimToSize(memory.size() / 2);
    }

    /**
     * Whether a cached copy is sharp enough for a card that asked for
     * {@code askedWidthPx} (#70): a small decode kept under the bare address
     * (a thumbnail asked earlier at a smaller size) must not stand in for a
     * larger card — the card loads at its own size instead, and the sharper
     * result replaces the small copy under the card's own key. No width
     * asked (0) accepts any cached copy, as before.
     */
    static boolean sharpEnough(int bitmapWidthPx, int askedWidthPx) {
        return askedWidthPx <= 0 || bitmapWidthPx >= askedWidthPx;
    }

    /** How much to shrink an image while decoding, so it is no wider than needed (a power of two). */
    static int sampleFor(int width, String url, int wanted) {
        return sampleFor(width, 0, url, wanted);
    }

    /**
     * The same, with the height known (#129): the width rule alone lets extreme
     * aspect art decode without bound — a 500×50,000 provider strip at sample 1
     * asks for ~50 MB and OOMs instead of showing small. Sampling now also
     * holds the decoded pixel count (long math, no overflow) under
     * {@link #MAX_DECODE_PIXELS}; ordinary art (w1280/w780, posters) is far
     * under the cap and samples exactly as before. Pure.
     */
    static final long MAX_DECODE_PIXELS = 8_000_000L;

    static int sampleFor(int width, int height, String url, int wanted) {
        int want = wanted > 0 ? wanted : maxWidth, s = 1;
        while (width / (s * 2) >= want) s *= 2;
        if (width > 0 && height > 0) {
            while (s < 4096 && (width / s) * (long) (height / s) > MAX_DECODE_PIXELS) s *= 2;
        }
        return s;
    }

    /** Whether a decoded size stays under the pixel ceiling at this sample. Pure. */
    static boolean withinDecodeBudget(int width, int height, int sample) {
        if (width <= 0 || height <= 0 || sample <= 0) return true;
        return (width / sample) * (long) (height / sample) <= MAX_DECODE_PIXELS;
    }

    /**
     * Whether a sampled decode still overshoots the wanted width enough to be
     * worth a scaled copy (#128, #119(d)): the power-of-two sample can leave a
     * decode up to just under twice the want wide (3,000 px kept for a 1,920 px
     * want). Past a quarter over, one transient scaled copy — recycled in the
     * same breath — beats retaining the oversized bitmap. Pure.
     */
    static boolean needsFit(int decodedWidth, int wanted) {
        int want = wanted > 0 ? wanted : maxWidth;
        return decodedWidth > want + want / 4;
    }

    /** Height at {@code targetWidth} keeping the decode's aspect, at least 1. Pure. */
    static int fittedHeight(int decodedWidth, int decodedHeight, int targetWidth) {
        if (decodedWidth <= 0) return Math.max(1, decodedHeight);
        return Math.max(1, (int) Math.round(decodedHeight * (targetWidth / (double) decodedWidth)));
    }

    /**
     * The decode cut down to the wanted width (#128, #119(d)): a scaled copy
     * replaces the oversized decode (recycled at once); under the threshold the
     * decode itself is kept, as before. An out-of-memory during the copy keeps
     * the decode rather than losing the picture. Same thread as its caller.
     */
    private static Bitmap fitWidth(Bitmap decoded, int wanted) {
        if (decoded == null || !needsFit(decoded.getWidth(), wanted)) return decoded;
        int want = wanted > 0 ? wanted : maxWidth;
        int height = fittedHeight(decoded.getWidth(), decoded.getHeight(), want);
        try {
            Bitmap scaled = Bitmap.createScaledBitmap(decoded, want, height, true);
            if (scaled != decoded) decoded.recycle();
            return scaled;
        } catch (OutOfMemoryError | RuntimeException e) {
            return decoded;
        }
    }

    /**
     * Deletes orphaned {@code .tmp} siblings a killed mid-write left in the
     * picture cache (#128, #119(f)): the writers already delete their temp on
     * every handled failure, so any {@code .tmp} here is process-death residue
     * and never a complete picture. Returns how many were removed. Pure file
     * work on the given folder; the caller picks the thread.
     */
    static int sweepTmp(File folder) {
        if (folder == null) return 0;
        File[] files = folder.listFiles((d, name) -> name.endsWith(".tmp"));
        if (files == null) return 0;
        int removed = 0;
        for (File f : files) {
            //noinspection ResultOfMethodCallIgnored
            if (f.delete()) removed++;
        }
        return removed;
    }

    static boolean allowed(String url) {
        if (Iptv.providerArt(url)) return true;
        if (!url.startsWith("https://")) return false;
        int start = 8, end = url.indexOf('/', start);
        String host = end < 0 ? url.substring(start) : url.substring(start, end);
        return HOSTS.contains(host);
    }

    @Nullable
    private static Bitmap load(String url, @Nullable File store, int width) {
        File folder = store != null ? store : dir;
        File f = folder != null ? new File(folder, Net.sha1(url)) : null;
        if (f != null && f.exists()) {
            Bitmap b = decode(f, url, width);
            if (b != null) {
                //noinspection ResultOfMethodCallIgnored
                f.setLastModified(System.currentTimeMillis());   // keeps recently used images on disk
                return b;
            }
        }
        if (!allowed(url)) return null;   // an app's own address: only what was kept on disk
        try {
            byte[] bytes = Net.get(url, null, 10_000, 1);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
            o.inJustDecodeBounds = false;
            o.inSampleSize = sampleFor(o.outWidth, o.outHeight, url, width);   // #129: height-aware
            o.inPreferredConfig = config(width);
            Bitmap decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
            if (decoded == null) return null;
            decoded = fitWidth(decoded, width);   // #128 (#119(d)): cut a >2x-aimed decode to the want
            if (f != null) {
                if (store == null) {
                    // The cache evicts under pressure before a write, and a
                    // write that still does not fit is skipped: the picture
                    // shows from memory and nothing half-written stays (#119).
                    if (!fitsOnDisk(folder.getUsableSpace(), bytes.length)) trimDisk();
                    if (fitsOnDisk(folder.getUsableSpace(), bytes.length)) {
                        storeBytes(f, bytes);
                        if (++writes % 25 == 0) trimDisk();
                    }
                } else {
                    storeBytes(f, bytes);   // the drive's pictures are kept
                }
            }
            return decoded;
        } catch (IOException | OutOfMemoryError e) {
            return null;
        }
    }

    @Nullable
    private static Bitmap decode(File f, String url, int width) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        o.inJustDecodeBounds = false;
        o.inSampleSize = sampleFor(o.outWidth, o.outHeight, url, width);   // #129: height-aware
        o.inPreferredConfig = config(width);
        try {
            return fitWidth(BitmapFactory.decodeFile(f.getPath(), o), width);   // #128 (#119(d))
        } catch (OutOfMemoryError e) {
            return null;
        }
    }

    /** Deletes the least recently used files until the cache is under its cap. */
    private static synchronized void trimDisk() {
        sweepTmp(dir);   // #128 (#119(f)): orphans go first, even under the cap
        File[] files = dir.listFiles();
        if (files == null) return;
        long total = 0;
        for (File x : files) total += x.length();
        if (total <= DISK_CAP) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        for (File x : files) {
            if (total <= DISK_CAP * 0.8) break;
            total -= x.length();
            //noinspection ResultOfMethodCallIgnored
            x.delete();
        }
    }
}
