<p align="center">
  <img src="app/src/main/ic_launcher-playstore.png" width="96" height="96" alt="影幕应用图标">
</p>

<h1 align="center">影幕</h1>

<p align="center">
  原生视频客户端 · 浏览影视、按日历追番、下载后离线观看
</p>

<p align="center">
  <code>Android 7.0+</code> · <code>Kotlin</code> · <code>Media3</code> · <code>HarmonyOS NEXT</code>
</p>

<p align="center">
  <a href="#功能一览">功能一览</a> ·
  <a href="#界面预览">界面预览</a> ·
  <a href="#快速开始">快速开始</a> ·
  <a href="#项目结构">项目结构</a> ·
  <a href="#harmonyos-next">HarmonyOS NEXT</a>
</p>

---

## 功能一览

| 功能 | 可以做什么 |
| --- | --- |
| **影视发现** | 浏览首页推荐、分类、热门和短剧，按关键词搜索，查看影片详情并选集播放。 |
| **番剧探索** | 浏览热门番剧、更新日历与推荐，搜索 Bangumi 条目。有可用片源时可在应用内选集播放。 |
| **播放控制** | 支持全屏、手势操作、画中画、悬浮播放和定时关闭。可按剧集标记片头片尾跳过位置。 |
| **继续观看** | 从首页接着上次的剧集和进度播放。观看历史存入本机 SQLite，收藏也保存在本机。 |
| **离线下载** | 批量选集下载，支持仅 Wi-Fi 下载、暂停、恢复与批量删除。已下载剧集可离线播放。 |
| **外观** | 支持浅色、深色和跟随系统。 |

## 界面预览

<p align="center">
  <strong>首页 · 短剧 · 追番</strong><br>
  <a href="docs/app-replica-v1/screenshots/home.png"><img src="docs/app-replica-v1/screenshots/home.png" width="220" alt="首页的影视分类、推荐轮播和继续观看记录"></a>
  <a href="docs/app-replica-v1/screenshots/drama.png"><img src="docs/app-replica-v1/screenshots/drama.png" width="220" alt="短剧页的题材筛选和三列海报"></a>
  <a href="docs/app-replica-v1/screenshots/cartoon.png"><img src="docs/app-replica-v1/screenshots/cartoon.png" width="220" alt="追番页的新番时间表、热度排行和热门番剧"></a>
</p>

<p align="center">
  <strong>搜索 · 播放详情</strong><br>
  <a href="docs/app-replica-v1/screenshots/search.png"><img src="docs/app-replica-v1/screenshots/search.png" width="220" alt="搜索页的分类筛选、搜索历史和热门结果"></a>
  <a href="docs/app-replica-v1/screenshots/player.png"><img src="docs/app-replica-v1/screenshots/player.png" width="220" alt="竖屏播放详情页的片源切换、选集和系列作品"></a>
</p>

<p align="center">
  <strong>全屏播放</strong><br>
  <a href="docs/app-replica-v1/screenshots/player_detail.png"><img src="docs/app-replica-v1/screenshots/player_detail.png" width="720" alt="横屏播放器的进度条、倍速、选集和定时关闭控件"></a>
</p>

## 快速开始

1. 安装 Android Studio，准备 **JDK 17** 和 **Android SDK Platform 36**。
2. 用 Android Studio 打开仓库根目录，将 Gradle JDK 设为 17，等待同步。首次构建需要访问 Google Maven、Maven Central、Gradle Plugin Portal 和 JitPack。
3. 连接 Android 7.0（API 24）或以上的 ARM 真机，或启动 ARM 系统镜像的模拟器。选择 `app` 运行配置并点击 **Run**。

也可以在仓库根目录用 PowerShell 构建调试 APK。

```powershell
.\gradlew.bat assembleDebug
```

APK 输出到 `app/build/outputs/apk/debug/app-debug.apk`。目录加载和在线播放依赖网络及上游服务。

构建开关、签名设置及本地测试命令见[Android 开发指南](docs/android-development.md#构建与验证)。

## 项目结构

Android 使用 Kotlin、XML 布局和 View Binding。Media3 负责播放与离线下载，Glide 负责图片加载。

| 入口 | 内容 |
| --- | --- |
| [Android 功能模块](app/src/main/java/com/aiyifan/app/feature/) | 首页、搜索、番剧探索、播放器和下载 |
| [Android 共享代码](app/src/main/java/com/aiyifan/app/core/) | 数据访问、模型、下载调度和共享 UI |
| [Android 资源](app/src/main/res/) | XML 布局、文案、图标与主题 |
| [单元测试](app/src/test/) · [设备测试](app/src/androidTest/) | JUnit 测试和 Android 设备验证 |
| [HarmonyOS 工程](HarmonyOS/) | 独立的 ArkTS / ArkUI 客户端 |
| [项目文档](docs/README.md) | 开发指南、当前需求、设计基准和验收记录 |
| [文档结构与规则维护](docs/conventions/documentation.md) | 按任务阅读、新增文档和维护团队约定 |

## HarmonyOS NEXT

支持目录浏览、在已加载的目录内搜索、查看详情、选集播放、本地收藏与观看记录。在 DevEco Studio 中打开 `HarmonyOS/`，同步后运行 `entry` 模块。Windows 下也可以从仓库根目录执行 `.\HarmonyOS\build.ps1` 生成未签名 HAP。[HarmonyOS 构建说明](HarmonyOS/README.md#windows-构建)

## 许可证

[项目许可证](LICENSE) · [Material Symbols 授权声明](third_party/material-symbols-NOTICE.md)
