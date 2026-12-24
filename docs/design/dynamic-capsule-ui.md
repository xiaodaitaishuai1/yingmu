# 悬浮舱（Dynamic Capsule）全应用 UI 设计基准

本文件为「影幕」全应用 UI 重构（Android 手机/平板 + HarmonyOS）的正式持久化设计基准，与预览定稿原型对齐。

## 1. 色彩系统（Design Tokens）

| 语义角色 | 浅色模式（Light） | 深色模式（Dark） | 用途 |
| --- | --- | --- | --- |
| `page_bg` | `#F3F2F0` | `#0C0D10` | 页面背景（浅色微暖灰，深色纯正炭黑） |
| `surface` | `#FFFFFF` | `#16181E` | 浮岛卡片、列表行、次级按钮、弹层底板 |
| `surface_2` / `field_bg` | `#E7E5E2` | `#22252E` | 进度底轨、标签灰底、弹层内次级选项底 |
| `outline` | `#1418181B`（8% 黑） | `#12FFFFFF`（7% 白） | 浮岛与控件细描边 |
| `text_primary` | `#18181B` | `#F4F5F7` | 主标题、剧名、核心文字 |
| `text_secondary` | `#6B7280` | `#9CA3AF` | 副标题、集数、时间、辅助说明 |
| `accent` | `#FF7A1A` | `#FF7A1A` | 激活胶囊、播放/下载主钮、进度条、激活描边 |
| `text_on_accent` / `download_primary_ink` | `#FFFFFF` | `#FFFFFF` | **所有品牌橙实心底上的文字与图标一律纯白，禁止使用深色/黑色** |
| `accent_text` | `#D45800` | `#FF9447` | 浅/深底上的品牌橙文字与图标（满足 4.5:1） |
| `accent_soft` / `episode_card_current_bg` | `#1FFF7A1A`（12%） | `#29FF7A1A`（16%） | 图标底块、选中态弱底、提醒条、源摘要条 |
| `destructive_text` / `destructive_action_bg` | `#EF4444` | `#EF4444` | 错误提示、失败状态文字与进度条、删除/危险操作文本与确认主钮 |
| `destructive_fill_deep` | `#DC2626` | `#DC2626` | 左滑移除按钮背景、封面「下载失败」角标底色 |
| `destructive_tint_soft` / `destructive_border_soft` / `destructive_border_strong` | `#1FEF4444` / `#4DEF4444` / `#61EF4444` | 同左 | 失败任务卡红色弱描边、失败重试圆形按钮底色与描边 |
| `skeleton_base` / `skeleton_highlight` | `#E6E4E0` / `#F5F4F2` | `#1D2028` / `#292E3A` | 1:1 网络加载骨架底块与流光高光 |

## 2. 圆角与间距体系

- **页面水平边距**：手机 `16dp/vp`，平板（`>= 600dp`）`24dp/vp`；顶栏、分类 Tabs、分区头、轮播、横滑轨、海报网格与列表卡片统一对齐同一左右基线。
- **间距阶梯**：微间距 `6dp`、紧凑 `8dp`、标准 `10dp`（平板 `14dp`）、区块 `14–16dp`、卡片内边距 `12dp`（平板 `14dp`）。
- **圆角层级**：
  - `10dp`：弹层选项卡片、选集格、列表缩略图、图标容器
  - `14dp`：2:3 视频海报封面、横向选集卡、数据源摘要条、星期药丸
  - `18dp`：标准浮岛卡片（继续观看、下载入口/片库卡、我的宫格卡/设置行、搜索/历史/榜单/任务/离线合集卡）
  - `20–22dp`：首页大画幅 3D 焦点轮播主卡（手机 `20dp`、平板 `w600dp` `22dp`）与大型氛围容器（我的剧照画框）
  - `24dp`：底部弹层顶圆角、居中弹窗圆角（`20–24dp`）
  - `999dp`：悬浮导航舱、分类胶囊、药丸按钮、进度条

## 3. 导航与根页面

### 3.1 底部悬浮导航舱（手机）与侧边 Rail（平板 `>=600dp`）

