package io.github.rude56.poemstatus;

import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Probes class signatures to report candidate capsule/island families.
 *
 * Class presence is not proof that a chip is active, so the result is diagnostic evidence only.
 */
final class PillProbe {
    /** Flyme capsule: standalone window plus charging-ripple controller. */
    private static final String[] FLYME = {
            "com.android.systemui.statusbar.policy.WiredChargingRippleController",
            "com.android.systemui.axdynamicbar.DynamicIslandStartable",
    };
    /** HyperOS super island: compose classes under miui.systemui.dynamicisland. */
    private static final String[] HYPEROS = {
            "miui.systemui.dynamicisland.event.DynamicIslandEventCoordinator",
            "miui.systemui.dynamicisland.window.content.DynamicIslandContentView",
    };
    /** One UI charging chip: Samsung's own home status-bar interactor. */
    private static final String[] ONEUI = {
            "com.android.systemui.statusbar.pipeline.shared.domain.interactor."
                    + "SamsungHomeStatusBarInteractor$shouldHideStatusBarForChargingVI$2",
            "com.android.systemui.statusbar.events.SystemStatusAnimationSchedulerImpl",
    };

    private final ClassLoader loader;

    PillProbe(ClassLoader loader) {
        this.loader = loader;
    }

    /** Probes once and logs the single diagnostic line. Returns the result for tests. */
    Result run() {
        Map<String, Boolean> present = new LinkedHashMap<>();
        List<String[]> families = List.of(
                new String[]{"flyme", FLYME[0], FLYME[1]},
                new String[]{"hyperos", HYPEROS[0], HYPEROS[1]},
                new String[]{"oneui", ONEUI[0], ONEUI[1]});
        for (String[] family : families) {
            for (String name : new String[]{family[1], family[2]}) {
                boolean found = Reflect.findClass(name, loader) != null;
                present.put(name, found);
            }
        }
        for (String[] family : families) {
            for (String name : new String[]{family[1], family[2]}) {
                if (present.getOrDefault(name, false)) {
                    return new Result(family[0], name, windowTypeFor(family[0]), regionAvailable(family[0]));
                }
            }
        }
        return new Result("unknown", null, 0, false);
    }

    /** Hidden framework type used only inside SystemUI; must not be validated against public constants. */
    private static int windowTypeFor(String family) {
        if ("flyme".equals(family)) return 2009; // TYPE_VOLUME_OVERLAY, observed on Flyme 17
        if ("hyperos".equals(family)) return 2014; // TYPE_STATUS_BAR_PANEL, observed on HyperOS
        if ("oneui".equals(family)) return 2017; // TYPE_STATUS_BAR_SUB_PANEL, observed on One UI
        return 0;
    }

    /** True only when the ROM exposes a region event that pins the capsule's bounds. */
    private static boolean regionAvailable(String family) {
        return "hyperos".equals(family);
    }

    record Result(String family, String pillClass, int windowType, boolean regionAvailable) {
        String describe() {
            return "PILL-PROBE known=" + family
                    + " pillClass=" + (pillClass == null ? "none" : pillClass)
                    + " windowType=" + (windowType == 0 ? "statusbar" : windowType)
                    + " region=" + (regionAvailable ? "yes" : "no");
        }
    }

