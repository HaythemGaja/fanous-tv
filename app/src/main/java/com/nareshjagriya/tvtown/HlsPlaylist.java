package com.nareshjagriya.tvtown;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure HLS playlist reading for the live timeshift relay (#52). The relay fetches
 * a provider's media playlist itself — one upstream request at a time, exactly
 * the connections a direct HLS player would make, never two at once — and
 * appends the TS segments to the same bounded byte window a plain TS stream
 * uses. Only plain segment playlists can be relayed this way: an encrypted
 * playlist, an fMP4 map, or anything unparsable is reported unsupported and
 * the player falls back to playing the provider URL direct, as it always did.
 */
final class HlsPlaylist {

    /** Most segments one parse collects (#154): a live playlist lists a handful; past this the tail is not relayed (sequence numbers still advance, so the kept head stays correctly numbered). */
    static final int MAX_SEGMENTS = 100_000;

    static final class Segment {
        final long sequence;
        final String uri;        // absolute, resolved against the playlist URL
        final double duration;   // seconds (#EXTINF), 0 when absent
        final long byteLength;   // #EXT-X-BYTERANGE length, -1 when the whole document is the segment
        final long byteOffset;   // #EXT-X-BYTERANGE offset into that document, -1 likewise

        Segment(long sequence, String uri, double duration) {
            this(sequence, uri, duration, -1, -1);
        }

        Segment(long sequence, String uri, double duration, long byteLength, long byteOffset) {
            this.sequence = sequence;
            this.uri = uri;
            this.duration = duration;
            this.byteLength = byteLength;
            this.byteOffset = byteOffset;
        }
    }

    static final class Parsed {
        boolean master;          // carried variant streams instead of segments
        String variantUri;       // first variant of a master playlist, absolute
        boolean encrypted;       // EXT-X-KEY with a real method: cannot relay
        boolean hasMap;          // EXT-X-MAP (fMP4 init segment): cannot relay as TS
        boolean endList;         // EXT-X-ENDLIST: a finished playlist, not live
        double targetDuration;   // seconds, 0 when absent
        long mediaSequence;      // EXT-X-MEDIA-SEQUENCE base of segments
        final List<Segment> segments = new ArrayList<>();
    }

    private HlsPlaylist() { }

    /** Parses one playlist document. Never throws: junk parses as an empty playlist. */
    static Parsed parse(String text, String baseUrl) {
        Parsed out = new Parsed();
        if (text == null) return out;
        if (text.startsWith("\uFEFF")) text = text.substring(1);   // a BOM must not hide the header (#61)
        // A playlist document starts #EXTM3U; anything else (an error page, a
        // segment fetched by mistake) parses as nothing, never as segments.
        // #154: lines are walked in place. Splitting the document first built an
        // array of every line twice (this scan and the walk below), so one
        // 64 MB document of tiny lines (the fetcher's cap) allocated hundreds
        // of MB before any bound could bite — OOM on the relay thread, with
        // nothing ever failing open. trim() below eats a CR exactly as before.
        boolean header = false;
        for (int at = 0; at < text.length(); ) {
            int nl = text.indexOf('\n', at);
            String first = text.substring(at, nl >= 0 ? nl : text.length()).trim();
            at = nl >= 0 ? nl + 1 : text.length();
            if (first.isEmpty()) continue;
            header = first.startsWith("#EXTM3U");
            break;
        }
        if (!header) return out;
        URI base = null;
        try { base = baseUrl == null ? null : URI.create(baseUrl); } catch (IllegalArgumentException ignored) { }
        long sequence = -1;      // becomes mediaSequence once known; segments collect with offsets first
        double pendingDuration = 0;
        boolean expectVariant = false;
        long pendingByteLength = -1, pendingByteOffset = -1;   // #EXT-X-BYTERANGE for the next segment
        String rangeUri = null;                                 // document the running byte range continues in
        long rangeEnd = 0;
        int pos = 0;
        while (pos <= text.length()) {
            int nl = text.indexOf('\n', pos);
            String line = text.substring(pos, nl >= 0 ? nl : text.length()).trim();
            pos = nl >= 0 ? nl + 1 : text.length() + 1;
            if (line.isEmpty()) continue;
            if (line.startsWith("#EXT-X-STREAM-INF")) { out.master = true; expectVariant = true; continue; }
            if (line.startsWith("#EXT-X-KEY")) {
                String method = attribute(line, "METHOD");
                if (method != null && !method.equalsIgnoreCase("NONE")) out.encrypted = true;
                continue;
            }
            if (line.startsWith("#EXT-X-MAP")) { out.hasMap = true; continue; }
            if (line.startsWith("#EXT-X-ENDLIST")) { out.endList = true; continue; }
            if (line.startsWith("#EXT-X-TARGETDURATION")) {
                try { out.targetDuration = decimalDouble(line.substring(line.indexOf(':') + 1).trim()); }
                catch (RuntimeException ignored) { }
                continue;
            }
            if (line.startsWith("#EXT-X-MEDIA-SEQUENCE")) {
                try { out.mediaSequence = decimalLong(line.substring(line.indexOf(':') + 1).trim()); sequence = satAdd(out.mediaSequence, out.segments.size()); }   // #134: the base counts the first segment, already collected or not (#140: saturated — a base at the long ceiling wrapped the counter negative; #146: a negative base numbered segments below the relay's start, so nothing was ever fresh and the edge re-appended; #170: a signed/Unicode base refuses here instead, which numbers a lone tag's segments from 0 exactly as the floor did)
                catch (RuntimeException ignored) { }
                continue;
            }
            if (line.startsWith("#EXT-X-BYTERANGE")) {
                try {
                    String v = line.substring(line.indexOf(':') + 1).trim();
                    int at = v.indexOf('@');
                    pendingByteLength = decimalLong((at >= 0 ? v.substring(0, at) : v).trim());
                    pendingByteOffset = at >= 0 ? decimalOffset(v.substring(at + 1).trim()) : -1;   // #54: a negative offset parses here and reads as no offset (continuation) below; #170 gates its digits ASCII the same way
                } catch (RuntimeException ignored) { pendingByteLength = -1; pendingByteOffset = -1; }
                continue;
            }
            if (line.startsWith("#EXTINF")) {
                try {
                    String v = line.substring("#EXTINF".length()).replaceFirst("^[: ]+", "");
                    int comma = v.indexOf(',');
                    pendingDuration = decimalDouble((comma >= 0 ? v.substring(0, comma) : v).trim());
                } catch (RuntimeException ignored) { pendingDuration = 0; }
                continue;
            }
            if (line.startsWith("#")) continue;
            String resolved = resolve(base, line);
            if (expectVariant) {
                expectVariant = false;
                if (out.variantUri == null) out.variantUri = resolved;
                continue;
            }
            if (sequence < 0) sequence = 0;
            long segBytes = -1, segOffset = -1;
            if (pendingByteLength >= 0) {
                // No explicit offset: the range continues where the last one in this document ended.
                segOffset = pendingByteOffset >= 0 ? pendingByteOffset
                        : (resolved.equals(rangeUri) ? rangeEnd : 0);
                segBytes = pendingByteLength;
                rangeUri = resolved;
                rangeEnd = segOffset > Long.MAX_VALUE - segBytes ? Long.MAX_VALUE : segOffset + segBytes;   // #139: saturate, never wrap negative into the next segment's implicit offset
                pendingByteLength = -1;
                pendingByteOffset = -1;
            }
            long segSeq = sequence;
            sequence = satAdd(sequence, 1);   // #140: saturate at the ceiling, never wrap negative into the relay's sequence order
            if (out.segments.size() < MAX_SEGMENTS)   // #154: counted before the document's segment lines can grow it without bound
                out.segments.add(new Segment(segSeq, resolved, pendingDuration, segBytes, segOffset));
            pendingDuration = 0;
        }
        // Segments collected before the sequence tag was read (a tag order no
        // provider uses) still get absolute numbers from the base: the i-th
        // segment in the playlist is mediaSequence + i. (#134: this block used
        // to compute a running next and renumber nothing — Segment is
        // immutable, so the pre-tag segments kept their 0-based numbers.)
        if (out.mediaSequence != 0) {
            for (int i = 0; i < out.segments.size(); i++) {
                Segment s = out.segments.get(i);
                if (s.sequence < out.mediaSequence)
                    out.segments.set(i, new Segment(satAdd(out.mediaSequence, i), s.uri, s.duration,
                            s.byteLength, s.byteOffset));
            }
        }
        return out;
    }

    // #170: ASCII decimal only, as every twin reader gates its untrusted fields —
    // bare parseLong/parseDouble also valued a sign, non-ASCII digits (٤٢ as 42),
    // and (doubles) NaN/Infinity/hex/suffix forms no playlist carries, inventing a
    // sequence base, byte range or poll pace from junk. A refused form throws into
    // the caller's existing catch, exactly as an unparsable one always did. Pure.
    private static long decimalLong(String v) {
        if (v.isEmpty()) throw new NumberFormatException(v);
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c < '0' || c > '9') throw new NumberFormatException(v);
        }
        return Long.parseLong(v);
    }

    /** A byte-range offset: decimalLong with the #54 negative form kept (it reads as no offset downstream). */
    private static long decimalOffset(String v) {
        String digits = v.startsWith("-") ? v.substring(1) : v;
        if (digits.isEmpty()) throw new NumberFormatException(v);
        for (int i = 0; i < digits.length(); i++) {
            char c = digits.charAt(i);
            if (c < '0' || c > '9') throw new NumberFormatException(v);
        }
        return Long.parseLong(v);
    }

    private static double decimalDouble(String v) {
        int i = 0, n = v.length();
        boolean digit = false;
        while (i < n && v.charAt(i) >= '0' && v.charAt(i) <= '9') { digit = true; i++; }
        if (i < n && v.charAt(i) == '.') {
            i++;
            while (i < n && v.charAt(i) >= '0' && v.charAt(i) <= '9') { digit = true; i++; }
        }
        if (!digit) throw new NumberFormatException(v);
        if (i < n && (v.charAt(i) == 'e' || v.charAt(i) == 'E')) {
            i++;
            if (i < n && (v.charAt(i) == '+' || v.charAt(i) == '-')) i++;
            boolean expDigit = false;
            while (i < n && v.charAt(i) >= '0' && v.charAt(i) <= '9') { expDigit = true; i++; }
            if (!expDigit) throw new NumberFormatException(v);
        }
        if (i != n) throw new NumberFormatException(v);
        double d = Double.parseDouble(v);
        if (!Double.isFinite(d)) throw new NumberFormatException(v);
        return d;
    }

    /** a + b saturated at Long.MAX_VALUE (b is a segment count, never negative here). */
    private static long satAdd(long a, long b) {
        return a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b;
    }

    // #179 (pass 67): attributes are read segment by segment, splitting only on
    // commas outside double quotes. The bare indexOf this replaces also matched
    // a "NAME=" inside a quoted value listed first (a key URI carrying
    // "?METHOD=AES-128" read as the method, so an unencrypted playlist whose
    // METHOD=NONE followed such a URI was refused relaying) and a longer name
    // ending in the needle. Quoted strings carry no quote escape (RFC 8216),
    // so a quote toggle is the whole rule; plain shapes read identically.
    private static String attribute(String line, String name) {
        int colon = line.indexOf(':');
        if (colon < 0) return null;
        String needle = name + "=";
        boolean quoted = false;
        int start = colon + 1;
        for (int i = start; i <= line.length(); i++) {
            if (i == line.length() || (line.charAt(i) == ',' && !quoted)) {
                int s = start;
                while (s < i && line.charAt(s) == ' ') s++;
                if (line.startsWith(needle, s))
                    return line.substring(s + needle.length(), i).trim();
                start = i + 1;
            } else if (line.charAt(i) == '"') quoted = !quoted;
        }
        return null;
    }

    /** Resolves a playlist entry against the playlist URL; the entry itself when the base is unusable. */
    static String resolve(URI base, String entry) {
        if (base == null) return entry;
        try { return base.resolve(entry).toString(); } catch (IllegalArgumentException ignored) { return entry; }
    }

    static String resolve(String baseUrl, String entry) {
        URI base = null;
        try { base = baseUrl == null ? null : URI.create(baseUrl); } catch (IllegalArgumentException ignored) { }
        return resolve(base, entry);
    }

    /** Playlist poll pace for the relay thread: about half a target duration, bounded. */
    static long pollMs(double targetDurationSeconds) {
        long ms = Math.round(targetDurationSeconds * 500.0);
        return Math.max(800L, Math.min(3_000L, ms));
    }

    static boolean isPlaylist(String text) {
        return text != null && text.toLowerCase(Locale.ROOT).contains("#extm3u");
    }
}
