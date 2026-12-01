package io.github.rude56.poemstatus;

import android.content.res.Configuration;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ScreenStateTest {

    /** 探针注入假值：false/false。 */
    private static ScreenState asleepState() {
        return new ScreenState(new ScreenState.Probes() {
            @Override
            public boolean interactive() {
                return false;
            }

            @Override
            public boolean locked() {
                return false;
            }
        });
    }

    @Test
    public void interactiveFlipsOnlyOnProbeChange() {
        ScreenState on = new ScreenState(new ScreenState.Probes() {
            @Override
            public boolean interactive() {
                return true;
            }

            @Override
            public boolean locked() {
                return false;
            }
        });
        assertTrue(on.interactive());
        assertFalse("亮→亮无变化", on.refreshInteractive());
        assertTrue(on.interactive());
    }

    @Test
    public void refreshInteractiveFollowsProbeNotHistory() {
        ScreenState s = asleepState();
        // 初始值是「亮屏」，但探针报熄屏：第一次 refresh 必须跟探针走。
        assertTrue("初值与探针不符时必须报变化", s.refreshInteractive());
        assertFalse("探针熄屏时不得报告亮屏", s.interactive());
        assertFalse("探针不变则无变化", s.refreshInteractive());
        assertFalse(s.interactive());
    }

    @Test
    public void lockedFlipsOnlyOnProbeChange() {
        ScreenState s = asleepState();
        assertFalse(s.locked());
        assertFalse("熄屏→熄屏无变化", s.refreshLocked());
    }

    @Test
    public void lockscreenPreferenceIsHonoredButNeverOverridesScreenOff() {
        final class Display implements ScreenState.Probes {
            boolean on = true;
            boolean locked;
            public boolean interactive() { return on; }
            public boolean locked() { return locked; }
        }
        Display display = new Display();
        ScreenState screen = new ScreenState(display);
        assertNull(screen.primaryPauseReason(true, true));
        display.locked = true;
        screen.refreshLocked();
        assertEquals("lockscreen", screen.primaryPauseReason(true, true));
        assertNull(screen.primaryPauseReason(true, false));
        display.on = false;
        screen.refreshInteractive();
        assertEquals("screen-off", screen.primaryPauseReason(true, false));
        assertEquals("screen-off", screen.primaryPauseReason(true, true));
        assertEquals("disabled", screen.primaryPauseReason(false, false));
        display.on = true;
        display.locked = false;
        screen.refreshInteractive();
        screen.refreshLocked();
        assertNull(screen.primaryPauseReason(true, true));
    }

    @Test
    public void orientationFollowsConfigurationOnly() {
        ScreenState s = asleepState();
        Configuration portrait = new Configuration();
        portrait.orientation = Configuration.ORIENTATION_PORTRAIT;
        Configuration landscape = new Configuration();
        landscape.orientation = Configuration.ORIENTATION_LANDSCAPE;

        assertFalse(s.landscape());
        assertTrue("竖→横必须报变化", s.refreshOrientation(landscape));
        assertTrue(s.landscape());
        assertFalse("横→横无变化", s.refreshOrientation(landscape));
        assertTrue("横→竖必须报变化", s.refreshOrientation(portrait));
        assertFalse(s.landscape());
        assertFalse("null 配置视为竖屏且无变化", s.refreshOrientation(null));
        assertFalse(s.landscape());
    }
}
