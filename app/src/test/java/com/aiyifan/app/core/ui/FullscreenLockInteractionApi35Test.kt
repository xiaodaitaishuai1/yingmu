package com.aiyifan.app.core.ui

import android.app.Application
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 全屏锁定交互在 API 35 下的行为。
 *
 * 单独成类的原因见 [FullscreenLockInteractionTestBase] 的类注释：
 * 同一 JVM 内切换 SDK 会触发 Robolectric 的 native runtime 加载缺陷。
 * 这里只声明一个 SDK，因此同一 JVM 只会加载一次 native runtime。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class FullscreenLockInteractionApi35Test : FullscreenLockInteractionTestBase()
