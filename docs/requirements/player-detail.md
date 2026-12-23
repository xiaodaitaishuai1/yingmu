# 播放详情需求

本页维护用户确认的需求编号和验收状态。
[现行设计基准](../design/player-detail.md) · [验收记录与复验入口](../validation/player-detail.md)

代码位置和验收证据保留对应轮次的记录。设备产物存放在本地 `artifacts/`，按手头的记录或复验步骤查阅。

## 用户原始问题（用户于 2026-12-05 确认）

| 编号 | 用户原话/原意 | 状态 | 代码位置 | 验收证据 |
|------|--------------|------|---------|---------|
| #1 | 下载按钮颜色和预览不一致 | 已验收 | `activity_video_player.xml:147`、`styles.xml` `EpisodeActionButton.Primary` | `artifacts/detail-page/verify/09-after-fix.png` |
| #2a | 选集的选项和片源没有和页面其它组件对齐 | 已验收 | 外层 FrameLayout 负 16dp margin（`episode_rail_negative_margin`） | `artifacts/detail-page/verify/06-left-edge-zoom.png` |
| #2b | 左右两侧滚动的区域应该渐隐消失，而不是直接消失 | 已验收 | `bg_episode_rail_fade_start` 16dp / `bg_episode_rail_fade_end` 22dp | `artifacts/detail-page/verify/05-right-edge-zoom.png` |
| #3 | 选集在详情页底部的宽度太宽 | 已验收 | `BoundedWidthLinearLayout`、`episode_card_max_width` | `artifacts/detail-page/verify/04-detail-scrolled.png` |
| #4 | 自动跳过片头片尾和设置跳过时间还是和预览不一致 | 已验收 | `SeriesSkipLabels.summary` 真实数值；单集隐藏 | `artifacts/detail-page/verify/04-detail-scrolled.png`、`19-tablet-detail.png` |
| #5 | 弹窗不要固定三列，按内容动态，最少两列最多 3 列，内容垂直水平居中 | 已验收 | 手机 3 列 / 平板 5 列 | `artifacts/detail-page/verify/11-picker-phone.png`、`artifacts/detail-page/verify/23-tablet-picker.png` |
| #6 | 设置跳过时间的弹窗还是和预览不一致 | 已验收 | 时间轴 + `SeriesSkipMarkers.canMark` 解耦 | `artifacts/detail-page/verify/29-tablet-timeline-fixed.png`、`artifacts/detail-page/verify/32-timeline-zoom.png` |

用户补充要求：**「所有的 UI 样式都应该参考预览，如果没有则创建！我们以后的样式也会以这个页面为基准！」**

## 用户澄清

### Android 听视频

| 编号 | 用户原话或原意 | 状态 | 代码位置 | 验收证据 |
| --- | --- | --- | --- | --- |
| #59 | 仅保留横竖屏播放器内的耳机按钮，移除在线及离线详情操作栏的听视频入口，返回时接续同一集、进度和播放状态 | 已验收 | `activity_video_player.xml`、`VideoPlayerActivity` | `artifacts/banner-player/phone-light-online.png`、`tablet-dark-offline.png`，本轮验收范围为操作栏布局 |
| #60 | 独立听视频页只播放音频，提供封面、影片与集数信息、上一集、播放／暂停、下一集 | 已验收 | `ListenVideoActivity`、`VideoPlaybackController`、`activity_listen_video.xml` | `artifacts/detail-page/listen-video-episodes/{phone,tablet}/{light,dark}/01-listen-video.png` |
| #61 | 关屏或锁屏后继续播放 | 未修 | `ListenVideoService`、`VideoPlaybackController` | 待设备验收 |
| #83 | 听视频页显示当前集与总集数，可从“全部选集”弹层自选在线剧集播放；离线仅允许选择已下载剧集，并升级为沉浸式卡片布局 | 已验收 | `ListenVideoActivity`、`VideoPlaybackController`、`EpisodePickerSheet`、`activity_listen_video.xml` | `artifacts/detail-page/listen-video-episodes/{phone,tablet}/{light,dark}/01-listen-video.png` · [设备复验](../validation/player-detail.md#2026-12-21-听视频集数与视觉优化83) |
| #84 | 播放详情页按 Home 离开后，系统画中画失败时保留完整详情或全屏布局，返回应用不自动切换应用内小窗，当前集与进度保持不变；返回键主动进入应用内小窗的行为保留 | 已验收 | `VideoPlayerActivity.onUserLeaveHint`、`VideoPlayerActivity.onStart` | [设备回归与截图](../validation/player-detail.md#2026-12-23-home-返回详情页回归84) |

