package io.github.rude56.poemstatus;

import android.content.res.Resources;
import android.graphics.Rect;
import android.os.Looper;
import android.text.TextUtils;
import android.text.method.PasswordTransformationMethod;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager.LayoutParams;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.view.inspector.WindowInspector;
import android.widget.EditText;
import android.widget.TextView;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Main thread, recording only. No listener, service, window mutation or logcat output. */
final class BarUiSnapshot {
    private static final int ROOTS = 24, ISLANDS = 2, PER_TREE = 64, TOTAL = 192;
    private static final int VALUES = 8, LINES = 48, WIDTH = 350;
    private final List<String> lines = new ArrayList<>();
    private final IdentityHashMap<View, String> windows = new IdentityHashMap<>();
    private final Set<View> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    private int visits;

    static List<String> sample(View bar, View lockMount, View header) {
        var s = new BarUiSnapshot();
        s.host("bar", bar);
        s.host("lock", lockMount); // Window/host metadata only, even when no header was supplied.
        s.host("header", header);
        s.islands();
        return s.lines;
    }

    private void add(String line) {
        if (lines.size() < LINES - 1) lines.add(line);
        else if (lines.size() == LINES - 1) lines.add("BAR-NOTE src=sample reason=truncated-lines");
    }

    private void note(String src, String why) { add("BAR-NOTE src=" + src + " reason=" + why); }
    private static boolean ours(View v) { return v != null && FeatureAudit.SCOPE_PACKAGE.equals(v.getContext().getPackageName()); }

    private void islands() {
        int found = 0;
        try {
            List<View> roots = WindowInspector.getGlobalWindowViews(); // This process only; never query the active app.
            for (int i = 0; i < Math.min(ROOTS, roots.size()); i++) {
                View v = roots.get(i);
                if (windows.containsKey(v) || !ours(v) || !(v.getLayoutParams() instanceof LayoutParams p)
                        || p.packageName != null && !FeatureAudit.SCOPE_PACKAGE.equals(p.packageName)
                        || p.type < LayoutParams.FIRST_SYSTEM_WINDOW || !islandName(v.getClass().getSimpleName(), p.getTitle())) continue;
                if (found == ISLANDS) { note("island", "truncated-candidates"); break; }
                host("island" + ++found, v);
            }
            if (roots.size() > ROOTS) note("island", "truncated-window-list");
            else if (found == 0) note("island", "no-matching-window");
        } catch (RuntimeException | LinkageError e) { note("island", "window-list-unavailable"); }
    }

    private static boolean islandName(String cls, CharSequence title) {
        String name = (cls + " " + Log.field(title, 160)).toLowerCase(Locale.ROOT);
        return name.contains("island") || name.contains("dynamicbar") || name.contains("axdynamic")
                || name.contains("capsule") || name.contains("pillwindow") || name.contains("ongoingactivitychip")
                || name.contains("灵动岛") || name.contains("胶囊");
    }

    private void host(String src, View v) {
        if (v == null) { note(src, "no-host"); return; }
        try {
            if (v.getHandler() != null && v.getHandler().getLooper() != Looper.myLooper()) { note(src, "other-view-thread"); return; }
            View root = v.getRootView();
            if (!ours(root) || !ours(v)) { note(src, "not-systemui"); return; }
            String win = windows.putIfAbsent(root, src);
            LayoutParams p = root.getLayoutParams() instanceof LayoutParams lp ? lp : null;
            if (win == null) {
                win = src;
                String prefix = "BAR-WINDOW src=" + src + " type=" + (p == null ? "?" : p.type) + metadata(root) + " title=";
                add(prefix + Log.field(p == null ? null : p.getTitle(), WIDTH - prefix.length()));
                if (p == null) note(src, "no-window-layout-params");
            }
            if (v != root || !src.equals(win)) add("BAR-HOST src=" + src + " win=" + win + metadata(v));
            if (src.equals("lock")) return;
            if (!shown(v) || (p != null && p.alpha <= 0f)) { note(src, "not-visible"); return; }
            boolean island = src.startsWith("island");
            int bottom = ViewTree.statusBarHeightPx(v) * (island ? 4 : 2);
            Rect band = visibleBounds(v);
            if (band == null || (!island && !fitsTop(v.getHeight(), band.top, band.bottom, bottom))
                    || !band.intersect(band.left, 0, band.right, bottom)) { note(src, "outside-top-band"); return; }
            if (seen.contains(v)) { note(src, "already-sampled"); return; }
            var tree = new Tree(src, band, bottom);
            try { if (tree.take()) tree.view(v); } catch (RuntimeException | LinkageError e) { tree.notes.add("view-read-failed"); }
            tree.finish();
        } catch (RuntimeException | LinkageError e) { note(src, "host-unavailable"); }
    }

