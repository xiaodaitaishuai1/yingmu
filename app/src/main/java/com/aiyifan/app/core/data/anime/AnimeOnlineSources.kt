package com.aiyifan.app.core.data.anime

import android.content.SharedPreferences
import androidx.core.content.edit
import com.aiyifan.app.core.data.SearchResultCache
import com.aiyifan.app.core.data.SourcePriorityStore
import com.aiyifan.app.core.model.Episode
import com.aiyifan.app.core.model.VideoDetail
import com.aiyifan.app.core.model.VideoSummary
import java.math.BigDecimal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class AnimeOnlineSources(
    private val subscription: AnimeSubscription,
    private val providers: () -> AnimeSourceProviders,
    private val preferences: SharedPreferences,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var searchCache = SearchResultCache(clock)
    private val subjectMatchCache = AnimeSubjectMatchCache(clock = clock)
    private val browseMemoryStore = AnimeBrowseMemoryStore(preferences)
    private val playbackPriorityStore = SourcePriorityStore(preferences, PLAYBACK_PRIORITY_PREFIX, clock)
    private val initialConfigLock = Mutex()
    private var triedInitialConfig = false
    private val subscriptionRevision = MutableStateFlow(0L)
    val revision = subscriptionRevision.asStateFlow()
    private val titles = object : LinkedHashMap<TitleLookup, CachedTitle>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TitleLookup, CachedTitle>?) = size > 64
    }
    private data class CachedTitle(val title: ProviderTitle, val savedAtMs: Long)
    private data class TitleLookup(val siteId: String, val entryId: String)
    private data class BrowseSearchKey(val siteId: String, val keyword: String)
    private data class BrowseSearchEntry(val hits: List<AnimeBrowseHit>, val savedAtMs: Long)
    private val browseSearches = object : LinkedHashMap<BrowseSearchKey, BrowseSearchEntry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<BrowseSearchKey, BrowseSearchEntry>?) = size > 64
    }
    private val recentHits = object : LinkedHashMap<String, ProviderHit>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ProviderHit>?) = size > 128
    }

    suspend fun available() = subscription.current().sources

    suspend fun availableWithInitialization(retryFailed: Boolean = false): List<AnimeSourceConfig> =
        initialConfigLock.withLock {
            val installed = available()
            if (installed.isNotEmpty() || (triedInitialConfig && !retryFailed)) return@withLock installed
            try {
                subscription.update().sources.also { triedInitialConfig = true }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                triedInitialConfig = true
                emptyList()
            }
        }

    suspend fun playbackSites(): List<AnimePlaybackSite> {
        val sources = availableWithInitialization()
        if (sources.isEmpty()) throw AnimeConfigMissing()
        return playbackPriorityStore.sort(sources) { it.id }
            .map { AnimePlaybackSite(it.id, it.name, it.iconUrl, it.tier, it.channelTiers) }
    }

    suspend fun update() {
        subscription.update()
        providers().invalidateCaches()
        subjectMatchCache.clear()
        synchronized(recentHits) {
            searchCache = SearchResultCache(clock)
            browseSearches.clear()
            recentHits.clear()
            titles.clear()
        }
        synchronized(preferences) {
            preferences.edit {
                preferences.all.keys.filter { it.startsWith(PLAYED_LINE_PREFIX) }.forEach(this::remove)
            }
            subscriptionRevision.update { it + 1 }
        }
    }

    fun invalidateSiteCache(mediaKey: String, siteId: String? = null) {
        subjectMatchCache.invalidate(mediaKey, siteId)
        synchronized(recentHits) {
            titles.keys.removeAll { siteId == null || it.siteId == siteId }
            browseSearches.keys.removeAll { siteId == null || it.siteId == siteId }
        }
        if (siteId == XIFAN_SOURCE_ID || siteId == null) {
            providers().invalidateCaches()
        }
    }

    suspend fun search(sourceId: String, keyword: String): List<VideoSummary> {
        val cache = synchronized(recentHits) { searchCache }
        val source = source(sourceId)
        return cache.get("$sourceId:$keyword") {
            hits(source, keyword).map { hit ->
                val key = AnimeSourceKey(sourceId, hit.id).encode()
                synchronized(recentHits) { if (cache === searchCache) recentHits[key] = hit }
                VideoSummary(key, title = hit.name, coverUrl = hit.cover.orEmpty(), videoType = 2, year = hit.year)
            }.distinctBy(VideoSummary::mediaKey)
        }
    }

    suspend fun searchSite(siteId: String, keyword: String, forceRefresh: Boolean = false): List<AnimeBrowseHit> {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return emptyList()
        val key = BrowseSearchKey(siteId, trimmed)
        val now = clock()
        if (!forceRefresh) {
            synchronized(recentHits) {
                browseSearches[key]?.takeIf { now - it.savedAtMs in 0 until AnimeSubjectMatchCache.DEFAULT_TTL_MS }?.hits
            }?.let { return it }
        }
        val source = source(siteId)
        val loaded = hits(source, trimmed).map { hit ->
            synchronized(recentHits) { recentHits[AnimeSourceKey(siteId, hit.id).encode()] = hit }
            AnimeBrowseHit(siteId = siteId, entryId = hit.id, title = hit.name, coverUrl = hit.cover, year = hit.year)
        }.distinctBy(AnimeBrowseHit::entryId)
        synchronized(recentHits) {
            browseSearches[key] = BrowseSearchEntry(loaded, clock())
        }
        return loaded
    }

    suspend fun browseSiteTitle(siteId: String, entryId: String, hint: AnimeBrowseHit? = null): AnimeBrowseDetail {
        val source = source(siteId)
        val providerHit = hint?.let { ProviderHit(it.entryId, it.title, it.coverUrl, it.year) }
        val loaded = title(source, entryId, providerHit)
        val resolvedHit = AnimeBrowseHit(
            siteId = siteId,
            entryId = entryId,
            title = loaded.hit.name,
            coverUrl = loaded.hit.cover ?: hint?.coverUrl,
            year = loaded.hit.year ?: hint?.year,
        )
        return AnimeBrowseDetail(resolvedHit, AnimeBrowseMemoryStore.groupChannels(loaded.episodes))
    }

    fun browseMemory(mediaKey: String): AnimeBrowseMemory? = browseMemoryStore.get(mediaKey)
    fun saveBrowseMemory(mediaKey: String, memory: AnimeBrowseMemory) = browseMemoryStore.save(mediaKey, memory)
    fun clearBrowseMemory(mediaKey: String) = browseMemoryStore.remove(mediaKey)
    fun rememberBrowseSelectionEnabled(): Boolean = browseMemoryStore.rememberSelectionEnabled()
    fun setRememberBrowseSelectionEnabled(enabled: Boolean) = browseMemoryStore.setRememberSelectionEnabled(enabled)

    suspend fun replayBrowseMemory(detail: VideoDetail, episode: Episode): AnimePlaybackLine? {
        val memory = browseMemoryStore.get(detail.mediaKey) ?: return null
        val browsed = runCatching { browseSiteTitle(memory.siteId, memory.entryId) }.getOrNull() ?: return null
        if (browsed.channels.isEmpty()) return null
        val channel = AnimeBrowseMemoryStore.findChannel(browsed.channels, memory.channelIndex, memory.channel)
        if (channel == null) {
            // 源站页面存在但记忆线路已删除，结构性失效直接移除。
            browseMemoryStore.remove(detail.mediaKey)
            return null
        }
        val targetIndex = AnimeBrowseMemoryStore.resolveTargetEpisodeIndex(
            detail = detail,
            memory = memory,
            target = episode,
            channelEpisodeCount = channel.episodes.size,
        ) ?: return null
        val picked = channel.episodes[targetIndex]
        val targetOrder = detail.episodes.indexOfFirst { it.episodeKey == episode.episodeKey }
        if (targetOrder >= 0 && targetIndex != memory.episodeIndex) {
            browseMemoryStore.save(
                detail.mediaKey,
                memory.copy(
                    episodeIndex = targetIndex,
                    anchorEpisodeKey = episode.episodeKey,
                    anchorOrderIndex = targetOrder,
                ),
            )
        }
        return AnimePlaybackLine(
            key = AnimeLineKey(memory.siteId, channel.name),
            entryId = picked.id,
            exactMatch = false,
            matchedTitle = browsed.hit.title.ifBlank { memory.entryTitle }.takeIf(String::isNotBlank),
        )
    }

    suspend fun detail(key: AnimeSourceKey): VideoDetail {
        if (available().isEmpty()) playbackSites()
        val data = title(source(key.sourceId), key.entryId, refresh = true)
        return VideoDetail(
            mediaKey = key.encode(),
            title = data.hit.name,
            coverUrl = data.hit.cover.orEmpty(),
            videoType = 2,
            introduce = data.description,
            publishTime = data.hit.year,
            sourceOriginalTitle = data.hit.original,
            commentEnabled = false,
            episodes = data.episodes.distinctBy { episode ->
                episode.number.positiveNumber()?.let { "number:$it" } ?: episode.id
            }.mapIndexed { index, episode ->
                Episode(episode.key(), episode.name, index + 1, null, sourceEpisodeNumber = episode.number)
            },
        )
    }

    suspend fun defaultSource(mediaKey: String): String {
        val last = preferences.getString(mediaKey, null)
        val installed = subscription.current()
        if (last != null && installed.source(last) != null) return last
        return AnimeSourceKey.parse(mediaKey)?.sourceId
            ?: playbackPriorityStore.sort(installed.sources) { it.id }.firstOrNull()?.id
            ?: XIFAN_SOURCE_ID
    }

    fun rememberedLine(mediaKey: String): AnimeLineKey? =
        preferences.getString(mediaKey, null)?.let { siteId ->
            AnimeLineKey(siteId, preferences.getString("line:$mediaKey", null))
        }

    fun rememberLine(mediaKey: String, key: AnimeLineKey) {
        preferences.edit { putString(mediaKey, key.siteId).putString("line:$mediaKey", key.channel) }
    }

    fun playedLine(mediaKey: String, episodeKey: String): AnimePlaybackLine? = synchronized(preferences) {
        readPlayedLineLocked(mediaKey, episodeKey)
    }

    private fun readPlayedLineLocked(mediaKey: String, episodeKey: String): AnimePlaybackLine? {
        val value = preferences.getString(playedLineKey(mediaKey, episodeKey), null) ?: return null
        return runCatching {
            val fields = org.json.JSONArray(value)
            val site = fields.getString(0)
            val entry = fields.getString(2)
            require(site.isNotBlank() && entry.isNotBlank())
            val channel = if (fields.isNull(1)) null else fields.getString(1)
            val matchedTitle = if (fields.length() > 4 && !fields.isNull(4)) {
                fields.optString(4).takeIf(String::isNotBlank)
            } else null
            AnimePlaybackLine(AnimeLineKey(site, channel), entry, fields.optBoolean(3, true), matchedTitle)
        }.getOrNull()
    }

    fun savePlayedLine(
        mediaKey: String,
        episodeKey: String,
        line: AnimePlaybackLine,
        explicit: Boolean = false,
    ) {
        val fields = org.json.JSONArray().put(line.key.siteId).put(line.key.channel)
            .put(line.entryId).put(line.exactMatch).put(line.matchedTitle)
        synchronized(preferences) {
            preferences.edit { putString(playedLineKey(mediaKey, episodeKey), fields.toString()) }
        }
        playbackPriorityStore.recordSuccess(line.key.siteId, explicit = explicit)
    }

    fun forgetPlayedLine(mediaKey: String, episodeKey: String, line: AnimePlaybackLine) {
        clearPlayedLine(mediaKey, episodeKey, line)
        playbackPriorityStore.recordFailure(line.key.siteId)
    }

    fun clearPlayedLine(mediaKey: String, episodeKey: String, line: AnimePlaybackLine) {
        synchronized(preferences) {
            if (readPlayedLineLocked(mediaKey, episodeKey) == line) {
                preferences.edit { remove(playedLineKey(mediaKey, episodeKey)) }
            }
        }
    }

    fun recordPlaybackResult(siteId: String, succeeded: Boolean, explicit: Boolean = false) {
        if (succeeded) {
            playbackPriorityStore.recordSuccess(siteId, explicit = explicit)
        } else {
            playbackPriorityStore.recordFailure(siteId)
        }
    }

    private fun playedLineKey(mediaKey: String, episodeKey: String) =
        "$PLAYED_LINE_PREFIX${mediaKey.length}:$mediaKey$episodeKey"

    private suspend fun safeStream(line: AnimePlaybackLine): AnimeStream? = try {
        stream(line)
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    suspend fun resolve(
        detail: VideoDetail,
        episode: Episode,
        bangumi: BangumiTitle?,
        requestedSource: String?,
        requestedChannel: String? = episode.playbackChannel,
    ): Episode {
        val explicitSite = requestedSource ?: episode.playbackSourceId?.takeIf(String::isNotBlank)
        if (!explicitSite.isNullOrBlank() && !episode.playbackEntryId.isNullOrBlank()) {
            val boundLine = AnimePlaybackLine(AnimeLineKey(explicitSite, requestedChannel), episode.playbackEntryId)
            val stream = safeStream(boundLine)
            if (stream != null) {
                playbackPriorityStore.recordSuccess(explicitSite, explicit = false)
                return episode.copy(
                    mediaUrl = stream.url,
                    playbackHeaders = stream.headers,
                    playbackMimeType = stream.mimeType,
                    playbackSourceId = explicitSite,
                    playbackChannel = requestedChannel,
                )
            }
            // 显式绑定的单条线路偶发失效时，继续回退尝试该站点的其他匹配线路，避免整集直接失败。
        }
        val siteId = explicitSite ?: defaultSource(detail.mediaKey)
        val allCandidates = lines(detail, episode, bangumi, siteId, allowFuzzy = explicitSite != null)
            .filterNot { it.entryId == episode.playbackEntryId && it.key.siteId == explicitSite }
        val candidates = if (requestedChannel != null) {
            allCandidates.filter { it.key.channel == requestedChannel } +
                allCandidates.filterNot { it.key.channel == requestedChannel }
        } else allCandidates
        for (line in candidates) {
            val stream = safeStream(line) ?: continue
            playbackPriorityStore.recordSuccess(siteId, explicit = false)
            return episode.copy(
                mediaUrl = stream.url,
                playbackHeaders = stream.headers,
                playbackMimeType = stream.mimeType,
                playbackSourceId = siteId,
                playbackChannel = line.key.channel,
                playbackEntryId = line.entryId,
            )
        }
        playbackPriorityStore.recordFailure(siteId)
        throw AnimeSourceUnavailable()
    }

    suspend fun lines(
        detail: VideoDetail,
        episode: Episode,
        bangumi: BangumiTitle?,
        siteId: String,
        allowFuzzy: Boolean = false,
    ): List<AnimePlaybackLine> {
        val source = source(siteId)
        val provider = providers().require(source.factory)
        val direct = AnimeSourceKey.parse(detail.mediaKey)
        val number = bangumi?.episodeNumbers?.get(episode.episodeKey) ?: episode.sourceEpisodeNumber
        var exactMatch = true
        var matchedTitle: String? = null
        val candidates = when {
            direct?.sourceId == source.id -> {
                val entry = episode.episodeKey.substringBefore(EPISODE_SEPARATOR)
                val channel = episode.episodeKey.substringAfter(EPISODE_SEPARATOR, "").takeIf(String::isNotEmpty)
                val original = ProviderEpisode(entry, episode.episodeTitle, episode.sourceEpisodeNumber, channel)
                if (number.positiveNumber() == null) listOf(original) else {
                    val loaded = title(source, direct.entryId)
                    matchedTitle = loaded.hit.name
                    val matches = loaded.episodes.forNumber(number)
                    if (matches.any { it.id == entry && it.channel == channel }) matches
                    else listOf(original) + matches.filter { it.channel != channel }
                }
            }
            bangumi != null && provider.supportsBangumiEpisodeMatching -> {
                if (number == null) emptyList() else provider.bangumiEpisodes(bangumi.names, number)
            }
            else -> {
                if (number.positiveNumber() == null) emptyList() else {
                    val matched = cachedSubjectMatch(detail, bangumi, source, provider, allowFuzzy)
                    exactMatch = matched?.exactMatch ?: true
                    matchedTitle = matched?.matchedTitle
                    matched?.episodes.orEmpty().forNumber(number)
                }
            }
        }
        return candidates.map {
            AnimePlaybackLine(AnimeLineKey(siteId, it.channel), it.id, exactMatch, matchedTitle)
        }
    }

    suspend fun episodeLines(
        detail: VideoDetail,
        bangumi: BangumiTitle?,
        siteId: String,
        channel: String?,
    ): Map<String, AnimePlaybackLine> {
        // 自动匹配只按集号取线路，手动偏移由下载选源页显式应用。
        val mapped = LinkedHashMap<String, AnimePlaybackLine>()
        for (episode in detail.episodes) {
            val match = lines(detail, episode, bangumi, siteId, allowFuzzy = true)
                .firstOrNull { it.key.channel == channel }
            if (match != null) mapped[episode.episodeKey] = match
        }
        return mapped
    }

    suspend fun stream(line: AnimePlaybackLine): AnimeStream? =
        stream(source(line.key.siteId), ProviderEpisode(line.entryId, "", null, line.key.channel))

    private suspend fun cachedSubjectMatch(
        detail: VideoDetail,
        bangumi: BangumiTitle?,
        source: AnimeSourceConfig,
        provider: AnimeSourceProvider,
        allowFuzzy: Boolean,
    ): AnimeSubjectMatchCache.MatchedSubject? {
        val fuzzyAllowed = allowFuzzy && provider.allowsFuzzyTitleMatch
        val names = bangumi?.names ?: AnimeSubjectNames(detail.title, detail.sourceOriginalTitle, year(detail.publishTime))
        return subjectMatchCache.getOrPut(detail.mediaKey, source.id, fuzzyAllowed) {
            matchingTitle(source, names, fuzzyAllowed)?.let { (loaded, exact) ->
                AnimeSubjectMatchCache.MatchedSubject(
                    matchedTitle = loaded.hit.name,
                    exactMatch = exact,
                    episodes = loaded.episodes,
                )
            }
        }
    }

    private fun List<ProviderEpisode>.forNumber(number: String?): List<ProviderEpisode> {
        val wanted = number.positiveNumber() ?: return emptyList()
        return filter { it.number.positiveNumber() == wanted }
            .groupBy { it.channel }.values.mapNotNull { it.distinctBy(ProviderEpisode::id).singleOrNull() }
    }

    private suspend fun matchingTitle(
        source: AnimeSourceConfig,
        names: AnimeSubjectNames,
        allowFuzzy: Boolean,
    ): Pair<ProviderTitle, Boolean>? {
        val queryLimit = providers().require(source.factory).queryLimit(source, names.queries.size)
        val candidates = names.queries.take(queryLimit.coerceAtLeast(1)).flatMap { hits(source, it) }
            .distinctBy(ProviderHit::id)
            .filter { names.year == null || it.year == null || names.year == it.year }
        val exact = candidates.filter { exactAnimeName(names, it) }
        if (exact.size > 8) return null
        val exactMatches = exact.map { title(source, it.id, it) }.filter { candidate ->
            exactAnimeName(names, candidate.hit) && sameAnimeSeason(names, candidate.hit)
        }
        if (exactMatches.isNotEmpty()) return exactMatches.singleOrNull()?.let { it to true }
        if (!allowFuzzy) return null

        val similar = candidates.filter { !exactAnimeName(names, it) && similarAnimeHitName(names, it) }
        if (similar.size > 8) return null
        return similar.map { title(source, it.id, it) }.filter { candidate ->
            fuzzyAnimeTitleMatch(names, candidate.hit.name, candidate.hit.year)
        }.singleOrNull()?.let { it to exactAnimeName(names, it.hit) }
    }

    private suspend fun source(id: String): AnimeSourceConfig =
        subscription.current().source(id) ?: throw AnimeConfigMissing()

    private suspend fun hits(source: AnimeSourceConfig, keyword: String) =
        providers().require(source.factory).search(source, keyword)

    private suspend fun title(
        source: AnimeSourceConfig, id: String, hint: ProviderHit? = null, refresh: Boolean = false,
    ): ProviderTitle {
        val key = TitleLookup(source.id, id)
        if (!refresh) {
            synchronized(recentHits) {
                val cached = titles[key]
                if (cached != null && clock() - cached.savedAtMs in 0 until AnimeSubjectMatchCache.DEFAULT_TTL_MS) {
                    return cached.title
                }
            }
        }
        val cache = synchronized(recentHits) { searchCache }
        val result = providers().require(source.factory).title(
            source, id,
            hint ?: synchronized(recentHits) { recentHits[AnimeSourceKey(source.id, id).encode()] },
        )
        synchronized(recentHits) { if (cache === searchCache) titles[key] = CachedTitle(result, clock()) }
        return result
    }

    private suspend fun stream(source: AnimeSourceConfig, episode: ProviderEpisode): AnimeStream? =
        providers().require(source.factory).stream(source, episode)

    private fun ProviderEpisode.key() = id + EPISODE_SEPARATOR + channel.orEmpty()

    private fun String?.positiveNumber(): BigDecimal? =
        this?.trim()?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }?.stripTrailingZeros()

    private companion object {
        const val PLAYED_LINE_PREFIX = "played:"
        const val PLAYBACK_PRIORITY_PREFIX = "anime_playback_priority:"
        const val EPISODE_SEPARATOR = '\u001f'
    }
}
