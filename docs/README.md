# 项目文档

[项目介绍与快速开始](../README.md) · [Android 产品定位](../PRODUCT.md) · [项目协作规则](../AGENTS.md)

## 开发

| 要做的事 | 去哪里读 |
| --- | --- |
| 构建 Android、查依赖、修改代码或验证交付 | [Android 开发指南](android-development.md) |
| 了解或复用数据源优先级缓存、番剧播放/下载选源排序 | [数据源优先级缓存](architecture/source-priority-cache.md) |
| 构建 HarmonyOS 或了解已有功能 | [HarmonyOS 开发指南](../HarmonyOS/README.md) |
| 整理 UI 需求或做视觉验收 | [界面工作流](conventions/ui-workflow.md) |
| 查阅主题、间距、共享组件或页面规格 | [设计规范](../DESIGN.md) · [UI 设计索引](design/README.md) |
| 新增、移动或修改项目文档与团队规则 | [文档结构与规则维护](conventions/documentation.md) |

## 当前维护的专题

| 专题 | 需求与状态 | 设计基准 | 验收 |
| --- | --- | --- | --- |
| 影幕 TV | [编号清单](requirements/tv.md) | [电视界面与配对](superpowers/specs/2026-08-03-tv-apk-adaptation-design.md) | [设备记录](validation/tv.md) |
| 悬浮舱（Dynamic Capsule）全应用 UI 重构 | [编号清单](requirements/dynamic-capsule-ui.md) | [设计基准](design/dynamic-capsule-ui.md) | [设备记录与复验](validation/dynamic-capsule-ui.md) |
| Android 搜索结果 | [编号清单](requirements/search-results.md) | [搜索结果卡片](design/search-results.md) | [设备记录与复验](validation/search-results.md) |
| 分类浏览与共享视频卡片 | [编号清单](requirements/catalog-discovery.md) | [分类浏览与共享视频卡片](design/catalog-discovery.md) | [设备记录与复验](validation/catalog-discovery.md) |
| 播放详情、听视频、选集与跳过设置 | [编号清单](requirements/player-detail.md) | [播放详情](design/player-detail.md) | [设备记录与复验](validation/player-detail.md) |
| Android 下载合集 | [编号清单](requirements/download-collection.md) | [合集二级页](design/download-collection.md) | [设备记录与复验](validation/download-collection.md) |
| Android 加载骨架 | [编号清单](requirements/loading-skeleton.md) | [共享加载规格](design/patterns/loading-skeleton.md) | [设备记录与复验](validation/loading-skeleton.md) |
| 底部标签切换与「我的」顶部图 | [编号清单](requirements/tab-performance.md) | [运行规格](validation/tab-performance.md#验收条件) | [设备记录与复验](validation/tab-performance.md) |
| 横向滚动与边缘渐隐 | [编号清单](requirements/horizontal-scroll.md) | [共享交互规格](design/patterns/horizontal-scroll.md) | [设备记录与复验](validation/horizontal-scroll.md) |
| 弹窗与操作栏统一 | [编号清单](requirements/ui-consistency.md) | [设计规范](../DESIGN.md) | [验收记录](validation/ui-consistency.md) |
| 整库审查修复 | [编号清单](requirements/review-reliability.md) | [设计规范](../DESIGN.md) | [复验记录](validation/review-reliability.md) |

用需求清单核对范围与状态，用设计基准核对现行尺寸和交互。验收记录附检查条件、结果与复验入口。修改已有专题时更新对应文档，并在结果中注明受影响的需求编号。新增正式专题时补入上表。本地规划文件的用法见[界面工作流](conventions/ui-workflow.md#二目录与文件约定)。

## 历史与参考

| 资料 | 用途 |
| --- | --- |
| [V1 复刻文档](app-replica-v1/README.md) | 原版分析、早期架构、视觉取舍及路线图 |
| [专题设计](superpowers/specs/) · [实施计划](superpowers/plans/) | 追溯各专题当时的方案和实施步骤 |
| [观影体验增强](viewing-experience-validation.md) | 追溯 2026-11-06 对继续观看、收藏、历史和定时暂停的交付及验收 |
| [HarmonyOS 迁移计划](../HarmonyOS/docs/2026-11-06-harmonyos-next-migration.md) | 追溯 HarmonyOS 移植阶段和当时的验证范围 |
| [播放缓冲参数与首帧验证](validation/playback-buffer-decision.md) | 起播门槛 A/B 实测、取流阶段收益与复验方式 |

历史设计和计划记录写作当时的范围。遇到较新的同专题需求或设计基准时，以当前维护的条目为准。
