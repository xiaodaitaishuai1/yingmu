# 影幕 TV 0.1.0 验收记录

对应[需求清单](../requirements/tv.md)及[设计基准](../superpowers/specs/2026-08-03-tv-apk-adaptation-design.md)。本轮在 tv-adaptation 独立工作树执行，手机基线为 9d13c4a。测试报告、截图与安装包留在本地 `artifacts/`，不提交 APK 或配对凭证。

## 构建和自动化验证

在 Windows PowerShell、JDK 17 和 SDK 36 下运行。以下为任务名，前缀为 `.\gradlew.bat --no-daemon --max-workers=1`。资源紧张时可额外指定 `'-Dorg.gradle.jvmargs=-Xmx4096m -XX:ActiveProcessorCount=4 -Dfile.encoding=UTF-8'` 与 `--no-watch-fs`。

| 检查 | 结果 |
| --- | --- |
| `:app:assembleDebug :app:assembleTvDebugAndroidTest :app:assembleMobileDebugAndroidTest` | 两个应用与各自测试 APK 构建通过 |
| `:app:testDebugUnitTest :app:testTvDebugUnitTest` | 手机 758 项、电视 772 项通过，均无跳过 |
| `:app:lintDebug :app:lintTvDebug` | 手机 0 错误、147 警告，电视 0 错误、163 警告。共享下载调度的两个调用点均先检查开机权限，再局部标注静态检查例外。电视清单不申请此权限 |
| `:app:assembleRelease` | 两包构建通过。手机变体输出与旧路径 app/build/outputs/apk/release/app-release.apk 的 SHA-256 一致，电视输出为 app/build/outputs/apk/tv/release/app-tv-release.apk |

## 正式包验证

使用 SDK Build Tools 36.0.0 的 aapt dump badging、apksigner verify 和 lineage 核对。手机包 com.aiyifan.app 1.0.2（3）在 API 24–32 使用旧证书，在 API 33–36 使用轮换后证书。电视包 com.aiyifan.app.tv 0.1.0（1）在两组 API 范围均使用新证书。

在下述模拟器安装前次 Hermes 交付的 1.0.2，使用 adb install -r 覆盖为配套手机版。首次安装时间保持不变，新包启动进入 MainActivity。电视包独立安装成功。通过 cmd package resolve-activity 和 monkey -p com.aiyifan.app.tv -c 分别验证 android.intent.category.LAUNCHER、android.intent.category.LEANBACK_LAUNCHER 两种入口，均进入 TvMainActivity，见 releasehome.png。普通隐式 am start -p 需要 DEFAULT 分类，未用其结果判断桌面入口。

## 模拟器检查

使用 Android TV API 33、1920 × 1080、320dpi。操作对象为此次测试的虚拟设备。

- TV-2、TV-3 使用 TvBrowseDeviceTest 注入本地目录和测试 MP4。遥控器从首页进入导航、切回内容、横移、跨行选择电视剧，进入详情后按确定播放。Media3 的播放时间前进后暂停，返回详情再返回原剧集，核对焦点。截图依次为 home.png、detail.png、paused.png 与 restored.png。测试目录和 MP4 只在测试进程使用。
- 真实网络下进入首页和搜索，确认搜索框可以输入并提交。片源导航返回 HTTP 403，服务错误码 1009，已显示地区限制并保留观看历史入口。证据为 search.png、region.png。当前网络无法验证在线选片、播放和连播。
- TV-4 使用方向键进入电视设置，确认未绑定时仅打开设置才监听配对请求，退出后停止监听。二维码页面禁止截屏。模拟器切换到 900 × 1800 后启动手机应用，进入「我的 → 连接电视」，核对深浅色显示，见 mobilemine.png、mobilelink.png、mobilelinklight.png。
- TV-5 的 LanLinkDeviceTest 通过真实 TLS 连接测试过期二维码、错误指纹、有效配对、立即同步及解除。WatchSyncDeviceTest 使用两份隔离 SQLite 库验证首次合并、离线冲突、删除、丢回复重放、换绑、过滤及 620 条进度分页。与遥控器用例合计 4 项，报告 verify8.txt。
- PairedAppsDeviceTest 单独运行在同一模拟器的两个应用进程中。两个 AndroidJUnitRunner 分别传 `-e pairedApps yes -e class com.aiyifan.app.core.sync.PairedAppsDeviceTest`。先启动 TV 测试，等待其生成一次性二维码，使用调试环境的 run-as 在两个应用私有 cache 目录间复制 test-pairing.png，再启动手机测试。用各自的独立数据和凭证，通过实际二维码编解码、Android Keystore 和 TLS 验证手机收藏传至电视、电视单集进度传至手机、停止连接后重连、取消收藏、删除记录及解除。两端均通过，报告 com.aiyifan.app.tv.txt、com.aiyifan.app.txt。

## 真机待验

1. 在片源允许访问的家庭网络用国产 Android 电视或盒子侧载，从系统桌面进入，核对遥控器、中文输入法和影片搜索。
2. 选择真实电影及多集电视剧，检查硬件解码、音画同步、连续播放、息屏恢复和长时播放。
3. 同一家庭 IPv4 子网内用手机摄像头扫码，双向续播，关闭任一端后离线编辑，再同时打开；验证地址变更后发现、取消收藏及删除不会被旧记录覆盖。两台设备均启用自动校时。
4. 解除绑定，确认保留双方已有记录，之后的进度与删除不再同步。
