package dev.trinitymoin.cosplay

import android.content.Context
import android.graphics.SurfaceTexture
import android.util.Log
import android.view.Surface
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.imageLoader
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import coil3.network.HttpException
import java.time.LocalDate
import java.io.File
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

// Explicit opt in. Decode into memory and an offscreen surface, without showing
// source media, taking live screenshots or recording any signed address.
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class SourceContractTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val api get() = (context.applicationContext as ViewerApplication).api

    private suspend fun verifyImage(role: String, url: String) {
        assertFalse(url.contains("/p="))
        val req = originalRequest(context, url, retry = true).newBuilder()
            .diskCachePolicy(coil3.request.CachePolicy.DISABLED)
            .memoryCachePolicy(coil3.request.CachePolicy.DISABLED)
            .build()
        when (val result = context.imageLoader.execute(req)) {
            is SuccessResult -> {
                val image = result.image
                assertTrue(image.width > 0 && image.height > 0)
                Log.i("OriginalCheck", "$role ${image.width} x ${image.height} decoded")
            }
            is ErrorResult -> {
                val status = (result.throwable as? HttpException)?.response?.code
                fail("$role failed: ${result.throwable.javaClass.simpleName} ${status ?: ""}")
            }
        }
    }

    private suspend fun verifyStream(stream: String) = withContext(Dispatchers.Main) {
        val frame = CompletableDeferred<Unit>()
        val texture = SurfaceTexture(false)
        val surface = Surface(texture)
        val player = ExoPlayer.Builder(context.applicationContext).build()
        try {
            player.volume = 0f
            player.setVideoSurface(surface)
            player.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    frame.completeExceptionally(AssertionError("Playback code ${error.errorCode}"))
                }
                override fun onRenderedFirstFrame() { frame.complete(Unit) }
            })
            val source = HlsMediaSource.Factory(MediaTransport.video())
                .setPlaylistParserFactory(OriginalStream())
                .createMediaSource(MediaItem.fromUri(stream))
            player.setMediaSource(source)
            player.prepare()
            withTimeout(45_000L) { frame.await() }
            Log.i("OriginalCheck", "HLS first frame ${player.videoSize.width} x ${player.videoSize.height} decoded")
        } finally {
            player.release()
            surface.release()
            texture.release()
        }
    }

    private suspend fun verifyDownloads(album: Key, detail: Detail, video: Key) = withContext(Dispatchers.IO) {
        // The actual CDN files stay in a temporary private directory. Check
        // the ZIP in order, compare page bytes and probe the downloaded video.
        val work = File(context.cacheDir, "liveCheck").apply { mkdirs() }
        try {
            val downloads = OriginalDownloads(NetworkFileSource(api), work)
            val folder = DestinationFolder { name, _, write ->
                val file = File(work, name)
                file.outputStream().buffered().use { write(it) }
                DownloadedFile(file.toURI().toString(), name)
            }
            suspend fun fetch(target: DownloadTarget): File {
                val result = downloads.save(target, folder) {}
                return File(work, result.name)
            }
            val single = fetch(DownloadTarget(album, 1, detail.photos.first()))
            val archive = fetch(DownloadTarget(album))
            var count = 0
            ZipInputStream(archive.inputStream().buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    count++
                    assertEquals(count, entry.name.substringBefore('.').toInt())
                    assertTrue(entry.size > 0)
                    if (count == 1) assertArrayEquals(single.readBytes(), zip.readBytes())
                    zip.closeEntry()
                }
            }
            assertEquals(detail.photos.size, count)
            Log.i("OriginalCheck", "Verified ZIP with $count originals. Single photo matches its ZIP entry.")
            val clip = fetch(DownloadTarget(video))
            val extractor = android.media.MediaExtractor()
            try {
                extractor.setDataSource(clip.path)
                val formats = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
                val track = formats.first { it.getString("mime")?.startsWith("video/") == true }
                assertTrue(clip.length() > 0L)
                Log.i("OriginalCheck", "Saved video ${track.getInteger("width")} x ${track.getInteger("height")} with ${formats.size} tracks.")
            } finally { extractor.release() }
        } finally {
            work.deleteRecursively()
        }
    }

    @Test fun checkCurrentSource() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveContract") == "true")
        runBlocking {
            val page = api.page(Listing(), 1)
            val cover = page.cards.firstNotNullOf { it.cover }
            val key = Key(Kind.Album, "alina-becker-seraphine")
            val detail = api.detail(key)
            val date = api.date(key)
            assertEquals(55, detail.photos.size)
            assertEquals(LocalDate.of(2026, 12, 18), date)
            assertTrue(detail.photos.none { "/p=" in it })
            val videos = api.page(Listing(Order.Videos), 1)
            val video = videos.cards.first { it.key.kind == Kind.Video }
            val playback = api.detail(video.key)
            val search = api.page(Listing(query = "Seraphine"), 1)
            assertTrue(search.cards.isNotEmpty())
            Log.i("OriginalCheck", "Feed, direct album, publication date, videos and search passed")
            verifyImage("Cover", cover)
            verifyImage("Album", detail.photos.first())
            verifyImage("Poster", requireNotNull(playback.poster ?: video.cover))
            verifyStream(requireNotNull(playback.stream))
            verifyDownloads(key, detail, video.key)
        }
    }
}
