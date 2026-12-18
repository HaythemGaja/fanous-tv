package com.nareshjagriya.tvtown;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class GuestPolicyTest {
    @Test public void emptyPolicyDeniesEverything() {
        GuestPolicy p = new GuestPolicy(null, null);
        assertFalse(p.allows("family", 1));
        assertEquals(" AND 0", p.sql());
    }
    @Test public void categoryOrIndividualTitleCanGrantAccess() {
        GuestPolicy p = new GuestPolicy(Collections.singleton("family"), Collections.singleton("42"));
        assertTrue(p.allows("family", 1));
        assertTrue(p.allows("other", 42));
        assertFalse(p.allows("other", 1));
        assertFalse(p.allows(null, 0));
    }
    @Test public void policyDefensivelyCopiesApprovals() {
        Set<String> cats = new HashSet<>(Collections.singleton("family"));
        Set<String> ids = new HashSet<>(Collections.singleton("42"));
        GuestPolicy p = new GuestPolicy(cats, ids);
        cats.clear(); ids.clear();
        assertTrue(p.allows("family", 1));
        assertTrue(p.allows("other", 42));
    }
    @Test public void sqlQuotesCategoriesAndRejectsInvalidIds() {
        GuestPolicy p = new GuestPolicy(Collections.singleton("x' OR 1=1 --"),
                new HashSet<>(Arrays.asList("42", "1) OR 1=1 --")));
        assertEquals(" AND (t.category IN ('x'' OR 1=1 --') OR t.id IN ('42'))", p.sql());
    }
}
