package com.aiyifan.app.feature.tv

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.aiyifan.app.R
import com.aiyifan.app.core.sync.TvSync
import com.aiyifan.app.core.sync.pairingBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TvSettingsActivity : ComponentActivity() {
    private val link get() = TvSync.link

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val root = cinemaRoot()
        val area = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        root.addView(area, FrameLayout.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.82).toInt(), -2, Gravity.CENTER,
        ))
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        area.addView(column, LinearLayout.LayoutParams(0, -2, 1f))
        fun line(label: Int, size: Int, color: Int, space: Int) = cinemaText(size, size >= 24).apply {
            setText(label)
            setTextColor(color)
            maxLines = 4
            column.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = cinemaDp(space) })
        }
        val accent = getColor(R.color.accent)
        line(R.string.tv_settings_label, 16, accent, 12)
        val title = line(R.string.tv_link_title, 32, Color.WHITE, 14)
        val body = line(R.string.tv_link_tip, 16, 0xffbbc0ca.toInt(), 20)
        val status = line(R.string.tv_link_loading, 15, accent, 20)
        val actions = LinearLayout(this)
        column.addView(actions)
        val back = cinemaButton(getString(R.string.tv_link_back)) { finish() }
        actions.addView(back)
        val unlink = cinemaButton(getString(R.string.tv_link_unpair)) {
            android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setMessage(R.string.tv_link_unpair_check)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.tv_link_unpair) { _, _ -> link.unpair() }.show()
        }
        actions.addView(unlink, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = cinemaDp(16) })
        back.requestFocus()
        val side = (resources.displayMetrics.heightPixels * 0.51).toInt()
        val image = ImageView(this).apply {
            contentDescription = getString(R.string.tv_link_code)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.WHITE)
        }
        area.addView(image, LinearLayout.LayoutParams(side, side).apply { leftMargin = cinemaDp(36) })
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { link.status.collect { status.text = it } }
                launch {
                    link.paired.collect {
                        title.setText(if (it) R.string.tv_link_connected else R.string.tv_link_title)
                        body.setText(if (it) R.string.tv_link_ready else R.string.tv_link_tip)
                        if (!it && unlink.hasFocus()) back.requestFocus()
                        unlink.isVisible = it
                    }
                }
                launch {
                    link.qr.collectLatest { value ->
                        image.visibility = View.INVISIBLE
                        image.setImageDrawable(null)
                        if (value != null) {
                            val bitmap = withContext(Dispatchers.Default) {
                                pairingBitmap(value, side)
                            }
                            image.setImageBitmap(bitmap)
                            image.visibility = View.VISIBLE
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        link.showPairing()
    }

    override fun onStop() {
        link.hidePairing()
        super.onStop()
    }
}
