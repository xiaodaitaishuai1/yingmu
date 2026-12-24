# 选集与详情信息 · 视觉规范

> 本文记录早期选集与详情规范，并保留下载弹窗的设计依据。现行播放器详情的横向选集轨和「全部集数」弹窗见[播放详情设计基准](../design/player-detail.md)。

## 目标

把详情页的信息层级与选集形态固定下来，作为后续重构其他页面的参照。规范从实际实现中提取，不是先写规则再套用；每条都对应代码里可查的资源或函数。

范围：`VideoPlayerActivity` 及其 `item_episode*`、`item_detail_*`、`sheet_download_selection`。首页、追番、分类、播放器控件不受影响，但可复用这里的 token 与组件约定。

## 一条总原则：形态由数据决定

同一个页面服务两类内容，它们的上游字段不同，排版也必须不同。

| 内容 | 上游来源 | 剧集字段 | 形态 |
| --- | --- | --- | --- |
| 番剧 | Bangumi | `episodeTitle` = `"1 · 初次相遇"`，有真实剧名 | 单列列表，标题独占宽度 |
| 电视剧 / 动漫 / 短剧 | tripdata | `episodeTitle` = `"01"`，只有序号 | 流式网格，格子只放序号 |

判断依据是 `VideoDetail.hasTitledEpisodes`，由 `EpisodeTitles.hasTitle()` 实现：剥掉开头的集号后还有剩余文本才算「有标题」。

不要用「固定 3 列」或「固定单列」统一两种内容。三列网格装不下两行中文标题，单列列表对 72 集短剧要滑几十屏，两者都是错配。

## 选集：两种形态

### 单列（有标题）

- 条目标题：`item_episode_row.xml`，最小高度 `episode_row_min_height` = 48dp。
- 三栏：集号列（`episode_row_number_width` = 32dp，等宽数字）、标题正文、当前集圆点（`episode_row_dot_size` = 6dp）。
- 标题最多两行，`maxLines="2"` + `ellipsize="end"`；集号用 `episodeNumberLabel()` 从标题里取，标题用 `episodeTitleLabel()` 剥掉重复的集号。
- 行与行之间用 1dp `outline` 分隔线，不用卡片。

### 网格（只有序号）

- 单元格：`item_episode.xml`，高度 `episode_cell_height` = 56dp。
- 列数由 `episodeSpans()` 算：`可用宽度 ÷ (episode_cell_min_width × 字体缩放)`，下限 2 列、上限 6 列（`gridSpansFor` 的 `minSpans` / `maxSpans`）。400dp 手机落 5 列（约 67dp/格），平板落 6 列。
- 格子用 `aspect-ratio` 思路保持接近方形，平板上不会被拉成横条；同时设最大宽度 `content_max_width` 居中。
- 格子内只放序号（`cellLabel()`，最多 4 个字符），没有会对不齐的文本。

### 两个形态共用的状态

状态必须同时用**形状和颜色**表达，不能只靠颜色，否则色弱用户和深色模式都会读错。

| 状态 | 未选 | 已选 | 已下载 |
| --- | --- | --- | --- |
| 标记 | 空心方框 | 实心强调色方框 + 白色勾 | 勾形图标 / 对勾角标 |
| 底色 | `field_bg` | `chip_selected` | `field_bg` |
| 边框 | `outline` | `accent` | `outline` |
| 透明度 | 1.0 | 1.0 | 0.55（`DOWNLOADED_ALPHA`） |
| 可点 | 是 | 是 | **否**，并带「已下载」标签或勾形图标 |

已下载的集不再显示可勾选方框，避免被误读成「还没选」。无障碍描述由 `contentDescription` 提供，读屏文案与视觉状态一一对应。

### 高度必须来自测量，不能按条目数乘常量

详情页的选集列表在 `ScrollView` 里。`wrap_content` 不足以表达完整高度：`ScrollView` 以未指定规格测量子视图，`RecyclerView` 会退化成只测一个视口，父级于是只能滚到视口高度，后面的集被裁掉。