    /** Scans visible status-bar descendants for class-name candidates; diagnostic only. */
    static String sampleChipBounds(View statusBar) {
        try {
            Rect rect = new Rect();
            String bestClass = null;
            int bestWidth = -1;
            ViewGroup root = statusBar instanceof ViewGroup ? (ViewGroup) statusBar : null;
            if (root == null) return "PILL-SAMPLE none";
            java.util.Deque<View> queue = new java.util.ArrayDeque<>();
            queue.add(root);
            int scanned = 0;
            while (!queue.isEmpty() && scanned < 200) {
                View v = queue.poll();
                scanned++;
                if (v.getVisibility() != View.VISIBLE || v.getWidth() <= 0 || v.getHeight() <= 0) continue;
                String cls = v.getClass().getName();
                if (cls.contains("ChipBackgroundContainer")
                        || cls.contains("OngoingActivityChip")
                        || cls.contains("BatteryStatusChip")
                        || cls.contains("AxDynamicBar")
                        || cls.contains("DynamicIsland")) {
                    int[] loc = new int[2];
                    v.getLocationOnScreen(loc);
                    rect.set(loc[0], loc[1], loc[0] + v.getWidth(), loc[1] + v.getHeight());
                    int w = v.getWidth();
                    if (w > bestWidth) { bestWidth = w; bestClass = cls; }
                }
                if (v instanceof ViewGroup) {
                    ViewGroup g = (ViewGroup) v;
                    for (int i = 0; i < g.getChildCount(); i++) queue.add(g.getChildAt(i));
                }
            }
            if (bestClass == null) return "PILL-SAMPLE none scanned=" + scanned;
            return "PILL-SAMPLE class=" + bestClass + " bounds=" + rect.toShortString();
        } catch (Throwable t) {
            return "PILL-SAMPLE error=" + t.getClass().getSimpleName();
        }
    }

    /**
     * Lists every window root in this process whose title or view class looks like a dynamic-bar /
     * island window. Uses WindowManagerGlobal reflection, so it also sees windows that are not
     * children of the status bar. Diagnostic only.
     */
    static String sampleWindowRoots() {
        try {
            Class<?> global = Class.forName("android.view.WindowManagerGlobal");
            java.lang.reflect.Method get = global.getDeclaredMethod("getInstance");
            get.setAccessible(true);
            Object instance = get.invoke(null);
            if (instance == null) return "PILL-WIN none";
            java.lang.reflect.Field fViews = global.getDeclaredField("mViews");
            java.lang.reflect.Field fParams = global.getDeclaredField("mParams");
            fViews.setAccessible(true);
            fParams.setAccessible(true);
            Object viewsObj = fViews.get(instance);
            Object paramsObj = fParams.get(instance);
            if (!(viewsObj instanceof java.util.List) || !(paramsObj instanceof java.util.List)) {
                return "PILL-WIN no-list";
            }
            java.util.List<?> views = (java.util.List<?>) viewsObj;
            java.util.List<?> params = (java.util.List<?>) paramsObj;
            StringBuilder hit = new StringBuilder();
            int scanned = Math.min(views.size(), params.size());
            for (int i = 0; i < scanned; i++) {
                Object vObj = views.get(i);
                if (!(vObj instanceof View)) continue;
                View v = (View) vObj;
                String title = "";
                Object pObj = params.get(i);
                if (pObj instanceof android.view.WindowManager.LayoutParams) {
                    CharSequence t = ((android.view.WindowManager.LayoutParams) pObj).getTitle();
                    title = t == null ? "" : t.toString();
                }
                String cls = v.getClass().getName();
                String probe = (title + "|" + cls).toLowerCase();
                if (!probe.contains("dynamicbar") && !probe.contains("dynamicisland")
                        && !probe.contains("island") && !probe.contains("axdynamic")) {
                    continue;
                }
                int[] loc = new int[2];
                v.getLocationOnScreen(loc);
                if (hit.length() > 0) hit.append("; ");
                hit.append("title=").append(title.isEmpty() ? "?" : title)
                        .append(" class=").append(v.getClass().getSimpleName())
                        .append(" vis=").append(v.getVisibility())
                        .append(" shown=").append(v.isShown())
                        .append(" bounds=[")
                        .append(loc[0]).append(',').append(loc[1]).append("][")
                        .append(loc[0] + v.getWidth()).append(',').append(loc[1] + v.getHeight())
                        .append(']').append(" nodes=").append(nodesOfView(v));
            }
            if (hit.length() == 0) return "PILL-WIN none roots=" + scanned;
            return "PILL-WIN " + hit;
        } catch (Throwable t) {
            return "PILL-WIN error=" + t.getClass().getSimpleName();
        }
    }

