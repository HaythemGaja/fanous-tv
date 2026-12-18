package com.nareshjagriya.tvtown;

import java.io.Closeable;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * WIP building block for a local live recorder; NOT connected to a player.
 * A bounded, single-file circular byte store. Positions are absolute byte offsets, not
 * media times: callers must never calculate a playback timestamp from these offsets.
 * All operations are serialized, so readers see either a complete append or an error.
 * Caller must use an app-private directory and close this object on every session exit.
 */
final class LiveByteWindow implements Closeable {
    private final File file;
    private final RandomAccessFile bytes;
    private final int capacity;
    private long start;
    private long end;
    private boolean finished;
    private boolean closed;
    private IOException failure;

    LiveByteWindow(File directory, int capacity) throws IOException {
        if (directory == null || capacity <= 0) throw new IllegalArgumentException("Invalid cache directory or capacity");
        this.capacity = capacity;
        File created = File.createTempFile("fanous-live-", ".buffer", directory);
        RandomAccessFile opened;
        try {
            opened = new RandomAccessFile(created, "rw");
        } catch (IOException e) {
            created.delete();
            throw e;
        }
        file = created;
        bytes = opened;
    }

    synchronized long start() { return start; }
    synchronized long end() { return end; }

    /** Appends a whole chunk, retaining the newest capacity bytes. */
    synchronized void append(byte[] source, int offset, int length) throws IOException {
        checkRange(source, offset, length);
        checkOpen();
        if (finished) throw new IOException("Recorder already finished");
        if (length == 0) return;
        if (end > Long.MAX_VALUE - length) throw new IOException("Byte position overflow");
        long nextEnd = end + length;
        int kept = Math.min(length, capacity);
        int skipped = length - kept;
        long first = end + skipped;
        int fileOffset = (int) (first % capacity);
        int head = Math.min(kept, capacity - fileOffset);
        try {
            bytes.seek(fileOffset);
            bytes.write(source, offset + skipped, head);
            if (head < kept) {
                bytes.seek(0);
                bytes.write(source, offset + skipped + head, kept - head);
            }
        } catch (IOException e) {
            // A partially overwritten ring cannot be trusted, even at older offsets.
            failure = e;
            throw e;
        }
        end = nextEnd;
        start = Math.max(start, end - Math.min(end, (long) capacity));
    }

    /**
     * Reads available bytes without waiting. Returns 0 at the current edge while recording,
     * and -1 there after finish(). An evicted position throws rather than silently clamping.
     */
    synchronized int read(long position, byte[] target, int offset, int length) throws IOException {
        checkRange(target, offset, length);
        checkOpen();
        if (position < start) throw new EOFException("Recorded position expired");
        if (position > end) throw new IOException("Position beyond recorded edge");
        if (length == 0) return 0;
        if (position == end) return finished ? -1 : 0;
        int count = (int) Math.min((long) length, end - position);
        int fileOffset = (int) (position % capacity);
        int head = Math.min(count, capacity - fileOffset);
        try {
            bytes.seek(fileOffset);
            bytes.readFully(target, offset, head);
            if (head < count) {
                bytes.seek(0);
                bytes.readFully(target, offset + head, count - head);
            }
        } catch (IOException e) {
            failure = e;
            throw e;
        }
        return count;
    }

    /** Marks upstream EOF; retained bytes remain readable until close. */
    synchronized void finish() throws IOException {
        checkOpen();
        finished = true;
    }

    private void checkOpen() throws IOException {
        if (closed) throw new IOException("Recorder is closed");
        if (failure != null) throw new IOException("Recorder storage failed", failure);
    }

    private static void checkRange(byte[] data, int offset, int length) {
        if (data == null) throw new NullPointerException("data");
        if (offset < 0 || length < 0 || offset > data.length - length)
            throw new IndexOutOfBoundsException();
    }

    @Override public synchronized void close() throws IOException {
        if (closed) return;
        closed = true;
        IOException problem = null;
        try { bytes.close(); } catch (IOException e) { problem = e; }
        if (file.exists() && !file.delete()) {
            IOException e = new IOException("Could not delete live buffer");
            if (problem == null) problem = e; else problem.addSuppressed(e);
        }
        if (problem != null) throw problem;
    }
}