- **亮色悬浮舱**：毛玻璃白底 `#E6FFFFFF` + 1dp 细描边 + 轻投影；激活 Tab 为品牌橙 `#FF7A1A` 实心胶囊 + 纯白图标文字；未选中 `#6B7280`；右侧独立搜索圆钮为纯白浮岛 `#F0FFFFFF` + 橙色图标 + 浅橙描边 `#42FF7A1A`。
- **深色悬浮舱**：深炭毛玻璃 `#E6181B22` + 1dp 细亮边 `#17FFFFFF` + 深投影；激活 Tab 为品牌橙柔光底 `#38FF7A1A` + 亮橙 `#FF9447` 图标文字；未选中 `#949BA8`；右侧独立搜索圆钮为实心品牌橙 `#FF7A1A` + 纯白图标。
- **平板侧边 Rail（`>=600dp`）**：宽度 `82–88dp`，包含品牌标识、5 个目的地、独立搜索圆钮与主题切换。
- 根页面滚动列表底部预留覆盖悬浮舱 + 系统手势导航栏的内边距，并接入底部透明渐隐。

### 3.2 三页统一顶部（首页 / 短剧 / 番剧）

- 共用同一顶栏（左侧页面标识/标题，首页带品牌橙圆点 +「影幕」；右侧轻量「历史」胶囊按钮）与顶部一级分类 Tabs（横向可滚动胶囊 + 选中自动居中 + 边缘渐隐 + 右侧固定「全部分类」网格圆钮）。
- 首页：横向大画幅 3D 透视焦点轮播（居中正面放大、片名/副标题/右上毛玻璃评分胶囊内聚于中心焦点卡底部渐变层，不设右下播放圆钮、点击居中主卡任意区域直达播放、点击两侧 3D 斜切侧翼切页且侧翼随 `centerWeight` 自动隐去文字保持纯净、背景径向氛围色同步过渡，移除卡片外置标题区；网络首载与切分类加载态展示 1:1 三端自适应 3D 主卡 + 双侧斜翼 + 内嵌无播放圆钮 HUD 占位 + 底部 `22dp × 6dp` 首粒胶囊指示点流光骨架，并复位列表至顶部、锁止纵向滚动与顶栏折叠以防骨架上滑露空）→ 横滑「继续观看」进度轨（无右上角删除钮，长按触发 `PeekContextMenu`「继续播放 / 删除记录」并同步移除观看历史）→ 3 列（平板 5–6 列）规整同行水平对齐的共享 `2:3` 视频海报网格。三端尺寸与基线契约：轮播容器横跨列表全宽消除双倍内缩，手机竖屏（`< 600dp`）舞台高 `212dp`（可见卡高 `200dp`）、主卡占宽约 `78%`（两侧保留约 `31–36dp` 3D 斜翼且距屏边至少 `8–10dp` 零裁边）、圆角 `20dp`；手机横屏（`>= 600dp` 且窗口高 `< 480dp`）舞台收紧至 `190dp`（可见卡高 `178dp`）、主卡限宽约 `62.3%`（封顶 `480dp`）、双侧斜翼透视投影外缘对齐页面水平边距基线；平板宽屏（`>= 600dp` 且窗口高 `>= 480dp`）舞台高 `256–280dp`、主卡宽 `460–640dp`（圆角 `22dp`、标题 `21sp`，有演职员/摘要时增显第 3 行辅助信息）、双侧斜翼透视投影外缘精准对齐 `24dp` 页面基线。首页轮播框内的海报、两侧预览、留白和指示点均支持整块横滑，纵滑交给首页列表和下拉刷新；多张时支持双向首尾循环，底部未选中指示点为 `6dp/vp × 6dp/vp` 圆点（`text_secondary` 约 33% 透明度），当前激活项展宽为 `22dp/vp × 6dp/vp` 半透明进度底轨（`text_secondary` 约 28% 透明度），停稳后在 `5000ms` 自动轮播周期内由品牌橙（`accent`）圆头进度条从 `0 → 1` 线性推进并在满格后自动前进一张；触碰按住、切换标签、进入后台或滚出视口时立即暂停并清空进度，松手停稳或重新可见后归 `0` 重新计满 5 秒；系统开启减弱动画或单张时停止自动翻页，激活胶囊保持 `100%` 实心品牌橙静止展示。
- 短剧：统一顶栏与题材 Tabs → 3 列（平板 5–6 列）规整同行对齐的共享视频海报网格。
- 番剧：统一顶栏与分类 Tabs →「新番时间表 / 热度排行」双快捷入口 → 热门新番轮播 → 继续观看（一键播下一集，无右上角删除钮，长按触发 `PeekContextMenu`「继续播放 / 删除记录」同步移除观看历史）→ 3 列（平板 5–6 列）推荐网格；点击时间表可切换 7 天追番日历且集数长标题完整换行。
- 下载：顶栏（「下载」+ 当前排序简短胶囊 + 编辑）→ 紧凑可点击「下载任务」入口卡 →「已下载影片」主角列表（分区头右侧仅展示 `N 部 · 共 X GB`，不含排序方式；下载任务与离线合集分区头右侧同步展示 `N 项 / N 集 · 共 X MB`，不展示手势操作提示）。「下载任务」入口卡（`minHeight = 68dp`）顶部标题行使用 `ConstraintLayout + Flow`（`packed` 居左链，窄屏大字号超宽时自动换行防裁切）锚定「下载任务」+ 主状态胶囊（`N 项进行中` 橙底弱填充 / `N 项失败` 红底弱填充 / `已暂停` 或等待态灰底），活跃下载与失败任务并存时紧随警示红副角标 `M 项失败`，标题行右侧以等宽数字展示轮播页码与队列总规模（多活跃任务且含排队项为 `1/N · 共 T 项`，仅多活跃任务或已显失败副角标时精简为 `1/N`，单活跃含排队或非活跃多任务为 `共 T 项`）；下方内容槽采用双缓冲定高裁剪容器，将「剧名·集数 + 右侧单集百分比/状态 + 3dp 细进度条」作为整体：存在 2–4 个并发活跃任务时每 `3200ms` 沿 Y 轴整槽向上翻滚切换（`280ms`，`cubic-bezier(0.22, 1, 0.36, 1)`，进度实时就地刷新不打断计时，系统减弱动画开启或隐藏切页时停止自动翻滚静止展示首项），单活跃任务或暂停/失败/等待态静止展示并按状态切换进度条颜色（活跃 `@color/accent`、失败 `@color/destructive_text`、暂停/等待 `@color/text_secondary` `alpha=0.55`；未知长度任务保持 `3dp` 空轨占位定高且隐藏右侧百分比数字）。进入编辑态时隐藏底部悬浮导航舱（`MainActivity.setFloatingDockVisible(false)`），顶部展示「一键清理已看完剧集」快捷条、底部固定「全选 / 删除」栏（适配系统底部手势安全区）；影片卡片支持左滑移除与长按浮起预览。
- 我的：顶栏（「我的」+ 主题切换）→ 圆润剧照画框（`22dp` 圆角）→ 2×2 功能宫格（历史/收藏/热榜/离线）→ 胶囊设置行（同时下载数 `1..4`、允许移动网络、主题、关于等）。