### Android 播放详情

| 编号 | 用户原话/原意 | 状态 | 代码位置 | 验收证据 |
| --- | --- | --- | --- | --- |
| #82 | 去掉相关推荐和其逻辑（原编号 #56，与下方「播放器布局与手势」的 #56 重复，现改编号为 #82；历史记录，后续由离线与在线底部推荐重构及 #77–#80 更新） | 已验收 | `activity_video_player.xml`、`VideoPlayerActivity.renderDetail`、`RemoteCatalogRepository.parseVideoDetail` | `artifacts/detail-page/remove-related-recommendations/`（手机和平板浅色、深色及离线播放） |
| #77 | 播放详情在线态将系列关联与相似推荐拆分为「系列作品」（横向渐隐海报轨，标注前传/续集/番外/衍生/同系列，无关联作品时自动隐藏）与「相关推荐」（手机 3 列 / 平板 4 列海报网格，扩充上限至 12 部且与系列作品严格去重）两个区块 | 已验收 | `activity_video_player.xml`、`item_related_series_video.xml`、`RelatedSeriesAdapter.kt`、`PlayerRelatedSectionController.kt` | `artifacts/detail-page/related-recommendations/{phone,tablet}/{light,dark}/` · [设备复验](../validation/player-detail.md#系列作品与相关推荐双区块及页内回退栈7780) |
| #78 | 四类内容（番剧、电影、电视剧、短剧）统一接入 `RelatedVideosRepository` 多级相关性召回与确定性打散重排：番剧融合 Animeko 关联条目与协同推荐（剔除负数 ID 与外链广告并回退 Bangumi 动画关联/题材浏览），影视与短剧结合系列词干/主创搜索与频道题材地区标签筛选重排，摆脱固定榜单 | 已验收 | `RelatedVideosRepository.kt`、`CatalogRelatedScorer.kt`、`SeriesTitleExtractor.kt`、`AnimeSubjectRelationsClient.kt` | `RelatedVideosRepositoryTest`、`artifacts/detail-page/related-recommendations/phone/light/04-catalog-tv-related.png`、`05-short-drama-crime.png`、`06-short-drama-costume.png` |
| #79 | 点击「系列作品」或「相关推荐」采用单播放页实例就地切换与环路去重浏览回退栈（上限 8 层），先保存当前观看进度并滚回顶部，非全屏返回优先回退上一部影片 | 已验收 | `PlayerNavigationHistory.kt`、`PlaybackPresentationPolicy.kt`、`VideoPlayerActivity.kt` | `VideoPlayerBackBehaviorTest`、`artifacts/detail-page/related-recommendations/phone/light/02-inplace-switch-target.png`、`03-back-popped-previous.png` |
| #80 | HarmonyOS 端播放详情页同步补齐「系列作品」横滑轨（按可滚动溢出状态与完整卡片高度绘制左 16vp / 右 22vp 边缘渐隐）、「相关推荐」网格（最多 12 部）、四类内容相关性召回重排（含短剧 `type=8` 嵌套解析与番剧三级补齐链路）、异步三通道代次守卫与页内环路去重回退栈 | 已修 | `HarmonyOS/entry/src/main/ets/common/network/SeriesRelationPolicy.ts`、`AnimeRelatedCatalog.ts`、`RelatedCatalog.ts`、`VideoCatalog.ts`、`HomeRepository.ets`、`RelatedVideoSections.ets`、`VideoDetailBody.ets`、`VideoDialogs.ets`、`VideoPlayerStage.ets`、`VideoPageSession.ts`、`VideoPanelOptions.ts`、`VideoPage.ets` | `node --test "HarmonyOS/tests/*.test.cjs"`（2026-12-17 复测：8 个文件共 20 项测试通过）· [分类、季数与重试复验](../validation/player-detail.md#2026-12-16-推荐分类番剧季数与重试回归) · 待在 DevEco Studio 完成原生构建与设备复验 |

### Android 番剧自动选源

