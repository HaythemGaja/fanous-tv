package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.view.KeyEvent;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 1.3-iptv.74 (#130): the owner-reported pattern-lock defects — no visible way to reset
 * or remove the pattern, and setting a new one never visibly asked to confirm it.
 * Pins: the confirm ask is unmistakable on every set path (choose + confirm, no
 * auto-submit, dots reset, mismatch restarts); Change/Remove lead the Parental
 * controls menu and stand directly in Settings; removal clears the verifier and
 * every lock. Root-cause findings are in the CHANGELOG #130 entry.
 */
public class Iptv74Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    private static int occurrences(String text, String needle) {
        int n = 0, from = 0;
        while ((from = text.indexOf(needle, from)) >= 0) { n++; from += needle.length(); }
        return n;
    }

    private static final int U = KeyEvent.KEYCODE_DPAD_UP, D = KeyEvent.KEYCODE_DPAD_DOWN,
            L = KeyEvent.KEYCODE_DPAD_LEFT, R = KeyEvent.KEYCODE_DPAD_RIGHT,
            OK = KeyEvent.KEYCODE_DPAD_CENTER;

    // ---- the confirm ask is unmistakable ------------------------------------

    /** Setup/confirm never auto-submits: every arrow appends, only OK confirms. */
    @Test public void setupEntryNeverAutoSubmits() {
        ArrowPad.Entry entry = ArrowPad.Entry.forNewSetup();
        assertEquals(0, entry.autoLength());
        for (int code : new int[]{U, D, L, R, U, D, L, R})
            assertEquals(ArrowPad.Entry.Outcome.APPENDED,
                    ArrowPad.dispatch(entry, code, true, 0));
        assertEquals(8, entry.length());
        assertEquals(ArrowPad.Entry.Outcome.APPENDED,
                ArrowPad.dispatch(entry, U, true, 0));   // capped at 8, still no submit
        assertEquals(ArrowPad.Entry.Outcome.CONFIRMED,
                ArrowPad.dispatch(entry, OK, true, 0));
    }

    /** The confirming entry starts empty: a fresh entry per step, so the dots reset. */
    @Test public void confirmEntryStartsWithEmptyDots() {
        ArrowPad.Entry first = ArrowPad.Entry.forNewSetup();
        ArrowPad.dispatch(first, U, true, 0);
        ArrowPad.dispatch(first, D, true, 0);
        assertEquals("\u25CF \u25CF", ArrowPad.dotsFor(first.length()));
        ArrowPad.Entry second = ArrowPad.Entry.forNewSetup();
        assertEquals(0, second.length());
        assertEquals("", ArrowPad.dotsFor(second.length()));
        assertEquals("No pattern entered", ArrowPad.enteredDescription(second.length()));
    }

    /** Choose and Confirm say so in their bodies, not only in the dialog title. */
    @Test public void confirmStepIsNamedInItsBody() {
        assertTrue(ArrowPad.newSetupHint().contains("OK to continue"));
        assertTrue(ArrowPad.confirmSetupHint().contains("Confirm your pattern: enter the same arrows again."));
        assertTrue(ArrowPad.confirmSetupHint().contains("OK to finish"));
        assertFalse(ArrowPad.newSetupHint().equals(ArrowPad.confirmSetupHint()));
        assertTrue(ArrowPad.confirmSetupHint().contains("Back deletes the last arrow"));
        assertFalse(ArrowPad.confirmSetupHint().contains("\u2191"));   // dots only, no glyphs
    }

    /** Both setup steps state the only forgotten-pattern recovery, plainly. */
    @Test public void setupHintsStateThereIsNoReset() {
        for (String hint : new String[]{ArrowPad.newSetupHint(), ArrowPad.confirmSetupHint()}) {
            assertTrue(hint, hint.contains("If you forget it there is no reset"));
            assertTrue(hint, hint.contains("clear the app data in Android settings to remove it"));
            assertTrue(hint, hint.contains("your sources and settings are erased with it"));
        }
    }

    // ---- confirm is required on every set path --------------------------------

    /** setPin asks twice, restarts whole on mismatch, and says so in a long toast. */
    @Test public void setPinAsksTwiceAndRestartsOnMismatch() throws Exception {
        String access = source("Access.java");
        assertTrue(access.contains("ArrowPad.askNew(a,\"Choose a pattern\",ArrowPad.newSetupHint()"));
        assertTrue(access.contains("ArrowPad.askNew(a,\"Confirm your pattern\",ArrowPad.confirmSetupHint()"));
        assertTrue(access.contains("if (!first.equals(second))"));
        assertTrue(access.contains("Start again: choose a pattern, then confirm it."));
        assertTrue(access.contains("Toast.LENGTH_LONG"));
        assertTrue(access.contains("setPin(a,done,cancelled); return;"));   // whole flow restarts
        // The two entries really are compared: differing arrows are not a match.
        ArrowPad.Entry first = ArrowPad.Entry.forNewSetup();
        ArrowPad.Entry second = ArrowPad.Entry.forNewSetup();
        for (int code : new int[]{U, D, L, R}) ArrowPad.dispatch(first, code, true, 0);
        for (int code : new int[]{U, D, L, D}) ArrowPad.dispatch(second, code, true, 0);
        assertFalse(first.pattern().equals(second.pattern()));
    }

    /** No set path bypasses the confirm: verifier creation exists only inside Access.setPin. */
    @Test public void everySetPathFunnelsThroughTheConfirm() throws Exception {
        String relDir = "src/main/java/com/nareshjagriya/tvtown";
        File dir = null;
        for (String root : new String[]{".", "app", "..", "../app", "Fanous-TV"}) {
            File candidate = new File(root, relDir);
            if (candidate.isDirectory()) { dir = candidate; break; }
        }
        assertTrue("main source dir not found", dir != null);
        for (File f : dir.listFiles()) {
            if (!f.getName().endsWith(".java")) continue;
            String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            if (f.getName().equals("Access.java"))
                assertTrue(text.contains("PinSecret.create(first)"));   // the one mint, in setPin
            else
                assertFalse(f.getName() + " mints a verifier outside Access.setPin",
                        text.contains("PinSecret.create("));
        }
        // Each first-lock / change caller still enters through setPin or its shared flows.
        assertTrue(source("GuestMode.java").contains("Access.setPin(a, commit, cancelled)"));
        assertTrue(source("Customize.java").contains("Access.setPin(a,apply)"));   // restrictions editor first lock
        assertTrue(occurrences(source("LiveTvActivity.java"), "Access.setPin(act, apply)") >= 2);
        String access = source("Access.java");
        assertTrue(access.contains("setPin(a,yes,no)"));               // Access.gate Guest re-arm
        assertTrue(access.contains("setPin(a,apply)"));               // toggleItemLock first lock
        assertTrue(access.contains("static void changePattern(Activity a,Runnable done,Runnable cancelled)"));
        assertTrue(access.contains("verify(a,() -> setPin(a,done,cancelled),cancelled)"));   // change verifies first
    }

    // ---- Change/Remove rows: present, first, reachable -------------------------

    /** With a pattern set, Change and Remove lead the Parental controls menu. */
    @Test public void parentalMenuLeadsWithChangeAndRemove() {
        List<String> labels = Customize.menuLabels(true);
        assertEquals(7, labels.size());
        assertEquals("Change lock pattern", labels.get(0));
        assertEquals("Remove lock pattern", labels.get(1));
        assertEquals("Relock protected features", labels.get(2));
        assertEquals("Launcher restrictions", labels.get(3));
        assertEquals("Installed apps", labels.get(4));
        assertEquals("Content restrictions", labels.get(5));
        assertEquals("Individual settings", labels.get(6));
        // First screenful on any dialog height: the pattern rows never sit below the fold.
        assertTrue(labels.indexOf("Change lock pattern") < 2);
        assertTrue(labels.indexOf("Remove lock pattern") < 2);
    }

    /** Without a pattern the menu offers Create first and no Change/Remove/Relock. */
    @Test public void parentalMenuWithoutPatternOffersCreateOnly() {
        List<String> labels = Customize.menuLabels(false);
        assertEquals(Arrays.asList("Create lock pattern", "Launcher restrictions", "Installed apps",
                "Content restrictions", "Individual settings"), labels);
        assertFalse(labels.contains("Remove lock pattern"));
        assertFalse(labels.contains("Change lock pattern"));
    }

    /** The menu dialog is the scrollable D-pad list, fed from the pure construction. */
    @Test public void parentalMenuDialogUsesThePureConstruction() throws Exception {
        String customize = source("Customize.java");
        assertTrue(customize.contains("menuLabels(patternSet)"));
        assertTrue(customize.contains(".setItems(options.toArray(new String[0])"));
        assertTrue(customize.contains("Access.changePattern(a,() -> menu(a,afterClose),() -> menu(a,afterClose))"));
        assertTrue(customize.contains("Access.removePatternFlow(a,() -> a.recreate(),() -> menu(a,afterClose))"));
    }

    /** Settings carries the same rows directly, gated on a set pattern, with arrows. */
    @Test public void settingsRowsStandDirectlyBesideParentalControls() throws Exception {
        String home = source("HomeView.java");
        assertTrue(home.contains("L10n.t(\"Change lock pattern\")"));
        assertTrue(home.contains("SettingsCatalog.CHANGE_PATTERN"));
        assertTrue(home.contains("L10n.t(\"Remove lock pattern\")"));
        assertTrue(home.contains("SettingsCatalog.REMOVE_PATTERN"));
        assertTrue(home.contains("Access.changePattern((android.app.Activity)getContext()"));
        assertTrue(home.contains("Access.removePatternFlow((android.app.Activity)getContext()"));
        assertTrue(Arrays.asList(SettingsCatalog.MORE).contains(SettingsCatalog.CHANGE_PATTERN));
        assertTrue(Arrays.asList(SettingsCatalog.MORE).contains(SettingsCatalog.REMOVE_PATTERN));
        // Not individually-restrictable settings: excluded from Individual settings like ACCESS.
        Map<String, String> m = new LinkedHashMap<>();
        SettingsCatalog.remember(m, SettingsCatalog.CHANGE_PATTERN, "Change lock pattern", true);
        SettingsCatalog.remember(m, SettingsCatalog.REMOVE_PATTERN, "Remove lock pattern", true);
        assertTrue(m.isEmpty());
    }

    // ---- removal clears verifier + locks ---------------------------------------

    /** The removal set is exactly the verifier, its length, dead keys and every lock flag. */
    @Test public void patternRemovalClearsVerifierAndEveryLock() {
        Map<String, Object> all = new HashMap<>();
        all.put("verifier", "B.fixture");
        all.put("verifier_len", 6);
        all.put("retry_after", 1L);
        all.put("failed", 2);
        all.put("lock/settings", Boolean.TRUE);
        all.put("lock/title/live/3", Boolean.TRUE);
        all.put("hide/discover", Boolean.TRUE);
        all.put("name/lock/settings", "Settings");
        all.put("version", 9L);
        List<String> keys = Access.patternRemovalKeys(all);
        assertTrue(keys.contains("verifier"));
        assertTrue(keys.contains("verifier_len"));
        assertTrue(keys.contains("retry_after"));
        assertTrue(keys.contains("failed"));
        assertTrue(keys.contains("lock/settings"));
        assertTrue(keys.contains("lock/title/live/3"));
        assertFalse(keys.contains("hide/discover"));
        assertFalse(keys.contains("name/lock/settings"));
        assertFalse(keys.contains("version"));
        assertEquals(6, keys.size());
        assertEquals(4, Access.patternRemovalKeys(null).size());
    }

    /** Remove verifies, then confirms, then clears — one flow shared by menu and Settings. */
    @Test public void removeFlowVerifiesConfirmsThenClears() throws Exception {
        String access = source("Access.java");
        assertTrue(access.contains("static boolean removePattern(Context c)"));
        assertTrue(access.contains("patternRemovalKeys(prefs(c).getAll())"));
        assertTrue(access.contains(".putLong(\"version\",persistedVersion(c)+1).commit()"));
        assertTrue(access.contains("static void removePatternFlow(Activity a,Runnable removed,Runnable cancelled)"));
        assertTrue(access.contains("verify(a,() -> Access.dialog(a).setTitle(\"Remove lock pattern and unlock everything?\")"));
        assertTrue(access.contains(".setPositiveButton(\"Remove pattern\""));
        assertTrue(access.contains("if (!removePattern(a))"));   // #133: the commit result is checked; a refusal toasts and cancels
        assertTrue(access.contains(".setMessage(\"Your pattern and every lock will be cleared. This cannot be undone.\")"));
    }

    // ---- version ----------------------------------------------------------------

    @Test public void versionIsIptv74() throws Exception {
        // The unit-test working dir is the app module: its build.gradle sits beside it.
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 155"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.145'"));
    }
}
