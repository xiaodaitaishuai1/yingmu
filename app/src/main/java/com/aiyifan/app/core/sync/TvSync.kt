package com.aiyifan.app.core.sync

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.aiyifan.app.BuildConfig
import com.aiyifan.app.core.data.AppGraph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Only the foreground application participates. Brief Activity transitions keep the connection alive. */
internal object TvSync {
    private val revision = MutableStateFlow(0L)
    val changes = revision.asStateFlow()
    lateinit var link: LanLink
        private set

    fun install(app: Application) {
        val isTv = BuildConfig.FLAVOR == "tv"
        link = LanLink(app, isTv) { incoming ->
            AppGraph.exchangeTvData(incoming, isTv, link.bindingSession) { revision.value++ }.also {
                if (!isTv && incoming != null && it == "more") link.syncNow()
            }
        }
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            private val handler = Handler(Looper.getMainLooper())
            private val stop = Runnable { link.stop() }
            private var visible = 0
            override fun onActivityStarted(activity: Activity) {
                handler.removeCallbacks(stop)
                if (++visible == 1) link.start()
            }
            override fun onActivityStopped(activity: Activity) {
                if (--visible == 0) handler.postDelayed(stop, 1_000)
            }
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        })
    }
}
