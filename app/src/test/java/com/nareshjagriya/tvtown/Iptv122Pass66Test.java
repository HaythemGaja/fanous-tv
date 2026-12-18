package com.nareshjagriya.tvtown;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * 1.3-iptv.122 (#178): perfecting pass 66 — fresh eyes over the whole app.
 *
 * <p>Item 1 is a proved leak family, red before the fix: an apostrophe inside
 * an unquoted credential value stops every value class in
 * {@link Secrets#scrub} — the param values, the stream-path segments and the
 * userinfo authority alike — leaving the credential tail standing in each
 * case, exactly as the alphabets of #175–#177 did. A single quote is an
 * ordinary password character that URL builders leave raw (unlike a double
 * quote, which a URL carries percent-encoded and which stays the structural
 * boundary the quoted patterns own). The apostrophe now joins the param,
 * stream-segment and userinfo value classes; the quoted patterns and every
 * settled reading beside them are unchanged.
 */
public class Iptv122Pass66Test {

    @Test public void apostropheInParamValuesIsScrubbedWhole() {
        assertEquals("password=***", Secrets.scrub("password=hunt'er2"));
        assertEquals("user=***", Secrets.scrub("user=bob'all1"));
        assertEquals("token=***", Secrets.scrub("token=abc'def123"));
        assertEquals("password=***&user=***", Secrets.scrub("password=hunt'er2&user=bob1"));
    }

    @Test public void apostropheInStreamSegmentsIsScrubbedWhole() {
        assertEquals("/movie/***/***/123.mkv", Secrets.scrub("/movie/user1/p@ss'word/123.mkv"));
        assertEquals("/movie/***/***/123.mkv", Secrets.scrub("/movie/us'er1/pass1/123.mkv"));
        assertEquals("/live/***/***/999.ts", Secrets.scrub("/live/user1/p'w0rd/999.ts"));
    }

    @Test public void apostropheInUserinfoIsScrubbedWhole() {
        assertEquals("http://***@host.example/x", Secrets.scrub("http://user:p@ss'word@host.example/x"));
        assertEquals("//***@host.example/x", Secrets.scrub("//user:p'w0rd@host.example/x"));
        assertEquals("see http://***@host.example/x end",
                Secrets.scrub("see http://us'er:p'w0rd@host.example/x end"));
    }

    @Test public void settledShapesUnchanged() {
        // Settled readings, green before and after: the plain param shapes,
        // the quoted shapes (the double quote stays the boundary), the JSON
        // pair, the stream and userinfo shapes, and ordinary addresses.
        assertEquals("password=***", Secrets.scrub("password=hunter2"));
        assertEquals("password='***'", Secrets.scrub("password='hunter 2'"));
        assertEquals("pwds=\"***\"", Secrets.scrub("pwds=\"hunter 2\""));
        assertEquals("{\"password\":\"***\"}", Secrets.scrub("{\"password\":\"hunter2\"}"));
        assertEquals("/movie/***/***/123.mkv", Secrets.scrub("/movie/user1/pass1/123.mkv"));
        assertEquals("https://***@example.com/x", Secrets.scrub("https://alice:s3cret@example.com/x"));
        assertEquals("http://host/@bob/page", Secrets.scrub("http://host/@bob/page"));
        assertEquals("bob@example.com", Secrets.scrub("bob@example.com"));
        assertEquals("Bearer ***", Secrets.scrub("Bearer a.b-c_d"));
        assertEquals("password=***\"er2", Secrets.scrub("password=hunt\"er2"));
        assertFalse(Secrets.scrub("password=hunt'er2").contains("er2"));
        assertFalse(Secrets.scrub("/movie/user1/p@ss'word/123.mkv").contains("word"));
    }
}
