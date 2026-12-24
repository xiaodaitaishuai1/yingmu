# Android 加载骨架验收

关联[编号清单](../requirements/loading-skeleton.md)和[设计规则](../design/patterns/loading-skeleton.md)。

1. 在手机和平板打开播放详情，用受控请求停在加载中，检查明暗配色、透明度变化、骨架与正文的独立性。返回失败后重试，再返回正文。关闭系统动画后重复加载，检查透明度保持为 1.0。
2. 在手机和平板打开短剧，记录首载与正文的对应截图。比较第一行边界、每行列数、海报比例和间距。确认首屏最后一行的各列都有占位，包括只露出部分高度的行。切换未加载的分类，确认只替换内容区。分别返回成功、空结果和失败，检查终态并从失败重试。
3. 有数据时下拉刷新，再触发下一页。挂起请求，确认原有卡片保留，分别由下拉指示和列表尾部提示表达等待。

## 自动化复验

构建和安装 Debug APK 与测试 APK，运行 [LoadingSkeletonDeviceTest](../../app/src/androidTest/java/com/aiyifan/app/core/ui/LoadingSkeletonDeviceTest.kt)。用例注入挂起、失败、恢复、空结果、刷新和分页响应，并逐列比对短剧首行占位与真实海报的屏幕坐标。

```sh
bash gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb shell am instrument -w -e class com.aiyifan.app.core.ui.LoadingSkeletonDeviceTest \
  -e skeletonTheme light -e skeletonAnimations on \
  com.aiyifan.app.test/androidx.test.runner.AndroidJUnitRunner
```

用 `skeletonTheme` 指定 `light` 或 `dark`。设备全局设置 `animator_duration_scale` 为 `1` 时传 `skeletonAnimations on`，为 `0` 时传 `off`，复验后还原设备设置。用例截图写到应用的 `files/loading-skeleton/` 目录，可通过 `adb exec-out run-as com.aiyifan.app cat files/loading-skeleton/<截图文件名>` 导出。

## 2026-12-06 首批验收

- 构建通过。执行了 `:app:assembleDebug` 和 `:app:assembleDebugAndroidTest`。
- Android Lint 和静态 diff 检查通过。执行了 `:app:lintDebug` 和 `git diff --check`。
- 35 项相关本地单测通过，覆盖短剧、播放详情布局和响应式网格。
- Android 15（API 35）手机 1080×2400 / 420 dpi 与平板 1600×2560 / 320 dpi，分别验收浅色、深色、开启动画和关闭动画。两条设备用例共执行 16 次并通过。受控数据覆盖短剧首载、失败重试、分类空结果、保留列表刷新与分页，以及详情从骨架到错误、重试和正文。
- 平板初测发现骨架首帧仍以两列排版。将列数计算提前到测量阶段后，手机两列和平板四列的首排海报与骨架逐列比对通过。截图和测试输出见 `artifacts/loading-skeleton/verified/`。本轮设备证据来自模拟器与受控数据。
- 截图复验发现底部状态会被可折叠标题栏的滚动区域裁剪。状态栏移到滚动区域外后，设备用例确认空态、分页提示和重试入口完整可见，并用点击坐标触发重试。

## 2026-12-06 首屏占位复验（#2）

- 在 Android 15 平板模拟器上将 1600×2560 的显示密度设为 230 dpi，复现五列骨架首屏缺块。新增断言按实际卡片高度检查首屏末行，修复前报缺少第 30 个占位，修复后通过。
- Android 15 手机 1080×2400 / 420 dpi，以及平板 1600×2560 / 320、230、200 dpi 共通过 6 次短剧设备用例，覆盖两列、四列、五列，以及浅色、深色和静态占位。截图和测试输出见 `artifacts/loading-skeleton/viewport-fix/`。
- Debug 应用与测试包构建、Android Lint、23 项短剧及响应式网格单测和 `git diff --check` 通过。

## 2026-12-06 短剧分类栏（#4）

- 延迟分类请求并先返回短剧列表。等待期间分类栏仅显示骨架，列表可以继续浏览。分类请求成功后，「全部」及返回的分类同时显示，分类栏高度保持一致。空结果和失败时结束骨架并显示「全部」。
- Android 15 手机和平板模拟器分别验证浅色、深色和关闭动画，共通过 12 次短剧用例。两个设备上的横向滚动回归均通过。截图与日志见 `artifacts/loading-skeleton/category-strip-verified/`。
- Debug 应用与测试包构建、Android Lint、23 项相关单测和 `git diff --check` 通过。

