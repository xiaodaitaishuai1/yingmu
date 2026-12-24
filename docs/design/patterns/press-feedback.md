# 按压反馈与圆角点击态规范

全应用所有可点击控件统一采用「物理按压反馈 + 严格裁剪到圆角的点击涟漪」，禁止出现超出圆角边框的矩形或圆形光效溢出。

## 四档物理按压反馈

通过共享扩展 [PressFeedback.kt](../../../app/src/main/java/com/aiyifan/app/core/ui/PressFeedback.kt) 的 `View.attachPressFeedback(tier)` 为可交互控件绑定统一弹性按压手感：

| 档位 | 适用控件 | 按下反馈 |
| --- | --- | --- |
| `PressFeedbackTier.BUTTON` | 胶囊按钮、排序/编辑按钮、主操作按钮、底部操作栏按钮、底部导航项 | 轻微缩放回弹 + 透明度反馈 |
| `PressFeedbackTier.CARD` | 视频卡片、继续观看卡、搜索结果卡、「我的」功能入口与弹窗选项卡片 | 温和卡片按压缩放，避免晃眼 |
| `PressFeedbackTier.ICON` | 顶栏返回、搜索、历史、全屏/播放器图标按钮、浮窗按钮 | 紧凑回弹 |
| `PressFeedbackTier.LINK` | 文本链接、详情/全部入口、轻量文字动作 | 轻微透明度与缩放 |

- **例外**：接入左滑移除（`SwipeRevealCoordinator`）的列表项卡片与删除动作按钮不叠加缩放按压监听，避免与横向滑动手势冲突。

## 严禁圆角控件叠加未裁剪前景涟漪

- **禁止**在任何带圆角背景（如 `bg_chip`、`bg_chip_selected`、`bg_accent_pill`、`bg_surface`、`bg_mine_theme_pill`、圆角卡片或胶囊按钮）的视图上添加 `android:foreground="?attr/selectableItemBackground"` 或 `android:foreground="?attr/selectableItemBackgroundBorderless"`。系统默认前景涟漪不受背景圆角裁剪，点击时会出现超出边框的白色矩形方框或溢出圆晕。
- **正确做法**：将圆角 `<shape>` 包裹在 `<ripple android:color="?attr/colorControlHighlight">`（或深色透明底使用半透明白色 `#33FFFFFF`）中作为控件 `android:background`，由 Android `RippleDrawable` 自动按圆角轮廓严格裁剪点击光效。标准示例：
  - [bg_chip.xml](../../../app/src/main/res/drawable/bg_chip.xml) / [bg_chip_selected.xml](../../../app/src/main/res/drawable/bg_chip_selected.xml)
  - [bg_accent_pill.xml](../../../app/src/main/res/drawable/bg_accent_pill.xml)
  - [bg_surface.xml](../../../app/src/main/res/drawable/bg_surface.xml)
  - [bg_mine_theme_pill.xml](../../../app/src/main/res/drawable/bg_mine_theme_pill.xml) / [bg_circle_surface_btn.xml](../../../app/src/main/res/drawable/bg_circle_surface_btn.xml)
- 仅无背景纯图标按钮（如播放器无底色控制图标、无描边关闭图标）允许使用 `android:background="?attr/selectableItemBackgroundBorderless"`。
