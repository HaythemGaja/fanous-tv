package com.nareshjagriya.tvtown;

import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

public class LiveByteWindowTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private static byte[] b(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    private static String read(LiveByteWindow w, long at, int count) throws IOException {
        byte[] data = new byte[count];
        int n = w.read(at, data, 0, count);
        return new String(data, 0, n, StandardCharsets.UTF_8);
    }

    @Test public void appendReadAndTemporaryFileCleanup() throws Exception {
        try (LiveByteWindow w = new LiveByteWindow(tmp.getRoot(), 8)) {
            w.append(b("abc"), 0, 3);
            assertEquals(0, w.start()); assertEquals(3, w.end());
            assertEquals("abc", read(w, 0, 8));
            assertEquals(1, tmp.getRoot().listFiles().length);
        }
        assertEquals(0, tmp.getRoot().listFiles().length);
    }

    @Test public void wrapEvictsOldBytesButPreservesOrder() throws Exception {
        try (LiveByteWindow w = new LiveByteWindow(tmp.getRoot(), 5)) {
            w.append(b("abcd"), 0, 4); w.append(b("efg"), 0, 3);
            assertEquals(2, w.start()); assertEquals(7, w.end());
            assertEquals("cdefg", read(w, 2, 10));
            assertTrue(tmp.getRoot().listFiles()[0].length() <= 5);
            try { w.read(1, new byte[1], 0, 1); fail("must not clamp expired offset"); }
            catch (EOFException expected) { }
        }
    }

    @Test public void oversizedAppendKeepsOnlyTailAtAbsoluteOffsets() throws Exception {
        try (LiveByteWindow w = new LiveByteWindow(tmp.getRoot(), 4)) {
            w.append(b("x"), 0, 1); w.append(b("abcdefghij"), 0, 10);
            assertEquals(7, w.start()); assertEquals(11, w.end());
            assertEquals("ghij", read(w, 7, 4));
            assertTrue(tmp.getRoot().listFiles()[0].length() <= 4);
        }
    }

    @Test public void recordingEdgeAndFinishedEdgeAreDifferent() throws Exception {
        try (LiveByteWindow w = new LiveByteWindow(tmp.getRoot(), 4)) {
            byte[] target = new byte[4];
            assertEquals(0, w.read(0, target, 0, 4));
            w.append(b("ok"), 0, 2); w.finish();
            assertEquals("ok", read(w, 0, 4));
            assertEquals(-1, w.read(2, target, 0, 4));
            try { w.append(b("x"), 0, 1); fail("finished"); } catch (IOException expected) { }
        }
    }

    @Test public void respectsOffsetsAndRejectsInvalidReads() throws Exception {
        try (LiveByteWindow w = new LiveByteWindow(tmp.getRoot(), 8)) {
            w.append(b("-hello-"), 1, 5);
            byte[] out = b("........");
            assertEquals(3, w.read(1, out, 2, 3));
            assertArrayEquals(b("..ell..."), out);
            try { w.read(6, out, 0, 1); fail("future position"); } catch (IOException expected) { }
            try { w.append(b("abc"), 2, 2); fail("bad range"); } catch (IndexOutOfBoundsException expected) { }
        }
    }

    @Test public void closedWindowCannotBeUsedAndCloseIsIdempotent() throws Exception {
        LiveByteWindow w = new LiveByteWindow(tmp.getRoot(), 3);
        w.close(); w.close();
        try { w.read(0, new byte[1], 0, 1); fail("closed"); } catch (IOException expected) { }
        try { w.append(b("x"), 0, 1); fail("closed"); } catch (IOException expected) { }
    }

    @Test public void invalidCapacityDoesNotCreateAFile() throws Exception {
        try { new LiveByteWindow(tmp.getRoot(), 0); fail("invalid capacity"); }
        catch (IllegalArgumentException expected) { }
        assertEquals(0, tmp.getRoot().listFiles().length);
    }
}
