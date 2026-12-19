package com.nareshjagriya.tvtown;

import static org.junit.Assert.*;
import org.junit.Test;
import java.nio.file.*;
import java.util.EnumMap;
import java.util.concurrent.*;

public class Iptv142AuditTest {
    private static String source(String file) throws Exception {
        Path path = Paths.get("src/main/java/com/nareshjagriya/tvtown", file + ".java");
        if (!Files.exists(path)) path = Paths.get("app").resolve(path);
        return new String(Files.readAllBytes(path), java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test public void uiCanPeekAndInvalidateDuringBlockedScan() throws Exception {
        SmartShelves.Cached cache = new SmartShelves.Cached();
        CountDownLatch scanning = new CountDownLatch(1), release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> scan = pool.submit(() -> cache.get(1, 2, 3, 4, () -> {
                scanning.countDown();
                try { release.await(); } catch (InterruptedException e) { throw new AssertionError(e); }
                return new EnumMap<>(SmartShelves.Shelf.class);
            }));
            assertTrue(scanning.await(2, TimeUnit.SECONDS));
            pool.submit(() -> {
                assertNull(cache.peek(1, 2, 3, 5));
                cache.invalidate();
            }).get(2, TimeUnit.SECONDS);
            release.countDown();
            scan.get(2, TimeUnit.SECONDS);
            assertNull(cache.peek(1, 2, 3, 4));
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test public void localAndReturningHomeClampAfterRemoval() throws Exception {
        String home = source("HomeView");
        assertEquals(2, home.split("clampSuggestions\\(\\);", -1).length - 1);
        assertTrue(home.contains("freshPos = clampSmartPage(freshPos, fresh.size())"));
        assertTrue(home.contains("if (freshSel >= 0) freshSel = clampSmartPage"));
        assertTrue(home.contains("posSel = clampSmartPage(posSel, feed().size())"));
        assertTrue(home.contains("featSel = posSel;"));
        assertFalse(home.contains("fresh.get(freshPos)"));
        assertTrue(home.contains("smart.put(key, new ArrayList<>(list))"));
    }

    @Test public void savesLeaveUiAndUseRevisionKeys() throws Exception {
        String home = source("HomeView"), discover = source("DiscoverActivity");
        assertTrue(home.contains("NotInterested.save((android.app.Activity)c"));
        assertTrue(home.contains("NotInterested.save(a, source -> NotInterested.unhide"));
        assertTrue(discover.contains("NotInterested.save(act"));
        assertFalse((home + discover).contains(".invalidateSmartCache()"));
        assertTrue(source("NotInterested").contains("writes.execute("));
        assertFalse(home.contains("NotInterested.all(c).size()"));
    }

    @Test public void listInstructionsStayOutOfTheListPanel() throws Exception {
        for (String file : new String[]{"HomeView", "Customize", "DiscoverActivity", "LiveTvActivity"}) {
            String s = source(file);
            assertTrue(file, s.contains("setCustomTitle(Access.listTitle("));
            assertFalse(file, s.matches("(?s).*\\.setMessage\\([^;]*?\\)\\s*\\.setItems\\(.*"));
        }
        assertTrue(source("HomeView").contains("Create lock pattern"));
    }
}
