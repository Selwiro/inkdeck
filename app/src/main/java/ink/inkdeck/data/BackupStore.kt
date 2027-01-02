package ink.inkdeck.data

import android.content.Context
import androidx.core.content.edit
import java.io.File
import java.time.LocalDate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipFile

/** 导出类型：单牌组 .apkg 与整库 .colpkg。 */
enum class BackupKind(val prefix: String, val extension: String) {
    APKG("inkdeck-deck", "apkg"),
    COLPKG("inkdeck-collection", "colpkg"),
}

/** 一份写好的备份文件。 */
data class BackupFile(val file: File, val modifiedAt: Long, val sizeBytes: Long) {
    val name: String get() = file.name
    val path: String get() = file.absolutePath
}

/** 备份页展示用：保留清单（新→旧）与最后一次成功的自动备份日期。 */
data class BackupSummary(val files: List<BackupFile>, val lastSuccessDate: String?) {
    val latest: BackupFile? get() = files.firstOrNull()
}

internal const val BACKUP_PREFIX = "backup-"

/**
 * 保留最近 [BackupStore.MAX_BACKUPS] 份自动备份，其余 `backup-*.colpkg` 删除。
 *
 * 文件名带 `yyyy-MM-dd-HH.mm.ss`，按名字倒序就是按时间倒序；不依赖各文件系统的
 * mtime 精度。只碰 `backup-` 前缀的 `.colpkg`，不误删用户导出的文件。
 * 返回被删除的文件名（单测可断言）。
 */
fun pruneBackups(dir: File, keep: Int = BackupStore.MAX_BACKUPS): List<String> {
    if (keep <= 0) return emptyList()
    val backups = dir.listFiles()
        ?.filter { it.isFile && it.name.startsWith(BACKUP_PREFIX) && it.name.endsWith(".colpkg") }
        ?.sortedByDescending { it.name }
        .orEmpty()
    val obsolete = backups.drop(keep)
    obsolete.forEach { it.delete() }
    return obsolete.map { it.name }
}

/** 导出时给 SAF 的默认文件名，精确到秒避免连续导出同名覆盖。 */
fun exportFileName(kind: BackupKind, now: Date = Date()): String =
    "${kind.prefix}-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now)}.${kind.extension}"

/**
 * 自动备份的本地状态：
 * - 备份目录固定为应用私有 `files/backups`（不参与导出，卸载随数据清理）；
 * - 只持久化「最后一次成功日期」，App 每次启动/回到前台据此决定是否补今天的备份；
 * - 保留份数由 [pruneBackups] 执行，App 侧上限 5 份（比 rslib 默认分桶更严格）。
 */
class BackupStore(
    context: Context,
    preferencesName: String = "inkdeck_backup",
    backupDir: File = File(context.applicationContext.filesDir, "backups"),
) {
    private val prefs = context.applicationContext
        .getSharedPreferences(preferencesName, Context.MODE_PRIVATE)

    val backupDir: File = backupDir

    fun summary(): BackupSummary {
        val files = backupDir.listFiles()
            ?.filter { it.isFile && it.name.startsWith(BACKUP_PREFIX) && it.name.endsWith(".colpkg") }
            ?.sortedByDescending { it.name }
            ?.map { BackupFile(it, it.lastModified(), it.length()) }
            .orEmpty()
        return BackupSummary(files, prefs.getString(KEY_LAST_DATE, null))
    }

    /** 今天是否还没成功备份过。跨天/重启后自动重新变为 true。 */
    fun dueToday(today: LocalDate = LocalDate.now()): Boolean =
        prefs.getString(KEY_LAST_DATE, null) != today.toString()

    fun markSuccess(today: LocalDate = LocalDate.now()) {
        prefs.edit { putString(KEY_LAST_DATE, today.toString()) }
    }

    /** 测试与排障用：清掉「今日已备份」标记。 */
    fun resetMark() = prefs.edit { remove(KEY_LAST_DATE) }

    companion object {
        const val MAX_BACKUPS = 5
        private const val KEY_LAST_DATE = "last_success_date"
    }
}

/**
 * 恢复入口只接受 `.colpkg` 文件。
 *
 * `.apkg` 与 `.colpkg` 同为 zip 且内部都带 `collection.*`，只看内容无法区分；
 * 上游 ImportCollectionPackage 会接受 .apkg 并用其中子集替换整个集合，因此必须
 * 在进入恢复前按文件名后缀拦截。
 */
fun isColpkgFileName(name: String?): Boolean =
    name != null && name.endsWith(".colpkg", ignoreCase = true)

/** 只做容器级校验；真正的 schema/完整性检查由上游 ImportCollectionPackage 完成。 */
fun isValidColpkg(file: File): Boolean {
    if (!isColpkgFileName(file.name) || !file.isFile || file.length() == 0L) return false
    return runCatching {
        ZipFile(file).use { zip ->
            zip.entries().asSequence().any { entry ->
                entry.name == "collection.anki2" ||
                    entry.name == "collection.anki21" ||
                    entry.name == "collection.anki21b"
            }
        }
    }.getOrDefault(false)
}