    // A full-page host clipped into a small rectangle still isn't a top-bar text/semantics root.
    static boolean fitsTop(int height, int top, int bottom, int limit) {
        return height > 0 && height <= limit && top >= 0 && bottom > top && bottom <= limit;
    }

    private static boolean shown(View v) {
        if (!v.isAttachedToWindow() || v.getWindowVisibility() != View.VISIBLE) return false;
        for (int i = 0; i < 32; i++) {
            if (v.getVisibility() != View.VISIBLE || !(v.getAlpha() > 0f)) return false;
            if (!(v.getParent() instanceof View parent)) return true;
            v = parent;
        }
        return false;
    }

    private static Rect visibleBounds(View v) {
        Rect r = new Rect();
        if (!v.getGlobalVisibleRect(r)) return null;
        int[] offset = new int[2];
        v.getRootView().getLocationOnScreen(offset);
        r.offset(offset[0], offset[1]); // getGlobalVisibleRect is in root-view coordinates.
        return r;
    }

    private static String resource(View v) {
        if (v.getId() == View.NO_ID) return null;
        try { return v.getResources().getResourceName(v.getId()); }
        catch (Resources.NotFoundException e) { return "0x" + Integer.toHexString(v.getId()); }
    }

    private static String meta(CharSequence cls, CharSequence id, boolean shown, Rect r) {
        return " class=" + Log.field(cls, 80) + " id=" + Log.field(id, 60) + " shown=" + shown + " bounds=" + r.toShortString();
    }

    private static String metadata(View v) {
        int[] xy = new int[2];
        v.getLocationOnScreen(xy);
        return meta(v.getClass().getName(), resource(v), shown(v), new Rect(xy[0], xy[1], xy[0] + v.getWidth(), xy[1] + v.getHeight()))
                + " vis=" + v.getVisibility() + " winVis=" + v.getWindowVisibility();
    }

    private final class Tree {
        final String src;
        final Rect band;
        final int bottom;
        final List<String> text = new ArrayList<>(), description = new ArrayList<>();
        final Set<String> notes = new LinkedHashSet<>();
        boolean compose, provider, semantics;
        int nodes;
        Tree(String src, Rect band, int bottom) { this.src = src; this.band = band; this.bottom = bottom; }

        boolean take() {
            if (nodes >= PER_TREE || visits >= TOTAL) { notes.add("truncated-nodes"); return false; }
            if (text.size() >= VALUES) { notes.add("truncated-values"); return false; }
            nodes++; visits++; return true;
        }

