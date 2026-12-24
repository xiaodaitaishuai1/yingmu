package com.aiyifan.app.feature.startup

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.aiyifan.app.core.startup.StartupSession
import com.aiyifan.app.core.ui.applySystemBarsPadding
import com.aiyifan.app.core.ui.setupEdgeToEdge
import com.aiyifan.app.databinding.ActivityStartupBinding
import com.aiyifan.app.feature.download.DownloadsActivity
import com.aiyifan.app.feature.main.MainActivity
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

class StartupActivity : AppCompatActivity() {
    private var navigated = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupEdgeToEdge()
        val binding = ActivityStartupBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarsPadding(left = true, top = true, right = true, bottom = true)
        val model = ViewModelProvider(this)[StartupViewModel::class.java]
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.mode.filterNotNull().collect { mode ->
                    if (!navigated) {
                        navigated = true
                        StartupSession.mode = mode
                        val root = Intent(this@StartupActivity, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                        if (intent.getBooleanExtra(EXTRA_OPEN_DOWNLOADS, false)) {
                            startActivities(arrayOf(root, Intent(this@StartupActivity, DownloadsActivity::class.java)))
                        } else {
                            startActivity(root)
                        }
                        finish()
                    }
                }
            }
        }
    }

    companion object {
        internal const val EXTRA_OPEN_DOWNLOADS = "openDownloads"

        fun restart(activity: Activity, openDownloads: Boolean = false) {
            activity.startActivity(Intent(activity, StartupActivity::class.java)
                .putExtra(EXTRA_OPEN_DOWNLOADS, openDownloads)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            activity.finish()
        }
    }
}
