# Android 下载合集需求

[设计基准](../design/download-collection.md) · [验收记录](../validation/download-collection.md)

| 编号 | 用户要求 | 状态 | 代码位置 | 验收证据 |
| --- | --- | --- | --- | --- |
| #1 | 从下载页点合集，进入以合集名称为标题的独立二级页。 | 已验收 | `DownloadLibraryFragment.clickFilm` | `artifacts/download-collection/phone-dark/list.png` |
| #2 | 二级页以单列展示该合集的全部已下载剧集，点一集可离线播放。 | 已验收 | `DownloadCollectionActivity` | `artifacts/download-collection/tablet-light/list.png`、`offline-playback.log` |
| #3 | 在二级页逐集管理，复用下载页的编辑、全选和确认删除交互。 | 已验收 | `DownloadCollectionActivity`、`download_edit_actions.xml` | `artifacts/download-collection/phone-dark/{edit,confirm,empty}.png` |
| #4 | 单集删除超时后继续处理同批其余剧集，清理待删除状态并提示失败。 | 已验收 | `DownloadRuntime.removeCompleted` | `artifacts/download-collection-review/phone-dark/instrumentation.log` |
| #5 | 重新打开合集时，待删除剧集仍不可播放或重复删除。下载库快捷播放也跳过待删除剧集。 | 已验收 | `OfflineDownloadRepository.playableDownload`、`DownloadCollectionActivity`、`DownloadLibraryFragment` | `artifacts/download-collection-review/phone-dark/pending.png` |
| #6 | 保留番剧的小数集号，例如第 12.5 集。 | 已验收 | `DownloadCollectionAdapter` | `artifacts/download-collection-review/phone-dark/list.png` |
| #7 | 合集二级页顶部标题固定为单行，超出可用宽度时自动横向滚动。此条更新 #1 的标题排版。 | 已验收 | `activity_download_collection.xml`、`DownloadCollectionActivity` | `artifacts/download-collection-marquee/phone-dark/{list,title-next-frame}.png` |
| #8 | 平板上的合集二级页沿用「下载任务」页的宽度和边距，使用系统安全区内的全部宽度。 | 已验收 | `activity_download_collection.xml` | `artifacts/download-collection-width/tablet-{light,landscape}/collection.png` |
