package com.nareshjagriya.tvtown;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Does a name match what was typed, forgiving the ways Hindi is spelled in English letters ("dil chahata", "zindagi" and
 * "jindagi", "pyaar" and "pyar") and one wrong letter in a longer word. Each typed word must begin a word of the name,
 * in any order. Plain Java, so it can be tested off the TV.
 */
final class SearchMatch {

    private SearchMatch() {
    }

    static final int NONE = Integer.MAX_VALUE;

    /**
     * Arabic letter variants spoken/typed interchangeably (.30, #57; shared with
     * {@link Services#normalize} since #117, so the two search paths cannot drift apart again):
     * ة/ه, ى/ي, and the إ أ آ ٱ spellings of ا fold together, and tatweel (ـ) stretches a
     * word without changing it. Callers apply it at their own point in their own pipeline.
     */
    static String foldArabic(String d) {
        d = d.replace('ة', 'ه').replace('ى', 'ي')
                .replace('إ', 'ا').replace('أ', 'ا').replace('آ', 'ا').replace('ٱ', 'ا')
                .replace("ـ", "")
                .replace('\u06CC', 'ي').replace('\u06A9', 'ك');   // Persian yeh/kaf are the Arabic letters typed for them
        // Arabic-Indic digits (٠-٩, ۰-۹) are the same numbers as 0-9: a year or channel
        // number typed in them must find the title that carries them in ASCII, and back.
        StringBuilder b = new StringBuilder(d.length());
        for (int i = 0; i < d.length(); i++) {
            char c = d.charAt(i);
            if (c >= '\u0660' && c <= '\u0669') b.append((char) ('0' + c - '\u0660'));
            else if (c >= '\u06F0' && c <= '\u06F9') b.append((char) ('0' + c - '\u06F0'));
            else b.append(c);
        }
        return b.toString();
    }

    // #129: compiled once — plain() runs per catalog title while the keyboard
    // index builds, and replaceAll would recompile these three patterns per call.
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern NON_WORD = Pattern.compile("[^\\p{L}\\p{N} ]+");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    /** Lower case, accents gone, punctuation as spaces. */
    static String plain(String s) {
        if (s == null) return "";
        String d = MARKS.matcher(Normalizer.normalize(s, Normalizer.Form.NFKD)).replaceAll("").toLowerCase(Locale.ROOT);
        // Folding here covers typed input and Arabic voice results alike, on both
        // the query side and the title side, since both pass through plain().
        d = foldArabic(d);
        return SPACES.matcher(NON_WORD.matcher(d).replaceAll(" ")).replaceAll(" ").trim();
    }

    /** One spelling for the sounds that are written several ways. */
    static String sound(String word) {
        String w = word;
        w = w.replace("chh", "c").replace("ch", "c").replace("sh", "s").replace("ph", "f");
        w = w.replace("bh", "b").replace("dh", "d").replace("gh", "g").replace("kh", "k").replace("th", "t");
        w = w.replace('w', 'v').replace('z', 'j').replace('q', 'k');
        w = w.replace("ee", "i").replace("oo", "u").replace("ou", "u").replace("ai", "e").replace("ay", "e");
        w = w.replace('y', 'i');
        StringBuilder b = new StringBuilder(w.length());
        for (int i = 0; i < w.length(); i++) {
            char c = w.charAt(i);
            if (i == 0 || c != w.charAt(i - 1)) b.append(c);   // doubled letters: pyaar, pyar; ishq, isshq
        }
        return b.toString();
    }

    /** Changes needed to turn a into b, stopping once it passes 1. */
    private static boolean withinOne(String a, String b) {
        int la = a.length(), lb = b.length();
        if (Math.abs(la - lb) > 1) return false;
        int i = 0, j = 0;
        boolean used = false;
        while (i < la && j < lb) {
            if (a.charAt(i) == b.charAt(j)) {
                i++;
                j++;
                continue;
            }
            if (used) return false;
            used = true;
            if (la > lb) i++;
            else if (lb > la) j++;
            else {
                i++;
                j++;
            }
        }
        return !used || (i == la && j == lb);
    }

    /** One typed word against one word of a name: 0 as typed, 1 sounds the same, 2 one letter off, else NONE. */
    private static int word(String typed, String typedSound, String name, String nameSound) {
        if (name.startsWith(typed)) return 0;
        if (nameSound.startsWith(typedSound)) return 1;
        int n = typedSound.length();
        if (n < 4) return NONE;   // too short to guess: "dil" must not turn into "dal"
        for (int len = n - 1; len <= n + 1; len++) {
            if (len <= nameSound.length() && withinOne(typedSound, nameSound.substring(0, len))) return 2;
        }
        return NONE;
    }

    /** How well the name fits (lower is better), or NONE. */
    static int score(String typedPlain, String[] typedWords, String[] typedSounds, String namePlain, String[] nameWords, String[] nameSounds) {
        if (typedWords == null || typedWords.length == 0) return NONE;   // #113: nothing typed matches nothing (was an index into typedWords[0] below)
        int worst = 0;
        for (int i = 0; i < typedWords.length; i++) {
            int best = NONE;
            for (int j = 0; j < nameWords.length && best > 0; j++) {
                best = Math.min(best, word(typedWords[i], typedSounds[i], nameWords[j], nameSounds[j]));
            }
            if (best == NONE && aliasWord(typedWords[i], nameWords)) best = 3;   // #132: "pin"/"reset" for the pattern rows, ranked last
            if (best == NONE) {   // "indino" for "In Dino": a last try, without the spaces
                return typedWords.length == 1 && typedWords[0].length() >= 4 && namePlain.replace(" ", "").startsWith(typedWords[0]) ? 150 : NONE;
            }
            worst = Math.max(worst, best);
        }
        int s = worst * 100;
        if (namePlain.equals(typedPlain)) s -= 60;
        else if (namePlain.startsWith(typedPlain)) s -= 40;
        else if (nameWords.length > 0 && nameWords[0].startsWith(typedWords[0])) s -= 20;
        return s;
    }

    /**
     * #132: the owner's own words for the lock pattern rows. He calls the pattern a
     * "pin" and asks to "reset" it, but the rows read "Change lock pattern" /
     * "Remove lock pattern", so neither word matched (noted plainly in #131). "pin"
     * (and its plural) answers to a name carrying the word "pattern"; "reset"
     * answers to the change/remove rows of such a name — gated on the pattern
     * context so catalog titles ("Change of heart") gain no stray matches. Scored
     * as the lowest tier (3, below one-letter-off), so an exact, sound or fuzzy
     * match always ranks ahead of an alias match.
     */
    private static boolean aliasWord(String typed, String[] nameWords) {
        boolean patternName = false, changeOrRemove = false;
        for (String w : nameWords) {
            if (w.startsWith("pattern") || w.equals("lock")) patternName = true;
            if (w.startsWith("change") || w.startsWith("remove")) changeOrRemove = true;
        }
        if (!patternName) return false;
        if (typed.equals("pin") || typed.equals("pins")) return true;
        return typed.equals("reset") && changeOrRemove;
    }

    static String[] words(String plain) {
        return plain.isEmpty() ? new String[0] : plain.split(" ");
    }

    static String[] sounds(String[] words) {
        String[] out = new String[words.length];
        for (int i = 0; i < words.length; i++) out[i] = sound(words[i]);
        return out;
    }
}