        void view(View v) {
            if (!ours(v) || !seen.add(v) || v.getVisibility() != View.VISIBLE || !(v.getAlpha() > 0f)) return;
            Rect r = visibleBounds(v);
            if (r == null || !Rect.intersects(r, band)) return;
            String cls = v.getClass().getName();
            if (cls.endsWith("NotificationStackScrollLayout") || cls.endsWith("ExpandableNotificationRow")) return;
            if (v instanceof EditText || v.onCheckIsTextEditor() || cls.endsWith("PasswordTextView") || v instanceof TextView tv
                    && (tv.getInputType() != 0 || tv.getTransformationMethod() instanceof PasswordTransformationMethod)) {
                notes.add("editor-excluded"); return;
            }
            if (band.contains(r) && fitsTop(v.getHeight(), r.top, r.bottom, bottom)) {
                CharSequence value = v instanceof TextView tv && (tv.getCurrentTextColor() >>> 24) != 0 ? tv.getText() : null;
                values("view", cls, resource(v), r, value, v.getContentDescription());
                if (cls.endsWith("ComposeView")) {
                    compose = true;
                    try {
                        AccessibilityNodeProvider p = v.getAccessibilityNodeProvider();
                        if (p != null && take()) {
                            provider = true;
                            virtual(p, AccessibilityNodeProvider.HOST_VIEW_ID, new HashSet<>(), r);
                        }
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { notes.add("semantics-unavailable"); }
                }
            } else if (cls.endsWith("ComposeView")) { notes.add("compose-outside-top-band"); return; }
            // A named island can have a transparent, full-window wrapper. Only enter intersecting
            // native containers; never ask an oversized Compose host to materialize its semantics.
            if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount() && take(); i++) view(g.getChildAt(i));
        }

        void virtual(AccessibilityNodeProvider p, int id, Set<Integer> ids, Rect host) throws ReflectiveOperationException {
            if (!ids.add(id)) return;
            AccessibilityNodeInfo n = p.createAccessibilityNodeInfo(id);
            if (n == null) { notes.add("semantics-node-unavailable"); return; }
            if (!n.isVisibleToUser()) return;
            if (n.isEditable() || n.isPassword() || n.getInputType() != 0 || TextUtils.equals(n.getClassName(), "android.widget.EditText")) {
                notes.add("editor-excluded"); return;
            }
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            if (!r.intersect(host)) return;
            semantics |= values("compose", n.getClassName(), n.getViewIdResourceName(), r, n.getText(), n.getContentDescription());
            if (n.getChildCount() == 0) return;
            if (Children.ID == null) { notes.add("semantics-child-ids-unavailable"); return; }
            for (int i = 0; i < n.getChildCount() && take(); i++) { // Bound even duplicate ids and non-virtual children.
                int child = (int) ((long) Children.ID.invoke(n, i) >> 32);
                if (child != AccessibilityNodeProvider.HOST_VIEW_ID) virtual(p, child, ids, host);
            }
        }

        boolean values(String via, CharSequence cls, String id, Rect r, CharSequence t, CharSequence d) {
            if ((t == null || t.length() == 0) && (d == null || d.length() == 0)) return false;
            String prefix = "BAR-TEXT src=" + src + " via=" + via + meta(cls, id, true, r);
            field(text, prefix + " text=", t); field(description, prefix + " desc=", d);
            return true;
        }
        void field(List<String> dest, String prefix, CharSequence value) {
            if (value == null || value.length() == 0) return;
            if (dest.size() < VALUES) dest.add(prefix + Log.field(value, WIDTH - prefix.length())); else notes.add("truncated-values");
        }
        void finish() {
            int n = 0;
            for (String s : text) { add(s); n++; } // Keep actual text before icon descriptions when space runs out.
            for (String s : description) { if (n++ < VALUES) add(s); else notes.add("truncated-values"); }
            if (compose && !semantics && notes.isEmpty()) notes.add(provider ? "no-visible-semantics-text" : "no-compose-provider");
            if (n == 0 && notes.isEmpty()) notes.add("no-visible-text-or-description");
            if (!notes.isEmpty()) note(src, String.join(",", notes));
        }
    }

    // getChild() requires an accessibility connection. Read only this local provider's virtual IDs;
    // no cross-window query, guessed IDs or service. ROMs may hide the AOSP child-id accessor.
    private static final class Children {
        static final Method ID = lookup();
        static Method lookup() {
            try { return AccessibilityNodeInfo.class.getMethod("getChildId", int.class); }
            catch (ReflectiveOperationException | RuntimeException | LinkageError e) { return null; }
        }
    }
}
