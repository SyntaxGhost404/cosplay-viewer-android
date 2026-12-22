package dev.trinitymoin.cosplay

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import android.content.Intent
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.launch
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.NumberFormat

private fun metadata(page: OpenPage): String {
    val count = page.detail?.photos?.size ?: 0
    val date = page.card.date?.label()
    if (page.card.key.kind == Kind.Video) return date ?: "Video"
    val photos = when (count) {
        0 -> null
        1 -> "1 photo"
        else -> NumberFormat.getIntegerInstance().format(count) + " photos"
    }
    return listOfNotNull(photos, date).joinToString(" · ")
}

@Composable
private fun DetailBar(page: OpenPage, saved: Boolean, model: ViewerModel, position: Int, contact: Boolean, change: () -> Unit) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val link = page.card.key.link
    var manual by remember(link) { mutableStateOf(false) }
    val saveIcon = when (page.result) {
        SaveResult.Failed -> Art.Close
        SaveResult.Saved -> Art.Saved
        SaveResult.Removed -> Art.Bookmark
        null -> if (saved) Art.Saved else Art.Bookmark
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 4.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Tool(Art.Back, "Back") { model.back() }
        val total = page.detail?.photos?.size ?: 0
        if (position > 0 && total > 0) {
            Text("$position / $total", Modifier.weight(1f).padding(start = 8.dp), fontFamily = DisplayFace,
                fontWeight = FontWeight.ExtraBold, color = Ink, fontSize = 14.sp, maxLines = 1)
        } else Spacer(Modifier.weight(1f))
        if (total > 0) Tool(if (contact) Art.Reader else Art.Grid,
            if (contact) "Read vertically" else "Photo grid", action = change)
        Tool(Art.Share, "Share") {
            val intent = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, link) }
            try { context.startActivity(Intent.createChooser(intent, null)) }
            catch (_: RuntimeException) { manual = true }
        }
        DownloadButton(DownloadTarget(page.card.key), enabled = !page.loading && page.failure == null &&
            (total > 0 || page.detail?.stream != null))
        Tool(saveIcon,
            if (page.result == SaveResult.Failed) "Save failed. Check storage and retry."
            else if (saved) "Remove from Saved" else "Save",
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            tint = when (saveIcon) { Art.Saved -> Mint; Art.Close -> ErrorInk; else -> Ink },
            enabled = !page.saving, selected = saved, plate = if (saved) Tint else Panel) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            model.bookmark()
        }
    }
    if (manual) ManualLink(link) { manual = false }
}

@Composable
internal fun DetailTitle(title: String, subtitle: String, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable(title) { mutableStateOf(false) }
    var long by remember(title) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.semantics { heading() }.then(if (long || expanded) Modifier.press(
            label = if (expanded) "Collapse title" else "Read full title", scale = .99f
        ) { expanded = !expanded } else Modifier),
            fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-.9).sp, fontFamily = DisplayFace,
            color = Ink, fontWeight = FontWeight.ExtraBold, maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis, onTextLayout = { if (!expanded) long = it.hasVisualOverflow })
        if (subtitle.isNotEmpty()) Text(subtitle, color = Subtle, fontWeight = FontWeight.Medium,
            fontSize = 14.sp, lineHeight = 19.sp)
    }
}

