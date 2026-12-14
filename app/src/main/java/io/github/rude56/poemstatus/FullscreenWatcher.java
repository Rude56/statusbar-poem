package io.github.rude56.poemstatus;

import android.content.Context;
import android.view.WindowInsets;
import android.view.WindowManager;

final class FullscreenWatcher {
    private FullscreenWatcher() {}

    /** No bound window yet: use the SystemUI application only to report that fact. */
    static Context context() {
        try {
            Object app = Class.forName("android.app.ActivityThread").getDeclaredMethod("currentApplication").invoke(null);
            return app instanceof Context ctx ? ctx : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    /** The status-bar view provides insets; visibility must be read from the window context's metrics. */
    static Boolean statusBarHidden(Context window) {
        if (window == null) return null;
        try {
            WindowManager wm = window.getSystemService(WindowManager.class);
            if (wm == null) return null;
            WindowInsets insets = wm.getCurrentWindowMetrics().getWindowInsets();
            return !insets.isVisible(WindowInsets.Type.statusBars());
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        }
    }
}
