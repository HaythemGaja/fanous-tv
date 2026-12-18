package com.nareshjagriya.tvtown;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 1.3-iptv.123 (#179): perfecting pass 67 — fresh eyes over the whole app.
 *
 * <p>Item 1 is a proved misreading, red before the fix:
 * {@link HlsPlaylist}'s attribute reader found {@code METHOD=} by bare
 * substring search, so a key URI listed first and carrying {@code METHOD=}
 * in its quoted value (a query string) was read as the method itself — an
 * unencrypted playlist ({@code METHOD=NONE} after such a URI) was refused
 * relaying, and the stream fell back to a direct play. Attributes are now
 * read segment by segment, splitting only on commas outside double quotes;
 * plain shapes read byte-identically (RFC 8216 quoted strings carry no
 * quote escape, so a quote toggle is the whole rule).
 */
public class Iptv123Pass67Test {

    private static final String BASE = "http://h.example/x/pl.m3u8";

    private static boolean encrypted(String keyLine) {
        String doc = "#EXTM3U\n" + keyLine + "\n#EXTINF:6,\nseg1.ts\n";
        return HlsPlaylist.parse(doc, BASE).encrypted;
    }

    @Test public void methodInsideQuotedUriIsNotTheMethod() {
        // Red before the fix: the URI's query METHOD= won over the real one.
        assertFalse(encrypted("#EXT-X-KEY:URI=\"https://h/k?METHOD=AES-128\",METHOD=NONE"));
        assertTrue(encrypted("#EXT-X-KEY:URI=\"https://h/k?METHOD=NONE\",METHOD=AES-128"));
        // A longer attribute name ending in the needle is not the method either.
        assertFalse(encrypted("#EXT-X-KEY:X-METHOD=AES-128,METHOD=NONE"));
    }

    @Test public void settledKeyShapesUnchanged() {
        // Settled readings, green before and after.
        assertFalse(encrypted("#EXT-X-KEY:METHOD=NONE,URI=\"key.bin\""));
        assertTrue(encrypted("#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\""));
        assertTrue(encrypted("#EXT-X-KEY:URI=\"a,b\",METHOD=AES-128"));
        assertFalse(encrypted("#EXT-X-KEY:URI=\"a,b\",METHOD=NONE"));
        assertFalse(encrypted("#EXT-X-KEY:URI=\"key.bin\""));
        assertTrue(encrypted("#EXT-X-KEY:METHOD=AES-128,URI=\"a,b\",IV=0x1"));
    }

    @Test public void pwdSpellingsAlreadyScrubWhole() {
        // Probed this pass, green before and after: pwd/passwd join the
        // password family through the pwds?/passwds? alternatives (pw= alone
        // stays standing, as disclosed since #178 — no surface carries it).
        assertEquals("pwd=***", Secrets.scrub("pwd=hunter2zz"));
        assertEquals("pwd: ***", Secrets.scrub("pwd: hunter2zz"));
        assertEquals("passwd=***", Secrets.scrub("passwd=hunter2zz"));
        assertEquals("pw=hunter2zz", Secrets.scrub("pw=hunter2zz"));
    }

    @Test public void tokenTailsOutsideEveryAlphabetStandSettled() {
        // Probed and eliminated this pass, as the Basic tails were in #178:
        // a backtick or apostrophe cannot occur in a Bearer/Basic credential
        // this app mints or a provider echoes (base64/base64url/JWT and the
        // RFC 6750 b64token alphabet carry neither), so the standing tails
        // below are not credential material. Pinned so a future widening of
        // either alphabet is a deliberate, visible change.
        assertEquals("Bearer ***`def123zz", Secrets.scrub("Bearer abczz`def123zz"));
        assertEquals("Bearer ***'def123zz", Secrets.scrub("Bearer abczz'def123zz"));
        assertEquals("Basic ***~tailzz", Secrets.scrub("Basic dXNlcjpwYXNz~tailzz"));
        assertFalse(Secrets.scrub("Bearer abczz`def123zz").contains("abczz"));
    }

    @Test public void rawSlashUserinfoOverScrubsSafe() {
        // Probed this pass: a raw slash in a userinfo password stops the
        // userinfo pattern, and the colon label pattern then takes the rest
        // of the authority whole — over-scrubbed (host eaten), never a leak,
        // as the bare authority settled in #178. Encoded passwords (%2F)
        // scrub as ordinary userinfo.
        assertEquals("http://user:***", Secrets.scrub("http://user:p/sszz@host.example/x"));
        assertEquals("http://***@host.example/x", Secrets.scrub("http://user:p%2Fsszz@host.example/x"));
        assertFalse(Secrets.scrub("http://user:p/sszz@host.example/x").contains("sszz"));
    }
}
