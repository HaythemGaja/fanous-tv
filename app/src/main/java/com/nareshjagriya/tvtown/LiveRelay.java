package com.nareshjagriya.tvtown;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;

/**
 * Local timeshift relay for live TV (#40): ONE upstream provider connection,
 * fetched once, appended to a bounded on-disk byte window, and re-served to
 * the player over loopback. Pausing the player stops it reading; the relay
 * keeps recording, so resume continues from the buffered bytes — no second
 * provider connection ever opens, and the StreamOwnership claim that
 * surrounds this relay stays the single-connection guarantee.
 *
 * <p>Seek support is byte-range based over the window (with TS-sync alignment
 * for fresh starts). HLS sources are relayed too (#52): the upstream thread
 * walks the playlist and appends its TS segments in order, one fetch at a
 * time. Encrypted or fMP4 playlists cannot be relayed that way; those fail
 * open with a redirect to the direct provider URL, as does any failure that
 * happens before the first byte is recorded (#61): response headers are held
 * until a byte exists, so a player never sees a 200 followed by silence or an
 * empty EOF. Every failure here degrades to "unavailable", never a dead
 * screen: acquisition falls back to the direct URL.
 *
 * <p>Credential URLs live only in memory (the upstream opener) and are never
 * logged. The relay token guards the loopback port against other local apps.
 */
final class LiveRelay implements Closeable {
    interface Opener { InputStream open() throws IOException; }
    /** One whole-document fetch (an HLS playlist or segment) for the HLS mode below. */
    interface Fetcher {
        byte[] fetch(String url) throws IOException;
        /**
         * The URL the last fetch actually landed on, after redirects (#61): segments in a
         * redirected playlist resolve against the final URL the panel served, not the
         * address that was asked for, or tokenized panels hand back wrong-host 404s.
         */
        default String resolvedUrl(String requested) { return requested; }
    }

    /** The status line a channel carries once the relay has failed and direct play took over (#61). */
    static final String UNAVAILABLE = "Live buffering is not available for this channel.";

    /** The status line when the relay could not be promised a window the disk can hold (#119). */
    static final String NO_SPACE = "Live buffering ran out of space on this TV.";

    private static final int CHUNK = 64 * 1024;
    private static final long LIVE_MARGIN = 4L * 1024 * 1024;
    /** Whole-document budget for one HLS playlist/segment fetch (#121): the 30 s read gap alone would let a trickle hold the relay open. */
    static final long FETCH_TOTAL_MS = 180_000L;

    private final LiveByteWindow window;
    private final LiveIndex index = new LiveIndex();
    private final Opener opener;
    private final String hlsUrl;       // non-null in HLS mode (#52): the upstream playlist URL
    private final String directUrl;    // where a player is sent when the relay cannot serve (#61): the provider URL
    private final Fetcher fetcher;     // HLS mode only
    private volatile boolean redirectDirect;   // HLS unsupported: send the player to the direct URL
    private final String token;
    private final Object lock = new Object();
    private volatile boolean stopped;
    private volatile boolean upstreamDone;
    private volatile boolean failed;
    private volatile String failureText = "";
    private volatile long clientOffset = -1;      // byte offset of the newest player connection
    private volatile long generation;             // newest serving connection's stamp (#90); incremented under lock
    private ServerSocket server;
    private Thread upstreamThread, acceptThread;
    private int port = -1;

    /** Plain-stream mode: one upstream connection copied into the window as it arrives. */
    LiveRelay(File directory, int capacityBytes, Opener opener) throws IOException {
        this(directory, capacityBytes, opener, null, null, null);
    }

    /** Plain-stream mode that knows the provider URL, so a failure before any byte can redirect to it (#61). */
    LiveRelay(File directory, int capacityBytes, Opener opener, String directUrl) throws IOException {
        this(directory, capacityBytes, opener, null, null, directUrl);
    }

    /** HLS mode (#52): the upstream thread walks the playlist and appends its segments, one fetch at a time. */
    LiveRelay(File directory, int capacityBytes, String hlsUrl, Fetcher fetcher) throws IOException {
        this(directory, capacityBytes, null, hlsUrl, fetcher, hlsUrl);
    }

