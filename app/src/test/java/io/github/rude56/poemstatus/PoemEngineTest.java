package io.github.rude56.poemstatus;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PoemEngineTest {

    private static final class FakeHost implements PoemEngine.Host {
        int startCount;
        int stopCount;
        int restoreCount;
        int scheduleCount;
        int playbackChecks;
        int cancelCount;
        boolean available = true;
        long now;
        int suspendCount;
        long lastClockMs = -1;
        final List<PoemEngine.State> states = new ArrayList<>();
        final List<String> events = new ArrayList<>();
        final List<String> diagnostics = new ArrayList<>();

        @Override
        public void onPaused(String reason) {
            diagnostics.add(reason);
        }

        @Override
        public void onClockPhase(boolean resumed, long remainingMs) {
            diagnostics.add((resumed ? "resume:" : "start:") + remainingMs);
        }
        PoemItem lastPoem;
        String lastText;
        int lastSpeed;

        @Override
        public boolean startCrawl(PoemItem poem, int speedPx) {
            if (!available) return false;
            startCount++;
            events.add("start");
            lastPoem = poem;
            lastText = poem.text;
            lastSpeed = speedPx;
            return true;
        }

        @Override
        public void suspendCrawl() {
            suspendCount++;
        }

        @Override
        public void stopCrawl() {
            stopCount++;
            events.add("stop");
        }

        @Override
        public void restoreModules() {
            restoreCount++;
            events.add("restore");
        }

        @Override
        public void requestPlaybackCheck() {
            playbackChecks++;
        }

        @Override
        public void scheduleClock(long delayMs) {
            scheduleCount++;
            events.add("clock");
            lastClockMs = delayMs;
        }

        @Override
        public void cancelClock() {
            cancelCount++;
        }

        @Override
        public void onStateChanged(PoemEngine.State state) {
            states.add(state);
        }
    }

    private static PoemEngine newEngine(FakeHost host, PoemConfig cfg, List<PoemItem> poems) {
        PoemEngine e = new PoemEngine(host, () -> host.now);
        e.configure(cfg, poems);
        return e;
    }

    private static PoemConfig enabledConfig(int clockSeconds) {
        PoemConfig c = new PoemConfig();
        c.enabled = true;
        c.clockSeconds = clockSeconds;
        c.speedPx = 120;
        return c;
    }

    @Test
    public void notificationShadeClearsOcclusionAndResumesSamePoem() {
        FakeHost host = new FakeHost();
        PoemEngine engine = newEngine(host, enabledConfig(10), PoemLibrary.defaults());
        ShadeState shade = new ShadeState();
        engine.tick(false, "");
        PoemItem poem = engine.currentPoem();
        shade.status(2);
        engine.tick(shade.coversPoem(true), "notification-shade");
        assertEquals(PoemEngine.State.PAUSED, engine.state());
        assertFalse(engine.frameCallbackActive());
        assertEquals(1, host.suspendCount);
        assertTrue(host.restoreCount > 0);
        engine.tick(true, "notification-shade");
        assertEquals(1, host.suspendCount);
        shade.status(1);
        engine.tick(shade.coversPoem(true), "");
        assertEquals(PoemEngine.State.CRAWL, engine.state());
        assertEquals(poem, engine.currentPoem());
        assertEquals(2, host.startCount);
    }

    @Test
    public void diagnosticsCaptureFastPauseChangesAndResumedClock() {
        FakeHost host = new FakeHost();
        PoemEngine e = newEngine(host, enabledConfig(10), PoemLibrary.defaults());
        e.tick(false, "");
        e.onCrawlFinished();
        host.now += 300;
        e.pause("lockscreen");
        e.pause("lockscreen");
        e.pause("screen-off");
        host.now += 30_000;
        e.tick(false, "");
        e.pause("lockscreen");
        assertEquals(List.of("start:10000", "lockscreen", "screen-off", "resume:9700", "lockscreen"),
                host.diagnostics);
    }

    @Test
    public void crawlToClockToCrawlCycle() {
        FakeHost host = new FakeHost();
        PoemConfig cfg = enabledConfig(10);
        PoemEngine e = newEngine(host, cfg, PoemLibrary.enabledOnly(PoemLibrary.defaults()));

        e.tick(false, "");
        assertEquals(PoemEngine.State.CRAWL, e.state());
        assertTrue("爬行阶段必须有帧回调", e.frameCallbackActive());
        assertEquals(1, host.startCount);

        e.onCrawlFinished();
        assertEquals(PoemEngine.State.CLOCK, e.state());
        assertFalse("时间阶段不允许帧回调", e.frameCallbackActive());
        assertTrue("时间阶段前必须恢复系统栏", host.restoreCount >= 1);
        assertEquals(1, host.scheduleCount);
        assertEquals(10_000L, host.lastClockMs);
        host.now += 10_000L;

        e.onClockElapsed();
        assertEquals(PoemEngine.State.CRAWL, e.state());
        assertEquals(2, host.startCount);

        int lastRestore = host.events.lastIndexOf("restore");
        int lastStart = host.events.lastIndexOf("start");
        assertTrue("换首前必须已恢复系统栏", lastRestore >= 0 && lastRestore < lastStart);
    }

    @Test
    public void zeroClockRestoresThenContinuesWithoutReportingATemporaryState() {
        FakeHost host = new FakeHost();
        List<PoemItem> poems = PoemLibrary.defaults();
        PoemEngine e = newEngine(host, enabledConfig(0), poems);
        e.tick(false, "");
        int restoreBefore = host.restoreCount;
        e.onCrawlFinished();
        e.onCrawlFinished();
        assertEquals(1, host.playbackChecks);
        assertEquals(0, host.scheduleCount);
        assertTrue(host.restoreCount > restoreBefore);
        assertFalse(e.frameCallbackActive());
        assertEquals(1, host.startCount);
        e.tick(false, "");
        assertEquals(poems.get(1).id, host.lastPoem.id);
        assertEquals(List.of(PoemEngine.State.CRAWL), host.states);
        assertTrue(e.frameCallbackActive());
    }

    @Test
    public void zeroClockHandoffReportsRealPausesAndKeepsTheNextPoemWhenAViewIsMissing() {
        FakeHost host = new FakeHost();
        List<PoemItem> poems = PoemLibrary.defaults();
        PoemEngine e = newEngine(host, enabledConfig(0), poems);
        e.tick(false, "");
        e.onCrawlFinished();
        e.tick(true, "screen-off");
        assertEquals(PoemEngine.State.PAUSED, e.state());
        assertEquals(1, host.startCount);
        assertEquals(0, host.suspendCount);
        host.available = false;
        e.tick(false, "");
        assertEquals(PoemEngine.State.PAUSED, e.state());
        assertEquals("view-unavailable", e.lastPauseReason());
        assertEquals(poems.get(1).id, e.currentPoem().id);
        assertFalse(e.frameCallbackActive());
        host.available = true;
        e.tick(false, "");
        assertEquals(poems.get(1).id, host.lastPoem.id);
        assertTrue(e.frameCallbackActive());
    }

    @Test
    public void pauseRestoresAndStopsFrames() {
        FakeHost host = new FakeHost();
        PoemEngine e = newEngine(host, enabledConfig(5), PoemLibrary.enabledOnly(PoemLibrary.defaults()));
        e.tick(false, "");
        assertTrue(e.frameCallbackActive());

        int restoreBefore = host.restoreCount;
        e.tick(true, "screen-off");
        assertEquals(PoemEngine.State.PAUSED, e.state());
        assertFalse(e.frameCallbackActive());
        assertEquals("屏幕熄灭必须恢复系统栏", restoreBefore + 1, host.restoreCount);
        assertEquals(1, host.suspendCount);
        assertEquals("screen-off", e.lastPauseReason());
    }

    @Test
    public void pauseDuringClockCancelsTimer() {
        FakeHost host = new FakeHost();
        PoemEngine e = newEngine(host, enabledConfig(30), PoemLibrary.enabledOnly(PoemLibrary.defaults()));
        e.tick(false, "");
        e.onCrawlFinished();
        assertEquals(PoemEngine.State.CLOCK, e.state());
        int cancelBefore = host.cancelCount;
        e.tick(true, "landscape");
        assertEquals(PoemEngine.State.PAUSED, e.state());
        assertTrue(host.cancelCount > cancelBefore);
        assertFalse(e.frameCallbackActive());
    }

    @Test
    public void resumeFromPauseStartsAgain() {
        FakeHost host = new FakeHost();
        PoemEngine e = newEngine(host, enabledConfig(5), PoemLibrary.enabledOnly(PoemLibrary.defaults()));
        e.tick(false, "");
        e.tick(true, "whitelist");
        assertEquals(PoemEngine.State.PAUSED, e.state());
        e.tick(false, "");
        assertEquals(PoemEngine.State.CRAWL, e.state());
        assertEquals(2, host.startCount);
    }

    @Test
    public void missingIconBoundsSuspendOnceAndRecoveryKeepsCurrentPoem() {
        FakeHost host = new FakeHost();
        PoemEngine e = newEngine(host, enabledConfig(0), PoemLibrary.enabledOnly(PoemLibrary.defaults()));
        e.tick(false, "");
        PoemItem current = e.currentPoem();
        for (int i = 0; i < 4; i++) e.tick(true, "icon-bounds-unavailable");
        assertEquals(PoemEngine.State.PAUSED, e.state());
        assertEquals(1, host.suspendCount);
        assertEquals(1, host.startCount);
        assertFalse(e.frameCallbackActive());
        e.tick(false, "");
        assertEquals(PoemEngine.State.CRAWL, e.state());
        assertTrue(e.frameCallbackActive());
        assertTrue(current == e.currentPoem());
        assertTrue(current == host.lastPoem);
        assertEquals(2, host.startCount);
    }

    @Test
    public void disabledModuleNeverStarts() {
        FakeHost host = new FakeHost();
        PoemConfig cfg = enabledConfig(5);
        cfg.enabled = false;
        PoemEngine e = newEngine(host, cfg, PoemLibrary.enabledOnly(PoemLibrary.defaults()));
        e.tick(false, "");
        assertEquals(0, host.startCount);
        assertEquals(PoemEngine.State.PAUSED, e.state());
        assertFalse(e.frameCallbackActive());
    }

    @Test
    public void emptyLibraryNeverStarts() {
        FakeHost host = new FakeHost();
        PoemEngine e = newEngine(host, enabledConfig(5), new ArrayList<PoemItem>());
        e.tick(false, "");
        assertEquals(0, host.startCount);
        assertFalse(e.frameCallbackActive());
    }

    @Test
    public void clockStateHasNoFrameCallbackAfterManyTicks() {
        FakeHost host = new FakeHost();
        PoemEngine e = newEngine(host, enabledConfig(60), PoemLibrary.enabledOnly(PoemLibrary.defaults()));
        e.tick(false, "");
        e.onCrawlFinished();
        for (int i = 0; i < 50; i++) {
            e.tick(false, "");
        }
        assertEquals("时间阶段重复 tick 不应重新开始", 1, host.startCount);
        assertFalse(e.frameCallbackActive());
        assertEquals(PoemEngine.State.CLOCK, e.state());
    }

    @Test
    public void crawlTextIsJustThePoemText() {
        // 作者/出处字段与「正文＋作者＋出处」拼接展示已删除，爬行文本必须原样等于正文。
        // 保留断言：一旦有人再往正文里拼装饰（"——"/"《"），这里会立刻失败。
        FakeHost host = new FakeHost();
        PoemEngine e = newEngine(host, enabledConfig(5), PoemLibrary.enabledOnly(PoemLibrary.defaults()));
        e.tick(false, "");
        assertEquals(e.currentPoem().text, host.lastText);
        assertFalse(host.lastText.contains("——"));
        assertFalse(host.lastText.contains("《"));
    }

    @Test
    public void stopClearsPlayback() {
        FakeHost host = new FakeHost();
        PoemEngine e = newEngine(host, enabledConfig(5), PoemLibrary.enabledOnly(PoemLibrary.defaults()));
        e.tick(false, "");
        e.stop("view-unavailable");
        assertEquals(PoemEngine.State.IDLE, e.state());
        assertFalse(e.frameCallbackActive());
    }
    @Test
    public void repeatedLockAndViewChangesResumeSamePoemWithoutAdvancing() {
        FakeHost host = new FakeHost();
        List<PoemItem> poems = PoemLibrary.defaults();
        PoemEngine e = newEngine(host, enabledConfig(0), poems);
        e.tick(false, "");
        for (String reason : List.of("screen-off", "lockscreen", "view-replaced", "view-detached")) {
            e.tick(true, reason);
            assertFalse(e.frameCallbackActive());
            host.available = false;
            e.tick(false, "");
            assertFalse(e.frameCallbackActive());
            assertEquals(poems.get(0).id, e.currentPoem().id);
            host.available = true;
            e.tick(false, "");
            assertEquals(poems.get(0).id, host.lastPoem.id);
        }
        e.onCrawlFinished();
        e.tick(false, "");
        assertEquals(poems.get(1).id, host.lastPoem.id);
    }

    @Test
    public void clockFreezesWhileHiddenAndRecalculatesWhileVisibleOrPaused() {
        FakeHost host = new FakeHost();
        PoemConfig cfg = enabledConfig(20);
        List<PoemItem> poems = PoemLibrary.defaults();
        PoemEngine e = newEngine(host, cfg, poems);
        e.tick(false, "");
        e.onCrawlFinished();
        host.now = 3_000L;
        cfg.clockSeconds = 10;
        e.configure(cfg, poems);
        assertEquals(7_000L, host.lastClockMs);
        e.tick(true, "screen-off");
        host.now = 60_000L;
        e.onClockElapsed();
        assertEquals(1, host.startCount);
        cfg.clockSeconds = 5;
        e.configure(cfg, poems);
        e.tick(false, "");
        assertEquals(2_000L, host.lastClockMs);
        host.now = 61_999L;
        e.onClockElapsed();
        assertEquals(1, host.startCount);
        host.now++;
        e.onClockElapsed();
        assertEquals(poems.get(1).id, host.lastPoem.id);
    }

    @Test
    public void editingOrDisablingSuspendedPoemClearsOldProgress() {
        FakeHost host = new FakeHost();
        PoemConfig cfg = enabledConfig(0);
        List<PoemItem> poems = PoemLibrary.defaults();
        PoemEngine e = newEngine(host, cfg, poems);
        e.tick(false, "");
        e.tick(true, "lockscreen");
        List<PoemItem> edited = new ArrayList<>(poems);
        PoemLibrary.edit(edited, poems.get(0).id, "new body");
        e.configure(cfg, edited);
        assertEquals(1, host.stopCount);
        e.tick(false, "");
        assertEquals("new body", host.lastText);
        e.tick(true, "screen-off");
        cfg.enabled = false;
        e.configure(cfg, edited);
        assertEquals(2, host.stopCount);
        assertEquals(PoemEngine.State.PAUSED, e.state());
    }

    @Test
    public void scrollPositionKeepsScreenCoordinateOrMapsToNewTravelWidth() {
        ScrollPosition p = new ScrollPosition(100, -20f, 12, 40f, 2f);
        assertEquals(47f, p.leftIn(100, -20f, 5), 0.001f);
        assertEquals(80f, p.leftIn(200, -40f, 5), 0.001f);
        assertEquals(2f, p.bobOffsetPx(), 0f);
    }
}
