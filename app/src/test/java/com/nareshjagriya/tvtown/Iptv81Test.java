package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 1.3-iptv.81 (#137): the perfecting pass 26 — fresh eyes over the whole app.
 * Pins: the credential scrubber drops the credential shapes it used to pass
 * through (URL userinfo, JSON credential fields, Basic auth, a Bearer value
 * carrying base64 characters past the first, and the short pass/user/token
 * parameter spellings); a negative retry count still makes its one attempt;
 * the last limit/offset paths outside the #136 audit (the For You build's
 * no-seeds branch, the Favorites page offset arithmetic) ask for nothing and
 * clamp instead of leaking picks or throwing. Findings are in the CHANGELOG
 * #137 entry.
 */
public class Iptv81Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    // ---- the scrubber drops every credential shape, not only the enumerated ones -------------

    @Test public void scrubUserinfoAndJsonCredentials() {
        String userinfo = Secrets.scrub("http://alice:s3cret@srv:8080/live/1.ts");
        assertFalse(userinfo, userinfo.contains("alice"));
        assertFalse(userinfo, userinfo.contains("s3cret"));
        assertTrue(userinfo.contains("***@srv:8080"));
        // A port is not userinfo and stays readable beside the scrubbed stream path.
        String port = Secrets.scrub("http://srv:8080/live/alice/s3cret/1.ts");
        assertTrue(port, port.contains(":8080"));
        assertFalse(port, port.contains("s3cret"));
        // JSON credential fields (an account reply echoed into a failure) never pass through.
        String json = Secrets.scrub("{\"username\":\"alice\",\"password\":\"s3cret\",\"id\":7}");
        assertFalse(json, json.contains("alice"));
        assertFalse(json, json.contains("s3cret"));
        assertTrue(json, json.contains("\"password\":\"***\""));
        assertTrue(json, json.contains("\"id\":7"));
    }

    @Test public void scrubAuthSchemesAndShortParams() {
        assertFalse(Secrets.scrub("Authorization: Basic YWxpY2U6czNjcmV0").contains("YWxpY2U6czNjcmV0"));
        // A Bearer value in the full base64 alphabet: nothing past the first
        // "+" may survive (was: "***+def==").
        assertFalse(Secrets.scrub("Authorization: Bearer [REDACTED]").contains("def"));
        String shortParams = Secrets.scrub("http://srv/get.php?user=bob&pass=hunter2&action=live");
        assertFalse(shortParams, shortParams.contains("bob"));
        assertFalse(shortParams, shortParams.contains("hunter2"));
        String token = Secrets.scrub("https://api.example/x?access_token=tok123&other=1");
        assertFalse(token, token.contains("tok123"));
        assertTrue(token, token.contains("other=1"));
        // Innocent words without a credential shape pass through untouched.
        assertEquals("The user opened pass settings near the token shelf.",
                Secrets.scrub("The user opened pass settings near the token shelf."));
    }

    // ---- a negative retry count still makes its one attempt --------------------------------

    @Test public void negativeRetriesStillAttemptOnce() throws Exception {
        assertEquals(0, Net.boundedRetries(-3));
        assertEquals(0, Net.boundedRetries(0));
        assertEquals(2, Net.boundedRetries(2));
        // Source shape: the attempt loop is bounded by the clamped count, so
        // retries < 0 can no longer skip the loop and report a failure that
        // was never tried.
        assertTrue(source("Net.java").contains("attempt <= boundedRetries(retries)"));
    }

    // ---- the last limit/offset paths hold the #136/#137 contract ---------------------------

    @Test public void limitContractHoldsOnRemainingPaths() throws Exception {
        // Services.buildForYou: the no-seeds starter branch broke on
        // out.size() == limit, which a negative limit never reaches — it
        // collected starter picks for a limit of nothing.
        String services = source("Services.java");
        int build = services.indexOf("private static List<Catalog.Title> buildForYou");
        int guard = services.indexOf("if (limit <= 0) return out;", build);
        int history = services.indexOf("IptvProgress.history(c, db.account.scope)", build);
        assertTrue(build > 0 && guard > build && guard < history);
        // Favorites.titles: a negative page offset clamped to the first page
        // (as Iptv.page clamps its skip), and the page end computed in long
        // so offset + limit near Integer.MAX_VALUE cannot wrap negative
        // into subList and throw.
        String favorites = source("Favorites.java");
        assertTrue(favorites.contains("int from = Math.max(0, offset);"));
        assertTrue(favorites.contains("(long) from + limit"));
    }

    // ---- version ------------------------------------------------------------------------

    @Test public void versionIsIptv140() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 154"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.144'"));
    }
}
