package com.nareshjagriya.tvtown;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 1.3-iptv.94 (#150): the perfecting pass 39 — fresh eyes over the whole app.
 * Pins: the catalog page cache key names its group and query unambiguously (a
 * slash in either let two different pages share one entry); the credential
 * scrubber drops the underscore spellings and a password-less userinfo, as its
 * fail-closed rule promises; a reminder notification id is not a 32-bit
 * String.hashCode (two titles whose names differ only where "Aa"/"BB" hashes
 * alike overwrote each other's shade entry). Findings in CHANGELOG #150.
 */
public class Iptv94Test {

    // The key builder stays private; reflection pins its contract either way.
    private static String pageKey(String kind, String group, String query, String sort, int skip, int limit)
            throws Exception {
        Method m = Iptv.class.getDeclaredMethod("pageKey", String.class, String.class, String.class,
                String.class, int.class, int.class);
        m.setAccessible(true);
        return (String) m.invoke(null, kind, group, query, sort, skip, limit);
    }

    // ---- catalog page cache keys are unambiguous ---------------------------------------------

    @Test public void pageKeysDifferAcrossSegmentBoundaries() throws Exception {
        // Joined bare with "/", ("a", "b/c") and ("a/b", "c") built one key, so the
        // cached page for a search inside one group was served for the other.
        assertNotEquals(pageKey("movie", "a", "b/c", "catalog", 0, 20),
                pageKey("movie", "a/b", "c", "catalog", 0, 20));
        // A missing group and a group literally named "null" built one key too.
        assertNotEquals(pageKey("movie", null, "x", "catalog", 0, 20),
                pageKey("movie", "null", "x", "catalog", 0, 20));
        assertEquals(pageKey("movie", "g", "q", "catalog", 5, 20),
                pageKey("movie", "g", "q", "catalog", 5, 20));
    }

    // ---- the scrubber drops underscore spellings and bare userinfo ----------------------------

    @Test public void underscoreCredentialSpellingsAreScrubbed() {
        String out = Secrets.scrub("http://srv/player_api.php?user_name=alice&pass_word=s3cret&action=get_vod");
        assertFalse(out.contains("alice"));
        assertFalse(out.contains("s3cret"));
        assertTrue(out.contains("user_name=***"));
        assertTrue(out.contains("pass_word=***"));

        String json = Secrets.scrub("{\"user_name\":\"alice\",\"pass_word\":\"s3cret\"}");
        assertFalse(json.contains("alice"));
        assertFalse(json.contains("s3cret"));
    }

    @Test public void passwordlessUserinfoIsScrubbed() {
        String out = Secrets.scrub("https://bob@host.example/x");
        assertFalse(out.contains("bob@"));
        assertTrue(out.contains("https://***@host.example/x"));
        // No userinfo, no credential: ordinary addresses pass untouched.
        assertEquals("https://host.example/a/b.jpg", Secrets.scrub("https://host.example/a/b.jpg"));
        assertEquals("bob@example.com", Secrets.scrub("bob@example.com"));
    }

    // ---- reminder notification ids are not 32-bit string hashes --------------------------------

    @Test public void reminderIdsDifferForHashCollidingNames() {
        // "Aa" and "BB" share a Java hashCode (2112), so two reminder titles
        // differing only there got one notification id: the second overwrote
        // the first in the shade (and merged their PendingIntents).
        assertEquals("Aa".hashCode(), "BB".hashCode());   // the collision the pin exploits
        assertNotEquals(AvailabilityList.reminderNotificationId("movie", "Aa title"),
                AvailabilityList.reminderNotificationId("movie", "BB title"));
        assertEquals(AvailabilityList.reminderNotificationId("movie", "Aa title"),
                AvailabilityList.reminderNotificationId("movie", "Aa title"));
        assertNotEquals(AvailabilityList.stableId("Aa"), AvailabilityList.stableId("BB"));
        assertEquals(AvailabilityList.stableId("scope-a"), AvailabilityList.stableId("scope-a"));
    }

    // ---- single-flight fetches never overlap, even across a superseded flight ------------------

    private static Net.FlightWork<String> flightWork(String out, CountDownLatch inside, CountDownLatch release,
                                                     AtomicInteger concurrent, AtomicInteger maxConcurrent,
                                                     AtomicInteger invocations) {
        return () -> {
            invocations.incrementAndGet();
            maxConcurrent.accumulateAndGet(concurrent.incrementAndGet(), Math::max);
            inside.countDown();
            try {
                if (!release.await(10, TimeUnit.SECONDS)) throw new IOException("test latch timeout");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", interrupted);
            } finally {
                concurrent.decrementAndGet();
            }
            return out;
        };
    }

    @Test public void singleFlightNeverOverlapsSupersededWaiters() throws Exception {
        // The pre-#150 flight removed its key while a waiter still queued on the
        // removed lock object: a third caller then started a fresh flight and the
        // two ran together (two fetches, one cache ".tmp" file). Latch-driven: A
        // holds its flight, B queues on it, A finishes, C arrives while B runs.
        AtomicInteger concurrent = new AtomicInteger(), maxConcurrent = new AtomicInteger(), invocations = new AtomicInteger();
        CountDownLatch aInside = new CountDownLatch(1), releaseA = new CountDownLatch(1);
        CountDownLatch bInside = new CountDownLatch(1), releaseB = new CountDownLatch(1);
        CountDownLatch cInside = new CountDownLatch(1), releaseC = new CountDownLatch(1);
        AtomicReference<String> resultA = new AtomicReference<>(), resultB = new AtomicReference<>(), resultC = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();

        Thread a = new Thread(() -> runFlight("a", aInside, releaseA, concurrent, maxConcurrent, invocations, resultA, failure));
        Thread b = new Thread(() -> runFlight("b", bInside, releaseB, concurrent, maxConcurrent, invocations, resultB, failure));
        Thread c = new Thread(() -> runFlight("c", cInside, releaseC, concurrent, maxConcurrent, invocations, resultC, failure));
        a.setDaemon(true); b.setDaemon(true); c.setDaemon(true);

        a.start();
        assertTrue("A inside", aInside.await(10, TimeUnit.SECONDS));
        b.start();                       // queues on A's flight
        releaseA.countDown();            // A finishes and removes its flight
        assertTrue("B inside after A", bInside.await(10, TimeUnit.SECONDS));
        c.start();                       // arrives while B holds the live flight
        assertFalse("C must wait for B", cInside.await(300, TimeUnit.MILLISECONDS));
        releaseB.countDown();
        assertTrue("C inside after B", cInside.await(10, TimeUnit.SECONDS));
        releaseC.countDown();
        a.join(10_000); b.join(10_000); c.join(10_000);
        assertFalse(a.isAlive() || b.isAlive() || c.isAlive());
        assertEquals(null, failure.get());
        assertEquals("a", resultA.get());
        assertEquals("b", resultB.get());
        assertEquals("c", resultC.get());
        assertEquals(3, invocations.get());
        assertEquals(1, maxConcurrent.get());
    }

    private static void runFlight(String key, CountDownLatch inside, CountDownLatch release,
                                  AtomicInteger concurrent, AtomicInteger maxConcurrent, AtomicInteger invocations,
                                  AtomicReference<String> result, AtomicReference<Throwable> failure) {
        try {
            result.set(Net.singleFlight("k94", flightWork(key, inside, release, concurrent, maxConcurrent, invocations)));
        } catch (Throwable t) {
            failure.compareAndSet(null, t);
        }
    }

    @Test public void singleFlightFreesTheKeyAfterAFailure() throws Exception {
        try {
            Net.singleFlight("k94-fail", () -> { throw new IOException("boom"); });
            org.junit.Assert.fail("the failure must reach the caller");
        } catch (IOException expected) {
            assertEquals("boom", expected.getMessage());
        }
        assertEquals("ok", Net.singleFlight("k94-fail", () -> "ok"));
    }

    // ---- version -------------------------------------------------------------------------------

    @Test public void versionIsIptv140() throws Exception {
        String gradle = null;
        for (String root : new String[]{".", "app", "..", "../app"}) {
            File f = new File(root, "build.gradle");
            if (f.exists()) { gradle = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); break; }
        }
        assertTrue(gradle != null && gradle.contains("versionCode 154"));
        assertTrue(gradle != null && gradle.contains("versionName '1.3-iptv.144'"));
    }
}
