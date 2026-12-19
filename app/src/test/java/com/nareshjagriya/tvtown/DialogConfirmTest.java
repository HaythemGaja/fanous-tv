package com.nareshjagriya.tvtown;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;

import org.junit.Test;
import static org.junit.Assert.*;

/**
 * #68: every dialog reachable from Customize Fanous TV (and the long-press/title flows
 * gating on the pattern) must be confirmable with the remote — a visible Done/apply
 * control, a list pick that is itself the action, or an information-only dialog that
 * asks for nothing. One test per dialog fixed here, plus a sweep over the inventory in
 * {@link DialogConfirm} and source checks that the fixed call sites are wired as claimed.
 * No credential material appears in any fixture.
 */
public class DialogConfirmTest {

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

    // ---- fixed: HomeView.kidsCategoryKind multi-choice ("Approve · kind") -------------------

    @Test public void kidsApproveTogglesAreToldImmediateAndFinishOnDone() throws Exception {
        // Toggles save as ticked; the dialog now says so and carries a visible Done.
        assertTrue(DialogConfirm.KIDS_APPROVE_MESSAGE.contains("apply as you tick"));
        assertTrue(DialogConfirm.KIDS_APPROVE_MESSAGE.contains("Done"));
        assertEquals("Done", DialogConfirm.DONE);
        DialogConfirm.Spec spec = DialogConfirm.byId("kids-approve-multi");
        assertNotNull(spec);
        assertEquals(DialogConfirm.Mode.TOGGLE_DONE, spec.mode);
        assertTrue(spec.told);
        assertTrue(DialogConfirm.confirmable(spec));
        String home = source("HomeView.java");
        assertTrue(home.contains("b.setPositiveButton(DialogConfirm.DONE, null)"));
        assertTrue(home.contains("b.setCustomTitle(Access.listTitle(a, \"Approve · \" + kindName, DialogConfirm.KIDS_APPROVE_MESSAGE))"));
        // The per-tick save itself is unchanged.
        assertTrue(home.contains("GuestMode.category(a, account.scope, kind, rows.get(which)[0], isChecked)"));
    }

    // ---- fixed: HomeView.kidsCategoryKind read-only branch (Kids mode) ----------------------

    @Test public void kidsApproveReadOnlyPickReopensInsteadOfSilentlyClosing() throws Exception {
        DialogConfirm.Spec spec = DialogConfirm.byId("kids-approve-readonly");
        assertNotNull(spec);
        assertTrue(DialogConfirm.confirmable(spec));
        String home = source("HomeView.java");
        // A pick in the read-only list reopens it; the old null-listener silent close is gone.
        assertTrue(home.contains("kidsCategoryKind(a, kind, kindName, kidsLocked)"));
        assertFalse(home.contains("b.setItems(names, null)"));
        // #99: read-only state rides in the title with one short line, rows visible.
        assertTrue(home.contains("b.setTitle(\"Approve · \" + kindName + \" · read-only\")"));
        assertFalse(home.contains("b.setMessage(\"Read-only in Guest mode.\")"));
    }

    // ---- fixed: HomeView.kidsWatchListDialog in Kids mode ----------------------------------

    @Test public void kidsWatchListInKidsModeIsReadOnlyAndReopensOnPick() throws Exception {
        // #99: one short line either way, so the watch-list rows cannot be hidden.
        String kids = DialogConfirm.kidsWatchMessage(true);
        assertEquals("Read-only in Guest mode.", kids);
        String normal = DialogConfirm.kidsWatchMessage(false);
        assertTrue(normal.contains("Choose one to remove it"));
        String home = source("HomeView.java");
        assertTrue(home.contains("DialogConfirm.kidsWatchMessage(kids)"));
        assertTrue(home.contains("if (kids) { kidsWatchListDialog(a); return; }"));
        assertFalse(home.contains("if (kids) return;"));
        // Normal mode still confirms a removal through its own Remove button.
        assertTrue(home.contains(".setPositiveButton(\"Remove\""));
    }

    // ---- kids enter/leave gate unchanged (HomeView.kidsSettings -> GuestMode.change) -------

    @Test public void kidsEnterLeavePatternGateIsUnchanged() throws Exception {
        // Confirmability fix only: both transitions still verify (or first-set) the pattern.
        String guest = source("GuestMode.java");
        assertTrue(guest.contains("Access.verify(a, commit, cancelled"));
        assertTrue(guest.contains("Access.setPin(a, commit, cancelled)"));
        assertFalse(guest.contains("putBoolean(\"enabled\", requested).commit()\n        };\n        if"));
        DialogConfirm.Spec spec = DialogConfirm.byId("kids-mode");
        assertNotNull(spec);
        assertTrue(DialogConfirm.confirmable(spec));
    }

    // ---- fixed: HomeView.pauseLiveSettings informational last row --------------------------

    @Test public void pauseLiveRowsAreOnlyRealChoices() {
        int[] sizes = {64, 128, 256, 512, 1024};
        String[] rows = DialogConfirm.pauseRows(true, sizes, 256);
        assertEquals(sizes.length + 1, rows.length);
        // #94: the toggle row is the action, not the state.
        assertEquals("Turn buffering off", rows[0]);
        assertEquals("Buffer 256 MB  ✓", rows[3]);
        assertEquals("Turn buffering on", DialogConfirm.pauseRows(false, sizes, 256)[0]);
        for (String row : rows) assertFalse(row, row.startsWith("A new size applies"));
        // #99: state in the title, one short hint line — the rows can no longer be
        // pushed out of sight by a three-line message (the Mi Box photo, #99).
        assertEquals("Pause live TV · buffering on · 256 MB", DialogConfirm.pauseTitle(true, 256));
        assertEquals("Pause live TV · buffering off · 512 MB", DialogConfirm.pauseTitle(false, 512));
        String hint = DialogConfirm.pauseHint();
        assertFalse(hint.contains("\n"));
        assertTrue(hint.length() <= 60);
        assertTrue(hint.contains("Off applies now"));
        assertTrue(hint.contains("next channel"));
    }

