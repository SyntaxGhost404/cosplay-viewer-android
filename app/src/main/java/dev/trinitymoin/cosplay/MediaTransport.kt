package dev.trinitymoin.cosplay

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

// Coil, Media3 and downloads share a direct HTTPS client. Playlist references
// resolve against their original URLs, including signed queries and ranges.
internal object MediaTransport {
    const val identity = "Cosplay/2.2 (Android; dev.trinitymoin.cosplay.app)"
    private val cdn = Regex("""(?:static\d*\.hentai-cosplay-xxx\.com|(?:static|video)\d*\.videos-uploader\.com)""")
    internal fun headers(request: Request): Request {
        val url = request.url
        if (!url.isHttps || url.port != 443 || !cdn.matches(url.host) ||
            url.username.isNotEmpty() || url.password.isNotEmpty()) throw IOException("Unsupported media address")
        val accept = when {
            url.encodedPath.endsWith(".m3u8", true) -> "application/vnd.apple.mpegurl,application/x-mpegURL,*/*"
            url.host.startsWith("static") -> "image/avif,image/webp,image/*,*/*;q=0.8"
            else -> "video/*,audio/*,application/octet-stream,*/*"
        }
        return request.newBuilder()
            .removeHeader("Authorization").removeHeader("Cookie")
            .header("User-Agent", identity)
            .header("Referer", "$ORIGIN/")
            .header("Accept", accept)
            .build()
    }

    val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(24, TimeUnit.SECONDS)
            .followRedirects(false)
            .addInterceptor(Interceptor { chain -> chain.proceed(headers(chain.request())) })
            .build()
    }

    @OptIn(UnstableApi::class)
    fun video() = OkHttpDataSource.Factory(client).setUserAgent(identity)
}
