package io.github.rude56.poemstatus;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** 锁屏时缓存的桌面 tint/appearance 不可信；锁屏颜色由采样 fallback 提供。 */
public class TintStateLockTest {
    @Test
    public void fallbackSamplingFollowsLockAndSignalTransitions() {
        TintState tint = new TintState();
        org.junit.Assert.assertTrue(tint.needsFallback());
        tint.set(0xFF000000);
        org.junit.Assert.assertFalse(tint.needsFallback());
        tint.setAppearance(TintState.APPEARANCE_LIGHT_STATUS_BARS);
        tint.setLockedMode(true);
        org.junit.Assert.assertTrue(tint.hasSignal());
        org.junit.Assert.assertTrue(tint.needsFallback());
        tint.set(0xFFFFFFFF);
        org.junit.Assert.assertTrue(tint.needsFallback());
        assertEquals(0xFF123456, tint.colorForDraw(0xFF123456));
        tint.setLockedMode(false);
        org.junit.Assert.assertFalse(tint.needsFallback());
        tint.setAppearance(0);
        assertEquals(0xFFFFFFFF, tint.colorForDraw(0xFF123456));
    }

    @Test
    public void lockedModeIgnoresCachedTint() {
        TintState tint = new TintState();
        tint.set(0xFF000000);                       // 桌面黑字
        tint.setAppearance(TintState.APPEARANCE_LIGHT_STATUS_BARS);
        tint.beginDrawing();
        assertEquals(0xFF000000, tint.colorForDraw(0xFFFFFFFF));
        assertEquals(ColorResolver.Source.TINT, tint.drawnSource());

        // 进入锁屏：锁屏上原生时钟的颜色才是真实信号。
        tint.setLockedMode(true);
        // 即使系统在此期间推送了桌面色（我们已在钩子里丢弃，但这里再验证一次兜底优先）。
        tint.set(0xFF000000);
        assertEquals(0xFFFFFFFF, tint.colorForDraw(0xFFFFFFFF));
        // 退出锁屏：恢复缓存的 tint 逻辑。
        tint.setLockedMode(false);
        assertEquals(0xFF000000, tint.colorForDraw(0xFFFFFFFF));
    }

    @Test
    public void lockedModeUsesSampledColorAndFreshUnlockSignals() {
        TintState tint = new TintState();
        tint.setLockedMode(true);
        // fallback 来自当前锁屏画面，浅色和深色壁纸都可能出现。
        assertEquals(0xFFFFFFFF, tint.colorForDraw(0xFFFFFFFF));
        assertEquals(0xFF000000, tint.colorForDraw(0xFF000000));

        tint.setLockedMode(false);
        // 解锁后的新 tint/appearance 才是桌面状态。
        tint.set(0xFF336699);
        tint.setAppearance(TintState.APPEARANCE_LIGHT_STATUS_BARS);
        tint.beginDrawing();
        assertEquals(0xFF336699, tint.colorForDraw(0xFFFFFFFF));
        assertEquals(ColorResolver.Source.TINT, tint.drawnSource());
    }
}
