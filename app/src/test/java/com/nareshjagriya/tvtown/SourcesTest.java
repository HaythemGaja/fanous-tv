package com.nareshjagriya.tvtown;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** #59 registry shapes: what a saved source carries (never credentials), dedupe, migration need. */
public class SourcesTest {

    @Test public void registryRowRoundTrips() {
        String json = IptvAccount.sourceJson("Living room", IptvAccount.XTREAM, "example.tv", "abc123", 2);
        IptvAccount.SourceInfo info = IptvAccount.sourceFromJson("src2", json);
        assertEquals("src2", info.id);
        assertEquals("Living room", info.name);
        assertEquals(IptvAccount.XTREAM, info.type);
        assertEquals("example.tv", info.host);
        assertEquals("abc123", info.scope);
        assertEquals(2, info.seq);
        assertTrue(info.xtream());
        assertEquals("Living room · Xtream · example.tv", info.line());
    }

    @Test public void damagedRowsReadAsAbsent() {
        assertNull(IptvAccount.sourceFromJson("src1", "not json"));
        assertNull(IptvAccount.sourceFromJson("src1", null));
        assertEquals(-1, IptvAccount.seqOf("other"));
        assertEquals(-1, IptvAccount.seqOf("srcx"));
        assertEquals(12, IptvAccount.seqOf("src12"));
    }

    @Test public void sameScopeFindsTheSavedSource() {
        IptvAccount.SourceInfo a = new IptvAccount.SourceInfo("src1", "One", IptvAccount.XTREAM, "h1", "scope-a", 1);
        IptvAccount.SourceInfo b = new IptvAccount.SourceInfo("src2", "Two", IptvAccount.PLAYLIST, "h2", "scope-b", 2);
        assertEquals("src1", IptvAccount.idForScope(Arrays.asList(a, b), "scope-a"));
        assertEquals("src2", IptvAccount.idForScope(Arrays.asList(a, b), "scope-b"));
        assertNull(IptvAccount.idForScope(Arrays.asList(a, b), "scope-c"));
        assertNull(IptvAccount.idForScope(Collections.emptyList(), "scope-a"));
        assertNull(IptvAccount.idForScope(null, "scope-a"));
    }

    @Test public void migrationOnlyWhenLegacyExistsAndRegistryEmpty() {
        assertTrue(IptvAccount.needsMigration(false, "sealed-blob"));
        assertFalse(IptvAccount.needsMigration(true, "sealed-blob"));
        assertFalse(IptvAccount.needsMigration(false, ""));
        assertFalse(IptvAccount.needsMigration(false, null));
    }

    @Test public void displayHostNeverCarriesUserinfo() {
        assertEquals("example.tv", IptvAccount.hostOf("http://user:secret@example.tv:8080"));
        assertEquals("", IptvAccount.hostOf("content://com.example.provider/document/1"));
        assertEquals("", IptvAccount.hostOf("not a uri"));
        IptvAccount.SourceInfo info = new IptvAccount.SourceInfo("src1", "Home", IptvAccount.XTREAM,
                IptvAccount.hostOf("http://user:secret@example.tv"), "s", 1);
        assertFalse(info.line().contains("secret"));
        assertFalse(info.line().contains("user"));
    }
}
