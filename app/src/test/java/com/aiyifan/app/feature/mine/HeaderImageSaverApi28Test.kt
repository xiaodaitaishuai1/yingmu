package com.aiyifan.app.feature.mine

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Looper
import android.view.View
import com.aiyifan.app.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * 只在 API 28 成立的保存路径（旧存储权限模型）。
 *
 * 单独成类的原因：Robolectric 在同一 JVM 内从 35 切到 28 会抛
 * FileSystemAlreadyExistsException（详见 FullscreenLockInteractionTestBase 注释）。
 * 原来这两个用例用方法级 @Config(sdk = [28]) 混在 sdk=35 的类里，并行时偶发失败过。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class HeaderImageSaverApi28Test {

    private val context get() = org.robolectric.RuntimeEnvironment.getApplication()



    @Test fun `legacy save preserves bytes in public pictures directory`() {
        val uri = HeaderImageSaver.save(context, "mine_header_001.webp")
        val file = File(uri.path!!)
        try {
            assertEquals("Aiyifan", file.parentFile!!.name)
            assertEquals("Pictures", file.parentFile!!.parentFile!!.name)
            assertArrayEquals(context.assets.open("mine_header/mine_header_001.webp").use { it.readBytes() }, file.readBytes())
        } finally { file.delete() }
    }

    @Test fun `legacy permission denial does not save an image`() {
        val controller = openHeaderImageActivity()
        try {
            controller.get().awaitImageSaveEnabled()
            controller.get().findViewById<View>(R.id.header_image_download).performClick()
            val request = shadowOf(controller.get()).lastRequestedPermission
            assertArrayEquals(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), request.requestedPermissions)
            controller.get().onRequestPermissionsResult(request.requestCode, request.requestedPermissions,
                intArrayOf(PackageManager.PERMISSION_DENIED))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(context.getString(R.string.mine_image_save_permission),
                org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        } finally { controller.pause().stop().destroy() }
    }

}
