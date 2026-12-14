package io.github.rude56.poemstatus.ui.screen.about

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.rude56.poemstatus.R
import io.github.rude56.poemstatus.ui.util.DebugLogRecording
import io.github.rude56.poemstatus.ui.util.PickerFiles
import io.github.rude56.poemstatus.ui.util.writeTextTo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private object CreateLocalReport : ActivityResultContracts.CreateDocument("text/plain") {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

private val timestamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)
internal data class LogExportAction(val busy: Boolean, val save: () -> Unit)

internal fun reportDrafts(cacheDir: File) = PickerFiles(File(cacheDir, "log-picker-v2"))

// The saved ticket identifies one frozen report, even if an update changed the draft directory.
internal fun restoreReportDraft(cacheDir: File, id: String): File? {
    if (!id.startsWith("EXPORT-")) return null
    val current = try { reportDrafts(cacheDir).file(id) } catch (_: IllegalArgumentException) { return null }
    if (current.isFile) return current
    return PickerFiles(File(cacheDir, "log-picker")).file(id).takeIf { it.isFile }
}

@Composable
internal fun rememberLogExport(): LogExportAction {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val files = remember(context) { reportDrafts(context.cacheDir) }
    var preparing by remember { mutableStateOf(false) }
    var ticket by rememberSaveable { mutableStateOf<String?>(null) }
    // null = waiting for picker, empty = cancelled. Never put the report in saved state.
    var destination by rememberSaveable { mutableStateOf<String?>(null) }
    val create = rememberLauncherForActivityResult(CreateLocalReport) { destination = it?.toString().orEmpty() }
    fun notify(message: Int) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    LaunchedEffect(ticket, destination) {
        val id = ticket ?: return@LaunchedEffect
        val path = destination ?: return@LaunchedEffect
        val draft = withContext(Dispatchers.IO) { restoreReportDraft(context.cacheDir, id) }
        if (path.isNotEmpty()) {
            val ok = draft != null && writeTextTo(context, Uri.parse(path), draft)
            notify(if (ok) R.string.debug_log_saved else R.string.debug_log_export_failed)
        }
        ticket = null
        destination = null
        withContext(NonCancellable + Dispatchers.IO) { draft?.delete() }
    }

    return LogExportAction(preparing || ticket != null) {
        if (!preparing && ticket == null) {
            preparing = true
            scope.launch {
                var staged: String? = null
                try {
                    val report = DebugLogRecording.reportText()
                    if (report == null) {
                        notify(R.string.debug_log_empty)
                        return@launch
                    }
                    withContext(Dispatchers.IO) { staged = files.stage(PickerFiles.Kind.EXPORT, report) }
                    if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
                    ticket = staged
                    destination = null
                    create.launch("古诗调试日志-${LocalDateTime.now().format(timestamp)}.txt")
                    staged = null // The result handler owns cleanup now.
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    notify(R.string.debug_log_export_failed)
                } finally {
                    preparing = false
                    staged?.let { id ->
                        ticket = null
                        withContext(NonCancellable + Dispatchers.IO) { files.discard(id) }
                    }
                }
            }
        }
    }
}
