# Android 搜索结果验收

[需求清单](../requirements/search-results.md) · [设计规格](../design/search-results.md)

> 本页截图与录屏路径指向验收时的本地产物目录 `artifacts/search-results/`，产物不随仓库提供，仅以路径文本保留记录。

## #1 复验步骤

1. 从追番进入搜索，选择「稀饭动漫 NEXT」，搜索「钢之炼金术师」。
2. 核对 2009 和 2003 版的前六个标签分别为 `1 2 3 4 5 6`，总集数分别为 64 和 51。
3. 从首页进入爱壹帆源搜索「灵笼」，核对集数预览、总集数、「查看全部」和「立即播放」。在浅色、深色、手机和平板配置下保存截图。

构建并安装调试包和设备测试包后，可用以下命令复验。用例跟随系统主题，分别在浅色和深色下运行。

```powershell
adb shell am instrument -w -e class "'com.aiyifan.app.feature.anime.AnimeSourcesDeviceTest#liveSearchEpisodesUseNumberedPreviews'" -e searchEpisodeNumbersLive true com.aiyifan.app.test/androidx.test.runner.AndroidJUnitRunner
```

## 1. 验收结果

- 2026-12-08，Pixel 7a（Android API 37）的手机配置为 1080×2400、420dpi，平板布局通过同一设备的 1080×1728、240dpi（最小宽度 720dp）验证。每种布局的浅色、深色用例各通过一次。
- 「稀饭动漫 NEXT」两版《钢之炼金术师》各显示 `1 2 3 4 5 6`，总集数分别为 64 和 51。爱壹帆源《灵笼》显示源返回的数字标签，首张卡片为 `1 2 4 5 6`，总集数为 17。两种搜索结果均显示「查看全部」和「立即播放」。
- 调试包和设备测试包构建通过。34 项相关单测通过。Android Lint 报告 0 个错误、230 个警告。

| 配置 | 浅色截图 | 深色截图 |
| --- | --- | --- |
| 手机 | `artifacts/search-results/pixel-7a-api37/phone/light/`：2009 版 `anime-search-2009.png` · 2003 版 `anime-search-2003.png` · 爱壹帆源 `aiyifan-search.png` | `artifacts/search-results/pixel-7a-api37/phone/dark/`：2009 版 `anime-search-2009.png` · 2003 版 `anime-search-2003.png` · 爱壹帆源 `aiyifan-search.png` |
| 平板布局 | `artifacts/search-results/pixel-7a-api37/tablet-layout/light/`：2009 版 `anime-search-2009.png` · 2003 版 `anime-search-2003.png` · 爱壹帆源 `aiyifan-search.png` | `artifacts/search-results/pixel-7a-api37/tablet-layout/dark/`：2009 版 `anime-search-2009.png` · 2003 版 `anime-search-2003.png` · 爱壹帆源 `aiyifan-search.png` |

## 2. 追番搜索自动换源

2026-12-08 在 Pixel 7a（Android API 37）上运行受控搜索用例。手机使用 1080×2400、420 dpi，平板布局使用同一设备的 1080×1728、240 dpi。两种布局各在浅色和深色下通过，另通过追番标签打开搜索的入口复验。

1. 提交「换源测试」。Bangumi 返回空列表，等稀饭动漫 NEXT 返回期间继续显示搜索骨架。
2. 释放备用源响应后，核对顶部片源和命中结果。提交「继续搜索」，校验只调用稀饭动漫 NEXT。
3. 在「较慢搜索」的备用源尚未响应时，提交「最新搜索」。等旧响应返回，核对界面仍显示最新结果。最后手动切回 Bangumi，核对当前关键词重新按手动选源搜索。

```powershell
adb shell am instrument -w -e class "'com.aiyifan.app.feature.anime.AnimeSourcesDeviceTest#searchFallsBackAndKeepsTheLatestSourceAndResults'" com.aiyifan.app.test/androidx.test.runner.AndroidJUnitRunner
```

调试包和设备测试包构建通过。53 项相关单测通过。Android Lint 报告 0 个错误、232 个警告。全量单测的 4 项布局和样式断言失败在原始 `main` 上同样复现。

| 配置 | 浅色截图 | 深色截图 |
| --- | --- | --- |
| 手机 | `artifacts/search-results/auto-source/pixel-7a-api37/phone/light/`：等待换源 `anime-search-fallback-loading.png` · 命中结果 `anime-search-fallback-hit.png` · 最新结果 `anime-search-fallback-latest.png` | `artifacts/search-results/auto-source/pixel-7a-api37/phone/dark/`：等待换源 `anime-search-fallback-loading.png` · 命中结果 `anime-search-fallback-hit.png` · 最新结果 `anime-search-fallback-latest.png` |
| 平板布局 | `artifacts/search-results/auto-source/pixel-7a-api37/tablet-layout/light/`：等待换源 `anime-search-fallback-loading.png` · 命中结果 `anime-search-fallback-hit.png` · 最新结果 `anime-search-fallback-latest.png` | `artifacts/search-results/auto-source/pixel-7a-api37/tablet-layout/dark/`：等待换源 `anime-search-fallback-loading.png` · 命中结果 `anime-search-fallback-hit.png` · 最新结果 `anime-search-fallback-latest.png` |

## 3. 加载中同步片源标签

2026-12-08 在 Android Studio 已有的 Aiyifan PiP API37 模拟器上复用 #2 的受控搜索用例。手机为 1080×2400、420 dpi，平板布局为 1080×1728、240 dpi。两种布局的浅色和深色用例均通过。

