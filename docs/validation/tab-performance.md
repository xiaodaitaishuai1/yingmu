# 底部标签切换与「我的」顶部图验收

## 验收条件

- 重复切换底部标签，记录同一设备及数据条件下的标签切换耗时、进程 PSS 和应用堆，并核对后台观察和海报请求。打开过的标签保留视图、列表位置及已就绪内容。
- 打开「我的」并计时至首张图片就绪。分别检查远程图源慢响应和已加载顶部图后的往返切换。离开页面后两个主图槽位释放已解码图片。

## 2026-12-06 实测

- Android 15 手机模拟器在 1080×2400、420 dpi 下执行 3 组、每组 10 轮「首页 ↔ 我的」切换。计时包含测试框架调度和界面空闲等待。修改前后进入「我的」的切换中位数分别为 317ms 和 189ms。每组 PSS 修改前为 142470、141740、141984 KiB，修改后为 140995、141077、141136 KiB。两版均未复现持续增长。对比只覆盖本次模拟器会话，真机掉帧与长期堆增长待复现。
- 「我的」首次进入优先加载打包资源，返回时接续轮播。修改后首进完整就绪为 1345ms，随后两次采样为 302ms 和 352ms。受控图源故障用例验证冷启动仍先显示本地图，随后远程图源恢复时可继续轮播。切走后两个主图槽位均清空，全屏返回与暂停状态回归通过。
- 首页、短剧、追番隐藏时暂停各自海报请求。首页停止前台网络观察，追番停止界面数据收集。设备测试检查首页与短剧切换时的 Glide 暂停和恢复，并核对同一列表视图与适配器仍被保留。
- Debug 应用及测试包构建、Android Lint、160 项相关单测和静态差异检查通过。复验用例为 `HeaderSlideshowDeviceTest.localFirstFrameAndRetainedTabsStayBounded`、`HeaderSlideshowDeviceTest.originFailureFallsBackAndReentryRecovers`、`MainTabRetentionTest`。图源故障用例需传入 `headerNetwork=outage`。日志见 `artifacts/tab-performance/`。

## 2026-12-06 前后台切换复验（#3）

- 先访问首页、短剧和追番，切到「我的」，再将 Activity 移到 `CREATED` 并恢复到 `RESUMED`。三个隐藏标签的图片请求管理器持续暂停，逐个选中后恢复。此前 Glide 随 Fragment 启动，隐藏标签进入 `STARTED` 时也会恢复请求。三个标签现在随视图的 `RESUMED` 状态启动，视图销毁时清理请求。
- Android 15 手机和平板模拟器均通过 `MainTabRetentionTest.hiddenTabsKeepImageRequestsPausedAfterReturningToForeground`。手机另通过列表和适配器保留及 Activity 重建回归。日志见 `artifacts/tab-performance/foreground-regression/`。真机长期内存增长仍待复现。
