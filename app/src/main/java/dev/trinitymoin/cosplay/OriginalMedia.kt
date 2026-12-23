package dev.trinitymoin.cosplay

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.network.HttpException
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.maxBitmapSize
import coil3.size.Precision
import coil3.size.Size
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ViewerApplication : Application(), SingletonImageLoader.Factory {
    // OkHttp requires a single owner for each disk cache directory.
    val api: ViewerApi by lazy { SourceApi(this) }

    internal var fileSource: () -> FileSource = { NetworkFileSource(api) }

    override fun newImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = { MediaTransport.client }))
            if (Build.VERSION.SDK_INT >= 28) add(AnimatedImageDecoder.Factory())
            else add(GifDecoder.Factory())
        }
        .maxBitmapSize(Size.ORIGINAL)
        .build()
}

internal fun originalRequest(context: Context, url: String, retry: Boolean): ImageRequest =
    ImageRequest.Builder(context)
        .data(url)
        .size(Size.ORIGINAL)
        .precision(Precision.EXACT)
        .maxBitmapSize(Size.ORIGINAL)
        .apply {
            // Replace a failed cache entry without changing the URL.
            if (retry) {
                memoryCachePolicy(CachePolicy.WRITE_ONLY)
                diskCachePolicy(CachePolicy.WRITE_ONLY)
            }
        }
        .build()

private fun imageProblem(error: Throwable): String = when (error) {
    is HttpException -> when (val code = error.response.code) {
        403 -> "Image server refused access (HTTP 403)."
        404 -> "Image missing (HTTP 404)."
        else -> "Image unavailable (HTTP $code)."
    }
    is SocketTimeoutException -> "Image request timed out."
    is UnknownHostException -> "Check your connection."
    else -> "Could not open this image."
}

@Composable
fun OriginalMedia(
    url: String?,
    description: String?,
    revision: Int,
    modifier: Modifier = Modifier,
    crop: Boolean = false,
    onRatio: (Float) -> Unit = {}
) {
    val context = LocalContext.current
    var retry by remember(url) { mutableIntStateOf(0) }
    var error by remember(url) { mutableStateOf<String?>(null) }
    var loaded by remember(url) { mutableStateOf(false) }
    var manual by remember(url) { mutableStateOf(false) }
    val latestRatio by rememberUpdatedState(onRatio)

    LaunchedEffect(revision) {
        if (error != null) { error = null; retry++ }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        if (url == null) {
            Glyph(Art.Photo, Subtle, 28.dp)
        } else {
            val request = remember(url, retry, context) { originalRequest(context, url, retry != 0) }
            key(retry) {
                AsyncImage(
                    model = request,
                    contentDescription = description,
                    contentScale = if (crop) ContentScale.Crop else ContentScale.Fit,
                    filterQuality = FilterQuality.High,
                    modifier = Modifier.fillMaxSize(),
                    onSuccess = { state ->
                        val image = state.result.image
                        if (image.width > 0 && image.height > 0) latestRatio(image.width.toFloat() / image.height)
                        loaded = true
                        error = null
                    },
                    onError = { error = imageProblem(it.result.throwable) }
                )
            }
            when {
                error != null && crop -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val status = error?.substringAfter("(HTTP ", "")?.substringBefore(")")?.toIntOrNull()
                    Tool(Art.Retry, "Retry cover. $error", plate = Raised) { error = null; retry++ }
                    Text(if (status != null) "HTTP $status" else "Retry cover", color = Subtle, fontSize = 12.sp)
                }
                error != null -> Column(Modifier.background(Paper, Smooth(17.dp)).padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(error.orEmpty(), color = Ink, fontSize = 13.sp, lineHeight = 17.sp)
                    Row {
                        Tool(Art.Retry, "Retry image") { error = null; retry++ }
                        Tool(Art.External, "Open original") { if (!context.openOriginal(url)) manual = true }
                    }
                }
                !loaded && !crop -> LoadingLine(Modifier.widthIn(max = 92.dp))
            }
            if (manual) ManualLink(MediaTransport.external(url)) { manual = false }
        }
    }
}
