package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;

/**
 * 1.3-iptv.108 (#164): perfecting pass 52 — fresh eyes over the whole app.
 * One defect family proved in {@code Secrets.scrub}, the shapes #162/#163
 * disclosed and left: (1) a quoted credential value holding the OTHER quote
 * character stopped there and leaked its tail ({@code password="don't stop"}
 * scrubbed to {@code password="***'t stop"}); (2) an unterminated quoted
 * value leaked its tail ({@code password="hunter 2} at end of text); (3) a
 * slash-escaped credential URL passed whole ({@code \/movie\/alice\/s3cret\/…}
 * and {@code https:\/\/alice:s3cret@…}, the raw-text shapes PHP-style JSON and
 * org.json error snippets carry). The quoted alternatives now take the value
 * to its own closing quote or end of text, and the stream/userinfo patterns
 * take an optional backslash before each structural slash; plain shapes stay
 * byte-identical (pinned below). Findings in CHANGELOG #164.
 */
public class Iptv108Test {

    @Test public void mixedQuoteValuesAreScrubbedWhole() {
        assertEquals("password=\"***\"", Secrets.scrub("password=\"don't stop\""));
        assertEquals("password='***'", Secrets.scrub("password='say \"hi\" there'"));
        assertEquals("user_name = \"***\"", Secrets.scrub("user_name = \"alice's stuff\""));
        assertEquals("token: \"***\"", Secrets.scrub("token: \"abc'def ghi\""));
        assertEquals("{\"password\":\"***\"}", Secrets.scrub("{\"password\":\"don't stop\"}"));
    }

    @Test public void unterminatedQuotedValuesAreScrubbedWhole() {
        assertEquals("password=\"***", Secrets.scrub("password=\"hunter 2"));
        assertEquals("password='***", Secrets.scrub("password='hunter 2"));
        assertEquals("{\"password\":\"***", Secrets.scrub("{\"password\":\"hunter 2"));
        assertFalse(Secrets.scrub("token: \"abc 123").contains("123"));
    }

    @Test public void slashEscapedCredentialsAreScrubbedWhole() {
        String stream = Secrets.scrub("http:\\/\\/srv\\/live\\/alice\\/s3cret\\/42.ts");
        assertFalse(stream.contains("alice"));
        assertFalse(stream.contains("s3cret"));
        assertTrue(stream.contains("***/***"));
        assertEquals("https:\\/\\/***@example.com/x",
                Secrets.scrub("https:\\/\\/alice:s3cret@example.com/x"));
        assertEquals("Authorization: Bearer ***",
                Secrets.scrub("Authorization: Bearer ab\\/cd123"));
        assertFalse(Secrets.scrub("Authorization: Basic ab\\/cd123").contains("cd123"));
    }

    @Test public void plainShapesAreByteIdentical() {
        assertEquals("password=\"***\"", Secrets.scrub("password=\"hunter 2\""));
        assertEquals("password='***'", Secrets.scrub("password='hunter 2'"));
        assertEquals("password: *** failed", Secrets.scrub("password: s3cret failed"));
        assertEquals("{\"password\":\"***\"}", Secrets.scrub("{\"password\":\"hunter 2\"}"));
        assertEquals("http://srv/live/***/***/42.ts",
                Secrets.scrub("http://srv/live/alice/s3cret/42.ts"));
        assertEquals("https://***@example.com/x",
                Secrets.scrub("https://alice:s3cret@example.com/x"));
        assertEquals("password=" + (char) 92 + "\"***\"", Secrets.scrub("password=" + (char) 92 + "\"hunter 2" + (char) 92 + "\""));
        assertEquals("\"password\" is required", Secrets.scrub("\"password\" is required"));
        assertEquals("Enter your username and password.",
                Secrets.scrub("Enter your username and password."));
        assertEquals("The user opened pass settings near the token shelf.",
                Secrets.scrub("The user opened pass settings near the token shelf."));
        String out = Secrets.scrub("https://api.example/x?access_token=tok123&other=1");
        assertFalse(out.contains("tok123"));
        assertTrue(out.contains("other=1"));
    }

    private static String readGradle() throws Exception {
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) return new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
        }
        return null;
    }

    @Test public void versionIsIptv140() throws Exception {
        String gradle = readGradle();
        assertTrue(gradle != null && gradle.contains("versionCode 154"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.144'"));
    }
}
