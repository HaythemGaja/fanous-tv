package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * 1.3-iptv.107 (#163): perfecting pass 51 — fresh eyes over the whole app.
 * Two defects proved. (1) {@code Secrets.scrub} passed an escaped-quote
 * credential whole: {@code password=\"hunter 2\"} (the shape a credential
 * takes when a JSON reply is carried inside another JSON string) read back
 * with the backslash taken for the value and the credential standing —
 * {@code password=\***"hunter 2\"}; the escaped JSON field and the escaped
 * Bearer/Basic shapes passed whole too. Each structural quote in the
 * parameter, JSON-field and Bearer/Basic patterns now also takes an optional
 * backslash; plain shapes are byte-identical (pinned below). (2)
 * {@code IptvProgress.startingEpisode} replayed the first episode when the
 * last watched (ended) episode had since been locked: the invisible episode
 * never marked the place, so Play fell back to the series start. The mark
 * now happens across invisible episodes too. Findings in CHANGELOG #163.
 */
public class Iptv107Test {

    @Test public void escapedQuoteCredentialsAreScrubbedWhole() {
        String param = Secrets.scrub("password=\\\"hunter 2\\\"");
        assertFalse(param.contains("hunter"));
        assertTrue(param.contains("password=\\\"***\""));
        String user = Secrets.scrub("user_name = \\\"alice smith\\\"");
        assertFalse(user.contains("alice"));
        assertFalse(user.contains("smith"));
        String json = Secrets.scrub("{\\\"password\\\":\\\"hunter 2\\\"}");
        assertFalse(json.contains("hunter"));
        assertTrue(json.contains("\\\"password\\\":\\\"***\""));
        assertFalse(Secrets.scrub("token: \\\"abc 123 def\\\"").contains("123"));
        assertFalse(Secrets.scrub("api_key=\\\"abc def\\\"").contains("def"));
        assertFalse(Secrets.scrub("Authorization: Bearer \\\"tok123abc\\\"").contains("tok123abc"));
        assertFalse(Secrets.scrub("Authorization: Basic \\\"dXNlcjpwYXNz\\\"").contains("dXNlcjpwYXNz"));
    }

    @Test public void plainShapesAreByteIdentical() {
        assertEquals("password=\"***\"", Secrets.scrub("password=\"hunter 2\""));
        assertEquals("password: *** failed", Secrets.scrub("password: s3cret failed"));
        assertEquals("{\"password\":\"***\"}", Secrets.scrub("{\"password\":\"hunter 2\"}"));
        String out = Secrets.scrub("https://api.example/x?access_token=tok123&other=1");
        assertFalse(out.contains("tok123"));
        assertTrue(out.contains("other=1"));
        assertEquals("Enter your username and password.",
                Secrets.scrub("Enter your username and password."));
        assertEquals("The user opened pass settings near the token shelf.",
                Secrets.scrub("The user opened pass settings near the token shelf."));
    }

    private static IptvProgress episode(int id, int number) {
        IptvProgress ep = new IptvProgress("A", "series", id, 50, "Test", "", "");
        ep.episodeNumber = number;
        return ep;
    }

    @Test public void startingEpisodeContinuesAfterAHiddenLastEpisode() {
        IptvProgress first = episode(400, 1), second = episode(200, 2), third = episode(12, 1);
        SortedMap<Integer, java.util.List<IptvProgress>> seasons = new TreeMap<>();
        seasons.put(1, Arrays.asList(first, second));
        seasons.put(2, java.util.Collections.singletonList(third));
        second.ended = true;
        // The last watched episode is now locked (invisible): Play continues
        // at the next visible episode, never a replay of the first.
        assertEquals(third, IptvProgress.startingEpisode(seasons, second, ep -> ep != second));
        assertEquals(third, IptvProgress.startingEpisode(seasons, second, ep -> true));
        third.ended = true;
        assertEquals(null, IptvProgress.startingEpisode(seasons, third, ep -> true));
        assertEquals(null, IptvProgress.startingEpisode(seasons, third, ep -> ep != third));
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
        assertTrue(gradle != null && gradle.contains("versionCode 155"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.145'"));
    }
}
