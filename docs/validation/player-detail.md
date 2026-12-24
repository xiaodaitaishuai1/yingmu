# 播放详情验收记录

[需求编号与原证据路径](../requirements/player-detail.md) · [设计基准](../design/player-detail.md)

## 2026-12-16 详情操作栏（#59、悬浮舱 #9）

Pixel 6（API 36，420 dpi 手机及 260 dpi 模拟平板宽度）浅深色检查通过。在线详情的收藏、分享、下载单行等宽，离线详情仅展示占满整行的已下载合集。截图位于 `artifacts/banner-player/{phone,tablet}-{light,dark}-{online,offline}.png`。本轮按用户要求以操作栏布局为验收范围。Debug 构建和布局单测通过，Lint 0 错误、139 条警告。全量设备测试包有既存的搜索及番剧资源引用编译错误，本轮使用临时配置单独编译相关设备测试。

以下汇总 2026-12-05 至 12-13 的验收。设备产物路径指向执行验收时的本地工作区。播放控件复验使用仓库中的 [PlayerExperienceDeviceTest](../../app/src/androidTest/java/com/aiyifan/app/feature/video/PlayerExperienceDeviceTest.kt) 和项目的[设备测试流程](../android-development.md#构建与验证)。

## 番剧数据源体验对齐、样式统一与阻尼弹性抽屉（#67–#75）

- 2026-12-12 使用 API 35 手机模拟器 PocketTools（1080×2400 / 420 dpi）与平板模拟器 TabletTest（1600×2560 / 320 dpi），在浅色与深色主题下分别完整执行 [AnimeSourceAlignmentDeviceTest](../../app/src/androidTest/java/com/aiyifan/app/feature/video/AnimeSourceAlignmentDeviceTest.kt)，四种设备与主题组合全部通过。
- 详情页核对换源摘要卡片、收藏按钮、分享按钮统一采用 `@color/chip_bg` 底色与 `1dp @color/outline` 描边；查源进度显示 `"正在查找数据源 · 2/4"` 顺接圆角站点图标流（`0` 完成无孤立冒号）；失败遮罩「重试」按钮在明暗主题下均保持纯白高对比度文字与半透明描边。
- 数据源弹窗核对分段模式滑块（自动匹配／手动查找）、顶栏自动重选与更新配置、可用源置顶高亮卡片与「当前使用」徽标、底部可折叠不可用分组及行内单站重试、手动查找绑定与后续切集偏移记忆回放。
- 下载弹窗核对移除「仅当前集／当前集及之后／全选可用」快捷筛选栏，单列有标题条目与纯序号网格单元均与选集弹窗统一配色，且复选框、集号、标题与状态标签均通过像素级垂直居中断言（偏差 ≤ 2.5dp）。
- 全局底部弹窗核对按内容高度自适应停靠锚点、顶限边界与系统侧滑返回：3 集短弹层采用自然高度单锚点；120 集长弹层在手机与 640dp 限宽平板上均默认停靠约 58% 半屏锚点（底部主操作按钮完整可见），顶栏上滑快扫按速度投射以临界阻尼弹簧（`ζ = 1.0`）吸附至约 90% 全展开锚点，到达最高锚点后继续上拉保持硬性顶限绝不越界拉伸，适度下滑回落至半屏锚点，继续下滑或触发系统边缘侧滑返回均以弹簧收起关闭且不误退宿主页面。数据源弹窗点击展开折叠的「不可用或暂无当前集（7）」及「手动查找」点击条目展开 36 集剧集时，弹层均自动弹簧升高至适配锚点并将新展开内容滚入视口，无需手动上滑。手机模拟器同步通过 `AnimePlaybackUiDeviceTest`、`DownloadSelectionSheetTest`（3 项，含全面屏手势导航边缘侧滑返回关闭弹窗）、`MineBottomSheetTest`（2 项）与 `PlayerExperienceDeviceTest#animeSkipSettingsCanBeSavedBeforeFirstPlayback` 回归。
- 截图覆盖 `01` 至 `13` 全流程（含 `12-source-failed-auto-expanded` 与 `13-source-manual-episodes-auto-expanded`）。全量本地单测 646 项（含 `BottomSheetSpringPhysicsTest` 与 `SpringSheetFrameLayoutTest`）、`:app:lintDebug`、`:app:assembleDebug`、`:app:assembleDebugAndroidTest` 与 `git diff --check` 全部通过。

### 2026-12-13 选源与抽屉回归（#68、#69、#71、#72、#75）

- 在 API 35 的 PocketTools 和 TabletTest 上分别运行 `AnimeSourceAlignmentDeviceTest`，手机、平板的浅色和深色组合均通过。使用受控站点和本地视频，截图位于 `artifacts/detail-page/anime-source-recovery/{phone,tablet}/{light,dark}/`。
- 下载选源页等待首轮查源完成后点击受限站点重试，确认请求计数增加一次。模拟切换线路查询失败，返回后核对原线路、已选集和不可用集。播放页依次模拟缺集、加载失败和恢复，连续两次点击「重试」后成功播放目标集。
- 在半屏下载弹窗的剧集列表内连续上滑一次，断言抽屉到达最高锚点且网格已滚离顶部。对照 `10-download-grid-spring-half.png` 和 `14-list-swipe-expanded.png` 核对滚动位置及底部按钮。
- 653 项本地单测通过，覆盖共享查询取消后的接手、30 分钟过期补集、同名线路自动匹配与手动偏移、手动搜索切站、解析超时判定和嵌套滚动。Debug 应用与设备测试 APK 构建通过，Android Lint 0 错误、9 项依赖版本提示。

### 2026-12-13 番剧失败提示与自动重选（#76）

- API 35 手机 PocketTools、平板 TabletTest 上执行 `AnimeSourceAlignmentDeviceTest`，浅色、深色均通过。平板首次执行有 Android 系统无响应弹窗拦截手势，冷启动模拟器后使用同一测试包完整复验通过。
- 手动绑定前两集后切到缺失的第 3 集，详情页视频中央只显示居中的「重试」，标题下可见换源摘要。进入全屏后点击「切换数据源」打开右侧选源面板，退出全屏后恢复单按钮。截图位于 `artifacts/detail-page/anime-failure-actions/{phone,tablet}/{light,dark}/` 下的 `09-failure-overlay.png` 和 `15-failure-fullscreen.png`。
- 受控站点补齐第 3 集后点击「重试」，核对自动重选清除该番剧的手动绑定、重新发起查询并解析第 3 集。模拟加载失败后再次重试，确认第 3 集播放成功。Debug 应用和测试包构建、653 项本地单测及 Android Lint 通过。

## 本剧跳过时间

- 2026-12-10 使用 API 35 模拟器 PocketTools（1080×2400 / 420 dpi）和 TabletTest（1600×2560 / 320 dpi）。手机深色、平板浅色各通过 5 项设备用例。手机浅色、平板深色以 1.5 倍字号各通过 1 项横竖屏拖动定位用例。
- 播放 20 秒测试片，从竖屏和全屏的播放器菜单打开「设置本剧跳过时间」。开始播放后读数从 `00:02` 更新至 `00:03`。拖至约 40% 后连续移动至约 60%，确认松手前播放器已先后进入 7–9 秒和 11–13 秒区间。松手后保持暂停，标记值取播放器位置，并核对截图中的帧时间与弹窗读数。
- 复验首播前隐藏标记卡、同一弹窗在进度可用时显示、横竖屏跳过时长分行、提示的位置、手动校验、保存、关闭放弃和恢复默认。窄抽屉用例通过模拟可用状态切换确认卡片隐藏和恢复时保留手动草稿。媒体通过本地测试片播放，线上片源缓冲未单独测量。
- 截图和设备日志位于 `artifacts/detail-page/series-skip-timeline/{emulator-5554,emulator-5556}/{light,dark}/`。主要证据为 `series-skip-scrub-portrait.png`、`series-skip-scrub-fullscreen.png`、`series-skip-before-playback.png` 和 `series-skip-manual-fullscreen.png`。复验使用 `PlayerExperienceDeviceTest` 的 `seriesSkipTimelineTracksPlaybackAndSeeksTheVideoBeforeRelease`、`animeSkipSettingsCanBeSavedBeforeFirstPlayback`、`seriesSkipSettingsPersistAndWarningFollowsThePlayer`、`seriesSkipMarkersSaveFromBothPlayerSizesWithoutKeyboard` 和 `narrowDrawerKeepsTimeFieldsAndNumberedEpisodesReadable`。
- 静态检查通过 `git diff --check`。Debug 应用、设备测试 APK 和 Android Lint 通过，`SeriesSkipMarkersTest` 与 `AutoSkipPolicyTest` 共 15 项本地单测通过。

### 跳过时间审查复验（#66）

- API 35 手机（1080×2400 / 420 dpi）和平板（1600×2560 / 320 dpi）在浅色和深色各通过 3 项设备用例。竖屏和全屏从 2 秒开始播放，核对弹窗读数随实际进度更新，再拖至约 40% 和 60%，确认松手前视频画面已定位。松手后保持暂停，标记写入对应时长。
- `narrowDrawerKeepsTimeFieldsAndNumberedEpisodesReadable` 注入有进度但不支持定位的状态，核对滑块只读且标记可用。按钮绘制后将样本从 2.000 秒推进至 2.600 秒，确认点击时填入按钮显示的 2 秒。真实在线不可定位片源待实测。
- Debug 应用 APK、设备测试 APK、Android Lint 和 `git diff --check` 通过。`VideoPlaybackControllerTest`、`SeriesSkipMarkersTest`、`AutoSkipPolicyTest` 共 86 项本地单测通过，覆盖拖动中不写入历史、松手后只写入最终位置（含零点）及取消后恢复起点。
- 截图和日志位于 `artifacts/detail-page/series-skip-review/{emulator-5554,emulator-5556}/{light,dark}/`。通过 `PlayerExperienceDeviceTest` 的 `seriesSkipTimelineTracksPlaybackAndSeeksTheVideoBeforeRelease`、`seriesSkipMarkersSaveFromBothPlayerSizesWithoutKeyboard` 和 `narrowDrawerKeepsTimeFieldsAndNumberedEpisodesReadable` 复验，传入 `playerTestTheme=light` 或 `dark`。

## 追番 HLS 中插广告（#62）

- Pixel 6（Android 16，API 36）复验《FX战士久留美》第 1 集海星「播放Ⅰ」和「播放Ⅱ」、第 2 集「播放Ⅰ」及《学生会也有洞！》第 2 集「播放Ⅰ」。四个样本在已知广告点续播后落到正片接点，拖动到接点前能继续播放并越过接点。第 1 集「播放Ⅰ」净时长为 23 分 15 秒。「播放Ⅱ」只移除了 08:16.663 到 08:33.129 的广告。
- `OfflineDownloadDeviceTest.animeHlsSkipsAdInDownloadsAndExistingOfflineCache` 使用记录请求的测试服务验证新下载的广告分片请求数为 0，服务关闭后新下载和已有缓存均能续播并拖动。
- `OfflineDownloadDeviceTest.animeHlsResumesAfterProcessRestart` 先以 `-e hlsAdColdPhase seed -e hlsAdColdPort 38137` 生成暂停任务，停止应用进程后再以相同端口和 `-e hlsAdColdPhase resume` 恢复。恢复后的任务沿用已保存的规则版本并完成下载，两次的广告分片请求数均为 0。

## 番剧加载与复播（#53、#54）

- Android Studio `salt_x86`（API 36）在线验证《FX战士久留美》第 1 集和第 2 集。首播查询和第 2 集缓冲时均有中央圆形指示。回到列表再进详情及停止进程后重开，第 1 集恢复播放。播放器在已存线路失效时仍可退回自动匹配。
- `artifacts/detail-page/rounded-actions-and-replay/episode-2-load.png` 记录切集缓冲，`artifacts/detail-page/rounded-actions-and-replay/phone-light.png` 记录匹配，`artifacts/detail-page/rounded-actions-and-replay/replay-page.png` 和 `artifacts/detail-page/rounded-actions-and-replay/replay-process.png` 记录复播。另在同一模拟器运行 `AnimePlaybackUiDeviceTest`，覆盖两种主题、暂停手选、连播和失败回退，1 项通过。
- 构建、Android Lint 和 120 项相关单测通过。用例检查首播和切集的状态顺序、手选取消旧请求、同一集成功后跳过站点查询、首帧前的缓存状态及线路失效回退。

## 2026-12-07 番剧自动选源（#52）

- Pixel 7a（Android 17，API 37）使用受控片源和 Media3 播放本地测试视频，浅色和深色各走一遍首播、暂停时手选、自然播完连播、手选线路解析失败后的回退。片源弹窗与播放共用三次站点查询，回退和手选均保留 1.2 秒进度。截图位于 `artifacts/detail-page/anime-source-selection/pixel-7a/`。
- 首个站点延迟 1.8 秒后返回 403，最高优先级站点延迟 50 毫秒返回。下表记录两种主题的实测范围，单位为毫秒。回退的选源时间含首次解析失败及 1 秒等待。线上片源延迟待实测。

| 场景 | 等到候选开始解析 | 成功候选解析 | 解析完成至首帧 | 首帧总耗时 |
| --- | ---: | ---: | ---: | ---: |
| 首播 | 53–56 | 25–26 | 82–94 | 161–175 |
| 手选线路 | 6–7 | 24 | 112 | 142–143 |
| 连播下一集 | 53–55 | 25–26 | 57–85 | 138–163 |
| 失败后换源 | 1033–1043 | 26–28 | 142–162 | 1201–1233 |

- `:app:assembleDebug`、`:app:assembleDebugAndroidTest` 和 `:app:lintDebug` 通过。全量单测 579 项通过 578 项，唯一失败为既有的 `ResponsiveGridContractTest`，该测试仍检查导航页调用 `fitGridSpansToWidth`。选源定时、记忆站点、订阅更新取消及线路回退用例均通过。
- 真机复验运行 [AnimePlaybackUiDeviceTest](../../app/src/androidTest/java/com/aiyifan/app/feature/video/AnimePlaybackUiDeviceTest.kt)，耗时见 `adb logcat -d -s AnimePlaybackFixture:I`。

## 2026-12-05 初版修复

| 测试 | 结果 |
|------|------|
| EpisodeCardWidthPolicyTest | 9/9 通过 ✅ |
| EpisodePickerLayoutTest | 12/12 通过 ✅ |
| :app:compileDebugKotlin | 通过 ✅ |
| :app:assembleDebug | 通过 ✅（13M） |

### 设备验证（`emulator-5554`，PocketTools，1080x2400）

| 编号 | 验证项 | 结果 | 截图 |
|------|--------|------|------|
| #2a | 轨道左端：首卡片左缘与标题同一条线 | ✅ 通过 | `artifacts/detail-page/verify/06-left-edge-zoom.png` |
| #2b | 轨道右端：卡片淡出到 page_bg，非硬裁切 | ✅ 通过 | `artifacts/detail-page/verify/05-right-edge-zoom.png` |
| #3 / 居中 | 切到第 2 集后当前集滚到视口正中 | ✅ 通过 | `artifacts/detail-page/verify/07-skip-sheet.png` |
| #4 | 「自动跳过片头片尾」副标题有真实数值 | ✅ 显示「片头 00:00」 | `artifacts/detail-page/verify/04-detail-scrolled.png` |
| #5 | 手机 3 列 / 平板 5 列 | ✅ 两侧均通过 | `artifacts/detail-page/verify/11-picker-phone.png`、`artifacts/detail-page/verify/23-tablet-picker.png` |
| #6 | 播放中时间轴三段 | ✅ 通过（修复后） | `artifacts/detail-page/verify/29-tablet-timeline-fixed.png`、`artifacts/detail-page/verify/32-timeline-zoom.png` |

`SeriesSkipMarkers` 的 5 项单测通过。#6 核对了同一集、有效时长和进度、无播放错误等标记条件。平板播放中打开本剧设置时，时间轴和标记按钮可用。后续以 #12、#13 的入口和布局为准。

## 2026-12-05 播放详情状态与选集

- Android 15 模拟器分别按 1080×2400 / 420 dpi 手机配置及 1600×2560 / 320 dpi 平板配置运行浅色和深色验收。
- 受控数据源首次请求保持挂起，确认骨架透明度变化，向上滑动后正文保持隐藏且滚动位置为 0。随后返回 I/O 失败，点击「重试」重新进入骨架，第二次请求成功后显示正文。
- 打开「全部选集」，手机有标题 2 列、只有序号 3 列，平板样本分别为 4 列和 5 列。有标题样本验证了换行及末尾完整呈现。
- 截图与临时验收用例位于 `artifacts/detail-page/states/`。用例通过 AndroidJUnitRunner 注入可控的详情响应，覆盖真实 Activity 布局与手势。在线片源服务和真机未纳入本轮验收。
- `:app:assembleDebug`、`:app:lintDebug` 与 `git diff --check` 通过。全量单测共 559 项，558 项通过。剩余 1 项是画中画锁定测试，Robolectric 在进入断言之前初始化字体时报 `FileSystemAlreadyExistsException`，用 Java 17 单独复查仍复现。

## 2026-12-05 选集标题与播放器跳过设置

- Android 15 模拟器在手机和平板尺寸下分别验证浅色、深色。截图位于 `artifacts/detail-page/skip-settings/`。
- 详情页隐藏两项设置入口。通过齿轮打开实际设置窗口，验证开关即时持久化，并打开本剧设置。
- 验证选集长标题显示两行且第二行省略。弹窗验证预填、标记、非法秒数拦截、保存及恢复默认草稿。
- 构建、Lint、相关单测 99 项和 diff 检查通过。原设备测试的空闲等待未返回，使用直接操作窗口控件的验收用例复测通过。全屏和真实片源未纳入这次复测。

## 2026-12-05 收藏与选集交互

- Android 15 模拟器按手机和平板尺寸验证浅色和深色。测试片包含 32 集可选数据。收藏前后比较图标像素与文字，验证填充态。
- 在轨道上注入左右滑动，验证两侧卡片分别居中及边界停止。选中后手动滑开，再触发播放器状态更新，轨道保持该位置。到列表首尾分别验证单侧渐变。
- 手机录屏逐帧检查选集弹窗的进入和退出。背景亮度在多帧变化，面板在同一位置改变透明度。
- 构建、Lint、相关单测 103 项与 `git diff --check` 通过。录屏、截图和临时验收用例位于 `artifacts/detail-page/rail-interactions/`。

## 2026-12-06 选集渐隐与时间轴

- Android 15 模拟器按手机和平板尺寸分别验证浅色与深色。选集轨两侧采样检查卡片像素从完全显示过渡到透明，确认详情列展示完整轨道宽度，首末集仍可抵达。
- 通过播放器齿轮进入本剧设置，验证进度条两端显示片头和片尾时长，标记和手动输入能立即更新标签。
- Debug 构建、Lint、40 项相关单测与 `git diff --check` 通过。截图和临时设备验收用例位于 `artifacts/detail-page/edge-fade-timeline/`。

## 2026-12-06 审查修复

- Android 15 模拟器在手机和平板尺寸、浅色和深色下通过验收。末集结束后点击卡片重新播放，挂起片源解析时横滑仍可用并阻止选集，解析完成后恢复点击。含 `4K` 的条目显示集号。
- Debug 构建、Lint 和 115 项相关单测通过。截图和验收用例位于 `artifacts/detail-page/review-fixes/`。

## 2026-12-06 审查修复复验（#23–#25）

- API 35 模拟器，手机 1080×2400 / 420 dpi、平板 1600×2560 / 320 dpi，两种主题均通过。受控番剧详情验证未绑定播放器时可点击齿轮、开启自动跳过并保存片头时间。本地测试视频验证全正片轨道及两端零值、手动滑出选中集再从弹窗选回居中、播放位置和暂停状态保留。
- 设备用例位于 `PlayerExperienceDeviceTest.kt`，分别为 `animeSkipSettingsCanBeSavedBeforeFirstPlayback`、`seriesSkipSettingsPersistAndWarningFollowsThePlayer` 和 `episodeRailCentersSelectionFromEitherSideAndPreservesUserScroll`。截图位于 `artifacts/detail-page/review-followup/`。
- `git diff --check`、`assembleDebug`、`assembleDebugAndroidTest` 和 `lintDebug` 通过。单测使用本地 SDK 依赖，Robolectric 的 API 35 与 API 28、34 分批运行均通过。混合运行时，画中画用例在 API 35 的 Robolectric 字体初始化阶段遇到 `FileSystemAlreadyExistsException`。

## 画面横滑、进度预览和画面比例（#56–#58）

- Android 15（API 35）手机 1080×2400 / 420 dpi、平板 1600×2560 / 320 dpi，分别验证浅色和深色。截图位于 `artifacts/detail-page/seek-preview-picture-mode/`。
- `PlayerExperienceDeviceTest.portraitAndFullscreenSeekPreviewAndPictureMode` 使用回环 HTTP Range MP4，核对松手前播放位置、左右跳转、取消、暂停状态、不同时间点的真实缩略图、卡片跟随、三种缩放尺寸及退出全屏后保留选择。同一测试类的 `hlsScrubbingShowsTargetTimeWithoutThumbnail` 验证 HLS 的目标时间和松手跳转。原竖屏和全屏手势用例在四种设备与主题组合中均通过。
- `OfflineDownloadDeviceTest.hlsIndependentAudioAndAesAndMp4PlayAfterSourceServerStops` 在手机验证源服务器关闭后仍可从 MP4 离线缓存抽帧。手机也通过竖屏及全屏进入系统画中画的两项回归用例。商业在线片源的实际缩略图覆盖率待实测。
- 调试 APK、设备测试 APK、Android Lint、播放模块 191 项单测和 `git diff --check` 通过。
- #57 取消场景复验在 API 35 手机和平板的浅色、深色四种组合均通过。`resizingPlayerCancelsScrubBeforeRelease` 在拖动中调整播放器高度，确认松手保持原进度且再次拖动可定位。`changingScrubTargetDisconnectsStalledPreviewRange` 让回环服务器挂起旧缩略图响应，确认切换目标后 1 秒内断开旧连接并显示新缩略图。手机深色另通过 MP4、HLS 和离线下载回归。截图位于 `artifacts/detail-page/seek-preview-cancellation/`。

## 播放控件、手势和抽屉（#26–#30）

- `:app:assembleDebug`、`:app:assembleDebugAndroidTest`、`:app:lintDebug` 和 31 项相关单测通过。
- API 35 手机 1080×2400 / 420 dpi、平板 1600×2560 / 320 dpi，以本地测试视频分别跑浅色、深色。每个组合通过 `fullscreenDrawerAndPlaybackGestures` 和 `seriesSkipMarkersSaveFromBothPlayerSizesWithoutKeyboard`。核对了竖屏底栏、全屏倍速与选集抽屉、纯集号列数、双击隐藏工具栏、横竖屏 2× 与松手恢复、分秒同行、零值占位、标记及保存。平板也通过 `nextBrightnessLockAndResume` 回归。
- #26 已检查选集底部弹窗的最终布局，进出动效尚未逐帧录制。#28 的有标题单列规则已通过单测，设备用例使用纯集号。截图位于 `artifacts/detail-page/player-controls/android/`，按手机、平板及主题查阅。
- 复验时运行上述两个 `PlayerExperienceDeviceTest` 方法，传入 instrumentation 参数 `playerTestTheme=light` 或 `dark`。首次使用全屏的模拟器需先确认 Android 的全屏说明。

### 跳过时间占位复验（#30）

- 2026-12-11 在 Pixel 6（1080×2400）与 TabletTest 模拟器（1600×2560），均为 API 35，分别用浅色和深色主题运行 `PlayerExperienceDeviceTest#seriesSkipMarkersSaveFromBothPlayerSizesWithoutKeyboard`。四种组合均通过。展开空值面板或在全屏点击「恢复默认」后，四个分秒输入框都显示 `00`，标记和保存均通过原有测试断言。
- 截图位于 `artifacts/detail-page/player-controls/android/{phone,tablet}/{light,dark}/`，文件名为 `series-skip-empty-portrait.png` 与 `series-skip-empty-fullscreen.png`。

## 播放器布局审查复验（#31–#36）

- Debug 应用包、测试包、Android Lint、30 项相关单测及 `git diff --check` 通过。
- API 35 手机深色与平板浅色各通过 6 项设备用例。覆盖竖屏、全屏和应用内小窗的定时暂停状态、首次番剧详情回填后的全屏选集、有标题选集、全屏末集双击重播、88dp 紧凑播放器播放和暂停、跳过时间和窄抽屉。
- 手机深色以 1.5 倍系统字体再次通过窄抽屉用例。272dp 宽的跳过设置可完整显示 `999` 分与 `59` 秒以及同行标记。选集同时核对了播放中和已下载两种状态下的三位集号。
- 设备截图位于 `artifacts/detail-page/player-controls/review/`。复验使用 `PlayerExperienceDeviceTest` 中的 `animeSkipSettingsCanBeSavedBeforeFirstPlayback`、`compactControlsPlayAndPause`、`narrowDrawerKeepsTimeFieldsAndNumberedEpisodesReadable`、`fullscreenDrawerAndPlaybackGestures`、`seriesSkipMarkersSaveFromBothPlayerSizesWithoutKeyboard` 和 `sleepTimerDialogSharesCountdownAcrossPortraitFullscreenAndMini`。

## 播放器工具栏、菜单和手势（#37–#41）

- Debug 应用包、设备测试包、Android Lint、177 项播放模块单测及 `git diff --check` 通过。单测使用本地 Robolectric SDK 缓存。
- API 35 手机深色和平板浅色各通过 6 项设备用例。覆盖单击显隐、隐藏与显示状态下双击、末集重播、全屏抽屉、竖屏菜单直接调速、关闭连播后的自然结束、跨播放形态定时暂停、紧凑播放和画中画。两侧长按时核对了 2× 提示所属视图、播放速率与松手恢复。
- 手机浅色和平板深色各补测 2 项，横竖屏手势和竖屏菜单均通过。截图位于 `artifacts/detail-page/player-toolbar/`。复验可在 `PlayerExperienceDeviceTest` 中运行 `portraitGesturesAndPlaybackMenu`、`fullscreenDrawerAndPlaybackGestures`、`sleepTimerDialogSharesCountdownAcrossPortraitFullscreenAndMini`、`compactControlsPlayAndPause`、`pipLayoutFillsWindowAndRestoresAfterRepeatedCallbacks` 和 `animeSkipSettingsCanBeSavedBeforeFirstPlayback`。

## 播放器代码审查复验（#42–#44）

- 调试 APK、设备测试 APK、Android Lint、177 项播放模块单测及 `git diff --check` 通过。全屏锁交互在本地 Robolectric API 28 与 API 34 的独立运行中通过。
- API 35 模拟器使用 840×1866 / 420 dpi 手机（320dp 宽）与 1600×2560 / 320 dpi 平板。浅色和深色各跑一次 `PlayerExperienceDeviceTest#playbackReviewRegressions`，四个组合均通过。手机深色和平板浅色各通过 `fullscreenDrawerAndPlaybackGestures`、`portraitGesturesAndPlaybackMenu` 和 `compactControlsPlayAndPause`。
- 将首集暂停在片尾跳过点前 1 秒，长按越过阈值并确认未请求下一集，松手恢复 1.25× 和暂停。将末集播完后双击，核对从设定的 7 秒处继续及工具栏仍隐藏。再显示控件并退出全屏，核对全屏键仍在底栏右侧且空箭头消失。截图位于 `artifacts/detail-page/player-review-fixes/`，按设备与主题归档。

## 播放器菜单与动效（#45–#48）

- 调试 APK、设备测试 APK、Android Lint 和 177 项播放模块单测通过。
- API 35 手机（1080×2400 / 420 dpi）和平板（1600×2560 / 320 dpi）在浅色和深色下通过 `fullscreenDrawerAndPlaybackGestures` 与 `portraitGesturesAndPlaybackMenu`。核对了两种方向的倍速提示高度、白色总时长、全屏菜单位置、点视频关闭抽屉，以及竖屏菜单中连续排列的三项操作。
- 定时暂停、跳过时间标记、首次播放前选集及切换番剧线路也通过回归。截图按设备和主题存放在 `artifacts/detail-page/player-panel-motion/`。手机深色的 `portrait-picker-motion.mp4` 记录了选集进入和退出，逐帧可见视频顶部从原位变暗、恢复，选集面板沿竖直方向移动。
- 手机关闭系统动画后，两个横竖屏菜单与手势用例仍通过。

## 播放器手势、定时暂停和选集安全区（#49–#51）

- 调试 APK、设备测试 APK、Android Lint、177 项播放模块单测及 `git diff --check` 通过。
- API 35 手机和平板分别在浅色、深色下各通过 5 项设备用例。`fullscreenDrawerAndPlaybackGestures` 核对第二次触屏仍可长按进入 2×，以及第二次抬手才开始播放。`sleepTimerDialogSharesCountdownAcrossPortraitFullscreenAndMini` 在横竖屏的同一轮退场连点两个定时选项，核对最终采用首次选择。
- `narrowDrawerKeepsTimeFieldsAndNumberedEpisodesReadable` 向抽屉派发 80dp 的模拟右侧挖孔内边距，核对列表重新布局、从两列改为一列。设备截图按主题与设备存放在 `artifacts/detail-page/player-review-followup/`。

## 系统画中画（#55）

- Android Studio API 37 模拟器使用 1080×2400 / 420 dpi 手机和 1600×2560 / 320 dpi 平板配置。平板横屏通过设备旋转触发。两种配置的浅色和深色均从竖屏详情与横屏全屏回到桌面，确认小窗显示完整视频，详情标题隐藏。截图位于 `artifacts/detail-page/system-pip/emulator-api37/`。
- `systemPipContainsOnlyVideoAndReturnsToDetail` 在小窗中主动重建播放页，核对新页面的详情区隐藏且播放器铺满窗口。`systemPipFromFullscreenContainsOnlyVideo` 核对展开后回到横屏。两项都通过系统菜单暂停、继续并展开，检查剧集和进度。
- 手机的重复布局回调与关闭系统画中画权限回归通过。调试包、设备测试包、Android Lint 和 12 项播放器布局及生命周期单测通过。

## 2026-12-23 Home 返回详情页回归（#84）

- 修复 `VideoPlayerActivity.onUserLeaveHint` 在系统画中画被拒时自动调用应用内小窗的问题。按 Home 离开时保留主播放器布局，返回键主动进入应用内小窗的路径不变。
- 新增 `PlayerExperienceDeviceTest#launcherReturnRestoresPortraitDetailWhenSystemPipIsDenied`，覆盖竖屏详情页的当前集、进度、主播放器挂接和应用内小窗隐藏状态；原有横屏全屏回归用例继续保留。
- `:app:assembleDebug`、目标播放器单元测试和 `:app:lintDebug` 通过。全量 Android instrumentation 仍会被既有测试源码引用的缺失资源 ID 阻塞，包括 `episodePreviewScroll`、`searchSkeletonText`、`anime_search_source`、`episodePreviewContainer` 等。本次使用临时 source set 仅编译播放器设备测试及其 FixtureServer，未修改这些无关测试。
- 在 Android Studio Device Manager 的可见模拟器 `soloRootAndroid11`（API 30，序列号 `emulator-5574`）上通过 `launcherReturnRestoresPortraitDetailWhenSystemPipIsDenied`、`launcherReturnRestoresFullscreenWhenSystemPipIsDenied`、`systemPipContainsOnlyVideoAndReturnsToDetail` 和 `systemPipFromFullscreenContainsOnlyVideo`。模拟器当前未配置 HTTP 代理，这些用例使用本地 FixtureServer，未访问线上接口。
- 竖屏 Home 返回后的验收截图位于 `artifacts/player-home-return/home-return-portrait-detail.png`，画面显示主播放器、详情区和第 02 集仍在，应用内小窗未出现。
- 按后续真机要求，在 Pixel 6（Android 14，序列号 `19121FDF6001XB`）上重新安装 Debug 包并通过同一组 4 个播放器设备用例。真机系统代理为 `:0`，本次用例同样只使用本地 FixtureServer。真机截图位于 `artifacts/player-home-return/pixel6-home-return-portrait-detail.png`。

## Android 播放详情移除相关推荐（#82，原编号 #56）

- Pixel 7a（API 37）在手机默认配置（1080×2400、420 dpi）和平板模拟配置（1600×2560、320 dpi）下分别通过浅色、深色复验。使用 `PlayerExperienceDeviceTest#episodeRailCentersSelectionFromEitherSideAndPreservesUserScroll` 打开 30 集的普通影片详情，核对评论为空时正文在选集轨后仅保留 24dp 底部内边距，并验证横滑、切集及从全部集数面板回到当前集。截图存于 `artifacts/detail-page/remove-related-recommendations/` 下的 `phone-light`、`phone-dark`、`tablet-light` 和 `tablet-dark`。
- 在同一真机上用 `persistedDownloadPlaysInFreshProcess` 的 `seed` 阶段于修改前版本（`d5a9b63`）完成下载，覆盖安装修改后版本，再用 `play` 阶段确认已下载影片能在新进程中离线续播、跳转进度且无播放错误。截图为 `artifacts/detail-page/remove-related-recommendations/downloads-cold-offline.png`。
- 调试 APK、设备测试 APK、Android Lint 和 15 项详情、首页缓存及离线下载专项单测通过。全量单测运行 583 项，其中 4 项界面契约断言失败，同样的断言在 `d5a9b63` 复现（`ResponsiveGridContractTest` 1 项、`ThemePolishContractTest` 2 项、`VideoCardLayoutTest` 1 项）。

## 复验详情、跳过时间与选集回中

启动 API 35 手机或平板模拟器，然后在仓库根目录运行以下命令。分别在浅色和深色重复设备检查。

```sh
rtk proxy bash gradlew :app:connectedDebugAndroidTest \
  '-Pandroid.testInstrumentationRunnerArguments.class=com.aiyifan.app.feature.video.PlayerExperienceDeviceTest#animeSkipSettingsCanBeSavedBeforeFirstPlayback,com.aiyifan.app.feature.video.PlayerExperienceDeviceTest#seriesSkipSettingsPersistAndWarningFollowsThePlayer,com.aiyifan.app.feature.video.PlayerExperienceDeviceTest#episodeRailCentersSelectionFromEitherSideAndPreservesUserScroll'
```

核对首次播放前可保存跳过设置、零跳过时仍显示时间轴及左右标签、从弹窗重选当前集时回到视口中央。按[界面工作流](../conventions/ui-workflow.md)保留截图。

## 2026-12-09 听视频返回画面（#59）

- `OfflineDownloadDeviceTest#offlineListeningSkipsMissingDownloadAndReturnsToTheCurrentEpisode` 在离线听视频页跳过未下载的一集，定位后立即返回。修复前详情页恢复时播放器视图没有绑定播放实例。修复后确认详情页回到前台，保留当前下载剧集、4 秒进度和暂停状态，并重新绑定视频画面。
- API 35 手机模拟器通过上述离线用例及 `PlayerExperienceDeviceTest#listenVideoContinuesWithAudioOnlyAndReturnsToVideo`。离线用例使用回环服务器，运行时临时停用模拟器 HTTP 代理，测试结束后恢复原设置。

## 2026-12-21 听视频集数与视觉优化（#83）

- 在 Pixel 7a（API 37）上验证听视频页显示「第 01 集 · 共 2 集」，打开「全部选集」弹层并切换到第 02 集；页面集数立即更新，返回播放详情页后仍为 `qa-second`。重复选择当前集保留原进度与暂停状态，非法集数不会改变当前会话，解析失败会恢复原集并保留进度。
- `PlayerExperienceDeviceTest#listenVideoShowsEpisodePickerAndSwitchesSelectedEpisode` 通过；系统字体放大至 1.5 倍后再次执行该用例通过，当前集入口、标题和选集弹层仍可操作。
- `PlayerExperienceDeviceTest#listenVideoContinuesWithAudioOnlyAndReturnsToVideo` 在手机浅色、手机深色配置通过，确认听视频仅选择音频轨、上一集／下一集可用状态正确、Home 后继续播放、媒体通知可返回听视频页、返回详情页恢复当前集与播放状态。
- `OfflineDownloadDeviceTest#offlineListeningSkipsMissingDownloadAndReturnsToTheCurrentEpisode` 通过，确认离线状态只允许已下载剧集，方向切集跳过缺失下载，返回详情页恢复当前下载剧集、进度和暂停状态。
- 手机使用物理配置 1080×2400、420 dpi；平板使用模拟配置 1600×2560、320 dpi。浅色、深色截图分别保存在 `artifacts/detail-page/listen-video-episodes/phone/light/`、`phone/dark/`、`tablet/light/`、`tablet/dark/`，每张为 `01-listen-video.png`。平板用例在产出目标页截图后的后续横竖屏清理阶段未自动退出，已单独终止测试进程；目标页截图与手机功能用例不受影响，设备尺寸和密度已恢复为物理值。
- `OfflinePlaybackControllerTest` 与 `ListenVideoLayoutTest` 覆盖在线任意选集、当前集重复选择、离线下载限制、无效集数、失败回滚和页面布局约束。

## 系列作品与相关推荐双区块及页内回退栈（#77–#80）

### 2026-12-16 推荐分类、番剧季数与重试回归

- Android 的 `CatalogRelatedScorer` 与 HarmonyOS 的 `RelatedCatalog` 优先核对来源和分类标签。以 `videoType=2` 的《庆余年 第二季》为例，电视剧候选归入 TV，鸿蒙详情走影视目录搜索，不请求 Animeko 或 Bangumi。
- 鸿蒙目录番剧先匹配完整标题，再匹配等价季数。当第一季排在第二季前面时，第二季仍使用自己的条目查询。仅找到第一季时保留前作，跳过其他季的条目级请求。当前季的等价标题从两个区块排除。
- 鸿蒙 `VideoPageSession` 保存当前请求标识。用 Node 提取播放页方法并模拟详情请求超时，按 A → B → C → 重试 → 返回 B → 重试操作，C 和返回后的 B 各失败一次。实际请求顺序为 A、B、C、C、B、B，两次重试后回退栈分别为 [A, B] 和 [A]。
- Android 新增 Robolectric 测试，从 `PlayerFeedbackController.showTransient` 入口核对 `TextView.postDelayed`。默认延时为注入的 2800 ms，显式指定 900 ms 时按该值调度，传入 `null` 时不调度。
- Android 调试构建、Lint 和下列 6 个测试类共 37 项通过，未跳过用例。HarmonyOS 的 7 个测试文件共 18 项通过（2026-12-17 复测：8 个文件 20 项通过）。本轮未做设备和视觉复验。当前环境无 DevEco Studio 与 Hvigor，鸿蒙原生构建和设备验收仍待完成。

```bash
rtk proxy bash gradlew :app:assembleDebug :app:lintDebug :app:testDebugUnitTest \
  --tests '*RelatedVideosRepositoryTest' --tests '*VideoPlayerBackBehaviorTest' \
  --tests '*PlayerFeedbackControllerTest' --tests '*VideoPlayerLayoutTest' \
  --tests '*PlayerFeedbackDelayTest' --tests '*PlayerDetailPresentationTest'
rtk proxy node --test "HarmonyOS/tests/*.test.cjs"
```

### 原始验收记录（70ae464）

- **构建、单测与静态检查**：
  - Android：`:app:assembleDebug`、`:app:lintDebug`、`RelatedVideosRepositoryTest`（6 项，覆盖系列词干防误伤、番剧关联与去广告推荐、影视双区块去重重排、无标签 `videoType=0` 短剧与 `videoType=1` 电影分类评分、缓存 TTL/并发合并/空结果不落缓存/取消传播）、`VideoPlayerLayoutTest`（13 项）、`VideoPlayerBackBehaviorTest`（5 项，含回退栈环路折叠与 `restoreFromEntries` 恢复校验）、`PlayerFeedbackControllerTest`（6 项，含状态机默认延时校验）共 30 项单测及 `git diff --check` 全部通过。
  - HarmonyOS：`node --test "HarmonyOS/tests/*.test.cjs"`（含 `related.test.cjs` 与 `home-repository-related.test.cjs` 共 7 个测试文件 / 14 项用例，覆盖短剧 `type=8` 嵌套 fallback 解析、番剧三级补齐链路、无标签候选类型判定、真 LRU 淘汰、同 key 并发请求合并、可恢复异常 `hilog.warn` 记录及 `VideoPageSession` 三通道异步代次守卫）全部通过；28 个 ArkTS/TS 模块相对导入及所有新增/修改源码文件 ≤ 500 行检查（`VideoPage.ets` 486 行、`HomeRepository.ets` 484 行、`RelatedCatalog.ts` 500 行；存量 `VideoPlayerActivity.kt` 未增长）通过。因当前 macOS 环境未安装 DevEco Studio 与 HarmonyOS 模拟器，`#80` 保持 `已修`，待在配置签名的 DevEco 环境做真机/模拟器运行复验。
- **Android 模拟器实机路径与视觉验收（API 35，`emulator-5554`）**：
  - 由于当前会话未挂载 `mobile-mcp` 且未安装 `android` CLI，改用 `adb` + `uiautomator dump` 控件树定位与 `screencap` 原始截图完成全路径验收，结束后已将屏幕尺寸与密度重置为初始值。
  - **手机浅色（1080×2400 / 420 dpi）**：从追番页打开《孤独摇滚！》，核对选集轨下方依次呈现「系列作品 · 共 2 部」（《电影 孤独摇滚！星之足迹》标 `前传`、《孤独摇滚！第二季》标 `续集`）与「相关推荐」3 列海报网格（《街角魔族》《漫画女孩》《摇曳露营△ 第二季》等 12 部同口味番剧，无广告条目且不与系列作品重复），见 `artifacts/detail-page/related-recommendations/phone/light/01-anime-series-and-related.png`。
  - **单实例就地切换与环路去重回退栈**：在《孤独摇滚！》点击推荐卡《街角魔族》，确认单 `VideoPlayerActivity` 实例内滚回顶部并加载出《街角魔族》及其续集《街角魔族 2丁目》（`02-inplace-switch-target.png`）；按系统返回键立即回退至《孤独摇滚！》（`03-back-popped-previous.png`）。
  - **影视与短剧千片千面验证**：打开电影《在浪中》（`04-catalog-tv-related.png`）、罪案短剧《大事件》（`05-short-drama-crime.png`，推荐《反诈·猎蜂者》《夜行法医》《她的罪名》《危城关系》《自首真相》等罪案剧）与古装短剧《胜意昭华》（`06-short-drama-costume.png`，推荐《昭华复》《贵妃欺人太甚》《天命·成凰》《梦回缘》等古装剧），确认无系列作品时自动隐藏「系列作品」区块，且不同题材影片推荐列表完全差异化。
  - **手机深色与平板（1600×2560 / 320 dpi，`sw800dp`）深浅色**：打开《命运石之门》，确认手机深色下「系列作品 · 共 3 部」（《负荷领域的既视感》《命运石之门 0》《聪明睿智的认知计算》）右侧显示透明边缘渐隐（`phone/dark/01-anime-series-and-related.png`）；平板浅色与深色下「相关推荐」自动切换为 4 列 × 3 满行（共 12 部科学 ADV / 科幻悬疑番剧，见 `tablet/{light,dark}/01-anime-series-and-4col-related.png`）。
