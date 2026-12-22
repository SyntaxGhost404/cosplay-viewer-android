package dev.trinitymoin.cosplay

import java.io.IOException
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

class MediaTransportTest {
    @Test fun originalsPreserveUrlsAndRanges() {
        val sites = listOf(
            "https://static17.hentai-cosplay-xxx.com/upload/20260101/1/2/3.webp" to "image/",
            "https://static03.videos-uploader.com/video/2026/1212/ABC/image-0.jpeg" to "image/",
            "https://video17.videos-uploader.com/video/2026/1212/ABC/test.m3u8?sig=abc%2F2" to "application/vnd.apple",
            "https://video17.videos-uploader.com/video/2026/1212/ABC/1.ts" to "video/"
        )
        for ((url, type) in sites) {
            val request = Request.Builder().url(url).header("Range", "bytes=120-256")
                .header("Authorization", "test").header("Cookie", "test=123").build()
            val actual = MediaTransport.headers(request)
            assertEquals(url, actual.url.toString())
            assertNull(actual.header("Authorization"))
            assertNull(actual.header("Cookie"))
            assertEquals(MediaTransport.identity, actual.header("User-Agent"))
            assertEquals("$ORIGIN/", actual.header("Referer"))
            assertTrue(actual.header("Accept")!!.startsWith(type))
            assertEquals("bytes=120-256", actual.header("Range"))
        }
    }
    @Test fun rejectsForeignMediaAndUnsafePlaylistChildren() {
        for (url in listOf(ORIGIN, "https://static15.hentai-cosplay-xxx.com.example.org/",
            "https://video17.videos-uploader.com:8080/", "http://static03.videos-uploader.com",
            "https://user@video17.videos-uploader.com/segment.ts", "http://127.0.0.1/")) {
            val request = Request.Builder().url(url).build()
            assertThrows(IOException::class.java) { MediaTransport.headers(request) }
        }
    }
}