`episodeRecycler` 用 `WrapContentRecyclerView`（`core/ui/WrapContentRecyclerView.kt`）：先按未指定规格测量拿到全部条目的真实高度，再按精确规格重测一次。**不要再回到「行数 × 固定行高」的写法**——单列条目的高度由标题换行决定（实测约 60dp，不是 `episode_row_min_height` 的 48dp），字体放大和列数变化同样会改变它。


## 详情信息：三层，互不重复

同一字段只出现在一层，避免视觉上原地重复。

1. **概览行**（`meta`）：只写会变的信息，例如「更新至第 24 集 · 已完结」。不要在这里重复类型、地区、集数。
2. **题材标签行**（`detailTags`）：类型 + 题材 chip。数据来自 `cidMapper`，用 `·` 切开，「横屏 / 竖屏」属于画面方向，展示前过滤掉（`SCREEN_ORIENTATION_TAGS`）。
3. **资料表**（`detailFacts`）：键值对齐的两列表格，行由 `item_detail_fact.xml` 生成；缺字段不创建行，评分只在有值时出现（短剧的 `score` 是空字符串，那一行自动隐藏）。

资料表字段顺序：评分、地区、语言、集数、播放、更新、导演、主演。

## Token

新增尺寸集中在 `dimens.xml`，与既有 `dp_*` / `sp_*` 命名保持一致：

| Token | 值 | 用途 |
| --- | --- | --- |
| `episode_cell_height` | 56dp | 网格单元格高度 |
| `episode_cell_min_width` | 56dp | 网格列宽下限，决定列数 |
| `episode_row_min_height` | 48dp | 单列条目最小高度（触控底线） |
| `episode_row_number_width` | 32dp | 单列集号列宽 |
| `episode_row_dot_size` | 6dp | 当前集圆点 |
| `detail_fact_label_width` | 52dp | 资料表字段名列宽 |

颜色沿用现有角色：`accent`（只用填充）、`accent_text`（橙色文字用深一档的变体，保证 4.5:1）、`text_primary`、`text_secondary`、`outline`、`field_bg`、`chip_selected`、`destructive_text`。

**不要把 `accent` 直接用作浅色背景上的文字色**：品牌橙 `#FF7A1A` 在白底上只有 2.4:1。文字用 `accent_text`（`#B54B09`，约 4.9:1）。

## 可复用组件

| 组件 | 文件 | 说明 |
| --- | --- | --- |
| 题材 chip | `item_detail_tag.xml` + `bg_detail_tag.xml` | 细描边胶囊 |
| 资料行 | `item_detail_fact.xml` | 左标签右取值，标签列固定宽 |
| 单列选集行 | `item_episode_row.xml` | 集号 / 标题 / 圆点 |
| 网格单元格 | `item_episode.xml` | 序号 + 已下载角标 |
| 结果分组标题 | `item_download_result_group.xml` | 结果态的分组小标题 |
| 结果条目 | `item_download_result_row.xml` | 集号 / 标题 / 状态，失败用错误色 |

复用方式：这些是「行模板」，在代码里按数据逐条 inflate，而不是在布局里写死一组 View。资料表加字段、结果分组变化时只改一处。

## 下载弹窗的布局约束

- 选区：固定高度可滚动列表，底部操作栏常驻。
- 准备 / 结果：高度随内容收缩（`height: auto` + 最大高度），**不要**固定占 74%，否则两行内容会漂在一片空白中间。
- 结果态先给结论（已添加 / 失败 / 已存在 三个计数），再按「已加入队列」「未添加」分组列明细。失败项独立成组并用 `destructive_text`。
- 三个阶段只换内容，不换外层容器，避免界面跳动。

## 验收标准

- 番剧详情显示完整剧集标题（单列），长标题两行内不截断到无法区分；**滚到底时最后一集完整可见**。
- 影视 / 短剧详情显示序号网格，400dp 手机 5 列、平板 6 列，格子保持接近方形。
- 已下载 / 已选 / 未选的区分不依赖颜色单独表达。
- 详情页的题材标签来自 `cidMapper`，方向项被过滤；资料表中空值字段不占行。
- 浅色与深色主题下所有正文与次要文字对比度均 ≥ 4.5:1。
- `assembleDebug`、`test`、`lint` 通过，并在连接的模拟器上按实际用户路径截图核对。
