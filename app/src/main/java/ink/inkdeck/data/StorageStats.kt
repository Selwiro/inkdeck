package ink.inkdeck.data

import java.io.File

/** 应用私有数据的体积概览（字节）。 */
data class StorageStats(
    val collectionBytes: Long,
    val mediaBytes: Long,
    val backupBytes: Long,
    val safetyBytes: Long,
    val cacheBytes: Long,
) {
    val totalBytes: Long get() = collectionBytes + mediaBytes + backupBytes + safetyBytes + cacheBytes
}

object StorageStatsReader {
    fun read(ankiDir: File, backupsDir: File, safetyDir: File, cacheDir: File): StorageStats {
        fun sizeOf(dir: File): Long =
            if (!dir.isDirectory) 0L else dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

        val collection = ankiDir.listFiles()
            ?.filter { it.isFile }
            ?.sumOf { it.length() }
            ?: 0L
        return StorageStats(
            collectionBytes = collection,
            mediaBytes = sizeOf(File(ankiDir, "collection.media")),
            backupBytes = sizeOf(backupsDir),
            safetyBytes = sizeOf(safetyDir),
            cacheBytes = sizeOf(cacheDir),
        )
    }
}

/** CheckMedia 的结构化结果。 */
data class MediaCheckResult(
    val unused: List<String>,
    val missing: List<String>,
    val report: String,
    val haveTrash: Boolean,
)
