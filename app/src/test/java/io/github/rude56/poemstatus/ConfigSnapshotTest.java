package io.github.rude56.poemstatus;

import android.content.SharedPreferences;

import io.github.rude56.poemstatus.data.repository.SettingsRepositoryImpl;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class ConfigSnapshotTest {
    @Test
    public void snapshotDecodesFullLibraryLargerThanBinderLimit() throws Exception {
        PoemConfig config = new PoemConfig();
        config.enabled = true;
        config.poemsSeeded = true;
        config.configRevision = 8;
        var poems = new ArrayList<PoemItem>();
        for (int i = 0; i < 1000; i++) {
            poems.add(new PoemItem("", i + " → " + "雪".repeat(440), i != 0));
        }
        config.poemsJson = PoemItem.listToJson(poems);
        byte[] bytes = ConfigCodec.encode(config).getBytes(StandardCharsets.UTF_8);
        assertTrue(bytes.length > 1_048_576);
        var read = ConfigSnapshot.read(new ByteArrayInputStream(bytes), null).snapshot();
        assertTrue(read.config().enabled);
        assertEquals(8, read.config().configRevision);
        assertEquals(999, read.enabledPoems().size());
        assertEquals(poems.get(999).text, read.enabledPoems().get(998).text);
        assertSame(ConfigSnapshot.ReadResult.UNCHANGED,
                ConfigSnapshot.read(new ByteArrayInputStream(bytes), read.digest()));
    }

    @Test
    public void matchingDigestSkipsParsingButDoesNotTreatDifferentBytesAsUnchanged() throws Exception {
        byte[] unparsable = "not JSON".getBytes(StandardCharsets.UTF_8);
        byte[] knownDigest = java.security.MessageDigest.getInstance("SHA-256").digest(unparsable);
        assertSame(ConfigSnapshot.ReadResult.UNCHANGED,
                ConfigSnapshot.read(new ByteArrayInputStream(unparsable), knownDigest));
        assertThrows(org.json.JSONException.class, () -> ConfigSnapshot.read(
                new ByteArrayInputStream(unparsable), new byte[32]));
    }

    @Test
    public void incompleteOrCorruptSnapshotsAreNotValidConfigurations() {
        for (String json : List.of("{}", "{\"enabled\":true", "not JSON")) {
            assertThrows(org.json.JSONException.class, () -> ConfigSnapshot.read(
                    new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), null));
        }
        PoemConfig config = new PoemConfig();
        config.poemsSeeded = true;
        config.poemsJson = "[invalid";
        assertThrows(org.json.JSONException.class, () -> ConfigSnapshot.read(
                new ByteArrayInputStream(ConfigCodec.encode(config).getBytes(StandardCharsets.UTF_8)), null));
    }

    @Test
    public void seedingOnlyWritesMissingKeysAndKeepsExplicitEmptyLibrary() {
        Map<String, Object> values = new HashMap<>();
        values.put(ConfigKeys.POEMS_JSON, "[]");
        values.put(ConfigKeys.WHITELIST, "example.custom");
        values.put(ConfigKeys.HOLES_JSON, "[{\"l\":12,\"r\":34,\"m\":\"tunnel\",\"s\":1}]");
        var saves = new AtomicInteger();
        var prefs = preferences(values, saves);
        PoemConfig loaded = ConfigStore.load(prefs);
        assertEquals("[]", loaded.poemsJson);
        assertEquals(List.of("example.custom"), loaded.whitelist);
        assertEquals(1, saves.get());
        assertEquals(1, loaded.holes().size());
        assertEquals(HoleRects.Mode.TUNNEL, loaded.holes().get(0).mode);
        assertEquals(loaded.holes().get(0).slot, HoleRects.parse(HoleRects.encode(loaded.holes())).get(0).slot);
        ConfigStore.load(prefs);
        assertEquals(1, saves.get());
    }

    @Test
    public void initializingOnlyTheLibraryDoesNotReseedAnExistingEmptyWhitelist() {
        Map<String, Object> values = new HashMap<>();
        values.put(ConfigKeys.WHITELIST, "");
        values.put(ConfigKeys.WHITELIST_SEEDED, true);
        var saves = new AtomicInteger();
        PoemConfig loaded = ConfigStore.load(preferences(values, saves));
        assertTrue(loaded.whitelist.isEmpty());
        assertEquals(PoemLibrary.BUILTIN_COUNT, PoemItem.listFromJson(loaded.poemsJson).size());
        assertEquals(1, saves.get());
    }

    @Test
    public void firstLoadPersistsTheNewInstallDefaultsWithoutChangingRuntimeSafetyDefaults() {
        Map<String, Object> values = new HashMap<>();
        var saves = new AtomicInteger();
        var prefs = preferences(values, saves);
        PoemConfig loaded = ConfigStore.load(prefs);
        assertFalse(new PoemConfig().enabled);
        assertTrue(loaded.enabled);
        assertTrue(loaded.bobEnabled);
        assertTrue(loaded.lockscreenPause);
        assertTrue(loaded.landscapePause);
        assertFalse(loaded.debugLog);
        assertEquals(120, loaded.speedPx);
        assertEquals(10, loaded.clockSeconds);
        assertEquals(PoemLibrary.ORDER_SEQUENTIAL, loaded.orderMode);
        assertEquals(List.of("org.lsposed.manager"), loaded.whitelist);
        assertEquals("", loaded.holesJson);
        assertEquals(PoemLibrary.BUILTIN_COUNT, PoemItem.listFromJson(loaded.poemsJson).size());
        for (String key : ConfigKeys.ALL) assertTrue(key, values.containsKey(key));

        values.put(ConfigKeys.ENABLED, false);
        values.put(ConfigKeys.CLOCK_SECONDS, 0);
        values.put(ConfigKeys.BOB_ENABLED, false);
        values.put(ConfigKeys.WHITELIST, "");
        loaded = ConfigStore.load(prefs);
        assertFalse(loaded.enabled);
        assertFalse(loaded.bobEnabled);
        assertEquals(0, loaded.clockSeconds);
        assertTrue(loaded.whitelist.isEmpty());
        assertEquals(1, saves.get());
    }

    @Test
    public void upgradedInstallPinsPreviouslyImplicitSettingsWithoutReplacingUserData() {
        Map<String, Object> values = new HashMap<>();
        values.put(ConfigKeys.POEMS_SEEDED, true);
        values.put(ConfigKeys.WHITELIST_SEEDED, true);
        values.put(ConfigKeys.POEMS_JSON, "[]");
        values.put(ConfigKeys.WHITELIST, "example.custom;example.other");
        values.put(ConfigKeys.CLOCK_SECONDS, 0);
        var prefs = preferences(values, new AtomicInteger());
        PoemConfig loaded = ConfigStore.load(prefs);
        assertFalse(loaded.enabled);
        assertFalse(loaded.bobEnabled);
        assertEquals(0, loaded.clockSeconds);
        assertEquals("[]", loaded.poemsJson);
        assertEquals(List.of("example.custom", "example.other"), loaded.whitelist);
        assertEquals("example.custom;example.other", values.get(ConfigKeys.WHITELIST));
        assertEquals(Boolean.FALSE, values.get(ConfigKeys.NEW_INSTALL_DEFAULTS));
        assertEquals(Boolean.FALSE, values.get(ConfigKeys.ENABLED));
        assertEquals(Boolean.FALSE, values.get(ConfigKeys.BOB_ENABLED));
    }

    @Test
    public void appearanceDefaultsAreFilledOnceAndRespectPreviousInstallations() {
        Map<String, Object> fresh = new HashMap<>();
        var freshSaves = new AtomicInteger();
        var freshPrefs = preferences(fresh, freshSaves);
        SettingsRepositoryImpl.Companion.initialize(freshPrefs, true);
        assertEquals("miuix", fresh.get("ui_mode"));
        assertEquals(0, fresh.get("color_mode"));
        assertEquals(true, fresh.get("miuix_monet"));
        assertEquals(1.0f, fresh.get("page_scale"));
        fresh.put("miuix_monet", false);
        SettingsRepositoryImpl.Companion.initialize(freshPrefs, true);
        assertEquals(false, fresh.get("miuix_monet"));
        assertEquals(1, freshSaves.get());

        Map<String, Object> existing = new HashMap<>();
        existing.put("ui_mode", "material");
        existing.put("color_mode", 2);
        existing.put("enable_blur", false);
        SettingsRepositoryImpl.Companion.initialize(preferences(existing, new AtomicInteger()), false);
        assertEquals("material", existing.get("ui_mode"));
        assertEquals(2, existing.get("color_mode"));
        assertEquals(false, existing.get("enable_blur"));
        assertEquals(false, existing.get("miuix_monet"));
    }

    @Test
    public void onlyAnExplicitEmptyArrayClearsAnInitializedLibrary() throws Exception {
        PoemConfig cfg = new PoemConfig();
        cfg.poemsSeeded = true;
        cfg.poemsJson = PoemItem.listToJson(List.of(new PoemItem("a", "Moon", true)));
        var packet = new org.json.JSONObject(ConfigCodec.encode(cfg));
        var good = ConfigSnapshot.read(bytes(packet), null).snapshot();
        assertEquals(1, good.enabledPoems().size());
        packet.remove(ConfigKeys.POEMS_JSON);
        assertThrows(org.json.JSONException.class, () -> ConfigSnapshot.read(bytes(packet), good.digest()));
        for (Object invalid : List.of("", "  ", "[] trailing", "[null]", "[{}]", "[{\"text\":3}]",
                "[{\"text\":\"ok\"},null]", org.json.JSONObject.NULL, new org.json.JSONArray())) {
            packet.put(ConfigKeys.POEMS_JSON, invalid);
            assertThrows(org.json.JSONException.class, () -> ConfigSnapshot.read(bytes(packet), good.digest()));
        }
        packet.put(ConfigKeys.POEMS_JSON, "[]");
        assertTrue(ConfigSnapshot.read(bytes(packet), good.digest()).snapshot().enabledPoems().isEmpty());
    }

    /** 非字符串的 iconOcclusion 必须在快照层显式拒绝（两套 org.json 对 getString 行为不一致，instanceof 两端一致）。 */
    @Test
    public void nonStringIconOcclusionIsRejectedAtTheSnapshotLayer() throws Exception {
        PoemConfig cfg = new PoemConfig();
        cfg.poemsSeeded = true;
        cfg.poemsJson = "[]";
        cfg.iconOcclusion = IconOcclusion.withChoice("", "status:wifi", false);
        var packet = new org.json.JSONObject(ConfigCodec.encode(cfg));
        var good = ConfigSnapshot.read(bytes(packet), null).snapshot();
        assertEquals(cfg.iconOcclusion, good.config().iconOcclusion);
        for (Object invalid : List.of(new org.json.JSONObject("{\"a\":1}"),
                new org.json.JSONArray(), 3, true, org.json.JSONObject.NULL)) {
            packet.put(ConfigKeys.ICON_OCCLUSION, invalid);
            assertThrows(org.json.JSONException.class,
                    () -> ConfigSnapshot.read(bytes(packet), good.digest()));
        }
        packet.put(ConfigKeys.ICON_OCCLUSION, "");
        assertEquals("", ConfigSnapshot.read(bytes(packet), good.digest()).snapshot().config().iconOcclusion);
    }

    private static ByteArrayInputStream bytes(org.json.JSONObject packet) {
        return new ByteArrayInputStream(packet.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static SharedPreferences preferences(Map<String, Object> values, AtomicInteger saves) {
        return (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getAll" -> Map.copyOf(values);
                    case "edit" -> Proxy.newProxyInstance(SharedPreferences.Editor.class.getClassLoader(),
                            new Class<?>[]{SharedPreferences.Editor.class}, (editor, action, parameters) -> {
                                return switch (action.getName()) {
                                    case "putBoolean", "putString", "putInt", "putLong", "putFloat" -> {
                                        values.put((String) parameters[0], parameters[1]);
                                        yield editor;
                                    }
                                    case "apply" -> { saves.incrementAndGet(); yield null; }
                                    default -> throw new UnsupportedOperationException(action.getName());
                                };
                            });
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
