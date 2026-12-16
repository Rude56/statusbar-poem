package io.github.rude56.poemstatus;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Pattern;

public final class IconOcclusion {
    static final int MAX_ICONS = 128;
    static final String METHOD = "poem_report_status_icons";
    static final String ICONS = "icons";
    static final String COMPLETE = "complete";
    static final String VISITED_VIEWS = "visitedViews";
    static final String TRUNCATION_REASON = "truncationReason";
    /** 所有通知图标合并为一个分组开关，避免按应用/通知 ID 生成大量不稳定条目。 */
    static final String NOTIFICATION = "notification";
    private static final String UNSUPPORTED = "unsupported:";
    private static final Pattern KEY = Pattern.compile("[a-zA-Z0-9_.:-]{1,160}");

    /** 特殊键：扫描器、裁剪器与设置页共享，不要在多处写字面量。 */
    public static final String CLOCK = "clock";
    public static final String BATTERY = "battery";
    public static final String ISLAND = "island";
    public static final String LYRIC = "lyric";

    /**
     * 固定类型目录：设置页始终展示这些条目，不管当前状态栏上有没有出现。
     * 扫描到的额外类型再追加到后面并持久化保存。
     */
    static final List<String> CATALOG = List.of(
            CLOCK,
            BATTERY,
            ISLAND,
            LYRIC,
            "status:wifi",
            "status:mobile",
            "status:alarm_clock",
            "status:bluetooth",
            "status:airplane",
            "status:volume",
            "status:zen",
            "status:network_speed",
            "status:headset",
            "status:vpn",
            "status:hotspot",
            NOTIFICATION);

    private IconOcclusion() {}

    static boolean validKey(String key) {
        return key != null && KEY.matcher(key).matches();
    }

    public static boolean controllable(String key) {
        String group = groupKey(key);
        return validKey(group) && !group.startsWith(UNSUPPORTED);
    }

    public static boolean selected(String json, String key) {
        return selected(read(json), key);
    }

    /** One read-only settings snapshot for all rows, including newly discovered keys. */
    public static Predicate<String> selection(String json) {
        JSONObject choices = read(json);
        return key -> selected(choices, key);
    }

    static boolean selected(JSONObject choices, String key) {
        String group = groupKey(key);
        if (!controllable(group)) return false;
        return choices.optBoolean(group,
                group.startsWith("status:") || group.equals(NOTIFICATION));
    }

    public static String withChoice(String json, String key, boolean enabled) {
        String group = groupKey(key);
        if (!controllable(group)) return json;
        JSONObject choices = read(json);
        // 与默认值等价的条目直接删除：选择集只保留非默认选择，反复开关不会无限膨胀。
        boolean isDefault = group.startsWith("status:") || group.equals(NOTIFICATION);
        try {
            if (enabled == isDefault) {
                choices.remove(group);
            } else {
                choices.put(group, enabled);
            }
        } catch (JSONException ignored) {
            return json;
        }
        return choices.length() == 0 ? "" : choices.toString();
    }

    /** 把任意通知条目（含历史按应用/ID 的条目）统一映射到单一分组。 */
    static String groupKey(String key) {
        if (key == null) return "";
        if (key.equals(NOTIFICATION) || key.startsWith(NOTIFICATION + ":")) return NOTIFICATION;
        if (key.equals(UNSUPPORTED + "notification") || key.equals(UNSUPPORTED + "notifications")) {
            return NOTIFICATION;
        }
        return key;
    }

    /** 设置页实际展示的完整列表：固定目录 + 已保存类型 + 当前扫描到的类型。 */
    public static List<String> displayCatalog(String storedJson, List<String> live) {
        var out = new LinkedHashSet<String>();
        out.addAll(CATALOG);
        mergeInto(out, parseCatalog(storedJson));
        mergeInto(out, live);
        return controllableFirst(out);
    }

    /** 合并扫描结果并序列化保存；通知条目统一折叠成一个分组。 */
    public static String mergeCatalog(String storedJson, List<String> keys) {
        var set = new LinkedHashSet<String>();
        set.addAll(CATALOG);
        mergeInto(set, parseCatalog(storedJson));
        mergeInto(set, keys);
        var array = new org.json.JSONArray();
        int count = 0;
        for (String key : controllableFirst(set)) {
            if (count++ >= MAX_ICONS) break;
            array.put(key);
        }
        return array.toString();
    }

    private static List<String> controllableFirst(java.util.Collection<String> keys) {
        var ordered = new ArrayList<String>(keys.size());
        for (String key : keys) if (controllable(key)) ordered.add(key);
        for (String key : keys) if (!controllable(key)) ordered.add(key);
        return List.copyOf(ordered);
    }

    private static void mergeInto(java.util.Collection<String> target, List<String> keys) {
        if (keys == null) return;
        for (String key : keys) {
            String group = groupKey(key);
            if (!validKey(group)) continue;
            if (group.startsWith(UNSUPPORTED)) {
                String base = group.substring(UNSUPPORTED.length());
                // 已有可控的同名类型时，不再单独展示「无法单独遮挡」占位。
                if (target.contains(base) && controllable(base)) continue;
            }
            target.add(group);
        }
    }

    static List<String> parseCatalog(String json) {
        var keys = new ArrayList<String>();
        if (json == null || json.isEmpty()) return keys;
        try {
            Object value = new org.json.JSONTokener(json).nextValue();
            if (value instanceof org.json.JSONArray array) {
                for (int i = 0; i < array.length(); i++) {
                    String key = array.optString(i, null);
                    if (key != null) keys.add(key);
                }
            }
        } catch (JSONException ignored) {
        }
        return keys;
    }

    static JSONObject read(String json) {
        JSONObject parsed = tryRead(json);
        return parsed != null ? parsed : new JSONObject();
    }

    /**
     * 与 {@link #read(String)} 的区别：JSON 非空但解析失败时返回 {@code null}，
     * 让调用方区分「空配置」（回默认值）与「损坏配置」（保留上一次有效值），
     * 避免损坏的配置静默变成「状态图标全部默认被诗句盖住」。
     */
    static JSONObject tryRead(String json) {
        if (json != null && !json.isEmpty()) {
            try {
                return new JSONObject(json);
            } catch (JSONException ignored) {
                return null;
            }
        }
        return new JSONObject();
    }

    record CleanInventory(List<String> keys, boolean truncated) {}

    static List<String> cleanInventory(List<String> raw) {
        return cleanInventoryDetailed(raw).keys();
    }

    static CleanInventory cleanInventoryDetailed(List<String> raw) {
        var keys = new TreeSet<String>();
        if (raw != null) for (String key : raw) if (validKey(key)) keys.add(key);
        boolean truncated = keys.size() > MAX_ICONS;
        if (truncated) {
            // Keep the first MAX_ICONS in sorted order without Stream.toList (API 34 / desugaring).
            var capped = new TreeSet<String>();
            for (String key : keys) {
                if (capped.size() == MAX_ICONS) break;
                capped.add(key);
            }
            keys = capped;
        }
        return new CleanInventory(List.copyOf(keys), truncated);
    }

    static String unsupported(String key) {
        return UNSUPPORTED + key;
    }
}
