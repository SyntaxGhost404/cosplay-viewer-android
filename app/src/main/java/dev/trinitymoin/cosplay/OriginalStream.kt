package dev.trinitymoin.cosplay

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.upstream.ParsingLoadable
import java.io.IOException

internal data class Rendition(
    val width: Int, val height: Int, val bitrate: Int, val fps: Float, val preview: Boolean = false
) {
    val pixels get() = when {
        height <= 0 -> 0L
        width <= 0 -> height.toLong() * height * 16 / 9
        else -> width.toLong() * height
    }
}

internal fun highest(options: List<Rendition>): Int? = options.indices.filterNot { options[it].preview }
    .maxWithOrNull(compareBy<Int> { options[it].pixels }.thenBy { options[it].bitrate }.thenBy { options[it].fps })

// Limit variants before the first segment. Bandwidth, viewport and failed
// segments must never cause a switch to a smaller or lower bitrate file.
@OptIn(UnstableApi::class)
internal class OriginalStream : HlsPlaylistParserFactory {
    private val standard = DefaultHlsPlaylistParserFactory()
    override fun createPlaylistParser(): ParsingLoadable.Parser<HlsPlaylist> = select(standard.createPlaylistParser())

    override fun createPlaylistParser(
        multivariantPlaylist: HlsMultivariantPlaylist,
        previousMediaPlaylist: HlsMediaPlaylist?
    ) = select(standard.createPlaylistParser(multivariantPlaylist, previousMediaPlaylist))

    private fun select(parser: ParsingLoadable.Parser<HlsPlaylist>) =
        ParsingLoadable.Parser<HlsPlaylist> { uri, input ->
            val master = parser.parse(uri, input)
            if (master !is HlsMultivariantPlaylist || master.variants.isEmpty()) return@Parser master
            val index = highest(master.variants.map { variant ->
                with(variant.format) {
                    Rendition(width, height, maxOf(peakBitrate, averageBitrate), frameRate,
                        (roleFlags and C.ROLE_FLAG_TRICK_PLAY) != 0)
                }
            }) ?: throw IOException("No complete video in playlist")
            HlsMultivariantPlaylist(
                master.baseUri, master.tags, listOf(master.variants[index]), master.videos, master.audios,
                master.subtitles, master.closedCaptions, master.muxedAudioFormat, master.muxedCaptionFormats,
                master.hasIndependentSegments, master.variableDefinitions, master.sessionKeyDrmInitData,
                master.contentSteeringInfo
            )
        }
}
