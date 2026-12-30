package ink.inkdeck.data

/**
 * 卡片里的 LaTeX 图片辅助（T039）。
 *
 * Anki 的 `CardRenderingService.ExtractLatex` 会把 `[latex]/[$]/[$$]` 替换成
 * `<img src="latex-<sha1>.png">`（或 `.svg`，取决于笔记类型 `latex_svg`），
 * 并返回「文件名 → 公式源码」清单。这里的所有函数都是纯函数，便于单测。
 */
object LatexSupport {
    private val LATEX_NAME = Regex("^latex-[0-9a-fA-F]+\\.(png|svg)$")

    /** 是否是 Anki 生成的公式图片名（例如 `latex-ef30...png`）。 */
    fun isLatexImage(name: String): Boolean = LATEX_NAME.matches(name)

    /**
     * 同一公式的另一种扩展名。Anki 导出的包可能用 PNG，也可能用 SVG；
     * 映射里只出现一种时，另一种名字也能查到公式源码。
     */
    fun alternateName(name: String): String? = when {
        !isLatexImage(name) -> null
        name.endsWith(".png", ignoreCase = true) -> name.dropLast(4) + ".svg"
        name.endsWith(".svg", ignoreCase = true) -> name.dropLast(4) + ".png"
        else -> null
    }

    /** 按文件名（含另一种扩展名）取公式源码；没有映射返回 null。 */
    fun formulaFor(name: String, sources: Map<String, String>): String? =
        sources[name] ?: alternateName(name)?.let { sources[it] }

    fun isSvg(name: String): Boolean = name.endsWith(".svg", ignoreCase = true)
}
