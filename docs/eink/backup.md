# 导出与自动备份（T033）

实测：2026-12-30，AVD `milenote`（Android 14 / API 34，1080×2400，420dpi，arm64），debug 构建；
另用 `FeatureBackendTest` 在真实 rslib 上验证导出/导入往返。真机尚未复测。

## 策略总表

| 策略 | 实现 | 观察 / 结论 |
|---|---|---|
| 每日自动备份 | `MainActivity.onResume` → `MainViewModel.ensureDailyBackup()`；`BackupStore.dueToday()` 读 `inkdeck_backup.last_success_date`；未备份过今天则后台调用 `CollectionService.CreateBackup(backup_folder, force=true, wait_for_completion=true)` | 首次启动生成 `files/backups/backup-2026-12-30-18.43.46.colpkg`；点备份页或多次重启当日不再新增；把模拟器日期推进到 12-31 后重启，自动新增 `backup-2026-12-31-20.00.14.colpkg` 并更新日期 |
| 保留最近 5 份 | 每次自动/手动备份后调用 `pruneBackups(dir, keep=5)`：按 `backup-*.colpkg` 文件名倒序保留 5 份，删最旧；不碰用户导出文件 | 单测 `BackupStoreTest` 用 7 份备份验证删除最早 2 份、保留非备份文件；rslib 自身的分桶清理先跑，App 侧再收紧到 5 份 |
| 手动备份 | 备份页第 1 页「立即备份」走同一 `CreateBackup` + 裁剪逻辑，并写成功日期 | 第 1 页显示最近备份时间（`yyyy-MM-dd HH:mm`）与完整路径、已保留份数 |
| 导出当前牌组 `.apkg` | `ImportExportService.ExportAnkiPackage`，选项 `with_scheduling=true`、`with_deck_configs=true`、`with_media=true`、`legacy=false`；`limit.deck_id` 为当前牌组，未选牌组时 `limit.whole_collection` | 模拟器导出 6 张卡；zip 内含 `collection.anki2`、`collection.anki21b`、`meta`、`media` 与 6 个媒体条目；导入新集合并显式 `with_scheduling=true` 后卡片数、到期、间隔、复习次数、队列一致，媒体文件存在 |
| 导出整库 `.colpkg` | `ImportExportService.ExportCollectionPackage(out_path, include_media=true, legacy=false)` | zip 含 `collection.anki2` / `collection.anki21b` / `meta` / `media` / 媒体条目；rslib `ImportCollectionPackage` 可导入到新目录并保留卡片与媒体 |
| 后台串行 | 导出/备份都在 `AnkiRepository.withBackend` 的单线程后端执行器上跑；`MainViewModel` 的 `viewModelScope` 协程持有任务；`.apkg/.colpkg` 先写 cache 临时文件，再在 `Dispatchers.IO` 整文件拷贝到 SAF uri | 保存后立刻返回牌组/复习页可正常显示卡片；再进入备份页可见「已导出…」；失败只在备份页显示「导出失败：…」，不弹窗、不阻塞复习 |
| 页面本身 | 备份页三页（自动备份 / 导出 / 从备份恢复），顶部返回、底部 `PagerBar` 与音量键翻页 | 18 / 22 / 26sp 在 1080×2400 模拟器上三页均完整显示；长路径自动换行 |

## 恢复（T050，2027-01-02 收尾验证）

- 入口：备份页第 3 页。可列本机最近 3 份自动/手动备份（`files/backups/backup-*.colpkg`），
  也可用「选择 .colpkg 文件」走 SAF 选外部文件（`OpenDocument`，`*/*`）。
- 两个入口最终都走 `MainViewModel.restoreInternal`：先用 `isValidColpkg` 做容器校验
  （要求 `.colpkg` 后缀 + 非空 + zip 内含 `collection.anki2/anki21/anki21b` 之一），
  再导出当前库到 `files/safety/safety-<毫秒>.colpkg`（含媒体，保留最近 2 份），
  然后调 `ImportExportService.ImportCollectionPackage`（rslib 会解到临时集合、校验 schema/完整性后
  原子替换，失败保留旧集合）；失败时再尝试用安全备份恢复一次。成功后清空搜索/撤销状态、回到牌组首页。
- **只接受 `.colpkg`**：恢复选择器是 `*/*`，而 `.apkg` 与 `.colpkg` 同为 zip、都带 `collection.*`，
  上游 `ImportCollectionPackage` 会接受 `.apkg` 并用其中的子集集合替换整库（实测选中 `.apkg`
  直接“恢复成功”，会丢其它牌组）。因此 `isValidColpkg` 现在要求文件名以 `.colpkg` 结尾（不区分大小写），
  SAF 路径先通过 `ContentResolver` 查询 `OpenableColumns.DISPLAY_NAME`（拿不到则回退 `uri.lastPathSegment`），
  不符合时在复制/生成安全备份之前就失败，文案「请选择 .colpkg 备份文件。」（三语）。
  重命名成 `.colpkg` 的 `.apkg` 无法仅凭容器内容识别，仍由上游按集合包处理——这是路径限制，不是校验漏洞。