    /** Lists candidate AxDynamicBar fields and methods; diagnostic inventory only. */
    static java.util.List<String> inventoryAxDynamicBar(ClassLoader cl) {
        java.util.List<String> out = new java.util.ArrayList<>();
        String[] names = {
                "com.android.systemui.axdynamicbar.domain.AxDynamicBarInteractor",
                "com.android.systemui.axdynamicbar.ui.AxDynamicBarManager",
                "com.android.systemui.axdynamicbar.DynamicIslandStartable"};
        for (String name : names) {
            Class<?> c = Reflect.findClass(name, cl);
            if (c == null) { out.add("PILL-CLASS " + name + " missing"); continue; }
            StringBuilder fields = new StringBuilder();
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (fields.length() > 0) fields.append(',');
                fields.append(f.getName()).append(':').append(f.getType().getSimpleName());
            }
            StringBuilder methods = new StringBuilder();
            for (java.lang.reflect.Method m : c.getDeclaredMethods()) {
                if (methods.length() > 0) methods.append(',');
                methods.append(m.getName()).append('/').append(m.getParameterCount());
            }
            out.add("PILL-CLASS " + c.getSimpleName() + " fields=[" + fields + "] methods=[" + methods + "]");
        }
        return out;
    }

    /** Reads Compose semantic nodes in the status bar top strip (text/clickable nodes with bounds). */
    static String sampleComposeNodes(View bar) {
        try {
            java.util.Deque<View> queue = new java.util.ArrayDeque<>();
            queue.add(bar);
            int scanned = 0;
            while (!queue.isEmpty() && scanned < 300) {
                View v = queue.poll();
                scanned++;
                if (v instanceof ViewGroup) {
                    ViewGroup g = (ViewGroup) v;
                    for (int i = 0; i < g.getChildCount(); i++) queue.add(g.getChildAt(i));
                }
                String cn = v.getClass().getName();
                if (!cn.contains("ComposeView") && !cn.contains("AndroidComposeView")) continue;
                android.view.accessibility.AccessibilityNodeProvider p = v.getAccessibilityNodeProvider();
                if (p == null) continue;
                android.view.accessibility.AccessibilityNodeInfo root =
                        p.createAccessibilityNodeInfo(android.view.View.NO_ID);
                if (root == null) continue;
                StringBuilder hits = new StringBuilder();
                java.util.Deque<android.view.accessibility.AccessibilityNodeInfo> nodes = new java.util.ArrayDeque<>();
                nodes.add(root);
                int count = 0;
                android.graphics.Rect r = new android.graphics.Rect();
                while (!nodes.isEmpty() && count < 400) {
                    android.view.accessibility.AccessibilityNodeInfo n = nodes.poll();
                    count++;
                    n.getBoundsInScreen(r);
                    CharSequence text = n.getText();
                    CharSequence desc = n.getContentDescription();
                    boolean top = r.top < 140 && r.bottom > 0 && r.bottom > r.top;
                    if (top && (text != null || desc != null || n.isClickable())) {
                        if (hits.length() < 300) {
                            if (hits.length() > 0) hits.append("; ");
                            hits.append(text != null ? text : (desc != null ? desc : "clickable"))
                                    .append("=[").append(r.left).append(',').append(r.top).append("][")
                                    .append(r.right).append(',').append(r.bottom).append(']');
                        }
                    }
                    for (int i = 0; i < n.getChildCount(); i++) {
                        android.view.accessibility.AccessibilityNodeInfo ch = n.getChild(i);
                        if (ch != null) nodes.add(ch);
                    }
                }
                if (hits.length() > 0) return "PILL-NODE " + hits;
            }
            return "PILL-NODE none";
        } catch (Throwable t) {
            return "PILL-NODE error=" + t.getClass().getSimpleName() + " " + t.getMessage();
        }
    }
    /** Walks Compose accessibility nodes of one view and returns text+bounds pairs. */
    private static String nodesOfView(View v) {
        try {
            android.view.accessibility.AccessibilityNodeProvider p = v.getAccessibilityNodeProvider();
            if (p == null) return "no-provider";
            android.view.accessibility.AccessibilityNodeInfo root =
                    p.createAccessibilityNodeInfo(View.NO_ID);
            if (root == null) return "no-root";
            java.util.Deque<android.view.accessibility.AccessibilityNodeInfo> q = new java.util.ArrayDeque<>();
            q.add(root);
            StringBuilder sb = new StringBuilder();
            android.graphics.Rect r = new android.graphics.Rect();
            int count = 0;
            while (!q.isEmpty() && count < 300) {
                android.view.accessibility.AccessibilityNodeInfo n = q.poll();
                count++;
                n.getBoundsInScreen(r);
                CharSequence t = n.getText();
                CharSequence d = n.getContentDescription();
                if ((t != null || d != null) && r.width() > 0) {
                    if (sb.length() > 200) break;
                    if (sb.length() > 0) sb.append(';');
                    sb.append(t != null ? t : d).append("=[")
                            .append(r.left).append(',').append(r.top).append("][")
                            .append(r.right).append(',').append(r.bottom).append(']');
                }
                for (int i = 0; i < n.getChildCount(); i++) {
                    android.view.accessibility.AccessibilityNodeInfo ch = n.getChild(i);
                    if (ch != null) q.add(ch);
                }
            }
            return sb.length() == 0 ? "none" : sb.toString();
        } catch (Throwable t) {
            String msg = t.getMessage();
            if (msg != null && msg.length() > 80) msg = msg.substring(0, 80);
            return "err:" + t.getClass().getSimpleName() + ":" + msg;
        }
    }
    /**
     * Heuristically scans a status-bar snapshot for long horizontal non-background runs.
     * The result is a candidate, not a verified chip outline; diagnostic only.
     */
    static String samplePixels(View bar) {
        try {
            int w = bar.getWidth();
            int h = bar.getHeight();
            if (w <= 0 || h <= 0) return "PILL-PIX no-size";
            android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(
                    w, h, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(bmp);
            bar.draw(canvas);
            int bg = bmp.getPixel(2, 2);
            int bgR = (bg >> 16) & 0xFF, bgG = (bg >> 8) & 0xFF, bgB = bg & 0xFF;
            int minX = Integer.MAX_VALUE, maxX = -1, minY = Integer.MAX_VALUE, maxY = -1;
            int[] row = new int[w];
            for (int y = 0; y < h; y++) {
                bmp.getPixels(row, 0, w, 0, y, w, 1);
                int runStart = -1;
                for (int x = 0; x < w; x++) {
                    int p = row[x];
                    int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                    boolean differs = Math.abs(r - bgR) + Math.abs(g - bgG) + Math.abs(b - bgB) > 36;
                    if (differs) {
                        if (runStart < 0) runStart = x;
                    } else {
                        if (runStart >= 0 && x - runStart >= 150) {
                            if (runStart < minX) minX = runStart;
                            if (x - 1 > maxX) maxX = x - 1;
                            if (y < minY) minY = y;
                            if (y > maxY) maxY = y;
                        }
                        runStart = -1;
                    }
                }
                if (runStart >= 0 && w - runStart >= 150) {
                    if (runStart < minX) minX = runStart;
                    if (w - 1 > maxX) maxX = w - 1;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
            bmp.recycle();
            if (maxX < 0) return "PILL-PIX none";
            return "PILL-PIX chip=[" + minX + "," + minY + "][" + maxX + "," + maxY + "]";
        } catch (Throwable t) {
            String msg = t.getMessage();
            if (msg != null && msg.length() > 60) msg = msg.substring(0, 60);
            return "PILL-PIX error=" + t.getClass().getSimpleName() + ":" + msg;
        }
    }

    /** Dumps visible descendants of the status bar window: class, id, bounds, elevation, z. */
    static java.util.List<String> treeOf(View bar) {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            if (!(bar instanceof ViewGroup)) return out;
            java.util.Deque<Object[]> q = new java.util.ArrayDeque<>();
            q.add(new Object[]{bar, 0});
            int count = 0;
            int barH = bar.getHeight() > 0 ? bar.getHeight() : 112;
            int[] loc = new int[2];
            android.graphics.Rect r = new android.graphics.Rect();
            while (!q.isEmpty() && count < 400 && out.size() < 48) {
                Object[] item = q.poll();
                View v = (View) item[0];
                int depth = (Integer) item[1];
                count++;
                v.getLocationOnScreen(loc);
                r.set(loc[0], loc[1], loc[0] + v.getWidth(), loc[1] + v.getHeight());
                boolean topBand = r.bottom > 0 && r.top < barH && v.getWidth() > 0;
                if (topBand) {
                    String id = "";
                    try {
                        if (v.getId() != View.NO_ID) {
                            id = v.getResources().getResourceEntryName(v.getId());
                        }
                    } catch (Throwable ignored) {
                    }
                    out.add("PILL-TREE d" + depth + " " + v.getClass().getSimpleName()
                            + (id.isEmpty() ? "" : "#" + id)
                            + " [" + r.left + "," + r.top + "][" + r.right + "," + r.bottom + "]"
                            + " vis=" + v.getVisibility()
                            + " elev=" + (int) v.getElevation()
                            + " z=" + (int) v.getTranslationZ());
                }
                if (v instanceof ViewGroup) {
                    ViewGroup g = (ViewGroup) v;
                    for (int i = 0; i < g.getChildCount(); i++) {
                        q.add(new Object[]{g.getChildAt(i), depth + 1});
                    }
                }
            }
        } catch (Throwable t) {
            out.add("PILL-TREE error=" + t.getClass().getSimpleName());
        }
        return out;
    }

    /** Reads AxDynamicBarChipViewModel state: active event, count, center fraction, expanded flag. */
    static String stateOf(Object manager) {
        try {
            if (manager == null) return "PILL-STATE no-manager";
            java.lang.reflect.Field vmField = manager.getClass().getDeclaredField("viewModel");
            vmField.setAccessible(true);
            Object vm = vmField.get(manager);
            if (vm == null) return "PILL-STATE no-view-model";
            Object chipState = readFlow(vm, "chipState");
            Object event = chipState == null ? null : readField(chipState, "event");
            Object count = chipState == null ? null : readField(chipState, "eventCount");
            Object centerX = readFlow(vm, "_chipCenterXFraction");
            Object expanded = readFlow(vm, "isExpanded");
            return "PILL-STATE event=" + (event == null ? "none" : event.getClass().getSimpleName())
                    + " count=" + (count == null ? "?" : count)
                    + " centerX=" + (centerX == null ? "?" : centerX)
                    + " expanded=" + (expanded == null ? "?" : expanded);
        } catch (Throwable t) {
            String msg = t.getMessage();
            if (msg != null && msg.length() > 60) msg = msg.substring(0, 60);
            return "PILL-STATE error=" + t.getClass().getSimpleName() + ":" + msg;
        }
    }

    private static Object readField(Object target, String name) throws Exception {
        java.lang.reflect.Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    private static Object readFlow(Object target, String name) throws Exception {
        Object flow = readField(target, name);
        if (flow == null) return null;
        Class<?> iface = Class.forName("kotlinx.coroutines.flow.StateFlow", false, flow.getClass().getClassLoader());
        java.lang.reflect.Method getValue = iface.getMethod("getValue");
        getValue.setAccessible(true);
        return getValue.invoke(flow);
    }
}
