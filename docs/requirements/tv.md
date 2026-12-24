# 影幕 TV 0.1.0

见[设计基准](../superpowers/specs/2026-08-03-tv-apk-adaptation-design.md)与[验收记录](../validation/tv.md)。截图均在测试工作树的 `artifacts/` 下。

|编号|需求|状态|位置|证据|
|---|---|---|---|---|
|TV-1|独立 APK、横屏双桌面入口、保留手机发布|已验收|app/build.gradle.kts、mobile 与 tv 清单|TvFlavorContractTest、验收记录|
|TV-2|深色左导航、焦点背景、影视首页、分类、搜索、收藏、历史|部分|TvMainActivity、TvBrowseCatalog|home.png、restored.png、search.png、region.png，当前网络片源受限|
|TV-3|详情、选集、全屏遥控器播放、续播|部分|TvDetailActivity、TvPlayerActivity|detail.png、paused.png，本地测试片已播放，在线片源待测|
|TV-4|电视设置二维码、手机我的连接电视、解除绑定|已修|TvSettingsActivity、ConnectTvActivity|mobilemine.png、mobilelink.png、mobilelinklight.png，摄像头实拍待测|
|TV-5|局域网加密同步影视收藏和单集进度，支持离线和删除|已修|LanLink、WatchSync、TvSync|LanLinkDeviceTest、WatchSyncDeviceTest、PairedAppsDeviceTest|
|TV-6|设备兼容、实机与发布|部分|TV 和 mobile Release|模拟器与签名见验收记录，国产电视待测|
