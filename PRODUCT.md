# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Users

中文影视和番剧观众，主要在手机上看长剧集和连载番剧，通勤、睡前、家中 Wi-Fi 三种场景并存。平板是次要但必须可用的设备。典型行为是"追一部几十集的剧，每天看一两集，偶尔预先下载几集离线看"。

## Product Purpose

爱壹帆是原生视频客户端：浏览影视与番剧、按日历追番、下载后离线观看。详情页与播放页合一，用户在同一屏完成播放、选集、收藏、下载和离线观看。成功意味着用户能在三秒内开始播放正确的一集，或者在无网络时确信已下载的集数可用。

## Positioning

番剧与影视共用一条详情页与一套下载链路，并对番剧片源做实时解析；这使"按日历追番 + 批量离线下载"同时存在于一个应用里，而不是分成两个产品。

## Operating Context

- 竖屏为主，单手操作，通常在移动网络或公共 Wi-Fi 下。
- 剧集数量可达几十集；番剧标题常常很长（"第 1 集 初次相遇"这类中文标题完整呈现是刚需）。
- 网络与上游片源不稳定：解析可能失败，下载可能排队或等待 Wi-Fi。
- 同时存在浅色、深色和跟随系统三种外观。

## Capabilities and Constraints

- 播放入口：Media3；详情页上方为固定高度的播放器，下方为可滚动内容列。
- 下载：批量选集、暂停/恢复、仅 Wi-Fi、准备阶段逐集解析、结果阶段区分已添加/已存在/失败。
- 详情正文使用横向选集轨，「全部集数」弹窗按设备宽度及剧集标题调整列数。尺寸和交互见[播放详情设计基准](docs/design/player-detail.md)。
- 标题来自上游接口，长度不可控；不得为排版截断到无法区分。
- 已有视觉 token：浅/深两套页面底色、surface、text_primary/secondary、accent `#FF7A1A`、outline、field_bg。

## Evidence on Hand

- 界面截图见 [README 界面预览](README.md#界面预览)，包括[追番](docs/app-replica-v1/screenshots/cartoon.png)、[播放详情](docs/app-replica-v1/screenshots/player.png)和[全屏播放](docs/app-replica-v1/screenshots/player_detail.png)。
- 布局与逻辑：`activity_video_player.xml`、`item_episode_card.xml`（历史名称 `item_episode.xml`）、`sheet_download_selection.xml`、`VideoPlayerActivity.kt`、`DownloadSelectionDialog.kt`。
- 剧集标题为上游真实数据；预览中一律使用真实截图与上游命名的示例标题，不编造播放量或评分。

## Product Principles

- 选集是详情页的主体，不是附属：能在三秒内找到并播放正确的一集。
- 下载状态必须始终可见，且不因流程阶段变化让界面跳动。
- 长标题是常态而非边界情况；任何时候都不得把标题压到无法区分。
- 手机优先，平板不崩：布局随宽度重排而不是缩放。
- 沿用已有色板与主题，改动集中在这两个页面的信息层级与组件形态。

## Accessibility & Inclusion

- 触控目标最小 48×48dp，间距至少 8dp。
- 下载选中状态不能只靠颜色区分（现有实现已在颜色之外补充无障碍描述）。
- 必须支持系统字体放大到 1.3–1.5 倍不截断标题。
