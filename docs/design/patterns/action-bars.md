# 操作栏与分组

适用于页面顶栏、底部工具栏、播放器工具栏和单独的按钮组。页面标题描述当前位置，返回与退出负责导航，编辑、完成和菜单靠近它们作用的内容或工具栏尾部。顶栏信号和正文依同一内容列定位。固定尾部控件优先有独立空间，超出可用宽度的次要工具可横向滚动。 [Android App bars](https://developer.android.com/develop/ui/compose/components/app-bars)

| 关系 | 默认尺寸和做法 |
| --- | --- |
| 同一内容中的文字、标识或辅助信息 | 4dp 左右 |
| 同组独立按钮 | 相邻热区留 8dp，可见控件沿同一基线排列 |
| 独立操作组或正文起止边缘 | 通常留 16dp。并排时为每组留出足够宽度 |
| 独立内容块 | 通常留 24dp。标题到所属内容的距离小于与上一块的距离 |
| Android 常规按钮 | 热区至少 48dp × 48dp。极小播放浮窗的尺寸按对应播放器规格处理 |

下载库、下载合集和下载任务的「编辑／完成」复用 `Widget.Aiyifan.TopBarAction`。标题栏尾侧沿正文列的 16dp 边距定位，用 12dp 内边距承载触控区域，外层用 -12dp 尾侧布局边距补偿。下载编辑工具栏共享等宽操作、内容区边距和触控间隙。 [顶部动作实现](../../../app/src/main/res/values/action_bar_styles.xml) · [视觉对齐](button-alignment.md) · [Android 触控目标](https://developer.android.com/guide/topics/ui/accessibility/apps#touch-targets)

## Android 主页面

- 系统栏安全区由主容器处理。常规顶栏从安全区下方起排，最小高度为 56dp，标题使用 20sp 并垂直居中。首页以 44dp 圆形品牌图标作为页首标识。
- 标题、品牌图标、分类横滑轨的起始选项及正文的可见边缘沿同一内容列。内容列在主容器起止侧各留 16dp，平板以侧栏外的内容容器为基准。
- 首页、短剧、追番共用搜索和历史图标组。48dp 热区之间留 8dp，图标组锚定尾侧，追番的独立分类入口排在组前。透明图标的可见边缘按正文对齐，有描边的按钮以外框对齐。
- 「我的」选项行的左侧图标使用 36dp 底座、6dp 内边距、圆角描边和主题 `accent`。观看记录复用顶栏的 `ic_catalog_history`。收藏用爱心，热门用趋势箭头，同时下载数量用并列下载箭头。
- 正文边距按可见边缘验收。标准海报和占位骨架由网格留 10dp、卡片留 6dp，共同对齐到 16dp。全宽横幅和区段标题补齐网格单元的 6dp 边距。全幅封面头图延伸到容器边缘，其下的常规正文仍沿 16dp 内容列。

[主页面布局样式](../../../app/src/main/res/values/action_bar_styles.xml) · [边距尺寸](../../../app/src/main/res/values/dimens.xml)

HarmonyOS 采用 vp，相关操作留 8vp，页面边缘与独立组通常留 16vp，内容块通常留 24vp。标题、主题动作和影片详情按钮由 ArkUI 的容器内边距、间距和最小尺寸控制。 [ArkUI 尺寸约束](https://github.com/openharmony/docs/blob/master/en/application-dev/reference/apis-arkui/arkui-ts/ts-universal-attributes-size.md)

验收时检查热区边界、最窄窗口、大字号，以及操作显隐前后标题和正文的对齐。 [界面工作流](../../conventions/ui-workflow.md)

## Android 固定底部操作与列表滚动

适用于有底部导航或固定底部操作栏的页面，以及由列表滚动带动顶栏折叠的页面。

- **底部空间由宿主分配，固定操作栏背景延伸至物理底边。** 底部 Tabs 可见时，常规内容滚动区底部预留导航栏净空；根页面进入编辑态时隐藏底部悬浮导航舱（`MainActivity.setFloatingDockVisible(false)`），由编辑操作栏独占底部。无论根页面还是二级页面，固定底部操作栏（如 `download_edit_actions.xml`）的背景必须自然延伸至屏幕物理底边（覆盖系统手势导航区），不得由外层根容器或 `fragmentContainer` 截断在系统导航条上方；应将 `applySystemBarsPadding(bottom = true)` 直接施加在固定操作栏自身（以及非编辑态下实际贴底的滚动区/存储条）上，使底板铺满底边且按钮内容安全避让手势条。每段底部安全区仅由负责该边界的容器预留一次。
- **固定操作栏与滚动区分开布局。** 固定操作栏应置于滚动容器及其联动区域之外，并在显示时从内容区扣除操作栏的实际高度。进入编辑或选择状态后，按钮及触控区域必须立即完整可见，可用操作能直接触发。列表末项应能滚到操作栏上方。
- **编辑态与固定底部操作栏必须延伸至屏幕物理底边。** 底部操作栏（如 [download_edit_actions.xml](../../../app/src/main/res/layout/download_edit_actions.xml)）通过 `applySystemBarsPadding(bottom = true)` 吸收系统导航条内边距，使其自身 `@color/surface` 背景自然铺满至屏幕最底部。Android 8+（API ≥ 26）下 [Insets.kt](../../../app/src/main/java/com/aiyifan/app/core/ui/Insets.kt) 与 [SystemBarBackdrop.kt](../../../app/src/main/java/com/aiyifan/app/core/ui/SystemBarBackdrop.kt) 的默认导航栏覆盖色必须保持 `Color.TRANSPARENT`，禁止在 `decor.overlay` 顶层用不透明 `page_bg` 遮挡底部操作栏或列表底部边缘渐隐。
- **列表有实际溢出时才折叠顶栏。** 按顶栏展开且已扣除固定栏占用空间时的实际可用高度判断。触摸手势和无障碍滚动操作共用这个条件。内容完全放得下时，顶栏与内容保持原位。空态按实际可用区域布局，只有放不下时才在空态区域内滚动，确保说明和入口都能到达。长列表应能滚动到末项，并按页面设计折叠和恢复顶栏。
- **设备验收。** 按页面支持的底部 Tabs、侧边导航及系统导航形态，覆盖空态、短列表、长列表和操作栏显隐。通过实际入口进入编辑或选择状态，直接点击可用按钮，并检查滚动前后操作栏边界和列表末项。用较矮窗口复验空态入口，并检查短内容和长列表各自暴露的无障碍滚动操作。

下载 Tab 是现有实现示例。 [布局](../../../app/src/main/res/layout/fragment_download_library.xml) · [设备验收](../../validation/ui-consistency.md#android-下载-tab-底部编辑栏6)
