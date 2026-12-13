package com.blockcolc.cloud

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

class CloudTransferTest {
    @Test fun utf8BytesAreCountedOnceInBothDirections() {
        val text = "🌳 中文 abc\n".repeat(2500)
        val expected = text.toByteArray()
        val output = ByteArrayOutputStream()
        val writes = mutableListOf<Long>()
        CloudTransfer(sent = { writes += it }).writer(output).writer().use { it.write(text) }
        assertArrayEquals(expected, output.toByteArray())
        assertEquals(expected.size.toLong(), writes.last())
        assertTrue(writes.zipWithNext().all { (a, b) -> b > a })
        val reads = mutableListOf<Pair<Long, Long?>>()
        val reader = CloudTransfer(received = { n, total -> reads += n to total })
            .reader(ByteArrayInputStream(expected), expected.size.toString(), null, null)
        assertEquals(text, reader.bufferedReader().use { it.readText() })
        assertTrue(reads.all { it.second == expected.size.toLong() })
        assertEquals(0L, reads.first().first)
        assertEquals(expected.size.toLong(), reads.last().first)
        assertTrue(reads.zipWithNext().all { (a, b) -> b.first > a.first })
    }

    @Test fun unknownCompressedAndOverrunBodiesDoNotInventTotals() {
        fun count(length: String?, encoding: String? = null, transfer: String? = null): Pair<Long, Long?> {
            var result: Pair<Long, Long?>? = null
            val raw = ByteArrayInputStream(byteArrayOf(0, 1, 2))
            val stream = CloudTransfer(received = { n, total -> result = n to total }).reader(raw, length, encoding, transfer)
            assertEquals(0, stream.read())
            assertEquals(2, stream.read(ByteArray(8)))
            assertEquals(-1, stream.read())
            return requireNotNull(result)
        }
        assertEquals(3L to 3L, count("3", "identity"))
        for (length in listOf(null, "-1", "0", "1", "bogus")) assertEquals(3L to null, count(length))
        assertEquals(3L to null, count("3", "gzip"))
        assertEquals(3L to null, count("3", transfer = "chunked"))
    }

    @Test fun failedWritesDoNotCountTheRejectedChunk() {
        val written = mutableListOf<Long>()
        val sink = object : OutputStream() { override fun write(value: Int) { throw IOException("closed") } }
        val writer = CloudTransfer(sent = { written += it }).writer(sink)
        assertThrows(IOException::class.java) { writer.write(byteArrayOf(1, 2)) }
        assertTrue(written.isEmpty())
    }
}
