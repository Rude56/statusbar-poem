package io.github.rude56.poemstatus;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

public final class PoemLibrary {
    public static final String ORDER_SEQUENTIAL = "sequential";
    public static final String ORDER_RANDOM = "random";
    private static final String[] BUILTIN = {
            "长风破浪会有时，直挂云帆济沧海。",
            "欲穷千里目，更上一层楼。",
            "会当凌绝顶，一览众山小。",
            "黑发不知勤学早，白首方悔读书迟。",
            "沉舟侧畔千帆过，病树前头万木春。",
            "千磨万击还坚劲，任尔东西南北风。",
    };

    public static final int BUILTIN_COUNT = BUILTIN.length;

    private PoemLibrary() {
    }

    public static List<PoemItem> defaults() {
        List<PoemItem> out = new ArrayList<>(BUILTIN_COUNT);
        for (String row : BUILTIN) {
            out.add(new PoemItem("", row, true));
        }
        return out;
    }

    public static String defaultsJson() {
        return PoemItem.listToJson(defaults());
    }

    public static String resolveInitial(boolean seeded, String stored) {
        if (seeded) {
            return stored == null ? "[]" : stored;
        }
        return defaultsJson();
    }
    public static List<PoemItem> load(boolean seeded, String json) {
        return dedupeById(PoemItem.listFromJson(resolveInitial(seeded, json)));
    }

    /** IDs are list keys; retain the first record if storage contains the same ID twice. */
    public static List<PoemItem> dedupeById(List<PoemItem> items) {
        if (items == null || items.isEmpty()) {
            return items;
        }
        List<PoemItem> out = new ArrayList<>(items.size());
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (PoemItem p : items) {
            if (p != null && seen.add(p.id)) {
                out.add(p);
            }
        }
        return out;
    }
    public static List<PoemItem> enabledOnly(List<PoemItem> items) {
        List<PoemItem> out = new ArrayList<>();
        if (items != null) {
            for (PoemItem p : items) {
                if (p != null && p.enabled && !p.text.isEmpty()) {
                    out.add(p);
                }
            }
        }
        return out;
    }

    static String normalizedBody(String text) {
        return text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n').trim();
    }

    static PoemItem withUniqueId(PoemItem poem, Set<String> reserved) {
        if (reserved.add(poem.id)) return poem;
        String id;
        do {
            id = UUID.randomUUID().toString();
        } while (!reserved.add(id));
        return new PoemItem(id, poem.text, poem.enabled);
    }

    public static List<PoemItem> replaceFromBatch(List<PoemItem> existing, List<PoemItem> rows) {
        var byBody = new HashMap<String, ArrayDeque<PoemItem>>();
        Set<String> reserved = idSet(existing);
        for (PoemItem poem : existing) {
            byBody.computeIfAbsent(normalizedBody(poem.text), key -> new ArrayDeque<>()).add(poem);
        }
        Set<String> usedBodies = new HashSet<>();
        List<PoemItem> out = new ArrayList<>(rows.size());
        for (PoemItem row : rows) {
            String body = normalizedBody(row.text);
            ArrayDeque<PoemItem> old = byBody.get(body);
            boolean firstOfBody = usedBodies.add(body);
            if (old != null && !old.isEmpty()) {
                PoemItem prior = old.remove();
                out.add(prior.text.equals(row.text) ? prior.withEnabled(row.enabled)
                        : new PoemItem(prior.id, row.text, row.enabled));
            } else if (firstOfBody) {
                out.add(withUniqueId(row, reserved));
            }
        }
        return out;
    }

    public static boolean isDuplicate(List<PoemItem> list, String text, String exceptId) {
        String normalized = normalizedBody(text);
        if (list == null) {
            return false;
        }
        for (PoemItem p : list) {
            if (p != null && !p.id.equals(exceptId) && normalized.equals(normalizedBody(p.text))) {
                return true;
            }
        }
        return false;
    }