## 4. 二级页面与弹窗体系

- **播放详情页**：
  - 竖屏 16:9 播放器：左上角仅保留返回按钮（无标题），右上角为耳机 + 小窗（画中画）+ 菜单按钮（`...`），中央纯净无大按钮；底部由「时间戳 + 进度条 + 总时长」与「播放/暂停 + 全屏」构成；内部圆形图标按钮统一采用 `34dp` 可见圆与 `16dp` 居中图标（`scaleType="fitCenter"`）确保内容与边框留白充足。下方依次为标题元信息、三键等宽操作胶囊行（收藏 / 分享采用 `surface` + `1dp outline`，下载采用品牌橙主钮）、番剧专属数据源摘要卡（同为 `surface` + `1dp outline`，置于三键行下方、仅番剧展示）、横向选集主轨与 3 列相关推荐。
  - 全屏横屏：左上返回 + 剧集标题；右上听视频图标按钮 + 小窗（画中画）图标按钮 + 菜单按钮（`...`）；右侧垂直居中锁屏/解锁按钮；底部上方为「当前时间 + 进度条 + 总时长」，下方为「播放/暂停 + 下一集 | 倍速 / 选集 / 字幕 / 定时关闭 / 退出全屏」；全面屏横屏两侧按 `displayCutout` / 系统栏安全区预留至少 `24dp` 水平内边距。所有全屏面板采用右侧深色影院毛玻璃抽屉（`PlayerSidePanel` 保留 Activity Window Token，内容视图通过夜间配置上下文渲染），含播放菜单、倍速、选集、定时关闭、手动跳过与番剧数据源。
  - 播放菜单与子弹窗：播放菜单按「播放倍速（10dp 胶囊）」「连播与跳过（独立 10dp 卡片，8dp 间距）」「画面与定时（定时关闭入口 + 画面尺寸行内右侧分段选项）」分组；定时关闭与播放倍速弹层采用带标题、副标题说明与右侧「当前/选择」徽章的 `10dp` 选项卡片。
