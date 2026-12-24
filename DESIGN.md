---
version: alpha
name: 影幕
description: 原生观影客户端的共享设计约束
omitted:
  - section: typography
    reason: 原生字号用 sp 和 fp，具体用法见排版说明。
  - section: rounded
    reason: 原生圆角使用下方 Shapes 规范及平台尺寸资源。
  - section: components
    reason: 组件的适用范围、实现和验收见专题文档。
spacing:
  detail: 4px
  related-actions: 8px
  page-inset: 16px
  sections: 24px
  android-touch-target: 48px
colors:
  primary: "{colors.light.accent}"
  light:
    page: "#F3F2F0"
    surface: "#FFFFFF"
    surface-secondary: "#E7E5E2"
    text-primary: "#18181B"
    text-secondary: "#6B7280"
    accent: "#FF7A1A"
    accent-text: "#D45800"
    on-accent: "#FFFFFF"
    destructive-text: "#EF4444"
    destructive-fill-deep: "#DC2626"
  dark:
    page: "#0C0D10"
    surface: "#16181E"
    surface-secondary: "#22252E"
    text-primary: "#F4F5F7"
    text-secondary: "#9CA3AF"
    accent: "#FF7A1A"
    accent-text: "#FF9447"
    on-accent: "#FFFFFF"
    destructive-text: "#EF4444"
    destructive-fill-deep: "#DC2626"
---

## Overview

页面优先呈现影片、观看进度和当前可用的下一步。新增界面从现有平台控件、共享主题和页面规格中选择实现。需求编号、设备验收和页面设计通过 [UI 设计索引](docs/design/README.md) 查找。

Android 使用 Kotlin、Views 和 Material Components。HarmonyOS 使用 ArkUI，沿用本页的视觉层级和操作分组，以平台组件实现安全区、动效和触控。 [HarmonyOS 开发指南](HarmonyOS/README.md)

## Colors

