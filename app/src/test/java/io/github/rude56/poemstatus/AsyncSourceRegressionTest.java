package io.github.rude56.poemstatus;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AsyncSourceRegressionTest {
    private static String source(String name) throws Exception {
        File file = new File("src/main/java/io/github/rude56/poemstatus", name);
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void configTimeoutCompletesTheCallerInsteadOfOnlyClearingInternalState() throws Exception {
        String text = source("ConfigFetcher.java");
        assertTrue(text.contains("IN_FLIGHT_TIMEOUT_MS = 30_000L"));
        assertTrue(text.contains("final AtomicBoolean completed = new AtomicBoolean(false)"));
        assertTrue(text.contains("final Runnable timeout = () -> finish(completed, cb, null)"));
        assertTrue(text.contains("MAIN.postDelayed(timeout, IN_FLIGHT_TIMEOUT_MS)"));
        assertTrue(text.contains("completed.compareAndSet(false, true)"));
        assertTrue(text.contains("cb.onResult(result)"));
        assertFalse(text.contains("IN_FLIGHT.set(false)"));
        assertFalse(text.contains("static final Runnable RELEASE"));
    }

    @Test
    public void configLateResultAndRejectionUseTheSameMainThreadCompletionGate() throws Exception {
        String text = source("ConfigFetcher.java");
        assertTrue(text.contains("MAIN.post(() -> {\n"
                + "                    MAIN.removeCallbacks(timeout);\n"
                + "                    finish(completed, cb, result);"));
        assertTrue(text.contains("MAIN.post(() -> finish(completed, cb, null))"));
        assertTrue(text.contains("MAIN.post(() -> cb.onResult(null))"));
        assertFalse(text.contains("static final AtomicBoolean IN_FLIGHT"));
    }

    @Test
    public void blockedBinderCallsHaveABoundedPoolWithNoPendingQueue() throws Exception {
        String text = source("ConfigFetcher.java");
        assertTrue(text.contains("MAX_WORKERS = 2"));
        assertTrue(text.contains("new ThreadPoolExecutor("));
        assertTrue(text.contains("0, MAX_WORKERS, 60L, TimeUnit.SECONDS"));
        assertTrue(text.contains("new SynchronousQueue<>()"));
        assertFalse(text.contains("newSingleThreadExecutor"));
        assertFalse(text.contains("newCachedThreadPool"));
        assertFalse(text.contains(".cancel("));
    }

    @Test
    public void logWorkerStaysBoundedAndRejectsSnapshotsFromPreviousRecordings() throws Exception {
        String text = source("LogSink.java");
        assertTrue(text.contains("volatile android.content.Context context"));
        assertTrue(text.contains("new ArrayBlockingQueue<>(2)"));
        assertTrue(text.contains("BUSY.compareAndSet(false, true)"));
        assertTrue(text.contains("epoch != generation || !Log.debug() || !session.equals(Log.recording())"));
        int send = text.indexOf("if (send(resolver, session, text, false))");
        assertTrue(send >= 0 && text.indexOf("lastPushed = text") > send);
        assertTrue(text.contains("generation++"));
    }

    @Test
    public void stoppingCapturesTheLastLinesBeforeClearingAndFlushesOffMain() throws Exception {
        String log = source("Log.java");
        String sink = source("LogSink.java");
        int finish = log.indexOf("LogSink.finish(previous, snapshot())");
        assertTrue(finish >= 0 && log.indexOf("clearRing()", finish) > finish);
        int stop = sink.indexOf("static void finish(");
        assertTrue(sink.indexOf("IO.execute(", stop) > stop);
        assertTrue(sink.indexOf("send(ctx.getContentResolver(), session, snapshot.text(), true)", stop)
                > sink.indexOf("IO.execute(", stop));
    }

    @Test
    public void providerConfigUsesReadOnlyDescriptorAndLogTransportAuthenticatesEachSession() throws Exception {
        String config = source("ConfigFetcher.java");
        String log = source("LogSink.java");
        String provider = source("ConfigProvider.java");
        assertTrue(config.contains("openFileDescriptor(uri, \"r\")"));
        assertTrue(config.contains("ConfigSnapshot.read(input, lastDigest)"));
        assertTrue(provider.contains("ParcelFileDescriptor.MODE_READ_ONLY"));
        assertTrue(provider.contains("!isTrustedCaller()"));
        assertTrue(log.contains("extras.putString(\"token\", FeatureAudit.PROVIDER_TOKEN)"));
        assertTrue(log.contains("extras.putString(\"text\", text)"));
        assertTrue(log.contains("extras.putString(\"session\", session)"));
        assertTrue(source("DebugLogStore.java").contains("id.equals(prefs.getString(ConfigKeys.DEBUG_SESSION"));
        assertTrue(log.contains("FeatureAudit.PROVIDER_LOG_METHOD, null, extras"));
        assertTrue(log.contains("extras.putString(\"session\", session)"));
        assertTrue(source("DebugLogStore.java").contains("id.equals(prefs.getString(ConfigKeys.DEBUG_SESSION"));
    }
}
