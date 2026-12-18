package com.nareshjagriya.tvtown;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * 1.3-iptv.119 (#175): perfecting pass 63 — fresh eyes over the whole app.
 *
 * <p>Item 1a is a proved leak, red before the fix: the credential scrubber's
 * pass family ({@code pass[_-]?word|passwd|pass|pwd}) cannot take the
 * passphrase label — the {@code pass} alternative stops at the separator
 * check mid-word, so {@code passphrase=hunter2}, {@code pass_phrase: …} and
 * {@code "passphrase":"…"} passed {@link Secrets#scrub} whole in this pass's
 * probe, against the scrubber's own contract. {@code pass[_-]?phrase} joins
 * the family in the three password patterns and the JSON credential pair;
 * every settled shape reads byte-identically (pinned below, and by the
 * #150–#172 suites).
 *
 * <p>Item 1b is one hardening by construction, in the #174 shape and green
 * before and after on this host: {@code ChannelOrder.categoryOrder} read the
 * same backup-carried {@code iptv_channels_} store {@code pinsFrom} was
 * guarded in, but its id/name still came from bare {@code optString}, whose
 * reading of a JSON null is the runtime's. Its parse loop is now the pure
 * {@code ChannelOrder.catsFrom} (as {@code pinsFrom}), refusing an explicit
 * null id the way every twin does.
 */
public class Iptv119Pass63Test {

    @Test public void passphraseParamIsScrubbed() {
        assertEquals("passphrase=***", Secrets.scrub("passphrase=hunter2"));
        assertEquals("passphrase: ***", Secrets.scrub("passphrase: hunter2"));
    }

    @Test public void passphraseSpelledWithSeparatorIsScrubbed() {
        assertEquals("pass_phrase=***", Secrets.scrub("pass_phrase=hunter2"));
        assertEquals("pass-phrase: ***", Secrets.scrub("pass-phrase: hunter2"));
    }

    @Test public void passphraseQuotedAndJsonIsScrubbed() {
        assertEquals("passphrase=\"***\"", Secrets.scrub("passphrase=\"hunter 2\""));
        assertEquals("{\"passphrase\":\"***\"}", Secrets.scrub("{\"passphrase\":\"hunter2\"}"));
        assertEquals("'passphrase':'***'", Secrets.scrub("'passphrase':'hunter2'"));
    }

    @Test public void settledPasswordShapesUnchanged() {
        // Settled readings, green before and after: the plain parameter shapes
        // and the quoted value holding a space (#162) are byte-identical.
        assertEquals("password=***", Secrets.scrub("password=hunter2"));
        assertEquals("passwd=***", Secrets.scrub("passwd=hunter2"));
        assertEquals("pass=***", Secrets.scrub("pass=hunter2"));
        assertEquals("password=\"***\"", Secrets.scrub("password=\"hunter 2\""));
    }

    @Test public void categoryNullIdIsSkipped() {
        List<ChannelOrder.CatRef> cats = ChannelOrder.catsFrom("[{\"i\":null,\"n\":\"News\"},{\"i\":\"42\",\"n\":\"Sport\"}]");
        assertEquals(1, cats.size());
        assertEquals("42", cats.get(0).id);
        assertEquals("Sport", cats.get(0).name);
    }

    @Test public void plainCategoriesStillRead() {
        // Settled readings, green before and after: plain refs round-trip, and
        // a null name reads "" (the CatRef constructor's own default).
        List<ChannelOrder.CatRef> cats = ChannelOrder.catsFrom("[{\"i\":\"42\",\"n\":null},{\"i\":\"7\",\"n\":\"News\"}]");
        assertEquals(2, cats.size());
        assertEquals("42", cats.get(0).id);
        assertEquals("", cats.get(0).name);
        assertEquals("7", cats.get(1).id);
        assertEquals("News", cats.get(1).name);
    }

    @Test public void damagedCategoriesReadEmpty() {
        assertTrue(ChannelOrder.catsFrom("").isEmpty());
        assertTrue(ChannelOrder.catsFrom(null).isEmpty());
        assertTrue(ChannelOrder.catsFrom("not json").isEmpty());
        assertTrue(ChannelOrder.catsFrom("[]").isEmpty());
        List<ChannelOrder.CatRef> cats = ChannelOrder.catsFrom("[5,{\"i\":\"9\",\"n\":\"X\"}]");
        assertEquals(1, cats.size());
        assertEquals("9", cats.get(0).id);
    }
}
