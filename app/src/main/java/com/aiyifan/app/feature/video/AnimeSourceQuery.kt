package com.aiyifan.app.feature.video

import com.aiyifan.app.core.data.anime.AnimeLineKey
import com.aiyifan.app.core.data.anime.AnimePlaybackLine
import com.aiyifan.app.core.data.anime.AnimePlaybackSite
import com.aiyifan.app.core.data.anime.AnimePlaybackSources
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/** Results remain available to the source sheet and to playback recovery for the same episode. */
internal class AnimeSourceQuery(
    private val sources: AnimePlaybackSources,
    private val detail: VideoDetail,
    private val episode: Episode,
    context: CoroutineContext,
    /** Exact-match waits before accepting a fuzzy line; overridable so tests need not wait. */
    private val exactGraceMs: Long = 5_000L,
    private val fuzzyGraceMs: Long = 10_000L,
) {
    private val job = SupervisorJob()
    private val scope = CoroutineScope(context + job)
    private val revision = sources.revision
    private val initialRevision = revision?.value
    private val closed = CompletableDeferred<Unit>()
    private val results = MutableStateFlow<Map<String, Result<List<AnimePlaybackLine>>>?>(emptyMap())
    val siteResults = results.asStateFlow()
    val isOpen: Boolean get() = job.isActive && revision?.value == initialRevision
    val mediaKey = detail.mediaKey
    val episodeKey = episode.episodeKey
    val failedLines = mutableSetOf<AnimeLineKey>()
    val rateLimitedSites = mutableSetOf<String>()
    val sites get() = lookup.value
    val siteListFailed: Boolean get() = lookup.isInitialized() && lookup.value.isCancelled

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            revision?.first { it != initialRevision } ?: return@launch
            close()
        }
    }

    private val lookup = lazy(LazyThreadSafetyMode.NONE) {
        val siteRequest = scope.async(start = CoroutineStart.UNDISPATCHED) { sources.sites() }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val configured = try {
                siteRequest.await()
            } catch (_: Exception) {
                return@launch
            }
            configured.forEach { site -> querySingleSite(site.id) }
        }
        siteRequest
    }

    private fun querySingleSite(siteId: String) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val outcome = try {
                Result.success(sources.lines(detail, episode, siteId))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(error)
            }
            results.update { current -> current?.plus(siteId to outcome) }
        }
    }

    fun retrySite(siteId: String) {
        if (!isOpen) return
        sources.invalidateSiteCache(detail.mediaKey, siteId)
        failedLines.removeAll { it.siteId == siteId }
        rateLimitedSites.remove(siteId)
        results.update { current -> current?.minus(siteId) }
        querySingleSite(siteId)
    }

    fun close() {
        closed.complete(Unit)
        results.value = null
        job.cancel()
    }

    suspend fun <T> whileOpen(action: suspend () -> T): T? = coroutineScope {
        if (!isOpen) return@coroutineScope null
        val work = async(start = CoroutineStart.UNDISPATCHED) { action() }
        try {
            select {
                closed.onAwait { null }
                work.onAwait { it.takeIf { isOpen } }
            }
        } finally {
            work.cancel()
        }
    }

    suspend fun preferredLine(
        site: AnimePlaybackSite,
        channel: AnimeLineKey?,
        eligible: (AnimePlaybackLine) -> Boolean,
    ): AnimePlaybackLine? {
        sites.start()
        val snapshot = results.first { it == null || site.id in it }
        val lines = snapshot?.get(site.id)?.getOrNull().orEmpty().filter(eligible)
        return lines.firstOrNull { it.key == channel }
            ?: lines.minWithOrNull(compareBy({ !it.exactMatch }, { site.tierOf(it.key.channel) }))
    }

    suspend fun fallbackLine(
        configured: List<AnimePlaybackSite>,
        preference: AnimeLineKey?,
        preferredSite: String?,
        recovering: Boolean,
        eligible: (AnimePlaybackLine) -> Boolean,
    ): AnimePlaybackLine? {
        sites.start()
        fun best(
            snapshot: Map<String, Result<List<AnimePlaybackLine>>>,
            accepts: (AnimePlaybackLine, Long) -> Boolean,
        ): AnimePlaybackLine? = configured.asSequence().flatMap { site ->
            snapshot[site.id]?.getOrNull().orEmpty().asSequence()
                .map { it to site.tierOf(it.key.channel) }
        }.filter { (line, tier) -> eligible(line) && accepts(line, tier) }
            .minWithOrNull(compareBy({ !it.first.exactMatch }, { it.second },
                { it.first.key != preference }, { it.first.key.siteId != preferredSite }))
            ?.first

        suspend fun awaitBest(accepts: (AnimePlaybackLine, Long) -> Boolean): AnimePlaybackLine? {
            val snapshot = results.first {
                it == null || it.size == configured.size || best(it, accepts) != null
            } ?: return null
            return if (snapshot.size == configured.size) best(snapshot) { _, _ -> true }
            else best(snapshot, accepts)
        }

        val topTier: (AnimePlaybackLine, Long) -> Boolean = { line, tier -> line.exactMatch && tier == 0L }
        if (recovering) {
            return withTimeoutOrNull(1_000) { awaitBest(topTier) }
                ?: results.value?.let { best(it) { _, _ -> true } }
        }
        return withTimeoutOrNull(exactGraceMs) { awaitBest(topTier) }
            ?: withTimeoutOrNull(fuzzyGraceMs) { awaitBest { line, _ -> line.exactMatch } }
            ?: awaitBest { _, _ -> true }
    }
}
