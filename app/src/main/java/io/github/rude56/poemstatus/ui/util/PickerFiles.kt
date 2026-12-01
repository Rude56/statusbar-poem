package io.github.rude56.poemstatus.ui.util

import java.io.File
import java.io.IOException
import java.util.UUID

/** Only this short ticket crosses saved-instance state, never the document text. */
internal class PickerFiles(private val directory: File) {
    enum class Kind { EXPORT, PASTE, FILE }

    fun stage(kind: Kind, text: String): String {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException("No draft directory")
        val expiry = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
        directory.listFiles()?.filter { ticket.matches(it.name) && it.lastModified() < expiry }?.forEach { it.delete() }
        val id = "${kind.name}-${UUID.randomUUID()}"
        val file = file(id)
        try {
            file.bufferedWriter(Charsets.UTF_8).use { it.write(text) }
        } catch (failure: IOException) {
            file.delete()
            throw failure
        }
        return id
    }

    fun kind(id: String): Kind = Kind.valueOf(id.substringBefore('-'))
    fun file(id: String): File {
        require(ticket.matches(id))
        return File(directory, id)
    }
    fun discard(id: String) { file(id).delete() }

    private companion object {
        val ticket = Regex("(?:EXPORT|PASTE|FILE)-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
    }
}
