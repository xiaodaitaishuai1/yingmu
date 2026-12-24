# UI 设计索引

界面实现、设计评审或视觉验收时，先读[设计规范](../../DESIGN.md)，再查对应页面与共享模式。需求编号与设备验收流程见[界面工作流](../conventions/ui-workflow.md)。

| 要做的事 | 设计文档 |
| --- | --- |
| 查询全应用色板、圆角、按钮状态、左滑移除与长按浮起预览规范 | [悬浮舱全应用 UI 设计基准](dynamic-capsule-ui.md) |
| 新增或调整底部弹层、居中对话框、安全区或弹窗动效 | [弹窗容器](components/dialogs.md) |
| 调整导航栏、工具栏和按钮组，或处理固定底部操作栏与可折叠顶栏的滚动联动 | [操作栏与分组](patterns/action-bars.md) |
| 新增或修改横向/垂直滚动的标签栏、筛选条、列表、弹层或卡片轨道 | [滚动与边缘渐隐](patterns/horizontal-scroll.md) |
| 新增或修改按钮、卡片、胶囊的按压反馈或点击涟漪样式 | [按压反馈与圆角点击态](patterns/press-feedback.md) |
| 新增或修改视频列表、推荐列表或卡片交错弹性入场动效 | [视频列表交错弹性入场动效](patterns/motion-stagger.md) |
| 对齐无描边且无背景的按钮，或修改这些按钮的热区 | [无边框按钮的视觉对齐](patterns/button-alignment.md) |
| 修改播放详情、选集轨、全部集数弹窗或跳过设置 | [播放详情设计基准](player-detail.md) |
| 修改搜索结果卡片或集数预览标签 | [搜索结果卡片](search-results.md) |
| 修改下载合集的剧集列表或离线管理操作 | [下载合集二级页](download-collection.md) |
| 新增或修改 Android 内容区的加载骨架、失败、空态或重试 | [内容加载与状态反馈](patterns/loading-skeleton.md) |

共享交互按主题放在 `patterns/`，页面规格放在 `design/` 下对应专题。主题、排版、间距等有需要独立维护的设计说明时放在 `foundations/`，共享控件的用法和适用边界放在 `components/`。新增有独立阅读场景的设计页时，在上表登记。
