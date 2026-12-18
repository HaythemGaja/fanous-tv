package com.nareshjagriya.tvtown;

import android.app.Activity;
import android.content.Context;
import android.text.InputType;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.util.function.Consumer;

/**
 * A line of text, typed on the TV's regular keyboard: an EditText, so the standard Android
 * (Google) IME comes up, exactly as in Discover's search since .11. Before .15 the main
 * screen's fields raised the app's own TvKeyboard grid; now every text entry on the main
 * screen — Home search's sibling prompts included — uses this. Back or Cancel gives null.
 */
final class TextBox {

    private TextBox() {
    }

    /** Exactly as typed: keys, codes, places. */
    static void ask(Activity a, String title, String hint, String initial, String okLabel, Consumer<String> done) {
        ask(a, title, hint, initial, okLabel, false, done);
    }


    private static void ask(Activity a, String title, String hint, String initial, String okLabel,
                            boolean capWords, Consumer<String> done) {
        int pad = Math.round(16 * a.getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);
        EditText input = new EditText(a);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | (capWords ? InputType.TYPE_TEXT_FLAG_CAP_WORDS : 0));
        input.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        if (hint != null) input.setHint(hint);
        if (initial != null) {
            input.setText(initial);
            input.setSelection(initial.length());
        }
        box.addView(input);
        boolean[] answered = {false};
        android.app.AlertDialog d = Access.dialog(a)
                .setTitle(title)
                .setView(box)
                .setPositiveButton(okLabel, (x, y) -> {
                    answered[0] = true;
                    done.accept(input.getText().toString());
                })
                .setNegativeButton("Cancel", (x, y) -> {
                    answered[0] = true;
                    done.accept(null);
                })
                .create();
        d.setOnCancelListener(x -> {
            if (!answered[0]) {
                answered[0] = true;
                done.accept(null);
            }
        });
        input.setOnEditorActionListener((v, action, ev) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            answered[0] = true;
            d.dismiss();
            done.accept(input.getText().toString());
            return true;
        });
        d.setOnShowListener(x -> {
            Access.styleDialog(a, d);   // #116: replacing the builder's OnShow keeps the shared clothes
            input.requestFocus();
            InputMethodManager imm = (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
        });
        d.show();
        if (d.getWindow() != null)
            d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
    }
}
