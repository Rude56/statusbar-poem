package io.github.rude56.poemstatus;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.res.Configuration;

import java.util.function.Supplier;

/**
 * 亮屏 / 锁屏 / 横屏三态的唯一持有者。
 *
 * <p>每份状态只有一个写入方法（refresh*），写入源是系统提供方：
 * 亮屏只信 {@code PowerManager.isInteractive()}（AOD/DOZE 时状态栏窗口照样可见，
 * 用窗口可见性翻回 true 会让熄屏期间继续跑动画）；锁屏只信 KeyguardManager；
 * 横屏只信 {@link android.content.res.Configuration#orientation}。
 *
 * <p>广播、配置回调、keyguard 监听都只负责触发重算，不直接写状态。
 */
final class ScreenState {
    private final Probes probes;
    private boolean interactive = true;
    private boolean locked;
    private boolean landscape;

    /** 「读系统」的集合：生产环境读真服务，测试环境读假值。 */
    interface Probes {
        boolean interactive();

        boolean locked();
    }

    ScreenState(Probes probes) {
        this.probes = probes;
    }

    boolean interactive() {
        return interactive;
    }

    boolean locked() {
        return locked;
    }

    String primaryPauseReason(boolean enabled, boolean pauseOnLockscreen) {
        if (!enabled) return "disabled";
        if (!interactive) return "screen-off";
        if (locked && pauseOnLockscreen) return "lockscreen";
        return null;
    }

    boolean landscape() {
        return landscape;
    }

    /** 从系统提供方重算亮屏态。返回是否发生变化。 */
    boolean refreshInteractive() {
        boolean next = probes.interactive();
        if (next == interactive) {
            return false;
        }
        interactive = next;
        return true;
    }

    /** 从系统提供方重算锁屏态。返回是否发生变化。 */
    boolean refreshLocked() {
        boolean next = probes.locked();
        if (next == locked) {
            return false;
        }
        locked = next;
        return true;
    }

    /** 从 {@link android.content.res.Configuration} 重算横屏态。返回是否发生变化。 */
    boolean refreshOrientation(Configuration config) {
        boolean next = config != null
                && config.orientation == Configuration.ORIENTATION_LANDSCAPE;
        if (next == landscape) {
            return false;
        }
        landscape = next;
        return true;
    }

    /** 生产环境的 {@link Probes}：直接读系统服务。 */
    static final class SystemProbes implements Probes {
        private final Supplier<Context> context;

        SystemProbes(Supplier<Context> context) {
            this.context = context;
        }

        @Override
        public boolean interactive() {
            Context ctx = context.get();
            android.os.PowerManager pm = ctx == null
                    ? null : (android.os.PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isInteractive();
        }

        @Override
        public boolean locked() {
            Context ctx = context.get();
            KeyguardManager km = ctx == null
                    ? null : (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
            return km != null && (km.isKeyguardLocked() || km.isDeviceLocked());
        }
    }
}