## 2026-12-06 首页与搜索（#5、#6）

- 先挂起首页分类，再分别返回标签和视频。核对分类骨架先结束，横幅和网格骨架随后切换，首排海报与正文坐标相同。验证有内容时下拉刷新、切换分类及分类空结果。
- 搜索从历史进入联想后提交查询，确认提交后才出现骨架。验证请求失败、点击重试、成功展示、再次提交和清空输入恢复历史。
- Android 15 手机和平板分别运行浅色、深色、关闭动画组合。首页、搜索和短剧用例共通过 18 次，横向滚动用例另通过两次。截图与日志见 `artifacts/loading-skeleton/home-search/`。
- Debug 应用与测试包构建、Android Lint、84 项相关单测和 `git diff --check` 通过。

## 2026-12-06 评审问题复验（#7、#8）

- 挂起短剧首载后连续下拉两次，修复前触发新请求，修复后维持原请求。原请求返回失败后仍可点击重试，已有短剧内容时仍可下拉刷新。
- 在 Android 15 手机模拟器将屏幕设为 840×2200 / 420 dpi（宽 320dp）。搜索结果第一张占位卡片的长条修复前宽 315px，超过 304px 文本列。修复后各行符合列宽和各自的宽度上限，截图确认右侧圆角完整。
- 两条用例在 Android 15 手机和平板的浅色静态和深色动态模式，以及 320dp 手机窄屏上共通过 10 次。截图与日志见 `artifacts/loading-skeleton/review-fixes/`。
- Debug 应用与测试包构建、Android Lint、44 项相关单测和 `git diff --check` 通过。

## 2026-12-06 追番骨架（#9）

- 挂起热门番剧和推荐请求，核对两区同时显示骨架。先返回推荐，确认正文和热门骨架同时可见，再令热门请求失败并点击重试。设备测试同时检查推荐骨架和正文的列数一致，以及搜索和时间表入口可见。
- Android 15 手机、平板分别在浅色动态、深色动态和深色静态下执行，共通过 6 次。截图和日志见 `artifacts/tab-performance/` 下的 `phone/` 和 `tablet/`。

## 2026-12-06 首页骨架期间下拉（#10）

- 挂起首页首载和切换分类的请求，分别连续下拉两次。两种骨架状态都维持原请求，原响应均能结束加载。已有正文的下拉正常发起一次刷新并保留卡片，分类返回空结果后恢复下拉手势。
- Android 15 手机 1080×2400 / 420 dpi、平板 1600×2560 / 320 dpi，各通过浅色动态和深色静态两组测试。截图与日志见 `artifacts/loading-skeleton/home-refresh-regression/`。
- Debug 应用与测试包构建、Android Lint、46 项相关单测和静态差异检查通过。全量 561 项单测中，`FullscreenLockInteractionTest` 有一项在 Robolectric 加载字体资源时抛出 `FileSystemAlreadyExistsException`，单独运行该类也复现。

## 2026-12-07 内容状态与导航缓存（#11、#12）

- Android 15 模拟器使用手机 1080×2400 / 420 dpi 和平板 1600×2560 / 320 dpi。两个尺寸分别跑浅色、深色。每组 9 项设备用例通过，覆盖首页和搜索、短剧首载失败与重试、短剧空态及保留内容的刷新和分页、追番两个区域的独立加载、热门加载失败和空结果。
- 模拟导航细分类返回 HTTP 503。首页在请求挂起和失败时继续展示正文，导航按钮隐藏。下拉刷新后第二次分类请求成功。把缓存时钟推进到 300001ms，点击首页入口后看到「电影／喜剧」，加载指示隐藏，分类请求总数仍为 2。用例为 `LoadingSkeletonDeviceTest#homeNavigationOpensFromCacheAfterCategoryRetry`。
- 截图和日志见 `artifacts/content-states/`，按 `phone-light`、`phone-dark`、`tablet-light` 和 `tablet-dark` 存放。可从 `short-drama-loading.png`、`short-drama-failure.png` 和 `short-drama-empty.png` 对照三个状态，用 `home-navigation-hidden.png` 和 `home-navigation-cached.png` 对照入口和缓存页面。
- Debug 应用与测试包构建、Android Lint、57 项相关单测、`git diff --check` 和 DESIGN.md CLI 检查通过。设备使用受控响应复验。

## 2026-12-07 内容状态评审复验（#13）

