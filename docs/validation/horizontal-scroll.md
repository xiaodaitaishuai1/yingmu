# 横向滚动验收记录

2026-12-06 · [需求编号](../requirements/horizontal-scroll.md) · [共享交互规格](../design/patterns/horizontal-scroll.md)

设备产物路径指向执行验收时的本地工作区。

- 静态检查覆盖首页和短剧分类、追番日期、继续观看、热门番剧、搜索集数预览、播放器选集及溢出按钮。共用渐隐尺寸来自 `dimens.xml`，各组件应用实际可滚动方向。`git diff --check` 通过。
- `assembleDebug`、`assembleDebugAndroidTest` 和 `lintDebug` 通过。首页、短剧、番剧及播放器布局共 51 项定向单测通过。
- Android API 35 模拟器分别使用 1080×2400（420 dpi）和 1600×2560（320 dpi）。实际播放器使用本地测试视频，验证左右点击居中、手动横滑及调整进度后保持位置。首页和短剧使用受控分类数据验证点击居中。使用生产布局装载共享控件，验证标签及列表居中、左右渐隐像素、首末端与无需滚动。两种尺寸各通过 2 项设备测试。
- 目视核对了手机和平板的播放器选集、首页和短剧分类，以及共享控件的浅色、深色截图。截图分别位于 `artifacts/horizontal-scroll/phone/` 和 `artifacts/horizontal-scroll/tablet/`。追番日期、热门番剧和搜索预览的设备验证使用共享组件夹具。
- 额外运行的 `titlesSelectionAndMiniPlayerControlsRetainPausedPlayback` 在手机通过，在平板的小窗双指放大断言处失败。
- #3 复验从 `androidTest` 重新构建测试 APK。共享控件及播放器用例均通过 API 35 的手机和平板配置。

共享控件与播放器回归测试均位于 `app/src/androidTest/java/`。在启动模拟器后，可从检出的项目直接构建、安装并执行。

```sh
rtk proxy bash gradlew :app:assembleDebug :app:assembleDebugAndroidTest
rtk proxy adb install -r app/build/outputs/apk/debug/app-debug.apk
rtk proxy adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
rtk proxy adb shell am instrument -w \
  -e class 'com.aiyifan.app.core.ui.HorizontalScrollDeviceTest,com.aiyifan.app.feature.video.PlayerExperienceDeviceTest#episodeRailCentersSelectionFromEitherSideAndPreservesUserScroll' \
  com.aiyifan.app.test/androidx.test.runner.AndroidJUnitRunner
```
