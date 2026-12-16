package io.github.rude56.poemstatus;

import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Predicate;

/** Scans the currently bound status-bar window: the unlocked status bar, or the keyguard status bar while locked. */
final class StatusIconScanner {
    static final int MAX_VIEWS = 384;
    static final int MAX_DEPTH = 24;
    /** Upper bound the settings process clamps a reported visitedViews to. */
    static final int MAX_REPORTED_VISITED = 10_000;
    // 扫描只在主线程跑（tickInner → IconInventoryTracker.refresh）；这两个缓存若将来移到后台线程需换并发容器。
    private final Map<Class<?>, Method> slotMethods = new HashMap<>();
    private final WeakHashMap<View, Boolean> boundBatteries = new WeakHashMap<>();
    private ComposeBatteryClip composeBattery;

    record Target(String key, View view) {}
    record Scan(List<String> inventory, List<Target> targets, Object composeBattery,
                boolean truncated, int visitedViews, String truncationReason) {}

    static final class ScanBudget {
        int remaining = MAX_VIEWS;
        int visited;
        boolean truncated;
        String truncationReason = "";

        boolean enter(int depth, int targetCount) {
            if (depth > MAX_DEPTH) { truncate("depth-limit"); return false; }
            if (remaining <= 0) { truncate("view-limit"); return false; }
            if (targetCount >= IconOcclusion.MAX_ICONS) { truncate("target-limit"); return false; }
            remaining--;
            visited++;
            return true;
        }

        /**
         * Records a budget failure. The reasons come from here, plus "inventory-limit"
         * which scan() adds after cleanInventoryDetailed() caps the sorted key list.
         */
        void truncate(String reason) {
            truncated = true;
            if (truncationReason.isEmpty()) truncationReason = reason;
        }
    }

    void markBattery(View view) { boundBatteries.put(view, true); }
    void setComposeBattery(ComposeBatteryClip clip) { composeBattery = clip; }

    Scan scan(View root, Predicate<View> installDrawHook) {
        var keys = new ArrayList<String>();
        var targets = new ArrayList<Target>();
        var batteries = new ArrayList<Object>(1);
        var seen = new java.util.HashSet<String>();
        var budget = new ScanBudget();
        visit(root, 0, null, null, budget, installDrawHook, keys, targets, batteries, seen);
        Object battery = batteries.size() == 1 ? batteries.get(0) : null;
        if (battery != null) addKey(seen, keys, IconOcclusion.BATTERY);
        else if (!batteries.isEmpty()) addKey(seen, keys, IconOcclusion.unsupported(IconOcclusion.BATTERY));
        IconOcclusion.CleanInventory inventory = IconOcclusion.cleanInventoryDetailed(keys);
        if (inventory.truncated()) budget.truncate("inventory-limit");
        return new Scan(inventory.keys(), List.copyOf(targets), battery,
                budget.truncated, budget.visited, budget.truncationReason);
    }

