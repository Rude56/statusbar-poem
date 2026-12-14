package io.github.rude56.poemstatus;

import java.util.ArrayList;
import org.junit.Test;
import static org.junit.Assert.*;

public class LogDeliveryTest {
    static class Timer implements LogDelivery.Timer {
        Runnable next;
        final ArrayList<Long> delays = new ArrayList<>();
        public void post(Runnable job, long ms) { assertNull(next); next = job; delays.add(ms); }
        public void cancel(Runnable job) { assertSame(next, job); next = null; }
        void fire() { var task = next; next = null; task.run(); }
    }
    @Test public void deliversTheInitialSnapshotAndTheLastPauseWithoutAPeriodicTick() {
        var t = new Timer(); int[] sent = {0};
        var d = new LogDelivery(t, () -> { sent[0]++; return true; });
        d.changed(); assertNull(t.next);
        d.reset(true); d.changed(); d.changed(); t.fire();
        d.changed(); d.changed(); t.fire(); assertNull(t.next);
        assertEquals(java.util.List.of(0L, 2000L), t.delays); assertEquals(2, sent[0]);
        d.changed(); d.reset(false); assertNull(t.next); d.changed(); assertNull(t.next);
    }
    @Test public void asynchronousRejectionDoesNotSilentlyLoseTheTailOrRetryForever() {
        var timer = new Timer(); var delivery = new LogDelivery(timer, () -> true);
        delivery.reset(true); delivery.changed(); timer.fire();
        delivery.failed(); assertNotNull(timer.next); timer.fire();
        delivery.failed(); assertNull(timer.next);
        delivery.changed(); timer.fire(); delivery.reset(false); delivery.failed(); assertNull(timer.next);
    }

    @Test public void uiEvidenceIsLocalToTheRecordingAndKeepsChangesAcrossSleep() {
        var timer = new Timer(); long[] ms = {0};
        String label = Log.field("胶囊\n标题: \"曲目\"😀", 100);
        assertEquals("\"胶囊\\n标题: \\\"曲目\\\"😀\"", label);
        assertEquals("\"A…\"", Log.field("A😀BCD", 4));
        var scene = new ArrayList<>(java.util.List.of("title=" + label, "text=12:00"));
        var events = new ArrayList<String>();
        var recorder = new UiSampleRecorder(timer, () -> ms[0], () -> scene, events::add);
        recorder.request(); assertNull(timer.next);
        recorder.setActive(true); timer.fire();
        assertEquals(java.util.List.of("UI + title=" + label, "UI + text=12:00"), events);
        ms[0] = 10; recorder.request(); recorder.request();
        assertEquals(java.util.List.of(0L, 2000L, 490L), timer.delays);
        ms[0] = 500; timer.fire(); assertEquals(2, events.size());
        recorder.setActive(false); recorder.request(); assertNull(timer.next);
        scene.set(1, "text=12:01"); ms[0] = 8000; recorder.setActive(true); timer.fire();
        assertEquals(java.util.List.of("UI - text=12:00", "UI + text=12:01"), events.subList(2, 4));
        assertTrue(recorder.latest().contains("sampledAt=+8.000s"));
        assertTrue(recorder.latest().contains(label)); assertFalse(recorder.latest().contains("12:00"));
        recorder.setActive(false); assertNull(timer.next);
        var fresh = new UiSampleRecorder(timer, () -> 0L, java.util.List::of, events::add);
        assertFalse(fresh.latest().contains(label));
    }

    @Test public void aBusyTransportRetriesOnceThenSleepsUntilAnotherEvent() {
        var t = new Timer(); var d = new LogDelivery(t, () -> false);
        d.reset(true); d.changed(); t.fire(); t.fire(); assertNull(t.next);
        d.changed(); assertNotNull(t.next); d.reset(false); assertNull(t.next);
    }
}
