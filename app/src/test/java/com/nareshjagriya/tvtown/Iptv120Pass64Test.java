package com.nareshjagriya.tvtown;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * 1.3-iptv.120 (#176): perfecting pass 64 — fresh eyes over the whole app.
 *
 * <p>Item 1a is a proved leak family, red before the fix: the credential
 * scrubber's label alternatives cannot take a longer label that opens with a
 * settled one — the separator check stops mid-word, exactly as passphrase did
 * in #175. So {@code passwords=hunter2}, {@code passcode=hunter2},
 * {@code usernames=bob1}, {@code tokens=abc123}, {@code api_keys=…} and
 * {@code access_tokens=…} all passed {@link Secrets#scrub} whole in this
 * pass's probe (42 shapes), against the scrubber's own contract. The plural
 * spellings and {@code pass[_-]?code} join their families in the param,
 * quoted and JSON patterns.
 *
 * <p>Item 1b, also red before the fix: the colon spellings of the two scheme
 * patterns passed whole ({@code Bearer: abcdef}, {@code Basic: …}), and the
 * stream-path pattern is the one family without case folding, so an
 * upper-case kind ({@code /LIVE/user/…}) passed whole. The separators and
 * the case folding join their patterns; every settled shape reads
 * byte-identically (pinned below, and by the #150–#175 suites).
 *
 * <p>Item 1c, red before the fix as a mangled (but credential-free) URL: a
 * userinfo username literally spelled {@code user} was taken by the
 * user-label pattern first, whose value class eats through the host
 * ({@code http://user:***}, host and path gone). URL userinfo now scrubs
 * before the label patterns, so the address survives:
 * {@code http://***@host/x}.
 */
public class Iptv120Pass64Test {

    @Test public void pluralAndPasscodeParameterLabelsAreScrubbed() {
        assertEquals("passwords=***", Secrets.scrub("passwords=hunter2"));
        assertEquals("passwords: ***", Secrets.scrub("passwords: hunter2"));
        assertEquals("passphrases=***", Secrets.scrub("passphrases=hunter2"));
        assertEquals("passcode=***", Secrets.scrub("passcode=hunter2"));
        assertEquals("passcodes=***", Secrets.scrub("passcodes=hunter2"));
        assertEquals("pass_code=***", Secrets.scrub("pass_code=hunter2"));
    }

    @Test public void pluralUserAndTokenParameterLabelsAreScrubbed() {
        assertEquals("usernames=***", Secrets.scrub("usernames=bob1"));
        assertEquals("usernames: ***", Secrets.scrub("usernames: bob1"));
        assertEquals("tokens=***", Secrets.scrub("tokens=abc123"));
        assertEquals("tokens: ***", Secrets.scrub("tokens: abc123"));
        assertEquals("api_keys=***", Secrets.scrub("api_keys=abc123"));
        assertEquals("access_tokens=***", Secrets.scrub("access_tokens=abc123"));
        assertEquals("access-tokens=***", Secrets.scrub("access-tokens=abc123"));
    }

    @Test public void pluralQuotedAndJsonLabelsAreScrubbed() {
        assertEquals("{\"passwords\":\"***\"}", Secrets.scrub("{\"passwords\":\"hunter2\"}"));
        assertEquals("\"passcodes\":\"***\"", Secrets.scrub("\"passcodes\":\"hunter2\""));
        assertEquals("'tokens':'***'", Secrets.scrub("'tokens':'abc123'"));
        assertEquals("{\"usernames\":\"***\"}", Secrets.scrub("{\"usernames\":\"bob1\"}"));
        assertEquals("passwords=\"***\"", Secrets.scrub("passwords=\"hunter 2\""));
    }

    @Test public void bearerAndBasicColonFormsAreScrubbed() {
        assertEquals("Bearer: ***", Secrets.scrub("Bearer: abcdef"));
        assertEquals("Basic: ***", Secrets.scrub("Basic: dXNlcjpwYXNz"));
        assertEquals("Authorization: Bearer ***", Secrets.scrub("Authorization: Bearer abcdef"));
        assertEquals("Bearer ***", Secrets.scrub("Bearer abcdef"));
    }

    @Test public void streamPathKindCaseIsScrubbed() {
        assertEquals("/LIVE/***/***/1.m3u8", Secrets.scrub("/LIVE/user/hunter2/1.m3u8"));
        assertEquals("GET /Live/***/***/1.m3u8 HTTP/1.1",
                Secrets.scrub("GET /Live/user/hunter2/1.m3u8 HTTP/1.1"));
        assertEquals("http://host/live/***/***/1.m3u8",
                Secrets.scrub("http://host/live/user/hunter2/1.m3u8"));
    }

    @Test public void userinfoIsScrubbedBeforeLabelPatterns() {
        // A username spelled like a label must not eat the host and path.
        assertEquals("http://***@host/x", Secrets.scrub("http://user:hunter2@host/x"));
        assertEquals("http://***@host/x", Secrets.scrub("http://bob:hunter2@host/x"));
        assertEquals("https://***@host.example/x", Secrets.scrub("https://bob@host.example/x"));
    }

    @Test public void settledShapesUnchanged() {
        // Settled readings, green before and after: the plain, passphrase
        // (#175) and quoted shapes are byte-identical, and prose with no
        // separator after a label word is not a credential shape.
        assertEquals("password=***", Secrets.scrub("password=hunter2"));
        assertEquals("passphrase=***", Secrets.scrub("passphrase=hunter2"));
        assertEquals("password=\"***\"", Secrets.scrub("password=\"hunter 2\""));
        assertEquals("passwords are required", Secrets.scrub("passwords are required"));
        assertEquals("The user opened pass settings near the token shelf.",
                Secrets.scrub("The user opened pass settings near the token shelf."));
        assertEquals("https://host.example/a/b.jpg", Secrets.scrub("https://host.example/a/b.jpg"));
        assertEquals("bob@example.com", Secrets.scrub("bob@example.com"));
        assertFalse(Secrets.scrub("password=http://user:hunter2@host/x").contains("hunter2"));
    }
}