    public static PoemItem add(List<PoemItem> list, String text) {
        String t = text == null ? "" : text.trim();
        if (t.isBlank() || list == null) {
            return null;
        }
        if (isDuplicate(list, t, null)) {
            return null;
        }
        PoemItem p = withUniqueId(new PoemItem("", t, true), idSet(list));
        list.add(p);
        return p;
    }

    public static boolean edit(List<PoemItem> list, String id, String text) {
        String t = text == null ? "" : text.trim();
        if (t.isBlank() || list == null) {
            return false;
        }
        for (int i = 0; i < list.size(); i++) {
            PoemItem p = list.get(i);
            if (p.id.equals(id)) {
                if (!normalizedBody(p.text).equals(normalizedBody(t)) && isDuplicate(list, t, id)) {
                    return false;
                }
                list.set(i, new PoemItem(p.id, t, p.enabled));
                return true;
            }
        }
        return false;
    }

    public static boolean remove(List<PoemItem> list, String id) {
        if (list == null) {
            return false;
        }
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(id)) {
                list.remove(i);
                return true;
            }
        }
        return false;
    }

    public static boolean moveUp(List<PoemItem> list, String id) {
        int i = indexOf(list, id);
        if (i <= 0) {
            return false;
        }
        Collections.swap(list, i, i - 1);
        return true;
    }

    public static boolean moveDown(List<PoemItem> list, String id) {
        int i = indexOf(list, id);
        if (i < 0 || i >= list.size() - 1) {
            return false;
        }
        Collections.swap(list, i, i + 1);
        return true;
    }

    public static int indexOf(List<PoemItem> list, String id) {
        if (list == null) {
            return -1;
        }
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(id)) {
                return i;
            }
        }
        return -1;
    }

    public static boolean moveAmongVisible(List<PoemItem> list, String id,
                                           Set<String> visible, int step) {
        if (list == null || id == null || visible == null || step == 0) {
            return false;
        }
        int from = indexOf(list, id);
        if (from < 0) {
            return false;
        }
        int to = from + step;

        while (to >= 0 && to < list.size() && !visible.contains(list.get(to).id)) {
            to += step;
        }
        if (to < 0 || to >= list.size()) {
            return false;
        }
        Collections.swap(list, from, to);
        return true;
    }
    public static Set<String> idSet(List<PoemItem> list) {
        Set<String> out = new HashSet<>();
        if (list != null) {
            for (PoemItem p : list) {
                if (p != null) {
                    out.add(p.id);
                }
            }
        }
        return out;
    }
    public static String normalizeOrder(String mode) {
        String m = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        return ORDER_RANDOM.equals(m) ? ORDER_RANDOM : ORDER_SEQUENTIAL;
    }

    public static final class Playback {
        private final List<PoemItem> source;
        private final String mode;
        private final Random random;
        private int cursor = -1;
        private int lastRandom = -1;

        public Playback(List<PoemItem> source, String mode, long seed) {
            this.source = source == null ? Collections.<PoemItem>emptyList() : source;
            this.mode = normalizeOrder(mode);
            this.random = new Random(seed);
        }

        public String mode() {
            return mode;
        }

        public int size() {
            return source.size();
        }

        public int cursor() {
            return cursor;
        }

        void anchor(String id) {
            cursor = indexOf(source, id);
            lastRandom = cursor;
        }

        public PoemItem next() {
            if (source.isEmpty()) {
                return null;
            }
            if (ORDER_RANDOM.equals(mode)) {
                if (source.size() == 1) {
                    cursor = 0;
                    return source.get(0);
                }
                int pick;
                do {
                    pick = random.nextInt(source.size());
                } while (pick == lastRandom);
                lastRandom = pick;
                cursor = pick;
                return source.get(pick);
            }
            cursor = (cursor + 1) % source.size();
            return source.get(cursor);
        }
    }
}