页面、弹层、主文字、次文字、强调填充、强调文字与破坏性/错误警示色使用各自的主题角色。YAML 中的颜色对应 Android 资源，具体实现值由浅色和深色资源维护。**硬性约束**：所有品牌橙（`accent`）实心底按钮/胶囊上的文字与图标一律使用纯白（`#FFFFFF`，`@color/text_on_accent` / `@color/download_primary_ink`），禁止使用黑色或深棕文字；所有错误提示、失败状态、删除操作统一使用警示红 `#EF4444`（`@color/destructive_text` / `@color/destructive_action_bg`），左滑移除按钮与封面失败角标使用深红 `#DC2626`（`@color/destructive_fill_deep`）。完整色板、按钮态与动效规范见 [悬浮舱全应用 UI 设计基准](docs/design/dynamic-capsule-ui.md)。 [浅色资源](app/src/main/res/values/colors.xml) · [深色资源](app/src/main/res/values-night/colors.xml) · [Android 无障碍指南](https://developer.android.com/guide/topics/ui/accessibility/apps)

## Typography

沿用系统字体。Android 页面标题通常为 20–24sp，正文为 14–16sp，辅助信息为 12–14sp。使用语义字号和可伸缩容器，长标题按页面规格换行、截断或滚动。复验 1.3–1.5 倍系统字号时的按钮可读性和标题可用宽度。 [Android 尺寸资源](app/src/main/res/values/dimens.xml)

## Layout

层内收紧、层间拉开。4 用于同一信息的文字或图文细节，8 用于并排操作和同组相邻控件，16 用于页面边距或独立操作组，24 用于内容区块。YAML 的 px 为设计基准单位，Android 对应 dp，HarmonyOS 对应 vp。触控热区和可见图形分别验收。 [操作栏与分组](docs/design/patterns/action-bars.md)

Android 主页面与二级页面统一以安全区和内容列定位顶栏、分类标签与正文。**二级页面顶栏标题一律居左对齐**（左侧圆形返回钮 → 间距 → 左对齐标题 `weight=1` → 右侧操作胶囊），禁止居中。**编辑态固定底部操作栏的背景必须延伸至屏幕物理底边**（由操作栏自身承担 `bottom` 系统栏内边距，外层容器不得在手势条上方截断背景）。封面与缩略图容器统一通过 `clipToRoundedOutline(radiusPx)` 显式裁剪圆角（列表缩略图 `radius_sm` 10dp、海报封面 `radius_md` 14dp、卡片 `radius_lg` 18dp），底部叠印状态角标的封面必须搭配 `bg_cover_bottom_scrim` 柔和渐变遮罩。 [主页面顶栏与内容边距](docs/design/patterns/action-bars.md#android-主页面) · [固定底部操作与列表滚动](docs/design/patterns/action-bars.md#android-固定底部操作与列表滚动)

## Elevation & Depth

底部弹层和居中对话框使用 `surface` 和 32% 黑色遮罩。播放全屏抽屉按播放器规格显示。页面的分组优先通过留白和主题表面区分。 [弹窗容器](docs/design/components/dialogs.md) · [播放器设计](docs/design/player-detail.md)

## Shapes

Android 有背景的操作按钮统一使用 24dp 圆角。紧凑按钮的可见高度若低于 48dp，圆角取可见高度的一半。按钮的填充、描边和按压反馈使用同一轮廓，常规操作的触控区域至少为 48dp × 48dp。页面级次级操作与卡片表面（位于 `page_bg` 之上的收藏、分享、已下载合集、番剧数据源摘要卡及横向选集卡片）统一使用主题表面底色（`surface`）配 1dp 轮廓描边（`outline`）；弹层或抽屉内的选项卡片与分段胶囊（位于 `surface` 之上）未选态使用次级底色（`field_bg`）配 1dp 轮廓描边（`outline`），当前／选中态统一使用强调弱底色（`accent_soft` / `episode_card_current_bg`）配 1dp 品牌强调色描边（`accent`）；主行动（如详情页下载）使用品牌强调色实心填充。卡片、标签和图标控件按各自的组件规范实现。 [共享按钮样式](app/src/main/res/values/styles.xml)

Android 底部弹层上缘与居中弹窗使用共享的 24dp 圆角。底部弹层下缘保持直角并与窗口底边相接。 [主题样式](app/src/main/res/values/bottom_sheet_styles.xml)

## Motion & Micro-interaction

底部弹层采用临界阻尼弹簧物理动效：进出场、内容展开与松手吸附均使用临界阻尼弹簧（`ζ = 1.0`）完整承接手指瞬时速度且零越界回弹；按内容高度自适应停靠锚点（短弹层为内容自然高度／关闭两态；长弹层为约 58% 舒适半屏／约 90% 全展开／关闭三态），最高停靠锚点为硬性顶限（禁止继续向上拖拽拉伸），弹层内折叠项或条目剧集点击展开时自动弹簧升高并将新内容滚入视口，32% 黑色遮罩随面板可见位移同步透明度。全屏右侧抽屉同步使用高阻尼弹簧曲线进出。全站按钮与可点击控件统一采用 4 级按压物理反馈体系（`PressFeedback.kt`：`140ms cubic-bezier(0.23, 1, 0.32, 1)` 可随时打断，禁用态不缩放、左滑卡片不叠加缩放、减弱动画降级为 `0.78` 透明度压实）。居中弹窗沿用 Material Dialog 的窗口动效。遵循系统减弱或关闭动画设置。 [弹窗容器](docs/design/components/dialogs.md) · [共享面板动效](app/src/main/java/com/aiyifan/app/core/ui/PanelMotion.kt) · [4 级按压反馈规范](docs/design/dynamic-capsule-ui.md#54-全站统一按钮点击反馈4-级按压体系)

## Components

| 场景 | 共用入口 |
| --- | --- |
| 全应用色板、圆角、进度条、左滑移除、长按浮起预览与共享组件目录 | [悬浮舱全应用 UI 设计基准](docs/design/dynamic-capsule-ui.md) |
| 底部弹层、居中确认、进度对话框 | [弹窗容器](docs/design/components/dialogs.md) |
| 页面导航栏、工具栏、成组操作 | [操作栏与分组](docs/design/patterns/action-bars.md) |
| 无边框按钮与正文的可见边缘对齐 | [无边框按钮的视觉对齐](docs/design/patterns/button-alignment.md) |
| 横向筛选、滚动轨与边缘渐隐 | [横向滚动与边缘渐隐](docs/design/patterns/horizontal-scroll.md) |
| 视频列表交错弹性入场动效 | [视频列表交错弹性入场动效](docs/design/patterns/motion-stagger.md) |
| 内容加载、失败、空结果与重试 | [内容加载与状态反馈](docs/design/patterns/loading-skeleton.md) |
| 视频封面与分类浏览 | [分类浏览与共享视频卡片](docs/design/catalog-discovery.md) |
