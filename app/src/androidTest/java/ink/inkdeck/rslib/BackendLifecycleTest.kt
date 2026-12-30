package ink.inkdeck.rslib

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** T049：并发进度/取消调用与后端关闭交错时，句柄不得被提前释放。 */
@RunWith(AndroidJUnit4::class)
class BackendLifecycleTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun concurrentProgressCallsDuringCloseDoNotCrash() {
        Proto.load(context)
        val workDir = File(context.cacheDir, "lifecycle-test-${System.nanoTime()}").apply { mkdirs() }
        val tempDir = File(context.cacheDir, "rslib-lifecycle-tmp").apply { mkdirs() }
        val backend = AnkiBackend(rootDir = workDir, tempDir = tempDir)
        backend.open()
        backend.openCollection()

        val failures = AtomicInteger(0)
        val stop = AtomicBoolean(false)
        val threads = List(4) {
            Thread {
                while (!stop.get()) {
                    try {
                        backend.callConcurrent("CollectionService", "LatestProgress")
                    } catch (_: RslibException) {
                        // 关闭后的「句柄已关闭」是预期结果。
                    } catch (_: Throwable) {
                        failures.incrementAndGet()
                    }
                }
            }.apply { start() }
        }

        repeat(50) {
            backend.close()
            backend.open()
            backend.openCollection()
        }
        stop.set(true)
        threads.forEach { it.join(5_000) }
        backend.close()

        assertEquals("并发进度调用不应产生非 RslibException 错误", 0, failures.get())
        var thrown: Throwable? = null
        try {
            backend.callConcurrent("CollectionService", "LatestProgress")
        } catch (error: Throwable) {
            thrown = error
        }
        assertTrue("关闭后新调用应得到 RslibException，实际：$thrown", thrown is RslibException)
    }
}
