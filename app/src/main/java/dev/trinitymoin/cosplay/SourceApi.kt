package dev.trinitymoin.cosplay

import android.content.Context
import java.io.IOException
import java.net.URLEncoder
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal const val CATALOG_SERVICE = "$ANDROID_SERVICE/v2/pages"
internal const val MAX_PAGE = 5000
private const val MAX_HTML_BYTES = 8L * 1024 * 1024

private val Order.path get() = when (this) {
    Order.Recent -> "search"
    Order.Popular -> "ranking"
    Order.Downloads -> "ranking-download"
    Order.Likes -> "ranking-like"
    Order.Bookmarks -> "ranking-bookmark"
    Order.RecentPopular -> "recently"
    Order.RecentDownloads -> "recently-download"
    Order.RecentLikes -> "recently-like"
    Order.RecentBookmarks -> "recently-bookmark"
    Order.Videos -> "search-video"
    Order.PopularVideos -> "ranking-video"
}

internal fun endpoint(listing: Listing, page: Int): HttpUrl {
    require(page in 1..MAX_PAGE)
    val path = "$ORIGIN/".toHttpUrl().newBuilder()
    if (listing.query.isNotBlank()) {
        val term = queryText(listing.query)
        if (term.isBlank() || term == "." || term == "..") throw Failure("bad_query")
        // The search form uses plus for a space. A literal plus remains %2B.
        path.addPathSegment("search").addPathSegment("keyword")
            .addEncodedPathSegment(URLEncoder.encode(term, "UTF-8"))
    } else {
        path.addPathSegment(listing.order.path)
        if (listing.order.ranged && listing.period != Period.All) {
            path.addPathSegment("type").addPathSegment(listing.period.code)
        }
    }
    if (page > 1) path.addPathSegment("page").addPathSegment(page.toString())
    return path.addPathSegment("").build()
}

internal class SourceApi(client: OkHttpClient) : ViewerApi {
    private val client = client.newBuilder().followRedirects(false).build()
    constructor(context: Context) : this(OkHttpClient.Builder()
        .cache(Cache(context.cacheDir.resolve("source"), 12L * 1024 * 1024))
        .connectTimeout(9, TimeUnit.SECONDS)
        .readTimeout(18, TimeUnit.SECONDS)
        .callTimeout(22, TimeUnit.SECONDS)
        .build())

    override suspend fun page(listing: Listing, number: Int, refresh: Boolean) = withContext(Dispatchers.Default) {
        val html = try {
            read(endpoint(listing, number), refresh)
        } catch (error: Failure) {
            if (error.code != "not_found") throw error
            if (number > 1) return@withContext Page(emptyList(), false, false)
            throw Failure(if (listing.query.isNotBlank()) "refused" else "missing", error.status)
        }
        SourceHtml.page(html, number)
    }

    override suspend fun detail(key: Key, refresh: Boolean) = withContext(Dispatchers.Default) {
        SourceHtml.detail(key, read(key.detailUrl.toHttpUrl(), refresh))
    }

    override suspend fun date(key: Key, refresh: Boolean): LocalDate = withContext(Dispatchers.Default) {
        require(key.kind == Kind.Album)
        SourceHtml.date(key, read(key.link.toHttpUrl(), refresh))
    }

    private suspend fun read(start: HttpUrl, refresh: Boolean): String {
        var url = start
        repeat(4) {
            val result = fetch(url, refresh)
            result.html?.let { return it }
            val next = result.location?.let(url::resolve) ?: throw Failure("moved")
            if (!next.isHttps || next.host != SOURCE_HOST || next.port != 443 ||
                next.username.isNotEmpty() || next.password.isNotEmpty()) throw Failure("moved")
            url = next
        }
        throw Failure("moved")
    }

    private data class Result(val html: String? = null, val location: String? = null)

    private suspend fun fetch(url: HttpUrl, refresh: Boolean): Result = suspendCancellableCoroutine { result ->
        // The source address is only a parser identifier. The Worker owns
        // upstream connections, even during refreshes and redirects.
        val request = Request.Builder().url(CATALOG_SERVICE + url.encodedPath)
            .header("User-Agent", MediaTransport.identity)
            .header("Accept", "text/html,application/xhtml+xml")
            .header("Accept-Language", "en-US,en;q=0.8")
            .apply { if (refresh) cacheControl(CacheControl.FORCE_NETWORK) }
            .build()
        val call = client.newCall(request)
        result.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = result.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) {
                try {
                    val data = response.use { it.readPage() }
                    result.resume(data)
                } catch (e: IOException) {
                    result.resumeWithException(e)
                }
            }
        })
    }

    private fun Response.readPage(): Result {
        when {
            isRedirect -> return Result(location = header("Location"))
            code == 403 || code == 401 -> throw Failure("blocked", code)
            code == 429 -> throw Failure("busy", code)
            code == 404 || code == 410 -> throw Failure("not_found", code)
            !isSuccessful -> throw Failure("upstream", code)
        }
        val content = body ?: throw Failure("unreadable")
        val type = content.contentType()?.subtype
        if (type != null && type != "html" && type != "xhtml+xml") throw Failure("unreadable")
        // Bound decompressed data too, including responses without a length.
        if (content.contentLength() > MAX_HTML_BYTES || content.source().request(MAX_HTML_BYTES + 1)) {
            throw Failure("unreadable")
        }
        return Result(html = content.string())
    }
}