- **二级页统一顶栏**：所有二级页顶栏采用横向布局（圆形返回钮 → 间距 → **居左标题** `weight=1` → 右侧操作胶囊），禁止居中标题。
- **封面圆角与底部渐变遮罩**：封面与缩略图容器必须通过 `OutlineClip.kt` 的 `clipToRoundedOutline(radiusPx)` 显式裁剪圆角（列表内小封面 `radius_sm` = `10dp`，海报封面 `radius_md` = `14dp`，卡片容器 `radius_lg` = `18dp`）；凡在封面底部叠印状态徽章或时长标签时，必须放置 `bg_cover_bottom_scrim` 柔和渐变遮罩确保可读性。
- **下载任务详情页与离线合集页**：
  - 下载任务按首次加入顺序从上到下排列。每批按集号数值升序追加，暂停、失败、重试保留原位，完成或删除后移出。排队任务显示「排队中」，空位按首次加入顺序分配给可下载任务，重试等待空位，保留当前并发数及正在下载的任务。
  - 快捷控制行左钮（全部暂停/开始）使用品牌橙实心胶囊 + 纯白图标文字，右钮（`同时下载 N 个`）使用 `surface` 底 + `outline` 描边 + `ic_layers` 图标，点击弹出 1–4 个任务选项卡片底部抽屉（`DownloadCountDialog`）。
  - 下载任务卡片 4 种状态（下载中 / 已暂停 / 未开始 / 下载失败）均展示进度条与百分比：下载中橙条 + 橙圆钮；已暂停/未开始灰条 + 橙圆钮/次级描边灰圆钮（`bg_dl_start_btn`）；失败红条 + 失败原因标红 + 红色弱描边卡片（`bg_surface_failed`）+ 红浅底红边重试圆钮（`bg_dl_retry_btn`）。
  - 离线合集支持排序（正序/倒序/未看完优先/占用空间）、编辑态一键清理已看完剧集、左滑移除单集与长按浮起预览。
