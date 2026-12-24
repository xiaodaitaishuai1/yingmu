# 影幕 HarmonyOS NEXT 客户端

这是与 Android 工程并行维护的 HarmonyOS NEXT 原生客户端，使用 ArkTS + ArkUI。

## 开发环境

- DevEco Studio（对应项目目标 API 版本）
- HarmonyOS NEXT SDK
- Node.js 与 Hvigor（由 DevEco Studio 管理）

## 导入

在 DevEco Studio 中打开 `HarmonyOS/` 目录，等待 Hvigor 同步后运行 `entry` 模块。

## Windows 构建

已使用 DevEco Studio 26.0.0.865 自带 SDK 验证构建。最低兼容 API 12，目标 API 26。

```powershell
.\build.ps1
# 自定义安装目录
.\build.ps1 -DevEcoPath 'D:\DevEco Studio'
```

产物为 `entry/build/default/outputs/default/entry-default-unsigned.hap`，未签名包不代表已经通过真机运行验证。需在 DevEco Studio 配置本地调试签名并连接设备或启动模拟器后验证。签名文件与本地环境文件不入库。

## 当前功能

- 首页从配置接口解析目录服务地址，加载目录、过滤广告并去重。热门取目录的前三个分区。临时使用默认地址后，下次请求重新读取配置。成功返回空目录时显示「暂无内容」。
- 搜索按标题与分区过滤已加载的目录，所有匹配项均可浏览。无匹配时显示「未找到匹配的视频」。
- 影片页面支持详情加载、选集和播放。重选播放失败的剧集会重新解析地址。切到后台时暂停，尚在解析的播放地址将在返回页面时启用。
- 「我的」显示本地收藏和观看记录，可以点击返回影片详情。

## 本地逻辑测试

安装 Node.js 22.18 或更新的受支持版本。从仓库根目录运行 `node --test "HarmonyOS/tests/*.test.cjs"`，检查目录、视频和记录规则。测试使用 Node.js 自带的 TypeScript 类型擦除功能，在 macOS、Linux 和 Windows 上均使用同一命令。

迁移阶段和早期验收范围见[迁移实施计划](docs/2026-11-06-harmonyos-next-migration.md)。

## 模拟器测试

历史构建环境曾配置 Mate 90 Pro、Mate X7、MateBook Pro 和 MatePad Pro 13 模拟器实例。首次使用需要在 DevEco Studio 的 Device Manager 中接受 HarmonyOS 软件和 SDK 协议，并安装对应 HarmonyOS 26.0.0 手机镜像。现有记录覆盖构建，模拟器安装与启动仍待验证。

构建通过后，在 Device Manager 启动 Mate 90 Pro，再使用 DevEco Studio 的 Run；需要调试签名后才能安装 HAP。
