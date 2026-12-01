package io.github.rude56.poemstatus.ui.util

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStreamReader

suspend fun readTextFrom(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            InputStreamReader(input, Charsets.UTF_8.newDecoder()).buffered().use { it.readText() }
        }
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
