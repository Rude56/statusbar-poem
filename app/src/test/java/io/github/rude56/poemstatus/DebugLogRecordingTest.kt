package io.github.rude56.poemstatus

import io.github.rude56.poemstatus.ui.screen.about.reportDrafts
import io.github.rude56.poemstatus.ui.screen.about.restoreReportDraft
import io.github.rude56.poemstatus.ui.util.PickerFiles
import io.github.rude56.poemstatus.ui.util.RecordingStart
import io.github.rude56.poemstatus.ui.util.ReportLog
import io.github.rude56.poemstatus.ui.util.appearanceSummary
import io.github.rude56.poemstatus.ui.util.configurationSummary
import io.github.rude56.poemstatus.ui.util.deviceModelLine
import io.github.rude56.poemstatus.ui.util.diagnosticOverview
import io.github.rude56.poemstatus.ui.util.formatDebugReport
import io.github.rude56.poemstatus.ui.util.formatReportTime
import io.github.rude56.poemstatus.ui.util.withRecording
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        val device = deviceModelLine("示例厂商", "样机\r\nPro")
        assertEquals("设备型号：样机 Pro（厂商：示例厂商）", device)
        val details = "$device\n应用端设置\n"
        val events = "+11.130s PLAY pause reason=screen-off\n" +
            "+11.131s PILL title=\"示例胶囊\" text=\"海上生明月\r\n" +
            "+99999999999999999999.000s PLAY pause reason=view-replaced play=2 progress=31%\n第二行\"  "
        for (header in listOf("", "+0.001s Recording started in SystemUI. module=old\n",
            "+0.002s Recording started in SystemUI. privacy=v2 module=previous\n",
            "+0.003s ${Log.RECORDING_HEADER}module=test\n")) {
            val raw = header + events
            val count = if (header.isEmpty()) 2 else 3 // Embedded newlines are not additional ring entries.
            val live = ReportLog.live(LiveLog(raw, count, 0, 100), RecordingStart(150, 9), 9)
            val cached = ReportLog.cached(DebugLogStore.Snapshot(false, raw))
            for ((source, status) in listOf(live to "日志完整 · 共 $count 条", cached to "仅有上次同步的日志 · 无法确认最后一段是否已收录")) {
                val report = formatDebugReport(source, "CLOCK", 1, details)
                assertEquals(status, report.lineSequence().elementAt(1))
                assertTrue(device in report.lineSequence())
                assertTrue("屏幕不处于交互状态" in report.substringBefore("【系统界面原始记录】"))
                assertTrue(report.endsWith("\n$raw"))
            }
        }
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
            ${Log.RECORDING_HEADER}module=test window=Example candidate=2 route=instance-listener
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
        assertTrue(formatDebugReport(ReportLog.cached(snapshot), "CRAWL", 8, "").contains(raw))
    }

    @Test fun noTimelineDoesNotInventADiagnosisOrClaimACompleteRecording() {
        val empty = DebugLogStore.Snapshot(false, "")
        val unknown = diagnosticOverview(empty, "unavailable", 1)
        assertTrue(unknown.contains("原因未确认")); assertFalse(unknown.contains("已确认未找到"))
        val known = diagnosticOverview(empty, ConfigProvider.NO_WINDOW, 1)
        assertTrue(known.contains("已确认未找到可监听的状态栏窗口")); assertFalse(known.contains("稍等几秒"))
        assertTrue(diagnosticOverview(null, "IDLE", 1).contains("副本读取失败"))
        for ((source, status) in listOf(ReportLog.cached(null) to "未能读取本机日志副本",
            ReportLog.cached(empty) to "尚未收到系统界面日志")) {
            val report = formatDebugReport(source, "IDLE", 1, "")
            assertEquals(status, report.lineSequence().elementAt(1))
            assertTrue("无原始记录。" in report.lineSequence())
            assertFalse("日志完整" in report || "已确认结束" in report)
        }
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
        val retained = Array(Log.RING) { "+2.100s PILL text=保留的样本$it" }
        val header = Log.RECORDING_HEADER + "module=test"
        val raw = Log.Snapshot(retained, 4, header).text()
        val wrapped = ReportLog.live(current.copy(text = raw, count = retained.size, omitted = 4), start, 9)
        val report = formatDebugReport(wrapped, "CLOCK", 1, "")
        assertEquals("已保留 ${retained.size} 条记录 · 较早的 4 条已被覆盖", report.lineSequence().elementAt(1))
        assertTrue(raw.startsWith("$header\n较早的日志已被覆盖 / Earlier lines overwritten: 4\n"))
        assertTrue(report.endsWith("\n$raw"))
        for (partial in listOf(ReportLog.live(current.copy(processStart = 151), start, 9),
            ReportLog.live(current, start, 10), ReportLog.live(current, null, 9),
            ReportLog.live(current, start, -1), ReportLog.cached(DebugLogStore.Snapshot(true, raw)))) {
            assertFalse(partial.status.contains("日志完整"))
        }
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
        val oldReport = "旧报告\r\nPILL title=示例胶囊 text=海上生明月\r\n"
        val oldFiles = PickerFiles(dir.resolve("log-picker"))
        val oldTicket = oldFiles.stage(PickerFiles.Kind.EXPORT, oldReport)
        val otherKind = oldFiles.stage(PickerFiles.Kind.FILE, "不是导出草稿")
        val report = "状态栏古诗 · 调试报告\n+1.200s UI + text=诗句正文\n"
        val ticket = reportDrafts(dir).stage(PickerFiles.Kind.EXPORT, report)
        val selected = checkNotNull(restoreReportDraft(dir, ticket))
        assertEquals(dir.resolve("log-picker-v2").resolve(ticket), selected)
        assertArrayEquals(report.toByteArray(Charsets.UTF_8), selected.readBytes())
        assertTrue(selected.delete()) // Cancel only the selected draft; never fall back to another ticket.
        assertNull(restoreReportDraft(dir, ticket))
        val unrelated = PickerFiles(dir.resolve("other-picker")).stage(PickerFiles.Kind.EXPORT, "其他导出")
        for (wrong in listOf("../log-picker/$oldTicket", "EXPORT-not-a-ticket", otherKind, unrelated)) {
            assertNull(restoreReportDraft(dir, wrong))
        }
        assertArrayEquals(oldReport.toByteArray(Charsets.UTF_8), checkNotNull(restoreReportDraft(dir, oldTicket)).readBytes())
        assertTrue(oldFiles.file(otherKind).isFile)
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