@Composable
fun DetailScreen(page: OpenPage, saved: Boolean, revision: Int, display: Display, model: ViewerModel) {
    val key = page.card.key
    var expanded by rememberSaveable(key.id) { mutableStateOf(false) }
    val media = page.detail
    val photos = media?.photos.orEmpty()
    val selected = page.photo?.takeIf { it in photos.indices }
    val fullVideo = expanded && media?.stream != null && page.failure == null && !page.loading
    val list = rememberLazyGridState()
    val contact = display.contactSheet
    val ratio = remember(key) { mutableMapOf<Int, Float>() }
    var lastViewed by rememberSaveable(key.id) { mutableStateOf<Int?>(null) }
    val active by remember(list) { derivedStateOf { list.firstVisibleItemIndex } }
    val scope = rememberCoroutineScope()
    LaunchedEffect(selected) {
        if (selected != null) lastViewed = selected
        else lastViewed?.let {
            if (it in photos.indices) list.scrollToItem(it + 1)
            lastViewed = null
        }
    }
    Immersive(fullVideo || selected != null)
    Box(Modifier.fillMaxSize().background(Ground)) {
        Column(Modifier.fillMaxSize().then(
            if (selected == null) Modifier else Modifier.clearAndSetSemantics { }
        ).then(if (fullVideo) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing))) {
            if (!fullVideo) DetailBar(page, saved, model, active, contact) {
                val anchor = list.firstVisibleItemIndex
                model.configure(display.copy(contactSheet = !contact))
                list.requestScrollToItem(anchor)
            }
            if (page.dateFailed && !fullVideo) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp).background(Paper, Smooth(13.dp))
                    .padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Date unavailable", Modifier.weight(1f), color = Subtle, fontSize = 13.sp)
                    Tool(Art.Retry, "Retry date") { model.requestDate() }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                val title = page.card.title
                when {
                    page.loading -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        DetailTitle(title, metadata(page), Modifier.padding(horizontal = 20.dp, vertical = 16.dp))
                        LoadingLine()
                    }
                    page.failure != null -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        Notice("Cannot open this ${key.kind.path}", page.failure.label,
                            retry = if (page.failure.retryable) model::retryDetail else null)
                    }
                    key.kind == Kind.Video && media?.stream != null -> VideoScreen(
                        media, revision, fullVideo, { expanded = it }, subtitle = metadata(page),
                        retry = { expanded = false; model.retryDetail() })
                    photos.isEmpty() -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        DetailTitle(title, metadata(page), Modifier.padding(horizontal = 20.dp, vertical = 14.dp))
                        Notice(if (key.kind == Kind.Album) "No photos available" else "Video unavailable",
                            "The source returned no media.", retry = model::retryDetail)
                    }
                    else -> {
                        val edge = if (contact) 12.dp else 8.dp
                        val gap = if (contact) 5.dp else 9.dp
                        val columns = if (contact) GridCells.Adaptive(if (maxWidth < 360.dp) 88.dp else 108.dp)
                            else GridCells.Fixed(1)
                        LazyVerticalGrid(columns, Modifier.widthIn(max = if (contact) 1250.dp else 870.dp).fillMaxSize(),
                            state = list, contentPadding = PaddingValues(start = edge, end = edge, bottom = 24.dp),
                            horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
                            item(key = "info", span = { GridItemSpan(maxLineSpan) }) {
                                DetailTitle(title, metadata(page), Modifier.padding(start = 20.dp - edge,
                                    end = 20.dp - edge, top = 4.dp, bottom = 13.dp))
                            }
                            itemsIndexed(photos, key = { _, url -> url }) { i, url ->
                                var aspect by remember(url) { mutableFloatStateOf(ratio[i] ?: .75f) }
                                val label = "Photo ${i + 1} of ${photos.size}"
                                Box(Modifier.fillMaxWidth().aspectRatio(if (contact) .82f else aspect)
                                    .clip(Smooth(if (contact) 10.dp else 15.dp)).background(Paper)
                                    .press(scale = .985f, label = "View photo") { model.showPhoto(i) }) {
                                    OriginalMedia(url, label, revision, Modifier.fillMaxSize(), crop = contact) {
                                        aspect = it
                                        ratio[i] = it
                                    }
                                }
                            }
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Row(Modifier.fillMaxWidth().padding(vertical = 18.dp),
                                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                    Action("Back to start", icon = Art.Up) { scope.launch { list.animateScrollToItem(0) } }
                                }
                            }
                        }
                        if (active > 0) {
                            Box(Modifier.align(Alignment.TopStart).fillMaxWidth().height(2.dp).background(Panel)) {
                                Box(Modifier.fillMaxHeight().fillMaxWidth((active.toFloat() / photos.size).coerceIn(0f, 1f))
                                    .background(Mint))
                            }
                        }
                    }
                }
            }
        }
        if (selected != null) {
            MediaCanvas {
                PhotoViewer(key, photos, selected, revision, onPage = model::showPhoto, close = { model.showPhoto(null) })
            }
        }
    }
}
