package com.nareshjagriya.tvtown;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** #57/#58: the recogniser listens in the keyboard's language unless Settings pins Arabic/English. */
public class VoiceLangTest {

    @Test public void followKeyboardUsesTheSubtypeLanguage() {
        assertEquals("ar-EG", VoiceLang.resolve(VoiceLang.FOLLOW, "ar-EG", "en-US"));
        assertEquals("en-US", VoiceLang.resolve(VoiceLang.FOLLOW, "en-US", "ar-EG"));
        assertEquals("ar-SA", VoiceLang.resolve(VoiceLang.FOLLOW, "ar-SA", "en-US"));
        assertEquals("fr-FR", VoiceLang.resolve(VoiceLang.FOLLOW, "fr-FR", "en-US"));
    }

    @Test public void explicitChoicesOverrideTheKeyboard() {
        assertEquals("ar-EG", VoiceLang.resolve(VoiceLang.ARABIC, "en-US", "en-US"));
        assertEquals("en-US", VoiceLang.resolve(VoiceLang.ENGLISH, "ar-EG", "en-US"));
        assertEquals("en-GB", VoiceLang.resolve(VoiceLang.ENGLISH, "ar-EG", "en-GB"));
    }

    @Test public void unreadableKeyboardFallsBackThroughSystemToEnglish() {
        assertEquals("ar-EG", VoiceLang.resolve(VoiceLang.FOLLOW, "", "ar-EG"));
        assertEquals("en-US", VoiceLang.resolve(VoiceLang.FOLLOW, "", "en-US"));
        assertEquals("en-US", VoiceLang.resolve(VoiceLang.FOLLOW, null, null));
        assertEquals("en-US", VoiceLang.resolve(VoiceLang.FOLLOW, "!!", "??"));
        assertEquals("en-US", VoiceLang.resolve("nonsense", "", ""));
    }

    @Test public void bareLanguagesGainTheOwnersRegion() {
        assertEquals("ar-EG", VoiceLang.resolve(VoiceLang.FOLLOW, "ar", "en-US"));
        assertEquals("en-US", VoiceLang.resolve(VoiceLang.FOLLOW, "en", "ar-EG"));
    }

    @Test public void tagsAreCanonicalisedAndArabicRecognised() {
        assertEquals("ar-EG", VoiceLang.clean("AR_eg"));
        assertEquals("en-US", VoiceLang.clean(" en-us "));
        assertEquals("", VoiceLang.clean("not a tag!"));
        assertEquals("", VoiceLang.clean(null));
        assertTrue(VoiceLang.isArabic("ar-EG"));
        assertTrue(VoiceLang.isArabic("ar"));
        assertTrue(VoiceLang.isArabic("AR_sa"));
        assertFalse(VoiceLang.isArabic("en-US"));
        assertFalse(VoiceLang.isArabic(""));
    }

    /** Arabic titles match across the letter variants voice and typing produce (#57). */
    @Test public void arabicLetterVariantsFoldTogether() {
        assertEquals(SearchMatch.plain("مدرسه"), SearchMatch.plain("مدرسة"));       // ه / ة
        assertEquals(SearchMatch.plain("فتي"), SearchMatch.plain("فتى"));           // ي / ى
        assertEquals(SearchMatch.plain("اسلام"), SearchMatch.plain("إسلام"));       // ا / إ
        assertEquals(SearchMatch.plain("احمد"), SearchMatch.plain("أحمد"));         // ا / أ
        assertEquals(SearchMatch.plain("السلام"), SearchMatch.plain("الســلام"));   // tatweel
        assertEquals(SearchMatch.plain("مدرسه الفجر"), SearchMatch.plain("مدرسة الفجر"));
        // and a folded query still scores a match against the Arabic title
        String typed = SearchMatch.plain("ليالي القاهره");
        String[] typedWords = SearchMatch.words(typed);
        String name = "ليالي القاهرة";
        String namePlain = SearchMatch.plain(name);
        assertTrue(SearchMatch.score(typed, typedWords, SearchMatch.sounds(typedWords),
                namePlain, SearchMatch.words(namePlain), SearchMatch.sounds(SearchMatch.words(namePlain))) < SearchMatch.NONE);
    }
}
