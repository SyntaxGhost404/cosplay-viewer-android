package dev.trinitymoin.cosplay

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

internal const val ANDROID_SERVICE = "https://cosplay-viewer-android.trinitymoin.workers.dev"

// Keep original URLs as cache keys and HLS bases. Every network request,
// including playlist children and byte ranges, goes to the Android Worker.
internal object MediaTransport {
    const val identity = "Cosplay/2.3 (Android; dev.trinitymoin.cosplay.app)"
    private val cdn = Regex("""(?:static\d*\.hentai-cosplay-xxx\.com|(?:static|video)\d*\.videos-uploader\.com)""")
    private fun address(url: HttpUrl): String {
        if (!url.isHttps || url.port != 443 || !cdn.matches(url.host) ||
            url.username.isNotEmpty() || url.password.isNotEmpty()) throw IOException("Unsupported media address")
        val query = url.encodedQuery?.let { "?$it" }.orEmpty()
        return "$ANDROID_SERVICE/v1/${url.host}${url.encodedPath}$query"
    }

    // The external player and the manual copy action need the same route.
    fun external(value: String): String {
        val url = value.toHttpUrlOrNull() ?: return value
        return address(url)
    }

    internal fun routed(request: Request): Request {
        val url = request.url
        val accept = when {
            url.encodedPath.endsWith(".m3u8", true) -> "application/vnd.apple.mpegurl,application/x-mpegURL,*/*"
            url.host.startsWith("static") -> "image/avif,image/webp,image/*,*/*;q=0.8"
            else -> "video/*,audio/*,application/octet-stream,*/*"
        }
        return request.newBuilder().url(address(url))
            .removeHeader("Referer")
            .removeHeader("Authorization").removeHeader("Cookie")
            .header("User-Agent", identity)
            .header("Accept", accept)
            .build()
    }

    val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(24, TimeUnit.SECONDS)
            .followRedirects(false)
            .addInterceptor(Interceptor { chain ->
                val original = chain.request()
                // Report the canonical base to Media3 so relative segments can
                // be resolved before routing. Never retry a failure directly.
                chain.proceed(routed(original)).newBuilder().request(original).build()
            })
            .build()
    }

    @OptIn(UnstableApi::class)
    fun video() = OkHttpDataSource.Factory(client).setUserAgent(identity)
}
