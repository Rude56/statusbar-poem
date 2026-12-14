package io.github.rude56.poemstatus.ui.util

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer

/** Bound actual bytes read; document providers need not report an accurate size. */
internal fun readDocumentText(
    input: InputStream,
    limitBytes: Int = 8 * 1024 * 1024,
    checkCancelled: () -> Unit = {},
): String {
    require(limitBytes >= 0 && limitBytes < Int.MAX_VALUE)
    val bytes = ByteArrayOutputStream(minOf(limitBytes, 8192))
    val buffer = ByteArray(8192)
    while (true) {
        checkCancelled()
        // Read at most one byte beyond the limit, including for streams without EOF.
        val count = input.read(buffer, 0, minOf(buffer.size, limitBytes - bytes.size() + 1))
        if (count < 0) break
        if (count > limitBytes - bytes.size()) throw IOException("Document exceeds $limitBytes bytes")
        bytes.write(buffer, 0, count)
    }
    checkCancelled()
    return Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
}
