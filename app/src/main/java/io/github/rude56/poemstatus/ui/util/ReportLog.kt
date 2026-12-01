package io.github.rude56.poemstatus.ui.util

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.edit
import io.github.rude56.poemstatus.DebugLogStore
import io.github.rude56.poemstatus.LiveLog

internal data class RecordingStart(val elapsed: Long, val boot: Int) {
    companion object {
        private fun prefs(context: Context) = context.getSharedPreferences("debug-log-origin", Context.MODE_PRIVATE)
        fun boot(context: Context): Int = try {
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        } catch (_: SecurityException) { -1 }

        fun mark(context: Context, session: String) {
            prefs(context).edit {
                clear()
                if (session.isNotEmpty()) {
                    putString("session", session)
                    putLong("elapsed", SystemClock.elapsedRealtime())
                    putInt("boot", boot(context))
                }
            }
        }

        fun read(context: Context, session: String): RecordingStart? = prefs(context).let {
            if (it.getString("session", "") == session) RecordingStart(it.getLong("elapsed", -1), it.getInt("boot", -1)) else null
        }
    }
}

internal data class ReportLog(val snapshot: DebugLogStore.Snapshot?, val status: String) {
    companion object {
        fun live(log: LiveLog, start: RecordingStart?, boot: Int): ReportLog {
            val gaps = buildList {
                if (start == null || start.elapsed < 0 || start.boot < 0 || boot < 0 || log.processStart < 0) {
                    add("无法核对录制起点")
                } else if (boot != start.boot || log.processStart > start.elapsed) {
                    add("系统界面在录制开始后启动，仅包含启动后的记录")
                }
                if (log.omitted > 0) add("较早的 ${log.omitted} 条已被覆盖")
            }
            val status = if (gaps.isEmpty()) "日志完整 · 共 ${log.count} 条" else
                "已保留 ${log.count} 条记录 · ${gaps.joinToString("；")}"
            return ReportLog(DebugLogStore.Snapshot(false, log.text), status)
        }

        fun cached(snapshot: DebugLogStore.Snapshot?): ReportLog = ReportLog(snapshot, when {
            snapshot == null -> "未能读取本机日志副本"
            snapshot.text().isBlank() -> "尚未收到系统界面日志"
            else -> "仅有上次同步的日志 · 无法确认最后一段是否已收录"
        })
    }
}
