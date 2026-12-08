package io.github.rude56.poemstatus;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.List;
import java.util.Map;

public final class ConfigStore {
    private ConfigStore() {
    }
    /** 已扫描到的图标类型目录，独立存放，避免因扫描而刷新配置版本。 */
    private static final String ICON_CATALOG = "iconCatalog";

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(ConfigKeys.PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static String readIconCatalog(Context ctx) {
        return prefs(ctx).getString(ICON_CATALOG, "");
    }

    public static void saveIconCatalog(Context ctx, String json) {
        if (json == null) {
            return;
        }
        prefs(ctx).edit().putString(ICON_CATALOG, json).apply();
    }

    /** 读→合并→保存在同一锁内：Provider（Binder 线程）与设置页（主线程）各自读改写会互相覆盖丢条目。 */
    public static synchronized String mergeIconCatalog(Context ctx, List<String> keys) {
        String current = readIconCatalog(ctx);
        String merged = IconOcclusion.mergeCatalog(current, keys);
        if (!merged.equals(current)) {
            saveIconCatalog(ctx, merged);
        }
        return merged;
    }

    public static PoemConfig load(Context ctx) {
        return load(prefs(ctx));
    }

    public static synchronized boolean usesNewInstallDefaults(Context ctx) {
        return usesNewInstallDefaults(prefs(ctx).getAll());
    }

    private static boolean usesNewInstallDefaults(Map<String, ?> saved) {
        return value(saved, ConfigKeys.NEW_INSTALL_DEFAULTS, saved.isEmpty());
    }

    static synchronized PoemConfig load(SharedPreferences sp) {
        Map<String, ?> saved = sp.getAll();
        boolean initialize = !saved.containsKey(ConfigKeys.NEW_INSTALL_DEFAULTS);
        boolean newInstall = usesNewInstallDefaults(saved);
        PoemConfig c = new PoemConfig();
        c.enabled = value(saved, ConfigKeys.ENABLED, initialize && newInstall);
        c.speedPx = value(saved, ConfigKeys.SPEED_PX, c.speedPx);
        c.clockSeconds = value(saved, ConfigKeys.CLOCK_SECONDS, c.clockSeconds);
        c.bobEnabled = value(saved, ConfigKeys.BOB_ENABLED, initialize && newInstall);
        c.landscapePause = value(saved, ConfigKeys.LANDSCAPE_PAUSE, c.landscapePause);
        c.lockscreenPause = value(saved, ConfigKeys.LOCKSCREEN_PAUSE, c.lockscreenPause);
        c.orderMode = value(saved, ConfigKeys.ORDER_MODE, c.orderMode);
        c.poemsJson = value(saved, ConfigKeys.POEMS_JSON, "");
        c.holesJson = value(saved, ConfigKeys.HOLES_JSON, "");
        c.iconOcclusion = value(saved, ConfigKeys.ICON_OCCLUSION, "");
        c.configRevision = value(saved, ConfigKeys.CONFIG_REVISION, 0L);
        c.debugSession = value(saved, ConfigKeys.DEBUG_SESSION, "");
        if (!DebugLogStore.isSessionId(c.debugSession)) c.debugSession = "";
        c.debugLog = !c.debugSession.isEmpty() && value(saved, ConfigKeys.DEBUG_LOG, c.debugLog);
        c.whitelist = ConfigCodec.parseWhitelist(value(saved, ConfigKeys.WHITELIST, ""));

        if (initialize && !saved.containsKey(ConfigKeys.POEMS_JSON)
                && !value(saved, ConfigKeys.POEMS_SEEDED, false)) {
            c.poemsJson = PoemLibrary.defaultsJson();
        }
        if (initialize && !saved.containsKey(ConfigKeys.WHITELIST)
                && !value(saved, ConfigKeys.WHITELIST_SEEDED, false)) {
            c.whitelist = newInstall ? List.of("org.lsposed.manager")
                    : List.of("me.weishu.kernelsu", "org.lsposed.manager");
        }
        c.poemsSeeded = true;
        c.whitelistSeeded = true;
        c.normalized();
        if (initialize) {
            // Persist even untouched defaults so later app updates cannot change them.
            SharedPreferences.Editor editor = sp.edit();
            writeConfig(editor, c, saved);
            editor.putBoolean(ConfigKeys.NEW_INSTALL_DEFAULTS, newInstall).apply();
        }
        return c;
    }

    @SuppressWarnings("unchecked")
    private static <T> T value(Map<String, ?> saved, String key, T fallback) {
        Object value = saved.get(key);
        return fallback.getClass().isInstance(value) ? (T) value : fallback;
    }

    public static synchronized void save(Context ctx, PoemConfig c, boolean bumpRevision) {
        if (c == null) {
            return;
        }
        c.normalized();
        SharedPreferences sp = prefs(ctx);
        if (bumpRevision) {
            c.configRevision = Math.max(c.configRevision, sp.getLong(ConfigKeys.CONFIG_REVISION, 0L)) + 1L;
        }
        SharedPreferences.Editor editor = sp.edit();
        writeConfig(editor, c, Map.of());
        editor.apply();
    }

    private static void writeConfig(SharedPreferences.Editor editor, PoemConfig c, Map<String, ?> keep) {
        writeValue(editor, keep, ConfigKeys.ENABLED, c.enabled);
        writeValue(editor, keep, ConfigKeys.SPEED_PX, c.speedPx);
        writeValue(editor, keep, ConfigKeys.CLOCK_SECONDS, c.clockSeconds);
        writeValue(editor, keep, ConfigKeys.BOB_ENABLED, c.bobEnabled);
        writeValue(editor, keep, ConfigKeys.LANDSCAPE_PAUSE, c.landscapePause);
        writeValue(editor, keep, ConfigKeys.LOCKSCREEN_PAUSE, c.lockscreenPause);
        writeValue(editor, keep, ConfigKeys.ORDER_MODE, c.orderMode);
        writeValue(editor, keep, ConfigKeys.WHITELIST, ConfigCodec.whitelistToText(c.whitelist));
        editor.putBoolean(ConfigKeys.WHITELIST_SEEDED, c.whitelistSeeded);
        writeValue(editor, keep, ConfigKeys.POEMS_JSON, c.poemsJson);
        editor.putBoolean(ConfigKeys.POEMS_SEEDED, c.poemsSeeded);
        writeValue(editor, keep, ConfigKeys.HOLES_JSON, c.holesJson);
        writeValue(editor, keep, ConfigKeys.ICON_OCCLUSION, c.iconOcclusion);
        writeValue(editor, keep, ConfigKeys.CONFIG_REVISION, c.configRevision);
        writeValue(editor, keep, ConfigKeys.DEBUG_LOG, c.debugLog);
        writeValue(editor, keep, ConfigKeys.DEBUG_SESSION, c.debugSession);
    }

    private static void writeValue(SharedPreferences.Editor editor, Map<String, ?> keep, String key, Object value) {
        if (keep.containsKey(key)) {
            return;
        }
        if (value instanceof Boolean flag) {
            editor.putBoolean(key, flag);
        } else if (value instanceof Integer number) {
            editor.putInt(key, number);
        } else if (value instanceof Long number) {
            editor.putLong(key, number);
        } else if (value instanceof String text) {
            editor.putString(key, text);
        } else {
            throw new IllegalArgumentException("Unsupported preference: " + key);
        }
    }

    public static String readJson(Context ctx) {
        PoemConfig current = load(ctx);
        // Only the live snapshot is filtered; never rewrite the saved selection.
        current.whitelist = PauseAppInventory.effective(ctx, current.whitelist);
        return ConfigCodec.encode(current);
    }

    public static String dump(Context ctx) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, ?> e : prefs(ctx).getAll().entrySet()) {
            sb.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        }
        return sb.toString();
    }

    public static void notifyConfigChanged(Context ctx) {
        try {
            ctx.getContentResolver().notifyChange(
                    android.net.Uri.parse("content://" + FeatureAudit.PROVIDER_AUTHORITY + "/config"), null);
        } catch (Throwable ignored) {

        }
    }

    public static List<String> whitelist(Context ctx) {
        String raw = prefs(ctx).getString(ConfigKeys.WHITELIST, "");
        return ConfigCodec.parseWhitelist(raw);
    }
}
