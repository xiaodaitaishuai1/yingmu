# 项目协作规则

本文件适用于整个仓库。遵循用户当前明确指示和适用的就近规则。使用中文交流，优先保证正确性，尽量缩小改动范围，保留无关修改。

## 提交与验证

- 动手前核对需求与相关实现。提交前执行与改动相关的检查，涉及界面或资源时运行 Android Lint。
- 界面工作先读[设计规范](DESIGN.md)，并按[界面工作流](docs/conventions/ui-workflow.md)核对需求编号、设计基准和设备截图。
- 提交使用 Conventional Commits 风格和中文摘要，每个提交聚焦一个目的。PR 写明目的、已执行的检查和关联问题。涉及布局、颜色、图标或交互时附设备截图，说明设备或 API 级别。
- 本地 SDK 配置、构建产物、设备文件及新增密钥、令牌和账户凭据留在本机。

## 按任务阅读

按当前任务查阅相关专题。新增或修改团队规则时，先更新负责该主题的文档，并同步维护阅读入口。

| 任务 | 入口 |
| --- | --- |
| 新增、移动或修改项目文档与团队规则 | [文档结构与规则维护](docs/conventions/documentation.md) |
| 查询当前功能要求、设计基准、验收或历史决策 | [项目文档索引](docs/README.md) |
| 修改、构建或测试 Android | [Android 开发指南](docs/android-development.md) |
| 界面设计、视觉对齐或多轮 UI 修复 | [界面工作流](docs/conventions/ui-workflow.md) |
| 新增或修改底部弹层、居中对话框、弹窗选项卡片或抽屉动效 | [弹窗容器](docs/design/components/dialogs.md) |
| 新增或修改 Android 底部导航、固定底部操作栏或随列表折叠的顶栏 | [固定底部操作与列表滚动](docs/design/patterns/action-bars.md#android-固定底部操作与列表滚动) |
| 新增或修改 Android 内容区的加载、失败、空态或重试 | [内容加载与状态反馈](docs/design/patterns/loading-skeleton.md) |
| 新增或修改横向/垂直滚动标签、筛选条、列表、弹层及表格 | [滚动与边缘渐隐](docs/design/patterns/horizontal-scroll.md) |
| 新增或修改按钮、卡片、胶囊的按压反馈或点击态 | [按压反馈与圆角点击态](docs/design/patterns/press-feedback.md) |
| 对齐无描边且无背景的按钮，或修改其热区 | [按钮视觉对齐](docs/design/patterns/button-alignment.md) |
| 新增或修改视频封面、视频卡片或分类导航 | [分类浏览与共享视频卡片](docs/design/catalog-discovery.md) |
| 新增或修改视频列表、推荐列表或卡片入场动效 | [视频列表交错弹性入场动效](docs/design/patterns/motion-stagger.md) |
| 新增或修改数据源优先级缓存、番剧播放或下载选源排序 | [数据源优先级缓存](docs/architecture/source-priority-cache.md) |
| 修改或构建 HarmonyOS | [HarmonyOS 开发指南](HarmonyOS/README.md) |


## 模拟器
- 可选的 android studio模拟器如果有可以使用的 则不需要新建 直接使用
