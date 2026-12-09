package com.magiii.televipnext.features.other;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DisableAppLoggingTest {

    private static final class TrackingWriter extends Writer {
        boolean flushed;
        boolean closed;

        @Override
        public void write(char[] cbuf, int off, int len) {}

        @Override
        public void flush() {
            flushed = true;
        }

        @Override
        public void close() throws IOException {
            closed = true;
        }
    }

    private static final class DummyFileLogInstance {
        OutputStreamWriter streamWriter = new OutputStreamWriter(new ByteArrayOutputStream(), StandardCharsets.UTF_8);
        TrackingWriter mtprotoWriter = new TrackingWriter();
        StringWriter unusedNullWriter = null;
        String keepTag = "keep";
    }

    @Test
    public void isLogPathArgMatchesTelegramLogPathsOnly() {
        assertTrue(DisableAppLogging.isLogPathArg(
                "/storage/emulated/0/Android/data/org.telegram.messenger.beta/files/logs/03_12_2026_07_40_00_net.txt"));
        assertTrue(DisableAppLogging.isLogPathArg(
                "/storage/emulated/0/Android/data/org.telegram.messenger.beta/files/logs/03_12_2026_07_40_00.txt"));
        assertTrue(DisableAppLogging.isLogPathArg("03_12_2026_07_40_00_net.txt"));

        assertFalse(DisableAppLogging.isLogPathArg(null));
        assertFalse(DisableAppLogging.isLogPathArg(""));
        assertFalse(DisableAppLogging.isLogPathArg("/data/user/0/org.telegram.messenger.beta/files"));
        assertFalse(DisableAppLogging.isLogPathArg("13.4.3"));
        assertFalse(DisableAppLogging.isLogPathArg("Android"));
        assertFalse(DisableAppLogging.isLogPathArg("/storage/emulated/0/Android/data/org.telegram.messenger/files/cache/img.txt"));
    }

    @Test
    public void sanitizeNativeInitArgsClearsOnlyLogPathStrings() {
        DisableAppLogging.sanitizeNativeInitArgs(null);

        Object[] args = new Object[]{
                1,
                "/data/user/0/org.telegram.messenger.beta/files",
                "/storage/emulated/0/Android/data/org.telegram.messenger.beta/files/logs/03_12_2026_07_40_00_net.txt",
                "13.4.3",
                true,
                null
        };
        DisableAppLogging.sanitizeNativeInitArgs(args);

        assertEquals(1, args[0]);
        assertEquals("/data/user/0/org.telegram.messenger.beta/files", args[1]);
        assertEquals("", args[2]);
        assertEquals("13.4.3", args[3]);
        assertEquals(true, args[4]);
        assertNull(args[5]);
    }

    @Test
    public void closeWritersOnInstanceClosesAndNullsWriterFields() {
        DisableAppLogging.closeWritersOnInstance(null);

        DummyFileLogInstance dummy = new DummyFileLogInstance();
        TrackingWriter tracked = dummy.mtprotoWriter;

        DisableAppLogging.closeWritersOnInstance(dummy);

        assertTrue(tracked.flushed);
        assertTrue(tracked.closed);
        assertNull(dummy.streamWriter);
        assertNull(dummy.mtprotoWriter);
        assertNull(dummy.unusedNullWriter);
        assertEquals("keep", dummy.keepTag);
    }

    @SuppressWarnings("unused")
    private static final class FakeDispatchQueue {
        boolean posted;
        Runnable lastTask;

        public boolean postRunnable(Runnable r) {
            posted = true;
            lastTask = r;
            return true;
        }
    }

    @SuppressWarnings("unused")
    private static final class DummyQueuedFileLogInstance {
        FakeDispatchQueue logQueue = new FakeDispatchQueue();
        TrackingWriter streamWriter = new TrackingWriter();
    }

    @Test
    public void dispatchCloseWritersPostsToLogQueueInsteadOfClosingOnCallerThread() {
        DummyQueuedFileLogInstance queued = new DummyQueuedFileLogInstance();
        TrackingWriter writer = queued.streamWriter;

        assertTrue(DisableAppLogging.dispatchCloseWritersOnInstance(queued));
        assertTrue(queued.logQueue.posted);
        // Must not close synchronously on the caller (UI) thread before the queue executes
        assertFalse(writer.closed);

        queued.logQueue.lastTask.run();
        assertTrue(writer.flushed);
        assertTrue(writer.closed);
        assertNull(queued.streamWriter);

        // Without a queue, returns false safely instead of racing on the caller thread
        DummyFileLogInstance unqueued = new DummyFileLogInstance();
        TrackingWriter untouched = unqueued.mtprotoWriter;
        assertFalse(DisableAppLogging.dispatchCloseWritersOnInstance(unqueued));
        assertFalse(untouched.closed);
    }

    @Test
    public void nativeInitHookIsRestrictedToEarlyStartupOnly() {
        assertTrue(DisableAppLogging.shouldHookNativeInit(true));
        assertFalse(DisableAppLogging.shouldHookNativeInit(false));
    }
}