| 编号 | 验收条件 | 状态 | 代码位置 | 验收证据 |
| --- | --- | --- | --- | --- |
| #52 | 按 Animeko v6.4.1 并行查站和分阶段选源，手选可抢占，失败时复用本集候补并保留进度 | 已验收 | `AnimeSourceQuery`、`VideoPlaybackController`、`AnimePlaybackSourceSheet` | `artifacts/detail-page/anime-source-selection/pixel-7a/` |
| #53 | 首播、切集和手动切源时，播放器显示圆形进度及当前加载阶段 | 已验收 | `VideoPlayerActivity`、`VideoPlaybackController` | `artifacts/detail-page/rounded-actions-and-replay/` |
| #54 | 已出首帧的同一集复播优先直解成功线路，失效时重新匹配 | 已验收 | `VideoPlaybackController`、`AnimeOnlineSources` | `artifacts/detail-page/rounded-actions-and-replay/replay-page.png`、`artifacts/detail-page/rounded-actions-and-replay/replay-process.png` |
| #62 | Android 追番在线播放与离线播放自动去掉已确认的 HLS 中插广告，新下载直接排除广告分片 | 已验收 | `HlsAdFilter`、`HlsAdPlaylistParserFactory`、`VideoPlaybackController`、`DownloadRuntime` | [Pixel 6 设备复验](../validation/player-detail.md#追番-hls-中插广告62) |
| #67 | 从搜索、收藏、历史与追番入口打开番剧时统一自动定位目标集并启动准备；详情请求期间视频区中央即显示加载提示 | 已验收 | `SearchActivity`、`CollectionActivity`、`HistoryActivity`、`HomeFragment`、`VideoPlayerActivity` | `artifacts/detail-page/animeko-source-alignment/{phone,tablet}/{light,dark}/01-loading-detail.png` |
| #68 | 播放器中央覆盖完整生命周期友好提示（加载信息、自动选源及回退目标、解析链接附引导、解析成功准备视频、中途缓冲及慢缓冲提示、细分失败原因与切换片源／重试操作），此条扩展 #53 | 已验收 | `VideoPlaybackController`、`VideoPlayerActivity`、`activity_video_player.xml` | `artifacts/detail-page/animeko-source-alignment/{phone,tablet}/{light,dark}/02`、`03`、`09` |
| #69 | 按番剧条目与站点维度提供 30 分钟 TTL 查询缓存并结合已播／浏览记忆回放，退出重进或切集直接复用已匹配源与站点剧集表，不重复全网查源 | 已验收 | `AnimeSubjectMatchCache`、`AnimeOnlineSources`、`VideoPlaybackController` | `AnimeSourceAlignmentDeviceTest`、`AnimePlaybackReplayAndStagesTest` |
| #70 | 详情页换源入口升级为摘要卡片：采用与选集选项一致的 `chip_bg` + `1dp outline` 样式；查源中显示进度条与「正在查找数据源 · X/Y」（0 完成无孤立冒号，完成后顺接站点图标流）；选中后显示 24dp 源图标、`源名称 · 线路`、模糊或异名绑定片名提示与「更换」操作；无可用源显示警示态 | 已验收 | `AnimeSourceSummaryView`、`view_anime_source_summary.xml`、`bg_anime_source_summary.xml` | `artifacts/detail-page/animeko-source-alignment/{phone,tablet}/{light,dark}/02`、`04` |
| #71 | 选源面板采用分组层级排版：顶栏收纳自动重选与更新配置，分段滑块切换自动匹配／手动查找；可用源卡片置顶高亮当前源，不可用或受限站点底部折叠分组并支持行内单站重试；支持手动按源搜条目、选线路与剧集播放并按位置偏移记忆后续切集 | 已验收 | `AnimePlaybackSourceSheet`、`sheet_anime_playback_sources.xml`、`AnimeManualBrowseController` | `artifacts/detail-page/animeko-source-alignment/{phone,tablet}/{light,dark}/05`、`06` |
| #72 | 番剧离线下载采用方案 B：已有可用播放源时直达该源选集页，顶部显示当前下载源图标与「切换」入口（无可用源时先选源）；移除「仅当前集／当前集及之后／全选可用」冗余快捷按钮，保留全选与单选；预判置灰「该源暂无」剧集并将所选线路与请求头持久化注入下载链路 | 已验收 | `DownloadSelectionDialog`、`AnimeDownloadSourceController`、`DownloadMetadata`、`DownloadRuntime` | `artifacts/detail-page/animeko-source-alignment/{phone,tablet}/{light,dark}/07`、`08` |
| #73 | 统一番剧详情页换源卡片、收藏按钮与分享按钮的次级表面背景与描边风格（`chip_bg` + `1dp outline`），同时修复播放器失败遮罩上「重试」按钮在明暗主题下的文字对比度 | 已验收 | `styles.xml`、`bg_anime_source_summary.xml`、`activity_video_player.xml` | `artifacts/detail-page/animeko-source-alignment/{phone,tablet}/{light,dark}/04`、`09` |
| #74 | 统一下载弹窗容器背景（`surface`）与剧集选项未选／已选配色风格（`chip_bg` + `outline` ／ `episode_card_current_bg` + `accent`）与选集弹窗一致，并修复剧集选项内容与复选框的垂直居中对齐 | 已验收 | `sheet_download_selection.xml`、`item_download_episode_row.xml`、`item_download_episode.xml`、`DownloadEpisodeAdapter` | `artifacts/detail-page/animeko-source-alignment/{phone,tablet}/{light,dark}/07`、`10` |
| #75 | 全局底部弹层升级为临界阻尼弹簧抽屉（`ζ = 1.0`，最高锚点硬性限高不越界拉伸），按内容高度自适应停靠锚点（短弹层两态、长弹层约 58% 半屏／约 90% 全展开／关闭三态）、支持折叠项展开自动升高并按松手滑动速度自动投射吸附，全屏右侧抽屉同步升级弹簧曲线 | 已验收 | `AppBottomSheetDialog`、`SpringSheetFrameLayout`、`SpringSheetContentReveal`、`BottomSheetSpringPhysics`、`PanelMotion`、`EpisodePickerSheet`、`DownloadSelectionDialog`、`AnimePlaybackSourceSheet`、`AnimeManualBrowseController` | `artifacts/detail-page/animeko-source-alignment/{phone,tablet}/{light,dark}/10`、`11` · [设备复验](../validation/player-detail.md#番剧数据源体验对齐样式统一与阻尼弹性抽屉6775) · `artifacts/detail-page/anime-source-recovery/{phone,tablet}/{light,dark}/14-list-swipe-expanded.png` |
| #76 | 细化 #68。番剧当前集无可用源时点「重试」直接自动重选。详情页通过标题下的摘要卡换源，视频中央仅留「重试」。全屏时同时提供「切换数据源」和「重试」 | 已验收 | `VideoPlayerActivity`、`AnimePlaybackOverlayController`、`activity_video_player.xml` | `artifacts/detail-page/anime-failure-actions/{phone,tablet}/{light,dark}/09-failure-overlay.png`、`15-failure-fullscreen.png` |
| #81 | 统一视频播放页面（Android 竖屏/全屏与 HarmonyOS）的所有播放提示位置与复用组件：音量、亮度、2× 倍速、滑动进度、下一集提示、播放设置变更及页面内轻提示均显示在顶部居中（紧贴顶栏安全区下方）的同一提示胶囊中 | 部分（Android 手机已验收，HarmonyOS 代码已同步待设备验收） | `activity_video_player.xml`、`PlayerFeedbackController`、`VideoPlayerActivity`、`PlayerSettingsSheet`、`SleepTimerDialog`、`PlayerControlsOverlay.ets`、`VideoPage.ets` | `artifacts/detail-page/unified-player-feedback/01-portrait-favorite-feedback.png`、`02-portrait-volume-feedback.png`、`03-portrait-boost-feedback.png`、`05-fullscreen-volume-feedback.png`、`06-fullscreen-boost-feedback.png`、`07-fullscreen-speed-setting-feedback.png` |

