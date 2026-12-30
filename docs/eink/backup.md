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
| 页面本身 | 备份页两页（自动备份 / 导出），顶部返回、底部 `PagerBar` 与音量键翻页 | 18 / 22 / 26sp 在 1080×2400 模拟器上两页均完整显示；长路径自动换行 |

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

# 备份页：设置（第 2 页）→ 备份与导出 → 第 1 页看时间/路径，音量下翻到第 2 页点导出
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
- `app/src/main/java/ink/inkdeck/MainViewModel.kt`：`ensureDailyBackup` / `backupNow` / `startExport`
- `app/src/main/java/ink/inkdeck/ui/BackupScreen.kt`：两页备份/导出界面
- 测试：`BackupStoreTest`（JVM）、`FeatureBackendTest`（`exportsApkgWithSchedulingAndMedia`、`exportsColpkgAndImportsIntoFreshCollection`、`createBackupWritesColpkgToFolder`、`dailyBackupPolicyPersistsAcrossInstancesAndResetsNextDay`）

## 已知限制

- 自动备份只在 App 回到前台时检查；当天没打开过 App 就没有那天的备份，没有引入 WorkManager / 后台任务。
- `CreateBackup` 生成本身不含媒体的 `.colpkg`；需要连媒体一起迁移时用备份页的「导出整库 .colpkg」。
- 自动备份与导出默认落在应用私有目录 / 用户 SAF 选定的位置，不联网、不上传；卸载会带走私有备份。
- 备份页第 1 页长期显示最近一份自动或手动备份，未提供逐份恢复入口（恢复/回迁用桌面 Anki）。
