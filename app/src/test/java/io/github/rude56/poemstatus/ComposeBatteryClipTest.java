package io.github.rude56.poemstatus;

import android.view.View;
import org.junit.Test;


import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/** Exercises the adapter with reflected coordinator/semantics fixtures, without Android drawing. */
public class ComposeBatteryClipTest {
    private static final Object UNSAFE;
    private static final Method ALLOCATE;
    static {
        try {
            Class<?> allocator = Class.forName("sun.misc.Unsafe");
            Field field = allocator.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            UNSAFE = field.get(null);
            ALLOCATE = allocator.getMethod("allocateInstance", Class.class);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = ComposeBatteryClip.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static ComposeBatteryClip adapter() throws Exception {
        ComposeBatteryClip adapter = (ComposeBatteryClip) ALLOCATE.invoke(UNSAFE, ComposeBatteryClip.class);
        set(adapter, "attached", Coordinator.class.getMethod("isAttached"));
        set(adapter, "size", Coordinator.class.getMethod("getSize"));
        set(adapter, "localToScreen", Coordinator.class.getMethod("localToScreen", long.class));
        set(adapter, "ownerField", Host.class.getField("semanticsOwner"));
        set(adapter, "root", Owner.class.getMethod("getRoot"));
        set(adapter, "children", Node.class.getMethod("getChildren", boolean.class, boolean.class));
        set(adapter, "config", Node.class.getMethod("getConfig"));
        set(adapter, "property", Node.class.getMethod("getOrNull", Object.class, Object.class));
        set(adapter, "layoutField", Node.class.getField("layoutNode"));
        set(adapter, "placed", Layout.class.getMethod("isPlaced"));
        set(adapter, "chainField", Layout.class.getField("nodes"));
        set(adapter, "coordinator", Chain.class.getMethod("getOuterCoordinator"));
        return adapter;
    }

    @Test public void tunnelTransformsEveryCornerAndRoundsOutward() throws Exception {
        Coordinator target = new Coordinator();
        target.x0 = 100.25f;
        target.xx = -2f;
        target.xy = 3f;
        HoleRects.Hole hole = adapter().tunnel(target);
        assertNotNull(hole);
        assertEquals(HoleRects.Mode.TUNNEL, hole.mode);
        assertEquals(80, hole.left);
        assertEquals(161, hole.right);
        assertEquals(15, target.corners); // all four distinct local corners were transformed
    }

    @Test public void verticalRotationStillProducesHorizontalProtection() throws Exception {
        Coordinator target = new Coordinator();
        target.xx = 0;
        target.xy = -1;
        target.yx = 1;
        target.yy = 0;
        HoleRects.Hole hole = adapter().tunnel(target);
        assertNotNull(hole);
        assertEquals(-20, hole.left);
        assertEquals(0, hole.right);
    }

    @Test public void nonFiniteXOrYAtAnyCornerRejectsGeometry() throws Exception {
        for (int corner = 0; corner < 4; corner++) {
            for (float value : new float[]{Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
                for (boolean corruptY : new boolean[]{false, true}) {
                    Coordinator target = new Coordinator();
                    target.badCorner = corner;
                    target.badValue = value;
                    target.badY = corruptY;
                    assertNull(adapter().tunnel(target));
                }
            }
        }
    }

    @Test public void emptyDetachedAndCollapsedTargetsHaveNoTunnel() throws Exception {
        ComposeBatteryClip adapter = adapter();
        assertNull(adapter.tunnel(null));
        Coordinator target = new Coordinator();
        target.attached = false;
        assertNull(adapter.tunnel(target));
        assertEquals(0, target.corners);
        target.attached = true;
        for (int[] size : new int[][]{{0, 20}, {10, 0}, {-1, 20}, {10, -1}}) {
            target.width = size[0];
            target.height = size[1];
            assertNull(adapter.tunnel(target));
        }
        target.width = 10;
        target.height = 20;
        target.xx = 0;
        assertNull(adapter.tunnel(target));
        target.xx = 1;
        assertNotNull(adapter.tunnel(target)); // recovered geometry is read anew
    }

    @Test public void missingSizeAndInvocationFailureFailClosed() throws Exception {
        ComposeBatteryClip adapter = adapter();
        Coordinator target = new Coordinator();
        set(adapter, "size", null);
        assertNull(adapter.tunnel(target));
        assertNull(ComposeBatteryClip.optionalSize(Coordinator.class)); // exact mangled API required
        set(adapter, "size", Coordinator.class.getMethod("getSize"));
        target.fail = true;
        assertNull(adapter.tunnel(target));
        target.fail = false;
        assertNotNull(adapter.tunnel(target));
    }

    @Test public void optionalSizeLookupIsIndependentOfRequiredAdapterSetup() throws Exception {
        String source = java.nio.file.Files.readString(java.nio.file.Path.of(
                "src/main/java/io/github/rude56/poemstatus/ComposeBatteryClip.java"));
        assertTrue(source.contains("size = optionalSize(coord)"));
        assertTrue(source.contains("coord.getMethod(\"getSize-YbymL2g\")"));
        assertTrue(source.contains("method.getReturnType() == long.class"));
    }

    @Test public void findAcceptsExactlyTheTotalNodeBudgetAndRejectsOverflow() throws Exception {
        ComposeBatteryClip adapter = adapter();
        Node root = new Node(null);
        Node battery = new Node("battery");
        ArrayList<Node> children = new ArrayList<>();
        children.add(battery);
        for (int i = 1; i < 191; i++) children.add(new Node(null));
        root.children = children;
        Host host = host(root);
        assertSame(battery.layoutNode.nodes.target, adapter.find(host));
        children.add(new Node(null));
        assertNull(adapter.find(host));
        children.remove(children.size() - 1);
        assertSame(battery.layoutNode.nodes.target, adapter.find(host));
    }

    @Test public void oversizedChildrenAreRejectedBeforeAnyCopy() throws Exception {
        Node root = new Node(null);
        root.children = oversized(192);
        assertNull(adapter().find(host(root)));
    }

    @Test public void remainingBudgetIncludesProcessedNodesAndQueuedSiblings() throws Exception {
        Node root = new Node(null);
        Node battery = new Node("battery");
        Node sibling = new Node(null);
        root.children = List.of(battery, sibling);
        battery.children = oversized(190); // only 189 places remain after root, battery, sibling
        assertNull(adapter().find(host(root)));
    }

    @Test public void ambiguityStillFailsClosed() throws Exception {
        Node root = new Node(null);
        root.children = List.of(new Node("battery"), new Node("com.android.systemui:id/battery"));
        assertNull(adapter().find(host(root)));
    }

    private static List<Node> oversized(int size) {
        return new AbstractList<>() {
            public int size() { return size; }
            public Node get(int index) { throw new AssertionError("oversized children were copied"); }
        };
    }

    private static Host host(Node root) throws Exception {
        Host host = (Host) ALLOCATE.invoke(UNSAFE, Host.class);
        host.semanticsOwner = new Owner(root);
        return host;
    }

    public static class Host extends View {
        public Owner semanticsOwner;
        public Host() { super(null); }
    }
    public static class Owner {
        private final Node root;
        Owner(Node root) { this.root = root; }
        public Node getRoot() { return root; }
    }
    public static class Node {
        public Layout layoutNode = new Layout();
        private final String tag;
        List<Node> children = List.of();
        Node(String tag) { this.tag = tag; }
        public List<Node> getChildren(boolean a, boolean b) { return children; }
        public Object getConfig() { return tag; }
        public static Object getOrNull(Object config, Object key) { return config; }
    }
    public static class Layout {
        public Chain nodes = new Chain();
        public boolean isPlaced() { return true; }
    }
    public static class Chain {
        final Coordinator target = new Coordinator();
        public Coordinator getOuterCoordinator() { return target; }
    }
    public static class Coordinator {
        boolean attached = true, fail, badY;
        int width = 10, height = 20, corners, badCorner = -1;
        float x0, xx = 1, xy, yx, yy = 1, badValue;
        public boolean isAttached() { return attached; }
        public long getSize() {
            if (fail) throw new IllegalStateException("unavailable size");
            return ((long) width << 32) | (height & 0xffffffffL);
        }
        public long localToScreen(long local) {
            float x = Float.intBitsToFloat((int) (local >>> 32));
            float y = Float.intBitsToFloat((int) local);
            int corner = (x == 0 ? 0 : 1) | (y == 0 ? 0 : 2);
            corners |= 1 << corner;
            float screenX = x0 + xx * x + xy * y;
            float screenY = yx * x + yy * y;
            if (corner == badCorner) {
                if (badY) screenY = badValue;
                else screenX = badValue;
            }
            return ((long) Float.floatToRawIntBits(screenX) << 32)
                    | (Float.floatToRawIntBits(screenY) & 0xffffffffL);
        }
    }
}
