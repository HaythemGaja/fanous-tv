package com.nareshjagriya.tvtown;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * 1.3-iptv.115 (#171): perfecting pass 59 — fresh eyes over the whole app.
 * The pass proved no new parser defect (every numeric/date reader re-probed
 * this pass refuses junk forms or reads only the app's own writes; see
 * CHANGELOG #171) and hardened the one settled reading that still rested on
 * a desktop-only probe: the two default-locale {@code %02x} hex builders
 * ({@code Net.sha1} cache/key hex and the live relay's loopback token). Hex
 * strings are compared, parsed back ({@code Long.parseLong(..., 16)}) and
 * used as file names, so they are now formatted {@code Locale.ROOT} — ASCII
 * by construction on every runtime. Probed this pass on the host JDK:
 * {@code %02x} already emits ASCII under an Arabic-digit default locale
 * (while {@code %d} localises), so these pins are characterisation pins —
 * green before and after on the host — guarding the ROOT construction;
 * Android libcore's Formatter is unverified (no TV run this pass). The
 * valid readings are unchanged: the same digest, the same token shape.
 */
public class Iptv115Pass59Test {

    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void sha1HexStaysAsciiUnderArabicLocale() {
        Locale saved = Locale.getDefault();
        try {
            Locale.setDefault(Locale.ROOT);
            String rootHex = Net.sha1("Fanous TV");
            Locale.setDefault(Locale.forLanguageTag("ar-EG"));
            String arabicHex = Net.sha1("Fanous TV");
            assertEquals(rootHex, arabicHex);
            assertTrue(arabicHex.matches("[0-9a-f]{40}"));
        } finally {
            Locale.setDefault(saved);
        }
    }

    @Test public void relayTokenStaysAsciiUnderArabicLocale() throws Exception {
        Locale saved = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"));
            try (LiveRelay relay = new LiveRelay(tmp.getRoot(), 1 << 20,
                    () -> new ByteArrayInputStream(new byte[0]))) {
                String[] parts = relay.url().split("/");
                // http://127.0.0.1:<port>/<token>/stream
                assertEquals(5, parts.length);
                assertTrue(parts[3].matches("[0-9a-f]{24}"));
            }
        } finally {
            Locale.setDefault(saved);
        }
    }

    private static String readGradle() throws Exception {
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        return null;
    }

    @Test public void versionIsIptv140() throws Exception {
        String gradle = readGradle();
        assertTrue(gradle != null && gradle.contains("versionCode 155"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.145'"));
    }
}