    private LiveRelay(File directory, int capacityBytes, Opener opener, String hlsUrl, Fetcher fetcher, String directUrl) throws IOException {
        if (hlsUrl == null && opener == null) throw new IllegalArgumentException("Missing upstream");
        if (hlsUrl != null && fetcher == null) throw new IllegalArgumentException("Missing upstream fetcher");
        this.opener = opener;
        this.hlsUrl = hlsUrl;
        this.fetcher = fetcher;
        this.directUrl = directUrl;
        this.window = new LiveByteWindow(directory, capacityBytes);
        byte[] raw = new byte[12];
        new SecureRandom().nextBytes(raw);
        StringBuilder s = new StringBuilder();
        for (byte b : raw) s.append(String.format(Locale.ROOT, "%02x", b));   // #171: the token is compared as a path string — ASCII hex in every locale
        token = s.toString();
    }

    /** Starts listening and the single upstream fetch. */
    void start() throws IOException {
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress("127.0.0.1", 0), 8);
        port = server.getLocalPort();
        acceptThread = new Thread(this::acceptLoop, "live-relay-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        upstreamThread = new Thread(hlsUrl != null ? this::hlsLoop : this::upstreamLoop, "live-relay-upstream");
        upstreamThread.setDaemon(true);
        upstreamThread.start();
    }

    String url() { return "http://127.0.0.1:" + port + "/" + token + "/stream"; }
    String urlFrom(long offset) { return url() + "?from=" + offset; }
    boolean failed() { return failed; }
    String failureText() { return failureText; }
    boolean hls() { return hlsUrl != null; }
    /** True when this HLS source cannot be relayed and players are sent to the direct URL. */
    boolean redirectDirect() { return redirectDirect; }
    /** The provider URL a player is redirected to when the relay has nothing to serve (#61). */
    String directUrl() { return directUrl; }

    long edgeOffset() { return window.end(); }
    long windowStart() { return window.start(); }
    long servedOffset() { return clientOffset; }
    long behindLiveMs() { return index.behindMs(window.end(), Math.max(window.start(), clientOffset)); }
    /** The playing line's window reading (#89): span, playhead and expiry, or null before the first byte. */
    LiveScrub.Snapshot scrubSnapshot() { return LiveScrub.relaySnapshot(index, window, clientOffset); }
    /** The byte offset a wall-clock scrub target lands on, clamped to the retained window (#89). */
    long offsetAtWall(long targetWallMs) {
        return LiveScrub.offsetAtWall(index, targetWallMs, window.start(), window.end());
    }
    boolean buffering() { return !stopped && !failed; }

    @Override public void close() {
        stopped = true;
        synchronized (lock) { lock.notifyAll(); }
        try { if (server != null) server.close(); } catch (IOException ignored) { }
        try { window.close(); } catch (IOException ignored) { }
    }

    private void fail(String text) {
        failed = true;
        failureText = text;
        synchronized (lock) { lock.notifyAll(); }
    }

    // ---- what the upstream actually said (#122) --------------------------------------------
    // The production openers throw Net.Failure carrying the upstream HTTP
    // status, so a relay refusal names its cause instead of flattening every
    // upstream failure into UNAVAILABLE. An unnamed failure keeps the old
    // generic line exactly (existing pins stand).
    private volatile PlaybackError upstreamFailure;

    /** The classified upstream failure behind {@link #failureText}, or null when it named none. */
    PlaybackError upstreamFailure() { return upstreamFailure; }

    private void failUpstream(Throwable t) {
        PlaybackError failure = PlaybackError.fromThrowable(t);
        if (failure.known()) {
            upstreamFailure = failure;
            fail("Live buffering is not available for this channel: " + failure.detail() + ".");
        } else {
            fail(UNAVAILABLE);
        }
    }

