package dev.trinitymoin.cosplay

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okhttp3.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadTest {
    @get:Rule val scratch = TemporaryFolder()
    private val album = Key(Kind.Album, "silver-fox")
    private val video = Key(Kind.Video, "silver-film")
    private val root = "https://static17.hentai-cosplay-xxx.com/upload/20261218/1/2/"
    private val url = "https://video17.videos-uploader.com/video/2026/1218/abc/"
    private val images = listOf(
        "RIFF0000WEBPdata".toByteArray(), byteArrayOf(-1, -40, -1, 1, 2, -1, -39),
        "GIF89a0123456789".toByteArray()
    )
    private val shots = images.indices.map { "$root$it.jpg" }
    private val segments = List(4) { n -> ByteArray(188 * 10) { if (it % 188 == 0) 0x47 else n.toByte() } }
    private val requests = mutableListOf<String>()
    private val steps = mutableListOf<Float>()
    private var problem: (() -> Unit)? = null
    private val source = object : FileSource {
        override suspend fun detail(key: Key) =
            if (key == album) Detail("Album", shots) else Detail("Video", stream = url + "original.m3u8")
        override suspend fun video(url: String) =
            SegmentList(segments.indices.map { Part("$it.ts") }, transportStream)
        override suspend fun fetch(part: Part, output: OutputStream, report: suspend (Float) -> Unit) {
            requests += part.url
            if (part.url == shots[1]) problem?.invoke()
            val bytes = if (part.url in shots) images[shots.indexOf(part.url)] else segments[part.url.substringBefore('.').toInt()]
            output.write(bytes)
            report(1f)
        }
    }
    private var saved: ByteArray? = null
    private var type: String? = null
    private val folder = DestinationFolder { name, mime, block ->
        val out = ByteArrayOutputStream()
        block(out)
        saved = out.toByteArray()
        type = mime
        DownloadedFile("content://downloads/1", name)
    }
    private suspend fun save(target: DownloadTarget) =
        OriginalDownloads(source, scratch.root).save(target, folder) { steps += it }

    @Test fun packageContainsEveryOriginalInReadingOrder() = runTest {
        val file = save(DownloadTarget(album))
        assertEquals("silver-fox.zip", file.name)
        assertEquals("application/zip", type)
        assertEquals(shots, requests)
        ZipInputStream(saved!!.inputStream()).use { zip ->
            for ((i, name) in listOf("001.webp", "002.jpg", "003.gif").withIndex()) {
                val entry = zip.nextEntry
                assertEquals(name, entry.name)
                assertEquals(ZipEntry.STORED, entry.method)
                assertArrayEquals(images[i], zip.readBytes())
            }
            assertNull(zip.nextEntry)
        }
        assertTrue(steps.zipWithNext().all { (a, b) -> a <= b })
        assertEquals(1f, steps.last())
        assertTrue(scratch.root.listFiles()!!.isEmpty())
    }

    @Test fun singlePhotoUsesTheChosenOriginalOnly() = runTest {
        val target = DownloadTarget(album, 12, shots.first())
        assertNotEquals(target.id, DownloadTarget(album).id)
        assertNotEquals(target.id, DownloadTarget(album, 1, shots.first()).id)
        assertEquals("silver-fox_012.webp", save(target).name)
        assertEquals("image/webp", type)
        assertEquals(listOf(shots.first()), requests)
        assertArrayEquals(images.first(), saved)
    }

    @Test fun segmentOrderIsExactAndAudioIsUntouched() = runTest {
        assertEquals("silver-film.ts", save(DownloadTarget(video)).name)
        assertEquals("video/mp2t", type)
        assertArrayEquals(segments.reduce { a, b -> a + b }, saved)
    }

    @Test fun interruptedItemRetriesInPlace() = runTest {
        problem = { problem = null; incomplete() }
        save(DownloadTarget(album))
        assertEquals(listOf(shots[0], shots[1], shots[1], shots[2]), requests)
        assertNotNull(saved)
    }

    @Test fun missingMediaAbortsTheWholePackage() = runTest {
        problem = { unavailable() }
        val error = runCatching { save(DownloadTarget(album)) }.exceptionOrNull()
        assertTrue(error is DownloadProblem)
        assertNull(saved)
        assertEquals(shots.take(2), requests)
        assertTrue(scratch.root.listFiles()!!.isEmpty())
    }

    @Test fun cancellationDoesNotPublishOrRetry() = runTest {
        problem = { throw CancellationException() }
        assertTrue(runCatching { save(DownloadTarget(album)) }.exceptionOrNull() is CancellationException)
        assertNull(saved)
        assertEquals(2, requests.size)
        assertTrue(scratch.root.listFiles()!!.isEmpty())
    }

    @Test fun truncatedBodiesAndHtmlAreRejected() = runTest {
        assertTrue(runCatching {
            images.first().inputStream().transferOriginal(ByteArrayOutputStream(), 50)
        }.exceptionOrNull() is DownloadProblem)
        assertThrows(DownloadProblem::class.java) { imageFile("<html>denied".toByteArray()) }
    }

    @Test fun onlyExpectedOriginsAndExactRangesAreAccepted() {
        val part = Part(url + "video.ts?query=value", 32, 188)
        assertEquals("bytes=32-219", part.range)
        assertEquals(part.url, videoAddress(part.url))
        for (bad in listOf("http://example.org/x.ts", "file:///data/file.ts", url + "../x.ts",
            url + "video.txt", url.replace(".com/", ".com.evil.invalid/") + "v.ts")) {
            assertThrows(DownloadProblem::class.java) { videoAddress(bad) }
        }
        fun response(code: Int, range: String) = Response.Builder().code(code).message("Test")
            .protocol(Protocol.HTTP_1_1).request(Request.Builder().url(part.url).build())
            .header("Content-Range", range).build()
        checkResponse(part, response(206, "bytes 32-219/376"))
        assertThrows(DownloadProblem::class.java) { checkResponse(part, response(206, "bytes 0-187/376")) }
        assertThrows(DownloadProblem::class.java) { checkResponse(part, response(200, "")) }
        assertThrows(DownloadProblem::class.java) { checkResponse(Part(part.url), response(206, "bytes 0-187/376")) }
    }
}
