package io.github.rude56.poemstatus;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.*;

public class IconOcclusionTest {
    @Test public void oldSnapshotsKeepTimeAndBatteryAndDefaultToClippingStatusIcons() throws Exception {
        var old = new JSONObject(ConfigCodec.encode(new PoemConfig()));
        old.remove(ConfigKeys.ICON_OCCLUSION);
        var input = new ByteArrayInputStream(old.toString().getBytes(StandardCharsets.UTF_8));
        var config = ConfigSnapshot.read(input, null).snapshot().config();
        assertFalse(IconOcclusion.selected(config.iconOcclusion, "clock"));
        assertFalse(IconOcclusion.selected(config.iconOcclusion, "battery"));
        assertTrue(IconOcclusion.selected(config.iconOcclusion, "status:wifi"));
    }

    @Test public void rowSelectionSharesOneSnapshotAndTracksChangesAndRecovery() {
        String edited = IconOcclusion.withChoice("", "notification:com.a", false);
        edited = IconOcclusion.withChoice(edited, "battery", true);
        var selection = IconOcclusion.selection(edited);
        for (String key : List.of("notification:com.b", "battery", "status:new", "unsupported:compose", "clock")) {
            assertEquals(key, IconOcclusion.selected(edited, key), selection.test(key));
        }
        var restored = IconOcclusion.selection(IconOcclusion.withChoice(edited, "battery", false));
        assertTrue(selection.test("battery"));
        assertFalse(restored.test("battery"));
        assertFalse(restored.test("notification"));
        assertTrue(IconOcclusion.selection("malformed").test("notification"));
        assertFalse(IconOcclusion.selection(edited).test("notification"));
    }

    @Test public void independentChoicesSurviveTheConfigRoundTrip() {
        var config = new PoemConfig();
        config.iconOcclusion = IconOcclusion.withChoice("", "status:wifi", false);
        config.iconOcclusion = IconOcclusion.withChoice(config.iconOcclusion, "battery", true);
        var result = ConfigCodec.decode(ConfigCodec.encode(config)).iconOcclusion;
        assertFalse(IconOcclusion.selected(result, "status:wifi"));
        assertTrue(IconOcclusion.selected(result, "battery"));
        assertFalse(IconOcclusion.selected(result, "clock"));
        assertTrue(IconOcclusion.selected(result, "status:bluetooth"));
    }

    @Test public void explicitOffIsNotTheLegacyDefaultAndUnsupportedIsNeverSelected() {
        String off = IconOcclusion.withChoice("", "status:wifi", false);
        assertFalse(IconOcclusion.selected(off, "status:wifi"));
        // 纯函数层的兜底：无法解析时按默认值回答。系统层不允许把损坏配置喂到这里，
        // 调用方必须用 tryRead() 区分「空配置」与「损坏配置」并保留上次有效值（见 applyConfig）。
        assertTrue(IconOcclusion.selected("malformed", "status:wifi"));
        assertFalse(IconOcclusion.selected("{\"unsupported:compose\":true}", "unsupported:compose"));
        assertEquals(off, IconOcclusion.withChoice(off, "unsupported:compose", true));
    }

    /** tryRead 必须区分空配置（空对象）与损坏配置（null），损坏时调用方保留上次有效值。 */
    @Test public void tryReadSeparatesEmptyConfigFromCorruptConfig() {
        assertEquals(0, IconOcclusion.tryRead("").length());
        assertNull(IconOcclusion.tryRead("malformed"));
        assertNull(IconOcclusion.tryRead("{\"status:wifi\":"));
        assertEquals(1, IconOcclusion.tryRead("{\"status:wifi\":false}").length());
        // null 输入按空配置处理，不算损坏。
        assertEquals(0, IconOcclusion.tryRead(null).length());
    }

    @Test public void inventoryIncludesDistinctStableKeysOnly() {
        assertEquals(List.of("battery", "notification:com.example", "status:wifi", "unsupported:compose"),
                IconOcclusion.cleanInventory(List.of("status:wifi", "battery", "battery", "invalid key",
                        "notification:com.example", "unsupported:compose")));
    }

    @Test public void inventoryCleaningReportsOnlyRealOutputTruncation() {
        var exact = new java.util.ArrayList<String>();
        for (int i = 0; i < IconOcclusion.MAX_ICONS; i++) exact.add("status:icon" + i);
        var complete = IconOcclusion.cleanInventoryDetailed(exact);
        assertFalse(complete.truncated());
        assertEquals(IconOcclusion.MAX_ICONS, complete.keys().size());

        exact.add("status:overflow");
        var partial = IconOcclusion.cleanInventoryDetailed(exact);
        assertTrue(partial.truncated());
        assertEquals(IconOcclusion.MAX_ICONS, partial.keys().size());
        assertFalse(partial.keys().contains("status:overflow"));
    }