### 播放器布局与手势

| 编号 | 已确认行为 | 状态 | 代码位置 | 验收证据 |
| --- | --- | --- | --- | --- |
| #55 | 从竖屏详情或横屏全屏进入系统画中画时，即使播放页被重建，小窗也只显示视频。展开时保留剧集和播放进度 | 已验收 | `VideoPlayerActivity` | `artifacts/detail-page/system-pip/emulator-api37/` |
| #56 | 竖屏和全屏画面右滑快进、左滑快退，拖动预览时间，松手定位 | 已验收 | `PlayerGesturePolicy`、`VideoPlayerActivity` | `artifacts/detail-page/seek-preview-picture-mode/` 下的 `seek-gesture-*.png` |
| #57 | 拖动进度条显示目标时间与可用的真实画面，卡片跟随滑块 | 已验收 | `PlayerSeekPreview`、`SeekPreviewSource` | `artifacts/detail-page/seek-preview-picture-mode/` 及 `artifacts/detail-page/seek-preview-cancellation/` |
| #58 | 竖屏和全屏可在播放菜单选择适应、填充、裁剪 | 已验收 | `PlayerSettingsSheet`、`VideoPlayerActivity` | `artifacts/detail-page/seek-preview-picture-mode/` 下的 `picture-*-fullscreen.png` |
| #26 | 竖屏选集从底部进出，遮罩淡入淡出 | 已修 | `EpisodePickerSheet` | `artifacts/detail-page/player-controls/android/phone/dark/playback-episodes-bottom-sheet.png` |
| #27 | 横竖屏播放／暂停移至底栏，移除中央按钮与详情页快进快退 10 秒。下一集、倍速和多集的选集入口位于全屏底栏 | 已验收 | `view_video_controls.xml`、`VideoPlayerActivity` | `artifacts/detail-page/player-controls/android/phone/dark/playback-toolbar-fullscreen.png` |
| #28 | 全屏工具栏隐藏后显示右侧抽屉，带标题选集单列，纯集号使用网格 | 已修 | `VideoPlayerActivity`、`EpisodePickerSheet` | `artifacts/detail-page/player-controls/android/phone/dark/playback-episodes-drawer.png` |
| #29 | 全屏双击切换播放且隐藏工具栏，横竖屏两侧长按临时 2×，松手恢复 | 已验收 | `PlayerGesturePolicy`、`VideoPlayerActivity` | 设备用例 `fullscreenDrawerAndPlaybackGestures` |
| #30 | 横竖屏跳过时间的分秒与标记同行，空输入用占位提示、按原逻辑标记 | 已验收 | `SeriesAutoSkipSheet`、`sheet_series_auto_skip.xml` | `artifacts/detail-page/player-controls/android/phone/dark/series-skip-markers-fullscreen.png` · [占位复验](../validation/player-detail.md#跳过时间占位复验30) |

