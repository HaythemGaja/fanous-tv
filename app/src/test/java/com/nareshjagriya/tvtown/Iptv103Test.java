package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;

/**
 * 1.3-iptv.103 (#159): perfecting pass 48 — fresh eyes over the whole app.
 * Pins: the SVG path parser behind every line icon and app logo
 * ({@code LineIcon.parse}) was not total: an arc truncated at the end of
 * the data read its flags past the end and threw, a malformed number
 * ({@code 1e}, a lone {@code .}) threw out of the float parse, and any
 * character the skip set did not cover (tab, carriage return, a stray
 * separator) at a point where the current command read no number — after
 * a {@code Z}, say — looped forever without moving. Malformed path data
 * now parses to whatever it provably contains and always terminates;
 * valid path data (the bundled icon set, which carries no tabs) reads
 * exactly as before. Findings in CHANGELOG #159.
 */
public class Iptv103Test {

    @Test(timeout = 5000) public void tabAndCarriageReturnSeparateNumbers() {
        // SVG whitespace is space, tab, LF and CR; the parser skipped only
        // space, comma and LF, so a tab-separated path never terminated.
        assertNotNull(LineIcon.parse("M0\t0\r\nL10\t10Z"));
    }

    @Test(timeout = 5000) public void junkAfterCloseStillTerminates() {
        // After Z the command reads no number; trailing digits or a stray
        // separator used to spin on the same character forever.
        assertNotNull(LineIcon.parse("M0 0L10 10Z5;6"));
        assertNotNull(LineIcon.parse("M0 0L10 10Z;"));
    }

    @Test(timeout = 5000) public void straySeparatorBetweenNumbersTerminates() {
        // A character no branch consumes must step past itself, not repeat.
        assertNotNull(LineIcon.parse("M0;0L10 10"));
        assertNotNull(LineIcon.parse(";;;"));
        assertNotNull(LineIcon.parse(""));
    }

    @Test public void truncatedArcFlagsDoNotThrow() {
        // flag() read charAt(at++) with no end check: an arc at the very
        // end of the data (or with only one flag) threw out of parse().
        assertNotNull(LineIcon.parse("M0 0A1 1 0"));
        assertNotNull(LineIcon.parse("M0 0A1 1 0 1"));
        assertNotNull(LineIcon.parse("M0 0A1 1 0 1 1 12 12"));
    }

    @Test public void malformedNumbersDoNotThrow() {
        // num() handed the scanned run to Float.parseFloat unchecked: an
        // exponent with no digits, or a lone dot, threw NumberFormatException.
        assertNotNull(LineIcon.parse("M1e 2L3 4"));
        assertNotNull(LineIcon.parse("M1e+ 2L3 4"));
        assertNotNull(LineIcon.parse("M. 2L3 4"));
    }

    @Test(timeout = 5000) public void validPathsStillParse() {
        // The bundled shapes (arcs with both flags, closes, curves) read as
        // before: the fix only adds exits for data that never exited.
        assertNotNull(LineIcon.parse("M12 0A1 1 0 1 1 12 24L12 12Z"));
        assertNotNull(LineIcon.parse("m23.99 13.543-.007-.288c-.015-1.122-.645-6.495-.999-7.457Z"));
        assertNotNull(LineIcon.parse("M1.4 11.315l9.95.008c-.527-6.829-9.762-6.367-9.95-.008z"));
    }

    @Test public void nullPathDataReadsAsEmpty() {
        assertNotNull(LineIcon.parse(null));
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
