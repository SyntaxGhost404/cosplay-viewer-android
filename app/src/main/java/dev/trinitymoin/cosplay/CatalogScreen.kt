package dev.trinitymoin.cosplay

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun CatalogScreen(ui: ViewerState, grid: LazyGridState, model: ViewerModel) {
    val saved = ui.showingSaved
    val feed = ui.feed
    val recent = ui.section == Section.Search && ui.searchTerm.isEmpty()
    val cards = when {
        recent -> ui.recent
        saved -> remember(ui.saved, ui.localOrder, ui.filter, ui.localQuery) {
            savedList(ui.saved.values, ui.localOrder, ui.filter, ui.localQuery)
        }
        else -> feed.cards
    }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val pull = rememberPullToRefreshState()
    val canLoad = !recent && !saved && !feed.loading && feed.more && feed.failure == null
    val showTop by remember(grid) { derivedStateOf { grid.firstVisibleItemIndex > 10 } }
    val selection = if (saved) listOf(ui.localQuery, ui.localOrder, ui.filter) else ui.listing
    var previous by remember(grid) { mutableStateOf(selection) }
    LaunchedEffect(selection) {
        if (previous != selection) grid.requestScrollToItem(0)
        previous = selection
    }
    LaunchedEffect(grid, canLoad, feed.next, cards.size) {
        if (canLoad && feed.next > 1) {
            snapshotFlow {
                val info = grid.layoutInfo
                val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
                last >= 0 && last >= info.totalItemsCount - 5
            }.distinctUntilChanged().collect {
                if (it && ui.section == model.ui.value.section) model.more()
            }
        }
    }
    LaunchedEffect(grid) {
        snapshotFlow { grid.isScrollInProgress }.collect { if (it) focus.clearFocus() }
    }
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxSize().background(Ground), contentAlignment = Alignment.TopCenter) {
        val width = minOf(maxWidth, 1400.dp)
        val height = maxHeight
        val compact = height < 420.dp
        val gutter = if (width >= 660.dp) 24.dp else 16.dp
        val gallery = ui.display.layout == Presentation.Showcase
        val rows = recent || ui.display.layout == Presentation.Rows
        val video = ui.section == Section.Videos
        val columns = when {
            rows -> if (width >= 920.dp) 2 else 1
            video && gallery -> if (width >= 960.dp) 3 else if (width >= 600.dp) 2 else 1
            width < 310.dp || (width < 420.dp && fontScale > 1.55f) -> 1
            width >= 1180.dp -> 5
            width >= 870.dp -> 4
            width >= 550.dp -> 3
            else -> 2
        }
        val featured = if (ui.section == Section.Albums && gallery && !compact && cards.size >= 3)
            minOf(if (width >= 850.dp) 6 else 4, cards.size) else 0
        Column(Modifier.widthIn(max = 1400.dp).fillMaxSize()) {
            CatalogBar(ui, model, compact) { scope.launch { grid.animateScrollToItem(0) } }
            if (ui.sessionOnly || ui.failedSave != null) {
                Row(Modifier.fillMaxWidth().padding(horizontal = gutter).background(Panel, Smooth(13.dp)).padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(if (ui.sessionOnly) "Check storage to use Saved." else "Could not save. Check free space.",
                        Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, color = Ink, fontSize = 13.sp)
                    Tool(Art.Retry, "Retry storage", action = model::readLibrary)
                }
            }
            if (pull.distanceFraction > 0f && !feed.loading) {
                Box(Modifier.fillMaxWidth().height((38 * pull.distanceFraction.coerceIn(0f, 1f)).dp), Alignment.Center) {
                    Glyph(if (pull.distanceFraction < 1f) Art.Down else Art.Retry, Mint, 20.dp)
                }
            }
            Box(Modifier.weight(1f)) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns), state = grid,
                    modifier = Modifier.fillMaxSize().pullToRefresh(
                        isRefreshing = !saved && !recent && feed.loading && feed.next == 1,
                        enabled = !saved && !feed.loading && !ui.searching,
                        state = pull, onRefresh = model::refresh
                    ),
                    contentPadding = PaddingValues(start = gutter, end = gutter, top = 3.dp, bottom = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (columns <= 2) 13.dp else 17.dp),
                    verticalArrangement = Arrangement.spacedBy(if (rows) 12.dp else 21.dp)
                ) {
                    if (recent && cards.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("Recently opened", Modifier.weight(1f).semantics { heading() },
                                    fontFamily = DisplayFace, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
                                Text("Clear history", Modifier.press(onClick = model::clearRecent).padding(vertical = 15.dp),
                                    fontSize = 14.sp, color = Mint, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    if (featured > 0) {
                        item(key = "gallery", span = { GridItemSpan(maxLineSpan) }) {
                            Gallery(cards.take(featured), width - gutter * 2, height, ui, model)
                        }
                    }
                    if (!saved && !recent && feed.limited) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text("Results arrive a few at a time.", color = Subtle, fontSize = 13.sp)
                        }
                    }
                    items(count = cards.size - featured, key = { cards[it + featured].key.id },
                        contentType = { if (rows) "row" else "tile" }) { index ->
                        val card = cards[index + featured]
                        if (rows) CompactCard(card, ui, model, Modifier.animateItem())
                        else Tile(card, ui, model, Modifier.animateItem(), wide = (video && gallery) || columns == 1)
                    }
                    if (!saved && !recent && feed.loading && cards.isEmpty()) {
                        if (gallery && ui.section == Section.Albums && !compact) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Box(Modifier.fillMaxWidth(.88f).height(minOf(384.dp, height * .52f))
                                    .background(Paper, Smooth(24.dp)))
                            }
                        }
                        items(columns * 3, contentType = { "loading" }) {
                            Box(Modifier.fillMaxWidth().aspectRatio(if (rows) 4f else if (video) 1.78f else .8f)
                                .background(Paper, Smooth(17.dp)))
                        }
                    }
                    // Do not give the footer a key. A status at the top of an empty
                    // page must never become the scroll anchor after a successful retry.
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), Alignment.Center) {
                            when {
                                recent && cards.isEmpty() -> SearchHelp()
                                recent -> Unit
                                saved && cards.isEmpty() && ui.sessionOnly -> Unit
                                saved && ui.saved.isEmpty() -> Notice("Nothing saved yet",
                                    "Tap a bookmark to keep an album or video here.", Art.Bookmark)
                                saved && cards.isEmpty() -> Notice("No matches", "Try another search or filter.", Art.Search)
                                saved -> Unit
                                feed.failure != null -> Notice("Could not load results", feed.failure.label,
                                    retry = if (feed.failure.retryable) model::retryPage else null)
                                feed.loading -> LoadingLine(Modifier.widthIn(max = 96.dp))
                                cards.isEmpty() && ui.searching -> Notice("No matches", "Try fewer words.", Art.Search)
                                cards.isEmpty() -> Notice("No results", "Choose a different sort or time range.")
                                feed.more -> Action("Load more") { model.more() }
                                else -> Text("End of results", color = Subtle, fontSize = 13.sp)
                            }
                        }
                    }
                }
                if (!saved && !recent && feed.loading) LoadingLine(Modifier.align(Alignment.TopCenter))
                androidx.compose.animation.AnimatedVisibility(showTop, Modifier.align(Alignment.BottomEnd).padding(10.dp)) {
                    Tool(Art.Up, "Back to top", plate = Mint, tint = OnMint) { scope.launch { grid.animateScrollToItem(0) } }
                }
            }
        }
    }
}

