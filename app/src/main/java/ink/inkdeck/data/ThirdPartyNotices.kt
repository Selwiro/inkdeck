package ink.inkdeck.data

/** 关于页列出的一项第三方组件。 */
data class ThirdPartyComponent(
    val name: String,
    val license: String,
    val url: String = "",
)

/**
 * 第三方组件与许可清单（随依赖变更维护）。
 *
 * 只列运行时随 APK 分发的依赖；测试依赖（JUnit、androidx.test）不列。
 * 完整许可文本放在仓库 `docs/licenses/`，AGPL-3.0 为仓库根 `LICENSE`。
 * 新增/升级依赖时同时更新这里、docs/licenses/THIRD_PARTY_NOTICES.md 与 AboutScreen 测试。
 */
object ThirdPartyNotices {
    const val SOURCE_URL = "https://github.com/Selwiro/inkdeck"
    const val RELEASES_URL = "https://github.com/Selwiro/inkdeck/releases"

    /** 当前 APK 实际包含的运行时第三方组件。 */
    val runtime: List<ThirdPartyComponent> = listOf(
        ThirdPartyComponent(
            name = "Anki / rslib",
            license = "AGPL-3.0-or-later",
            url = "https://github.com/ankitects/anki",
        ),
        ThirdPartyComponent(
            name = "AndroidX · Jetpack Compose",
            license = "Apache-2.0",
            url = "https://developer.android.com/jetpack",
        ),
        ThirdPartyComponent(
            name = "Protocol Buffers (protobuf-java)",
            license = "BSD-3-Clause",
            url = "https://github.com/protocolbuffers/protobuf",
        ),
        ThirdPartyComponent(
            name = "Kotlin · kotlinx.coroutines",
            license = "Apache-2.0",
            url = "https://kotlinlang.org",
        ),
    )

    /** T041 / 0.2 计划接入，先预留条目与许可。 */
    val reserved: List<ThirdPartyComponent> = listOf(
        ThirdPartyComponent(
            name = "JLaTeXMath",
            license = "GPL-2.0-or-later",
            url = "https://github.com/opencollab/jlatexmath",
        ),
        ThirdPartyComponent(
            name = "",
            license = "",
            url = "",
        ),
    )
}
