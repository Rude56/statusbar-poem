package io.github.rude56.poemstatus;

import android.view.View;
import android.view.ViewGroup;

import java.util.List;
import java.util.function.Supplier;

/** The mount, native visibility source, icon inventory root and Scene draw surface need not coincide. */
final class LockHostFinder {
    static final List<String> WINDOW_CLASSES = List.of(
            "com.android.systemui.shade.NotificationShadeWindowView",
            "com.android.systemui.statusbar.phone.NotificationShadeWindowView",
            "com.android.keyguard.KeyguardRootView");
    private final Supplier<View> statusRef;
    private final Supplier<View> lockRef;
    private final Supplier<View> overlayRef;

    LockHostFinder(Supplier<View> statusRef, Supplier<View> lockRef, Supplier<View> overlayRef) {
        this.statusRef = statusRef;
        this.lockRef = lockRef;
        this.overlayRef = overlayRef;
    }

    /** The real header remains a source while invisible. Never substitute a guessed band or the poem. */
    View lockStatusBar(View mount) {
        if (mount == null) return null;
        View header = ViewTree.findByResourceId(mount, "keyguard_header");
        if (header == null) header = ViewTree.findBySimpleName(mount, "KeyguardStatusBarView", 0);
        if (header == null) header = ViewTree.findByResourceId(mount, "keyguard_status_bar");
        if (header == null) header = ViewTree.findBySimpleNameContains(mount, "KeyguardStatusBar");
        return header != null && header.isAttachedToWindow() ? header : null;
    }

    /** Scan the keyguard top bar, not its full-screen Compose host, shade or bouncer. */
    View lockIconRoot(View mount, View header) {
        if (mount == null) return null;
        if (safeContent(header, mount) && ViewTree.isFullBar(header)) return header;
        View holder = ViewTree.findBySimpleName(mount, "ViewFactoryHolder", 0);
        if (safeContent(holder, mount) && ViewTree.isFullBar(holder)) return holder;
        for (String id : new String[]{"keyguard_status_bar_container", "status_bar_container"}) {
            View byId = ViewTree.findByResourceId(mount, id);
            if (safeContent(byId, mount) && ViewTree.isFullBar(byId)) return byId;
        }
        // The overlay itself can be a full-width top band. Ignore our child *while searching*,
        // so lowering/raising it cannot change the answer or alternate the two backends.
        View band = findNativeBand(mount, mount, overlayRef.get(), 0);
        if (band != null) return band;
        // Some legacy headers are narrow but still own the native status icons.
        return safeContent(header, mount) && header.getWidth() > 0 && header.getHeight() > 0
                && header.getHeight() <= 2 * ViewTree.statusBarHeightPx(header) ? header : null;
    }

    private View findNativeBand(View v, View mount, View overlay, int depth) {
        if (!(v instanceof ViewGroup group) || depth > 8 || v == overlay || !v.isShown()) return null;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child == overlay || !child.isShown() || !ViewTree.isFullBar(child) || !safeContent(child, mount)) continue;
            int[] xy = new int[2];
            child.getLocationOnScreen(xy);
            if (xy[1] <= ViewTree.statusBarHeightPx(child) / 2 + 1 && xy[1] + child.getHeight() > 0) return child;
        }
        for (int i = 0; i < group.getChildCount(); i++) {
            View hit = findNativeBand(group.getChildAt(i), mount, overlay, depth + 1);
            if (hit != null) return hit;
        }
        return null;
    }

    /** Never punch through a Scene surface: it can also own the opaque lock-screen background. */
    View lockOccludeRoot(View mount, View iconRoot) {
        // A native top-bar container can own an opaque scrim too. Carrier-only adapters
        // replace root clipping on every lock-screen architecture, not only Compose.
        return null;
    }

    private boolean safeContent(View candidate, View mount) {
        // Reject the future overlay parent even before the first frame has created an overlay.
        return candidate != null && candidate.isAttachedToWindow()
                && !HolePuncher.isAncestorOfOverlay(candidate, mount)
                && !HolePuncher.isAncestorOfOverlay(candidate, overlayRef.get());
    }

    View findLockMountHost() {
        View lock = lockRef.get(); // Window hook hint only. Never write the chosen mount back here.
        View keyguard = ViewTree.findBySimpleName(lock, "KeyguardRootView", 0);
        if (keyguard == null || !keyguard.isAttachedToWindow()) {
            keyguard = ViewTree.findBySimpleNameAny("KeyguardRootView");
        }
        if (keyguard != null && keyguard.isAttachedToWindow()) {
            if (keyguard.getParent() instanceof ViewGroup parent && parent.isShown()) return parent;
            if (!(keyguard.getParent() instanceof View) && keyguard.isShown()) return keyguard;
        }
        View shade = findShadeWindow(lock);
        if (shade != null && shade.isShown()) return shade;
        return shade != null && shade.getParent() instanceof ViewGroup parent && parent.isShown() ? parent : null;
    }

    private View findShadeWindow(View hint) {
        if (hint != null && hint.isAttachedToWindow() && hint.isShown()) return hint;
        for (View root : ViewTree.allWindowRoots()) {
            if (!root.isAttachedToWindow()) continue;
            String name = root.getClass().getSimpleName();
            if (name.contains("NotificationShade") || name.contains("KeyguardRoot")) return root;
            View inner = findWindowIn(root);
            if (inner != null) return inner;
        }
        return findWindowIn(statusRef.get());
    }

    private static View findWindowIn(View root) {
        for (String name : WINDOW_CLASSES) {
            View v = ViewTree.findByClassName(root, name, 0);
            if (v != null && v.isAttachedToWindow()) return v;
        }
        return null;
    }
}