#26 更新 #15 的面板动效。#29 更新详情页原来的长按拖动定位手势，进度条仍可定位。

### 播放器工具栏与菜单

| 编号 | 验收条件 | 状态 | 代码位置 | 验收证据 |
| --- | --- | --- | --- | --- |
| #37 | 横竖屏双击播放或暂停，保持工具栏当前显隐。单击同时切换两栏 | 已验收 | `VideoPlayerActivity` | `artifacts/detail-page/player-toolbar/phone-dark/playback-toolbar-fullscreen.png` |
| #38 | 上下栏边缘渐隐，视频中央无全屏遮罩。播放和暂停采用独立图形 | 已验收 | `view_video_controls.xml`、`activity_video_player.xml` | `artifacts/detail-page/player-toolbar/phone-dark/toolbar-portrait.png` |
| #39 | 竖屏移除重复标题、集数和空操作入口。菜单在右上，全屏在右下，定时暂停移入菜单 | 已验收 | `view_video_controls.xml`、`PlayerSettingsSheet` | `artifacts/detail-page/player-toolbar/phone-dark/toolbar-portrait.png` |
| #40 | 竖屏菜单行内切换倍速，菜单提供即时生效的自动连播开关 | 已验收 | `PlayerSettingsSheet`、`VideoPlaybackController` | `artifacts/detail-page/player-toolbar/phone-dark/toolbar-portrait-menu.png` |
| #41 | 长按 2× 提示出现在视频内偏上位置，使用专注于文字的半透明背景 | 已验收 | `VideoPlayerActivity`、`activity_video_player.xml` | `artifacts/detail-page/player-toolbar/phone-dark/toolbar-portrait-boost.png` |

#37 更新 #29 与 #33 的双击显隐规则。

### 播放器菜单与动效

