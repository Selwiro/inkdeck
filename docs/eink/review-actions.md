# 复习撤销与搁置（T034 / T036）

实测：2026-12-30，AVD `milenote`（Android 14 / API 34，1080×2400，420dpi，arm64），debug 构建 +
`FeatureBackendTest`（真实 rslib）。真机尚未复测。

## 交互与版式

- 答案面在四档评分条**上方**增加 48dp 高的辅助操作条：`撤销 | 搁置 | 搁置同笔记`，三段等宽；
  不占用四档评分主位。问题面只有存在撤销历史时才显示单独的 `撤销`。
- 无历史时 `撤销` 用灰色禁用态（`DISABLED_INK = #999999`、不可点），仍然保留该行位置避免版式跳动。
- 本轮最后一张评完后进入「这一轮结束了」完成页；完成页在 `返回牌组` 上方同样保留 `撤销`，
  解决「刚评完最后一张却无法撤回」的漏洞。
- 48dp 触控：辅助条按钮复用 `InkTouchText`（最小高度 48dp）；窄格横向内边距降到 `4.dp`，
  26sp 下 `搁置同笔记` 五个字也能完整显示。

## 撤销语义

1. 每次评分/暂停/搁置成功后，把「操作前的 `ReviewCard` 快照 + `ReviewQueue` 余量 + `Rating?`」
   压入 `ReviewSessionStore` 的内存栈 `ReviewUndoEntry`。
2. 点撤销 → `CollectionService.Undo`（`repository.undo()`）让 rslib 真正回退评分/暂停/搁置；
   不产生新的复习记录，统计与到期状态回到操作前。单测/集成：`FeatureBackendTest.undoRestoresReviewedCardAndAllowsRatingAgain`。
3. 成功后弹出本地栈顶，用快照把 `ReviewUiState` 直接设为 `Showing(card, counts, answerShown=true)`，
   回到刚才那张卡的答案面并重新显示四档按钮；评分操作还会调
   `ReviewSessionStore.revertRating(rating)`，通过 `ReviewSummary.without(rating)` 回退小结对应档位
   （不会小于 0，`ReviewSummaryTest` 覆盖）。
4. 可连续撤销，直到本地栈空 → 入口置灰；再点无效。模拟器上连续评 4 张（良好）+ 4 张（容易）后
   从完成页开始连续撤销 8 次：小结从 `good=6/easy=4` 回到 `good=2/easy=0`，界面回到第一张答案面且
   `撤销` 置灰；`shared_prefs/review_session.xml` 同步变化。
5. 撤销后 `submitting=false`、快照里的 `statesBytes` 仍是评分前状态，可立即再次评分/翻卡；
   `FeatureBackendTest` 与模拟器均验证「撤销后仍能正常评分」。

### 同步边界

- 本地栈只活在进程内，与 rslib 的 undo 栈同寿命；进程重启/语言切换重开后端后自然为空。
- 进入导入、备份与导出、暂停卡片等可能写库或重开集合的页面前，`MainViewModel` 会调用
  `reviewSession.clearUndo()`；换牌组或跨天时 `ReviewSessionStore.begin()` 也会清栈，
  防止「本地栈顶」和「后端 undo 栈顶」不是同一次操作。
- 若后端返回 `UNDO_EMPTY`，会清空本地栈并退出置灰状态，界面提示 `review_failed`。

## 搁置语义

- 调用 `SchedulerService.BuryOrSuspendCards`，显式 `mode=BURY_USER`（不是 `SUSPEND`）；
  rslib 中 `SUSPEND=-1`、`SCHED_BURIED=-2`、`USER_BURIED=-3`。
- 「搁置」只传 `card_ids=[当前卡]`；「搁置同笔记」只传 `note_ids=[当前笔记]`。
  注意 rslib 的 `SchedulerService` 在 `card_ids` 非空时会忽略 `note_ids`，两种模式必须分开传。
- 成功后立即 `loadNext()`，本轮队列不再出现该卡（及同笔记其它卡），且可用同一个撤销栈撤回。
- 次日恢复由 rslib 规则负责：模拟器上把系统日期从 2026-12-30 推到 2026-12-31 并重启，
  前一天被搁置的唯一待学卡 `runt` 重新出现在学习队列。`FeatureBackendTest.buryUsesUserBuriedQueueAndUndoRestores`
  用含 2 张卡的笔记验证单卡搁置、同笔记批量搁置（全部 queue=-3）与撤销恢复。

## 可复用代码位置

- `app/src/main/java/ink/inkdeck/data/ReviewSessionStore.kt`：`ReviewUndoEntry`、撤销栈、`revertRating`
- `app/src/main/java/ink/inkdeck/data/CardContent.kt`：`ReviewCard.noteId`、`ReviewSummary.without`
- `app/src/main/java/ink/inkdeck/data/AnkiRepository.kt`：`undo`、`hasUndoHistory`、`buryCard`
- `app/src/main/java/ink/inkdeck/ui/ReviewScreen.kt`：辅助操作条、完成页撤销入口、评分/暂停/搁置/撤销流程
- `app/src/main/java/ink/inkdeck/ui/InkLayout.kt`：`DISABLED_INK`、`InkTouchText(enabled, horizontalPadding)`
- 测试：`ReviewSummaryTest`（JVM）、`FeatureBackendTest`（undo / bury 用例）

## 已知限制

- 撤销历史只在当前进程与当前牌组当天有效，重启 App 后不能撤销更早操作（rslib undo 栈本来也不跨进程）。
- 搁置后「同笔记」按 rslib 的 `note_ids` 取该笔记全部卡片；卡片的其它笔记不受影响。
- 次日恢复依赖设备日期/rslib 调度日切换，未提供手动「取消搁置」入口；暂停卡片的恢复见 [library-pages.md](library-pages.md)。
