package com.aiyifan.app.feature.video

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.CancellationSignal
import android.text.format.DateUtils
import android.util.Log
import android.util.LruCache
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.TimeBar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.roundToInt

@androidx.annotation.OptIn(UnstableApi::class)
internal class PlayerSeekPreview(
    private val scope: CoroutineScope,
    private val container: FrameLayout,
    private val card: View,
    private val image: ImageView,
    private val time: TextView,
    private val barView: View,
    private val source: () -> SeekPreviewSource?,
    private val durationMs: () -> Long,
    private val canPreview: () -> Boolean,
) : TimeBar.OnScrubListener {
    private val timeBar = barView as TimeBar
    private val worker = Dispatchers.IO.limitedParallelism(1)
    private val cache = LruCache<Long, Bitmap>(16)
    private val trackBounds = Rect()
    private val edgeMargin = dp(8)
    private val verticalGap = dp(4)
    private val onResize = View.OnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
        if (r - l != oldR - oldL || b - t != oldB - oldT) cancel()
    }
    private var sourceInUse: SeekPreviewSource? = null
    private var requestedBucket: Long? = null
    private var dragPosition: Long? = null
    private var scrubbing = false
    private var request: Job? = null
    private var requestCancellation: CancellationSignal? = null

    init {
        timeBar.addListener(this)
        container.addOnLayoutChangeListener(onResize)
    }

    override fun onScrubStart(timeBar: TimeBar, position: Long) {
        scrubbing = true
        if (!canPreview()) return
        val currentSource = source()
        if (sourceInUse !== currentSource) {
            cache.evictAll()
            sourceInUse = currentSource
        }
        update(position)
    }

    override fun onScrubMove(timeBar: TimeBar, position: Long) {
        if (dragPosition == null) return
        if (!canPreview() || sourceInUse !== source()) cancel() else update(position)
    }

    override fun onScrubStop(timeBar: TimeBar, position: Long, canceled: Boolean) {
        scrubbing = false
        clearPreview()
    }

    private fun update(position: Long) {
        dragPosition = position
        time.text = DateUtils.formatElapsedTime(position / 1_000L)
        card.isVisible = true
        card.doOnLayout { placeCard() }
        val input = sourceInUse ?: return
        val bucket = position / 5_000L * 5_000L
        if (requestedBucket == bucket) return
        requestedBucket = bucket
        cancelRequest()
        val cached = cache.get(bucket)
        renderImage(cached)
        if (cached != null) return
        val cancellation = CancellationSignal()
        requestCancellation = cancellation
        request = scope.launch {
            // Fast drags often leave a bucket before a new frame can be displayed.
            delay(100)
            val frame = withContext(worker) {
                try {
                    input.frameAt(bucket, cancellation)
                } catch (error: Exception) {
                    if (error !is IOException && error !is RuntimeException) throw error
                    if (!cancellation.isCanceled) Log.d(TAG, "Seek thumbnail unavailable (${error.javaClass.simpleName})")
                    null
                }
            }
            if (dragPosition == null || requestedBucket != bucket || source() !== input || !canPreview()) return@launch
            if (frame != null) {
                cache.put(bucket, frame)
                renderImage(frame)
            }
        }
    }

    private fun renderImage(frame: Bitmap?) {
        image.setImageBitmap(frame)
        image.isVisible = frame != null
        card.doOnLayout { placeCard() }
    }

    private fun placeCard() {
        val position = dragPosition ?: return
        val duration = durationMs().coerceAtLeast(1L)
        trackBounds.set(0, 0, barView.width, barView.height)
        container.offsetDescendantRectToMyCoords(barView, trackBounds)
        val fraction = position.coerceIn(0L, duration).toDouble() / duration
        val target = trackBounds.left + (trackBounds.width() * fraction).roundToInt()
        val rightLimit = (container.width - edgeMargin - card.width).coerceAtLeast(edgeMargin)
        card.translationX = (target - card.width / 2).coerceIn(edgeMargin, rightLimit).toFloat()
        card.translationY = (trackBounds.top - card.height - verticalGap).coerceAtLeast(0).toFloat()
    }

    fun cancel() {
        if (scrubbing) {
            // DefaultTimeBar ends active touch and keyboard scrubs as canceled when disabled.
            val wasEnabled = barView.isEnabled
            timeBar.setEnabled(false)
            timeBar.setEnabled(wasEnabled)
        } else {
            clearPreview()
        }
    }

    private fun clearPreview() {
        dragPosition = null
        requestedBucket = null
        cancelRequest()
        card.isVisible = false
        image.setImageDrawable(null)
        image.isVisible = false
    }

    private fun cancelRequest() {
        request?.cancel()
        requestCancellation?.cancel()
        request = null
        requestCancellation = null
    }

    fun close() {
        cancel()
        cache.evictAll()
        timeBar.removeListener(this)
        container.removeOnLayoutChangeListener(onResize)
    }

    private fun dp(value: Int): Int = (container.resources.displayMetrics.density * value).roundToInt()

    companion object {
        private const val TAG = "PlayerSeekPreview"
    }
}
