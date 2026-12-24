# 底部标签切换与「我的」顶部图

| 编号 | 用户原文或原意 | 当前状态 | 代码位置 | 验收证据 |
| --- | --- | --- | --- | --- |
| #1 | 底部标签切换后明显卡顿，排查内存泄漏和隐藏页面工作，保留已打开页面的滚动与内容 | 部分 | `HomeFragment`、`AnimeExploreFragment`、海报适配器 | 模拟器切换和资源回归通过，报告中的长期内存增长待真机复现 |
| #2 | 「我的」顶部本地图应迅速出现，冷启动首图不受远程图源等待影响，切回保留快照和轮播状态 | 已验收 | `MineFragment`、`HeaderCarousel` | `artifacts/tab-performance/phone/outage.txt`、`artifacts/tab-performance/phone/online.txt` |
| #3 | 应用从后台回到前台时，隐藏的首页、短剧和追番继续暂停图片请求，切回对应标签时恢复 | 已验收 | `ResumedImageRequests.kt` | `artifacts/tab-performance/foreground-regression/phone.txt`、`artifacts/tab-performance/foreground-regression/tablet.txt` |

复验条件见[设备验收记录](../validation/tab-performance.md)。
