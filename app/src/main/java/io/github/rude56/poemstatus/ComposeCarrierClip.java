package io.github.rude56.poemstatus;

import android.graphics.Canvas;
import android.graphics.Matrix;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Optional, fail-closed carrier adapter. Only TextStringSimpleNode.draw is clipped:
 * no host, coordinator, background modifier, or descendant draw is intercepted.
 *
 * Identity comes from the host accessibility provider's exact virtual-node resource
 * id, checked by CarrierIdentity, or an explicitly supplied, independently verified
 * TestTag. Unknown ids and guessed tags never match. Text semantics and the text
 * draw modifier must belong to that same LayoutNode; parent identity is not inherited.
 * Tree discovery is bounded and rejects ambiguous or truncated results. Its weak
 * mount/target cache lasts at most 1500ms; clear only deselects, reset also drops it.
 * Paragraph clipping uses a sampled, finite affine local-to-screen transform, so
 * rotated/scaled text retains the same screen-space exclusion geometry.
 *
 * Supports only the probed non-delegated TextStringSimpleNode chain. Annotated text,
 * inline content, delegated nodes and changed/obfuscated internals remain untouched.
 * Run find/select on host/state events, never in the poetry frame loop. Call clear
 * on pause, disable, host replacement and window destruction; invalidateSelected
 * whenever the shared SelectiveClip band changes, including its transition to empty.
 */
final class ComposeCarrierClip implements CarrierClip {
    private static final int SEMANTICS_LIMIT = 192;
    private static final int MODIFIER_LIMIT = 96;
    private static final int VIEW_LIMIT = 384;
    private static final long CACHE_MS = 1500;
    private final Set<String> tags;
    private final Field semanticsId;
    private final Class<?> textClass;
    private final Field ownerField, layoutField, chainField, headField, childField;
    private final Field coordinatorField, attachedField, canvasField;
    private final Method root, children, config, property, placed, localToScreen, invalidate;
    private final Object testTag, textKey;
    private Target selected;
    private WeakReference<View> cachedMount = new WeakReference<>(null);
    private WeakReference<View> cachedOverlay = new WeakReference<>(null);
    private WeakReference<Target> cachedTarget = new WeakReference<>(null);
    private long cachedAt;
    private boolean cacheValid;
    private final float[] sampledPoints = new float[8];
    private final float[] matrixValues = new float[9];
    private final Matrix textToScreen = new Matrix();

