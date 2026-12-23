package dev.trinitymoin.cosplay

import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.ui.compose.PlayerSurface
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.HttpDataSource
import androidx.compose.ui.text.font.FontWeight
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.hls.HlsMediaSource
import java.util.Locale
import kotlinx.coroutines.delay

@OptIn(UnstableApi::class)
@Composable
internal fun VideoScreen(
    media: Detail, revision: Int, full: Boolean,
    expand: (Boolean) -> Unit, retry: () -> Unit,
    sources: DataSource.Factory = remember { MediaTransport.video() },
    subtitle: String = "Video"
) {
    val url = media.stream ?: return
    val context = LocalContext.current
    val view = LocalView.current
    var position by rememberSaveable { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var resume by rememberSaveable { mutableStateOf(false) }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var playRequested by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var frame by remember { mutableStateOf(false) }
    var dimensions by remember { mutableStateOf("") }
    var ratio by remember { mutableFloatStateOf(16f / 9f) }
    var problem by remember { mutableStateOf<String?>(null) }
    var controls by remember { mutableStateOf(true) }
    var manual by remember { mutableStateOf(false) }
    var more by rememberSaveable { mutableStateOf(false) }
    var copy by remember { mutableStateOf<Boolean?>(null) }
    var activity by remember { mutableIntStateOf(0) }
    val latestExpand by rememberUpdatedState(expand)
    BackHandler(enabled = full) { expand(false) }

    LifecycleStartEffect(url) {
        frame = false
        buffering = true
        problem = null
        playRequested = resume
        val engine = runCatching {
            // Retry a compatible decoder for the same selected stream if the first
            // codec cannot initialize. The emulator's Goldfish codec can report a
            // rendered frame while sending black pixels to the display surface.
            val renderers = DefaultRenderersFactory(context.applicationContext)
                .setEnableDecoderFallback(true)
                .setMediaCodecSelector { mime, secure, tunneling ->
                    val codecs = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
                    if (mime == MimeTypes.VIDEO_H264) codecs.sortedBy { it.name.startsWith("c2.goldfish.") }
                    else codecs
                }
            ExoPlayer.Builder(context.applicationContext, renderers)
                .setAudioAttributes(AudioAttributes.DEFAULT, true)
                .setHandleAudioBecomingNoisy(true)
                .build()
        }.getOrNull()
        if (engine == null) problem = "Cannot start the video decoder."
        else {
            player = engine
            engine.trackSelectionParameters = engine.trackSelectionParameters.buildUpon()
                .clearVideoSizeConstraints().clearViewportSizeConstraints()
                .setForceHighestSupportedBitrate(true).build()
            engine.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    val reason = generateSequence<Throwable>(error) { it.cause }.take(6)
                        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
                    problem = when (reason?.responseCode) {
                        403, 410 -> "Access expired or denied. Refresh the stream (HTTP ${reason.responseCode})."
                        404 -> "Stream missing. Retry for a new link (HTTP 404)."
                        null -> "Retry or open the original stream (code ${error.errorCode})."
                        else -> "Retry the stream (HTTP ${reason.responseCode})."
                    }
                    controls = true
                    latestExpand(false)
                }
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    playRequested = playWhenReady && engine.playbackState != Player.STATE_ENDED
                }
                override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.width > 0 && videoSize.height > 0) {
                        ratio = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                        dimensions = "${videoSize.width} by ${videoSize.height}"
                    }
                }
                override fun onRenderedFirstFrame() { frame = true }
                override fun onPlaybackStateChanged(playbackState: Int) {
                    buffering = playbackState == Player.STATE_BUFFERING
                    playRequested = engine.playWhenReady && playbackState != Player.STATE_ENDED
                    duration = engine.duration.coerceAtLeast(0)
                    if (playbackState == Player.STATE_ENDED) {
                        controls = true
                        position = duration
                    }
                }
            })
            val source = HlsMediaSource.Factory(sources)
                .setPlaylistParserFactory(OriginalStream())
                .createMediaSource(MediaItem.fromUri(url))
            engine.setMediaSource(source, position)
            engine.playWhenReady = resume
            engine.prepare()
        }
        onStopOrDispose {
            if (engine != null) {
                position = engine.currentPosition.coerceAtLeast(0)
                resume = engine.playWhenReady && engine.playbackState != Player.STATE_ENDED
                engine.clearVideoSurface()
                engine.release()
            }
            player = null
            playing = false
        }
    }

    DisposableEffect(view, playing) {
        val previous = view.keepScreenOn
        if (playing) view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }
    LaunchedEffect(player, playing) {
        while (playing) {
            position = player?.currentPosition?.coerceAtLeast(0) ?: position
            delay(300)
        }
    }
    LaunchedEffect(playing, controls, activity) {
        if (playing && controls) { delay(3400); controls = false }
    }
    LaunchedEffect(copy) { if (copy != null) { delay(1500); copy = null } }
    LaunchedEffect(buffering, player) {
        if (buffering && player != null) {
            delay(25000)
            if (buffering) {
                player?.stop()
                problem = "Video request timed out."
                latestExpand(false)
            }
        }
    }
    fun seek(value: Long) {
        if (duration <= 0) return
        position = value.coerceIn(0, duration)
        player?.seekTo(position)
        activity++
    }
    fun toggle() {
        val active = player ?: return
        when {
            active.playbackState == Player.STATE_ENDED -> { seek(0); active.play() }
            active.playWhenReady -> active.pause()
            else -> active.play()
        }
        activity++
    }
    val onTap by rememberUpdatedState({ controls = !controls; activity += 1 })
    val onJump by rememberUpdatedState({ forward: Boolean ->
        seek(position + if (forward) 10000L else -10000L)
        controls = true
    })
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val landscape = !full && maxWidth >= 565.dp && maxWidth > maxHeight * 1.25f
        val width = if (landscape) maxWidth * .65f else minOf(maxWidth - 20.dp, 880.dp)
        val height = if (landscape) maxHeight - 12.dp
            else minOf(maxHeight * .66f, maxOf(180.dp, width / ratio.coerceIn(.56f, 2.25f)))
        val viewport = if (full) Modifier.fillMaxSize()
            else Modifier.align(if (landscape) Alignment.TopStart else Alignment.TopCenter)
                .padding(start = if (landscape) 10.dp else 0.dp)
                .size(width.coerceAtLeast(1.dp), height.coerceAtLeast(1.dp)).clip(Smooth(20.dp))
        MediaCanvas {
            Box(viewport.background(Black)
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { onTap() }, onDoubleTap = { onJump(it.x >= size.width / 2f) })
                }, contentAlignment = Alignment.Center) {
                val active = player
                if (active != null && problem == null) {
                    key(active) {
                        PlayerSurface(
                            player = active,
                            modifier = Modifier.aspectRatio(ratio).semantics {
                                contentDescription = "Video"
                                if (frame) stateDescription = dimensions
                            }
                        )
                    }
                }
                if ((!frame || problem != null) && media.poster != null) {
                    OriginalMedia(media.poster, "Video poster", revision, Modifier.fillMaxSize())
                }
                if (problem == null && (controls || !playing)) {
                    Box(Modifier.fillMaxSize().background(Black.copy(alpha = .32f)))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Tool(Art.Rewind, "Back 10 seconds", plate = Black.copy(alpha = .48f), enabled = duration > 0) { seek(position - 10000L) }
                        Tool(if (playRequested) Art.Pause else Art.Play, if (playRequested) "Pause" else "Play",
                            tint = OnMint, plate = Mint, enabled = active != null, action = ::toggle)
                        Tool(Art.Forward, "Forward 10 seconds", plate = Black.copy(alpha = .48f), enabled = duration > 0) { seek(position + 10000L) }
                    }
                    Row(Modifier.align(Alignment.BottomCenter).then(
                        if (full) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier
                    ).fillMaxWidth().background(Black.copy(alpha = .76f)).padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(timeLabel(position), color = Ink, fontSize = 12.sp)
                        SeekBar(position, duration, Modifier.weight(1f), ::seek)
                        Text(timeLabel(duration), color = Ink, fontSize = 12.sp)
                        Spacer(Modifier.width(6.dp))
                        Tool(if (full) Art.Collapse else Art.Expand, if (full) "Exit full screen" else "Full screen") {
                            expand(!full)
                            activity++
                        }
                    }
                }
                if (buffering && problem == null) LoadingLine(Modifier.align(Alignment.BottomCenter))
            }
        }
        if (!full) {
            val space = if (landscape) Modifier.align(Alignment.CenterEnd)
                .width((maxWidth - width - 10.dp).coerceAtLeast(1.dp)).fillMaxHeight()
                else Modifier.align(Alignment.TopCenter).padding(top = height + 8.dp)
                    .widthIn(max = 880.dp).fillMaxSize()
            Column(space.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (problem != null) Notice("Cannot play video", problem, retry = retry)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    DetailTitle(media.title.ifBlank { "Video" }, subtitle, Modifier.weight(1f))
                    Tool(Art.More, "Stream options", plate = Panel) { more = true }
                }
                if (frame && dimensions.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Glyph(Art.Film, Mint, 18.dp)
                        Text(dimensions.replace(" by ", " × "), color = Mint, fontSize = 14.sp,
                            fontFamily = DisplayFace, fontWeight = FontWeight.ExtraBold)
                    }
                }
                if (problem != null) Action("Open original stream", Modifier.fillMaxWidth(), Art.External) {
                    if (!context.openOriginal(url)) manual = true
                }
            }
        }
    }
    if (more) {
        Sheet("Stream options", { more = false }) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Action("Open original stream", Modifier.fillMaxWidth(), Art.External) {
                    more = false
                    if (!context.openOriginal(url)) manual = true
                }
                Action(if (copy == true) "Link copied" else "Copy stream link", Modifier.fillMaxWidth(),
                    if (copy == true) Art.Check else Art.Copy) {
                    copy = context.copyLink(MediaTransport.external(url))
                    if (copy == false) { more = false; manual = true }
                }
            }
        }
    }
    if (manual) ManualLink(MediaTransport.external(url)) { manual = false }
}

