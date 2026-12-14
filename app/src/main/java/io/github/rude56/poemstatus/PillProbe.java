package io.github.rude56.poemstatus;

import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayDeque;
import java.util.List;

/** Capsule candidates and ROM state; titles and visible labels are sampled separately. */
final class PillProbe {
    private record Family(String name, int windowType, boolean region, String... classes) {}
    private static final List<Family> FAMILIES = List.of(
            new Family("flyme", 2009, false, "com.android.systemui.statusbar.policy.WiredChargingRippleController",
                    "com.android.systemui.axdynamicbar.DynamicIslandStartable"),
            new Family("hyperos", 2014, true, "miui.systemui.dynamicisland.event.DynamicIslandEventCoordinator",
                    "miui.systemui.dynamicisland.window.content.DynamicIslandContentView"),
            new Family("oneui", 2017, false, "com.android.systemui.statusbar.pipeline.shared.domain.interactor."
                    + "SamsungHomeStatusBarInteractor$shouldHideStatusBarForChargingVI$2",
                    "com.android.systemui.statusbar.events.SystemStatusAnimationSchedulerImpl"));

    private PillProbe() {}

    static String describe(ClassLoader loader) {
        for (Family family : FAMILIES) {
            for (String cls : family.classes()) {
                if (Reflect.findClass(cls, loader) != null) {
                    return "PILL-PROBE known=" + family.name() + " pillClass=" + cls
                            + " windowType=" + family.windowType() + " region=" + (family.region() ? "yes" : "no");
                }
            }
        }
        return "PILL-PROBE known=unknown pillClass=none windowType=statusbar region=no";
    }

    private static String bounds(View v) {
        int[] pos = new int[2];
        v.getLocationOnScreen(pos);
        return "[" + pos[0] + "," + pos[1] + "][" + (pos[0] + v.getWidth()) + "," + (pos[1] + v.getHeight()) + "]";
    }

    static String sampleChipBounds(View bar) {
        try {
            var queue = new ArrayDeque<View>();
            queue.add(bar);
            View best = null;
            for (int i = 0; i < 200 && !queue.isEmpty(); i++) {
                View v = queue.remove();
                if (v.getVisibility() != View.VISIBLE || v.getWidth() <= 0 || v.getHeight() <= 0) continue;
                String cls = v.getClass().getSimpleName();
                if ((cls.contains("ChipBackgroundContainer") || cls.contains("OngoingActivityChip")
                        || cls.contains("BatteryStatusChip") || cls.contains("AxDynamicBar") || cls.contains("DynamicIsland"))
                        && (best == null || v.getWidth() > best.getWidth())) best = v;
                if (v instanceof ViewGroup group) {
                    for (int j = 0; j < group.getChildCount(); j++) queue.add(group.getChildAt(j));
                }
            }
            return best == null ? "PILL-SAMPLE none" : "PILL-SAMPLE bounds=" + bounds(best);
        } catch (RuntimeException | LinkageError e) {
            return "PILL-SAMPLE unavailable";
        }
    }

    static String stateOf(Object manager) {
        if (manager == null) return "PILL-STATE no-manager";
        try {
            Object vm = Reflect.getField(manager, "viewModel");
            Object chip = readFlow(vm, "chipState");
            if (chip == null) return "PILL-STATE unavailable";
            Object count = Reflect.getField(chip, "eventCount");
            Object center = readFlow(vm, "_chipCenterXFraction");
            Object expanded = readFlow(vm, "isExpanded");
            return "PILL-STATE active=" + (Reflect.getField(chip, "event") != null)
                    + " count=" + (count instanceof Number n ? Integer.toString(n.intValue()) : "?")
                    + " centerX=" + (center instanceof Number n ? Float.toString(n.floatValue()) : "?")
                    + " expanded=" + (expanded instanceof Boolean b ? b.toString() : "?");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return "PILL-STATE unavailable";
        }
    }

    private static Object readFlow(Object target, String name) throws ReflectiveOperationException {
        Object flow = Reflect.getField(target, name);
        if (flow == null) return null;
        Class<?> iface = Class.forName("kotlinx.coroutines.flow.StateFlow", false, flow.getClass().getClassLoader());
        return iface.getMethod("getValue").invoke(flow);
    }
}
