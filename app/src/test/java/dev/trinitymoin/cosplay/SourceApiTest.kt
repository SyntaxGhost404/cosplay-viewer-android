package dev.trinitymoin.cosplay

import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class SourceApiTest {
    private val album = Key(Kind.Album, "test")
    private val photo = "https://static4.hentai-cosplay-xxx.com/upload/20260101/10/11/2.webp"
    private val requests = mutableListOf<Request>()

    private fun api(reply: (Request) -> Response) = SourceApi(
        OkHttpClient.Builder().followRedirects(false).addInterceptor { chain ->
            requests.add(chain.request())
            reply(chain.request())
        }.build()
    )

    private fun Request.reply(code: Int = 200, html: String = "", location: String? = null,
                              mime: String = "text/html") = Response.Builder()
        .request(this).protocol(Protocol.HTTP_1_1).code(code).message("Test response")
        .apply { if (location != null) header("Location", location) }
        .body(html.toResponseBody(mime.toMediaType())).build()

    @Test fun albumAndDateUseSeparateDocumentsAndRefreshHonorsCacheControls() = runBlocking {
        val source = api {
            when (it.url.toString()) {
                "$CATALOG_SERVICE/story/test/" -> it.reply(html = "<amp-story><amp-img src='$photo'></amp-img></amp-story>")
                "$CATALOG_SERVICE/image/test/" -> it.reply(html = """
                    <script type="application/ld+json">
                    {"@type":"BlogPosting","url":"${album.link}","datePublished":"2026-01-02T01:02:03Z"}
                    </script>
                """)
                else -> it.reply(404)
            }
        }
        assertEquals(listOf(photo), source.detail(album).photos)
        assertEquals(LocalDate.of(2026, 1, 2), source.date(album, refresh = true))
        assertEquals(2, requests.size)
        assertTrue(requests.all { it.url.toString().startsWith("$ANDROID_SERVICE/v2/pages/") })
        assertFalse(requests.first().cacheControl.noCache)
        assertTrue(requests.last().cacheControl.noCache)
        assertEquals(MediaTransport.identity, requests.first().header("User-Agent"))
    }

    private fun failure(block: suspend () -> Unit) = assertThrows(Failure::class.java) { runBlocking { block() } }

    @Test fun unavailableListsDoNotEndlesslyPaginate() {
        val source = api { it.reply(404) }
        assertEquals("missing", failure { source.page(Listing(), 1) }.code)
        assertEquals("refused", failure { source.page(Listing(query = "unknown"), 1) }.code)
        assertEquals("not_found", failure { source.detail(album) }.code)
        assertEquals(Page(emptyList(), false, false), runBlocking { source.page(Listing(), 2) })
    }

    @Test fun denialRateLimitsAndOutagesRemainDistinct() {
        for ((status, code) in listOf(403 to "blocked", 429 to "busy", 503 to "upstream")) {
            val error = failure { api { it.reply(status) }.page(Listing(), 1) }
            assertEquals(code, error.code)
            assertEquals(status, error.status)
        }
        assertEquals(3, requests.size)
    }

    @Test fun sameOriginRedirectsAreBoundedAndHostChangesFail() {
        val source = api {
            if (it.url.toString() == "$CATALOG_SERVICE/story/test/") it.reply(302, location = "/story/new/")
            else it.reply(html = "<amp-story><amp-img src='$photo'></amp-img></amp-story>")
        }
        assertEquals(listOf(photo), runBlocking { source.detail(album).photos })
        assertEquals(2, requests.size)
        for (location in listOf("//other.example/", "http://$SOURCE_HOST/", "https://name@$SOURCE_HOST/",
            "https://$SOURCE_HOST:8443/", "https://$SOURCE_HOST.evil.org/")) {
            requests.clear()
            val redirected = api { it.reply(302, location = location) }
            assertEquals("moved", failure { redirected.detail(album) }.code)
            assertEquals(1, requests.size)
        }
        requests.clear()
        val loop = api { it.reply(301, location = album.detailUrl) }
        assertEquals("moved", failure { loop.detail(album) }.code)
        assertEquals(4, requests.size)
    }

    @Test fun wrongContentAndOversizedHtmlAreRejected() {
        val story = "<amp-story><amp-img src='$photo'></amp-img></amp-story>"
        val image = api { it.reply(html = story, mime = "image/png") }
        assertEquals("unreadable", failure { image.detail(album) }.code)
        val huge = api { it.reply(html = story + " ".repeat(8 * 1024 * 1024)) }
        assertEquals("unreadable", failure { huge.detail(album) }.code)
    }
}