    private void upstreamLoop() {
        try (InputStream in = opener.open()) {
            if (in == null) { fail(UNAVAILABLE); return; }
            byte[] buf = new byte[CHUNK];
            int n;
            while (!stopped && (n = in.read(buf)) >= 0) {
                if (n == 0) continue;
                if (!record(buf, 0, n)) return;
            }
            if (!stopped) {
                try { window.finish(); } catch (IOException ignored) { }
                upstreamDone = true;
                synchronized (lock) { lock.notifyAll(); }
            }
        } catch (IOException | RuntimeException e) {
            upstreamDone = true;
            if (!stopped) failUpstream(e);   // #122: name the upstream cause when it named one
        }
    }

    /** Appends bytes to the window and wakes serving clients. False when storage failed (already reported). */
    private boolean record(byte[] buf, int offset, int length) {
        try {
            window.append(buf, offset, length);
        } catch (IOException storage) {
            fail(NO_SPACE);
            return false;
        }
        index.add(window.end(), System.currentTimeMillis());
        synchronized (lock) { lock.notifyAll(); }
        return true;
    }

    /** This HLS source cannot be relayed (encrypted, fMP4, unparsable): fail open to a direct play. */
    private void unsupported(String text) {
        redirectDirect = true;
        fail(text);
    }

