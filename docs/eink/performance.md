# 性能基线（T066）

环境：2026-12-31，AVD `milenote`（Android 14 / API 34，arm64，1080×2400），debug 构建。
**不是 InkPad X 真机数据**；耗时含 Kotlin↔Rust protobuf 调用与仓库层处理，不含 Compose 首帧/解码/渲染。

## 运行

```sh
# 1000 卡（默认）
./gradlew connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=ink.inkdeck.data.PerformanceBenchmarkTest

# 10000 卡
./gradlew connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=ink.inkdeck.data.PerformanceBenchmarkTest \
  -Pandroid.testInstrumentationRunnerArguments.count=10000
```

结果在 `adb logcat -d | grep PERF`（`System.out`）。测试类：`app/src/androidTest/java/ink/inkdeck/data/PerformanceBenchmarkTest.kt`。
种子数据通过 `AddNotes` 批量写入，耗时不计入下面的仓库调用。

## 结果（单次运行，非 P50/P95）

| 操作 | 1000 卡 | 10000 卡 | 50000 卡 |
|---|---:|---:|---:|
| `cardsPage` 第一页（首次，ID 缓存冷） | 10 ms | 25 ms | 61 ms |
| `cardsPage` 第二页（命中 ID 缓存） | 7 ms | 5 ms | 4 ms |
| `searchCards` 第一页（首次） | 9 ms | 23 ms | 50 ms |
| `searchCards` 第二页（命中缓存） | 6 ms | 6 ms | 11 ms |
| `reviewQueue(1)` + `prefetchNextCard` | 6 ms | 6 ms | 6 ms |
| `checkMedia` | 10 ms | 20 ms | 66 ms |
| 进程堆（操作前 → 操作后） | 10 → 11 MB | 34 → 36 MB | 7 → 9 MB* |

## 结论与限制

- 1 万卡下分页/搜索仍在几十毫秒内；命中 ID 缓存后约 5-6ms。结果只说明**仓库层**调用，不代表页面首帧。
- 没有 T054 优化前的同机基线，不能把差值全部归因于缓存；缓存页与首次页也不同（第 1 页 vs 第 2 页）。
- 5 万卡已测（2027-01-01，单次）：分页首 61ms / 缓存 4ms；搜索首 50ms / 缓存 11ms；媒体检查 66ms；堆 7→9MB*。
- *每次测试使用独立临时集合，堆数字受 GC/测量时机影响，不能直接横向比较；真机（双核老 CPU / 低内存）仍未测。
- `SchedTimingToday` 每次评分前后各调用的开销、图片解码/音频准备耗时未包含在本基准。
