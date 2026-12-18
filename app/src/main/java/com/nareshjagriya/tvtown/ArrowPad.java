package com.nareshjagriya.tvtown;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * The Access lock entry (#120, owner order: the Lean TV arrow-lock method, no lockout).
 * The pattern is a D-pad direction sequence shown as dots only (one bullet per press) —
 * no arrow glyphs, no digits, no Cancel/Done buttons, no buttons mode. Arrows append,
 * Back deletes the last step (Back on empty cancels), OK submits (too short: a hint, the
 * entry is kept). Unlock auto-submits the moment the entered count reaches the stored
 * pattern length (4-8 only); a wrong full sequence clears, stays open, and retries at
 * once — there is no lockout, no wait, and no attempt counting. Setup/change enter the
 * pattern twice (see Access.setPin); new setups are 4-8 arrows.
 *
 * <p>This supersedes the .51 design (first OK highlights Cancel, arrows then move button
 * focus) at owner order, and with it the #67/#100 machinery that existed only to keep a
 * focused button from swallowing OK: with no buttons there is nothing to swallow it.
 * Handled keys are still intercepted before any focused view (dispatch below), the #55
 * held-key guard still applies, and verifier storage stays the hardened PBKDF2 form in
 * PinSecret — only the interaction is Lean TV's, dressed in NoirKit via Access.dialog.
 *
 * <p>Compatibility: stored patterns longer than 8 (old cap 128) still verify through the
 * OK submit; auto-submit applies only when the stored length is 4-8. Verifiers written
 * before #120 carry no stored length and stay OK-submit only until the pattern is next
 * set or changed. Entry caps: new setups cap appends at 8; unlock caps at 128 (or at
 * the auto-submit length, which unreachable past auto-submit anyway).
 */
final class ArrowPad {
    private ArrowPad() {
    }

    /**
     * Setup/change entry: OK submits once the pattern is 4-8 arrows; too short keeps the entry.
     * #130: the caller passes the step's own hint, so the confirming entry says so in its body
     * and not only in the small dialog title (the owner on .72 read the replacement dialog as
     * the same entry continuing and never saw a confirmation ask).
     */
    static void askNew(Activity a, String title, String hint, Consumer<String> done, Runnable cancel) {
        show(a, title, Entry.forNewSetup(), hint, null, done, cancel);
    }

    /**
     * Unlock entry. A submit (auto at the stored length, or OK) goes to {@code checker},
     * which answers on any thread; the dialog hops to the UI thread, dismisses on success,
     * or clears and stays open on failure. No lockout: a wrong sequence retries at once.
     *
     * @param storedLength the length stored beside the verifier (0 when none is stored)
     */
    static void askUnlock(Activity a, String title, int storedLength,
                          BiConsumer<String, Consumer<Boolean>> checker, Runnable done, Runnable cancel) {
        Entry entry = Entry.forUnlock(storedLength);
        show(a, title, entry, unlockHint(entry.autoLength() > 0), checker,
                pattern -> done.run(), cancel);
    }

    private static void show(Activity a, String title, Entry entry, String hint,
                             BiConsumer<String, Consumer<Boolean>> checker,
                             Consumer<String> done, Runnable cancel) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(24 * a.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        TextView dots = new TextView(a);
        dots.setGravity(Gravity.CENTER);
        dots.setTextSize(36);
        dots.setTextColor(NoirKit.GOLD);
        dots.setSingleLine(true);
        box.addView(dots);
        TextView hintView = new TextView(a);
        hintView.setGravity(Gravity.CENTER);
        hintView.setTextSize(18);
        hintView.setTextColor(NoirKit.IVORY_SOFT);
        hintView.setText(L10n.t(hint));
        box.addView(hintView);

        boolean[] finished = {false};    // confirm/cancel run once whichever path closes us
        boolean[] checking = {false};    // a submit is with the checker; keys wait
        Runnable cancelOnce = () -> {
            if (finished[0]) return;
            finished[0] = true;
            cancel.run();
        };
        AlertDialog d = Access.dialog(a).setTitle(title).setView(box)
                .setOnCancelListener(x -> cancelOnce.run()).create();
        Runnable paint = () -> {
            dots.setText(dotsFor(entry.length()));
            dots.setContentDescription(enteredDescription(entry.length()));
        };
        Runnable submit = () -> {
            if (finished[0] || checking[0]) return;
            String pattern = entry.pattern();
            if (checker == null) {           // setup: the entry bounds already judged it
                finished[0] = true;
                entry.clear();
                d.dismiss();
                done.accept(pattern);
                return;
            }
            checking[0] = true;
            checker.accept(pattern, ok -> a.runOnUiThread(() -> {
                checking[0] = false;
                if (a.isDestroyed() || a.isFinishing() || !Access.active(a)) return;
                if (ok) {
                    finished[0] = true;
                    entry.clear();
                    d.dismiss();
                    done.accept(pattern);
                } else {                     // wrong full sequence: clear, stay open, retry at once
                    entry.clear();
                    paint.run();
                    Toast.makeText(a, L10n.t("Incorrect pattern."), Toast.LENGTH_SHORT).show();
                }
            }));
        };
        View.OnKeyListener keys = (v, code, ev) -> {
            if (!handledBeforeFocus(code)) return false;
            if (checking[0] || finished[0]) return true;
            switch (dispatch(entry, code, ev.getAction() == KeyEvent.ACTION_DOWN, ev.getRepeatCount())) {
                case APPENDED:
                case DELETED:
                    paint.run();
                    break;
                case AUTO_SUBMIT:
                case CONFIRMED:
                    paint.run();
                    submit.run();
                    break;
                case TOO_SHORT:
                    Toast.makeText(a, L10n.t("Keep going — at least " + PinSecret.MIN_PATTERN + " arrows."),
                            Toast.LENGTH_SHORT).show();
                    break;
                case CANCEL:
                    return false;   // Back on empty: let the dialog cancel
                default:
                    break;          // key release / held repeat: swallow handled keys
            }
            return true;
        };
        d.setOnKeyListener((dialog, code, ev) -> keys.onKey(null, code, ev));
        paint.run();
        d.show();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    /** True only for a key's first press (auto-repeat carries a rising count and never counts, #55). Pure, so it can be unit-tested. */
    static boolean counts(int repeatCount) { return repeatCount == 0; }

    /** The key for one D-pad direction, or null for anything else. Pure, so it can be unit-tested. */
    static Character arrowOf(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP: return 'U';
            case KeyEvent.KEYCODE_DPAD_DOWN: return 'D';
            case KeyEvent.KEYCODE_DPAD_LEFT: return 'L';
            case KeyEvent.KEYCODE_DPAD_RIGHT: return 'R';
            default: return null;
        }
    }

    static boolean isConfirmKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }

    static boolean isDeleteKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_DEL;
    }

    /**
     * Keys the pattern entry always handles itself, before any focused view sees them:
     * arrows append (never move focus), OK/ENTER submit (never click anything), and
     * Back/DEL delete. Pure, so it can be unit-tested.
     */
    static boolean handledBeforeFocus(int keyCode) {
        return arrowOf(keyCode) != null || isConfirmKey(keyCode) || isDeleteKey(keyCode);
    }

    /** Offers a key to the entry. Unhandled keys are ignored here and pass on untouched. Pure. */
    static Entry.Outcome dispatch(Entry entry, int keyCode, boolean down, int repeatCount) {
        if (!handledBeforeFocus(keyCode)) return Entry.Outcome.IGNORED;
        return entry.onKey(keyCode, down, repeatCount);
    }

    /** #120: the auto-submit length for a stored pattern length: 4-8 auto-submits, anything else is OK-only. Pure. */
    static int autoLengthFor(int storedLength) {
        return storedLength >= PinSecret.MIN_PATTERN && storedLength <= PinSecret.MAX_NEW_PATTERN
                ? storedLength : 0;
    }

    /** The dots the user sees: one bullet per entered arrow, nothing for an empty entry. Pure. */
    static String dotsFor(int count) {
        if (count <= 0) return "";
        StringBuilder out = new StringBuilder(count * 2 - 1);
        for (int i = 0; i < count; i++) {
            if (i > 0) out.append(' ');
            out.append('\u25CF');
        }
        return out.toString();
    }

    /** What a screen reader hears for the dots: the count only, never the pattern. Pure. */
    static String enteredDescription(int count) {
        if (count <= 0) return "No pattern entered";
        return count + (count == 1 ? " arrow entered" : " arrows entered");
    }

    /**
     * #120: the setup hint (new patterns are 4-8 arrows). #130: it also states, where the
     * pattern is set, the only recovery from a forgotten one — there is no reset short of
     * clearing the app data in Android settings, which erases sources and settings with it.
     */
    static String newSetupHint() {
        return "Use the arrow keys to build your pattern — " + PinSecret.MIN_PATTERN + " to "
                + PinSecret.MAX_NEW_PATTERN + " arrows.\nOK to continue · Back deletes the last arrow\n"
                + forgottenHint();
    }

    /**
     * #130: the confirming entry's own hint. The Choose step and the Confirm step used to
     * carry identical body text, so only the dialog's title line told them apart — at couch
     * distance that read as one entry, not an ask-twice confirmation. The body now names the
     * step, in the same size as the dots' own instructions.
     */
    static String confirmSetupHint() {
        return "Confirm your pattern: enter the same arrows again.\nOK to finish · Back deletes the last arrow\n"
                + forgottenHint();
    }

    /** #130: the forgotten-pattern truth, worded once for both setup steps. */
    static String forgottenHint() {
        return "If you forget it there is no reset: clear the app data in Android settings to remove it"
                + " — your sources and settings are erased with it.";
    }

    /** #120: the unlock hint; auto-submit entries need no OK, legacy OK-only entries do. */
    static String unlockHint(boolean autoSubmit) {
        return autoSubmit
                ? "Enter your pattern with the arrow keys.\nBack deletes the last arrow"
                : "Enter your pattern with the arrow keys.\nOK when finished · Back deletes the last arrow";
    }

    /**
     * The pattern being entered, and what each key did to it. Pure state with no views, so the
     * append / cap / delete / cancel / submit decisions can be unit-tested directly; the
     * dialog above is only the paint and the toasts around these outcomes.
     */
    static final class Entry {
        enum Outcome {
            APPENDED, AUTO_SUBMIT, CONFIRMED, TOO_SHORT, DELETED, CANCEL, IGNORED
        }

        private final StringBuilder entered = new StringBuilder();
        private final int maxLength;     // append cap (further arrows change nothing)
        private final int autoLength;    // 0 = OK-only; else submit when the count reaches it
        private final int confirmMax;    // OK confirms only up to this length (8 new, 128 unlock)

        Entry(int maxLength, int autoLength, int confirmMax) {
            this.maxLength = maxLength;
            this.autoLength = autoLength;
            this.confirmMax = confirmMax;
        }

        /** A new-setup (or confirmation) entry: 4-8 arrows, OK submits, no auto-submit. */
        static Entry forNewSetup() {
            return new Entry(PinSecret.MAX_NEW_PATTERN, 0, PinSecret.MAX_NEW_PATTERN);
        }

        /**
         * An unlock entry for the stored length (0 when none is stored): auto-submits at
         * 4-8, otherwise OK-only with appends allowed to the legacy cap so patterns longer
         * than 8 still verify.
         */
        static Entry forUnlock(int storedLength) {
            int auto = autoLengthFor(storedLength);
            return new Entry(auto > 0 ? auto : PinSecret.MAX_PATTERN, auto, PinSecret.MAX_PATTERN);
        }

        String pattern() { return entered.toString(); }

        int length() { return entered.length(); }

        int maxLength() { return maxLength; }

        int autoLength() { return autoLength; }

        void clear() { entered.setLength(0); }

        boolean canConfirm() {
            int n = entered.length();
            return n >= PinSecret.MIN_PATTERN && n <= confirmMax;
        }

        /** The OK key's decision: confirm only inside this entry's length bounds. */
        Outcome confirm() { return canConfirm() ? Outcome.CONFIRMED : Outcome.TOO_SHORT; }

        Outcome onKey(int keyCode, boolean down, int repeatCount) {
            // #55: only the first press of a held key counts as pattern input. Auto-repeat
            // arrives as further ACTION_DOWN events (repeatCount 1, 2, ...); counting them
            // made the pattern depend on how long each arrow happened to be held.
            if (!down) return Outcome.IGNORED;
            if (!counts(repeatCount)) return Outcome.IGNORED;
            Character arrow = arrowOf(keyCode);
            if (arrow != null) {
                if (entered.length() >= maxLength) return Outcome.APPENDED;   // capped: nothing changes
                entered.append(arrow.charValue());
                if (autoLength > 0 && entered.length() == autoLength) return Outcome.AUTO_SUBMIT;
                return Outcome.APPENDED;
            }
            if (isConfirmKey(keyCode)) return confirm();
            if (isDeleteKey(keyCode)) {
                if (entered.length() > 0) {
                    entered.deleteCharAt(entered.length() - 1);
                    return Outcome.DELETED;
                }
                return Outcome.CANCEL;   // empty: the caller lets the dialog cancel
            }
            return Outcome.IGNORED;
        }
    }
}
