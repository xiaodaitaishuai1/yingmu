@file:Suppress("DEPRECATION")

package com.aiyifan.app.feature.mine

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.Camera
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import android.view.TextureView
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.aiyifan.app.R
import com.aiyifan.app.core.sync.LanPeer
import com.aiyifan.app.core.sync.TvSync
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.appAlertDialog
import com.aiyifan.app.core.ui.applySystemBarsPadding
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.clipToRoundedOutline
import com.aiyifan.app.core.ui.setupEdgeToEdge
import com.aiyifan.app.core.ui.showDestructiveConfirmation
import com.aiyifan.app.databinding.ActivityConnectTvBinding
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

class ConnectTvActivity : AppCompatActivity(), TextureView.SurfaceTextureListener {
    private lateinit var ui: ActivityConnectTvBinding
    private val link get() = TvSync.link
    private var scanning = false
    private var reading = false
    private var error = 0
    private var foreground = false
    private var scanner: CameraScanner? = null
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startScan() else stopScan(R.string.tv_link_no_camera)
    }
    private val photo = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null || link.paired.value) return@registerForActivityResult
        lifecycleScope.launch {
            reading = true
            render()
            val code = withContext(Dispatchers.IO) { runCatching { readPhoto(uri) }.getOrNull() }
            reading = false
            confirm(code)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupEdgeToEdge()
        ui = ActivityConnectTvBinding.inflate(layoutInflater)
        setContentView(ui.root)
        ui.root.applySystemBarsPadding(left = true, right = true)
        ui.topBar.applySystemBarsPadding(top = true, growHeight = true)
        ui.scroll.applySystemBarsPadding(bottom = true)
        ui.preview.clipToRoundedOutline(resources.getDimension(R.dimen.radius_md))
        ui.preview.surfaceTextureListener = this
        ui.backButton.attachPressFeedback(PressFeedbackTier.ICON)
        ui.primary.attachPressFeedback()
        ui.secondary.attachPressFeedback()
        onBackPressedDispatcher.addCallback(this) { if (scanning) stopScan() else finish() }
        ui.backButton.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        ui.primary.setOnClickListener {
            when {
                link.paired.value -> link.syncNow()
                scanning -> stopScan()
                cameraGranted() -> startScan()
                else -> permission.launch(Manifest.permission.CAMERA)
            }
        }
        ui.secondary.setOnClickListener {
            if (link.paired.value) {
                showDestructiveConfirmation(
                    R.string.tv_link_remove_title,
                    getString(R.string.tv_link_remove_message),
                    R.string.tv_link_remove,
                    link::unpair,
                )
            } else {
                stopScan()
                try {
                    photo.launch("image/*")
                } catch (_: ActivityNotFoundException) {
                    stopScan(R.string.tv_link_no_gallery)
                }
            }
        }
        if (savedInstanceState?.getBoolean("scanning") == true && cameraGranted()) startScan()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(link.paired, link.status) { paired, _ -> paired }.collect { paired ->
                    if (paired) stopScan() else render()
                }
            }
        }
    }

    private fun cameraGranted() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("scanning", scanning)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        openCamera()
    }

    override fun onPause() {
        foreground = false
        closeCamera()
        super.onPause()
    }

    private fun render() {
        val paired = link.paired.value
        ui.preview.isVisible = scanning
        ui.device.isVisible = !scanning
        ui.status.text = when {
            reading -> getString(R.string.tv_link_reading)
            scanning -> getString(R.string.tv_link_status_scanning)
            error != 0 -> getString(error)
            else -> link.status.value
        }
        val failed = error != 0 || ui.status.text.contains("失败")
        ui.status.setTextColor(getColor(if (failed) R.color.destructive_text else R.color.text_primary))
        ui.instructions.setText(when {
            paired -> R.string.tv_link_paired
            scanning -> R.string.tv_link_scan_help
            else -> R.string.tv_link_help
        })
        ui.primary.setText(when {
            paired -> R.string.tv_link_sync
            scanning -> R.string.tv_link_stop
            else -> R.string.tv_link_start
        })
        ui.secondary.setText(if (paired) R.string.tv_link_remove else R.string.tv_link_photo)
        ui.secondary.setTextColor(getColor(if (paired) R.color.destructive_text else R.color.text_primary))
        ui.primary.isEnabled = !reading
        ui.secondary.isEnabled = !reading
    }

    private fun startScan() {
        if (link.paired.value) return
        error = 0
        scanning = true
        render()
        openCamera()
    }

    private fun stopScan(message: Int = 0) {
        closeCamera()
        scanning = false
        error = message
        render()
    }

    private fun confirm(code: String?) {
        if (link.paired.value) return stopScan()
        if (code == null || runCatching { LanPeer.parse(code) }.isFailure) return stopScan(R.string.tv_link_invalid)
        stopScan()
        appAlertDialog()
            .setTitle(R.string.tv_link_confirm)
            .setMessage(R.string.tv_link_scope)
            .setNegativeButton(R.string.confirmation_cancel, null)
            .setPositiveButton(R.string.tv_link_confirm) { _, _ -> link.pair(code) }
            .show()
    }

    private fun openCamera() {
        val texture = ui.preview.surfaceTexture ?: return
        if (!foreground || !scanning || scanner != null) return
        if (!cameraGranted()) return stopScan(R.string.tv_link_no_camera)
        val rotation = when (ui.preview.display?.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        val session = CameraScanner()
        scanner = session
        session.start(texture, rotation, { ratio ->
            runOnUiThread {
                if (scanner !== session) return@runOnUiThread
                val w = ui.preview.width.toFloat()
                val h = ui.preview.height.toFloat()
                val scale = ratio * h / w
                ui.preview.setTransform(Matrix().apply {
                    setScale(maxOf(scale, 1f), maxOf(1f / scale, 1f), w / 2, h / 2)
                })
            }
        }, { result ->
            runOnUiThread {
                if (scanner !== session) return@runOnUiThread
                if (result == null) stopScan(R.string.tv_link_no_camera) else confirm(result)
            }
        })
    }

    private fun closeCamera() {
        scanner?.close()
        scanner = null
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) = openCamera()
    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        closeCamera()
        openCamera()
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        closeCamera()
        return true
    }

    private fun readPhoto(uri: Uri): String? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 2048) {
            options.inSampleSize *= 2
        }
        val bitmap = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: return null
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        bitmap.recycle()
        return decodeCode(RGBLuminanceSource(w, h, pixels))
    }
}