    @Test public void catalogAlwaysShowsEveryTypeIncludingBatteryAndIsland() {
        var keys = IconOcclusion.displayCatalog("", List.of("status:android", "notification:com.example"));
        assertTrue(keys.contains("clock"));
        assertTrue(keys.contains("battery"));
        assertTrue(keys.contains("island"));
        assertTrue(keys.contains("lyric"));
        assertTrue(keys.contains("status:wifi"));
        assertTrue(keys.contains("notification"));
        assertTrue(keys.contains("status:android"));
        assertFalse("通知不能按应用拆开", keys.contains("notification:com.example"));
        assertTrue(IconOcclusion.controllable("island"));
        assertTrue(IconOcclusion.controllable("lyric"));
        assertFalse(IconOcclusion.selected("", "island"));
        assertFalse(IconOcclusion.selected("", "lyric"));
    }

    @Test public void controllableStatusIconsPrecedeUnsupportedSharedRegions() {
        var keys = IconOcclusion.displayCatalog("", List.of(
                "unsupported:compose", "status:hotspot", "unsupported:vendor", "status:vpn", "status:headset"));
        assertTrue(keys.indexOf("status:headset") < keys.indexOf("unsupported:compose"));
        assertTrue(keys.indexOf("status:vpn") < keys.indexOf("unsupported:compose"));
        assertTrue(keys.indexOf("status:hotspot") < keys.indexOf("unsupported:compose"));
        assertTrue(keys.indexOf("unsupported:compose") < keys.indexOf("unsupported:vendor"));
        assertTrue(IconOcclusion.controllable("status:headset"));
        assertTrue(IconOcclusion.controllable("status:vpn"));
        assertTrue(IconOcclusion.controllable("status:hotspot"));
        assertFalse(IconOcclusion.controllable("unsupported:compose"));
        for (String key : List.of("status:headset", "status:vpn", "status:hotspot")) {
            assertTrue(IconOcclusion.selected("", key));
            String off = IconOcclusion.withChoice("", key, false);
            assertFalse(IconOcclusion.selected(off, key));
            assertTrue(IconOcclusion.selected(IconOcclusion.withChoice(off, key, true), key));
        }
    }

    @Test public void liveAndHistoricalExtrasStayAheadOfUnsupportedEntriesAfterReload() {
        String saved = IconOcclusion.mergeCatalog("", List.of("unsupported:compose", "status:old_extra"));
        var live = List.of("unsupported:vendor", "status:new_extra");
        var shown = IconOcclusion.displayCatalog(saved, live);
        assertTrue(shown.indexOf("status:old_extra") < shown.indexOf("status:new_extra"));
        assertTrue(shown.indexOf("status:new_extra") < shown.indexOf("unsupported:compose"));
        String next = IconOcclusion.mergeCatalog(saved, live);
        assertEquals(shown, IconOcclusion.parseCatalog(next));
        assertEquals(shown, IconOcclusion.displayCatalog(next, List.of()));
    }

    @Test public void scanResultsArePersistedAndSurviveDisappearance() {
        String saved = IconOcclusion.mergeCatalog("", List.of("status:android", "status:wifi"));
        assertTrue(IconOcclusion.parseCatalog(saved).contains("status:android"));
        // 再次扫描时图标已消失，只上报剩余类型；已保存的类型仍要保留。
        String again = IconOcclusion.mergeCatalog(saved, List.of("status:wifi"));
        assertTrue(IconOcclusion.parseCatalog(again).contains("status:android"));
        assertTrue(IconOcclusion.displayCatalog(again, List.of()).contains("status:android"));
    }

    @Test public void allNotificationsCollapseToSingleGroupChoice() {
        assertTrue(IconOcclusion.selected("", "notification"));
        assertTrue(IconOcclusion.selected("", "notification:com.a"));
        String off = IconOcclusion.withChoice("", "notification:com.a", false);
        assertFalse(IconOcclusion.selected(off, "notification"));
        assertFalse(IconOcclusion.selected(off, "notification:com.b"));
        String merged = IconOcclusion.mergeCatalog("", List.of("notification:com.a", "notification:com.b"));
        assertTrue(merged.contains("\"notification\""));
        assertFalse(merged.contains("notification:com"));
    }

    /** 与默认值等价的选择不落盘：选择集只保留非默认项，反复开关不会膨胀。 */
    @Test public void withChoiceDropsEntriesEqualToDefault() {
        String json = IconOcclusion.withChoice("", "status:wifi", true);
        assertEquals("", json);
        String off = IconOcclusion.withChoice("", "status:wifi", false);
        assertEquals("{\"status:wifi\":false}", off);
        assertEquals(off, IconOcclusion.withChoice(off, "status:wifi", false));
        assertEquals("", IconOcclusion.withChoice(off, "status:wifi", true));
        assertTrue(IconOcclusion.selected(IconOcclusion.withChoice(off, "status:wifi", true), "status:wifi"));
    }
}