    private void visit(View view, int depth, String group, String composeKey,
                       ScanBudget budget, Predicate<View> hook, List<String> keys, List<Target> targets,
                       List<Object> batteries, java.util.HashSet<String> seen) {
        if (!budget.enter(depth, targets.size())) return;
        if (!view.isAttachedToWindow() || !view.isShown() || view.getAlpha() <= 0f
                || view.getWidth() <= 0 || view.getHeight() <= 0) return;
        String id = resourceName(view);
        String type = view.getClass().getName();
        if (type.startsWith(PoemRuntime.class.getName()) || id.equals("heads_up_status_bar_view")) return;
        if (type.contains("AxDynamicBar") || type.contains("DynamicIsland")) {
            // 灵动岛/胶囊本身作为一个整体条目；不再深入它的 Compose 子树。
            if (!hasTarget(targets, IconOcclusion.ISLAND)) {
                boolean eligible = targets.size() < IconOcclusion.MAX_ICONS
                        && ownsDispatchDraw(view.getClass()) && hook.test(view);
                addKey(seen, keys, eligible ? IconOcclusion.ISLAND
                        : IconOcclusion.unsupported(IconOcclusion.ISLAND));
                if (eligible) targets.add(new Target(IconOcclusion.ISLAND, view));
            }
            return;
        }
        if (id.equals("notificationIcons") || id.equals("notification_icons")
                || type.endsWith("NotificationIconContainer")) group = "notification:";
        if (id.equals("statusIcons") || id.equals("status_icons")
                || type.endsWith("StatusIconContainer")) group = "status:";

        String key = null;
        if (view instanceof TextView && (id.equals(IconOcclusion.CLOCK) || type.endsWith(".Clock"))) {
            key = IconOcclusion.CLOCK;
        } else if (type.endsWith("BatteryMeterView")) {
            key = IconOcclusion.BATTERY;
        } else if (type.endsWith("LyricTextView") || id.equals("lyric_text")
                || id.startsWith("lyric")) {
            // 系统状态栏歌词：和灵动岛一样按整体识别，不深入子树。
            key = IconOcclusion.LYRIC;
        } else if (type.equals("androidx.compose.ui.platform.ComposeView")) {
            String host = composeHostKey(view);
            if (host == null && boundBatteries.containsKey(view)) host = IconOcclusion.BATTERY;
            if (host != null) composeKey = host;
        } else if (type.equals("androidx.compose.ui.platform.AndroidComposeView")) {
            if (composeKey != null) {
                key = composeKey;
            } else {
                Object battery = composeBattery == null ? null : composeBattery.find(view);
                if (battery != null && !batteries.contains(battery)) batteries.add(battery);
                addKey(seen, keys, IconOcclusion.unsupported("compose"));
            }
        } else if (group != null || type.startsWith("com.android.systemui.statusbar.")) {
            if ("notification:".equals(group)) {
                // 通知合并为一个分组；只裁单个图标，不给容器挂整棵子树的钩子。
                if (!(view instanceof ViewGroup)) {
                    key = IconOcclusion.NOTIFICATION;
                }
            } else {
                String slot = slot(view);
                if (slot != null) {
                    key = slot.equals(IconOcclusion.BATTERY)
                            ? IconOcclusion.BATTERY : "status:" + slot;
                } else if (group != null && view instanceof ImageView && !id.isEmpty()) {
                    key = group + id;
                } else if (group != null && view instanceof ImageView) {
                    addKey(seen, keys, IconOcclusion.unsupported(group.equals("status:") ? "status" : "notifications"));
                }
            }
        }
        if (IconOcclusion.validKey(key)) {
            boolean eligible = targets.size() < IconOcclusion.MAX_ICONS && hook.test(view);
            addKey(seen, keys, eligible ? key : IconOcclusion.unsupported(key));
            if (eligible) targets.add(new Target(key, view));
            // A recognized icon may have multiple drawing children, but is one logical entry.
            return;
        }
        if (view instanceof ViewGroup children) {
            int i = 0;
            for (; i < children.getChildCount() && budget.remaining > 0; i++) {
                visit(children.getChildAt(i), depth + 1, group, composeKey, budget, hook, keys, targets, batteries, seen);
                if (targets.size() >= IconOcclusion.MAX_ICONS && i + 1 < children.getChildCount()) {
                    budget.truncate("target-limit");
                    break;
                }
            }
            if (i < children.getChildCount() && budget.remaining == 0) budget.truncate("view-limit");
        }
    }

    /** 去重判定用 HashSet，避免列表 contains 的 O(n²) 扫描。 */
    private static void addKey(java.util.HashSet<String> seen, List<String> keys, String key) {
        if (seen.add(key)) keys.add(key);
    }

    /** 电量/灵动岛在这台 ROM 上是无 id 的 ComposeView，只能按宿主位置识别。 */
    private static String composeHostKey(View view) {
        if (!(view.getParent() instanceof ViewGroup parent)) return null;
        String parentId = resourceName(parent);
        if ("system_icons".equals(parentId) && hasStatusIconSibling(parent)) {
            return IconOcclusion.BATTERY;
        }
        if ("status_bar_start_side_except_heads_up".equals(parentId)
                || "status_bar_start_side_content".equals(parentId)) {
            return IconOcclusion.ISLAND;
        }
        return null;
    }

    private static boolean hasStatusIconSibling(ViewGroup parent) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            if (parent.getChildAt(i).getClass().getName().endsWith("StatusIconContainer")) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasTarget(List<Target> targets, String key) {
        for (Target target : targets) {
            if (target.key().equals(key)) return true;
        }
        return false;
    }

    /** 只裁自己重写了 dispatchDraw 的类，不碰 ViewGroup 等全进程基类。 */
    private static boolean ownsDispatchDraw(Class<?> type) {
        for (Class<?> c = type; c != null && c != View.class; c = c.getSuperclass()) {
            String name = c.getName();
            if ("android.view.ViewGroup".equals(name) || "android.view.View".equals(name)
                    || "android.widget.FrameLayout".equals(name)
                    || "android.widget.LinearLayout".equals(name)
                    || "android.widget.RelativeLayout".equals(name)) {
                return false;
            }
            try {
                c.getDeclaredMethod("dispatchDraw", android.graphics.Canvas.class);
                return true;
            } catch (NoSuchMethodException ignored) {
            }
        }
        return false;
    }

    private String slot(View view) {
        try {
            Class<?> type = view.getClass();
            if (!slotMethods.containsKey(type)) {
                Method getter;
                try { getter = type.getMethod("getSlot"); }
                catch (NoSuchMethodException ignored) { getter = null; }
                slotMethods.put(type, getter);
            }
            Method getter = slotMethods.get(type);
            if (getter != null && getter.invoke(view) instanceof String slot
                    && IconOcclusion.validKey(slot)) return slot;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        return null;
    }

    private static String resourceName(View view) {
        if (view.getId() != View.NO_ID) {
            try { return view.getResources().getResourceEntryName(view.getId()); }
            catch (android.content.res.Resources.NotFoundException ignored) { }
        }
        return "";
    }
}
