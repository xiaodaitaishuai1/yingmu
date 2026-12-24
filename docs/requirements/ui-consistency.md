# 弹窗与操作栏统一

[设计入口](../../DESIGN.md) · [验收记录](../validation/ui-consistency.md)

| 编号 | 用户要求与验收条件 | 当前状态 | 代码位置 | 验收证据 |
| --- | --- | --- | --- | --- |
| #1 | 底部和居中弹窗各有共享容器。打开选集、下载选择或删除确认时，底部容器背景延伸到屏幕底边，操作内容避开系统导航栏。底部弹窗统一上滑进场、下滑退场，点外部、返回或下拖可关闭。居中确认和进度提示沿用同一居中窗口样式。 | 已修 | `core/ui/AppBottomSheetDialog.kt`、`core/ui/AppAlertDialog.kt` | 手机和平板的浅色、深色截图，见[验收记录](../validation/ui-consistency.md#2026-12-07-验证) |
| #2 | 设计文档明确主题、间距、对齐、热区和弹窗容器的复用方式，项目规则可直接找到规范和官方依据。 | 已验收 | `DESIGN.md`、`AGENTS.md` | 文档链接、颜色资源和 DESIGN.md CLI 检查通过 |
| #3 | 排查导航栏、工具栏和操作组。下载库、下载合集和任务页的「编辑／完成」以文字可见边缘对齐各自正文，同组操作紧凑，独立组之间留出更大的间距。普通和编辑态的触控、阅读顺序和可用宽度均可复验。 | 已修 | `fragment_download_library.xml`、`activity_download_collection.xml`、`activity_downloads.xml`、`download_edit_actions.xml`、`HarmonyOS/entry/src/main/ets/pages/` | 下载三页的设备截图已留存。HarmonyOS 设备验收待补 |
| #4 | Android 操作按钮使用统一圆角，详情收藏和分享去除描边，三枚按钮完整显示轮廓 | 已修 | `DESIGN.md`、共享按钮样式 | 手机和平板模拟器截图，见[验收记录](../validation/ui-consistency.md#android-操作按钮圆角4) |
| #5 | Android 首页左上角的 App 图标固定为圆形。 | 已验收 | `fragment_home.xml`、`ic_home_logo.xml` | API 37 手机和平板窗口的浅色、深色截图，见[验收记录](../validation/ui-consistency.md#android-首页圆形图标5) |
| #6 | Android 下载 Tab 空库时顶栏固定，空态内容放不下时可独立滚动到「去首页看看」。短列表保持位置，长列表可通过触摸及无障碍操作折叠顶栏。点击「编辑」或长按后，「全选」「删除」立即完整可见，有选中项后可删除。手机在 Tabs 上方，宽屏在系统安全区内。 | 已验收 | `fragment_download_library.xml`、`DownloadLibraryFragment`、`MainActivity` | 手机、平板窗口及矮窗口截图，见[验收记录](../validation/ui-consistency.md#android-下载-tab-底部编辑栏6) |
| #7 | Android「我的」观看记录复用首页、短剧和追番的历史图标，并删除专用旧图标 | 已验收 | `fragment_mine.xml`、`ic_catalog_history.xml` | [设备复验](../validation/ui-consistency.md#我的观看记录图标) |
| #8 | Android「我的」各选项的图标统一为圆角描边和主题橙色 | 已验收 | `fragment_mine.xml`、`MineActionIcon` | [设备复验](../validation/ui-consistency.md#我的选项图标) |
