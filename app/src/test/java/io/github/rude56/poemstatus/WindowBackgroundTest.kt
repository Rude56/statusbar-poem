package io.github.rude56.poemstatus

import io.github.rude56.poemstatus.ui.theme.ColorMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class WindowBackgroundTest {
    @Test fun systemAndUnknownPreferencesUseTheDayNightResource() {
        for (value in listOf(0, 3, -1, 99)) {
            assertEquals(R.color.window_background, ColorMode.fromValue(value).windowBackgroundRes)
        }
    }

    @Test fun fixedModesOverrideTheDeviceIncludingMonetAndAmoled() {
        assertNotEquals(R.color.window_background_light, R.color.window_background_dark)
        for (value in listOf(1, 4)) {
            assertEquals(R.color.window_background_light, ColorMode.fromValue(value).windowBackgroundRes)
        }
        for (value in listOf(2, 5, 6)) {
            assertEquals(R.color.window_background_dark, ColorMode.fromValue(value).windowBackgroundRes)
        }
    }
}
