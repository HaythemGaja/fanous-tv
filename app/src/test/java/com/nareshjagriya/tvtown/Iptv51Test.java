package com.nareshjagriya.tvtown;

import android.view.KeyEvent;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 1.3-iptv.51 (#101–#103): the owner's pattern-dialog flow (#120 Lean TV dots lock, replacing the #101 first-OK design),
 * iPhone-style toggle switches for Pause live TV and Guest mode (with the
 * pattern-cancel revert), and the Kids mode → Guest mode visible rename. Pure entry
 * sequences are synthetic key presses, never a stored credential.
 */
public class Iptv51Test {

    private static String source(String file) throws Exception {
        String rel = "src/main/java/com/nareshjagriya/tvtown/" + file;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, rel);
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        File alt = new File("Fanous-TV/" + rel);
        if (alt.exists()) return new String(Files.readAllBytes(alt.toPath()), StandardCharsets.UTF_8);
        fail("main source not found for " + file + " from " + System.getProperty("user.dir"));
        return "";
    }

    private static ArrowPad.Entry drawn(int... arrows) {
        ArrowPad.Entry entry = ArrowPad.Entry.forNewSetup();
        for (int code : arrows) ArrowPad.dispatch(entry, code, true, 0);
        return entry;
    }

    private static final int U = KeyEvent.KEYCODE_DPAD_UP, D = KeyEvent.KEYCODE_DPAD_DOWN,
            L = KeyEvent.KEYCODE_DPAD_LEFT, R = KeyEvent.KEYCODE_DPAD_RIGHT,
            OK = KeyEvent.KEYCODE_DPAD_CENTER;

    // ---- #120 Lean TV pattern flow (replaces the #101 first-OK design) ------------

    @Test public void firstOkSubmitsAndStopsEntry() {
        ArrowPad.Entry entry = drawn(U, D, L, R);
        // #120: there are no buttons to stop at; the first OK submits the pattern.
        assertEquals(ArrowPad.Entry.Outcome.CONFIRMED,
                ArrowPad.dispatch(entry, OK, true, 0));
        assertEquals("UDLR", entry.pattern());
        assertEquals(4, entry.length());
        // Arrows keep appending (no focus highway): a further arrow extends the entry.
        assertEquals(ArrowPad.Entry.Outcome.APPENDED,
                ArrowPad.dispatch(entry, L, true, 0));
        assertEquals("UDLRL", entry.pattern());
    }

    @Test public void okConfirmsAndBackOnEmptyCancels() {
        ArrowPad.Entry done = drawn(U, D, L, R);
        assertEquals(ArrowPad.Entry.Outcome.CONFIRMED,
                ArrowPad.dispatch(done, OK, true, 0));
        assertEquals("UDLR", done.pattern());

        // #120: the only cancel is Back (or DEL) on an empty entry.
        ArrowPad.Entry empty = drawn();
        assertEquals(ArrowPad.Entry.Outcome.CANCEL,
                ArrowPad.dispatch(empty, KeyEvent.KEYCODE_BACK, true, 0));
        assertEquals(0, empty.length());
    }

    @Test public void tooShortOkKeepsTheArrowsEntered() {
        ArrowPad.Entry entry = drawn(U, D);   // below the minimum of 4
        assertEquals(ArrowPad.Entry.Outcome.TOO_SHORT,
                ArrowPad.dispatch(entry, OK, true, 0));
        assertEquals("UD", entry.pattern());   // #120: hint shown, entry kept
        // The same entry can be extended and then submitted.
        ArrowPad.dispatch(entry, L, true, 0);
        ArrowPad.dispatch(entry, R, true, 0);
        assertEquals(ArrowPad.Entry.Outcome.CONFIRMED,
                ArrowPad.dispatch(entry, OK, true, 0));
        assertEquals("UDLR", entry.pattern());
    }

    @Test public void heldOkDoesNothing() {
        ArrowPad.Entry entry = drawn(U, D, L, R);
        assertEquals(ArrowPad.Entry.Outcome.IGNORED,
                ArrowPad.dispatch(entry, OK, true, 3));   // held OK submits nothing (#55)
        assertEquals("UDLR", entry.pattern());
        assertEquals(4, entry.length());
        assertEquals(ArrowPad.Entry.Outcome.CONFIRMED,
                ArrowPad.dispatch(entry, OK, true, 0));   // first press still submits
    }

    @Test public void everyPatternPromptSharesTheLeanFlow() throws Exception {
        // verify unlocks, set/confirm choose: all share the one #120 entry machine.
        String access = source("Access.java");
        assertTrue(access.contains("ArrowPad.askUnlock(a,\"Enter your pattern\""));
        assertTrue(access.contains("ArrowPad.askNew(a,\"Choose a pattern\""));
        assertTrue(access.contains("ArrowPad.askNew(a,\"Confirm your pattern\""));
        String pad = source("ArrowPad.java");
        assertFalse(pad.contains("doneFocused"));               // .51 button machinery gone
        assertTrue(pad.contains("Outcome.TOO_SHORT"));          // too-short OK keeps its hint outcome
        assertTrue(pad.contains("Outcome.AUTO_SUBMIT"));        // unlock auto-submits at stored length
        assertFalse(pad.contains("buttonsMode"));
        assertTrue(ArrowPad.unlockHint(false).contains("OK when finished"));
        assertTrue(ArrowPad.newSetupHint().contains("Back deletes the last arrow"));
        assertFalse(ArrowPad.newSetupHint().contains("hold OK"));
        assertFalse(ArrowPad.newSetupHint().contains("Done or Cancel"));
    }

    // ---- #102 toggle switch -------------------------------------------------------

    @Test public void toggleKnobSitsRightWhenOnAndLeftWhenOff() {
        assertEquals(1f, ToggleSwitch.knobFraction(true), 0.0001f);
        assertEquals(0f, ToggleSwitch.knobFraction(false), 0.0001f);
        assertEquals(0.5f, ToggleSwitch.slideFraction(0f, 1f, 0.5f), 0.0001f);
        assertEquals(0.25f, ToggleSwitch.slideFraction(1f, 0f, 0.75f), 0.0001f);
        assertEquals(0f, ToggleSwitch.slideFraction(0f, 1f, -1f), 0.0001f);   // clamped
        assertEquals(1f, ToggleSwitch.slideFraction(0f, 1f, 2f), 0.0001f);    // clamped
        assertEquals(ToggleSwitch.ON_TRACK, ToggleSwitch.lerpColor(ToggleSwitch.OFF_TRACK, ToggleSwitch.ON_TRACK, 1f));
        assertEquals(ToggleSwitch.OFF_TRACK, ToggleSwitch.lerpColor(ToggleSwitch.OFF_TRACK, ToggleSwitch.ON_TRACK, 0f));
        assertEquals(0xFFD4A64A, ToggleSwitch.ON_TRACK);          // NoirKit gold, not iOS green (#102 choice)
        assertEquals(NoirKit.GOLD, ToggleSwitch.ON_TRACK);
        assertFalse(ToggleSwitch.ON_TRACK == ToggleSwitch.OFF_TRACK);
        int off = ToggleSwitch.OFF_TRACK;                          // warm gray: red > green > blue
        assertTrue(((off >> 16) & 0xFF) > ((off >> 8) & 0xFF));
        assertTrue(((off >> 8) & 0xFF) > (off & 0xFF));
    }

    @Test public void toggleSwitchDrawsPillSlidingKnobAndGoldFrame() throws Exception {
        String sw = source("ToggleSwitch.java");
        assertTrue(sw.contains("drawRoundRect(pill"));       // the pill track
        assertTrue(sw.contains("drawCircle(kx"));            // the knob, positioned by progress
        assertTrue(sw.contains("ValueAnimator"));            // knob slides on change
        assertTrue(sw.contains("slideFraction"));
        assertTrue(sw.contains("hasFocus()"));               // focused pill…
        assertTrue(count(sw, "drawRoundRect") >= 3);         // …in a gold double-frame (pill outline + frame + inner)
        String frame = source("DoubleFrameDrawable.java");
        assertTrue(frame.contains("0xFFD4A64A"));            // gold double-frame for the plain rows
        assertTrue(count(frame, "drawRoundRect") >= 2);
    }

    @Test public void pauseToggleFlipsAndOffKeepsTheImmediateEffect() throws Exception {
        String home = source("HomeView.java");
        assertTrue(home.contains("new ToggleSwitch(a)"));                       // pill switch row
        assertTrue(home.contains("if (!nowOn) LiveRelayManager.bufferingTurnedOff()"));   // #94 stands
        assertTrue(home.contains("sw.setOn(nowOn, true)"));                     // animated flip
        assertTrue(home.contains("DialogConfirm.pauseRows(nowOn, sizes"));      // sizes stay as rows under it
        assertTrue(home.contains("Buffer set to "));                            // size change still told at once
        // The Customize row itself shows the state at a glance (#102).
        assertEquals("On · Buffer 256 MB", SettingsValues.pause(true, 256));
        assertEquals("Off", SettingsValues.pause(false, 256));
        // #128: the row now shows the effective (room-clamped) buffer via pauseEffective.
        assertTrue(home.contains("SettingsValues.pauseEffective(p.getBoolean(\"enabled\", true), p.getInt(\"mb\", 256), effective)"));
    }

    @Test public void guestTogglePatternCancelRevertsToTheTrueState() throws Exception {
        String guest = source("GuestMode.java");
        assertTrue(guest.contains("static void change(Activity a, boolean requested, Runnable done, Runnable cancelled)"));
        assertTrue(guest.contains("Access.verify(a, commit, cancelled)"));
        assertTrue(guest.contains("Access.setPin(a, commit, cancelled)"));
        assertTrue(guest.contains("cancelled.run()"));   // failed commit also reverts, nothing stored
        String access = source("Access.java");
        assertTrue(access.contains("static void setPin(Activity a,Runnable done,Runnable cancelled)"));
        assertTrue(access.contains("},cancelled),cancelled);"));

        String home = source("HomeView.java");
        // OK dismisses, asks for the pattern; success recreates, cancel reopens the dialog
        // painted from GuestMode.enabled — the switch can never rest on a false state.
        assertTrue(home.contains("GuestMode.change(a, requested, () -> a.recreate(), () -> kidsSettings())"));
        assertTrue(home.contains("sw.setOn(guest, false)"));   // initial paint is the stored truth
        // Approved categories and the watch list rows remain underneath, rules unchanged.
        assertTrue(home.contains("\"Approved categories…\""));
        assertTrue(home.contains("\"Approve categories…\""));
        assertTrue(home.contains("\"Guest watch list…\""));
        assertTrue(home.contains("kidsCategories(a)"));
        assertTrue(home.contains("kidsWatchListDialog(a)"));
    }

    // ---- #103 Kids mode -> Guest mode ----------------------------------------------

    @Test public void guestModeTitlesAndHintsUseTheNewName() {
        assertEquals("Guest mode · on", DialogConfirm.kidsModeTitle(true));
        assertEquals("Guest mode · off", DialogConfirm.kidsModeTitle(false));
        assertTrue(DialogConfirm.kidsModeHint(true).contains("pattern"));
        assertTrue(DialogConfirm.kidsModeHint(false).contains("approved"));
        assertTrue(DialogConfirm.kidsModeHint(false).contains("pattern"));
        assertEquals("Read-only in Guest mode.", DialogConfirm.kidsWatchMessage(true));
        assertEquals("Guest mode", DialogConfirm.byId("kids-mode").title);
        assertEquals("Guest watch list", DialogConfirm.byId("kids-watch-list").title);
    }

    @Test public void noVisibleKidsModeStringRemains() throws Exception {
        // String literals only: comments may keep the old name where they describe the past.
        String[] oldVisible = {"\"Kids mode\"", "\"Kids watch list\"", "in Kids mode.\"",
                "kids watch list\"", "Kids watch list.\""};
        for (String file : new String[]{"HomeView.java", "DialogConfirm.java", "Access.java",
                "TitleActivity.java", "LiveTvActivity.java", "IptvPlayback.java", "GuestMode.java"}) {
            String src = source(file);
            for (String old : oldVisible)
                assertFalse(file + " still shows " + old, src.contains(old));
        }
        // The rename landed where the owner sees it.
        assertTrue(source("HomeView.java").contains("L10n.t(\"Guest mode\")"));
        assertTrue(source("HomeView.java").contains("\"Guest watch list\""));
        assertTrue(source("Access.java").contains("\"Not available in Guest mode.\""));
        assertTrue(source("TitleActivity.java").contains("\"Not available in Guest mode.\""));
        assertTrue(source("TitleActivity.java").contains("\"✓ Guest watch list\""));
        assertTrue(source("TitleActivity.java").contains("\"Added to the guest watch list.\""));
        assertTrue(source("LiveTvActivity.java").contains("\"Add to guest watch list\""));
        assertTrue(source("LiveTvActivity.java").contains("\"Could not change the guest watch list.\""));
        assertTrue(source("IptvPlayback.java").contains("\"Not available in Guest mode.\""));
        assertNotNull(DialogConfirm.byId("kids-mode"));
    }

    private static int count(String haystack, String needle) {
        int n = 0, i = 0;
        while ((i = haystack.indexOf(needle, i)) >= 0) { n++; i += needle.length(); }
        return n;
    }
}