- Android 15 手机（1080×2400 / 420 dpi）和平板（1600×2560 / 320 dpi）分别在浅色、深色下通过 4 项设备用例，共 16 次。延长缓存时钟后让短剧分类接口返回空列表，从首页打开导航仍显示先前的标签，请求数没有增加。
- 导航无缓存时挂起首次请求，核对两栏骨架。返回 HTTP 503 后点击「重试」，核对骨架重新出现，空响应结束骨架并展示空态。热门从失败重试到空态，再点击「刷新」，核对新请求返回的影片正常显示。截图与日志位于 `artifacts/content-states-review/` 下对应设备与主题目录。
- Debug 应用与测试包构建、Android Lint、`git diff --check` 和相关单测通过。热门的两项用例验证重复点击和取消行为。全量 560 项单测中有一项既有的 Robolectric 字体资源冲突，画中画锁定用例在 API 28 和 34 分开运行时通过。
- 根据 `StartupSession`、`NavigationActivity` 和 `StartupActivity` 的入口代码核对并修正进程恢复说明。设备用例使用受控响应，没有模拟系统回收进程。

## 2026-12-07 分类栏收起与状态界面（#14、#15）

- 首页保留一条观看记录，模拟分类请求失败。断言分类与导航整行隐藏，应用栏缩短 48dp，信息流顶部紧接应用栏。点击「重试」后分类骨架和加载成功的分类先后出现。
- 短剧分类返回空列表和请求失败时均收起标签栏。挂起分类请求并让「全部」首屏失败，确认标签栏也随失败收起。点击「重试」后骨架恢复，数据可用后显示列表、「全部」及对应分类，同时检查刷新和分页。
- 设备用例检查首页断网图标及重试动作、失败与空态的不同图标、热门从错误到空结果再到有内容的状态转换。截图检查首页和短剧的失败界面、热门空态及恢复后的短剧标签。
- Android 15 手机（1080×2400 / 420 dpi）与平板（1600×2560 / 320 dpi）均通过浅色、深色测试。每组 8 项，共 32 次通过。截图和日志见 `artifacts/content-status-polish/`。
- Debug 应用与测试包构建、Android Lint、56 项相关单测和 `git diff --check` 通过。设备用例使用受控响应。

## 2026-12-07 分类恢复与断网反馈（#16）

- 挂起首页导航细分类请求，待正文出现后下拉刷新。正文按原路径刷新，细分类仍仅请求一次。原请求返回 HTTP 503 后，自动补发一次。加载成功后打开导航显示「电影／喜剧」，点击入口时请求数不增加。设备用例为 `LoadingSkeletonDeviceTest#homeNavigationOpensFromCacheAfterCategoryRetry`。
- 挂起短剧分类请求，让「全部」先失败并点击重试。原分类请求失败后补发一次，分类和视频恢复后显示「全部」和「轻喜剧」。设备用例为 `LoadingSkeletonDeviceTest#shortDramaRetryReloadsCategoriesAfterInFlightFailure`。
- `ChannelNavigationTest` 固定缓存时钟，先存入含电影但缺少短剧的频道列表。分类首载读取缓存，显式刷新重新请求。服务端返回空列表时保留导航快照，补齐短剧后返回新分类，后续短剧刷新可复用含短剧的有效缓存。
- 在热门请求待完成时打开飞行模式，等待默认网络失去互联网验证，再让请求失败。检查断网文案、图标和重试按钮。恢复网络后点击重试可显示列表。在线的受控请求失败仍显示「加载失败」，同组用例还覆盖短剧分类为空、无缓存导航、搜索和追番的加载与重试。
- Debug 应用与测试包构建、Android Lint 和 49 项相关单测通过。单测使用本机 Robolectric 依赖缓存。
- Android 15 手机（1080×2400 / 420 dpi）和平板（1600×2560 / 320 dpi）分别通过浅色、深色每组 8 项设备用例，共 32 次。截图和日志见 `artifacts/content-recovery-review/`，总览从左到右是热门断网、热门服务失败、短剧分类恢复和首页打开分类导航。静态差异检查通过。

## 2026-12-09 首页快照刷新失败（#5、#11）

- `LoadingSkeletonDeviceTest#homeKeepsVisibleSnapshotWhenFirstNetworkPageFails` 先显示上次首页快照，再让第一页请求失败。确认仍显示影片卡片，下拉可重新请求。
- 在 API 35 模拟器以手机（1080×2400 / 420 dpi）和平板（1600×2560 / 320 dpi）规格复验浅色和深色，四次均通过。截图位于 `artifacts/loading-skeleton/home-snapshot-refresh-failure/`。
