package io.github.rude56.poemstatus.ui.util

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

suspend fun readTextFrom(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    val coroutine = currentCoroutineContext()
    try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            readDocumentText(input) { coroutine.ensureActive() }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }
}

suspend fun writeTextTo(context: Context, uri: Uri, file: File): Boolean = withContext(Dispatchers.IO) {
    try {
        file.inputStream().use { input ->
            val output = context.contentResolver.openOutputStream(uri, "wt") ?: return@withContext false
            output.use { input.copyTo(it) }
        }
        true
    } catch (_: IOException) {
        false
    } catch (_: RuntimeException) {
        false
    }
}
