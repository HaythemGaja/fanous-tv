package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;

/**
 * 1.3-iptv.106 (#162): perfecting pass 50 — fresh eyes over the whole app.
 * One defect proved: {@code Secrets.scrub} stopped a quoted credential value
 * at its first space, so {@code password="hunter 2"} read back as
 * {@code password="*** 2"} — the tail of the credential passed whole (#152
 * closed the quoted shape; the space inside the quotes reopened its tail).
 * The quoted alternative now takes the value up to its closing quote; an
 * unquoted value still stops at '&' or whitespace. Findings in CHANGELOG #162.
 */
public class Iptv106Test {

    @Test public void quotedCredentialValuesWithSpacesAreScrubbedWhole() {
        String dbl = Secrets.scrub("password=\"hunter 2\"");
        assertFalse(dbl.contains("hunter"));
        assertFalse(dbl.contains(" 2\""));
        assertTrue(dbl.contains("password=\"***\""));
        String single = Secrets.scrub("password='hunter 2'");
        assertFalse(single.contains("hunter"));
        assertTrue(single.contains("password='***'"));
        String user = Secrets.scrub("user_name = \"alice smith\"");
        assertFalse(user.contains("alice"));
        assertFalse(user.contains("smith"));
        assertFalse(Secrets.scrub("token: 'abc 123 def'").contains("123"));
        assertFalse(Secrets.scrub("\"password\" = \"hunter 2\"").contains("hunter"));
        assertFalse(Secrets.scrub("api_key=\"abc def\"").contains("def"));
    }

    @Test public void unquotedValuesStillStopAtAmpersandAndSpaces() {
        // The quoted alternative must not swallow an unquoted value whole:
        // the next parameter and the next word survive, as before.
        String out = Secrets.scrub("https://api.example/x?access_token=tok123&other=1");
        assertFalse(out.contains("tok123"));
        assertTrue(out.contains("other=1"));
        assertEquals("password: *** failed", Secrets.scrub("password: s3cret failed"));
        assertEquals("Enter your username and password.",
                Secrets.scrub("Enter your username and password."));
        assertEquals("The user opened pass settings near the token shelf.",
                Secrets.scrub("The user opened pass settings near the token shelf."));
    }

    private static String readGradle() throws Exception {
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) return new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        return null;
    }

    @Test public void versionIsIptv140() throws Exception {
        String gradle = readGradle();
        assertTrue(gradle != null && gradle.contains("versionCode 156"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.146'"));
    }
}