    private void sleepPoll(long ms) {
        synchronized (lock) {
            try { lock.wait(ms); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        }
    }

    /**
     * HLS upstream (#52): walk the playlist on this one thread — a master
     * playlist hands over to its first variant, then each new segment is
     * fetched in order and appended to the same window, so pausing the player
     * keeps recording exactly as a plain TS stream does and only ever one
     * upstream request is in flight. A fresh start joins near the live edge
     * (the newest segments), never minutes behind it.
     */
    private void hlsLoop() {
        String mediaUrl = hlsUrl;
        long lastSeq = -1;
        boolean started = false;
        int failures = 0;
        int masterHops = 0;   // consecutive master handovers with no media playlist between (#135)
        int emptyPolls = 0;   // consecutive playlists with no segments at all (#61)
        int stallPolls = 0;   // consecutive playlists with nothing new (#61)
        try {
            while (!stopped) {
                String text;
                try {
                    text = new String(fetcher.fetch(mediaUrl), StandardCharsets.UTF_8);
                } catch (IOException fetch) {
                    // A hiccup is not a dead channel: poll again, give up only after a run of them.
                    if (++failures >= 5) { failUpstream(fetch); return; }   // #122
                    sleepPoll(1_200);
                    continue;
                }
                failures = 0;
                if (!HlsPlaylist.isPlaylist(text)) { unsupported(UNAVAILABLE); return; }
                // Segments resolve against the URL the panel finally served, after any redirect (#61).
                HlsPlaylist.Parsed parsed = HlsPlaylist.parse(text, fetcher.resolvedUrl(mediaUrl));
                if (parsed.master) {
                    // #135: the self-reference guard alone missed a two-playlist cycle (A's master
                    // lists B, B's master lists A): the handover looped at fetch pace forever,
                    // never recording a byte, never failing open, and stranding every serve
                    // thread waiting for a first byte that could not come. Bound the hops: a
                    // real walk reaches a media playlist in one or two; four in a row with no
                    // media between them is a broken panel, so fail open to direct play.
                    if (parsed.variantUri == null || parsed.variantUri.equals(mediaUrl) || ++masterHops > 4) {
                        unsupported(UNAVAILABLE);
                        return;
                    }
                    mediaUrl = parsed.variantUri;
                    continue;
                }
                masterHops = 0;   // a media playlist: the walk arrived (#135)
                if (parsed.encrypted) { unsupported("Live buffering is not available for encrypted streams."); return; }
                if (parsed.hasMap) { unsupported("Live buffering is not available for this stream format."); return; }
                if (parsed.segments.isEmpty() && !parsed.endList) {
                    // A playlist that never lists a segment (junk shape, empty panel list):
                    // fail open after a bounded run instead of polling forever serving nothing.
                    if (++emptyPolls >= 6) { fail(UNAVAILABLE); return; }
                    sleepPoll(HlsPlaylist.pollMs(parsed.targetDuration));
                    continue;
                }
                emptyPolls = 0;
                java.util.List<HlsPlaylist.Segment> fresh = new java.util.ArrayList<>();
                for (HlsPlaylist.Segment s : parsed.segments) if (s.sequence > lastSeq) fresh.add(s);
                if (fresh.isEmpty() && !parsed.segments.isEmpty()) {
                    // Nothing new: the panel restarted its sequence numbers (the numbers went
                    // backwards) or the playlist simply stopped advancing. Either way, rejoin
                    // at the live edge after a bounded stall instead of starving the player.
                    long newest = parsed.segments.get(parsed.segments.size() - 1).sequence;
                    if (newest < lastSeq || ++stallPolls >= 3) {
                        stallPolls = 0;
                        fresh = lastTwo(parsed.segments);
                        started = false;   // the edge join below trims to the newest segments
                    }
                } else {
                    stallPolls = 0;
                }
                if (!started && fresh.size() > 2) fresh = fresh.subList(fresh.size() - 2, fresh.size());
                for (HlsPlaylist.Segment s : fresh) {
                    if (stopped) return;
                    byte[] bytes = fetchSegment(s);
                    if (bytes == null) {
                        if (!stopped) failUpstream(lastSegmentFailure);   // #122 (generic when unnamed)
                        return;
                    }
                    if (!record(bytes, 0, bytes.length)) return;
                    lastSeq = s.sequence;
                }
                started = true;
                if (parsed.endList) {
                    try { window.finish(); } catch (IOException ignored) { }
                    upstreamDone = true;
                    synchronized (lock) { lock.notifyAll(); }
                    return;
                }
                sleepPoll(HlsPlaylist.pollMs(parsed.targetDuration));
            }
        } catch (RuntimeException e) {
            if (!stopped) fail(UNAVAILABLE);
        }
    }

    private static java.util.List<HlsPlaylist.Segment> lastTwo(java.util.List<HlsPlaylist.Segment> segments) {
        int from = Math.max(0, segments.size() - 2);
        return new java.util.ArrayList<>(segments.subList(from, segments.size()));
    }

    /**
     * One segment, fetched whole and sliced to its byte range when the playlist
     * carries one (#61). Three attempts at most, paced — a transient panel error
     * used to kill the relay on the first failure, before a single byte was served.
     */
    /** The last segment fetch failure (#122: kept so the relay can name its cause). */
    private volatile Throwable lastSegmentFailure;

    /**
     * Whether the byte range {@code [offset, offset+length)} fits inside a body of
     * {@code bodyLength} bytes, pure (#135). The old end-sum check overflowed on a hostile
     * playlist (offset near {@code Long.MAX_VALUE} plus a positive length wraps negative
     * and slipped past {@code end > body.length}), after which the truncated {@code (int)}
     * casts sliced garbage or threw outside the fetch failure path. Subtracting the length
     * from the body size instead can never overflow: both stay in range here.
     */
    static boolean rangeFits(long offset, long length, long bodyLength) {
        return offset >= 0 && length >= 0 && length <= bodyLength && offset <= bodyLength - length;
    }

    private byte[] fetchSegment(HlsPlaylist.Segment segment) {
        for (int attempt = 1; attempt <= 3; attempt++) {
            if (stopped) return null;
            try {
                byte[] body = fetcher.fetch(segment.uri);
                if (body == null || body.length == 0) throw new IOException("empty segment");
                if (segment.byteLength >= 0) {
                    if (!rangeFits(segment.byteOffset, segment.byteLength, body.length)) throw new IOException("byte range beyond segment body");
                    byte[] slice = new byte[(int) segment.byteLength];
                    System.arraycopy(body, (int) segment.byteOffset, slice, 0, slice.length);
                    return slice;
                }
                return body;
            } catch (IOException segmentFetch) {
                lastSegmentFailure = segmentFetch;   // #122
                if (attempt >= 3 || stopped) return null;
                sleepPoll(800);
            }
        }
        return null;
    }

    private void acceptLoop() {
        while (!stopped) {
            try {
                Socket client = server.accept();
                Thread t = new Thread(() -> serve(client), "live-relay-client");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (stopped) return;
            }
        }
    }

    private void serve(Socket socket) {
        try (Socket s = socket) {
            s.setSoTimeout(120_000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            String request = readLine(in);
            if (request == null) return;
            String path = request.split(" ").length > 1 ? request.split(" ")[1] : "";
            boolean headOnly = request.startsWith("HEAD ");
            long rangeStart = -1, rangeEnd = -1;
            String header;
            while ((header = readLine(in)) != null && !header.isEmpty()) {
                String lower = header.toLowerCase(Locale.ROOT);
                if (lower.startsWith("range: bytes=")) {
                    String spec = header.substring(header.indexOf('=') + 1).trim();
                    int dash = spec.indexOf('-');
                    try {
                        if (dash > 0) rangeStart = Long.parseLong(spec.substring(0, dash));
                        // #152: a suffix range ("bytes=-500", dash 0) takes no end here — it used to
                        // stop the serve at byte 501. What the relay cannot honour is ignored whole,
                        // and the stream below fails open to a plain 200.
                        if (dash > 0 && dash + 1 < spec.length()) rangeEnd = Long.parseLong(spec.substring(dash + 1));
                        if (rangeStart >= 0 && rangeEnd >= 0 && rangeEnd < rangeStart) { rangeStart = rangeEnd = -1; }   // #152: a reversed range ("500-300") answered an empty 206
                    } catch (NumberFormatException ignored) { rangeStart = rangeEnd = -1; }
                }
            }
            if (!path.contains("/" + token + "/stream")) {
                writeHead(s, "404 Not Found", 0, null, null);
                return;
            }
            if (redirectDirect && directUrl != null) {
                // Unsupported HLS (#52): fail open — send the player to the provider URL itself,
                // which is exactly where it would have played without a relay.
                writeRedirect(s, directUrl);
                return;
            }
            long requested = parseFrom(path);
            // #90: a scrub/jump reloads the engine from ?from=, and that target wins over
            // the player's Range header. Players commonly open a stream with
            // "Range: bytes=0-", which used to override the scrub target and land every
            // scrub at the oldest edge. On a ?from= request the Range header is ignored
            // entirely (start and end); the #61 bounded-range 206 below still applies to
            // requests without ?from=. The newest connection takes the generation stamp:
            // after a scrub reload the old connection may still be closing, and only the
            // newest loop may ever report clientOffset (#90).
            final long gen;
            synchronized (lock) { gen = ++generation; }
            // No headers until there is a byte to serve (#61). The player used to get a
            // 200 immediately and then silence while the playlist and first segments were
            // fetched; libVLC (800 ms network caching) gave up opening the MRL in that
            // silence — the .30 "live tv does not work". Waiting here keeps the player in
            // its opening read, and if the upstream fails first the wait ends in a redirect
            // to the direct URL instead of a 200 followed by an empty EOF. The upstream
            // fetch has already ended by then (it is what failed), so the one-connection
            // rule still holds: the relay's fetch is over before the player's begins.
            // #90: the provisional wait takes the same precedence as the serve below —
            // ?from= wins over Range; the live edge waits only for the first byte.
            long provisional = requested >= 0 && requested != Long.MAX_VALUE ? requested
                    : requested == Long.MAX_VALUE ? window.start()
                    : rangeStart >= 0 ? rangeStart : window.start();
            synchronized (lock) {
                while (!stopped && !failed && !upstreamDone && window.end() <= provisional) {
                    lock.wait(250);
                }
            }
            if (stopped) return;
            if (window.end() <= provisional && (failed || upstreamDone)) {
                // Nothing was ever recorded for this client: fail open, never a fake 200.
                if (directUrl != null) writeRedirect(s, directUrl);
                return;
            }
            long startAt;
            // #90: ?from= wins over Range (see above); without ?from= the Range start
            // rules exactly as before.
            if (requested == Long.MAX_VALUE) startAt = Math.max(window.start(), window.end() - LIVE_MARGIN);
            else if (requested >= 0) startAt = requested;
            else if (rangeStart >= 0) startAt = rangeStart;
            else startAt = window.start();
            startAt = alignForward(startAt);
            // #153: a bounded range the retained window cannot honour — its end before
            // the aligned start (the bytes were evicted, or alignment stepped past the
            // end) — answered 206 with a Content-Range ending before it starts and no
            // body. Ignored whole like the #152 shapes: the plain 200 stream below.
            if (requested < 0 && rangeStart >= 0 && rangeEnd >= 0 && startAt > rangeEnd) {
                rangeStart = rangeEnd = -1;
                startAt = alignForward(window.start());
            }
            // Only a bounded range earns a 206 (#61): an open-ended "bytes=N-" (what players
            // send when opening a live stream) answered with Content-Range ending at today's
            // edge made players stop at that promised end while the relay streamed on past it.
            // Open-ended ranges get a plain 200 from the requested offset, close-delimited.
            // A ?from= request is a scrub reload, never a bounded range: its Range header
            // is ignored, so it always streams close-delimited from the from-offset (#90).
            boolean partial = requested < 0 && rangeStart >= 0 && rangeEnd >= 0;
            long stopAt = requested < 0 && rangeEnd >= 0
                    ? (rangeEnd == Long.MAX_VALUE ? Long.MAX_VALUE : rangeEnd + 1) : Long.MAX_VALUE;   // #152: saturated — MAX+1 wrapped negative and the loop never ran
            long partialEnd = rangeEnd >= 0 ? rangeEnd : Math.max(startAt, window.end() - 1);
            writeHead(s, partial ? "206 Partial Content" : "200 OK", -1, partial ? startAt : null, partial ? partialEnd : null);
            if (headOnly) return;
            OutputStream out = new BufferedOutputStream(s.getOutputStream());
            long pos = startAt;
            byte[] buf = new byte[CHUNK];
            while (!stopped && pos < stopAt) {
                int want = (int) Math.min(buf.length, stopAt - pos);
                int got;
                synchronized (lock) {
                    while (!stopped && !failed && !upstreamDone && pos >= window.end()) {
                        lock.wait(1000);
                    }
                    if (stopped) return;
                    if (pos < window.start()) { pos = window.start(); }   // evicted under us: resync at window start
                    if (pos >= window.end()) return;   // upstream finished (or failed): EOF to the player
                    got = window.read(pos, buf, 0, Math.min(want, (int) Math.min(Integer.MAX_VALUE, window.end() - pos)));
                }
                if (got < 0) return;
                if (got == 0) { Thread.sleep(50); continue; }
                out.write(buf, 0, got);
                out.flush();
                pos += got;
                // #90: only the newest connection reports position. An older loop (the
                // pre-scrub connection, not yet closed) serves its bytes but never
                // overwrites clientOffset with its stale place.
                if (gen == generation) clientOffset = pos;
            }
        } catch (IOException | InterruptedException ignored) {
            // player went away / relay stopping
        } catch (RuntimeException ignored) {
            // one bad client must never kill the relay
        }
    }

    /** Aligns a fresh start to a TS sync pattern (0x47 every 188) when the bytes allow. */
    private long alignForward(long offset) {
        long start = Math.max(window.start(), offset);
        if (start >= window.end()) return start;
        byte[] probe = new byte[188 * 3];
        try {
            int n = window.read(start, probe, 0, probe.length);
            if (n < 188 * 2) return start;
            for (int i = 0; i + 376 < n; i++) {
                if (probe[i] == 0x47 && probe[i + 188] == 0x47 && probe[i + 376] == 0x47) return start + i;
            }
        } catch (IOException ignored) { }
        return start;
    }

    /** "?from=edge" → Long.MAX_VALUE; "?from=<n>" → n; absent → -1 (window start). */
    private static long parseFrom(String path) {
        int q = path.indexOf("?from=");
        if (q < 0) return -1;
        String v = path.substring(q + 6);
        int amp = v.indexOf('&');
        if (amp >= 0) v = v.substring(0, amp);
        if (v.equals("edge")) return Long.MAX_VALUE;
        try { return Long.parseLong(v); } catch (NumberFormatException e) { return -1; }
    }

    private static String readLine(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        for (int c; (c = in.read()) >= 0; ) {
            if (c == '\n') return b.toString("UTF-8").replaceAll("\r$", "");
            if (b.size() > 8192) throw new IOException("header too long");
            b.write(c);
        }
        return b.size() == 0 ? null : b.toString("UTF-8");
    }

    private static void writeHead(Socket s, String status, long length, Long contentRangeStart, Long contentRangeEnd) throws IOException {
        StringBuilder head = new StringBuilder("HTTP/1.1 ").append(status).append("\r\n");
        head.append("Content-Type: video/mp2t\r\nAccept-Ranges: bytes\r\nConnection: close\r\nCache-Control: no-store\r\n");
        // A complete byte-range (the total is genuinely unknowable on live: "*").
        if (contentRangeStart != null)
            head.append("Content-Range: bytes ").append(contentRangeStart).append("-")
                    .append(contentRangeEnd == null ? contentRangeStart : contentRangeEnd).append("/*\r\n");
        if (length >= 0) head.append("Content-Length: ").append(length).append("\r\n");
        head.append("\r\n");
        s.getOutputStream().write(head.toString().getBytes(StandardCharsets.UTF_8));
        s.getOutputStream().flush();
    }

    private static void writeRedirect(Socket s, String location) throws IOException {
        String target = location.replace("\r", "%0D").replace("\n", "%0A");
        String head = "HTTP/1.1 302 Found\r\nLocation: " + target
                + "\r\nContent-Length: 0\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n";
        s.getOutputStream().write(head.getBytes(StandardCharsets.UTF_8));
        s.getOutputStream().flush();
    }

    /** Production fetcher for HLS mode: one whole document per call, credentials never logged. */
    static Fetcher httpFetcher() {
        return new Fetcher() {
            private volatile String lastFinal;

            @Override public byte[] fetch(String url) throws IOException {
                HttpURLConnection c = (HttpURLConnection) URI.create(url).toURL().openConnection();
                c.setInstanceFollowRedirects(true);
                c.setUseCaches(false);
                c.setConnectTimeout(12_000);
                c.setReadTimeout(30_000);
                c.setRequestProperty("User-Agent", "Fanous TV");
                int status = c.getResponseCode();
                if (status != 200) {
                    c.disconnect();
                    throw new Net.Failure("upstream HTTP " + status, status);   // #122: carry the status for the classifier
                }
                lastFinal = c.getURL().toString();   // after redirects: the base segments resolve against (#61)
                try (InputStream in = c.getInputStream()) {
                    java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[CHUNK];
                    long deadline = System.nanoTime() + FETCH_TOTAL_MS * 1_000_000L;   // #121
                    int n;
                    while ((n = in.read(buf)) >= 0) {
                        if (System.nanoTime() > deadline) throw new SocketTimeoutException("total timeout");
                        if (all.size() + n > 64 * 1024 * 1024) throw new IOException("upstream document too large");
                        all.write(buf, 0, n);
                    }
                    return all.toByteArray();
                }
            }

            @Override public String resolvedUrl(String requested) {
                String landed = lastFinal;
                return landed != null ? landed : requested;
            }
        };
    }

    /** Production opener: plain HTTP(S) GET following redirects, credentials never logged. */
    static Opener httpOpener(String upstreamUrl) {
        return () -> {
            HttpURLConnection c = (HttpURLConnection) URI.create(upstreamUrl).toURL().openConnection();
            c.setInstanceFollowRedirects(true);
            c.setUseCaches(false);
            c.setConnectTimeout(12_000);
            c.setReadTimeout(30_000);
            c.setRequestProperty("User-Agent", "Fanous TV");
            int status = c.getResponseCode();
            if (status != 200) {
                c.disconnect();
                throw new Net.Failure("upstream HTTP " + status, status);   // #122: carry the status for the classifier
            }
            return c.getInputStream();
        };
    }

    /** HLS playlist URLs (the relay walks these segment by segment; see {@link #hlsLoop}). */
    static boolean isHls(String url) {
        if (url == null) return false;
        String clean = url;
        int q = clean.indexOf('?');
        if (q >= 0) clean = clean.substring(0, q);
        return clean.toLowerCase(Locale.ROOT).endsWith(".m3u8");
    }
}
