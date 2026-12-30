package ink.inkdeck.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** T048：媒体名解码与目录边界。 */
class MediaNamesTest {

    private lateinit var root: File
    private lateinit var mediaDir: File
    private lateinit var outside: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("inkdeck-media-test").toFile()
        mediaDir = File(root, "collection.media").apply { mkdirs() }
        outside = File(root, "outside.png").apply { writeText("secret") }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun percentDecodingKeepsPlusAndDecodesSpaces() {
        assertEquals("photo+1.png", percentDecodeMediaName("photo+1.png"))
        assertEquals("a+b.png", percentDecodeMediaName("a%2Bb.png"))
        assertEquals("foo bar.png", percentDecodeMediaName("foo%20bar.png"))
        assertEquals("中文 名称.png", percentDecodeMediaName("%E4%B8%AD%E6%96%87%20%E5%90%8D%E7%A7%B0.png"))
    }

    @Test
    fun validNamesInsideMediaDirectoryResolve() {
        val names = listOf("photo+1.png", "中文 名称.png", "a%20b.png")
        names.forEach { name ->
            File(mediaDir, name).writeText("ok")
            assertNotNull("合法媒体名应可读取：$name", resolveMediaFile(mediaDir, name))
        }
    }

    @Test
    fun traversalAbsoluteAndSeparatorNamesAreRejected() {
        val invalid = listOf(
            "",
            " ",
            "../outside.png",
            "..",
            "/etc/passwd",
            outside.absolutePath,
            "sub/../outside.png",
            "sub\\outside.png",
            "a\u0000b.png",
        )
        invalid.forEach { name ->
            assertNull("不应解析：$name", resolveMediaFile(mediaDir, name))
        }
    }

    @Test
    fun symlinkPointingOutsideMediaDirectoryIsRejected() {
        val link = File(mediaDir, "link.png")
        val created = runCatching { Files.createSymbolicLink(link.toPath(), outside.toPath()) }.isSuccess
        if (created) {
            assertNull("指向目录外的符号链接不应被解析", resolveMediaFile(mediaDir, "link.png"))
        }
    }
}
