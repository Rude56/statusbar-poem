package io.github.rude56.poemstatus;

public final class FeatureGuard {
    public static final int MAX_FAIL = 3;
    private final java.util.HashMap<String, Integer> fails = new java.util.HashMap<>();
    private final java.util.HashSet<String> disabled = new java.util.HashSet<>();
    private final java.util.HashMap<String, Integer> probes = new java.util.HashMap<>();
    /** 已放行的试探 id：成功路径据此解除熔断，按 id 记录避免跨 id 串味。 */
    private final java.util.HashSet<String> probeGranted = new java.util.HashSet<>();
    interface Reporter {
        void report(String message);
    }
    private Reporter reporter;
    void setReporter(Reporter r) {
        reporter = r;
    }

    private void report(String message) {
        Reporter r = reporter;
        if (r != null) {
            r.report(message);
        }
    }
    public interface Body {
        void run() throws Throwable;
    }

    /**
     * 帧内热路径用的守卫：成功时不碰任何 Map（只在 disabled 非空时才有代价），
     * 失败仍计数并熔断。{@link PowerRegressionTest#guardFastDoesNotTouchMapOnSuccess} 守着这条。
     */
    public boolean guardFast(String id, Body body) {
        if (!disabled.isEmpty() && !admit(id)) {
            return false;
        }
        try {
            body.run();
            if (probeGranted.remove(id)) {
                reset(id);
                report("POEM guard recovered id=" + id);
            }
            return true;
        } catch (Throwable t) {
            return recordFailure(id);
        }
    }

    private boolean admit(String id) {
        if (!disabled.contains(id)) {
            return true;
        }
        Integer n = probes.get(id);
        int next = (n == null ? 0 : n) + 1;
        if (next < MAX_FAIL) {
            probes.put(id, next);
            return false;
        }
        probes.put(id, 0);
        probeGranted.add(id);
        report("POEM guard probe id=" + id);
        return true;
    }
    private boolean recordFailure(String id) {
        int n = fails.getOrDefault(id, 0) + 1;
        fails.put(id, n);

        boolean wasDisabled = disabled.contains(id);
        if (n >= MAX_FAIL && !wasDisabled) {
            disabled.add(id);
            report("POEM guard fused id=" + id + " after " + n + " failures");
        }
        if (n >= MAX_FAIL) {
            disabled.add(id);
        }
        return false;
    }

    public boolean isDisabled(String id) {
        return disabled.contains(id);
    }
    public int failCount(String id) {
        return fails.getOrDefault(id, 0);
    }

    public void reset(String id) {
        disabled.remove(id);
        fails.remove(id);
        probes.remove(id);
        probeGranted.remove(id);
    }

    public java.util.Set<String> disabledIds() {
        return disabled;
    }
}
