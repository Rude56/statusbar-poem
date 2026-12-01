package io.github.rude56.poemstatus

import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.function.Supplier

internal data class LiveLog(val text: String, val count: Int, val omitted: Long, val processStart: Long)

// The authenticated playback connection doubles as an on-demand log source; no polling or broadcast.
internal object LogExportChannel {
    private const val CAPTURE = 1
    private const val REPLY = 2

    @JvmStatic fun source(looper: Looper, counters: Supplier<String>): IBinder = Messenger(Handler(looper) { msg ->
        val target = msg.replyTo
        if (msg.what == CAPTURE && target != null) {
            if (Log.debug() && msg.peekData()?.getString("session") == Log.recording()) {
                LogSink.exportSnapshot(target, Log.snapshot(), counters.get())
            } else reply(target, null)
        }
        true
    }).binder

    @JvmStatic fun reply(target: Messenger, value: Bundle?) {
        try {
            target.send(Message.obtain(null, REPLY).apply { if (value != null) data = value })
        } catch (_: RemoteException) { /* The export screen may already be gone. */ }
    }

    suspend fun capture(session: String): LiveLog? {
        val source = ConfigProvider.logSource() ?: return null
        val result = CompletableDeferred<Bundle?>()
        val callback = Messenger(Handler(Looper.getMainLooper()) { msg ->
            if (msg.what == REPLY) result.complete(msg.peekData())
            true
        })
        try {
            Messenger(source).send(Message.obtain(null, CAPTURE).apply {
                replyTo = callback
                data = Bundle().apply { putString("session", session) }
            })
            val data = withTimeoutOrNull(1_500L) { result.await() } ?: return null
            if (ConfigProvider.logSource() !== source) return null
            val text = data.getString("text")?.takeIf { it.isNotBlank() } ?: return null
            val count = data.getInt("count", -1).takeIf { it in 1..Log.RING } ?: return null
            val omitted = data.getLong("omitted", -1).takeIf { it >= 0 } ?: return null
            return LiveLog(text, count, omitted, data.getLong("processStart", -1))
        } catch (_: RemoteException) {
            return null
        } finally {
            result.cancel()
        }
    }
}
