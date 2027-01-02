# AnkiWeb 同步测试记录（T073，二期）

环境：AVD `milenote`（Android 14 / API 34，arm64，1080×2400），debug 构建；日期 2027-01-01。
真机未验证。

## 自动化

- `./gradlew testDebugUnitTest`：**91 项通过**（T074 收尾时为 87 项；含 `SyncEngineTest` 7 项：登录/登出、普通同步+媒体、全量下载安全备份与替换、全量上传、下载失败回退、中止、登录失败）。
- `./gradlew connectedDebugAndroidTest`：**41 项通过**（含 `SyncAuthStoreTest` 加密存储）；正常运行时真实账号用例因没有凭据文件而自动跳过。
- `SyncLoginIntegrationTest` 需要真实 AnkiWeb 账号；只有把本机 `ankiweb-test.env`（仓库外、权限 600）临时推到应用 cache 才会执行，测后删除，不进入 CI、不写日志。

一次真实账号验证命令（凭据文件不展示）：

```sh
# 推入 app cache（仅本地、测后删除；不要提交该文件）
adb shell run-as ink.inkdeck sh -c 'cat > /data/user/0/ink.inkdeck/cache/ankiweb-test.env' < .tmp/ankiweb-test.env
adb shell am instrument -w -e class ink.inkdeck.data.SyncLoginIntegrationTest \
  ink.inkdeck.test/androidx.test.runner.AndroidJUnitRunner
```

结果：`OK (1 test)`，耗时约 9.6 秒；测试内 `SyncLogin` 取得非空 hkey，随后 `SyncCollection`（空测试账号）按返回方向完成全量同步/普通同步并等待媒体状态，无异常。

## 模拟器冒烟

- [x] 设置第 3 页出现「AnkiWeb 同步」入口（收尾调整后），18sp/26sp 下无裁切。
- [x] 进入同步页显示邮箱/密码输入与登录按钮（未登录时）；无 `FATAL EXCEPTION`。
- [x] `./gradlew testDebugUnitTest` / `connectedDebugAndroidTest` 通过。
- [x] 在 UI 中手动输入测试账号/密码登录成功；点击「立即同步」得到「没有需要同步的更改」；点击「退出登录」回到登录页且密码输入框已清空（修复了退出后密码仍留在输入框的问题）。
- [ ] 未手动点按取消/全量确认/媒体进度；未在 26sp 小屏逐页核对同步页。

## 未验证 / 遗留

- [x] 已验证两个真实设备/两个方向：A 端写入 1 张卡 → FULL_UPLOAD → B 端空库 → FULL_DOWNLOAD，B 拿到 1 张卡。
- 关键发现：AnkiWeb 首次同步会返回账号专属 `new_endpoint`；全量上传/下载和媒体同步必须立即使用新地址，否则会报 `HttpError 400 missing original size`。已改为先保存/切换 endpoint，再显式调用媒体同步（不再使用 SyncCollection 内置的旧地址媒体任务）。
- 已验证 `new_endpoint` 首次同步路径；未验证真实 `FULL_SYNC` 双选项、`server_message`、媒体同步失败/取消后的文件状态。
- 未做大量媒体/慢网络/断网重试；未做普通同步 `LatestProgress` 阶段的实时 UI 更新（引擎已封装，UI 目前只显示集合/媒体两态）。
- 同步错误已按 NETWORK/AUTH/SERVER/OTHER/INTERRUPTED 分类做三语映射；`serverMessage` 原文仍直接展示。
- 仅手动同步；后台自动同步未实现，符合已确认范围。

## 凭据与隐私

- 测试账号文件：项目根 `.tmp/ankiweb-test.env`（不在 `work/app` 仓库、权限 600），仅本机使用。
- App 只保存加密后的 hkey/endpoint/用户名，不保存密码；`allowBackup=false`。
- 模拟器 `/data/local/tmp` 与 app cache 中的临时凭据副本在测试后已删除。
