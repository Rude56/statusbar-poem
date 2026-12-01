package io.github.rude56.poemstatus;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class FramePacerTest {
    @Test
    public void fpsFollowsSpeedDividedByEight() {
        assertEquals(30, FramePacer.fpsForSpeed(240));
        assertEquals(35, FramePacer.fpsForSpeed(280));
        assertEquals(60, FramePacer.fpsForSpeed(480));
    }

    @Test
    public void fpsIsClampedBetweenThirtyAndSixty() {
        assertEquals(FramePacer.MIN_FPS, FramePacer.fpsForSpeed(40));
        assertEquals(FramePacer.MIN_FPS, FramePacer.fpsForSpeed(0));
        assertEquals(FramePacer.MIN_FPS, FramePacer.fpsForSpeed(-5));
        assertEquals(FramePacer.MAX_FPS, FramePacer.fpsForSpeed(480));
        assertEquals(FramePacer.MAX_FPS, FramePacer.fpsForSpeed(6000));
    }

    @Test
    public void intervalMatchesFps() {
        assertEquals(1_000_000_000L / 30, FramePacer.intervalNsForSpeed(40));
        assertEquals(1_000_000_000L / 60, FramePacer.intervalNsForSpeed(480));
        assertEquals(1_000_000_000L / 35, FramePacer.intervalNsForSpeed(280));
    }

    @Test
    public void fasterSpeedNeverWakesLessOften() {
        long prev = FramePacer.intervalNsForSpeed(FramePacer.MIN_FPS);
        for (int speed = PoemConfig.SPEED_MIN; speed <= PoemConfig.SPEED_MAX; speed++) {
            long cur = FramePacer.intervalNsForSpeed(speed);
            assertTrue("speed=" + speed + " 的间隔不应大于更慢速度的间隔", cur <= prev);
            prev = cur;
        }
    }

    @Test
    public void speedRangeCoversWholeClampBand() {
        assertEquals(40, PoemConfig.SPEED_MIN);
        assertEquals(480, PoemConfig.SPEED_MAX);
        assertTrue("默认速度必须落在范围内",
                PoemConfig.SPEED_DEFAULT >= PoemConfig.SPEED_MIN
                        && PoemConfig.SPEED_DEFAULT <= PoemConfig.SPEED_MAX);
    }

    @Test
    public void submissionTimeDoesNotPushAnOnTimeFramePastItsVsync() {
        for (int displayHz : new int[]{60, 120}) {
            long vsync = 1_000_000_000L / displayHz;
            for (int speed : new int[]{120, 480}) {
                long interval = FramePacer.intervalNsForSpeed(speed);
                long frame = 0, target = 0;
                for (int i = 0; i < 120; i++) {
                    target += interval;
                    long posted = frame + 1_800_000; // 1.8 ms already spent handling this frame.
                    long due = posted + FramePacer.callbackDelayMs(target, posted) * 1_000_000;
                    frame = (due / vsync + 1) * vsync;
                    assertEquals((i + 1L) * (displayHz / FramePacer.fpsForSpeed(speed)) * vsync, frame);
                }
            }
        }
    }

    @Test
    public void slowerFramesUseRemainingBudgetAndOverdueFramesDoNotWaitAgain() {
        long deadline = 33_333_333L;
        assertEquals(30, FramePacer.callbackDelayMs(deadline, 1_800_000));
        assertEquals(20, FramePacer.callbackDelayMs(deadline, 11_800_000));
        assertEquals(0, FramePacer.callbackDelayMs(deadline, deadline + 40_000_000));
    }
}
