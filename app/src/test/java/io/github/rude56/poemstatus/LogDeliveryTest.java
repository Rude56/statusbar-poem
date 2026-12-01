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

    @Test public void aBusyTransportRetriesOnceThenSleepsUntilAnotherEvent() {
        var t = new Timer(); var d = new LogDelivery(t, () -> false);
        d.reset(true); d.changed(); t.fire(); t.fire(); assertNull(t.next);
        d.changed(); assertNotNull(t.next); d.reset(false); assertNull(t.next);
    }
}
