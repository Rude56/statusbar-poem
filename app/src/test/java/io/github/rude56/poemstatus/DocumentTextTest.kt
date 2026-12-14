package io.github.rude56.poemstatus.ui.util

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.CharacterCodingException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class DocumentTextTest {
    @Test fun acceptsExactByteLimitIncludingMultibyteAndEscapedPoems() {
        val text = "春|水\\\\u005C海\\\\0\n"
        val bytes = text.toByteArray(Charsets.UTF_8)
        assertEquals(text, readDocumentText(ByteArrayInputStream(bytes), bytes.size))
        assertEquals("", readDocumentText(ByteArrayInputStream(byteArrayOf()), 0))
        assertThrows(IOException::class.java) {
            readDocumentText(ByteArrayInputStream(bytes), bytes.size - 1)
        }
    }

    @Test fun rejectsEndlessProviderAfterOnlyOneExcessByte() {
        var consumed = 0
        val stream = object : InputStream() {
            override fun read(): Int { consumed++; return 65 }
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                bytes.fill(65, offset, offset + length)
                consumed += length
                return length
            }
        }
        assertThrows(IOException::class.java) { readDocumentText(stream, 32) }
        assertEquals(33, consumed)
    }

    @Test fun malformedUtf8IsRejectedInsteadOfReplacingCharacters() {
        assertThrows(CharacterCodingException::class.java) {
            readDocumentText(ByteArrayInputStream(byteArrayOf(0xC3.toByte(), 0x28)))
        }
    }

    @Test fun cancellationStopsBeforeAnotherReadAndPropagates() {
        var checks = 0
        val stream = object : InputStream() {
            override fun read(): Int = error("Unexpected read")
        }
        assertThrows(CancellationException::class.java) {
            readDocumentText(stream) { checks++; throw CancellationException("cancelled") }
        }
        assertEquals(1, checks)
    }
}