| 编号 | 验收条件 | 状态 | 代码位置 | 验收证据 |
| --- | --- | --- | --- | --- |
| #45 | 横竖屏 2× 提示紧贴顶栏下方，全屏菜单移到右上，总时长为白色 | 已验收 | `activity_video_player.xml`、`view_video_controls.xml` | `artifacts/detail-page/player-panel-motion/phone-dark/toolbar-fullscreen-boost.png`、`playback-toolbar-fullscreen.png` |
| #46 | 全屏抽屉采用直角与黑色半透明遮罩，点画面关闭，菜单行距紧凑均匀 | 已验收 | `PlayerSidePanel`、`PlayerSettingsSheet` | `artifacts/detail-page/player-panel-motion/tablet-light/playback-fullscreen-menu.png` |
| #47 | 竖屏菜单的自动跳过与本剧跳过时间相邻，各项间距均匀 | 已验收 | `PlayerSettingsSheet` | `artifacts/detail-page/player-panel-motion/phone-light/toolbar-portrait-menu.png` |
| #48 | 竖屏选集遮罩原地淡入淡出，内容从底部进出，播放弹窗和工具栏动效协调 | 已验收 | `PlayerBottomSheet`、`PlayerSidePanel`、`VideoPlayerActivity` | `artifacts/detail-page/player-panel-motion/phone-dark/portrait-picker-motion.mp4` |

#45–#48 更新 #26、#31、#41 和 #44 的显示与动效规格。

### 播放器布局审查修复

| 编号 | 验收条件 | 状态 | 代码位置 | 验收证据 |
| --- | --- | --- | --- | --- |
| #31 | 全屏定时暂停保留「返回」，抽屉关闭按钮使用对应的无障碍名称 | 已验收 | `SleepTimerDialog`、`PlayerSidePanel` | `artifacts/detail-page/player-controls/review/phone-dark/sleep-timer-fullscreen-dialog.png` |
| #32 | 首次进入全屏后，详情加载完成即可选集 | 已验收 | `VideoPlayerActivity.renderDetail` | `artifacts/detail-page/player-controls/review/phone-dark/review-fullscreen-titled-before-play.png` |
| #33 | 单集或末集播完后，全屏双击可重播且保持工具栏隐藏 | 已验收 | `VideoPlayerActivity.PlayerGestureTouchListener` | 设备用例 `fullscreenDrawerAndPlaybackGestures` |
| #34 | 紧凑播放器底部可播放和暂停 | 已验收 | `view_video_controls.xml` | `artifacts/detail-page/player-controls/review/phone-dark/review-compact-playback-controls.png` |
| #35 | 窄抽屉完整显示分秒输入、单位及同行标记 | 已验收 | `sheet_series_auto_skip.xml` | `artifacts/detail-page/player-controls/review/phone-dark-font150/review-narrow-skip-fields.png` |
| #36 | 全屏纯集号布局按集号和状态图标的宽度决定列数 | 已验收 | `EpisodePickerSheet` | `artifacts/detail-page/player-controls/review/phone-dark-font150/review-narrow-episode-numbers.png` |
| #42 | 从暂停开始长按 2×，越过片尾跳过点仍留在当前集，松手恢复暂停和原倍率 | 已验收 | `VideoPlayerActivity` | `artifacts/detail-page/player-review-fixes/phone-dark/review-boost-past-outro.png` |
| #43 | 末集播完双击重播时应用当前片头跳过设置，保持工具栏显隐 | 已验收 | `VideoPlayerActivity`、`VideoPlaybackController` | `artifacts/detail-page/player-review-fixes/phone-dark/review-double-tap-replay.png` |
| #44 | 多集全屏退回窄竖屏后，右下角保留全屏按钮，底栏无空箭头 | 已验收 | `view_video_controls.xml` | `artifacts/detail-page/player-review-fixes/phone-dark/review-after-fullscreen-exit.png` |
| #49 | 双击在第二次抬手后确认，第二次触屏变成长按或滑动时由对应手势处理 | 已验收 | `VideoPlayerActivity.PlayerGestureTouchListener` | `artifacts/detail-page/player-review-followup/phone-dark/toolbar-fullscreen-boost.png` |
| #50 | 横竖屏定时暂停弹窗每次开启只接受一次选择，退场期间的再次点击不改变选项 | 已验收 | `SleepTimerDialog` | `artifacts/detail-page/player-review-followup/phone-dark/sleep-timer-fullscreen-dialog.png` |
| #51 | 全屏纯集号选集根据扣除安全区和网格内边距后的实际宽度决定列数 | 已验收 | `EpisodePickerSheet` | `artifacts/detail-page/player-review-followup/phone-dark/review-cutout-episode-numbers.png` |

