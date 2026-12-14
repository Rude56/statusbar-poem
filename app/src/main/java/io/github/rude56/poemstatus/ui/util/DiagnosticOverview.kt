package io.github.rude56.poemstatus.ui.util

import io.github.rude56.poemstatus.DebugLogStore
import io.github.rude56.poemstatus.ConfigProvider.NO_WINDOW

private val eventLine = Regex("""(\+\d{1,12}\.\d{3}s) (.+)""")
private fun String.field(key: String): String? = split(' ').firstOrNull { it.startsWith("$key=") }?.substringAfter('=')

private fun String.millis(): Long {
    val seconds = removePrefix("+").removeSuffix("s")
    return seconds.substringBefore('.').toLong() * 1000 + seconds.substringAfter('.').toLong()
}

private fun reasonLabel(reason: String?) = when (reason) {
    "screen-off" -> "屏幕不处于交互状态（熄屏或息屏显示）"
    "lockscreen" -> "锁屏"
    "statusbar-hidden" -> "原生锁屏顶栏已隐藏"
    "notification-shade" -> "锁屏通知面板已展开"
    "fullscreen" -> "全屏应用隐藏了状态栏"
    "landscape" -> "横屏"
    "whitelist" -> "命中指定暂停应用"
    "disabled" -> "显示古诗已关闭"
    "empty-library" -> "没有启用的诗句"
    "view-unavailable" -> "显示容器未就绪"
    "view-detached" -> "显示容器已移除"
    "view-replaced" -> "正在更换显示容器"
    "tick-error" -> "播放检查出错"
    else -> "原因未记录或未识别"
}

private fun String.windowSummary(): String? {
    val path = when (field("route")) {
        "direct" -> "直接监听"
        "instance-listener" -> "实例挂载监听"
        else -> return null
    }
    val index = field("candidate")?.toIntOrNull()?.takeIf { it > 0 } ?: return null
    return "状态栏窗口：第 $index 个候选，$path。"
}

private fun String.position(): String {
    val play = field("play")?.toIntOrNull()?.takeIf { it > 0 } ?: return ""
    val percent = field("progress")?.removeSuffix("%")?.toIntOrNull()?.takeIf { it in 0..100 } ?: return ""
    return "（本次录制第 $play 首，进度 $percent%）"
}

internal fun diagnosticOverview(snapshot: DebugLogStore.Snapshot?, phase: String, savedRevision: Long): String = buildString {
    appendLine("【诊断摘要】")
    appendLine("导出时的播放状态：" + when (phase) {
        "CRAWL" -> "古诗滚动中"
        "CLOCK" -> "显示原生时钟"
        "PAUSED" -> "已暂停"
        "IDLE" -> "等待播放"
        NO_WINDOW -> "系统界面已确认未找到可监听的状态栏窗口；保留原生状态栏。"
        else -> "未收到当前系统界面的有效状态，原因未确认。"
    })
    val text = snapshot?.text().orEmpty()
    if (snapshot == null) {
        appendLine("日志来源：本机日志副本读取失败。以下仅列可确认的信息。")
        return@buildString
    }
    if (text.isBlank()) {
        appendLine("日志来源：本次录制尚未收到系统界面日志，不能据此判断模块是否关闭。")
        if (phase != NO_WINDOW) appendLine("排查建议：保持记录开启，复现问题后稍等几秒再导出。")
        return@buildString
    }
    var applied: Long? = null
    var pause: String? = null
    var resumed: String? = null
    var handoff: Pair<Long, String>? = null
    var handoffSummary: String? = null
    var color: String? = null
    var readHealth: String? = null
    var window: String? = null
    for (line in text.lineSequence()) {
        val match = eventLine.matchEntire(line)
        val event = match?.groupValues?.get(2) ?: line
        if (event.startsWith("Recording started in SystemUI. ")) window = event.windowSummary()
        val time = match?.groupValues?.get(1) ?: continue
        when {
            event.startsWith("CONF apply ") -> applied = event.field("ver")?.toLongOrNull() ?: applied
            event.startsWith("CONF read-recovered") -> readHealth = "$time 读取已恢复"
            event.startsWith("W CONF read-failed") -> readHealth = "$time 读取失败，继续使用上一份有效配置"
            event.startsWith("PLAY pause ") || event.startsWith("PLAY initial phase=PAUSED ") -> {
                val reason = event.field("reason")
                val position = event.position()
                pause = "$time ${reasonLabel(reason)}$position"
                handoffSummary = null
                handoff = when {
                    reason == "view-replaced" && position.isNotEmpty() -> time.millis() to position
                    reason == "view-unavailable" && handoff?.second == position -> handoff
                    else -> null
                }
            }
            event.startsWith("PLAY resume-same ") -> {
                val position = event.position()
                resumed = "$time 接着播放同一首$position"
                handoffSummary = handoff?.takeIf { it.second == position }?.let { (from, _) ->
                    val elapsed = time.millis() - from
                    if (elapsed in 0..250) "$time 切换显示位置后 $elapsed 毫秒接着播放$position" else null
                }
                handoff = null
            }
            event.startsWith("PLAY new-poem ") -> handoff = null
            event.startsWith("POEM-COLOR ") -> {
                val source = when (event.field("src")) {
                    "tint" -> "系统图标颜色"
                    "clock" -> "系统时钟颜色"
                    "appearance" -> "状态栏明暗设置"
                    "module_text" -> "模块文字颜色"
                    "default" -> "默认颜色"
                    else -> "未知来源"
                }
                color = "$time $source，文字色 ${event.field("fg") ?: "未记录"}"
            }
        }
    }
    window?.let { appendLine(it) }
    appendLine(when (applied) {
        null -> "设置同步状态未知：应用已保存 $savedRevision，本段日志没有系统界面应用设置的记录。"
        savedRevision -> "设置已同步（编号 $savedRevision）"
        else -> "应用已保存 $savedRevision，日志中系统界面最近应用 $applied。"
    })
    readHealth?.let { appendLine("配置读取：$it") }
    if (handoffSummary != null) appendLine("最近一次续播：$handoffSummary") else {
        pause?.let { appendLine("最近记录的暂停：$it") }
        resumed?.let { appendLine("最近记录的续播：$it") }
    }
    color?.let { appendLine("最近记录的取色：$it") }
}
