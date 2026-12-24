package com.aiyifan.app.core.download

import com.aiyifan.app.core.media.HlsAdFilter
import java.net.URI

internal object OfflineHlsDurationReader {
    private const val MAX_FILTER_PLAYLIST_BYTES = 512 * 1024

    data class CachedPlaylist(
        val effectiveUriString: String,
        val content: String,
    )

    fun readDurationMs(
        rootUriString: String,
        hlsAdFilterVersion: Int?,
        selectedVariantIndex: Int?,
        readCachedText: (String) -> String?,
    ): Long? = readDurationMsWithRedirect(
        rootUriString = rootUriString,
        hlsAdFilterVersion = hlsAdFilterVersion,
        selectedVariantIndex = selectedVariantIndex,
        readCachedResource = { uri -> readCachedText(uri)?.let { CachedPlaylist(uri, it) } },
    )

    fun readDurationMsWithRedirect(
        rootUriString: String,
        hlsAdFilterVersion: Int?,
        selectedVariantIndex: Int?,
        readCachedResource: (String) -> CachedPlaylist?,
    ): Long? {
        val rootUri = runCatching { URI(rootUriString) }.getOrNull() ?: return null
        val rootResource = readCachedResource(rootUriString) ?: return null
        val effectiveRootUri = runCatching { URI(rootResource.effectiveUriString) }.getOrNull() ?: rootUri
        val rootText = rootResource.content
        parseMediaPlaylistDurationMs(effectiveRootUri, rootText, hlsAdFilterVersion)?.let { return it }

        val variants = resolveVariantUris(effectiveRootUri, rootText)
        if (variants.isEmpty()) return null
        val singleVariantFilter = hlsAdFilterVersion.takeIf {
            variants.size == 1 && masterSupportsAdFilter(rootText)
        }
        val candidates = buildList {
            if (selectedVariantIndex != null && selectedVariantIndex in variants.indices) {
                add(variants[selectedVariantIndex])
            }
            for (uri in variants) {
                if (!contains(uri)) add(uri)
            }
        }
        for (variantUri in candidates) {
            val variantResource = readCachedResource(variantUri.toString()) ?: continue
            val effectiveVariantUri = runCatching { URI(variantResource.effectiveUriString) }.getOrNull() ?: variantUri
            parseMediaPlaylistDurationMs(effectiveVariantUri, variantResource.content, singleVariantFilter)?.let { return it }
        }
        return null
    }

    internal fun parseMediaPlaylistDurationMs(
        playlistUri: URI,
        manifest: String,
        hlsAdFilterVersion: Int? = null,
    ): Long? {
        if (!manifest.contains("#EXTINF:")) return null
        val canFilter = hlsAdFilterVersion != null &&
            manifest.toByteArray(Charsets.UTF_8).size <= MAX_FILTER_PLAYLIST_BYTES
        val effective = if (canFilter) {
            HlsAdFilter.filter(playlistUri, manifest, hlsAdFilterVersion)?.playlist ?: manifest
        } else {
            manifest
        }
        var seconds = 0.0
        effective.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("#EXTINF:")) {
                val raw = trimmed.removePrefix("#EXTINF:").substringBefore(',').trim()
                raw.toDoubleOrNull()?.takeIf { it > 0.0 }?.let { seconds += it }
            }
        }
        return (seconds * 1000.0).toLong().takeIf { it > 0L }
    }

    internal fun masterSupportsAdFilter(masterManifest: String): Boolean {
        val lines = masterManifest.lineSequence().map(String::trim).toList()
        val closedCaptionsNone = lines.any { line ->
            line.startsWith("#EXT-X-STREAM-INF:") && line.contains("CLOSED-CAPTIONS=NONE")
        }
        return lines.none { line ->
            when {
                line.startsWith("#EXT-X-SESSION-KEY:") -> true
                line.startsWith("#EXT-X-MEDIA:") -> {
                    line.contains("URI=\"") ||
                        (line.contains("TYPE=CLOSED-CAPTIONS") && !closedCaptionsNone)
                }
                else -> false
            }
        }
    }

    internal fun resolveVariantUris(baseUri: URI, masterManifest: String): List<URI> =
        masterManifest.lineSequence()
            .map(String::trim)
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { line -> runCatching { baseUri.resolve(line) }.getOrNull() }
            .toList()
}