    /** Null means unsupported; even partial hook installation has no selected target. */
    static ComposeCarrierClip install(ModuleMain module, ClassLoader loader,
                                      String... verifiedCarrierTags) {
        if (verifiedCarrierTags == null) return null;
        Set<String> tags = new HashSet<>();
        for (String tag : verifiedCarrierTags) {
            if (tag == null || tag.isEmpty()) return null;
            tags.add(tag);
        }
        try {
            return new ComposeCarrierClip(module, loader, Set.copyOf(tags));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    private ComposeCarrierClip(ModuleMain module, ClassLoader loader, Set<String> tags)
            throws ReflectiveOperationException {
        this.tags = tags;
        Class<?> host = ui(loader, "platform.AndroidComposeView");
        Class<?> semantics = ui(loader, "semantics.SemanticsNode");
        semanticsId = field(semantics, "id");
        Class<?> layout = ui(loader, "node.LayoutNode");
        Class<?> modifier = ui(loader, "Modifier$Node");
        Class<?> coordinator = ui(loader, "node.NodeCoordinator");
        textClass = Class.forName("androidx.compose.foundation.text.modifiers.TextStringSimpleNode",
                false, loader);
        ownerField = field(host, "semanticsOwner");
        layoutField = field(semantics, "layoutNode");
        chainField = field(layout, "nodes");
        headField = field(chainField.getType(), "head");
        childField = field(modifier, "child");
        coordinatorField = field(modifier, "coordinator");
        attachedField = field(modifier, "isAttached");
        canvasField = field(ui(loader, "graphics.AndroidCanvas"), "internalCanvas");
        root = ownerField.getType().getMethod("getUnmergedRootSemanticsNode");
        children = semantics.getMethod("getChildren$ui", boolean.class, boolean.class);
        config = semantics.getMethod("getConfig");
        property = ui(loader, "semantics.SemanticsConfigurationKt").getMethod("getOrNull",
                ui(loader, "semantics.SemanticsConfiguration"),
                ui(loader, "semantics.SemanticsPropertyKey"));
        Class<?> keys = ui(loader, "semantics.SemanticsProperties");
        testTag = field(keys, "TestTag").get(null);
        textKey = field(keys, "Text").get(null);
        placed = layout.getMethod("isPlaced");
        localToScreen = coordinator.getMethod("localToScreen-MK-Hz9U", long.class);
        invalidate = coordinator.getMethod("invalidateLayer");

        // Different Compose builds expose ContentDrawScope or LayoutNodeDrawScope.
        // Reject overload ambiguity rather than choosing by declaration order.
        Method draw = null;
        for (Method method : textClass.getDeclaredMethods()) {
            if (!method.getName().equals("draw") || method.getParameterCount() != 1
                    || method.getReturnType() != void.class || method.isBridge()) continue;
            String parameter = method.getParameterTypes()[0].getName();
            if (!parameter.equals("androidx.compose.ui.node.LayoutNodeDrawScope")
                    && !parameter.equals("androidx.compose.ui.graphics.drawscope.ContentDrawScope")) continue;
            if (draw != null) throw new NoSuchMethodException("ambiguous text draw");
            draw = method;
        }
        if (draw == null) throw new NoSuchMethodException("text draw");
        // Scope the text instance, but clip only its exact AndroidParagraph.paint.
        // Even a future SimpleNode.draw that invokes drawContent cannot clip a
        // background/child: no canvas clip is active around the draw method itself.
        ThreadLocal<Target> painting = new ThreadLocal<>();
        Class<?> paragraph = ui(loader, "text.AndroidParagraph");
        Field cacheField = field(textClass, "_layoutCache");
        Field paragraphField = field(cacheField.getType(), "paragraph");
        int painters = 0;
        for (Method paint : paragraph.getDeclaredMethods()) {
            if (!paint.getName().startsWith("paint-") || paint.getReturnType() != void.class
                    || paint.getParameterCount() == 0
                    || paint.getParameterTypes()[0] != ui(loader, "graphics.Canvas")) continue;
            painters++;
            module.hook(paint).intercept(chain -> {
                Target target = painting.get();
                if (target == null || selected != target || !SelectiveClip.hasSegments()) {
                    return chain.proceed();
                }
                Canvas canvas = null;
                int saved = -1;
                try {
                    Object node = target.node.get();
                    Object cache = node == null ? null : cacheField.get(node);
                    View view = target.host.get();
                    Object coord = node == null ? null : coordinatorField.get(node);
                    Object wrapped = chain.getArg(0);
                    if (cache != null && paragraphField.get(cache) == chain.getThisObject()
                            && view != null && view.isAttachedToWindow() && view.isShown()
                            && Boolean.TRUE.equals(attachedField.get(node))
                            && coord != null && coord == target.coordinator.get()
                            && canvasField.getDeclaringClass().isInstance(wrapped)) {
                        canvas = (Canvas) canvasField.get(wrapped);
                        if (sampleTransform(coord)) {
                            saved = SelectiveClip.beginClipWithTransform(canvas, textToScreen);
                        }
                    }
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // Translation/substitution/unknown state safely keeps the text.
                }
                try {
                    return chain.proceed();
                } finally {
                    SelectiveClip.endClip(canvas, saved);
                }
            });
        }
        if (painters == 0) throw new NoSuchMethodException("paragraph paint");
        module.hook(draw).intercept(chain -> {
            Target previous = painting.get();
            Target target = selected;
            painting.set(target != null && target.node.get() == chain.getThisObject() ? target : null);
            try {
                return chain.proceed();
            } finally {
                painting.set(previous);
            }
        });
    }

    private boolean discoveryRejected;

    /** Null for no match, ambiguity, traversal truncation or unsupported structure. */
    Target find(View host) {
        discoveryRejected = false;
        if (host == null || !ownerField.getDeclaringClass().isInstance(host)
                || !host.isAttachedToWindow() || !host.isShown()) return null;
        discoveryRejected = true;
        try {
            Object owner = ownerField.get(host);
            Object rootNode = owner == null ? null : root.invoke(owner);
            if (rootNode == null) return null;
            ArrayDeque<Object> queue = new ArrayDeque<>();
            queue.add(rootNode);
            Target found = null;
            for (int i = 0; !queue.isEmpty() && i < SEMANTICS_LIMIT; i++) {
                Object node = queue.remove();
                Object configuration = config.invoke(node);
                Object tag = property.invoke(null, configuration, testTag);
                if (node != rootNode && ((tag != null && tags.contains(tag)) || carrierResource(host, node))) {
                    Object text = property.invoke(null, configuration, textKey);
                    if (!(text instanceof List<?> list) || list.isEmpty()) return null;
                    Object layout = layoutField.get(node);
                    if (!Boolean.TRUE.equals(placed.invoke(layout))) return null;
                    Object candidate = findTextModifier(headField.get(chainField.get(layout)));
                    if (candidate == null) return null;
                    Object coord = coordinatorField.get(candidate);
                    if (coord == null || !Boolean.TRUE.equals(attachedField.get(candidate))) return null;
                    if (found != null && found.node.get() != candidate) return null;
                    found = new Target(this, host, candidate, coord);
                }
                if (!(children.invoke(node, false, false) instanceof List<?> next)) return null;
                if (next.size() > SEMANTICS_LIMIT - (i + 1) - queue.size()) return null;
                queue.addAll(next);
            }
            if (!queue.isEmpty()) return null;
            discoveryRejected = false;
            return found;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    private boolean carrierResource(View host, Object node) throws IllegalAccessException {
        AccessibilityNodeProvider provider = host.getAccessibilityNodeProvider();
        if (provider == null) return false;
        AccessibilityNodeInfo info = null;
        try {
            info = provider.createAccessibilityNodeInfo(semanticsId.getInt(node));
            return info != null && CarrierIdentity.resourceId(info.getViewIdResourceName());
        } finally {
            if (info != null) info.recycle();
        }
    }

    /** Finds one exact target across the visible mount subtree, never through the overlay. */
    Target findInTree(View mount, View overlay) {
        if (mount == null || mount == overlay || !mount.isAttachedToWindow() || !mount.isShown()) {
            return null;
        }
        long now = SystemClock.uptimeMillis();
        Target cached = cachedTarget.get();
        if (cacheValid && cachedMount.get() == mount && cachedOverlay.get() == overlay
                && now >= cachedAt && now - cachedAt < CACHE_MS
                && (cached == null ? !cachedHadTarget : usable(cached, mount, overlay))) {
            return cached;
        }
        cacheValid = false;
        ArrayDeque<View> queue = new ArrayDeque<>();
        queue.add(mount);
        Target found = null;
        int visited = 0;
        while (!queue.isEmpty()) {
            if (visited++ >= VIEW_LIMIT) return cache(mount, overlay, null, now);
            View view = queue.remove();
            if (view == overlay || !view.isAttachedToWindow() || !view.isShown()) continue;
            Target candidate = find(view);
            if (discoveryRejected) return cache(mount, overlay, null, now);
            if (candidate != null) {
                if (found != null) return cache(mount, overlay, null, now);
                found = candidate;
            }
            if (view instanceof ViewGroup group) {
                for (int i = 0; i < group.getChildCount(); i++) {
                    View child = group.getChildAt(i);
                    if (child == null || child == overlay || child.getVisibility() != View.VISIBLE
                            || !child.isAttachedToWindow() || !child.isShown()) continue;
                    if (visited + queue.size() >= VIEW_LIMIT) return cache(mount, overlay, null, now);
                    queue.add(child);
                }
            }
        }
        return cache(mount, overlay, found, now);
    }

    private Target cache(View mount, View overlay, Target found, long now) {
        cachedMount = new WeakReference<>(mount);
        cachedOverlay = new WeakReference<>(overlay);
        cachedTarget = new WeakReference<>(found);
        cachedHadTarget = found != null;
        cachedAt = now;
        cacheValid = true;
        return found;
    }

    private boolean cachedHadTarget;

    private boolean usable(Target target, View mount, View overlay) {
        View host = target.host.get();
        Object node = target.node.get();
        Object coord = target.coordinator.get();
        if (host == null || node == null || coord == null || !host.isAttachedToWindow()
                || !host.isShown()) return false;
        try {
            if (!Boolean.TRUE.equals(attachedField.get(node))
                    || coordinatorField.get(node) != coord) return false;
        } catch (IllegalAccessException | RuntimeException ignored) {
            return false;
        }
        View current = host;
        for (int i = 0; current != null && i < VIEW_LIMIT; i++) {
            if (current == overlay) return false;
            if (current == mount) return true;
            current = current.getParent() instanceof View parent ? parent : null;
        }
        return false;
    }

    private boolean sampleTransform(Object coord) throws ReflectiveOperationException {
        for (int i = 0; i < 4; i++) {
            float x = (i & 1) == 0 ? 0f : 1f;
            float y = (i & 2) == 0 ? 0f : 1f;
            long packed = ((long) Float.floatToRawIntBits(x) << 32)
                    | (Float.floatToRawIntBits(y) & 0xffffffffL);
            long point = (long) localToScreen.invoke(coord, packed);
            sampledPoints[i * 2] = Float.intBitsToFloat((int) (point >>> 32));
            sampledPoints[i * 2 + 1] = Float.intBitsToFloat((int) point);
        }
        if (!affineValues(sampledPoints, matrixValues)) return false;
        textToScreen.setValues(matrixValues);
        return true;
    }

    /** Converts 00,10,01,11 samples to Android Matrix values, rejecting perspective. */
    static boolean affineValues(float[] points, float[] values) {
        for (int i = 0; i < 8; i++) if (!Float.isFinite(points[i])) return false;
        float a = points[2] - points[0], b = points[4] - points[0];
        float c = points[3] - points[1], d = points[5] - points[1];
        float expectedX = points[2] + points[4] - points[0];
        float expectedY = points[3] + points[5] - points[1];
        // Allow only float-rounding noise at the sampled screen coordinates.
        float toleranceX = 4f * Math.max(Math.ulp(expectedX), Math.ulp(points[6]));
        float toleranceY = 4f * Math.max(Math.ulp(expectedY), Math.ulp(points[7]));
        if (!Float.isFinite(expectedX) || !Float.isFinite(expectedY)
                || Math.abs(points[6] - expectedX) > toleranceX
                || Math.abs(points[7] - expectedY) > toleranceY) return false;
        double determinant = (double) a * d - (double) b * c;
        if (!Double.isFinite(determinant) || determinant == 0) return false;
        values[0] = a; values[1] = b; values[2] = points[0];
        values[3] = c; values[4] = d; values[5] = points[1];
        values[6] = 0; values[7] = 0; values[8] = 1;
        for (int i = 0; i < 9; i++) if (!Float.isFinite(values[i])) return false;
        return true;
    }

    private Object findTextModifier(Object node) throws ReflectiveOperationException {
        Object found = null;
        int count = 0;
        while (node != null && count++ < MODIFIER_LIMIT) {
            if (node.getClass() == textClass) {
                if (found != null) return null;
                found = node;
            }
            node = childField.get(node);
        }
        return node == null ? found : null;
    }

    /** Only a target discovered by this adapter can become active. Null restores text. */
    void select(Target target) {
        if (target != null && target.adapter != this) target = null;
        Target previous = selected;
        if (previous == target) return;
        selected = target;
        invalidate(previous);
        invalidate(target);
    }

    @Override public void clear() { select(null); }

    @Override public void reset() {
        clear();
        cachedMount.clear();
        cachedOverlay.clear();
        cachedTarget.clear();
        cachedAt = 0;
        cachedHadTarget = false;
        cacheValid = false;
    }

    @Override public void invalidateSelected() { invalidate(selected); }

    private void invalidate(Target target) {
        if (target == null) return;
        try {
            Object node = target.node.get();
            Object coord = target.coordinator.get();
            if (node != null && coord != null && Boolean.TRUE.equals(attachedField.get(node))) {
                invalidate.invoke(coord);
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
    }

    static final class Target {
        private final ComposeCarrierClip adapter;
        private final WeakReference<View> host;
        private final WeakReference<Object> node, coordinator;

        private Target(ComposeCarrierClip adapter, View host, Object node, Object coordinator) {
            this.adapter = adapter;
            this.host = new WeakReference<>(host);
            this.node = new WeakReference<>(node);
            this.coordinator = new WeakReference<>(coordinator);
        }
    }

    private static Class<?> ui(ClassLoader loader, String suffix) throws ClassNotFoundException {
        return Class.forName("androidx.compose.ui." + suffix, false, loader);
    }

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
