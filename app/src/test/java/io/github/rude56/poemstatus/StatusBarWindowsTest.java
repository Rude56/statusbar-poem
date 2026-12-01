package io.github.rude56.poemstatus;

import org.junit.Test;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.util.*;
import java.util.function.Consumer;
import static org.junit.Assert.*;

public class StatusBarWindowsTest {
    static class Base { boolean attached = true; protected void onAttachedToWindow() {} }
    static class First extends Base { @Override protected void onAttachedToWindow() {} }
    static class Next extends Base { @Override protected void onAttachedToWindow() {} }
    static class Inherited extends Base { Inherited() {} Inherited(int ignored) {} }
    abstract static class Unusable extends Base {}

    record Listener(Consumer<Base> enter, Consumer<Base> leave) {}
    static class Probe implements StatusBarWindows.Hooks, StatusBarWindows.Views<Base> {
        final Map<Executable, Consumer<Object>> hooks = new LinkedHashMap<>();
        final Map<Base, Listener> listeners = new HashMap<>();
        final List<Base> bound = new ArrayList<>();
        StatusBarWindows.Match match;
        int attempts, rejectHook, errors, lost;
        Consumer<Object> removed;
        Base rejectListener, rejectBind;
        boolean install(String... names) {
            var selection = new StatusBarWindows<>(Base.class, this, (m, v) -> {
                if (v == rejectBind) throw new IllegalStateException();
                bound.add(v); match = m;
            }, () -> { match = null; lost++; }, () -> errors++);
            return selection.install(getClass().getClassLoader(), List.of(names), this);
        }
        @Override public Runnable after(Executable member, Consumer<Object> observed) {
            if (++attempts == rejectHook) throw new UnsupportedOperationException();
            hooks.put(member, observed); return () -> removed = hooks.remove(member);
        }
        @Override public Consumer<Base> listen(Base v, Consumer<Base> enter, Consumer<Base> leave) {
            if (v == rejectListener) throw new IllegalStateException();
            assertNull(listeners.put(v, new Listener(enter, leave)));
            return listeners::remove;
        }
        @Override public boolean attached(Base v) { return v.attached; }
        void seen(Base v) {
            for (var entry : new ArrayList<>(hooks.entrySet()))
                if (entry.getKey().getDeclaringClass() == v.getClass()) entry.getValue().accept(v);
        }
    }

    @Test public void firstWorkingHostDoesNotGetDisplacedOrBoundTwice() {
        Probe p = new Probe(); p.install(First.class.getName(), Next.class.getName());
        assertNull(p.match);
        First a = new First(); Next b = new Next(); p.seen(a); p.seen(b); p.seen(a);
        assertEquals(List.of(a), p.bound); assertEquals(1, p.match.candidate()); assertFalse(p.match.inherited());
        assertEquals(0, p.errors);
    }
    @Test public void skipsMissingOrUnusableTypesAndRejectedHooks() {
        Probe p = new Probe(); p.rejectHook = 1;
        assertTrue(p.install("no.such.Window", Base.class.getName(), Unusable.class.getName(), First.class.getName(), Next.class.getName()));
        p.seen(new Next()); assertEquals(5, p.match.candidate()); assertEquals(1, p.hooks.size());
    }
    @Test public void inheritedMethodWatchesOnlyLocalConstructorsAndWaitsForRealAttachment() {
        Probe p = new Probe(); p.install(Inherited.class.getName());
        assertEquals(2, p.hooks.size());
        for (var h : p.hooks.keySet()) { assertTrue(h instanceof Constructor<?>); assertSame(Inherited.class, h.getDeclaringClass()); }
        var v = new Inherited(); v.attached = false; p.seen(v); assertNull(p.match);
        v.attached = true; p.listeners.get(v).enter().accept(v); p.seen(v);
        assertTrue(p.match.inherited()); assertEquals(List.of(v), p.bound);
    }
    @Test public void partiallyInstalledConstructorHooksAreRolledBackAndDelayedSignalsIgnored() {
        Probe p = new Probe(); p.rejectHook = 2; p.install(Inherited.class.getName(), Next.class.getName());
        p.removed.accept(new Inherited()); assertTrue(p.listeners.isEmpty()); assertEquals(1, p.hooks.size());
        p.seen(new Next()); assertEquals(2, p.match.candidate());
    }
    @Test public void firstInstanceRejectsListenerAndBackupActuallyBinds() {
        Probe p = new Probe(); p.install(First.class.getName(), Next.class.getName());
        p.rejectListener = new First(); p.seen(p.rejectListener); assertNull(p.match);
        Next backup = new Next(); p.seen(backup); p.removed.accept(p.rejectListener);
        assertEquals(List.of(backup), p.bound); assertEquals(2, p.match.candidate()); assertEquals(0, p.errors);
    }
    @Test public void aNeverInstantiatedCandidateDoesNotBlockTheRealWindow() {
        Probe p = new Probe(); p.install(First.class.getName(), Next.class.getName());
        Next actual = new Next(); p.seen(actual); assertEquals(List.of(actual), p.bound);
    }
    @Test public void alreadyAttachedStandbyTakesOverWithoutWaitingForAnotherAttachment() {
        Probe p = new Probe(); p.install(First.class.getName(), Next.class.getName());
        First old = new First(); Next standby = new Next(); p.seen(old); var stale = p.listeners.get(old); p.seen(standby);
        p.rejectBind = new First(); p.seen(p.rejectBind);
        stale.leave().accept(old); stale.enter().accept(old);
        assertEquals(List.of(old, standby), p.bound); assertEquals(2, p.match.candidate()); assertFalse(p.listeners.containsKey(old));
    }
    @Test public void aRetiredHostIsReleasedWhileTheBackupHasNotAttachedYet() {
        Probe p = new Probe(); p.install(First.class.getName(), Next.class.getName());
        First old = new First(); p.seen(old); p.rejectListener = new First(); p.seen(p.rejectListener);
        assertNull(p.match); assertEquals(1, p.lost); assertEquals(0, p.errors);
        Next replacement = new Next(); p.seen(replacement);
        assertEquals(List.of(old, replacement), p.bound); assertEquals(1, p.lost);
    }
    @Test public void allCandidatesFailOnceWithoutAHostOrFurtherAttempts() {
        Probe p = new Probe(); assertFalse(p.install("no.such.Window")); assertEquals(1, p.errors);
        Probe runtime = new Probe(); runtime.install(First.class.getName(), Next.class.getName());
        runtime.rejectListener = new First(); runtime.seen(runtime.rejectListener);
        runtime.rejectBind = new Next(); runtime.seen(runtime.rejectBind); runtime.removed.accept(runtime.rejectBind);
        assertTrue(runtime.hooks.isEmpty()); assertTrue(runtime.listeners.isEmpty()); assertTrue(runtime.bound.isEmpty());
        assertEquals(1, runtime.errors); assertEquals(2, runtime.attempts);
    }
    @Test public void detachReattachAndReconstructionEachDeliverOnce() {
        Probe p = new Probe(); p.install(First.class.getName()); First a = new First(), b = new First(); p.seen(a);
        var l = p.listeners.get(a); l.leave().accept(a); l.enter().accept(a); l.enter().accept(a);
        p.seen(b); l.leave().accept(a); p.seen(b); assertEquals(List.of(a,a,b), p.bound);
    }
}
