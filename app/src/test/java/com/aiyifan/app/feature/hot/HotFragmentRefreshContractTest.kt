package com.aiyifan.app.feature.hot

import android.app.Application
import android.os.Looper
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.CatalogRepository
import com.aiyifan.app.core.data.FakeCatalogRepository
import com.aiyifan.app.core.model.VideoSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class HotFragmentRefreshContractTest {

    @Test
    fun `repeated refresh clicks send one fresh request`() {
        val requests = mutableListOf<Boolean>()
        val response = CompletableDeferred<List<VideoSummary>>()
        val repository = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun getHotVideos(refresh: Boolean): List<VideoSummary> {
                requests.add(refresh)
                return if (refresh) response.await() else emptyList()
            }
        }

        withHotPage(repository) { activity ->
            val refresh = activity.findViewById<View>(R.id.retryButton)
            assertTrue(refresh.performClick())
            refresh.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf(false, true), requests)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.hotSkeleton).visibility)
            response.complete(emptyList())
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.hotNotice).visibility)
        }
    }

    @Test
    fun `cancelled request ends loading without showing a failure`() {
        val response = CompletableDeferred<List<VideoSummary>>()
        val repository = object : CatalogRepository by FakeCatalogRepository() {
            override suspend fun getHotVideos(refresh: Boolean) = response.await()
        }

        withHotPage(repository) { activity ->
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.hotSkeleton).visibility)
            response.cancel(CancellationException("Test cancellation"))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(View.GONE, activity.findViewById<View>(R.id.hotSkeleton).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.hotNotice).visibility)
        }
    }

    private fun withHotPage(repository: CatalogRepository, test: (AppCompatActivity) -> Unit) {
        AppGraph.initialize(RuntimeEnvironment.getApplication())
        val original = AppGraph.catalogRepository
        val delegate = AppGraph.javaClass.getDeclaredField("catalogRepository\$delegate")
            .apply { isAccessible = true }.get(AppGraph)
        val value = delegate.javaClass.getDeclaredField("_value").apply { isAccessible = true }
        value.set(delegate, repository)
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        try {
            controller.get().setTheme(R.style.AppTheme)
            val activity = controller.setup().get()
            activity.supportFragmentManager.beginTransaction().add(android.R.id.content, HotFragment()).commitNow()
            shadowOf(Looper.getMainLooper()).idle()
            test(activity)
        } finally {
            controller.pause().stop().destroy()
            value.set(delegate, original)
        }
    }
}
