# 整库审查修复复验

对应[需求清单](../requirements/review-reliability.md)。

## Android

- `bash gradlew :app:assembleDebug :app:lintDebug` 通过。使用本地 Robolectric SDK JAR 运行 `:app:testDebugUnitTest`，588 项通过 583 项，5 项新增回归均通过。失败与审查基线相同，分别为 `ResponsiveGridContractTest` 的 1 项、`ThemePolishContractTest` 的 2 项、`VideoCardLayoutTest` 的 1 项，以及 `FullscreenLockInteractionTest` 的 Robolectric 初始化异常。
- #1 在 PocketTools 手机模拟器（API 35、1080×2400、深色）安装本轮 APK。停止应用进程后，用 `adb shell am start -W -n com.aiyifan.app/.feature.startup.StartupActivity --ez openDownloads true` 注入通知的启动目的地。确认冷启动前台为下载页，系统返回后前台为首页。从通知入口到启动页的参数传递由 Robolectric 验证。模拟器截图位于本地 `artifacts/review-reliability/android-api35-downloads-cold-start.png` 和 `artifacts/review-reliability/android-api35-downloads-back-home.png`。
- 设备待验证路径包括从通知栏实际点击、下载合集针对前一集续播、以及播放时断开有线或蓝牙耳机。

## HarmonyOS 与资源工具

- `node --test "HarmonyOS/tests/*.test.cjs"` 在 Node.js 22.23.5 下通过 3 组。覆盖有效空目录、无匹配和超过 12 个搜索结果、播放地址解析、第 201 个收藏及 0 秒续播记录。
- 模拟系统网络和文件 API，首次配置请求失败后下一次成功使用远端配置。强制刷新获得新播放地址。旧 Preferences 数据可读，原子替换失败后原收藏完整，重试和并行提交均保留记录。
- 本机缺少 DevEco Studio 和 HarmonyOS SDK。HAP 构建、ArkUI 播放器后台与拖动事件、真实文件迁移，以及手机和平板的浅深色界面待在 HarmonyOS 上复验。
- #8 在临时目录用仓库源图运行 `python3 tools/prepare_mine_header_images.py`，结果只包含 001、095、188 三张内置头图。旧生成副本被清理，其他文件保留。模拟下载响应连续返回 HTTP 503，脚本保存进度与失败清单并退出 1。

## 审查回归复验

- #4 在 `VideoPlaybackControllerTest` 中模拟播放返回 HTTP 403，重选时请求新地址。模拟无 HTTP 状态、HTTP 429 和 503，重选使用播放器已解析的地址，片源解析服务未收到额外请求。
- #7 用 `node --test HarmonyOS/tests/personal-store.test.cjs` 延迟文件替换。读取等待已排队的两笔写入，完成后同时看到新收藏和 0 秒进度。写入失败后读取上次提交成功的收藏。HarmonyOS 实机复验可在新增收藏或拖回 0 秒后立即返回「我的」，检查列表随提交结果更新。

## Android 1.0.2 稳定性与性能复验

范围见[整库审查修复 #9–#13](../requirements/review-reliability.md)。测试安装使用独立应用 ID，日志和截图在本机 `artifacts/maintenance-102/`。

### 构建与数据回归

运行 `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug`。主包版本为 1.0.2（3），调试包和设备测试包构建成功。752 项单测全部通过，无跳过。Lint 为 0 错误、141 条警告。设备测试按场景运行。为恢复设备测试包编译，同步了搜索页旧控件 ID、选集网格、搜索提交动作和骨架动画的测试。

- #9 用 `HistoryFailureDeviceTest` 注入 SQLite 读取异常。Pixel 7a（API 37）验证「我的」、追番、收藏可继续访问，历史页区分错误与空记录，点击重试恢复列表。离线页关闭本机片源后再点播放，历史查询和单集进度均失败时仍能播放首个可用下载。手机浅深色截图为 `history-error-{light,dark}.png`、`history-recovered-{light,dark}.png`。API 30 平板模拟器（800 × 1280，160 dpi）同路径截图为 `tablet-error-{light,dark}.png`、`tablet-recovered-{light,dark}.png`。
- #10 通过 `VideoDetailCacheTest` 依次写入 100 部影片，确认只保留最近使用的 64 部，验证过期边界、时钟回拨、同片合并与跨片并发。`FavoriteRefreshTest` 覆盖严格刷新、异常、取消以及移除后重加。
- #12 在 Pixel 7a 上用 500 部收藏模拟无变化检查，断言检查 500 次、读取收藏列表少于 10 次。单测验证一次移除 500 项仅持久化一次。用 `LargeHistoryDeviceTest` 验证 1 万条单集进度的去重计数、隐藏补位、追番类型过滤、数据库重开与迁移。

### 播放详情对比

- #11、#13 在 Pixel 7a 上向测试包的 Media3 索引预置 300 条已完成任务。详情仓库固定延迟 80 ms，使用同一段本地 MP4，每轮换影片 ID，释放旧播放实例，从启动详情页计至首帧回调，450 ms 后采样进程 PSS。各版预热一次，再取 5 次。记录下载索引 `getDownloads()` 调用次数，不计其他 SQLite 查询。数据见 `base-results.txt` 和 `post1-results.txt`，采样在并行加载与索引复用落地后进行。

| 指标 | 1.0.1 | 优化后 |
| --- | --- | --- |
| 首帧毫秒 | 475、526、512、568、544 | 317、318、283、329、296 |
| 每次打开完整索引读取 | 2 | 0 |
| PSS 中位数（KiB） | 306303 | 275755 |

该条件下首帧中位数由 526 ms 降至 317 ms，缩短 209 ms。两组内存采样均有波动且区间重叠，不能据此推断长期内存走势或真实网络提速。下载任务变更仍按 Media3 事件同步。

### 设备回归与限制

- Pixel 7a 单项验证了下载队列存储容量、暂停与恢复、离线听视频、断开片源后的悬浮窗返回、系统画中画、自动连播和标签切换。API 30 平板模拟器复测了历史重试、离线回退、搜索骨架和队列容量，另通过 MP4 中断续传与片源版本变化检查。
- Pixel 7a 上运行 `PlayerExperienceDeviceTest#extendedPlaybackAndScreenOffListening` 加 `-e extendedPlayback true`，同一段测试视频静音循环 150 秒再切到熄屏听视频 30 秒，每 10 秒检查播放状态和位置，18 次均通过。此用例会熄屏，仅手动启用。记录见 `long.txt` 和 `long-trace.txt`。
- 在 API 30 模拟器上播放本地 MP4 时关闭 Wi-Fi 和移动数据。两次间隔 42 秒的系统采样均显示无默认网络，恢复后获得新的默认网络，播放位置持续变化。见 `network-state.txt` 和 `network-samples.txt`。尚未覆盖真机在线流缓冲耗尽后重连，以及数小时连续播放。
- Pixel 7a 首轮组合测试在第二项标签切换时报告进程退出（`suite1.txt`），未取得异常堆栈。第一项已通过，第二项单独复跑通过。随后在 Pixel 7a 和 API 30 模拟器各跑三轮 `MainTabRetentionTest`，每轮两项在同一进程执行，12 次均通过（`pixel-tabs-1.txt` 至 `pixel-tabs-3.txt`、`tabs-1.txt` 至 `tabs-3.txt`）。Pixel 7a 上 `HistoryFailureDeviceTest` 四项组合也通过（`pixel-history-all.txt`）。首次退出未复现，原因仍待确认。
