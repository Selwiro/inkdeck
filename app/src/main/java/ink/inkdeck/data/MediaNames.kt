package ink.inkdeck.data

import java.io.File
import java.net.URLDecoder

/**
 * 卡片模板里的媒体名做百分号解码。`+` 在文件名里是普通字符，
 * 不能被表单语义的 URLDecoder 变成空格（`photo+1.png` 必须保持原样）。
 */
internal fun percentDecodeMediaName(raw: String): String =
    runCatching { URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrDefault(raw)

/** 只接受单段、非空、非绝对路径、无 `..` 与 NUL 的媒体文件名。 */
internal fun isValidMediaName(name: String): Boolean {
    if (name.isBlank() || name.contains('\u0000')) return false
    if (name.startsWith("/") || name.startsWith("\\")) return false
    if (name.contains('/') || name.contains('\\')) return false
    if (name.contains("..")) return false
    return true
}

/**
 * 把媒体名解析到 collection.media 内。
 *
 * 使用 canonicalFile 消解 `..` 与符号链接，再确认最终路径仍在媒体目录内；
 * 目录外文件、指向目录外的符号链接、非法名称一律返回 null。
 */
internal fun resolveMediaFile(mediaDir: File, name: String): File? {
    if (!isValidMediaName(name)) return null
    return try {
        val root = mediaDir.canonicalFile
        val candidate = File(root, name).canonicalFile
        if (!candidate.toPath().startsWith(root.toPath())) return null
        if (!candidate.isFile) return null
        candidate
    } catch (_: Exception) {
        null
    }
}
