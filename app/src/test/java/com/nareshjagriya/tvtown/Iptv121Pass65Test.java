package com.nareshjagriya.tvtown;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * 1.3-iptv.121 (#177): perfecting pass 65 — fresh eyes over the whole app.
 *
 * <p>Item 1a is a proved leak family, red before the fix: the short settled
 * labels {@code passwd}, {@code pwd} and {@code user} stop at the separator
 * check in the middle of their plural spellings, exactly as the labels of
 * #175/#176 did, so {@code passwds=hunter2}, {@code pwds=hunter2},
 * {@code users=bob1} and their quoted/JSON forms all passed
 * {@link Secrets#scrub} whole in this pass's probe. The plurals join their
 * families in the param, quoted and JSON patterns.
 *
 * <p>Item 1b, also red before the fix: the Bearer value alphabet stops at
 * {@code ~} (an RFC 6750 b64token character) and at {@code %} (a
 * percent-encoded token tail), so {@code Bearer abc~def123} read
 * {@code Bearer ***~def123} and {@code Bearer ~abc123} passed whole. Both
 * characters join the value class; the Basic (plain base64) alphabet was
 * already complete and is unchanged.
 *
 * <p>Item 1c, red before the fix as a leaked password tail: the userinfo
 * pattern stops at the first {@code @}, so a password holding an unencoded
 * {@code @} ({@code http://user:p@ssw0rd@host/…}) left {@code ssw0rd}
 * standing, and the protocol-relative spelling ({@code //user:pass@host/…})
 * had no userinfo match at all — its password was taken by the user-label
 * pattern with the host and path gone. Userinfo now runs to the last
 * {@code @} in the authority segment (the reading URL parsers give it) and
 * takes the {@code //} spelling too.
 */
public class Iptv121Pass65Test {

    @Test public void shortPluralParameterLabelsAreScrubbed() {
        assertEquals("passwds=***", Secrets.scrub("passwds=hunter2"));
        assertEquals("pwds=***", Secrets.scrub("pwds=hunter2"));
        assertEquals("users=***", Secrets.scrub("users=bob1"));
        assertEquals("users: ***", Secrets.scrub("users: bob1"));
    }

    @Test public void shortPluralQuotedAndJsonLabelsAreScrubbed() {
        assertEquals("{\"passwds\":\"***\"}", Secrets.scrub("{\"passwds\":\"hunter2\"}"));
        assertEquals("\"pwds\":\"***\"", Secrets.scrub("\"pwds\":\"hunter2\""));
        assertEquals("{\"users\":\"***\"}", Secrets.scrub("{\"users\":\"bob1\"}"));
        assertEquals("'users':'***'", Secrets.scrub("'users':'bob1'"));
        assertEquals("pwds=\"***\"", Secrets.scrub("pwds=\"hunter 2\""));
    }

    @Test public void bearerValueAlphabetTakesTildeAndPercent() {
        assertEquals("Bearer ***", Secrets.scrub("Bearer abc~def123"));
        assertEquals("Bearer ***", Secrets.scrub("Bearer ~abc123"));
        assertEquals("Bearer ***", Secrets.scrub("Bearer abc%def123"));
        assertEquals("Bearer: ***", Secrets.scrub("Bearer: abc~def123"));
    }

    @Test public void userinfoPasswordHoldingAtIsScrubbedWhole() {
        assertEquals("http://***@host.example/x.m3u8",
                Secrets.scrub("http://user:p@ssw0rd@host.example/x.m3u8"));
        assertEquals("see http://***@host.example/x.m3u8 end",
                Secrets.scrub("see http://user:p@ss@host.example/x.m3u8 end"));
    }

    @Test public void protocolRelativeUserinfoIsScrubbed() {
        assertEquals("//***@host.example/x", Secrets.scrub("//user:hunter2@host.example/x"));
        assertEquals("//***@host.example/x", Secrets.scrub("//bob@host.example/x"));
    }

    @Test public void settledShapesUnchanged() {
        // Settled readings, green before and after: the singular short
        // labels, the plain scheme shapes, and every ordinary address.
        assertEquals("passwd=***", Secrets.scrub("passwd=hunter2"));
        assertEquals("pwd=***", Secrets.scrub("pwd=hunter2"));
        assertEquals("user=***", Secrets.scrub("user=bob1"));
        assertEquals("Bearer ***", Secrets.scrub("Bearer abc.def-ghi_jkl"));
        assertEquals("Basic ***", Secrets.scrub("Basic dXNlcjpwYXNz"));
        assertEquals("https://***@example.com/x", Secrets.scrub("https://alice:s3cret@example.com/x"));
        assertEquals("https://***@host.example/x", Secrets.scrub("https://bob@host.example/x"));
        assertEquals("http://***@host.example:8080/x", Secrets.scrub("http://user:hunter2@host.example:8080/x"));
        assertEquals("http://host/@bob/page", Secrets.scrub("http://host/@bob/page"));
        assertEquals("http://***@b/c@d", Secrets.scrub("http://a@b/c@d"));
        assertEquals("bob@example.com", Secrets.scrub("bob@example.com"));
        assertEquals("https://host.example/a/b.jpg", Secrets.scrub("https://host.example/a/b.jpg"));
        assertFalse(Secrets.scrub("Bearer abc~def123").contains("def123"));
        assertFalse(Secrets.scrub("http://user:p@ssw0rd@host.example/x").contains("ssw0rd"));
    }
}
