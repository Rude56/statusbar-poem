package io.github.rude56.poemstatus;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public final class ConfigCodec {
    private ConfigCodec() {
    }
    public static String encode(PoemConfig c) {
        PoemConfig cfg = c == null ? new PoemConfig() : c.normalized();
        JSONObject o = new JSONObject();
        try {
            o.put(ConfigKeys.ENABLED, cfg.enabled);
            o.put(ConfigKeys.SPEED_PX, cfg.speedPx);
            o.put(ConfigKeys.CLOCK_SECONDS, cfg.clockSeconds);
            o.put(ConfigKeys.BOB_ENABLED, cfg.bobEnabled);
            o.put(ConfigKeys.LANDSCAPE_PAUSE, cfg.landscapePause);
            o.put(ConfigKeys.LOCKSCREEN_PAUSE, cfg.lockscreenPause);
            o.put(ConfigKeys.ORDER_MODE, cfg.orderMode);
            JSONArray wl = new JSONArray();
            for (String p : cfg.whitelist) {
                if (p != null && !p.trim().isEmpty()) {
                    wl.put(p.trim());
                }
            }
            o.put(ConfigKeys.WHITELIST, wl);
            o.put(ConfigKeys.POEMS_JSON, cfg.poemsJson == null ? "" : cfg.poemsJson);
            o.put(ConfigKeys.POEMS_SEEDED, cfg.poemsSeeded);
            o.put(ConfigKeys.WHITELIST_SEEDED, cfg.whitelistSeeded);
            o.put(ConfigKeys.HOLES_JSON, cfg.holesJson == null ? "" : cfg.holesJson);
            o.put(ConfigKeys.ICON_OCCLUSION, cfg.iconOcclusion);
            o.put(ConfigKeys.CONFIG_REVISION, cfg.configRevision);
            o.put(ConfigKeys.DEBUG_LOG, cfg.debugLog);
            o.put(ConfigKeys.DEBUG_SESSION, cfg.debugSession);
        } catch (Throwable ignored) {

        }
        return o.toString();
    }

    public static PoemConfig decode(String json) {
        PoemConfig c = new PoemConfig();
        if (json == null || json.trim().isEmpty()) {
            return c.normalized();
        }
        JSONObject o;
        try {
            o = new JSONObject(json);
        } catch (Throwable t) {
            return c.normalized();
        }
        return decodeObject(o);
    }

    static PoemConfig decodeObject(JSONObject o) {
        PoemConfig c = new PoemConfig();
        c.enabled = o.optBoolean(ConfigKeys.ENABLED, c.enabled);
        c.speedPx = o.optInt(ConfigKeys.SPEED_PX, c.speedPx);
        c.clockSeconds = o.optInt(ConfigKeys.CLOCK_SECONDS, c.clockSeconds);
        c.bobEnabled = o.optBoolean(ConfigKeys.BOB_ENABLED, c.bobEnabled);
        c.landscapePause = o.optBoolean(ConfigKeys.LANDSCAPE_PAUSE, c.landscapePause);
        c.lockscreenPause = o.optBoolean(ConfigKeys.LOCKSCREEN_PAUSE, c.lockscreenPause);
        c.orderMode = o.optString(ConfigKeys.ORDER_MODE, c.orderMode);
        List<String> wl = new ArrayList<>();
        JSONArray arr = o.optJSONArray(ConfigKeys.WHITELIST);
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String p = arr.optString(i, "").trim();
                if (!p.isEmpty()) {
                    wl.add(p);
                }
            }
        }
        c.whitelist = wl;
        c.poemsJson = o.optString(ConfigKeys.POEMS_JSON, "");
        c.poemsSeeded = o.optBoolean(ConfigKeys.POEMS_SEEDED, false);
        c.whitelistSeeded = o.optBoolean(ConfigKeys.WHITELIST_SEEDED, false);
        c.holesJson = o.optString(ConfigKeys.HOLES_JSON, "");
        // 非字符串（对象/数组/数字）一律回退空串：org.json 的 optString 会把任意值
        // toString 后塞进来，那样畸形数据会被当成「合法选择集」解析，语义不可控。
        c.iconOcclusion = o.opt(ConfigKeys.ICON_OCCLUSION) instanceof String
                ? o.optString(ConfigKeys.ICON_OCCLUSION, "") : "";
        c.configRevision = o.optLong(ConfigKeys.CONFIG_REVISION, 0L);
        c.debugLog = o.optBoolean(ConfigKeys.DEBUG_LOG, c.debugLog);
        c.debugSession = o.optString(ConfigKeys.DEBUG_SESSION, "");
        return c.normalized();
    }

    public static String whitelistToText(List<String> list) {
        StringBuilder sb = new StringBuilder();
        if (list != null) {
            for (String p : list) {
                if (p == null || p.trim().isEmpty()) {
                    continue;
                }
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(p.trim());
            }
        }
        return sb.toString();
    }

    public static List<String> parseWhitelist(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        for (String part : text.split("[,;\\s]+")) {
            String p = part.trim();
            if (!p.isEmpty() && !out.contains(p)) {
                out.add(p);
            }
        }
        return out;
    }
}
