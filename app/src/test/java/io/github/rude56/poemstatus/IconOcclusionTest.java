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
        assertTrue(IconOcclusion.selected("malformed", "status:wifi"));
        assertFalse(IconOcclusion.selected("{\"unsupported:compose\":true}", "unsupported:compose"));
        assertEquals(off, IconOcclusion.withChoice(off, "unsupported:compose", true));
    }

    @Test public void inventoryIncludesDistinctStableKeysOnly() {
        assertEquals(List.of("battery", "notification:com.example", "status:wifi", "unsupported:compose"),
                IconOcclusion.cleanInventory(List.of("status:wifi", "battery", "battery", "invalid key",
                        "notification:com.example", "unsupported:compose")));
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
}
