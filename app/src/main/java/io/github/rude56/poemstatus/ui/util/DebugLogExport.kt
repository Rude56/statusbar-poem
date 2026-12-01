package io.github.rude56.poemstatus.ui.util

import android.os.Build
import io.github.rude56.poemstatus.AppState
import io.github.rude56.poemstatus.BuildConfig
import io.github.rude56.poemstatus.ConfigProvider
import io.github.rude56.poemstatus.LogExportChannel
import io.github.rude56.poemstatus.DebugLogStore
import io.github.rude56.poemstatus.PauseAppInventory
import io.github.rude56.poemstatus.PoemConfig
import io.github.rude56.poemstatus.app
import io.github.rude56.poemstatus.data.repository.SettingsRepositoryImpl
import io.github.rude56.poemstatus.effectivePackages
import io.github.rude56.poemstatus.ui.UiMode
import io.github.rude56.poemstatus.ui.theme.ColorMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

internal fun PoemConfig.withRecording(enabled: Boolean, newSession: () -> String): PoemConfig {
    if (debugLog == enabled) return this
    return copy().apply {
        debugLog = enabled
        debugSession = if (enabled) newSession() else ""
    }
}

internal object DebugLogRecording {
    private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun setEnabled(enabled: Boolean) {
        val current = AppState.config.value
        val next = current.withRecording(enabled) {
            val nonce = UUID.randomUUID().toString().replace("-", "")
            "${System.currentTimeMillis()}-$nonce"
        }
        if (current === next) return
        RecordingStart.mark(app, next.debugSession)
        AppState.persist(app, next)
        if (DebugLogStore.isSessionId(current.debugSession)) cleanup.launch {
            try { DebugLogStore.clear(app, current.debugSession) } catch (_: IOException) { }
        }
    }

    // Freeze the report before opening the picker; exporting never stops the session.
    suspend fun reportText(): String? {
        val config = AppState.config.value
        if (!config.debugLog || !DebugLogStore.isSessionId(config.debugSession)) return null
        val poems = AppState.poems.value
        val phase = ConfigProvider.diagnosticPlaybackState()
        return withContext(Dispatchers.IO) {
            val session = config.debugSession
            val live = LogExportChannel.capture(session)
            if (AppState.config.value.debugSession != session) return@withContext null
            val log = if (live != null) ReportLog.live(live, RecordingStart.read(app, session), RecordingStart.boot(app))
                else ReportLog.cached(try { DebugLogStore.read(app, session) } catch (_: IOException) { null })
            buildReport(config, session, poems.size, poems.count { it.enabled }, phase, log)
        }
    }
}

internal fun formatReportTime(time: Instant, zone: ZoneId): String =
    DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(time.atZone(zone))

internal fun systemUiReport(snapshot: DebugLogStore.Snapshot?): String = buildString {
    appendLine("【系统界面原始记录】")
    val text = snapshot?.text().orEmpty()
    if (text.isBlank()) { appendLine("无原始记录。"); return@buildString }
    appendLine("+ 为录制内时间；play 为诗句播放序号；FRAME 为模块绘制统计，不是系统帧率。")
    appendLine(text)
}

private fun buildReport(config: PoemConfig, session: String, poemCount: Int, enabledPoems: Int,
                        lastState: String, log: ReportLog): String {
    val appearance = SettingsRepositoryImpl()
    fun clean(value: String): String = value.replace('\n', ' ').replace('\r', ' ')
    val zone = ZoneId.systemDefault()
    val started = Instant.ofEpochMilli(session.substringBefore('-').toLong())
    return buildString {
        appendLine("状态栏古诗 · 调试报告")
        appendLine(log.status)
        appendLine()
        appendLine(diagnosticOverview(log.snapshot, lastState, config.configRevision))
        appendLine("【设备与时间】")
        appendLine("应用版本：${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("设备：${clean(Build.MANUFACTURER)} ${clean(Build.MODEL)}；Android ${clean(Build.VERSION.RELEASE)}（SDK ${Build.VERSION.SDK_INT}）")
        appendLine("点击开始记录：${formatReportTime(started, zone)}")
        appendLine("生成报告：${formatReportTime(Instant.now(), zone)}")
        appendLine()
        val available = PauseAppInventory.visibleNames.value
        val effective = if (available.isNotEmpty() || config.whitelist.isEmpty()) effectivePackages(config.whitelist, available).size else null
        append(configurationSummary(config, poemCount, enabledPoems, effective))
        appendLine(appearanceSummary(appearance.uiMode, appearance.themeMode, appearance.pageScale))
        appendLine("Miuix 动态配色${onOff(appearance.miuixMonet)} · 预测性返回${onOff(appearance.enablePredictiveBack)} · 侧滑返回${onOff(appearance.enableSwipeDismiss)} · 模糊${onOff(appearance.enableBlur)}")
        appendLine()
        append(systemUiReport(log.snapshot))
    }
}

internal fun appearanceSummary(mode: String, theme: Int, scale: Float): String {
    val name = UiMode.entries.firstOrNull { it.value == mode }?.name ?: "未知界面"
    val style = when (ColorMode.entries.firstOrNull { it.value == theme }) {
        ColorMode.SYSTEM, ColorMode.MONET_SYSTEM -> "跟随系统"
        ColorMode.LIGHT, ColorMode.MONET_LIGHT -> "浅色"
        ColorMode.DARK, ColorMode.MONET_DARK -> "深色"
        ColorMode.DARK_AMOLED -> "纯黑"
        null -> "未知主题（$theme）"
    }
    return "界面：$name · 主题：$style · 页面缩放 ${Math.round(scale * 100)}%"
}

private fun onOff(on: Boolean) = if (on) "开启" else "关闭"

internal fun configurationSummary(config: PoemConfig, poemCount: Int, enabledPoems: Int, pauseAppCount: Int?): String = buildString {
    appendLine("【应用端设置 · 编号 ${config.configRevision}】")
    appendLine("显示古诗${onOff(config.enabled)}；诗库 $poemCount 首，启用 $enabledPoems 首")
    val order = if (config.orderMode == "random") "随机" else "顺序"
    appendLine("滚动：${config.speedPx} 像素/秒，${order}播放；原生时钟 ${config.clockSeconds} 秒；浮动${onOff(config.bobEnabled)}")
    appendLine("暂停条件：锁屏${onOff(config.lockscreenPause)} · 横屏${onOff(config.landscapePause)} · 指定应用已配置 ${config.whitelist.size} 个，当前有效 ${pauseAppCount?.toString() ?: "未确认"}")
    appendLine("洞：${config.holes().size} 个")
}