- **全部分类筛选页**：页内多行可折叠横向分类 Tabs（收起态展示 3 行，支持居中展开/收起切换，带边缘渐隐与选中自动居中）+ 3 列/平板 5 列共享海报网格，替代高级筛选弹窗。
- **封面化二级页**：全局搜索（2:3 封面卡片 + 立即播放胶囊）、下载任务详情（实时总速条 + 2:3 封面进度任务卡）、离线合集（封面氛围头卡 + 16:9 剧集缩略封面）、观看历史（16:9 横版封面进度卡）、我的收藏（2 列/平板 4 列大圆角海报网格）、热门榜单（Top 徽章封面榜单卡）、听视频（居中大圆角唱片封面 + 大触控播放控制组）。
- **弹窗与共享交互组件（禁止重复造轮子）**：
  - 详见下方 [5. 共享组件、样式与交互硬约束](#5-共享组件样式与交互硬约束)。
  - 仅番剧展示数据源（播放切源与下载弹窗内切源条）。
  - 所有横向 Tabs/选集轨支持选中自动居中滚动（`260ms` Ease-Out）+ 动态左右边缘渐隐；垂直列表支持交错弹性上滑入场（`StaggeredEntranceAnimator`，`420ms`，逐项 `38ms`，封顶前 10 项，切换页面可重放）与 1:1 结构对齐骨架屏，并遵守系统减弱动画设置。

## 5. 共享组件、样式与交互硬约束

新增页面或功能时，必须优先复用以下已沉淀的共享组件与样式，禁止复制粘贴相似卡片、底栏、左滑或进度条代码。

### 5.1 长按浮起预览（Peek & Pop）

- **统一入口**：`PeekContextMenu.kt`（`Activity.showPeekContextMenu`）。
- **视觉与动效**：背景压暗至 50% 暗幕 + Android 12+（API 31+）对内容根视图施加 `12dp` 高斯虚化；原卡片优先通过 `PixelCopy`（API 26+）从硬件帧缓冲截屏以完整保留子视图 `clipToOutline` 圆角封面（仅在非完整可见或低版本回退 `drawToBitmap`），浮起副本原位 `280ms` 弹性放大至 `1.03x`，原卡片临时 `INVISIBLE`；操作菜单紧邻卡片上方或下方以 `320ms` 弹簧展开，主操作 + `outline` 分割线 + `#EF4444`（`@color/destructive_text`）破坏性操作。
- **多指并发与恢复硬约束**：同一时刻全局仅允许存在一个浮起预览。触发时若 `DecorView` 中已存在 `PEEK_OVERLAY_TAG` 浮层，必须立即忽略后续请求直接 `return`，**禁止**移除已有浮层后再覆盖新浮层（否则前一个锚点卡片不会被恢复为 `VISIBLE`）。同时浮层必须挂载 `OnAttachStateChangeListener.onViewDetachedFromWindow` 兜底恢复 `anchorCard.visibility = View.VISIBLE` 与清除 `RenderEffect`，确保任何关闭/异常路径都不会导致列表项消失。

### 5.2 底部固定操作栏背景延伸至屏底（Edge-to-Edge）

- **布局硬约束**：编辑态底部固定操作栏（`download_edit_actions.xml`）的 `surface` 背景与顶部 `1dp` 分割线必须自然延伸至屏幕物理底边（覆盖系统手势导航条区域），按钮文字与触控区仍位于系统底部安全区之上。
- **Inset 分配**：不得在页面根容器（或 `MainActivity.fragmentContainer`）上统一设置 `bottom` 系统栏内边距；应把 `applySystemBarsPadding(bottom = true)` 直接施加在底部操作栏自身，以及非编辑态下实际贴底的内容区/滚动容器（或底部存储条）上。根页面进入编辑态时必须通过 `MainActivity.setFloatingDockVisible(false)` 隐藏悬浮导航舱，退出编辑或切离 Tab 时立即恢复。详规见 [固定底部操作与列表滚动](patterns/action-bars.md#android-固定底部操作与列表滚动)。

### 5.3 线性进度条统一组件

- **统一样式**：全应用所有水平线性进度条统一使用 Material `LinearProgressIndicator` 并引用 `Widget.Aiyifan.LinearProgress`（标准 `4dp` 轨道、`2dp` 圆角）或 `Widget.Aiyifan.LinearProgress.Thin`（紧凑 `3dp` 轨道、`1.5dp` 圆角），定义于 `res/values/styles.xml`。
- **消除两端白点**：样式中强制声明 `app:trackStopIndicatorSize="0dp"` 与 `app:indicatorTrackGapSize="0dp"`，彻底消除 Material 3 默认轨道末端圆点与指示器间隙；默认进度色 `@color/accent`、底轨 `@color/surface_2`，可按状态动态切至 `@color/destructive_text`（失败）或 `@color/text_secondary`（暂停/排队）。
- **封面底边迷你进度条**：仅叠印在封面底部的 `3dp` 无轨道/暗轨迷你条（继续观看、观看历史、离线合集封面）沿用 `bg_download_mini_progress` / `progress_continue_watching`。

### 5.4 全站统一按钮点击反馈（4 级按压体系）

对齐预览原型 `theme-motion.css`，所有按钮与可点击控件统一通过 `core/ui/PressFeedback.kt`（`View.attachPressFeedback(PressFeedbackTier)`）挂载按压反馈，**禁止**手写魔法缩放值或使用迟缓的 `ease-in` / 过冲回弹：

- **统一曲线与时长**：按压与回弹统一使用强响应 Ease-Out（`140ms`，`cubic-bezier(0.23, 1, 0.32, 1)`），每次触发前取消未完成动画，确保连续高频点击随时可打断。
- **4 级按压缩放阶梯**（按控件尺寸分层）：
  - **Tier A — `PressFeedbackTier.ICON`（圆形 / 紧凑图标钮 28–60dp）**：`scale(0.90)` + `alpha(0.90)`（返回钮、搜索圆钮、全部分类、播放器/听视频/下载任务控制圆钮、看图器按钮）。
  - **Tier B — `PressFeedbackTier.BUTTON`（标准胶囊 / 主次 CTA / 导航项 / 分类标签 / 选集格）**：`scale(0.96)` + `alpha(0.94)`（顶栏排序/编辑胶囊、悬浮底栏与侧边 Rail 项、主次弹窗按钮、筛选胶囊、选集格）。
  - **Tier C — `PressFeedbackTier.LINK`（轻量文字链 / 折叠开关 / 浮起上下文菜单项）**：`scale(0.97)` + `alpha(0.76)`；左滑「移除」按钮禁止缩放，仅通过 `bg_swipe_remove_action.xml` selector 做纯底色压暗（`#DC2626` → `#B91C1C`）以防露出圆角缝隙。
  - **Tier D — `PressFeedbackTier.CARD`（宽入口卡 / 选项卡 / 设置行 / 非左滑列表卡片）**：微沉降 `scale(0.985)`（下载任务入口卡、番剧入口卡、我的宫格/设置行、弹层选项卡、海报/搜索/历史/收藏卡片）。
- **硬性保护与无障碍降级**：
  - 禁用态（`!isEnabled`）或不可点击态（`!isClickable`）严禁触发缩放或压实反馈。
  - 若按下时视图正处于 `StaggeredEntranceAnimator` 交错入场途中（`tag_stagger_animating`），`PressFeedback` 必须立即清除粘滞 `startDelay`、将基准透明度锁定为 `1.0f` 并把 `translationY` 收敛回 `0f`，严禁中途 `cancel()` 后遗留正数 `translationY` 导致网格卡片上下错位。
  - 左滑移除容器（`SwipeRevealLayout`）内的主卡片禁止叠加按压缩放，避免与横滑 `translationX` 冲突。
  - 系统开启减弱动画（`!isMotionEnabled(context)`）时取消缩放位移，仅保留 `alpha = 0.78` 柔和压实反馈。

### 5.5 可复用共享组件目录

| 能力 / 场景 | 共享实现（路径） | 复用说明 |
| --- | --- | --- |
| 4 级统一按压反馈 | `core/ui/PressFeedback.kt`（`attachPressFeedback`、`PressFeedbackTier`） | 全站按钮/图标/文字链/非左滑卡片统一入口；按 `ICON`/`BUTTON`/`LINK`/`CARD` 分级，自动处理禁用保护与减弱动画降级 |
| 左滑移除容器与单展开协调 | `core/ui/SwipeRevealLayout.kt`（`SwipeRevealLayout`、`SwipeRevealCoordinator`）+ `res/layout/view_swipe_remove_action.xml` | 外层裁剪 `radius_lg`（18dp）；`<include layout="@layout/view_swipe_remove_action"/>` 提供宽 `120dp`（覆盖最大过拉 `98dp` + `18dp` 圆角 + `4dp` 余量）、`paddingStart="36dp"` 的 `#DC2626` 移除区，过拉不松手也不露左边界；`< 42dp` 回弹、`>= 42dp` 展开至 `84dp`，点击 `280ms` 滑出 + `320ms` 折叠补位；Adapter 直接用 `SwipeRevealCoordinator` 管理单展开、点击消费与 ViewHolder 回收复位 |
| 长按浮起预览菜单 | `core/ui/PeekContextMenu.kt`（`showPeekContextMenu`、`PeekMenuAction`） | 传入锚点卡片、动作列表与回调，自动处理多指防重、虚化、浮起缩放与卸载恢复 |
| 编辑态底部全选/删除栏 | `res/layout/download_edit_actions.xml` + `feature/download/DownloadEditActions.kt` | 配合 `applySystemBarsPadding(bottom = true)` 实现背景延展至屏底；删除不可用时仅禁用点击并保持红色文案语义 |
| 编辑态一键清理已看完横条 | `res/layout/view_clean_watched_bar.xml` + `feature/download/CleanWatchedBar.kt`（`renderCleanWatched`） | 离线片库与离线合集共用；自动切换待清理（橙底白字）与已清理（灰胶囊禁用）两态 |
| 统一线性进度条 | `res/values/styles.xml`（`Widget.Aiyifan.LinearProgress` / `.Thin`） | 替代裸 `ProgressBar` 或未去停靠点的 `LinearProgressIndicator` |
| 弹簧底部抽屉与选项卡片 | `core/ui/AppBottomSheetDialog.kt`（`setRichOptionsContent`、`setOptionsContent`） | 临界阻尼弹簧（`ζ = 1.0`）+ `10dp` 选项卡片；普通主钮 `#FF7A1A`，破坏性确认 `#EF4444` |
| 封面显式圆角裁剪 | `core/ui/OutlineClip.kt`（`clipToRoundedOutline`） | 所有封面与缩略图容器按 `radius_sm`（10dp）/ `radius_md`（14dp）/ `radius_lg`（18dp）显式裁剪 |
| 列表交错弹性入场 | `core/ui/StaggeredEntrance.kt`（`StaggeredEntranceAnimator`、`replayStaggeredEntrance`） | `420ms` 弹性上滑、逐项 `38ms`、封顶前 10 项；切页可见时调用 `replayStaggeredEntrance()` 重放 |
