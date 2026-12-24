# 数据源优先级缓存（SourcePriorityStore）

本机制用于基于本地使用反馈动态调整数据源优先级，将近期高频且稳定的数据源排在前面，同时让连续失败的数据源短暂冷却避让。

核心实现：[SourcePriorityStore.kt](../../app/src/main/java/com/aiyifan/app/core/data/SourcePriorityStore.kt) · 单元测试：[SourcePriorityStoreTest.kt](../../app/src/test/java/com/aiyifan/app/core/data/SourcePriorityStoreTest.kt)

## 适用范围与边界

| 场景 | 是否接入 | 原因 |
| --- | --- | --- |
| 番剧自动播放选源、播放页「切换数据源」列表、番剧下载选源列表 | **已接入**（前缀 `anime_playback_priority:`） | 播放阶段强依赖具体视频源站点的可用性与稳定性，常用且能播的源应优先尝试与展示。 |
| 番剧搜索回退（`AnimeCatalog.searchWithFallback`） | **不接入** | 搜索阶段应始终优先查询元数据库 Bangumi（条目、封面、集数最完整），仅在无结果或失败时按默认配置顺序静默回退在线站，避免单站回退污染后续搜索质量。 |
| 后续其他多源 / 多工具排序场景 | **可复用** | 只要实例化独立的 `SourcePriorityStore` 并指定不同的 `keyPrefix`，即可零冲突复用同一套打分、衰减与冷却机制。 |

## 核心算法与参数

所有参数定义在 `SourcePriorityStore.Companion` 中：

| 机制 | 参数 / 常量 | 当前取值 | 行为说明 |
| --- | --- | --- | --- |
| 自动成功加权 | `AUTO_SUCCESS_WEIGHT` | `+1.0` | 自动播放或解析取流成功时累加。 |
| 显式选源加权 | `EXPLICIT_SUCCESS_WEIGHT` | `+2.0` | 用户手动切源并记住线路时累加，高于自动命中。 |
| 分数上限 | `MAX_SCORE` | `30.0` | 防止单个历史高频源分数无限膨胀。 |
| 时间半衰期 | `HALF_LIFE_MS` | `7 天` | 每次读写与排序时按 `score * 0.5^(elapsed / 7d)` 指数衰减，低于 `1e-4` 归零，避免陈旧历史长期霸榜。 |
| 失败冷却起步 | `BASE_COOLDOWN_MS` | `5 分钟` | 连续失败次数 `n` 触发 `5min * 2^min(n-1, 3)` 退避，单次失败冷却 5 分钟。 |
| 失败冷却上限 | `MAX_COOLDOWN_MS` | `30 分钟` | 冷却封顶 30 分钟；连续失败计数上限为 `6`。 |

### 排序规则（`sort`）

对候选列表排序时按以下优先级依次比较：

1. **健康优先**：未处于失败冷却期的源排在冷却中的源之前。
2. **健康源内部**：按当前时刻的**衰减分降序** → **最近一次成功时间降序** → **原始配置顺序**。
3. **冷却源内部**：按**连续失败次数升序** → **最近失败时间升序**（更早失败的先重试）→ **原始配置顺序**。
4. **无记录兜底**：没有任何历史记录或分值相同时，严格保留原始配置顺序，不产生随机抖动。

### 成功与失败信号语义

- `recordSuccess(sourceId, explicit)`：先对旧分做时间衰减再加权（上限 `30.0`），刷新 `lastSuccessAt`，并**立即清零** `consecutiveFailures` 与 `lastFailureAt`（立刻解除冷却）。
- `recordFailure(sourceId)`：保留衰减后的历史分（不直接清空累计口碑），递增 `consecutiveFailures` 并记录 `lastFailureAt`，使其在冷却窗口内临时沉底；冷却到期后自动恢复参与正常竞争。

## 持久化存储

- **存储介质**：复用调用方传入的 `SharedPreferences`，读写通过 `synchronized(preferences)` 保证线程安全。
- **Key 格式**：`<keyPrefix><sourceId>`（当前番剧播放源使用 `anime_playback_priority:<sourceId>`）。
- **Value 格式**：JSON 字符串：
  ```json
  {
    "score": 3.5,
    "lastSuccessAt": 1797250000000,
    "consecutiveFailures": 0,
    "lastFailureAt": 0
  }
  ```
- 解析异常或缺失字段时自动安全回退为空记录，不抛出异常。

## 当前接入点（番剧播放）

接入实现位于 [AnimeOnlineSources.kt](../../app/src/main/java/com/aiyifan/app/core/data/anime/AnimeOnlineSources.kt)：

### 消费排序的入口
- `playbackSites()`：通过 `playbackPriorityStore.sort(sources) { it.id }` 输出排序后的站点列表，统一驱动：
  - 自动选源（`AnimeSourceQuery` 同档位/精确匹配并列时优先取靠前站点）；
  - 播放页「切换数据源」面板（`AnimePlaybackSourceSheet` / `AnimePlaybackOverlayController`）；
  - 番剧离线下载选源面板（`AnimeDownloadSourceController` / `AnimeDownloadSourcePickerView`）。
- `defaultSource(mediaKey)`：在未命中单番记忆与显式首选项时，取 `playbackPriorityStore` 排序后的首个可用站点作为全局默认源。
- `availableWithInitialization()`：**刻意保持原配置顺序**，供搜索回退使用。

### 上报信号的时机
- 用户显式选源：`rememberLine(mediaKey, key)` 仅保存线路偏好，不直接写优先级；随后由调用方（`VideoPlaybackController` 手动选源/记住选择，`VideoPlaybackController.kt:894-899`）调用 `recordPlaybackResult(siteId, succeeded = true, explicit = true)` → `recordSuccess(siteId, explicit = true)`。
- 线路实际播放成功：首帧渲染后 `rememberRenderedAnimeLine()` 调用 `savePlayedLine(mediaKey, episodeKey, line, explicit = played.explicit)` → `recordSuccess(line.siteId, explicit = 传入的 explicit)`（默认 `false`，手动选的线路以 `explicit = true` 计入）。
- `resolve(...)` 取流成功 → `recordSuccess(siteId, explicit = false)`；`recordPlaybackResult(siteId, succeeded = false)`（如源解析/播放失败）→ `recordFailure(siteId)`；取流失败抛出 `AnimeSourceUnavailable` 前 → `recordFailure(siteId)`。
- `forgetPlayedLine(mediaKey, episodeKey, line)` → 清除已播线路并 `recordFailure(line.siteId)`（已记线路失效）。

## 复用指南

在其他模块接入优先级缓存时：

1. 使用独立的 `keyPrefix`（例如 `"video_cdn_priority:"`）创建 `SourcePriorityStore` 实例，避免与既有业务 key 冲突。
2. 仅在「候选列表存在多源/多工具切换且可用性有差异」的环节消费 `sort`，不要接入需要固定权威源优先的元数据查询。
3. 明确区分自动成功（`explicit = false`）与用户主动选择（`explicit = true`），并在确认失败的路径上报 `recordFailure`。
4. 修改算法参数或排序规则时，同步更新本页参数表与 [SourcePriorityStoreTest.kt](../../app/src/test/java/com/aiyifan/app/core/data/SourcePriorityStoreTest.kt)。

## 验证命令

```bash
bash gradlew :app:testDebugUnitTest --tests "com.aiyifan.app.core.data.SourcePriorityStoreTest"
```
