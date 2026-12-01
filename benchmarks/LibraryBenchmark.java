package io.github.rude56.poemstatus;

import java.io.StringWriter;
import java.lang.management.ManagementFactory;
import java.lang.ref.Reference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Desktop diagnostic, not an Android benchmark or an APK source. */
public final class LibraryBenchmark {
    private static final int MIB = 1024 * 1024;
    private static final List<PoemItem> BUILTINS = PoemLibrary.defaults();
    private static String body(int i) { return i + "：" + "长风破浪会有时，直挂云帆济沧海。".repeat(3); }

    private static void prepare(Path dir, int size) throws Exception {
        List<PoemItem> rows = new ArrayList<>();
        if (size == 0) rows.addAll(BUILTINS);
        else for (int i = 0, bytes = 0; bytes < size * MIB; i++) {
            var row = new PoemItem("", body(i), i % 5 != 0);
            bytes += row.text.getBytes(UTF_8).length + 1 + (row.enabled ? 0 : 3);
            rows.add(row);
        }
        Files.writeString(dir.resolve("poems.txt"), PoemTextCodec.encode(rows), UTF_8);
        var config = new PoemConfig(); config.poemsSeeded = true; config.poemsJson = PoemItem.listToJson(rows);
        Files.writeString(dir.resolve("config.json"), ConfigCodec.encode(config), UTF_8);
        Files.writeString(dir.resolve("count"), Integer.toString(rows.size()));
    }

    private static List<PoemItem> readFile(Path file) throws Exception {
        try (var reader = Files.newBufferedReader(file, UTF_8)) {
            var text = new StringWriter(); reader.transferTo(text);
            var rows = new ArrayList<PoemItem>();
            PoemTextCodec.merge(rows, PoemTextCodec.decodeBackup(text.toString()));
            return rows;
        }
    }

    private static ConfigSnapshot.ReadResult sync(Path file, byte[] lastDigest) throws Exception {
        try (var input = Files.newInputStream(file)) { return ConfigSnapshot.read(input, lastDigest); }
    }

    private static void check(boolean ok) { if (!ok) throw new AssertionError("Fixture mismatch"); }

    private static void verify(List<PoemItem> rows, int size, int count, boolean onlyEnabled) {
        int j = 0;
        for (int i = 0; i < count; i++) {
            boolean on = size == 0 || i % 5 != 0;
            if (onlyEnabled && !on) continue;
            var row = rows.get(j++);
            check(row.enabled == on && row.text.equals(size == 0 ? BUILTINS.get(i).text : body(i)));
        }
        check(rows.size() == j);
    }

    private static void verifyFailedRefresh(Path backup, Path packet, int size, int count) throws Exception {
        var library = readFile(backup); var before = List.copyOf(library);
        try {
            PoemTextCodec.merge(library, PoemTextCodec.decodeBackup(Files.readString(backup, UTF_8) + "bad|tail"));
            throw new AssertionError("Accepted a malformed last row");
        } catch (PoemTextCodec.FormatException expected) { check(expected.line == count + 1 && library.equals(before)); }
        var previous = sync(packet, null).snapshot();
        byte[] bytes = Files.readAllBytes(packet);
        try (var broken = new java.io.ByteArrayInputStream(bytes, 0, bytes.length - 1)) {
            ConfigSnapshot.read(broken, previous.digest());
            throw new AssertionError("Accepted a truncated configuration");
        } catch (org.json.JSONException expected) {
            check(sync(packet, previous.digest()) == ConfigSnapshot.ReadResult.UNCHANGED);
            verify(previous.enabledPoems(), size, count, true);
        }
    }

    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]); int size = Integer.parseInt(args[1]); String op = args[2];
        if (op.equals("prepare")) { prepare(dir, size); return; }
        int count = Integer.parseInt(Files.readString(dir.resolve("count")));
        Path backup = dir.resolve("poems.txt"), packet = dir.resolve("config.json");
        if (op.equals("verify-failure")) { verifyFailedRefresh(backup, packet, size, count); return; }
        ConfigSnapshot previous = op.equals("unchanged") ? sync(packet, null).snapshot() : null;
        var bean = ManagementFactory.getMemoryMXBean();
        System.gc();
        long base = bean.getHeapMemoryUsage().getUsed(); var peak = new AtomicLong(base);
        var stop = new AtomicBoolean();
        Runnable sample = () -> peak.accumulateAndGet(bean.getHeapMemoryUsage().getUsed(), Math::max);
        var sampler = Thread.ofPlatform().daemon().start(() -> {
            while (!stop.get()) { sample.run(); java.util.concurrent.locks.LockSupport.parkNanos(1_000_000); }
        });
        List<PoemItem> imported = null; ConfigSnapshot.ReadResult result = null;
        long start = System.nanoTime(), elapsed;
        try {
            if (op.equals("import")) imported = readFile(backup);
            else result = sync(packet, previous == null ? null : previous.digest());
            elapsed = System.nanoTime() - start;
        } finally { sample.run(); stop.set(true); sampler.join(); }
        if (imported != null) verify(imported, size, count, false);
        else {
            if (previous != null) check(result == ConfigSnapshot.ReadResult.UNCHANGED);
            var cfg = previous != null ? previous : result.snapshot();
            verify(PoemItem.listFromJson(cfg.config().poemsJson), size, count, false);
            verify(cfg.enabledPoems(), size, count, true);
        }
        Reference.reachabilityFence(previous);
        System.out.printf(Locale.ROOT, "%d,%d,%d,%d,%s,%.3f,%.2f,%.2f%n", size, count,
                Files.size(backup), Files.size(packet), op, elapsed / 1e6, (peak.get() - base) / (double) MIB, peak.get() / (double) MIB);
    }
}
