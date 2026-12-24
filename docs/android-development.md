# Android 开发指南

## 工程与依赖

根 Gradle 工程包含单个 Android 模块 `app`。应用使用 Kotlin、Java 17、XML 布局和 View Binding。最低 Android API 24，编译与目标 API 36。调试包支持 ARM 设备和 ARM 系统镜像。Kotlin、Android Gradle Plugin 与 Gradle Wrapper 的版本以[根构建脚本](../build.gradle.kts)和 [Wrapper 配置](../gradle/wrapper/gradle-wrapper.properties)为准。

| 依赖 | 用途 |
| --- | --- |
| AndroidX、Material Components | 视图、布局、列表与基础界面组件 |
| Media3 | 播放与离线下载 |
| Glide | 图片加载与缓存 |
| Kotlin Coroutines | 异步工作与生命周期中的协作 |
| JUnit 4、Robolectric、AndroidX Test | 本地单测与设备测试 |

完整的直接依赖与版本见[模块构建脚本](../app/build.gradle.kts)。仓库来源见 [Gradle 设置](../settings.gradle.kts)。

| 位置 | 职责 |
| --- | --- |
| [应用入口](../app/src/main/java/com/aiyifan/app/AiyifanApp.kt) | 初始化应用 |
| [feature](../app/src/main/java/com/aiyifan/app/feature/) | 按功能组织页面和业务逻辑 |
| [core](../app/src/main/java/com/aiyifan/app/core/) | 共享数据、模型和界面能力 |
| [res](../app/src/main/res/) | XML 布局、Drawable、菜单、文案和主题 |
| [test](../app/src/test/) · [androidTest](../app/src/androidTest/) | 本地单测及设备测试 |

## 构建与验证

安装 JDK 17 和 Android SDK Platform 36。在 Android Studio 中将 Gradle JDK 设为 17。首次构建需要访问项目配置中的 Maven 仓库。以下命令从仓库根目录运行。

| 检查 | macOS / Linux | Windows PowerShell | 输出 |
| --- | --- | --- | --- |
| 构建调试 APK | `bash gradlew :app:assembleDebug` | `.\gradlew.bat :app:assembleDebug` | `app/build/outputs/apk/debug/app-debug.apk` |
| 本地单测 | `bash gradlew :app:testDebugUnitTest` | `.\gradlew.bat :app:testDebugUnitTest` | `app/build/reports/tests/` |
| Android Lint | `bash gradlew :app:lintDebug` | `.\gradlew.bat :app:lintDebug` | `app/build/reports/` |
| 设备测试 | `bash gradlew :app:connectedDebugAndroidTest` | `.\gradlew.bat :app:connectedDebugAndroidTest` | `app/build/reports/androidTests/` |

在 TV 分支，单独构建可用 `:app:assembleMobileRelease` 和 `:app:assembleTvRelease`，分别输出到 `app/build/outputs/apk/mobile/release/app-mobile-release.apk` 和 `app/build/outputs/apk/tv/release/app-tv-release.apk`。原手机输出路径仍保留。默认聚合构建会同时构建两个变体。电视从首版起使用当前正式证书，手机保持原签名轮换。按变体执行测试与检查见[电视验收记录](validation/tv.md)。

设备测试需要连接真机或启动兼容模拟器。界面改动按[界面工作流](conventions/ui-workflow.md)补充设备截图。

追番入口默认启用。构建时可传 `-PenableAnime=false` 关闭。应用 ID 和版本由 `app-config.gradle` 提供，文件缺失时使用[公开配置示例](../app-config.gradle.example)。发布构建需要本机配置 `STORE_PATH`、`STORE_PASSWORD`、`KEY_ALIAS` 和 `KEY_PASSWORD`。签名文件和凭据留在本机。

## Android 正式包与签名轮换

影幕自 1.0.1 起使用签名轮换。发布时同步更新本机配置和公开示例的版本。在本机 `app-config.gradle` 中保留旧签名配置，并将 `ROTATION_DIR` 设为仓库外的绝对路径。该目录包含新密钥 `yingmu.p12`、密码文件 `password.txt` 和 `apksigner rotate` 生成的 `lineage.bin`。请妥善备份并限制访问。使用自有签名构建独立版本时可以留空，留空的包不能用于官方更新。

Hermes 和 GitHub 发布均使用 `./gradlew :app:assembleRelease`（Windows 使用 `.\gradlew.bat :app:assembleRelease`）。对输出的 `app/build/outputs/apk/release/app-release.apk` 执行以下检查，确认无误后复制为 `yingmu.apk` 上传到 GitHub Release。

- `apksigner verify --verbose --print-certs <APK>` 应通过 v2、v3 和 v3.1 校验。API 24～32 的证书须与旧正式包一致，API 33 起使用轮换后的证书。
- `apksigner lineage --in <APK> --print-certs --verbose` 应按顺序列出旧、新证书，旧证书允许继承已安装数据并禁用回退。

## Robolectric 依赖目录

Robolectric 运行时要下载 `android-all-instrumented` jar，合计约 400MB。Maven Central
会对这类大文件按来源 IP 限流（返回 429），一旦触发，整套单测会有大量用例以
`Failed to fetch maven artifact` 失败——那不是代码问题。

准备步骤：先在本机把三个 jar 放到同一目录（需要的 SDK 版本见测试代码中的
`@Config(sdk = [...])` 注解，如 28、34、35，或失败信息里的版本号），然后指定目录：

```bash
export ROBOLECTRIC_DEPS_DIR=/path/to/jars   # 或 -ProbolectricDepsDir=/path/to/jars
bash gradlew :app:testDebugUnitTest
```

配置后测试 JVM 以 `robolectric.offline=true` 从本地读取，不再访问网络。
未指定目录时退回 Robolectric 默认行为（联网下载）。

## 代码、资源与测试约定

- 使用 Kotlin 官方风格和 4 空格缩进。类、Activity、Fragment 和 Adapter 使用 PascalCase，函数与变量用 camelCase。资源名使用 `snake_case`，例如 `item_video_card.xml`。
- 新功能放入对应 `feature/<name>`。共享逻辑进入职责匹配的 `core/<layer>`，避免跨层直接依赖。
- 图标优先使用 Iconfont 或 Material Symbols Rounded。确认许可证和现有视觉风格兼容。 [Iconfont](https://www.iconfont.cn/) · [Material Symbols Rounded](https://fonts.google.com/icons?icon.query=music&icon.style=Rounded)
- 本地 JUnit 4 测试放在与生产包对应的 `app/src/test` 下。测试名称用描述性反引号形式，例如 `resolver falls back to default config when country file is missing`。
- 新增数据、解析或状态逻辑时，覆盖输入、输出、正常状态、失败、空值、回退和持久化。提交前按影响验证空状态、网络异常和配置缺失。