### 2026-12-06 审查修复补充

| 编号 | 用户确认的修复范围 | 状态 | 代码位置 | 验收证据 |
|---|---|---|---|---|
| #23 | 首次播放番剧前可从齿轮打开并保存跳过设置 | 已验收 | `PlayerSettingsSheet.kt:33`、`VideoPlayerActivity.kt:477` | `artifacts/detail-page/review-followup/phone/review-anime-settings-before-play.png` |
| #24 | 已知时长且跳过时间为零时，保留时间轴和左右时间文本 | 已验收 | `SeriesSkipLabels.kt:17` | `artifacts/detail-page/review-followup/phone-dark/review-zero-skip-timeline.png` |
| #25 | 从选集弹窗重选当前集时，选集轨回到该集 | 已验收 | `VideoPlayerActivity.kt:399`、`VideoPlayerActivity.kt:1246` | `artifacts/detail-page/review-followup/tablet/review-picker-recentered.png` |

### 2026-12-06 审查修复

| 编号 | 用户确认的修复范围 | 状态 | 代码位置 | 验收证据 |
|---|---|---|---|---|
| #20 | 播完后点击当前集可重播 | 已验收 | `VideoPlayerActivity.kt:381`、`VideoPlaybackController.kt:515` | `artifacts/detail-page/review-fixes/phone/replay-dark.png` |
| #21 | 片源解析期间明确暂停选集动作，轨道仍能横滑 | 已验收 | `SimpleAdapters.kt:34`、`VideoPlayerActivity.kt:1212` | `artifacts/detail-page/review-fixes/phone/loading-light.png` |
| #22 | `4K` 等画质标签不进入剧集标题和集号 | 已验收 | `EpisodeTitles.kt:24` | `artifacts/detail-page/review-fixes/tablet/quality-light.png` |

### 2026-12-06 选集渐隐与时间轴

| 编号 | 用户原话或原意 | 状态 | 代码位置 | 验收证据 |
|---|---|---|---|---|
| #18 | 补充之前提到的选集边缘渐隐 | 已验收 | `EpisodeRailView.kt:15` | `artifacts/detail-page/edge-fade-timeline/phone/fade-close-up.png` |
| #19 | 设置本剧跳过时间弹窗的进度组件左右两侧仍需显示时间文本 | 已验收 | `SeriesAutoSkipSheet.kt:49` | `artifacts/detail-page/edge-fade-timeline/phone/skip-light.png`、`artifacts/detail-page/edge-fade-timeline/tablet/skip-dark.png` |

#18 重新打开 #17。旧遮罩会变暗，且详情列默认裁剪内边距，最外侧的渐变被截断。

### 2026-12-05 本轮收藏与选集交互

| 编号 | 用户原话或原意 | 状态 | 代码位置 | 验收证据 |
|---|---|---|---|---|
| #14 | 已收藏使用填充图标 | 已验收 | `VideoPlayerActivity.kt:552` | `artifacts/detail-page/rail-interactions/phone/favorite-light.png` |
| #15 | 选集弹窗全屏遮罩淡入淡出，避免从底部推上去 | 已验收 | `EpisodePickerSheet.kt:41`、`bottom_sheet_styles.xml:7` | `artifacts/detail-page/rail-interactions/phone/preview.mp4` |
| #16 | 底部选集可左右滑动，停止闪烁，点击左右两侧的选项平滑居中，边界处自然停止 | 已验收 | `VideoPlayerActivity.kt:377` | `artifacts/detail-page/rail-interactions/phone/preview.mp4`、`artifacts/detail-page/rail-interactions/tablet/centered-dark.png` |
| #17 | 选集两侧从透明渐变到半透明黑色，呈现逐渐消失的效果 | 部分（由 #18 重新验收） | `activity_video_player.xml` | 上一轮截图留档 |

#16 和 #17 重新验收旧版的居中和边缘渐隐。

### 2026-12-05 本轮选集和播放器设置

