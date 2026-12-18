package com.nareshjagriya.tvtown;

import org.junit.Test;
import static org.junit.Assert.*;

public class AccessRevisionTest {
    @Test public void grantBumpInvalidatesCombinedVersion() {
        AccessRevision r = new AccessRevision();
        long before = AccessRevision.combined(7, r.value());
        r.bump();
        long after = AccessRevision.combined(7, r.value());
        assertNotEquals(before, after);
        // The persisted version still matters on its own (lock edits bump it in prefs).
        assertNotEquals(after, AccessRevision.combined(8, r.value()));
        assertEquals(after, AccessRevision.combined(7, r.value()));
    }
    @Test public void bumpsAreMonotonic() {
        AccessRevision r = new AccessRevision();
        long a = r.bump(), b = r.bump();
        assertTrue(b > a);
        assertEquals(b, r.value());
    }
}
