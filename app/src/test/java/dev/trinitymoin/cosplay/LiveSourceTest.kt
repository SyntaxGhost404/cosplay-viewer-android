package dev.trinitymoin.cosplay

import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

// Run explicitly with -PliveSource=true. No media is displayed or saved.
// The device contract additionally checks decoding, playback and downloads.
class LiveSourceTest {
    private val source = SourceApi(OkHttpClient.Builder().followRedirects(false).build())

    private fun read(url: String, limit: Int): ByteArray {
        val request = Request.Builder().url(url).build()
        return MediaTransport.client.newCall(request).execute().use { response ->
            assertEquals(200, response.code)
            val body = requireNotNull(response.body)
            check(!body.source().request(limit.toLong() + 1))
            body.bytes().also { assertTrue(it.isNotEmpty()) }
        }
    }

    @Test fun catalogAndOriginalMediaAreReachable() = runBlocking {
        val feed = source.page(Listing(), 1)
        assertTrue(feed.more)
        assertTrue(feed.cards.isNotEmpty())
        val key = Key(Kind.Album, "alina-becker-seraphine")
        val album = source.detail(key)
        assertEquals(55, album.photos.size)
        assertEquals(LocalDate.of(2026, 12, 18), source.date(key))
        assertTrue(album.photos.none { "/p=" in it })
        val search = source.page(Listing(query = "Seraphine"), 1)
        assertTrue(search.cards.isNotEmpty())
        val videos = source.page(Listing(Order.Videos), 1)
        val card = videos.cards.first { it.key.kind == Kind.Video }
        val video = source.detail(card.key)
        for (url in listOf(feed.cards.firstNotNullOf { it.cover }, album.photos.first(),
            requireNotNull(video.poster ?: card.cover))) {
            imageFile(read(url, 32 * 1024 * 1024))
        }
        val playlist = read(requireNotNull(video.stream), 4 * 1024 * 1024).decodeToString()
        assertTrue(playlist.trimStart().startsWith("#EXTM3U"))
        println("Feed ${feed.cards.size}, search ${search.cards.size}, videos ${videos.cards.size}.")
        println("Verified 55 originals, publication date, cover, photo, video poster and playlist.")
    }
}
