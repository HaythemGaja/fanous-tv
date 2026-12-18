package com.nareshjagriya.tvtown;

import android.content.Context;

import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Every network request goes through here: HTTPS only, connect and read timeouts, a size limit, retries
 * with back-off on network errors and server errors, and an on-disk cache of responses so screens can show
 * saved data when the TV is offline.
 */
final class Net {

    static final int MAX_BYTES = 6 * 1024 * 1024;

    /** A failed request, with the HTTP status when there was one (0 for network errors). */
    static final class Failure extends IOException {
        final int status;

        Failure(String msg, int status) {
            super(msg);
            this.status = status;
        }
    }

    private Net() {
    }

    // ---- timeout bounds (#121) ------------------------------------------------
    // A per-call timeout is a connect budget and a per-read gap budget on
    // HttpURLConnection; 0 would mean "wait forever", so every caller value is
    // clamped to a sane TV-on-Wi-Fi range at the sink, whatever a future
    // caller passes. The total budget then bounds the whole body: without it
    // a provider that drips one byte just inside each read gap keeps a
    // refresh (and its "Refreshing…" surface) alive indefinitely.

    static final int DEFAULT_TIMEOUT_MS = 10_000;
    static final int MIN_TIMEOUT_MS = 1_000;
    static final int MAX_TIMEOUT_MS = 60_000;

    static int boundedTimeoutMs(int timeoutMs) {
        if (timeoutMs <= 0) return DEFAULT_TIMEOUT_MS;
        return Math.max(MIN_TIMEOUT_MS, Math.min(MAX_TIMEOUT_MS, timeoutMs));
    }

    /** Whole-body budget for one attempt: generous for a slow link, finite against a trickle. */
    static long totalBudgetMs(int timeoutMs) {
        return Math.min(180_000L, Math.max(30_000L, boundedTimeoutMs(timeoutMs) * 4L));
    }

    /** Retry count as run (#137): a negative count still means the one attempt, never none. */
    static int boundedRetries(int retries) { return Math.max(0, retries); }

    /**
     * Wraps a stream whose reader owns the read loop (the Xtream and playlist
     * parsers): once the total budget is spent, reads fail as a timeout —
     * the same type the socket read timeout throws, so the failure wording
     * in {@link Secrets} reads it as "took too long", never as junk data.
     * A non-positive budget means no deadline (never used for downloads).
     */
    static InputStream deadlineStream(InputStream in, long budgetMs) {
        if (in == null || budgetMs <= 0) return in;
        final long deadline = System.nanoTime() + budgetMs * 1_000_000L;
        return new FilterInputStream(in) {
            private void check() throws IOException {
                if (System.nanoTime() > deadline) throw new SocketTimeoutException("total timeout");
            }
            @Override public int read() throws IOException { check(); return super.read(); }
            @Override public int read(byte[] b) throws IOException { check(); return super.read(b); }
            @Override public int read(byte[] b, int off, int len) throws IOException {
                check();
                return super.read(b, off, len);
            }
            @Override public long skip(long n) throws IOException { check(); return super.skip(n); }
        };
    }

    /** Whether {@code type} appears anywhere in {@code t}'s cause chain (the fetchers' wording split, #121). */
    static boolean chainHas(Throwable t, Class<? extends Throwable> type) {
        for (Throwable x = t; x != null; x = x.getCause())
            if (type.isInstance(x)) return true;
        return false;
    }

