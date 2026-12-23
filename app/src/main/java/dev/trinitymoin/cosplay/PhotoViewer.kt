package dev.trinitymoin.cosplay

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.launch

internal fun boundPan(point: Offset, scale: Float, size: IntSize, aspect: Float): Offset {
    if (scale <= 1f || aspect <= 0f) return Offset.Zero
    val width = min(size.width.toFloat(), size.height * aspect)
    val height = min(size.height.toFloat(), size.width / aspect)
    val x = max(0f, (width * scale - size.width) / 2f)
    val y = max(0f, (height * scale - size.height) / 2f)
    return Offset(if (x == 0f) 0f else point.x.coerceIn(-x, x), if (y == 0f) 0f else point.y.coerceIn(-y, y))
}

@Composable
fun PhotoViewer(album: Key, photos: List<String>, index: Int, revision: Int, onPage: (Int) -> Unit, close: () -> Unit) {
    val pager = rememberPagerState(initialPage = index, pageCount = { photos.size })
    val scope = rememberCoroutineScope()
    val latestPage by rememberUpdatedState(onPage)
    var controls by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    val motion by animateFloatAsState(drag, if (drag == 0f) spring(stiffness = 520f) else snap(), label = "Dismiss")
    val context = androidx.compose.ui.platform.LocalContext.current
    var manual by remember { mutableStateOf<String?>(null) }
    BackHandler { close() }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { page -> latestPage(page) }
    }
    Box(Modifier.fillMaxSize().background(Black.copy(alpha = (1f - abs(motion) / 1400f).coerceIn(.4f, 1f)))
        .semantics { paneTitle = "Photo viewer"; isTraversalGroup = true }) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize().graphicsLayer { translationY = motion },
            pageSpacing = 10.dp, userScrollEnabled = !zoomed, key = { photos[it] }
        ) { page ->
            ZoomPhoto(
                photos[page], "Photo ${page + 1} of ${photos.size}", revision,
                current = pager.currentPage == page,
                zoom = { zoomed = it }, toggle = { controls = !controls },
                dismiss = close, move = { drag = it }
            )
        }
        AnimatedVisibility(controls && drag == 0f, Modifier.align(Alignment.TopCenter), fadeIn(), fadeOut()) {
            Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(
                WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(10.dp),
                horizontalArrangement = Arrangement.SpaceBetween) {
                Tool(Art.Close, "Close photo", plate = Panel.copy(alpha = .85f), action = close)
                Spacer(Modifier.weight(1f))
                val selected = pager.currentPage
                DownloadButton(DownloadTarget(album, selected + 1, photos[selected]),
                    enabled = !pager.isScrollInProgress, plate = Panel.copy(alpha = .85f))
                Tool(Art.External, "Open original", plate = Panel.copy(alpha = .85f)) {
                    val url = photos[pager.currentPage]
                    if (!context.openOriginal(url)) manual = MediaTransport.external(url)
                }
            }
        }
        AnimatedVisibility(controls && drag == 0f, Modifier.align(Alignment.BottomCenter), fadeIn(), fadeOut()) {
            Row(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                .padding(bottom = 15.dp).background(Paper, Smooth(19.dp)).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Tool(Art.Back, "Previous photo", enabled = pager.currentPage > 0) {
                    if (pager.currentPage > 0) scope.launch { pager.animateScrollToPage(pager.currentPage - 1) }
                }
                Text("${pager.currentPage + 1} / ${photos.size}", Modifier.padding(horizontal = 18.dp),
                    color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Tool(Art.Next, "Next photo", enabled = pager.currentPage < photos.lastIndex) {
                    if (pager.currentPage < photos.lastIndex) scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                }
            }
        }
        manual?.let { ManualLink(it) { manual = null } }
    }
}

@Composable
private fun ZoomPhoto(
    url: String, label: String, revision: Int, current: Boolean,
    zoom: (Boolean) -> Unit, toggle: () -> Unit, dismiss: () -> Unit, move: (Float) -> Unit
) {
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    var ratio by remember { mutableFloatStateOf(.75f) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var touching by remember { mutableStateOf(false) }
    val animatedScale by animateFloatAsState(scale, if (touching) snap() else spring(stiffness = 520f), label = "Zoom")
    val animatedPan by animateOffsetAsState(offset, if (touching) snap() else spring(stiffness = 520f), label = "Pan")
    val onToggle by rememberUpdatedState(toggle)
    val onDismiss by rememberUpdatedState(dismiss)
    fun centered(point: Offset) = point - Offset(bounds.width / 2f, bounds.height / 2f)
    fun setZoom(level: Float, pan: Offset) {
        scale = level
        offset = boundPan(pan, scale, bounds, ratio)
    }
    fun zoomAt(point: Offset) {
        if (scale > 1f) setZoom(1f, Offset.Zero)
        else setZoom(3f, centered(point) * -2f)
    }
    LaunchedEffect(bounds, ratio) { offset = boundPan(offset, scale, bounds, ratio) }
    LaunchedEffect(current, scale > 1f) {
        if (current) zoom(scale > 1f)
        else setZoom(1f, Offset.Zero)
    }
    Box(Modifier.fillMaxSize().onSizeChanged { bounds = it }
        .semantics {
            if (!current) {
                hideFromAccessibility()
                return@semantics
            }
            stateDescription = if (scale > 1f) "Zoomed in" else "Fit to screen"
            customActions = listOf(CustomAccessibilityAction(if (scale > 1f) "Reset zoom" else "Zoom in") {
                zoomAt(Offset(bounds.width / 2f, bounds.height / 2f))
                true
            })
        }
        .pointerInput(url) { detectTapGestures(onDoubleTap = { zoomAt(it) }, onTap = { onToggle() }) }
        .pointerInput(url, current) {
            if (!current) return@pointerInput
            val slop = viewConfiguration.touchSlop
            try {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var total = Offset.Zero
                    var transform = false
                    var vertical = false
                    var horizontal = false
                    var dismissBy = 0f
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.none { it.pressed }) break
                        val pan = event.calculatePan()
                        total += pan
                        if (event.changes.count { it.pressed } >= 2 || (scale > 1f && total.getDistance() > slop)) {
                            transform = true
                            if (vertical) { move(0f); vertical = false }
                        }
                        if (!transform && !vertical && !horizontal && total.getDistance() > slop) {
                            vertical = abs(total.y) > abs(total.x)
                            horizontal = !vertical
                        }
                        when {
                            transform -> {
                                touching = true
                                val next = (scale * event.calculateZoom()).coerceIn(1f, 8f)
                                val factor = next / scale
                                val focus = event.calculateCentroid(useCurrent = false)
                                val pivot = if (focus.x.isFinite()) centered(focus) else Offset.Zero
                                setZoom(next, offset * factor + pivot * (1f - factor) + pan)
                                event.changes.forEach { it.consume() }
                            }
                            vertical -> {
                                dismissBy = total.y
                                move(dismissBy)
                                event.changes.forEach { it.consume() }
                            }
                            // Leave an unzoomed horizontal drag with the native pager.
                        }
                    } while (true)
                    touching = false
                    if (vertical && abs(dismissBy) > minOf(bounds.height * .19f, 124.dp.toPx())) onDismiss()
                    move(0f)
                }
            } finally {
                touching = false
                move(0f)
            }
        }) {
        OriginalMedia(url, label, revision, Modifier.fillMaxSize().graphicsLayer {
            scaleX = animatedScale
            scaleY = animatedScale
            translationX = animatedPan.x
            translationY = animatedPan.y
        }) { ratio = it }
    }
}
