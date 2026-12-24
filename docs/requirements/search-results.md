# Android 搜索结果

[设计规格](../design/search-results.md) · [设备验收](../validation/search-results.md)

| 编号 | 用户原意 | 状态 | 代码位置 | 验收证据 |
| --- | --- | --- | --- | --- |
| #1 | Animeko 搜索结果的集数预览与爱壹帆源的显示一致，只显示 `1 2 3 …` | 已验收 | `SearchResultPresentation.from` | [Pixel 7a 截图与复验结果](../validation/search-results.md#1-验收结果) |
| #2 | 追番搜索在当前片源查无结果、失败或超时时自动尝试其他片源，命中后切换顶部片源并继续优先使用 | 已验收 | `AnimeCatalog.searchWithFallback`、`SearchActivity` | [Pixel 7a 截图与复验结果](../validation/search-results.md#2-追番搜索自动换源) |
| #3 | 追番搜索切换片源时，搜索页顶部片源立即跟随当前请求 | 已验收 | `SearchActivity` | [模拟器截图与复验结果](../validation/search-results.md#3-加载中同步片源标签) |
| #4 | 搜索结果页的片源入口、选择面板和切换动画对齐播放页 | 已验收 | `SearchActivity`、`AnimeSourceDialog.kt` | [模拟器截图和录屏](../validation/search-results.md#4-片源面板与切换动画) |
| #5 | 旋转或分屏重建后保留已提交的搜索、当前片源及加载、结果、空态或失败状态 | 已验收 | `SearchActivity`、`SearchViewModel` | [设备复验](../validation/search-results.md#5-搜索重建与-6-面板实时刷新) |
| #6 | 首次自动加载片源时，已打开的选择面板出现新片源并同步选中态 | 已验收 | `AnimeSourceDialog.kt` | [设备复验](../validation/search-results.md#5-搜索重建与-6-面板实时刷新) |