- 验证（AVD milenote API 34，1080×2400，debug）：
  - 导出整库 → SAF 保存到 Download（117,924 字节）→ 恢复页选它 → 回到首页 6 张卡仍在，新增 117,924 字节安全备份；
  - 9 字节非 zip 的外部 `.colpkg` → 「恢复失败：这不是有效的备份包。」，停留恢复页，旧集合不变，不生成安全备份；
  - 容器合法但 `collection.anki2` 是垃圾数据的外部 `.colpkg` → 先导出安全备份，上游校验失败后显示
    「恢复失败：IMPORT_ERROR: 此文件不是有效的 .apkg 文件。」（上游 Fluent 文案写 `.apkg`，前缀已本地化），
    回退后仍 6 卡 / 6 媒体；
  - 选择 `.apkg` → 修复后提示「请选择 .colpkg 备份文件。」，不生成安全备份、不改变集合。
- 已知边界：上游在**媒体恢复阶段**中途失败的文件回退未单独构造样本验证；恢复整库会把包内媒体合并进
  现有 `collection.media`，包外多余媒体不会被删（会以未引用媒体出现，可用媒体与空间页清理）。
- 复现：

```sh
# 干净安装并导入样例后：设置 →（第 3 页）备份与导出 → 第 2 页导出 .colpkg 到 Download
# 第 3 页「选择 .colpkg 文件」→ 搜索并选择导出的文件 → 自动恢复并回首页
adb shell run-as ink.inkdeck ls -l files/safety
# 失败路径：把非 zip 内容写成 corrupt.colpkg 推到 /sdcard/Download，再走同一入口
adb shell 'printf "not-a-zip" > /sdcard/Download/corrupt.colpkg'
```

## 关键坑：整库导出会关闭集合

`BackendImportExportService.ExportCollectionPackage` 会 `lock_open_collection()` 后把集合
`take()` 走并 `export_colpkg` 内部 `close()`。调用返回后后端已经没有打开的集合，但
`AnkiBackend.collectionOpen` 仍为 true，下一次任何集合操作都会报
`INVALID_INPUT: CollectionNotOpen`（模拟器上连续两次导出 colpkg 时复现）。

修复：`AnkiRepository.exportColpkg` 在 `finally` 中调用新增的
`AnkiBackend.reopenCollection()`（清除缓存标志后重新发 `OpenCollection`）。
`FeatureBackendTest.exportsColpkgAndImportsIntoFreshCollection` 连续导出两次并立刻取学习队列作为回归。

## 复现步骤（模拟器）

```sh
cd work/app && INKDECK_ALIYUN=1 ./gradlew :app:installDebug
adb shell am force-stop ink.inkdeck && adb shell am start -n ink.inkdeck/.MainActivity
adb shell run-as ink.inkdeck ls -l files/backups
adb shell run-as ink.inkdeck cat shared_prefs/inkdeck_backup.xml

# 备份页：设置（第 3 页）→ 备份与导出 → 第 1 页看时间/路径，音量下翻到第 2 页点导出
# SAF 默认保存到 Download；导出后：
adb shell ls -l /sdcard/Download | grep inkdeck

# 跨天：关闭自动时间、改日期后重启
adb shell settings put global auto_time 0
adb shell date 123120002026.00   # MMDDhhmmYYYY.ss，示例为次日
adb shell am force-stop ink.inkdeck && adb shell am start -n ink.inkdeck/.MainActivity
adb shell run-as ink.inkdeck ls -l files/backups
adb shell settings put global auto_time 1
```

## 可复用代码位置

- `app/src/main/java/ink/inkdeck/data/BackupStore.kt`：`pruneBackups`、`exportFileName`、`BackupStore`（日期与目录）
- `app/src/main/java/ink/inkdeck/data/AnkiRepository.kt`：`exportApkg` / `exportColpkg` / `createBackup`
- `app/src/main/java/ink/inkdeck/rslib/AnkiBackend.kt`：`reopenCollection()`（整库导出后重开）
- `app/src/main/java/ink/inkdeck/MainViewModel.kt`：`ensureDailyBackup` / `backupNow` / `startExport` / `restoreFromFile` / `restoreFromUri` / `queryDisplayName`
- `app/src/main/java/ink/inkdeck/ui/BackupScreen.kt`：三页备份/导出/恢复界面
- `app/src/main/java/ink/inkdeck/data/BackupStore.kt`：`isColpkgFileName`、`isValidColpkg`（后缀 + 容器校验）
- 测试：`BackupStoreTest`（JVM，含 `isValidColpkgRequiresColpkgExtension`）、`FeatureBackendTest`（`exportsApkgWithSchedulingAndMedia`、`exportsColpkgAndImportsIntoFreshCollection`、`createBackupWritesColpkgToFolder`、`dailyBackupPolicyPersistsAcrossInstancesAndResetsNextDay`）

## 已知限制

- 自动备份只在 App 回到前台时检查；当天没打开过 App 就没有那天的备份，没有引入 WorkManager / 后台任务。
- `CreateBackup` 生成本身不含媒体的 `.colpkg`；需要连媒体一起迁移时用备份页的「导出整库 .colpkg」。
- 自动备份与导出默认落在应用私有目录 / 用户 SAF 选定的位置，不联网、不上传；卸载会带走私有备份。
- 恢复页只列本机最近 3 份自动/手动备份（超出提示「仅显示最近 3 份」），其余需从备份目录取文件用桌面 Anki 或外部 SAF 恢复。
- 恢复入口只接受 `.colpkg`；`.apkg` 需走导入页（不会替换整库）。
- 安全备份保留最近 2 份，位于 `files/safety`，仅在恢复成功后按名称清理。
