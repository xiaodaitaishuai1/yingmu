package com.aiyifan.app.feature.video

import android.app.Application
import android.view.ContextThemeWrapper
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.descendants
import com.aiyifan.app.R
import com.aiyifan.app.core.data.anime.AnimeBrowseHit
import com.aiyifan.app.core.data.anime.AnimeLineKey
import com.aiyifan.app.core.data.anime.AnimePlaybackLine
import com.aiyifan.app.core.data.anime.AnimePlaybackSite
import com.aiyifan.app.core.data.anime.AnimePlaybackSources
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class AnimeManualBrowseControllerTest {
    @Test
    fun `returning to cached site ignores a late search result from another site`() = runBlocking {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.AppTheme)
        val gate = CompletableDeferred<Unit>()
        val sources = object : AnimePlaybackSources {
            override suspend fun searchSite(siteId: String, keyword: String, forceRefresh: Boolean): List<AnimeBrowseHit> {
                if (siteId == "B") gate.await()
                return listOf(AnimeBrowseHit(siteId, siteId, "结果$siteId"))
            }

            override suspend fun sites() = emptyList<AnimePlaybackSite>()
            override suspend fun lines(detail: VideoDetail, episode: Episode, siteId: String) = emptyList<AnimePlaybackLine>()
            override suspend fun stream(line: AnimePlaybackLine) = null
            override fun rememberedLine(mediaKey: String) = null
            override fun rememberLine(mediaKey: String, key: AnimeLineKey) = Unit
        }
        val controller = AnimeManualBrowseController(
            context, FrameLayout(context), this, sources, showRememberToggle = false, onPick = {},
        )
        val episode = Episode("ep1", "第1集", 1, null)
        val detail = VideoDetail("bangumi:1", "示例", "", 2, episodes = listOf(episode))
        suspend fun select(site: String) {
            controller.bind(detail, episode, listOf(AnimePlaybackSite(site, site)))
            yield()
        }
        select("A")
        select("B")
        select("A")
        gate.complete(Unit)
        yield()
        val titles = controller.binding.manualHitsList.descendants.filterIsInstance<TextView>()
        assertEquals("结果A", titles.single().text.toString())
        controller.cancel()
    }
}