| 编号 | 用户原话或原意 | 状态 | 代码位置 | 验收证据 |
|---|---|---|---|---|
| #11 | 选集的选项标题最多显示两行 | 已验收 | `item_episode_pick.xml:37` | `artifacts/detail-page/skip-settings/phone/picker-dark.png` |
| #12 | 自动跳过片头片尾和设置本剧跳过时间放到视频右下角的设置弹出菜单 | 已验收 | `VideoPlayerActivity.kt:172`、`PlayerSettingsSheet.kt:49` | `artifacts/detail-page/skip-settings/phone/detail-light.png`、`artifacts/detail-page/skip-settings/phone/gear-dark.png` |
| #13 | 优化设置本剧跳过时间的弹窗，去掉重复内容，理顺布局和交互 | 已验收 | `sheet_series_auto_skip.xml:2`、`SeriesAutoSkipSheet.kt:21` | `artifacts/detail-page/skip-settings/phone/skip-light.png`、`artifacts/detail-page/skip-settings/tablet/skip-dark.png` |

#11 补充 #10 的标题规则。本轮入口与弹窗以 #12、#13 为准，旧 #4、#6 的截图作为历史记录。

### 2026-12-10 本剧跳过时间

| 编号 | 用户原意 | 状态 | 代码位置 | 验收证据 |
|---|---|---|---|---|
| #63 | 竖屏与全屏采用按进度标记的方案，将播放位置和片头片尾跳过范围合并到一条时间轴 | 已验收 | `SeriesAutoSkipSheet`、`sheet_series_auto_skip.xml` | [设备复验](../validation/player-detail.md#本剧跳过时间) |
| #64 | 缓冲或进度不可用时隐藏标记卡，进度恢复后自动显示。横竖屏标记按钮的跳过时长另起一行，生效提示放在标记卡与手动输入之间 | 已验收 | `SeriesAutoSkipSheet`、`sheet_series_auto_skip.xml` | [设备复验](../validation/player-detail.md#本剧跳过时间) |
| #65 | 弹窗内时间轴随视频更新，拖动时间轴定位并同步视频画面，可以直接标记目标位置 | 已验收 | `SeriesAutoSkipSheet`、`VideoPlayerActivity` | [设备复验](../validation/player-detail.md#本剧跳过时间) |
| #66 | 仅在片源支持定位时启用滑块。拖动只预览，松手后写入最终观看进度，取消时恢复起点。标记采用按钮当前显示的时长 | 已验收 | `SeriesAutoSkipSheet`、`VideoPlaybackController` | [设备复验](../validation/player-detail.md#跳过时间审查复验66)，`artifacts/detail-page/series-skip-review/` |

#63–#65 更新 #13 和 #30 的弹窗规格。标记操作移至时间轴下方，手动分秒默认折叠。时间轴后续改为随播放更新，并支持拖动定位。

### 2026-12-05 本轮播放详情需求

| 编号 | 用户原话或原意 | 状态 | 代码位置 | 验收证据 |
|---|---|---|---|---|
| #7 | 刚进入时骨架动画没有正常显示，样式和实际内容不相符 | 已验收 | `view_video_detail_skeleton.xml:2`、`core/ui/SkeletonLayout.kt` | `artifacts/detail-page/states/phone/loading-light.png`、`artifacts/detail-page/states/tablet/loading-dark.png` |
| #8 | 骨架要和内容切换，加载中不能向下滑到其它标题和组件 | 已验收 | `activity_video_player.xml:58`、`VideoPlayerActivity.kt:609` | `artifacts/detail-page/states/phone/loading-after-swipe-light.png`、`artifacts/detail-page/states/tablet/content-dark.png` |
| #9 | 增加独立的详情加载失败状态 | 已验收 | `VideoPlayerActivity.kt:437` | `artifacts/detail-page/states/phone/failure-dark.png`、`artifacts/detail-page/states/tablet/failure-light.png` |
| #10 | 手机番剧选集两列，电视剧和短剧只有序号时按三列考虑，未来可能有标题 | 已验收 | `EpisodePickerSheet.kt:198`、`item_episode_pick.xml` | `artifacts/detail-page/states/phone/picker-titled-dark.png`、`artifacts/detail-page/states/phone/picker-numbered-light.png`、`artifacts/detail-page/states/tablet/picker-numbered-light.png` |

- 手机一屏约放下 2.5 个剧集；弹窗内容居中
- 弹窗列数：手机最多 3、平板最多 5、番剧 2–4
- 「问题都需要修复」，不允许只修一部分