    // ---- fixed: Customize.edit single-choice ("row name" restrictions) ---------------------

    @Test public void customizeEditStagesThePickUntilDone() throws Exception {
        DialogConfirm.StagedChoice staged = new DialogConfirm.StagedChoice(0);
        staged.pick(2);
        assertEquals(2, staged.staged());
        assertEquals(0, staged.applied());   // picking alone applies nothing
        assertTrue(staged.dirty());
        staged.pick(1);
        assertEquals(1, staged.apply());     // Done applies the latest pick
        assertEquals(1, staged.applied());
        assertFalse(staged.dirty());
        staged.pick(2);
        staged.discard();                    // Back applies nothing
        assertEquals(1, staged.staged());
        assertEquals(1, staged.applied());

        DialogConfirm.Spec spec = DialogConfirm.byId("customize-edit");
        assertNotNull(spec);
        assertEquals(DialogConfirm.Mode.STAGED_DONE, spec.mode);
        assertTrue(DialogConfirm.confirmable(spec));
        String customize = source("Customize.java");
        assertTrue(customize.contains("setPositiveButton(DialogConfirm.DONE"));
        assertTrue(customize.contains("staged.pick(i)"));
        assertTrue(customize.contains("staged.discard()"));
        // The lock-with-no-pattern path still creates the pattern before applying.
        assertTrue(customize.contains("Access.setPin(a,apply)"));
    }

    // ---- fixed: LiveTvActivity.channelOrderDialog single-choice ----------------------------

    @Test public void liveChannelOrderStagesThePickUntilDone() throws Exception {
        DialogConfirm.StagedChoice staged = new DialogConfirm.StagedChoice(1);
        assertFalse(staged.dirty());
        staged.pick(3);
        assertEquals(1, staged.applied());   // no save has happened yet
        assertEquals(3, staged.apply());
        assertEquals(3, staged.applied());

        DialogConfirm.Spec spec = DialogConfirm.byId("live-channel-order");
        assertNotNull(spec);
        assertEquals(DialogConfirm.Mode.STAGED_DONE, spec.mode);
        assertTrue(DialogConfirm.confirmable(spec));
        String live = source("LiveTvActivity.java");
        assertTrue(live.contains("setPositiveButton(DialogConfirm.DONE"));
        assertTrue(live.contains("staged.pick(i)"));
        assertTrue(live.contains("ChannelOrder.saveSortMode(act, scope, i)"));
    }

    // ---- sweep: no in-scope dialog is unconfirmable -----------------------------------------

    @Test public void sweepNoInScopeDialogIsUnconfirmable() throws Exception {
        Set<String> fixed = new HashSet<>();
        for (String id : new String[]{"kids-approve-multi", "kids-approve-readonly",
                "kids-watch-list", "pause-live", "customize-edit", "live-channel-order"})
            fixed.add(id);
        Set<String> seen = new HashSet<>();
        for (DialogConfirm.Spec s : DialogConfirm.INVENTORY) {
            assertNotNull(s.id, s);
            assertTrue("duplicate inventory id " + s.id, seen.add(s.id));
            assertTrue(s.id + " (" + s.where + " · " + s.title + ") is unconfirmable",
                    DialogConfirm.confirmable(s));
            if (s.asks) assertFalse(s.id + " asks for an action but is info-only",
                    s.mode == DialogConfirm.Mode.INFO_ONLY);
            if (s.mode == DialogConfirm.Mode.TOGGLE_DONE)
                assertTrue(s.id + " applies on toggle without telling the user", s.told);
        }
        for (String id : fixed) assertTrue("fixed dialog missing from inventory: " + id, seen.contains(id));
        // The pattern prompt stays confirmable in the #120 shape: key entry, no buttons.
        DialogConfirm.Spec arrow = DialogConfirm.byId("arrowpad");
        assertEquals(DialogConfirm.Mode.KEY_ENTRY, arrow.mode);
        assertTrue(DialogConfirm.confirmable(arrow));
        String pad = source("ArrowPad.java");
        assertFalse(pad.contains("setPositiveButton"));
        assertFalse(pad.contains("setNegativeButton"));
        assertTrue(pad.contains("askUnlock"));
        assertTrue(pad.contains("askNew"));
        // Inventory completeness: the Customize-reachable set named in the #68 brief.
        for (String id : new String[]{"customize-menu", "customize-remove-pattern",
                "customize-choose", "customize-rules-empty", "kids-mode", "kids-categories",
                "kids-approve-empty", "kids-watch-empty", "kids-watch-remove",
                "reminders-empty", "reminders-list", "reminders-item",
                "iptv-manager", "iptv-source-actions", "iptv-remove-source", "iptv-type-choice",
                "iptv-form", "iptv-tmdb", "iptv-tmdb-prompt", "sheet-pickers"})
            assertTrue("inventory missing " + id, seen.contains(id));
    }

    /** The staged-choice rule on its own: Back never applies, Done applies the last pick. */
    @Test public void stagedChoiceBackDiscardsAndDoneApplies() {
        DialogConfirm.StagedChoice staged = new DialogConfirm.StagedChoice(2);
        staged.pick(0);
        staged.discard();
        assertEquals(2, staged.apply());   // Done with nothing staged re-applies the standing choice
        staged.pick(1);
        staged.pick(2);
        assertEquals(2, staged.apply());
    }
}
