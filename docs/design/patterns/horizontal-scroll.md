# 横向滚动与边缘渐隐


适用于一屏可显示多项的横向列表、标签栏、筛选条、卡片轨道、表格和工具栏。分页轮播和图片浏览保持整页手势，固定标签栏按固定布局验收。

- 物理左侧 16dp，右侧 22dp。内容从内侧完全显示线性过渡到外侧完全透明，由所在容器的背景透出。有更多内容的一侧才显示渐隐。首尾刚好可见或内容无需横滑时，对应侧完全显示。
- 保留手动滚动与点击热区。渐隐只参与绘制，父层内边距不得裁掉渐隐区域。
- 对有持久选中项的组件，用户选中时平滑将该项移向视口中心，滚动范围由容器限制。数据更新、播放进度或其他状态刷新保留当前视口。纯浏览条带的卡片可直接打开详情。
- Android 复用 `FadingHorizontalScrollView`、`FadingHorizontalRecyclerView` 或 `FadingTabLayout`。前两者用 `smoothCenterChild` 或 `smoothCenterItem` 居中，Material 标签栏沿用自带居中。
- 设备验收覆盖无需滚动、首端、中间、末端、两侧点击后的居中，以及滚动后刷新数据。检查浅色、深色和受影响屏幕尺寸。

共享实现见 [HorizontalEdgeFade.kt](../../../app/src/main/java/com/aiyifan/app/core/ui/HorizontalEdgeFade.kt)，Android 运行时宽度取自 [dimens.xml](../../../app/src/main/res/values/dimens.xml) 的 `horizontal_fade_left` 和 `horizontal_fade_right`。复验步骤见[横向滚动验收记录](../../validation/horizontal-scroll.md)。

## 垂直滚动与全应用列表边缘渐隐

全应用所有独立可垂直滚动的页面列表、正文容器与底部弹层（含根 Tab、二级页、搜索、下载、收藏、历史、分类导航及底部弹层）必须接入统一垂直透明边缘渐隐，禁止直接使用裸 `ScrollView`、`NestedScrollView` 或可独立滚动的裸 `RecyclerView`。

- **统一组件**：
  - 垂直列表使用 `FadingVerticalRecyclerView`（网格海报列表使用复用同一引擎的 `PosterGridView`）；
  - 垂直滚动容器使用 `FadingNestedScrollView`；
  - 仅嵌套在 `FadingNestedScrollView` 内部且设置 `android:nestedScrollingEnabled="false"` 的子列表（不独立滚动）以及非滚动骨架占位列表可保留普通 `RecyclerView`。
- **透明遮罩与高度规范**：统一由 [VerticalEdgeFade.kt](../../../app/src/main/java/com/aiyifan/app/core/ui/VerticalEdgeFade.kt) 使用 `PorterDuff.Mode.DST_OUT` 透明遮罩绘制，自动适配浅色/深色主题及页面底色/弹层底色，绝不使用硬编码底色的渐变遮挡块。顶部收口渐隐取 `vertical_fade_top`（20dp）；底部消隐对带悬浮舱的根 Tab 调用 `setRootDockBottomFade(true)` 取 `vertical_fade_bottom_root`（手机 104dp，平板 `w600dp` 覆写为 24dp），二级页与弹层默认取 `vertical_fade_bottom_subpage`（24dp）。
- **折叠顶栏可见视口约束**：在 `CoordinatorLayout` + `AppBarLayout`（`appbar_scrolling_view_behavior`）下，滚动子视图会被整体向下平移 `AppBarLayout` 高度。绘制边缘渐隐必须以 `viewport.getLocalVisibleRect(...)` 计算实际可见上下边界，并在可见底边小于视图底边时保持底部渐隐可见，避免底部渐隐落到屏幕可视区之外。