// Camera callbacks and QR recognition share a background looper. Requesting one frame
// at a time bounds memory use even when recognition is slower than the camera.
private class CameraScanner {
    private val thread = HandlerThread("tv-qr").apply { start() }
    private val handler = Handler(thread.looper)
    private var camera: Camera? = null

    fun start(texture: SurfaceTexture, rotation: Int, onSize: (Float) -> Unit, result: (String?) -> Unit) {
        handler.post {
            try {
                val info = Camera.CameraInfo()
                val id = (0 until Camera.getNumberOfCameras()).firstOrNull {
                    Camera.getCameraInfo(it, info)
                    info.facing == Camera.CameraInfo.CAMERA_FACING_BACK
                } ?: 0
                Camera.getCameraInfo(id, info)
                val device = Camera.open(id)
                camera = device
                device.setErrorCallback { _, _ -> result(null) }
                val front = info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT
                val degrees = if (front) (360 - (info.orientation + rotation) % 360) % 360
                    else (info.orientation - rotation + 360) % 360
                device.setDisplayOrientation(degrees)
                val config = device.parameters
                val size = config.supportedPreviewSizes.minBy { abs(it.width - 1280) + abs(it.height - 720) }
                config.setPreviewSize(size.width, size.height)
                config.previewFormat = ImageFormat.NV21
                if (Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE in config.supportedFocusModes.orEmpty()) {
                    config.focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
                }
                device.parameters = config
                val ratio = size.width.toFloat() / size.height
                onSize(if (degrees % 180 == 0) ratio else 1f / ratio)
                device.setPreviewTexture(texture)
                device.startPreview()
                val callback = object : Camera.PreviewCallback {
                    override fun onPreviewFrame(data: ByteArray?, source: Camera) {
                        if (camera !== source) return
                        val w = size.width
                        val h = size.height
                        if (data == null || data.size < w * h) return result(null)
                        val code = decodeCode(PlanarYUVLuminanceSource(data, w, h, 0, 0, w, h, false))
                        if (code != null) return result(code)
                        handler.postDelayed({
                            if (camera === source) runCatching { source.setOneShotPreviewCallback(this) }
                                .onFailure { result(null) }
                        }, 180)
                    }
                }
                device.setOneShotPreviewCallback(callback)
            } catch (_: Exception) {
                result(null)
            }
        }
    }

    fun close() {
        handler.post {
            val old = camera
            camera = null
            runCatching { old?.stopPreview() }
            runCatching { old?.release() }
            thread.quitSafely()
        }
    }
}

internal fun decodeCode(source: LuminanceSource): String? = runCatching {
    QRCodeReader().decode(
        BinaryBitmap(HybridBinarizer(source)),
        mapOf(DecodeHintType.TRY_HARDER to true),
    ).text
}.getOrNull()
