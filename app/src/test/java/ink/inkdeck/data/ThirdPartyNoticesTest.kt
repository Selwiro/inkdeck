package ink.inkdeck.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** T037：关于页第三方组件/许可清单的回归检查。 */
class ThirdPartyNoticesTest {

    @Test
    fun runtimeComponentsListRequiredLicenses() {
        val runtime = ThirdPartyNotices.runtime
        val licenses = runtime.map { it.name to it.license }
        assertTrue(licenses.any { it.first.contains("rslib") && it.second == "AGPL-3.0-or-later" })
        assertTrue(licenses.any { it.first.contains("Compose") && it.second == "Apache-2.0" })
        assertTrue(licenses.any { it.first.contains("protobuf") && it.second == "BSD-3-Clause" })
        assertTrue(runtime.all { it.name.isNotBlank() && it.license.isNotBlank() && it.url.isNotBlank() })
    }

    @Test
    fun reservedEntriesCoverLatexAndFonts() {
        val reserved = ThirdPartyNotices.reserved
        assertTrue(reserved.any { it.name == "JLaTeXMath" && it.license == "GPL-2.0-or-later" })
        // 字体条目先占位，名称与许可在选定字体后补全（界面用字符串资源兜底显示）。
        assertTrue(reserved.any { it.name.isBlank() && it.license.isBlank() })
    }

    @Test
    fun sourceAndReleaseAddressesAreCopyableHttps() {
        assertEquals("https://github.com/Selwiro/inkdeck", ThirdPartyNotices.SOURCE_URL)
        assertTrue(ThirdPartyNotices.SOURCE_URL.startsWith("https://"))
        assertTrue(ThirdPartyNotices.RELEASES_URL.startsWith("https://"))
    }
}
