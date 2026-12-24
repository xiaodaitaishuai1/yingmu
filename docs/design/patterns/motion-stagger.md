# 视频列表交错弹性入场动效

本规范适用于所有视频内容列表（首页/频道/直播、短剧、番剧/追番、分类导航结果、搜索结果、热门、观看历史、收藏与已下载影片列表，以及后续新增的相关推荐等列表）。

## 动效参数

- **动画时长**：`420ms`
- **缓动曲线**：微弱弹性上浮 `cubic-bezier(0.22, 1.18, 0.36, 1)`（Android 使用 `PathInterpolator(0.22f, 1.18f, 0.36f, 1f)`）
- **初始状态**：`alpha = 0`、`translationY = +18dp`、`scaleX = scaleY = 0.975`
- **结束状态**：`alpha = 1`、`translationY = 0`、`scaleX = scaleY = 1.0`
- **交错步进**：按子项索引递增 `38ms`，最多错开前 10 项（`index.coerceAtMost(9) * 38ms`），避免长列表首屏延迟过长

## 实现约束

1. **统一复用组件**：Android 侧统一使用 `StaggeredEntranceAnimator`（`app/src/main/java/com/aiyifan/app/core/ui/StaggeredEntrance.kt`），不要在各适配器内重复手写属性动画。
2. **首次加载、切换频道与切换页面均触发**：
   - 正常滚动过程中仅当 `position > maxAnimatedPosition` 时执行入场，避免列表上下滚动或局部刷新时反复闪烁。
   - 当列表由空变为非空，或切换分类/搜索关键词导致首项 `mediaKey` 变化时，调用 `entrance.reset()` 重新触发一轮交错入场。
   - 切换底部页面 / Tab 重新回到已有内容的列表（如 `onHiddenChanged(false)`）时，调用 `RecyclerView.replayStaggeredEntrance()` 对当前可见子项重播一轮交错弹性入场（不触发 Adapter 重绑，避免图片闪烁和丢失滚动位置）。
   - 加载更多分页追加时**不调用** `reset()`，新增位置自然接续入场。
3. **回收与触摸打断安全**：在 `onViewRecycled` 中统一调用 `holder.itemView.cancelStaggeredEntrance()`（取消动画、清零粘滞 `startDelay` 并立即复位 `alpha = 1f`、`translationY = 0f`、`scale = 1f`）；若入场途中被 `attachPressFeedback` 按下打断，按压反馈必须接管并收敛 `translationY = 0f` 与 `restingAlpha = 1f`，严禁残留纵向偏移导致网格同行错位。
4. **减弱动画无障碍适配**：必须检查系统动画开关（`isMotionEnabled(context)`）；关闭动画时立即恢复 `alpha = 1`、`translationY = 0`、`scale = 1` 静止直出。
5. **按压反馈配套**：可点击的视频卡片统一挂载 `attachPressFeedback(PressFeedbackTier.CARD)`（海报卡与横向列表卡一致，`0.985f` 微沉降），同样遵循系统减弱动画设置。
