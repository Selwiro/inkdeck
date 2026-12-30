# 第三方组件与许可清单（Inkdeck 0.1.0）

本文件与 `app/src/main/java/ink/inkdeck/data/ThirdPartyNotices.kt`、设置 → 关于页保持同步。
新增、升级或移除依赖时，三处一起改；`ThirdPartyNoticesTest` 会检查关键许可证仍在清单里。

## 随 APK 分发的运行时组件

| 组件 | 版本 | 许可证 | 源码 / 许可来源 |
|---|---|---|---|
| Anki Rust 后端（rslib）与桥接 | 26.09.4（`rslib/build-android.sh` 固定 tag） | AGPL-3.0-or-later | <https://github.com/ankitects/anki>；许可全文见仓库根 `LICENSE` |
| rslib-bridge（本仓库 JNI 桥） | 同当前提交 | AGPL-3.0-or-later | 本仓库 `rslib/bridge/` |
| AndroidX Core KTX | 1.18.0 | Apache-2.0 | <https://developer.android.com/jetpack/androidx> |
| AndroidX Lifecycle（runtime-ktx / viewmodel-ktx） | 2.11.0 | Apache-2.0 | <https://developer.android.com/jetpack/androidx> |
| AndroidX Activity Compose | 1.11.0 | Apache-2.0 | <https://developer.android.com/jetpack/androidx> |
| Jetpack Compose（BOM 2026.09.00：ui / foundation / runtime） | 由 BOM 决定 | Apache-2.0 | <https://developer.android.com/jetpack/compose> |
| Protocol Buffers Java（protobuf-java） | 3.25.5 | BSD-3-Clause | <https://github.com/protocolbuffers/protobuf> |
| Kotlin 标准库、kotlinx.coroutines（经 AndroidX / Compose 传递引入） | Kotlin 2.4.21；coroutines 由依赖解析决定 | Apache-2.0 | <https://kotlinlang.org>、<https://github.com/Kotlin/kotlinx.coroutines> |

## 仅测试期使用（不进入 APK）

| 组件 | 版本 | 许可证 |
|---|---|---|
| JUnit 4 | 4.13.2 | EPL-1.0 |
| AndroidX Test Runner | 1.6.2 | Apache-2.0 |
| AndroidX Test Ext JUnit | 1.2.1 | Apache-2.0 |

## 预留条目（0.2 计划，尚未随 APK 分发）

| 组件 | 计划版本 | 许可证 | 来源 |
|---|---|---|---|
| JLaTeXMath（LaTeX 渲染，T041） | 0.2 待定 | GPL-2.0-or-later | <https://github.com/opencollab/jlatexmath> |
| 内置开源字体 | 0.2 选型后登记 | 待定（随选定字体登记） | 选型时补录字体名称、版本与许可全文 |

## 许可全文

- GNU AGPL-3.0-or-later：仓库根 [`LICENSE`](../../LICENSE)
- Apache License 2.0：[`Apache-2.0.txt`](Apache-2.0.txt)
- BSD 3-Clause：[`BSD-3-Clause.txt`](BSD-3-Clause.txt)
- GNU GPL-2.0（为 JLaTeXMath 预留）：[`GPL-2.0.txt`](GPL-2.0.txt)

关于页展示运行时组件与预留条目的名称、许可证和上游地址，并允许复制本项目的源码与发布页地址。
