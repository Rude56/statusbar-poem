package io.github.rude56.poemstatus;

import android.graphics.Canvas;
import android.view.View;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.List;

/** Optional Flyme/SystemUI adapter: only the exact battery semantics node may be clipped. */
final class ComposeBatteryClip {
    private static final int SEMANTICS_LIMIT = 192;
    private final Field ownerField;
    private final Field layoutField;
    private final Field chainField;
    private final Field canvasField;
    private final Method root;
    private final Method children;
    private final Method config;
    private final Method property;
    private final Method coordinator;
    private final Method attached;
    private final Method placed;
    private final Method localToScreen;
    private final Method size;
    private final Method invalidate;
    private final Object testTag;
    private WeakReference<Object> selected = new WeakReference<>(null);

    static ComposeBatteryClip install(ModuleMain module, ClassLoader loader) {
        try {
            return new ComposeBatteryClip(module, loader);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    private ComposeBatteryClip(ModuleMain module, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> host = type(loader, "platform.AndroidComposeView");
        Class<?> node = type(loader, "semantics.SemanticsNode");
        Class<?> owner = type(loader, "semantics.SemanticsOwner");
        Class<?> layout = type(loader, "node.LayoutNode");
        Class<?> coord = type(loader, "node.NodeCoordinator");
        Class<?> graphicsCanvas = type(loader, "graphics.Canvas");
        ownerField = field(host, "semanticsOwner");
        layoutField = field(node, "layoutNode");
        chainField = field(layout, "nodes");
        canvasField = field(type(loader, "graphics.AndroidCanvas"), "internalCanvas");
        root = owner.getMethod("getUnmergedRootSemanticsNode");
        children = node.getMethod("getChildren$ui", boolean.class, boolean.class);
        config = node.getMethod("getConfig");
        property = type(loader, "semantics.SemanticsConfigurationKt").getMethod("getOrNull",
                type(loader, "semantics.SemanticsConfiguration"), type(loader, "semantics.SemanticsPropertyKey"));
        testTag = field(type(loader, "semantics.SemanticsProperties"), "TestTag").get(null);
        coordinator = chainField.getType().getMethod("getOuterCoordinator");
        attached = coord.getMethod("isAttached");
        placed = layout.getMethod("isPlaced");
        localToScreen = coord.getMethod("localToScreen-MK-Hz9U", long.class);
        size = optionalSize(coord);
        invalidate = coord.getMethod("invalidateLayer");
        Method draw = coord.getDeclaredMethod("drawContainedDrawModifiers", graphicsCanvas,
                type(loader, "graphics.layer.GraphicsLayer"));
        module.hook(draw).intercept(chain -> {
            Object nodeTarget = chain.getThisObject();
            if (nodeTarget == null || selected.get() != nodeTarget || !SelectiveClip.hasSegments()) {
                return chain.proceed();
            }
            Canvas canvas = null;
            int saved = -1;
            try {
                Object wrappedCanvas = chain.getArg(0);
                if (canvasField.getDeclaringClass().isInstance(wrappedCanvas)) {
                    canvas = (Canvas) canvasField.get(wrappedCanvas);
                    long packed = (long) localToScreen.invoke(nodeTarget, 0L);
                    float x = Float.intBitsToFloat((int) (packed >>> 32));
                    float y = Float.intBitsToFloat((int) packed);
                    saved = SelectiveClip.beginClipAt(canvas, x, y);
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // The normal Compose draw must still proceed.
            }
            try {
                return chain.proceed();
            } finally {
                SelectiveClip.endClip(canvas, saved);
            }
        });
    }

    Object find(View host) {
        try {
            Object semantics = ownerField.get(host);
            if (semantics == null) return null;
            Object rootNode = root.invoke(semantics);
            if (rootNode == null) return null;
            var queue = new ArrayDeque<Object>();
            queue.add(rootNode);
            Object battery = null;
            for (int i = 0; !queue.isEmpty() && i < SEMANTICS_LIMIT; i++) {
                Object node = queue.remove();
                Object tag = property.invoke(null, config.invoke(node), testTag);
                boolean batteryTag = "battery".equals(tag) || "com.android.systemui:id/battery".equals(tag);
                if (node != rootNode && batteryTag) {
                    Object layout = layoutField.get(node);
                    if (Boolean.TRUE.equals(placed.invoke(layout))) {
                        Object target = coordinator.invoke(chainField.get(layout));
                        if (Boolean.TRUE.equals(attached.invoke(target))) {
                            if (battery != null && battery != target) return null;
                            battery = target;
                        }
                    }
                }
                if (children.invoke(node, false, false) instanceof List<?> next) {
                    // Reject incomplete discovery before copying an oversized children list.
                    if (next.size() > SEMANTICS_LIMIT - i - 1 - queue.size()) return null;
                    queue.addAll(next);
                }
            }
            return queue.isEmpty() ? battery : null;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
    }

    /** Screen-space protection for a battery left outside the selected clipping targets. */
    HoleRects.Hole tunnel(Object target) {
        if (target == null || size == null) return null;
        try {
            if (!Boolean.TRUE.equals(attached.invoke(target))) return null;
            long packedSize = (long) size.invoke(target);
            int width = (int) (packedSize >>> 32);
            int height = (int) packedSize;
            if (width <= 0 || height <= 0) return null;
            float left = Float.POSITIVE_INFINITY;
            float right = Float.NEGATIVE_INFINITY;
            for (int corner = 0; corner < 4; corner++) {
                float x = (corner & 1) == 0 ? 0f : width;
                float y = (corner & 2) == 0 ? 0f : height;
                long local = ((long) Float.floatToRawIntBits(x) << 32)
                        | (Float.floatToRawIntBits(y) & 0xffffffffL);
                long screen = (long) localToScreen.invoke(target, local);
                float screenX = Float.intBitsToFloat((int) (screen >>> 32));
                float screenY = Float.intBitsToFloat((int) screen);
                if (!Float.isFinite(screenX) || !Float.isFinite(screenY)) return null;
                left = Math.min(left, screenX);
                right = Math.max(right, screenX);
            }
            if (right <= left) return null;
            int start = (int) Math.floor(left);
            int end = (int) Math.ceil(right);
            return end > start ? new HoleRects.Hole(start, end, HoleRects.Mode.TUNNEL) : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    /** Geometry is optional: missing IntSize support must not disable the draw adapter. */
    static Method optionalSize(Class<?> coord) {
        try {
            Method method = coord.getMethod("getSize-YbymL2g");
            return method.getReturnType() == long.class ? method : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    void select(Object target) {
        Object previous = selected.get();
        if (previous == target) return;
        selected = new WeakReference<>(target);
        invalidate(previous);
        invalidate(target);
    }

    void invalidateSelected() { invalidate(selected.get()); }

    private void invalidate(Object target) {
        if (target == null) return;
        try {
            if (Boolean.TRUE.equals(attached.invoke(target))) invalidate.invoke(target);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
    }

    private static Class<?> type(ClassLoader loader, String name) throws ClassNotFoundException {
        return Class.forName("androidx.compose.ui." + name, false, loader);
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
