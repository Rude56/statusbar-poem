package io.github.rude56.poemstatus;

import org.junit.Test;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.Assert.*;

public final class ForegroundMonitorTest {
    private final FakeScheduler clock = new FakeScheduler();
    private final List<Consumer<String>> started = new ArrayList<>();
    private final List<String> changes = new ArrayList<>();
    private final ForegroundMonitor monitor = new ForegroundMonitor(clock, started::add, changes::add);

    @Test public void recordingCountsQueriesWithoutChangingTheirSchedule() {
        monitor.setActive(true);
        started.get(0).accept("initial");
        monitor.setMeasuring(true);
        clock.advanceTo(5_000);
        started.get(1).accept("initial");
        assertEquals("FG summary taskEvents=0 probesRequested=1 periodicChecks=1 checkIntervalMs=5000",
                monitor.diagnosticSummary());
        clock.advanceTo(6_000);
        monitor.taskChanged();
        assertEquals("FG summary taskEvents=1 probesRequested=2 periodicChecks=1 checkIntervalMs=15000",
                monitor.diagnosticSummary());
        monitor.setActive(false);
        assertTrue(monitor.diagnosticSummary().endsWith("checkIntervalMs=0"));
        monitor.setMeasuring(false);
        assertTrue(monitor.diagnosticSummary().contains("probesRequested=0"));
    }

    @Test public void usesFiveSecondsUntilItHearsARealTaskEvent() {
        monitor.setActive(true);
        started.get(0).accept("initial");
        clock.advanceTo(4_999);
        assertEquals(1, started.size());
        clock.advanceTo(5_000);
        started.get(1).accept("initial");
        clock.advanceTo(6_000);
        monitor.taskChanged();
        started.get(2).accept("next");
        clock.advanceTo(20_999);
        assertEquals(3, started.size());
        clock.advanceTo(21_000);
        assertEquals(4, started.size());
        assertEquals(List.of("initial", "next"), changes);
    }

    @Test public void deactivationCancelsQueuedWorkAndDiscardsLateResultsEvenAfterWake() {
        monitor.setActive(true);
        started.get(0).accept("before-sleep");
        clock.advanceTo(400);
        monitor.taskChanged();
        monitor.setActive(false);
        assertTrue(clock.tasks.isEmpty());
        clock.advanceTo(60_000);
        assertEquals(2, started.size());
        monitor.setActive(true);
        started.get(1).accept("stale");
        assertEquals("before-sleep", monitor.current());
        started.get(2).accept(""); // An unresolved first query must not retain a stale match indefinitely.
        assertEquals("", monitor.current());
        clock.advanceTo(60_400);
        monitor.taskChanged();
        started.get(3).accept("awake");
        assertEquals(List.of("before-sleep", "", "awake"), changes);
        monitor.forgetCurrent();
        assertEquals("", monitor.current());
    }

    @Test public void aBurstDuringQueryOrThrottleOnlyQueuesOneFollowUp() {
        monitor.setActive(true);
        for (int i = 0; i < 10; i++) monitor.taskChanged();
        started.get(0).accept("one");
        for (int i = 0; i < 10; i++) monitor.taskChanged();
        clock.advanceTo(399);
        assertEquals(1, started.size());
        clock.advanceTo(400);
        assertEquals(2, started.size());
        started.get(1).accept("two");
        clock.advanceTo(5_000);
        assertEquals(2, started.size());
    }

    @Test public void overdueProbeCanBeRetriedWithoutApplyingItsOldResult() {
        monitor.setActive(true);
        clock.advanceTo(5_000);
        assertEquals(2, started.size());
        started.get(0).accept("late");
        started.get(1).accept("current");
        assertEquals(List.of("current"), changes);
    }

    @Test public void trackingRequiresAllThreeConditions() {
        for (int flags = 0; flags < 8; flags++) {
            assertEquals(flags == 7, ForegroundMonitor.shouldTrack((flags & 1) != 0,
                    (flags & 2) != 0, (flags & 4) != 0));
        }
    }

    private static final class FakeScheduler implements ForegroundMonitor.Scheduler {
        final Map<Runnable, Long> tasks = new IdentityHashMap<>();
        long now;
        @Override public long now() { return now; }
        @Override public void post(Runnable task, long delay) {
            assertNull("Duplicate schedule", tasks.put(task, now + delay));
        }
        @Override public void cancel(Runnable task) { tasks.remove(task); }
        void advanceTo(long end) {
            while (true) {
                var next = tasks.entrySet().stream().min(Map.Entry.comparingByValue()).orElse(null);
                if (next == null || next.getValue() > end) break;
                Runnable action = next.getKey();
                now = next.getValue();
                tasks.remove(action);
                action.run();
            }
            now = end;
        }
    }
}
