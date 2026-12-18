package com.nareshjagriya.tvtown;

import android.content.Context;
import android.content.Intent;
import android.speech.RecognizerIntent;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.InputMethodSubtype;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The language the speech recogniser listens in (.30, #57/#58).
 *
 * <p>Settings offers Follow keyboard (default) / Arabic / English. "Follow keyboard" reads the
 * current input-method subtype at the moment voice search starts — the language the owner is
 * actually typing in, Arabic included — and listens in that language, so switching the on-screen
 * keyboard switches the microphone with it. An explicit Arabic or English choice always wins.
 *
 * <p>Detection on the owner's Onn (verified read-only, .29): the default IME is Gboard TV with
 * Arabic (Egypt) and English (US) subtypes; {@code getCurrentInputMethodSubtype().getLanguageTag()}
 * reports the active one (ar-EG while the Arabic keyboard is up). When the subtype carries no
 * usable locale (the TV's virtual-remote bridge keyboard reports none), resolution falls back to
 * the system language, then to English — never a crash, and every recogniser failure still lands
 * in the typed search dialog at the call sites, never a dead end.
 */
final class VoiceLang {
    private VoiceLang() {}

    static final String FOLLOW = "follow", ARABIC = "ar", ENGLISH = "en";
    static final String[] CHOICES = {FOLLOW, ARABIC, ENGLISH};
    private static final String PREF = "home", KEY = "voice_lang";
    private static final Pattern TAG = Pattern.compile("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*");

    // ---- settings -----------------------------------------------------------------------------

    static String setting(Context c) {
        String v = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, FOLLOW);
        for (String choice : CHOICES) if (choice.equals(v)) return v;
        return FOLLOW;
    }

    static void choose(Context c, String value) {
        for (String choice : CHOICES) if (choice.equals(value)) {
            c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY, value).apply();
            return;
        }
    }

    static String choiceName(String value) {
        if (ARABIC.equals(value)) return L10n.t("Arabic");
        if (ENGLISH.equals(value)) return L10n.t("English");
        return L10n.t("Follow keyboard");
    }

    // ---- resolution (pure, so it can be unit-tested off the TV) --------------------------------

    /** A usable, canonicalised language tag ("ar-EG", "en-US"), or "" when the input carries none. */
    static String clean(String tag) {
        if (tag == null) return "";
        String t = tag.trim().replace('_', '-');
        if (!TAG.matcher(t).matches()) return "";
        String[] parts = t.split("-");
        StringBuilder out = new StringBuilder(parts[0].toLowerCase(Locale.ROOT));
        for (int i = 1; i < parts.length; i++) {
            String p = parts[i];
            out.append('-');
            if (p.length() == 2 && Character.isLetter(p.charAt(0))) out.append(p.toUpperCase(Locale.ROOT));
            else if (p.length() == 4 && Character.isLetter(p.charAt(0)))
                out.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1).toLowerCase(Locale.ROOT));
            else out.append(p.toLowerCase(Locale.ROOT));
        }
        return out.toString();
    }

    static boolean isArabic(String tag) {
        String t = clean(tag);
        return t.equals("ar") || t.startsWith("ar-");
    }

    /**
     * The recogniser language for one listen: an explicit choice wins; Follow keyboard takes the
     * keyboard subtype's tag, then the system language, then English. Bare "ar"/"en" gain the
     * owner's region (ar-EG / en-US), the forms recognisers accept most widely (#57 fallbacks:
     * ar-EG, then whatever Arabic tag the keyboard itself carries, e.g. ar-SA, then generic ar
     * is never passed bare).
     */
    static String resolve(String setting, String keyboardTag, String systemTag) {
        String keyboard = clean(keyboardTag), system = clean(systemTag);
        String picked;
        if (ARABIC.equals(setting)) picked = "ar-EG";
        else if (ENGLISH.equals(setting)) picked = system.startsWith("en") && !system.isEmpty() ? system : "en-US";
        else if (!keyboard.isEmpty()) picked = keyboard;
        else if (!system.isEmpty()) picked = system;
        else picked = "en-US";
        if (picked.equals("ar")) return "ar-EG";
        if (picked.equals("en")) return "en-US";
        return picked;
    }

    // ---- device reads ---------------------------------------------------------------------------

    /** The active keyboard subtype's language tag ("ar-EG"), or "" when none can be read. */
    static String keyboardTag(Context c) {
        try {
            InputMethodManager imm = (InputMethodManager) c.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm == null) return "";
            InputMethodSubtype subtype = imm.getCurrentInputMethodSubtype();
            if (subtype == null) return "";
            return clean(subtype.getLanguageTag());
        } catch (Exception unreadable) {
            return "";   // fall back on the Settings choice / system language (resolve), never crash
        }
    }

    /** The language one voice listen starts with, resolved now (the keyboard may have just changed). */
    static String language(Context c) {
        return resolve(setting(c), keyboardTag(c), Locale.getDefault().toLanguageTag());
    }

    /** Puts the resolved language (and its prompt wording) on a recogniser intent (#57/#58). */
    static Intent apply(Context c, Intent recogniser, String englishPrompt, String arabicPrompt) {
        String language = language(c);
        recogniser.putExtra(RecognizerIntent.EXTRA_LANGUAGE, language);
        recogniser.putExtra(RecognizerIntent.EXTRA_PROMPT, isArabic(language) ? arabicPrompt : englishPrompt);
        return recogniser;
    }
}
