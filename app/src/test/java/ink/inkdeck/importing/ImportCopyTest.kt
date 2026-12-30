package ink.inkdeck.importing

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest

/** T047：复制与哈希合并为一遍，并在块边界响应取消。 */
class ImportCopyTest {

    @Test
    fun copiesAndHashesInOnePass() = runBlocking {
        val data = ByteArray(200_000) { (it * 31).toByte() }
        val out = ByteArrayOutputStream()

        val result = copyAndHash(ByteArrayInputStream(data), out, bufferSize = 1024)

        assertEquals(data.size.toLong(), result.bytesCopied)
        assertArrayEquals(data, out.toByteArray())
        val expected = MessageDigest.getInstance("SHA-256")
            .digest(data)
            .joinToString("") { "%02x".format(it) }
        assertEquals(expected, result.sha256)
    }

    @Test
    fun cancellationStopsBeforeCompletion() = runBlocking {
        val data = ByteArray(64 * 1024) { 7 }
        val out = ByteArrayOutputStream()
        val started = CompletableDeferred<Unit>()
        var completed = false

        val job = launch(Dispatchers.Default) {
            try {
                copyAndHash(
                    source = SlowInputStream(data, delayMs = 2),
                    sink = out,
                    bufferSize = 512,
                    onProgress = { if (!started.isCompleted) started.complete(Unit) },
                )
                completed = true
            } catch (_: kotlinx.coroutines.CancellationException) {
                // 取消是预期路径；调用方负责删除临时文件。
            }
        }
        started.await()
        job.cancelAndJoin()

        assertFalse("取消后不应把整段复制当作完成", completed)
        assertTrue("取消应发生在复制结束前，实际写了 ${out.size()} 字节", out.size() < data.size)
    }

    private class SlowInputStream(
        private val data: ByteArray,
        private val delayMs: Long,
    ) : InputStream() {
        private var pos = 0

        override fun read(): Int =
            if (pos >= data.size) -1 else data[pos++].toInt() and 0xFF

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos >= data.size) return -1
            if (delayMs > 0) Thread.sleep(delayMs)
            val n = minOf(len, data.size - pos)
            System.arraycopy(data, pos, b, off, n)
            pos += n
            return n
        }
    }
}