internal fun timeLabel(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return if (seconds < 3600) String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
    else String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
}

@Composable
private fun SeekBar(position: Long, duration: Long, modifier: Modifier, seek: (Long) -> Unit) {
    var preview by remember { mutableStateOf<Float?>(null) }
    val ratio = preview ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val latest by rememberUpdatedState(seek)
    val track = Rule
    val progress = Mint
    val thumb = Ink
    Canvas(modifier.padding(horizontal = 12.dp).height(48.dp).semantics {
        contentDescription = "Video position"
        progressBarRangeInfo = ProgressBarRangeInfo(ratio, 0f..1f)
        setProgress { latest((it.coerceIn(0f, 1f) * duration).toLong()); duration > 0 }
    }.pointerInput(duration) {
        if (duration <= 0) return@pointerInput
        try {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                preview = (down.position.x / size.width).coerceIn(0f, 1f)
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    preview = (change.position.x / size.width).coerceIn(0f, 1f)
                    change.consume()
                    if (!change.pressed) break
                }
                preview?.let { latest((it * duration).toLong()) }
                preview = null
            }
        } finally { preview = null }
    }) {
        val bar = 4.dp.toPx()
        val at = Offset(0f, center.y - bar / 2f)
        drawRoundRect(track, at, Size(size.width, bar), CornerRadius(bar / 2))
        drawRoundRect(progress, at, Size(size.width * ratio, bar), CornerRadius(bar / 2))
        val half = 4.dp.toPx()
        drawRoundRect(thumb, Offset((size.width - 2 * half) * ratio, center.y - half * 2),
            Size(half * 2, half * 4), CornerRadius(2.dp.toPx()))
    }
}
