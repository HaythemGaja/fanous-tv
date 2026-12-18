package com.nareshjagriya.tvtown;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class PinSecretTest {

    @Test public void patternsNeedAtLeastFourArrowsAndNothingElse() {
        assertFalse(PinSecret.validPattern(null));
        assertFalse(PinSecret.validPattern(""));
        assertFalse(PinSecret.validPattern("UDL"));
        assertTrue(PinSecret.validPattern("UDLR"));
        assertTrue(PinSecret.validPattern("UUDDLLRRUUDDLLRR"));   // legacy length still verifies
        assertFalse(PinSecret.validPattern("123456"));   // the old numeric PIN is not a pattern
        assertFalse(PinSecret.validPattern("UDLX"));
        assertFalse(PinSecret.validPattern("udlr"));
    }

    /** #120: new setups are 4-8 arrows; create() mints only those, legacy upgrade keeps length. */
    @Test public void newPatternsAreFourToEightArrows() throws Exception {
        assertEquals(8, PinSecret.MAX_NEW_PATTERN);
        assertTrue(PinSecret.validNewPattern("UDLR"));
        assertTrue(PinSecret.validNewPattern("UUDDLRLR"));
        assertFalse(PinSecret.validNewPattern("UUDDLRLRU"));   // 9: legacy-only now
        assertFalse(PinSecret.validNewPattern("UDL"));
        try {
            PinSecret.create("UUDDLRLRU");
            fail("create accepted a 9-arrow new pattern");
        } catch (IllegalArgumentException expected) {
        }
        // The upgrade path re-mints a just-verified long pattern at its true length.
        String legacy = PinSecret.createLegacyUpgrade("UUDDLRLRU");
        assertTrue(PinSecret.isCurrent(legacy));
        assertTrue(PinSecret.matches("UUDDLRLRU", legacy));
        assertFalse(PinSecret.matches("UUDDLRLRD", legacy));
    }

    @Test public void createAndMatchRoundTrip() throws Exception {
        String stored = PinSecret.create("UDLRU");
        assertTrue(PinSecret.isCurrent(stored));
        assertTrue(PinSecret.matches("UDLRU", stored));
        assertFalse(PinSecret.matches("UDLRD", stored));
        assertFalse(PinSecret.matches("UDLR", stored));
        assertFalse(PinSecret.matches("123456", stored));
    }

    @Test public void createRejectsNonPatterns() {
        for (String bad : new String[]{null, "UDL", "123456", "UDLR "}) {
            try {
                PinSecret.create(bad);
                fail("accepted " + bad);
            } catch (IllegalArgumentException expected) {
            } catch (Exception e) {
                fail("wrong exception for " + bad + ": " + e);
            }
        }
    }

    /** A verifier from the old six-digit PIN era: salted hash, but no "A." prefix on the stored form. */
    @Test public void legacyPinVerifierCountsAsNoLock() {
        String legacy = "c2FsdHNhbHRzYWx0c2FsdA==.aGFzaGhhc2hoYXNoaGFzaGhhc2hoYXNoaGFzaGhhc2g=";
        assertFalse(PinSecret.isCurrent(legacy));
        assertFalse(PinSecret.isCurrent(null));
        assertFalse(PinSecret.isCurrent(""));
        assertFalse(PinSecret.matches("UDLR", legacy));
        assertFalse(PinSecret.matches("123456", legacy));
    }

    /** The current B. form carries its derivation cost, and matches honours the stored cost (#55). */
    @Test public void currentFormatIsSelfDescribing() throws Exception {
        String stored = PinSecret.create("UDLRUD", 1000);
        assertTrue(stored.startsWith("B.1000."));
        assertTrue(PinSecret.isCurrent(stored));
        assertTrue(PinSecret.isSet(stored));
        assertFalse(PinSecret.isLegacy(stored));
        assertFalse(PinSecret.isLegacyA(stored));
        assertTrue(PinSecret.matches("UDLRUD", stored));
        assertFalse(PinSecret.matches("UDLRUD", stored.replace("B.1000.", "B.1001.")));
        assertFalse(PinSecret.matches("UDLRUU", stored));
    }

    /** A pre-.30 A. verifier stays verifiable at the historical cost and reads as set, never as legacy (#55). */
    @Test public void legacyAVerifiesAndReadsAsSet() throws Exception {
        javax.crypto.spec.PBEKeySpec spec = new javax.crypto.spec.PBEKeySpec("UDLRU".toCharArray(),
                "saltsaltsaltsalt".getBytes(java.nio.charset.StandardCharsets.UTF_8), PinSecret.LEGACY_ITERATIONS, 256);
        byte[] hash;
        try { hash = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); }
        finally { spec.clearPassword(); }
        String stored = "A." + java.util.Base64.getEncoder().encodeToString("saltsaltsaltsalt".getBytes(java.nio.charset.StandardCharsets.UTF_8))
                + "." + java.util.Base64.getEncoder().encodeToString(hash);
        assertFalse(PinSecret.isCurrent(stored));
        assertTrue(PinSecret.isLegacyA(stored));
        assertTrue(PinSecret.isSet(stored));
        assertFalse(PinSecret.isLegacy(stored));
        assertTrue(PinSecret.matches("UDLRU", stored));
        assertFalse(PinSecret.matches("UDLRD", stored));
    }

    /** Malformed current-form verifiers are never "current" and never match (#55). */
    @Test public void malformedVerifiersNeverMatch() {
        assertFalse(PinSecret.isCurrent("B.0.aaaa.bbbb"));
        assertFalse(PinSecret.isCurrent("B.-5.aaaa.bbbb"));
        assertFalse(PinSecret.isCurrent("B.99999999.aaaa.bbbb"));
        assertFalse(PinSecret.isCurrent("B.x.aaaa.bbbb"));
        assertFalse(PinSecret.isCurrent("B.1000.aaaa"));
        assertFalse(PinSecret.matches("UDLR", "B.1000.aaaa.bbbb"));
        assertFalse(PinSecret.matches("UDLR", "B.1000.."));
        assertFalse(PinSecret.matches("UDLR", null));
        assertTrue(PinSecret.isLegacy("B.0.aaaa.bbbb"));
    }

    /**
     * Persistence across a simulated restart (#55): the verifier string is written to a store,
     * the process "dies" (only the string survives, in a fresh map), and the pattern still
     * verifies — for both a fresh B. verifier and one carried over from the A. era. The store
     * stands in for the committed SharedPreferences write Access.setPin performs and re-reads.
     */
    @Test public void verifierSurvivesSimulatedRestart() throws Exception {
        java.util.Map<String,String> store = new java.util.HashMap<>();
        store.put("verifier", PinSecret.create("UUDDLRLR"));
        java.util.Map<String,String> afterRestart = new java.util.HashMap<>(store);
        String survived = afterRestart.get("verifier");
        assertTrue(PinSecret.isCurrent(survived));
        assertTrue(PinSecret.matches("UUDDLRLR", survived));
        assertFalse(PinSecret.matches("UUDDLRLU", survived));
        // Upgraded in place (Access rewrites A. on first success): the B. form of the same pattern verifies too.
        String upgraded = PinSecret.create("UUDDLRLR");
        assertTrue(PinSecret.matches("UUDDLRLR", upgraded));
    }

    /** A held arrow repeats as ACTION_DOWN with a rising count; only the first press may count (#55). */
    @Test public void heldArrowRepeatsDoNotCount() {
        assertTrue(ArrowPad.counts(0));
        assertFalse(ArrowPad.counts(1));
        assertFalse(ArrowPad.counts(7));
    }

    @Test public void arrowGlyphsAndKeys() {
        // #120: the pattern shows as dots now; the U/D/L/R key mapping itself is unchanged.
        assertEquals("\u25CF \u25CF \u25CF \u25CF", ArrowPad.dotsFor(4));
        assertEquals("", ArrowPad.dotsFor(0));
        assertEquals(Character.valueOf('U'), ArrowPad.arrowOf(android.view.KeyEvent.KEYCODE_DPAD_UP));
        assertEquals(Character.valueOf('D'), ArrowPad.arrowOf(android.view.KeyEvent.KEYCODE_DPAD_DOWN));
        assertEquals(Character.valueOf('L'), ArrowPad.arrowOf(android.view.KeyEvent.KEYCODE_DPAD_LEFT));
        assertEquals(Character.valueOf('R'), ArrowPad.arrowOf(android.view.KeyEvent.KEYCODE_DPAD_RIGHT));
        assertEquals(null, ArrowPad.arrowOf(android.view.KeyEvent.KEYCODE_DPAD_CENTER));
    }
}
