package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 1.3-iptv.93 (#149): the perfecting pass 38 — fresh eyes over the whole app.
 * Pins: one relay acquisition key per upstream address (a 32-bit hashCode
 * identity let two different sources of one channel share a relay and a
 * direct/proven verdict); a weather temperature outside any air temperature
 * is no reading, never a saturated long printed as degrees; no redirect
 * hop leaves HTTPS unnoticed (the old final-URL check waved an https ->
 * http -> https chain through with the Authorization header already sent
 * over the plaintext hop). Findings in CHANGELOG #149.
 */
public class Iptv93Test {

    // ---- relay identity is the address itself, not its 32-bit hash --------------------------

    @Test public void relayKeysDifferForHashCollidingAddresses() {
        // "Aa" and "BB" share a Java hashCode (2112), so two upstream
        // addresses differing only there hashed alike: keyOf built the
        // acquisition/policy key from String.hashCode, giving both sources
        // one key — the running relay for the first was handed to the
        // second without re-acquiring, and one's direct verdict stood for
        // the other. The key now carries the address's SHA-1 (Net.sha1,
        // as the response cache keys itself). The same address still
        // keys alike, so the preview-to-full-screen reuse is unchanged.
        String a = "http://127.0.0.1:9/live/user/pass/Aa.ts";
        String b = "http://127.0.0.1:9/live/user/pass/BB.ts";
        assertEquals(a.hashCode(), b.hashCode());   // the collision the pin exploits
        assertNotEquals(LiveRelayManager.keyOf("scope", "live", 7, a),
                LiveRelayManager.keyOf("scope", "live", 7, b));
        assertEquals(LiveRelayManager.keyOf("scope", "live", 7, a),
                LiveRelayManager.keyOf("scope", "live", 7, a));
    }

    // ---- an absurd finite temperature is no reading ------------------------------------------

    @Test public void absurdFiniteTemperatureIsNotDisplayed() throws Exception {
        // #147 refused a missing/non-finite temperature (fabricated "0°").
        // A finite one past any air temperature still displayed: 1e300
        // rounds saturated to Long.MAX_VALUE ("9223372036854775807°"), and
        // 250° in either unit is no measurement either. Earth air stays
        // within ±200 in °C and °F with wide margin (recorded extremes
        // about −128°F to 134°F), so past the bound the reading keeps the
        // last good one, as the non-finite case does. Real readings —
        // bounds included — read exactly as before.
        assertNull(Weather.temperatureText(new JSONObject("{\"temperature_2m\":1e300}")));
        assertNull(Weather.temperatureText(new JSONObject("{\"temperature_2m\":250}")));
        assertNull(Weather.temperatureText(new JSONObject("{\"temperature_2m\":-250}")));
        assertEquals("200°", Weather.temperatureText(new JSONObject("{\"temperature_2m\":200}")));
        assertEquals("-200°", Weather.temperatureText(new JSONObject("{\"temperature_2m\":-199.6}")));
        assertEquals("134°", Weather.temperatureText(new JSONObject("{\"temperature_2m\":134}")));
    }

    // ---- a redirect hop may not leave HTTPS unnoticed -----------------------------------------

    @Test public void httpsDowngradeHopIsRefusedBeforeItIsWalked() {
        // Net.once followed redirects inside HttpURLConnection and checked
        // only the FINAL url's protocol: an https API address answering
        // 302 -> http (same host) -> https passed, with the Authorization
        // header already sent over the plaintext hop. Every hop is now
        // judged before it is walked: an https-to-http hop is refused
        // unless both sides are provider art (the old exception, kept),
        // an http target between non-art addresses never passes, and
        // non-http(s) targets never pass. Ordinary https hops, relative
        // locations and art-to-art http hops read exactly as before.
        assertNull(Net.redirectTarget("https://api.themoviedb.org/3/movie/1",
                "http://api.themoviedb.org/3/movie/1"));
        assertNull(Net.redirectTarget("https://api.themoviedb.org/3/movie/1",
                "http://other.invalid/x"));
        assertNull(Net.redirectTarget("http://art-one.invalid/a.jpg",
                "http://art-two.invalid/b.jpg"));
        assertNull(Net.redirectTarget("https://api.themoviedb.org/3/movie/1", "ftp://api.themoviedb.org/x"));
        assertNull(Net.redirectTarget("https://api.themoviedb.org/3/movie/1", null));
        assertNull(Net.redirectTarget("https://api.themoviedb.org/3/movie/1", "  "));

        assertEquals("https://api.themoviedb.org/3/movie/2",
                Net.redirectTarget("https://api.themoviedb.org/3/movie/1", "/3/movie/2"));
        assertEquals("https://images.example.test/poster.jpg",
                Net.redirectTarget("https://api.themoviedb.org/3/movie/1",
                        "https://images.example.test/poster.jpg"));

        // The provider-art exception survives, both ways: register the two
        // hosts the way artwork() does, then an http hop between them passes.
        Iptv.artwork("http://art-one.invalid/a.jpg");
        Iptv.artwork("http://art-two.invalid/b.jpg");
        assertEquals("http://art-two.invalid/b.jpg",
                Net.redirectTarget("http://art-one.invalid/a.jpg", "http://art-two.invalid/b.jpg"));
        assertEquals("http://art-two.invalid/b.jpg",
                Net.redirectTarget("https://art-one.invalid/a.jpg", "http://art-two.invalid/b.jpg"));
    }

    // ---- version -----------------------------------------------------------------------------

    @Test public void versionIsIptv140() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 153"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.143'"));
    }
}
