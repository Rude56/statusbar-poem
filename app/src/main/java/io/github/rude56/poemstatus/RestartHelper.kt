package io.github.rude56.poemstatus

import android.content.Context
import android.content.pm.PackageManager
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

object RestartHelper {
    suspend fun restartSystemUi(context: Context): RestartResult = withContext(Dispatchers.IO) {
        val authorization = runSu("exec /system/bin/id -u", rootProbe = true)
        if (authorization != RestartResult.SUCCESS) return@withContext authorization

        val uid = try {
            context.packageManager.getPackageUid(FeatureAudit.SCOPE_PACKAGE, PackageManager.PackageInfoFlags.of(0L))
        } catch (_: PackageManager.NameNotFoundException) {
            return@withContext RestartResult.COMMAND_FAILED
        } catch (_: SecurityException) {
            return@withContext RestartResult.COMMAND_FAILED
        }
        // Match the package UID and the entire command line, not :services, similar names or the invoking shell.
        val result = runSu("exec /system/bin/pkill -u $uid -f '^com[.]android[.]systemui$'", rootProbe = false)
        if (result == RestartResult.SUCCESS) Log.i("SystemUI restart requested")
        result
    }

    private suspend fun runSu(command: String, rootProbe: Boolean): RestartResult {
        currentCoroutineContext().ensureActive()
        val process = try {
            ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        } catch (e: IOException) {
            val result = RestartFailureClassifier.classifySuStartFailure(e)
            Log.w("SystemUI restart could not start su: $result")
            return result
        } catch (_: SecurityException) {
            Log.w("SystemUI restart process launch blocked")
            return RestartResult.COMMAND_FAILED
        }

        try {
            val output = commandOutput(process, 60_000L) ?: run {
                Log.w("SystemUI restart timed out")
                return RestartResult.COMMAND_FAILED
            }
            val exitCode = process.exitValue()
            val result = if (rootProbe) RestartFailureClassifier.classifyRootProbe(exitCode, output)
                else RestartFailureClassifier.classifyCommand(exitCode, output)
            if (result != RestartResult.SUCCESS) {
                Log.w("SystemUI restart ${if (rootProbe) "root probe" else "command"}: $result (exit=$exitCode)")
            }
            return result
        } catch (_: IOException) {
            Log.w("SystemUI restart output read failed")
            return RestartResult.COMMAND_FAILED
        } finally {
            // This is the Process we launched. Never look up or signal other PIDs for cleanup.
            if (process.isAlive) process.destroyForcibly()
        }
    }

    // One reader, no temporary files. Keep the tail (the UID or error follows any manager banner).
    internal suspend fun commandOutput(process: Process, timeoutMs: Long): String? = process.inputStream.use { input ->
        process.outputStream.close()
        val tail = ByteArray(4096)
        var total = 0L
        fun drain(ready: Int): Int {
            val pos = (total % tail.size).toInt()
            val count = input.read(tail, pos, minOf(ready, tail.size - pos))
            if (count > 0) total += count
            return count
        }
        val finished = withTimeoutOrNull(timeoutMs) {
            while (process.isAlive) {
                ensureActive()
                val ready = input.available()
                if (ready == 0 || drain(ready) <= 0) delay(50)
            }
            true
        }
        if (finished == null && process.isAlive) return@use null

        // Child exited: take only what is ready now, never wait for EOF on a pipe inherited by another process.
        var ready = input.available()
        while (ready > 0) {
            val count = drain(ready)
            if (count <= 0) break
            ready -= count
        }
        if (total <= tail.size) return@use tail.decodeToString(0, total.toInt())
        val pos = (total % tail.size).toInt()
        // Never mistake the cut-off suffix of a UID (e.g. 1000) for a complete root UID line.
        (tail.copyOfRange(pos, tail.size) + tail.copyOfRange(0, pos)).decodeToString().substringAfter('\n', "")
    }
}