- 等稀饭动漫 NEXT 返回时，顶部已显示「片源 · 稀饭动漫 NEXT」，结果区仍显示搜索骨架。反向换源时，等待 Bangumi 返回期间顶部已显示「片源 · Bangumi」。
- 当前源命中后保留该源。所有片源均为空时，空态和上次命中的片源一同显示。旧请求返回后，顶部片源和结果列表仍对应最新搜索。
- 调试包和设备测试包构建通过。53 项相关单测通过，Android Lint 为 0 个错误、232 个警告。

| 配置 | 浅色截图 | 深色截图 |
| --- | --- | --- |
| 手机 | `artifacts/search-results/active-source/aiyifan-pip-api37/phone/light/`：搜索稀饭动漫 NEXT `anime-search-fallback-loading.png` · 搜索 Bangumi `anime-search-fallback-reverse-loading.png` | `artifacts/search-results/active-source/aiyifan-pip-api37/phone/dark/`：搜索稀饭动漫 NEXT `anime-search-fallback-loading.png` · 搜索 Bangumi `anime-search-fallback-reverse-loading.png` |
| 平板布局 | `artifacts/search-results/active-source/aiyifan-pip-api37/tablet-layout/light/`：搜索稀饭动漫 NEXT `anime-search-fallback-loading.png` · 搜索 Bangumi `anime-search-fallback-reverse-loading.png` | `artifacts/search-results/active-source/aiyifan-pip-api37/tablet-layout/dark/`：搜索稀饭动漫 NEXT `anime-search-fallback-loading.png` · 搜索 Bangumi `anime-search-fallback-reverse-loading.png` |

## 4. 片源面板与切换动画

在 Android Studio 已有的 Aiyifan PiP API37 模拟器上，搜索页通过手机和 720dp 平板布局的浅色、深色验收。复用 #2 的受控用例，核对自动换源、弹层选中态、手动切到 Bangumi 后重新搜索，以及弹层滑入滑出和按钮淡入。播放页的浅色、深色片源面板及切换回归通过。换源录屏 `artifacts/search-results/source-sheet/aiyifan-pip-api37/phone/light/source-switch-motion.mp4`

调试包和设备测试包构建通过。29 项相关单测通过。Android Lint 为 0 个错误、231 个警告。

| 配置 | 浅色截图 | 深色截图 |
| --- | --- | --- |
| 搜索手机 | `artifacts/search-results/source-sheet/aiyifan-pip-api37/phone/light/`：片源入口 `anime-search-fallback-loading.png` · 选择面板 `anime-search-source-sheet.png` | `artifacts/search-results/source-sheet/aiyifan-pip-api37/phone/dark/`：片源入口 `anime-search-fallback-loading.png` · 选择面板 `anime-search-source-sheet.png` |
| 搜索平板 | `artifacts/search-results/source-sheet/aiyifan-pip-api37/tablet-layout/light/`：片源入口 `anime-search-fallback-loading.png` · 选择面板 `anime-search-source-sheet.png` | `artifacts/search-results/source-sheet/aiyifan-pip-api37/tablet-layout/dark/`：片源入口 `anime-search-fallback-loading.png` · 选择面板 `anime-search-source-sheet.png` |
| 播放手机 | `artifacts/search-results/source-sheet/aiyifan-pip-api37/phone/light/`：片源面板 `anime-source-sheet-light.png` | `artifacts/search-results/source-sheet/aiyifan-pip-api37/phone/dark/`：片源面板 `anime-source-sheet-dark.png` |

## #5 搜索重建与 #6 面板实时刷新

在 Aiyifan PiP API37 模拟器上复用受控片源。手机配置为 1080×2400、420 dpi，平板配置为 1080×1728、240 dpi，对应最小宽度 720dp。浅色和深色各跑两条设备用例，共通过八次。

- #5 在加载、命中、空结果和失败四个阶段分别调用 `ActivityScenario.recreate()`。核对输入文字、骨架、结果、空态和重试入口。通过请求记录确认重建时没有重复搜索，重试仍使用原关键词，迟到的旧响应也没有覆盖最新结果。
- #6 暂停首次片源订阅响应，保持选择面板打开，再放行订阅。面板出现「稀饭动漫 NEXT」并标记为当前片源，之后仍可手动切换片源。
- 调试包和设备测试包构建成功。598 项本地单测中 594 项通过，其余 4 项为已有布局和样式断言失败。Android Lint 为 0 个错误、231 个警告。

| 配置 | 浅色截图 | 深色截图 |
| --- | --- | --- |
| 手机 | `artifacts/search-results/state-restoration/aiyifan-pip-api37/phone/light/`：加载 `anime-search-fallback-loading.png` · 命中 `anime-search-fallback-hit.png` · 空结果 `anime-search-recreated-empty.png` · 失败 `anime-search-recreated-failure.png` · 片源面板 `anime-search-source-sheet-first-load.png` | `artifacts/search-results/state-restoration/aiyifan-pip-api37/phone/dark/`：加载 `anime-search-fallback-loading.png` · 命中 `anime-search-fallback-hit.png` · 空结果 `anime-search-recreated-empty.png` · 失败 `anime-search-recreated-failure.png` · 片源面板 `anime-search-source-sheet-first-load.png` |
| 平板布局 | `artifacts/search-results/state-restoration/aiyifan-pip-api37/tablet-layout/light/`：加载 `anime-search-fallback-loading.png` · 命中 `anime-search-fallback-hit.png` · 空结果 `anime-search-recreated-empty.png` · 失败 `anime-search-recreated-failure.png` · 片源面板 `anime-search-source-sheet-first-load.png` | `artifacts/search-results/state-restoration/aiyifan-pip-api37/tablet-layout/dark/`：加载 `anime-search-fallback-loading.png` · 命中 `anime-search-fallback-hit.png` · 空结果 `anime-search-recreated-empty.png` · 失败 `anime-search-recreated-failure.png` · 片源面板 `anime-search-source-sheet-first-load.png` |
