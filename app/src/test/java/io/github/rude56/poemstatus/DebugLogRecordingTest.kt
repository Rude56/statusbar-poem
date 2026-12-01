package io.github.rude56.poemstatus

import io.github.rude56.poemstatus.ui.util.appearanceSummary
import io.github.rude56.poemstatus.ui.util.ReportLog
import io.github.rude56.poemstatus.ui.util.RecordingStart
import io.github.rude56.poemstatus.ui.util.diagnosticOverview
import io.github.rude56.poemstatus.ui.util.configurationSummary
import io.github.rude56.poemstatus.ui.util.formatReportTime
import io.github.rude56.poemstatus.ui.util.withRecording
import io.github.rude56.poemstatus.ui.util.PickerFiles
import io.github.rude56.poemstatus.ui.util.systemUiReport
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugLogRecordingTest {
    @Test
    fun sessionSurvivesConfigurationChangesAndStoppingStillIdentifiesIt() {
        val started = PoemConfig().apply {
            debugLog = true
            debugSession = "1234567890123-0123456789abcdef0123456789abcdef"
        }
        val stopped = started.copy().apply { debugLog = false }
        val decoded = ConfigCodec.decode(ConfigCodec.encode(stopped))
        assertFalse(decoded.debugLog)
        assertEquals(started.debugSession, decoded.debugSession)
        assertTrue(DebugLogStore.isSessionId(decoded.debugSession))
        assertFalse(DebugLogStore.isSessionId("../old-log.txt"))
        assertFalse(DebugLogStore.isSessionId(""))
    }

    @Test
    fun finishedSnapshotIncludesTheTailAndRejectsLatePeriodicUpdates() {
        val periodic = DebugLogStore.Snapshot(false, "earlier")
        val final = DebugLogStore.Snapshot(true, "earlier\nlast line")
        assertEquals(final, DebugLogStore.merge(periodic, final))
        assertSame(final, DebugLogStore.merge(final, periodic))
        assertEquals(DebugLogStore.Snapshot(true, "earlier"),
            DebugLogStore.merge(periodic, DebugLogStore.Snapshot(true, "")))
    }

    @Test
    fun rawTimelineKeepsTheOriginalEventsAndDoesNotDecideIntegrity() {
        assertEquals("2026-11-27T23:44:31.447+08:00", formatReportTime(
            Instant.parse("2026-11-27T15:44:31.447Z"), ZoneId.of("Asia/Singapore")))
        assertEquals("+11.130s", Log.formatRelativeTime(11_130))
        assertEquals("+0.007s", Log.formatRelativeTime(7))
        val tail = Log.Snapshot(arrayOf("+11.130s PLAY pause reason=screen-off"), 4, "启动信息").text()
        val complete = systemUiReport(DebugLogStore.Snapshot(true, tail))
        assertTrue(complete.contains("启动信息"))
        assertTrue(complete.contains("Earlier lines overwritten: 4"))
        assertTrue(complete.contains("PLAY pause reason=screen-off"))
        assertFalse(complete.contains("结束确认"))
        val partial = systemUiReport(DebugLogStore.Snapshot(false, ""))
        assertTrue(partial.contains("无原始记录"))
        assertFalse(partial.contains("已确认结束"))
    }

    @Test
    fun repeatingTheSwitchDoesNotRestartTheSessionAndStoppingDoesNotExport() {
        val off = PoemConfig()
        val on = off.withRecording(true) { "first" }
        assertTrue(on.debugLog)
        assertFalse(off.debugLog)
        assertSame(on, on.withRecording(true) { error("duplicate start") })
        val stopped = on.withRecording(false) { error("stop must not start another session") }
        assertFalse(stopped.debugLog)
        assertEquals("", stopped.debugSession)
        assertEquals("second", stopped.withRecording(true) { "second" }.debugSession)
    }

    @Test fun reportsOnlyWhatTheLatestEventsActuallyEstablish() {
        val raw = """
            Recording started in SystemUI. module=test window=Example candidate=2 route=instance-listener
            +0.001s CONF apply ver=7 enabled=true
            +1.000s PLAY pause reason=lockscreen play=2 progress=31%
            +3.100s PLAY resume-same play=2 progress=31%
            +3.120s POEM-COLOR src=tint fg=#FF000000
            +3.200s W CONF read-failed; keeping last valid settings
            +4.300s CONF read-recovered
        """.trimIndent()
        val snapshot = DebugLogStore.Snapshot(false, raw)
        val result = diagnosticOverview(snapshot, "CRAWL", 8)
        assertTrue(result.contains("古诗滚动中") && result.contains("+1.000s 锁屏") && result.contains("进度 31%"))
        assertTrue(result.contains("接着播放同一首") && result.contains("系统图标颜色，文字色 #FF000000"))
        assertTrue(result.contains("第 2 个候选，实例挂载监听"))
        assertTrue(result.contains("读取已恢复") && result.contains("应用已保存 8，日志中系统界面最近应用 7"))
        assertTrue(diagnosticOverview(snapshot, "CLOCK", 7).contains("设置已同步（编号 7）"))
        val missing = diagnosticOverview(DebugLogStore.Snapshot(false, "+1.000s SCREEN mode=locked"), "CLOCK", 8)
        assertTrue(missing.contains("设置同步状态未知")); assertFalse(missing.contains("设置已同步"))
        assertTrue(systemUiReport(snapshot).contains(raw))
    }

    @Test fun noTimelineDoesNotInventADiagnosisOrClaimACompleteRecording() {
        val empty = DebugLogStore.Snapshot(false, "")
        val unknown = diagnosticOverview(empty, "unavailable", 1)
        assertTrue(unknown.contains("原因未确认")); assertFalse(unknown.contains("已确认未找到"))
        val known = diagnosticOverview(empty, ConfigProvider.NO_WINDOW, 1)
        assertTrue(known.contains("已确认未找到可监听的状态栏窗口")); assertFalse(known.contains("稍等几秒"))
        assertTrue(diagnosticOverview(null, "IDLE", 1).contains("副本读取失败"))
        assertFalse(systemUiReport(empty).contains("已确认结束"))
    }

    @Test fun appearanceUsesTheSameNamesAsSettingsAndDoesNotGuessUnknownModes() {
        assertEquals("界面：Miuix · 主题：跟随系统 · 页面缩放 100%", appearanceSummary("miuix", 3, 1f))
        assertEquals("界面：Material · 主题：纯黑 · 页面缩放 125%", appearanceSummary("material", 6, 1.25f))
        assertTrue(appearanceSummary("unknown", -1, 1f).contains("未知主题（-1）"))
    }

    @Test fun integrityRequiresALiveUnbrokenRecordingWithoutOverwrittenEntries() {
        val current = LiveLog("+0.000s first\n+2.100s last", 2, 0, 100)
        val start = RecordingStart(150, 9)
        assertEquals("日志完整 · 共 2 条", ReportLog.live(current, start, 9).status)
        val wrapped = current.copy(count = 500, omitted = 4)
        assertEquals("已保留 500 条记录 · 较早的 4 条已被覆盖", ReportLog.live(wrapped, start, 9).status)
        for (report in listOf(ReportLog.live(current.copy(processStart = 151), start, 9),
            ReportLog.live(current, start, 10), ReportLog.live(current, null, 9),
            ReportLog.live(current, start, -1), ReportLog.cached(null),
            ReportLog.cached(DebugLogStore.Snapshot(false, "")),
            ReportLog.cached(DebugLogStore.Snapshot(false, current.text)))) {
            assertFalse(report.status.contains("日志完整"))
        }
        assertTrue(ReportLog.cached(DebugLogStore.Snapshot(false, current.text)).snapshot!!.text().endsWith("last"))
    }

    @Test fun summaryCombinesOnlyAShortVerifiedHandoffOfTheSamePoem() {
        val raw = "+46.001s PLAY pause reason=view-replaced play=10 progress=33%\n" +
            "+46.003s PLAY pause reason=view-unavailable play=10 progress=33%\n" +
            "+46.021s PLAY resume-same play=10 progress=33%"
        fun summary(text: String) = diagnosticOverview(DebugLogStore.Snapshot(false, text), "CRAWL", 3)
        assertTrue(summary(raw).contains("切换显示位置后 20 毫秒接着播放（本次录制第 10 首，进度 33%）"))
        assertFalse(summary(raw).contains("显示容器未就绪"))
        for (unmatched in listOf(raw.replace("46.021", "47.021"), raw.replace("resume-same play=10", "resume-same play=11"),
            raw.replace("resume-same play=10 progress=33%", "resume-same play=10 progress=45%"),
            raw.substringBeforeLast('\n'), raw.replace("view-replaced", "screen-off"))) {
            assertFalse(summary(unmatched).contains("切换显示位置后"))
            assertTrue(summary(unmatched).contains("显示容器未就绪"))
        }
    }

    @get:org.junit.Rule val temp = org.junit.rules.TemporaryFolder()

    @Test
    fun reportSnapshotSurvivesPickerRecreationAndCancelDoesNotAffectRecording() {
        val dir = temp.newFolder()
        val recording = PoemConfig().withRecording(true) { "live-session" }
        val report = "状态栏古诗 · 调试报告\nPLAY initial phase=CRAWL\n"
        val ticket = PickerFiles(dir).stage(PickerFiles.Kind.EXPORT, report)
        val restored = PickerFiles(dir)
        org.junit.Assert.assertArrayEquals(report.toByteArray(Charsets.UTF_8), restored.file(ticket).readBytes())
        restored.discard(ticket)
        assertFalse(restored.file(ticket).exists())
        assertEquals("live-session", recording.debugSession)
        assertTrue(recording.debugLog)
    }

    @Test
    fun settingsSummaryContainsOnlyDiagnosticFieldsAndCounts() {
        val config = PoemConfig().apply {
            enabled = true
            speedPx = 240
            clockSeconds = 0
            whitelist = listOf("private.example.app")
            poemsJson = "secret poem"
            debugSession = "internal recording token"
        }
        val summary = configurationSummary(config, 20, 15, 1)
        assertTrue(summary.contains("240 像素/秒") && summary.contains("原生时钟 0 秒"))
        assertTrue(summary.contains("诗库 20 首，启用 15 首") && summary.contains("当前有效 1"))
        assertFalse(summary.contains("private.example.app"))
        assertFalse(summary.contains("secret poem"))
        assertFalse(summary.contains("internal recording token"))
    }
}
