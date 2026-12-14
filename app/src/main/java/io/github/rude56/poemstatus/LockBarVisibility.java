package io.github.rude56.poemstatus;

/**
 * 跟随原生锁屏顶栏显隐：锁屏下拉通知中心时系统把 KeyguardStatusBarView 设为 INVISIBLE，
 * 收起时恢复；这里只保存边沿，避免动画期间重复触发。
 */
final class LockBarVisibility {
    /** 低于这个 alpha 时视为已经看不见；INVISIBLE/GONE 直接算隐藏。 */
    static final float HIDDEN_ALPHA = 0.01f;

    private boolean hidden;

    /** @return true 表示本次状态翻转（隐藏↔显示）。 */
    boolean update(boolean shown, boolean attached, float alpha) {
        boolean next = attached && (!shown || alpha <= HIDDEN_ALPHA);
        if (next == hidden) {
            return false;
        }
        hidden = next;
        return true;
    }

    boolean hidden() {
        return hidden;
    }
}
