package com.nareshjagriya.tvtown;

import org.junit.Test;
import static org.junit.Assert.*;

public class SecretsTest {
    @Test public void scrubsXtreamApiCredentials() {
        String out = Secrets.scrub("http://srv:80/player_api.php?username=alice&password=s3cret&action=get_vod");
        assertFalse(out.contains("alice"));
        assertFalse(out.contains("s3cret"));
        assertTrue(out.contains("password=***"));
    }
    @Test public void scrubsStreamPathCredentials() {
        String out = Secrets.scrub("http://srv/live/alice/s3cret/42.ts");
        assertFalse(out.contains("alice"));
        assertFalse(out.contains("s3cret"));
        assertTrue(out.contains("/live/***/***/42.ts"));
        String timeshift = Secrets.scrub("http://srv/timeshift/bob/hunter2/60/2026-01-01:10-00/7.ts");
        assertFalse(timeshift.contains("hunter2"));
    }
    @Test public void scrubsBearerApiKey() {
        assertFalse(Secrets.scrub("Authorization: Bearer abc.def.ghi").contains("abc.def"));
        assertFalse(Secrets.scrub("https://api.example/3/x?api_key=0123456789abcdef0123456789abcdef").contains("0123456789abcdef0123456789abcdef"));
    }
    @Test public void plainTextPassesThrough() {
        assertEquals("Could not read this IPTV server response.", Secrets.scrub("Could not read this IPTV server response."));
        assertEquals("", Secrets.scrub(null));
    }
    static class SQLiteFullException extends RuntimeException {
        SQLiteFullException(String m) { super(m); }
    }
    @Test public void storageFailuresGetHonestRecoveryText() {
        String out = Secrets.setupError(new SQLiteFullException("database or disk is full"));
        assertTrue(out.contains("Free space"));
        assertFalse(out.contains("disk is full"));
    }
    @Test public void ioMessagesAreScrubbedNotEchoed() {
        String out = Secrets.setupError(new java.io.IOException("http://srv/live/u/p/1.ts refused"));
        assertFalse(out.contains("/u/p/"));
    }
    @Test public void unknownFailuresStayGeneric() {
        assertEquals("Could not connect. Try again.", Secrets.setupError(new RuntimeException("boom /live/x/y/1.ts")));
        assertEquals("Could not connect. Try again.", Secrets.setupError(null));
    }
}
