package com.blockcolc.cloud

import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream

/** Counts the UTF-8 stream, not UTF-16 characters or HTTP framing. An upload
 * write is not a server acknowledgement. Callbacks run on the request lane. */
class CloudTransfer(
    private val sent: ((Long) -> Unit)? = null,
    internal val awaitingResponse: (() -> Unit)? = null,
    private val received: ((Long, Long?) -> Unit)? = null,
    internal val decoding: (() -> Unit)? = null,
) {
    internal fun writer(stream: OutputStream): OutputStream {
        val report = sent ?: return stream
        return object : FilterOutputStream(stream) {
            var written = 0L
            override fun write(b: Int) {
                out.write(b)
                report(++written)
            }
            override fun write(buffer: ByteArray, off: Int, len: Int) {
                out.write(buffer, off, len)
                written += len
                report(written)
            }
        }
    }

    internal fun reader(stream: InputStream, length: String?, encoding: String?, transfer: String?): InputStream {
        val report = received ?: return stream
        // Proxies can change framing or transparently decode compressed bodies.
        val total = length?.toLongOrNull()?.takeIf {
            it > 0 && transfer.isNullOrBlank() && (encoding.isNullOrBlank() || encoding.equals("identity", true))
        }
        report(0L, total)
        return object : FilterInputStream(stream) {
            var read = 0L
            private fun counted(n: Int) {
                if (n <= 0) return
                read += n
                report(read, total?.takeIf { read <= it })
            }
            override fun read() = super.read().also { if (it >= 0) counted(1) }
            override fun read(buffer: ByteArray, off: Int, len: Int) =
                super.read(buffer, off, len).also(::counted)
        }
    }
}