@Composable
private fun SearchHelp() {
    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)) {
        for ((art, label) in listOf(Art.Albums to "Search albums by name", Art.Link to "Open a Cosplay album or video link")) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(38.dp).background(Paper, Smooth(12.dp)), Alignment.Center) { Glyph(art, Mint, 19.dp) }
                Text(label, fontSize = 15.sp, color = Subtle, lineHeight = 21.sp)
            }
        }
    }
}

@Composable
private fun Gallery(cards: List<Card>, width: Dp, height: Dp, ui: ViewerState, model: ViewerModel) {
    val pager = rememberPagerState(pageCount = { cards.size })
    val cardWidth = minOf((width - 42.dp).coerceAtLeast(140.dp), 340.dp, height * .68f)
    val coverHeight = minOf(height * .54f, cardWidth * 1.24f)
    Column {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth(),
            pageSize = PageSize.Fixed(cardWidth), pageSpacing = 12.dp,
            key = { cards[it].key.id }) { i ->
            val card = cards[i]
            Column(Modifier.fillMaxWidth().graphicsLayer {
                val distance = abs(pager.currentPage - i + pager.currentPageOffsetFraction).coerceAtMost(1f)
                scaleY = 1f - distance * .044f
            }) {
                Cover(card, ui, Modifier.fillMaxWidth().height(coverHeight), 23.dp) { model.open(card) }
                Row(Modifier.fillMaxWidth().padding(top = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label(card, ui, prominent = true, modifier = Modifier.weight(1f)
                        .press(label = "Open album") { model.open(card) }.padding(start = 2.dp, end = 3.dp))
                    QuickSave(card, ui, model, plate = Panel)
                }
            }
        }
        if (width < cardWidth * cards.size + 12.dp * (cards.size - 1)) {
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)) {
                for (i in cards.indices) {
                    val on = pager.currentPage == i
                    val size by animateDpAsState(if (on) 23.dp else 7.dp, label = "Gallery position")
                    Box(Modifier.width(size).height(4.dp).background(if (on) Mint else Rule, Smooth(1.dp)))
                }
            }
        }
    }
}

