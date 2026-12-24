package com.aiyifan.app.feature.anime

import com.aiyifan.app.core.data.anime.AnimeExploreSubject
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONException

/** Kept in the ViewModel so a click can join the active request after the tab pauses. */
internal class AnimeDetailPrefetcher(
    private val scope: CoroutineScope,
    private val load: suspend (String) -> Unit,
) {
    private var visible = false
    private var candidates = emptyList<String>()
    private val attempted = mutableSetOf<String>()
    private var worker: Job? = null

    fun update(trending: List<AnimeExploreSubject>, recommended: List<AnimeExploreSubject>) {
        visible = true
        candidates = (trending.take(3) + recommended.take(3)).map(AnimeExploreSubject::mediaKey).distinct()
        if (worker?.isActive == true || candidates.all(attempted::contains)) return
        worker = scope.launch {
            while (visible) {
                val key = candidates.firstOrNull { it !in attempted } ?: return@launch
                try {
                    load(key)
                } catch (_: IOException) {
                    // A later detail click can request the title again.
                } catch (_: JSONException) {
                    // A malformed response also leaves the cache empty.
                }
                if (visible) attempted += key
            }
        }
    }

    fun pause() {
        visible = false
        attempted.clear()
    }
}
