# 原生后端句柄的生命周期（T049）

实测：2026-12-30，AVD `milenote`（Android 14 / API 34，arm64），debug 构建；真机未复测。

## 问题

`AnkiBackend` 的普通调用走 Kotlin `synchronized`，但导入期间的
`CollectionService.LatestProgress` / `SetWantsAbort` 故意绕过这把锁（否则进度轮询会被导入阻塞）。
旧桥接实现把 `jlong` 当裸 `Box<Backend>` 指针：`close()` 在 Rust 侧 `drop(Box::from_raw(handle))`，
并发中的 `run_service_method` 仍解引用同一个地址，存在 use-after-free 风险。`@Volatile`
只保证句柄值可见，不能保证指针指向的对象仍存活。

## 实现

- `rslib/bridge/src/lib.rs`：全局 `Mutex<HashMap<i64, Arc<Backend>>>` 注册表。
  - `externalOpenBackend` 用原子自增分配句柄，把 `Arc::new(backend)` 放进注册表。
  - `externalRunMethod` 在锁内 `get(&handle).cloned()` 取出 `Arc`，释放注册表锁后再执行
    `run_service_method`；整个调用期间对象由这个 `Arc` 持有。
  - `externalCloseBackend` 从注册表 `remove`，在途调用持有的 `Arc` 会让实际释放延迟到
    最后一个调用返回；没有在途调用时立即释放。
  - 句柄不存在/已关闭时抛 `RslibException`（消息「后端句柄已关闭」），不再解引用。
- `AnkiBackend.close()`：在 `synchronized(this)` 内先 `closeCollection()`，再把 Kotlin
  侧 `handle` 置 0 并调用原生 close；普通 `callBytes` 仍在同一把锁上串行。
  `callConcurrent` 仍不加锁，但读到旧句柄时 Rust 侧安全返回错误。
- 普通调用继续由 `AnkiRepository` 的单线程 executor 串行；`callConcurrent` 只用于
  `LatestProgress` / `SetWantsAbort`。

## 验证

- `app/src/androidTest/java/ink/inkdeck/rslib/BackendLifecycleTest.kt`：
  4 个线程持续调用 `LatestProgress`，主线程循环 50 次 `close → open → openCollection`；
  断言无非 `RslibException` 异常，关闭后的新调用得到 `RslibException` 而不是崩溃。
- 2026-12-30 在 AVD API 34 上：`./gradlew connectedDebugAndroidTest` 33 项全部通过；
  `./gradlew testDebugUnitTest` 73 项通过。
- 改桥接后需重新执行 `./rslib/build-android.sh`（默认 arm64-v8a + armeabi-v7a）并重新安装 APK；
  `.so` 不入库。

## 限制

- 只验证了模拟器；InkPad X（Android 8.1 / armeabi-v7a）尚未复测。
- 该方案保证原生对象存活，不解决「导入取消过早、进度处理器尚未建立」的语义问题（见 T047）；
  `SetWantsAbort` 仍可能被上游在导入开始时清掉。
