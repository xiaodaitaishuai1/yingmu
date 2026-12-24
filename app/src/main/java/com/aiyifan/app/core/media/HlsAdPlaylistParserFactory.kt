@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.aiyifan.app.core.media

import android.net.Uri
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.upstream.ParsingLoadable
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.net.URI

internal class HlsAdPlaylistParserFactory(
    private val version: Int = HlsAdFilter.VERSION,
    private val onFiltered: (HlsAdTimeline) -> Unit = {},
) : HlsPlaylistParserFactory {
    private val upstream = DefaultHlsPlaylistParserFactory()
    @Volatile private var masterEligible = true

    override fun createPlaylistParser(): ParsingLoadable.Parser<HlsPlaylist> {
        val parser = wrap(upstream.createPlaylistParser()) { true }
        return ParsingLoadable.Parser { uri, input ->
            parser.parse(uri, input).also {
                if (it is HlsMultivariantPlaylist) masterEligible = it.supportsAdFilter()
            }
        }
    }

    override fun createPlaylistParser(
        multivariantPlaylist: HlsMultivariantPlaylist,
        previousMediaPlaylist: HlsMediaPlaylist?,
    ): ParsingLoadable.Parser<HlsPlaylist> =
        wrap(upstream.createPlaylistParser(multivariantPlaylist, previousMediaPlaylist)) {
            masterEligible && multivariantPlaylist.supportsAdFilter()
        }

    fun downloadParser(): ParsingLoadable.Parser<HlsPlaylist> {
        // Media3's downloader uses the same parser for the master and its media playlists.
        var master: HlsMultivariantPlaylist? = null
        val parser = wrap(upstream.createPlaylistParser()) { master?.supportsAdFilter() ?: true }
        return ParsingLoadable.Parser { uri, input ->
            parser.parse(uri, input).also { if (it is HlsMultivariantPlaylist) master = it }
        }
    }

    private fun wrap(
        parser: ParsingLoadable.Parser<HlsPlaylist>,
        eligible: () -> Boolean,
    ): ParsingLoadable.Parser<HlsPlaylist> = ParsingLoadable.Parser { uri: Uri, input: InputStream ->
        if (!eligible()) return@Parser parser.parse(uri, input)
        val prefix = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (prefix.size() <= MAX_PLAYLIST_BYTES) {
            val count = input.read(chunk)
            if (count < 0) break
            prefix.write(chunk, 0, count)
        }
        val bytes = prefix.toByteArray()
        if (bytes.size > MAX_PLAYLIST_BYTES) {
            return@Parser parser.parse(uri, SequenceInputStream(ByteArrayInputStream(bytes), input))
        }
        val address = runCatching { URI(uri.toString()) }.getOrNull()
        val filtered = address?.let { HlsAdFilter.filter(it, bytes.toString(Charsets.UTF_8), version) }
        if (filtered == null) {
            parser.parse(uri, ByteArrayInputStream(bytes))
        } else {
            parser.parse(uri, filtered.playlist.byteInputStream()).also { onFiltered(filtered.timeline) }
        }
    }

    private fun HlsMultivariantPlaylist.supportsAdFilter(): Boolean =
        (variants.isEmpty() || variants.size == 1) && videos.isEmpty() && audios.isEmpty() &&
            subtitles.isEmpty() && closedCaptions.isEmpty() && sessionKeyDrmInitData.isEmpty()

    private companion object {
        const val MAX_PLAYLIST_BYTES = 512 * 1024
    }
}