    /** GET with retries. Throws Failure; 4xx responses are not retried. */
    static byte[] get(String url, @Nullable Map<String, String> headers, int timeoutMs, int retries) throws IOException {
        if (!url.startsWith("https://") && !(headers == null && Iptv.providerArt(url)))
            throw new Failure("Unsupported image or API address", 0);
        IOException last = null;
        for (int attempt = 0; attempt <= boundedRetries(retries); attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(300L * attempt);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new Failure("Interrupted", 0);
                }
            }
            try {
                return once(url, headers, timeoutMs);
            } catch (Failure f) {
                if (f.status >= 400 && f.status < 500) throw f;   // our mistake, or rate-limited: do not hammer
                last = f;
            } catch (IOException e) {
                last = e;
            }
        }
        throw last != null ? last : new Failure("Request failed", 0);
    }

    /** Redirect hops one attempt may walk: the platform default the internal follow used before #149. */
    static final int MAX_REDIRECTS = 20;

    /**
     * Where a redirect hop may go (#149, pure): the Location resolved against the
     * current address, or null when the hop must be refused. An http target is
     * allowed only between two provider-art addresses — the exception the old
     * final-URL check applied once, at the end of an internally followed chain:
     * an https API address answering with a redirect to http (and on, back to
     * https) passed that check while the request — Authorization header and
     * all — had already ridden the plaintext hop. Judged per hop here, an
     * https-to-http hop is refused unless both sides are provider art, and
     * non-http(s) targets never pass.
     */
    static String redirectTarget(String currentUrl, String location) {
        if (location == null || location.trim().isEmpty()) return null;
        try {
            java.net.URI next = java.net.URI.create(currentUrl).resolve(location.trim());
            String scheme = next.getScheme();
            if (!"https".equals(scheme) && !"http".equals(scheme)) return null;
            if ("http".equals(scheme) && !(Iptv.providerArt(currentUrl) && Iptv.providerArt(next.toString()))) return null;
            return next.toString();
        } catch (RuntimeException unreadable) { return null; }
    }

    private static byte[] once(String url, @Nullable Map<String, String> headers, int timeoutMs) throws IOException {
        int ms = boundedTimeoutMs(timeoutMs);   // #121: 0 must never mean "wait forever"
        String current = url;
        for (int hop = 0; ; hop++) {
        HttpURLConnection c = (HttpURLConnection) new URL(current).openConnection();
        c.setConnectTimeout(ms);
        c.setReadTimeout(ms);
        c.setInstanceFollowRedirects(false);   // #149: hops are judged one by one (redirectTarget), never followed blind
        c.setRequestProperty("User-Agent", "TVTownLauncher/" + BuildConfig.VERSION_NAME + " (Android TV)");
        if (headers != null) for (Map.Entry<String, String> h : headers.entrySet()) c.setRequestProperty(h.getKey(), h.getValue());
        try {
            int status = c.getResponseCode();
            if (status >= 300 && status < 400) {
                if (hop >= MAX_REDIRECTS) throw new Failure("Too many redirects", 0);
                String next = redirectTarget(current, c.getHeaderField("Location"));
                if (next == null) throw new Failure("Redirected off HTTPS", 0);
                current = next;
                continue;   // the finally below disconnects this hop first
            }
            if (status < 200 || status >= 300) throw new Failure("HTTP " + status, status);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16 * 1024];
                long deadline = System.nanoTime() + totalBudgetMs(timeoutMs) * 1_000_000L;   // #121: whole-body bound
                for (int n; (n = in.read(buf)) > 0; ) {
                    if (System.nanoTime() > deadline) throw new SocketTimeoutException("total timeout");
                    out.write(buf, 0, n);
                    if (out.size() > MAX_BYTES) throw new Failure("Response too large", 0);
                }
                return out.toByteArray();
            }
        } finally {
            c.disconnect();
        }
        }
    }

    /** True when the TV has a network connection. */
    static boolean online(android.content.Context ctx) {
        try {
            android.net.ConnectivityManager cm = ctx.getSystemService(android.net.ConnectivityManager.class);
            return cm != null && cm.getActiveNetwork() != null;
        } catch (Exception e) {
            return false;
        }
    }

    static String text(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }

    /**
     * One JSON document read whole, depth-guarded (#154): org.json parses
     * recursively, so a fetched document nesting brackets without end
     * overflowed the stack as an Error no {@code catch (Exception)} sees —
     * the #129 scan refuses it first, as a JSONException every caller\u2019s
     * existing handling already turns into its unreadable-data outcome.
     * The Xtream reader ({@link Iptv#object}) did this for its own documents;
     * TMDB, JustWatch, the weather reads and the NASA/Wikimedia picture
     * reads now share it.
     */
    static JSONObject jsonObject(String text) throws JSONException {
        if (!Backup.jsonDepthOk(text)) throw new JSONException("JSON nesting too deep");
        return new JSONObject(text);
    }

    // ---- response cache --------------------------------------------------------------------------

    /**
     * A cached GET: a fresh copy is used when younger than maxAgeMs; otherwise the network is tried, and on
     * failure a stale copy (up to staleMs old) is used rather than nothing.
     */
    static String cached(Context ctx, String url, @Nullable Map<String, String> headers, long maxAgeMs, long staleMs,
                         int timeoutMs) throws IOException {
        return cached(ctx, url, url, headers, maxAgeMs, staleMs, timeoutMs);
    }

    /** Set on a thread that wants only what is already saved (Home's first picture after a start): no network at all. */
    private static final ThreadLocal<Boolean> SAVED_ONLY = new ThreadLocal<>();

    static boolean savedOnly() {
        return Boolean.TRUE.equals(SAVED_ONLY.get());
    }

    static void savedOnly(boolean on) {
        SAVED_ONLY.set(on);
    }

    /**
     * The same, saved under `key` instead of the address: for addresses that change every day (they carry today's
     * date) but ask the same question, so yesterday's answer can still be shown while today's loads.
     */
    /**
     * One flight per cache key (#121): while one thread fetches a URL, another
     * asking for the same saved answer waits for that flight and then reads
     * the fresh cache — identical concurrent requests never open duplicate
     * connections. A failed flight frees the key, so a waiter makes its own
     * single attempt of its own (bounded by the caller's timeout/retries,
     * never a second storm on top of the first).
     */
    private static final ConcurrentHashMap<String, Object> flights = new ConcurrentHashMap<>();

    /** The work one flight runs inside the key's lock (#150): split out so the no-overlap rule is testable with latches, no network. */
    interface FlightWork<T> { T run() throws IOException; }

    /**
     * Runs {@code work} as the one flight for {@code key} (#150): a caller that waited
     * on a flight the finisher has already removed from the map takes the live flight
     * instead of running beside its successor. Before, the waiter woke on the removed
     * flight while a third caller started a fresh one — two fetches for one key ran
     * together, into the same cache ".tmp" file. The re-check inside the lock is what
     * serializes them: a superseded waiter loops onto the live flight and runs its
     * work only inside that flight's lock, after its holder.
     */
    static <T> T singleFlight(String key, FlightWork<T> work) throws IOException {
        while (true) {
            Object flight = flights.computeIfAbsent(key, k -> new Object());
            synchronized (flight) {
                if (flights.get(key) != flight) continue;
                try {
                    return work.run();
                } finally {
                    flights.remove(key, flight);
                }
            }
        }
    }

    static String cached(Context ctx, String key, String url, @Nullable Map<String, String> headers, long maxAgeMs,
                         long staleMs, int timeoutMs) throws IOException {
        return singleFlight(key, () -> cachedLocked(ctx, key, url, headers, maxAgeMs, staleMs, timeoutMs));
    }

    /**
     * A cache entry's age (#129): a backward clock jump makes the raw age
     * negative, which read as "fresh" forever and froze the cached answer.
     * Negative now counts as {@code maxAgeMs} — stale enough to refetch, fresh
     * enough that the saved copy still stands by as the fallback. Pure.
     */
    static long cacheAge(long nowMs, long mtimeMs, long maxAgeMs) {
        long age = nowMs - mtimeMs;
        return age < 0 ? Math.max(maxAgeMs, 0) : age;
    }

    private static String cachedLocked(Context ctx, String key, String url, @Nullable Map<String, String> headers, long maxAgeMs,
                         long staleMs, int timeoutMs) throws IOException {
        File f = cacheFile(ctx, key);
        long age = f.exists() ? cacheAge(System.currentTimeMillis(), f.lastModified(), maxAgeMs) : Long.MAX_VALUE;
        if (age < maxAgeMs || savedOnly() && age < staleMs) {
            String hit = read(f);
            if (hit != null) return hit;
        }
        if (savedOnly()) throw new Failure("Not saved", 0);
        boolean spare = age < staleMs;   // an older copy is at hand: one quick try, not three slow ones
        try {
            byte[] b = get(url, headers, spare ? Math.min(timeoutMs, 4000) : timeoutMs, spare ? 0 : 2);
            write(f, b);
            return text(b);
        } catch (IOException e) {
            if (spare) {
                String stale = read(f);
                if (stale != null) return stale;
            }
            throw e;
        }
    }

    private static File cacheFile(Context ctx, String url) {
        File dir = new File(ctx.getCacheDir(), "http");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return new File(dir, sha1(url));
    }

    @Nullable
    private static String read(File f) {
        try {
            return text(java.nio.file.Files.readAllBytes(f.toPath()));
        } catch (IOException e) {
            return null;
        }
    }

    /** Cap for the whole response cache: it is saved data, never the only copy (#119). */
    static final long CACHE_CAP = 16L * 1024 * 1024;

    private static void write(File f, byte[] b) {
        File tmp = new File(f.getPath() + ".tmp");
        try (OutputStream o = new FileOutputStream(tmp)) {
            o.write(b);
        } catch (IOException | RuntimeException e) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();   // a full disk must not strand half-written siblings (#119)
            return;
        }
        if (!tmp.renameTo(f)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return;
        }
        trimCache(f.getParentFile());
    }

    /**
     * Keeps the response cache bounded (#119): orphaned {@code .tmp}
     * siblings go first, then the least recently used files until the cache
     * is back under its cap. Package-private so the eviction is testable on
     * a plain folder; one such trim runs per cached response, which is
     * network-paced, never per draw.
     */
    static void trimCache(File dir) {
        if (dir == null) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        long total = 0;
        for (File x : files) {
            if (x.getName().endsWith(".tmp")) {
                //noinspection ResultOfMethodCallIgnored
                x.delete();
            } else total += x.length();
        }
        if (total <= CACHE_CAP) return;
        java.util.Arrays.sort(files, java.util.Comparator.comparingLong(File::lastModified));
        for (File x : files) {
            if (total <= CACHE_CAP * 0.8) break;
            if (x.getName().endsWith(".tmp") || !x.exists()) continue;
            total -= x.length();
            //noinspection ResultOfMethodCallIgnored
            x.delete();
        }
    }

    static String sha1(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format(Locale.ROOT, "%02x", x));   // #171: hex keys are ASCII by construction, never the default locale's digits
            return b.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }
}
