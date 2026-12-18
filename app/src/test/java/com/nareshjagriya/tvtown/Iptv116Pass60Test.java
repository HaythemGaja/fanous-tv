package com.nareshjagriya.tvtown;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * 1.3-iptv.116 (#172): perfecting pass 60 — fresh eyes over the whole app.
 *
 * <p>Item 1 proves and fixes one remaining credential-leak shape in
 * {@code Secrets.scrub}: an escaped quote inside a quoted credential value.
 * The quoted-value patterns (#162–#164) run their content to the value's own
 * closing quote, but an interior escaped quote ended the match early: the
 * scrubber kept the backslash as the closer and left the value's tail standing
 * in plain text — a password holding a quote character, echoed in a JSON
 * error or log line, leaked everything after that quote on .115 (proved by
 * these pins failing first; B below is one backslash character).
 *
 * <p>Each quoted-content alternation now also takes an escaped quote as
 * content when a value character follows it (not a quote, backslash or a
 * structural closing brace, comma or colon — those keep the escaped quote as
 * the carriage closer it is in a fully escaped echoed document). Plain
 * shapes stay byte-identical (the #106–#108 pins pass unmodified); one
 * settled reading changes in the safe direction: a value ending in a doubled
 * backslash followed by stray text now masks to the closing quote instead of
 * leaving the stray tail standing.
 */
public class Iptv116Pass60Test {

    private static final String B = "" + (char) 92;   // one backslash

    @Test public void escapedQuoteInDoubleQuotedPasswordIsScrubbedWhole() {
        assertEquals("password=\"***\"", Secrets.scrub("password=\"a" + B + "\"b\""));
        assertEquals("token=\"***\" next", Secrets.scrub("token=\"a" + B + "\"b\" next"));
        assertEquals("user_name=\"***\"", Secrets.scrub("user_name=\"x" + B + "\"y\""));
    }

    @Test public void escapedQuoteInSingleQuotedPasswordIsScrubbedWhole() {
        assertEquals("password='***'", Secrets.scrub("password='a" + B + "'b'"));
        assertEquals("api_key='***'", Secrets.scrub("api_key='k" + B + "'1'"));
    }

    @Test public void escapedQuoteInJsonFieldIsScrubbedWhole() {
        assertEquals("{\"password\":\"***\"}", Secrets.scrub("{\"password\":\"a" + B + "\"b\"}"));
        assertEquals("{'password':'***'}", Secrets.scrub("{'password':'a" + B + "'b'}"));
    }

    @Test public void severalEscapedQuotesInOneValueAreScrubbedWhole() {
        assertEquals("password=\"***\"", Secrets.scrub("password=\"a" + B + "\"b" + B + "\"c\""));
        assertEquals("password=\"***\"", Secrets.scrub("password=\"a" + B + "\" b\""));
        assertEquals("password=\"***\" user=\"***\"",
                Secrets.scrub("password=\"a" + B + "\"b\" user=\"c" + B + "\"d\""));
    }

    @Test public void valueEndingInAnEscapedQuoteIsStillScrubbed() {
        // The interior escaped quote cannot be content (the real closer
        // follows it), so it stays the closer: the value is masked either way.
        assertEquals("password=\"***\"\"", Secrets.scrub("password=\"a" + B + "\"\""));
        // A doubled backslash closes the value; the stray tail beyond the
        // quote is masked with it now (safe direction, disclosed in #172).
        assertEquals("password=\"***\"", Secrets.scrub("password=\"a" + B + B + "\"b\""));
    }

    @Test public void settledQuotedShapesAreUnchanged() {
        assertEquals("password=\"***\"", Secrets.scrub("password=\"hunter 2\""));
        assertEquals("password=\"***\"", Secrets.scrub("password=\"don't stop\""));
        assertEquals("password='***'", Secrets.scrub("password='say \"hi\" there'"));
        assertEquals("password=\"***", Secrets.scrub("password=\"hunter 2"));
        assertEquals("{\"password\":\"***\"}", Secrets.scrub("{\"password\":\"hunter 2\"}"));
        // The carriage shape (#163/#164): every structural quote escaped; the
        // trailing escaped quote stays the closer, byte-identical to .115.
        assertEquals("password=" + B + "\"***\"",
                Secrets.scrub("password=" + B + "\"hunter 2" + B + "\""));
        assertEquals("{" + B + "\"password" + B + "\":" + B + "\"***\"}",
                Secrets.scrub("{" + B + "\"password" + B + "\":" + B + "\"hunter 2" + B + "\"}"));
        assertEquals("\"password\" is required", Secrets.scrub("\"password\" is required"));
        assertEquals("Enter your username and password.",
                Secrets.scrub("Enter your username and password."));
    }
}
