package dev.trinitymoin.cosplay

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response

internal fun checkResponse(part: Part, response: Response) {
    if (!response.isSuccessful) {
        val code = response.code
        throw DownloadProblem(when (code) {
            403, 410 -> "Access expired or denied (HTTP $code). Reopen the page and retry."
            404 -> "File missing (HTTP 404). Reopen the page and retry."
            429 -> "Too many requests (HTTP 429). Try again later."
            else -> "Download failed (HTTP $code). Try again."
        }, transient = code in setOf(408, 500, 502, 503, 504))
    }
    val length = part.length
    if (length == null) {
        if (response.code != 200 || response.header("Content-Range") != null) incomplete()
    } else {
        val expected = "bytes ${part.start}-${part.start + length - 1}"
        if (response.code != 206 || response.header("Content-Range")?.substringBefore("/") != expected) incomplete()
    }
    if (response.header("Content-Type")?.startsWith("text/html", true) == true) unavailable()
}

@OptIn(UnstableApi::class)
internal class NetworkFileSource(
    private val api: ViewerApi,
    private val client: Call.Factory = MediaTransport.client.newBuilder().followRedirects(false).build()
) : FileSource {
    // Refresh video links when the job runs. A signed playlist can expire
    // between opening the page and getting a network connection.
    override suspend fun detail(key: Key) = api.detail(key, refresh = key.kind == Kind.Video)

    private suspend fun <T> request(part: Part, block: suspend (Response) -> T): T = coroutineScope {
        val builder = Request.Builder().url(part.url)
        part.range?.let { builder.header("Range", it) }
        val call = client.newCall(builder.build())
        val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            call.execute().use {
                checkResponse(part, it)
                block(it)
            }
        } catch (e: DownloadProblem) {
            throw e
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            if (e.message?.contains("ENOSPC") == true) throw e
            throw DownloadProblem("Connection interrupted. Check your network and retry.", transient = true)
        } finally {
            cancellation.cancel()
        }
    }

    override suspend fun fetch(part: Part, output: OutputStream, report: suspend (Float) -> Unit) {
        // Validate every media URL again here, including persisted lightbox selections.
        if (Originals.cover(Kind.Album, part.url) == null) videoAddress(part.url)
        request(part) { response ->
            val body = response.body ?: incomplete()
            val count = part.length ?: body.contentLength()
            body.byteStream().transferOriginal(output, count) { bytes ->
                if (count > 0) report((bytes.toFloat() / count).coerceAtMost(1f))
            }
        }
    }

    private suspend fun playlist(url: String, master: HlsMultivariantPlaylist?) =
        request(Part(videoAddress(url))) { response ->
            val body = response.body ?: unavailable()
            val source = body.source()
            if (source.request(4L * 1024 * 1024)) unavailable()
            val factory = OriginalStream()
            val parser = if (master == null) factory.createPlaylistParser() else factory.createPlaylistParser(master, null)
            try {
                parser.parse(Uri.parse(url), source.inputStream())
            } catch (e: IOException) {
                throw DownloadProblem("Cannot read this video playlist. Reopen the video and retry.")
            }
        }

    override suspend fun video(url: String): SegmentList {
        // The playback parser keeps exactly the highest complete rendition.
        // Resolve every child against its own playlist URL.
        val top = playlist(url, null)
        val media = if (top is HlsMultivariantPlaylist) {
            val best = top.variants.singleOrNull() ?: unavailable()
            if (top.audios.any { it.url != null && it.groupId == best.audioGroupId }) {
                throw DownloadProblem("Separate audio tracks cannot be saved together. Open the original stream.")
            }
            playlist(best.url.toString(), top)
        } else top
        if (media !is HlsMediaPlaylist || !media.hasEndTag || media.segments.isEmpty() ||
            media.trailingParts.isNotEmpty() || media.protectionSchemes != null) unavailable()
        val base = media.baseUri.toHttpUrl()
        fun part(segment: HlsMediaPlaylist.Segment): Part {
            if (segment.hasGapTag || segment.drmInitData != null || segment.fullSegmentEncryptionKeyUri != null) unavailable()
            val path = base.resolve(segment.url) ?: unavailable()
            val size = segment.byteRangeLength.takeUnless { it == C.LENGTH_UNSET.toLong() }
            return Part(videoAddress(path.toString()), if (size == null) 0 else segment.byteRangeOffset, size)
        }
        val first = media.segments.first()
        val header = first.initializationSegment?.let(::part)
        val parts = buildList {
            if (header != null) add(header)
            for (segment in media.segments) {
                if (segment.relativeDiscontinuitySequence != first.relativeDiscontinuitySequence ||
                    segment.initializationSegment?.let(::part) != header) unavailable()
                add(part(segment))
            }
        }
        return SegmentList(parts, if (header != null) fragmentedVideo else transportStream)
    }
}
