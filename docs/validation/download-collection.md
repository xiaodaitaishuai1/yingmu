# Android 下载合集验收

[编号清单](../requirements/download-collection.md) · [设计基准](../design/download-collection.md)

## 复验步骤

1. 准备同一合集的不连续已下载剧集，以及一条未完成任务。从「下载」点合集，检查标题、行顺序、数量、大小和长标题换行。
2. 点任一已下载剧集，检查离线播放器收到对应的剧集，返回后仍在合集页。
3. 点「编辑」或长按某集，检查预选、全选、取消全选及删除数量。取消删除后保留选中状态。部分删除后仅移除选中项，删完后显示空状态。返回下载库时核对汇总和未完成任务。

设备用例为 `DownloadLibraryNavigationTest.collectionShowsCompletedEpisodesAndKeepsScrollWhenEditingAndDeleting`。通过 instrumentation 参数 `collectionTheme` 传 `light` 或 `dark` 检查两套主题。离线播放由 `OfflineDownloadDeviceTest.hlsIndependentAudioAndAesAndMp4PlayAfterSourceServerStops` 验证，该用例在模拟器的回环地址启动测试片源。

## 2026-12-07 验收记录

- 静态检查通过 `git diff --check`。
- 调试 APK 和设备测试 APK 通过 `:app:assembleDebug` 与 `:app:assembleDebugAndroidTest`。
- 下载模块 12 项本地测试通过 `:app:testDebugUnitTest --tests 'com.aiyifan.app.feature.download.*'`。通过本机 Robolectric 缓存运行。
- `:app:lintDebug` 通过，报告有 0 错误和 222 个警告。
- Android 15 手机与平板模拟器在深、浅色下通过合集导航和管理用例。用例验证暂停任务留在下载任务中，并覆盖长按、取消删除、部分删除、删完后的空状态及返回下载页。
- 手机模拟器将系统字号设为 1.3 倍后再次通过管理用例，长标题换行且与进度和大小分开显示。截图为 `artifacts/download-collection/phone-font-1.3/list.png`。
- 手机模拟器关闭本地测试片源后，从合集打开指定剧集，实际离线播放并返回合集页。测试片源收到的请求数保持不变。测试时临时关闭模拟器代理以访问回环测试片源。
- 设备截图在 `artifacts/download-collection/`，子目录为 `phone-dark`、`phone-light`、`tablet-dark`、`tablet-light`，各包含列表、编辑、确认删除和空状态截图。

## 审查问题复验

- 通过调试 APK、设备测试 APK、31 项下载和离线播放相关单测、Android Lint 及 `git diff --check`。
- 手机和平板的深浅色均通过合集导航用例。用例暂停第一项删除，离开并重新打开合集，确认待删除剧集在下载库汇总中被排除，在合集内不可播放或选中。随后注入单集超时，确认受影响项退出待删除状态，下一集仍成功删除。
- 同一用例检查正篇第 4 集与第 4.5 集的完整标题。截图和日志位于 `artifacts/download-collection-review/`，按设备和主题分目录。
- 平板模拟器通过关闭测试片源后的实际离线播放用例。一起运行的已有空库恢复用例因模拟器已有下载而跳过。

## 单行标题复验

- 调试 APK、设备测试 APK、下载模块单测、Android Lint 和 `git diff --check` 均通过。
- 在 Android 15 手机和平板模拟器的深、浅色主题，从下载页打开含长标题的合集。设备用例确认标题只有一行，两帧截图对比确认标题横向移动且返回、编辑按钮位置固定。
- 在手机模拟器用短标题重跑同一用例。两帧标题区域一致。各组截图在 `artifacts/download-collection-marquee/`，文件名为 `list.png` 和 `title-next-frame.png`。

## 平板宽度复验

- 调试 APK、设备测试 APK、12 项下载模块单测、Android Lint 和 `git diff --check` 均通过。
- 在 Android 15 手机和平板模拟器的竖屏深浅色，以及平板深色横屏，从下载页进入合集并切换编辑。设备测试确认顶栏、列表和底部编辑栏的宽度等于窗口宽度扣除左右系统安全区，列表两侧各留 16dp。
- 同一次测试返回下载页并打开「下载任务」作为对照。合集、编辑和下载任务截图位于 `artifacts/download-collection-width/`，分为 `phone-light`、`phone-dark`、`tablet-light`、`tablet-dark` 和 `tablet-landscape`。

## MP4 入队超时复验

- Aiyifan PiP API37 模拟器上，首个 MP4 超时时仍处于排队状态，`stopReason=0`，Media3 报告 `notMetRequirements=1`（网络），回环测试服务器收到 0 个请求。系统 HTTP 探测收到 204，HTTPS 探测超时。重连和临时调整探测设置后，系统仍未验证默认网络。测试后恢复了模拟器设置。
- 使用设备测试专用参数 `offlineLoopbackOnly=true` 运行同一用例。MP4、独立音轨 HLS 和 AES HLS 下载完成后关闭测试服务器，三种媒体均能离线播放，MP4 缩略图可解码。从下载合集打开剧集时，服务器请求数保持不变。测试结束后恢复 Media3 网络要求。

```powershell
adb shell am instrument -w -e class "'com.aiyifan.app.feature.download.OfflineDownloadDeviceTest#hlsIndependentAudioAndAesAndMp4PlayAfterSourceServerStops'" -e offlineLoopbackOnly true com.aiyifan.app.test/androidx.test.runner.AndroidJUnitRunner
```