@Composable
private fun Cover(card: Card, ui: ViewerState, modifier: Modifier, radius: Dp, open: () -> Unit) {
    Box(modifier.clip(Smooth(radius)).background(Paper).press(label = "Open ${card.key.kind.path}", scale = .985f, onClick = open)) {
        OriginalMedia(card.cover, card.title, ui.networkRevision, Modifier.fillMaxSize(), crop = true)
        if (card.key.kind == Kind.Video) {
            Box(Modifier.align(Alignment.BottomStart).padding(10.dp).size(38.dp, 31.dp)
                .background(Black.copy(alpha = .78f), Smooth(9.dp)).semantics { contentDescription = "Video" },
                Alignment.Center) { Glyph(Art.Play, Color.White, 17.dp) }
        }
    }
}

@Composable
private fun Tile(card: Card, ui: ViewerState, model: ViewerModel, modifier: Modifier, wide: Boolean) {
    Column(modifier.fillMaxWidth()) {
        Box {
            Cover(card, ui, Modifier.fillMaxWidth().aspectRatio(if (wide) 1.63f else .79f), if (wide) 19.dp else 16.dp) {
                model.open(card)
            }
            if (!wide) {
                Box(Modifier.align(Alignment.TopEnd).padding(3.dp)) {
                    MediaCanvas { QuickSave(card, ui, model, Black.copy(alpha = .64f), small = true) }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = if (wide) 11.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Label(card, ui, prominent = wide, modifier = Modifier.weight(1f)
                .press(label = "Open ${card.key.kind.path}", scale = .98f) { model.open(card) }.padding(horizontal = 2.dp))
            if (wide) QuickSave(card, ui, model, plate = Panel)
        }
    }
}

@Composable
private fun CompactCard(card: Card, ui: ViewerState, model: ViewerModel, modifier: Modifier) {
    Row(modifier.fillMaxWidth().press(label = "Open ${card.key.kind.path}", scale = .985f) { model.open(card) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(79.dp, 92.dp).clip(Smooth(13.dp)).background(Paper)) {
            OriginalMedia(card.cover, null, ui.networkRevision, Modifier.fillMaxSize(), crop = true)
        }
        Label(card, ui, modifier = Modifier.weight(1f), compact = true)
        QuickSave(card, ui, model)
    }
}

@Composable
private fun Label(card: Card, ui: ViewerState, modifier: Modifier, prominent: Boolean = false, compact: Boolean = false) {
    val date = if (ui.showingSaved) {
        "Saved " + Instant.ofEpochMilli(card.savedAt).atZone(ZoneId.systemDefault()).toLocalDate().label()
    } else card.date?.label()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(card.title, color = Ink, fontFamily = DisplayFace,
            fontSize = if (prominent) 20.sp else if (compact) 16.sp else 14.sp,
            fontWeight = FontWeight.ExtraBold, letterSpacing = if (prominent) (-.5).sp else (-.15).sp,
            lineHeight = if (prominent) 24.sp else if (compact) 20.sp else 18.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        val subtitle = listOfNotNull(if (compact) card.key.kind.name else null, date).joinToString(" · ")
        if (subtitle.isNotBlank()) Text(subtitle, color = Subtle, fontSize = if (prominent) 13.sp else 12.sp, lineHeight = 16.sp)
    }
}

@Composable
private fun QuickSave(card: Card, ui: ViewerState, model: ViewerModel, plate: Color = Color.Transparent, small: Boolean = false) {
    val haptic = LocalHapticFeedback.current
    val active = card.key in ui.saved
    val error = ui.failedSave == card.key
    val icon = if (error) Art.Close else if (active) Art.Saved else Art.Bookmark
    Tool(icon, (if (error) "Save failed. Retry " else if (active) "Unsave " else "Save ") + card.title,
        enabled = card.key !in ui.saving, selected = active, plate = plate, compact = small,
        tint = if (error) ErrorInk else if (active) Mint else Ink) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        model.bookmark(card)
    }
}
