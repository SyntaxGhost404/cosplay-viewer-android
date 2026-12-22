package dev.trinitymoin.cosplay

import android.content.ClipboardManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private enum class PanelType { Sort, Display }

@Composable
fun CatalogBar(ui: ViewerState, model: ViewerModel, compact: Boolean, toTop: () -> Unit) {
    var panel by rememberSaveable { mutableStateOf<PanelType?>(null) }
    val saved = ui.showingSaved
    val search = ui.section == Section.Search
    val fontScale = LocalDensity.current.fontScale
    val choice = when {
        saved -> ui.localOrder.label
        ui.section == Section.Videos -> if (ui.videoOrder == Order.Videos) "Latest" else "Popular"
        ui.albumOrder == Order.Recent -> "Latest"
        ui.albumOrder == Order.Popular -> "Popular"
        else -> ui.albumOrder.label.removePrefix("Most ").replaceFirstChar { it.uppercase() }
    }
    Column(Modifier.fillMaxWidth().padding(top = if (compact) 0.dp else 6.dp, bottom = 10.dp)) {
        if (!compact || !ui.searching) {
            Row(Modifier.fillMaxWidth().heightIn(min = if (compact) 52.dp else 66.dp).padding(start = 19.dp, end = 9.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).heightIn(min = 48.dp).press(label = "Back to top", onClick = toTop),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(ui.section.label, Modifier.semantics { heading() }, color = Ink, fontFamily = DisplayFace,
                        fontSize = if (compact || fontScale > 1.3f) 27.sp else 34.sp, letterSpacing = (-1.6).sp,
                        fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (saved && ui.saved.isNotEmpty() && fontScale < 1.3f) {
                        Text(ui.saved.size.toString(), Modifier.padding(start = 9.dp).background(Tint, Smooth(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp), fontWeight = FontWeight.Bold,
                            fontSize = 13.sp, color = Mint)
                    }
                }
                when {
                    saved -> {
                        Tool(Art.Search, "Search saved") { model.search(!ui.localSearch) }
                        Tool(Art.Sort, "Sort") { panel = PanelType.Sort }
                        Tool(Art.Files, "Import or export") { model.filePanel(FileStatus()) }
                    }
                    !search -> {
                        Row(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp, max = 130.dp)
                            .semantics { contentDescription = "Sort" }.press { panel = PanelType.Sort }
                            .padding(horizontal = 7.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (fontScale > 1.3f) Glyph(Art.Sort)
                            else {
                                Text(choice, Modifier.weight(1f, fill = false), color = Mint, fontFamily = DisplayFace,
                                    fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Glyph(Art.Down, Mint, 18.dp)
                            }
                        }
                        Tool(Art.Tune, "View options") { panel = PanelType.Display }
                    }
                    else -> Tool(Art.Tune, "View options") { panel = PanelType.Display }
                }
            }
        }
        if (ui.searching) {
            SearchField(ui, model)
        } else if (saved) {
            TabStrip(MediaFilter.entries.map { it.label }, ui.filter.ordinal, "Filter saved items") {
                model.filter(MediaFilter.entries[it])
            }
        } else if (ui.listing.order.ranged) {
            TabStrip(Period.entries.map { it.label }, ui.albumPeriod.ordinal, "Time range") {
                model.period(Period.entries[it])
            }
        }
    }
    when (panel) {
        PanelType.Sort -> SortPicker(ui, model) { panel = null }
        PanelType.Display -> DisplayPicker(ui, model) { panel = null }
        null -> Unit
    }
}

@Composable
fun TabStrip(titles: List<String>, index: Int, label: String, select: (Int) -> Unit) {
    val scroll = rememberScrollState()
    Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 19.dp)
        .semantics { contentDescription = label }, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        for ((i, title) in titles.withIndex()) {
            val active = i == index
            val color by animateColorAsState(if (active) Mint else Subtle, label = "Tab")
            val requester = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
            LaunchedEffect(active) { if (active) requester.bringIntoView() }
            Box(Modifier.testTag("filter-$title").bringIntoViewRequester(requester).widthIn(min = 48.dp).heightIn(min = 48.dp)
                .semantics { selected = active; role = Role.Tab }.press { select(i) }, Alignment.Center) {
                Text(title, color = color, fontFamily = DisplayFace, fontSize = 15.sp,
                    fontWeight = if (active) FontWeight.ExtraBold else FontWeight.SemiBold, maxLines = 1)
                if (active) Box(Modifier.align(Alignment.BottomCenter).size(26.dp, 3.dp).background(Mint, Smooth(1.dp)))
            }
        }
    }
}

@Composable
private fun SearchField(ui: ViewerState, model: ViewerModel) {
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    val context = LocalContext.current
    val hint = if (ui.showingSaved) "Search saved items" else "Search or paste a link"
    val editor = rememberTextFieldState(initialText = ui.query)
    val input = editor.text.toString()
    val isLink = input.trimStart().startsWith("https://", true)
    var clipboardError by remember { mutableStateOf(false) }
    val source = ui.section
    LaunchedEffect(editor) {
        snapshotFlow { editor.text.toString() }.collect { value ->
            if (model.ui.value.section == source && !value.trimStart().startsWith("https://", true)) model.query(value)
            if (value.isNotBlank()) clipboardError = false
        }
    }
    fun submit() {
        focus.clearFocus()
        if (isLink) {
            if (Destination.parse(input) != null) editor.clearText()
            model.acceptLink(input)
        } else model.query(input)
    }
    Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().background(Panel, Smooth(16.dp))
        .heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        if (ui.showingSaved) Tool(Art.Back, "Close search") { model.search(false) }
        else Box(Modifier.size(46.dp), Alignment.Center) { Glyph(Art.Search, Subtle, 20.dp) }
        BasicTextField(
            state = editor,
            lineLimits = TextFieldLineLimits.SingleLine,
            inputTransformation = InputTransformation {
                val raw = asCharSequence().toString()
                val limit = if (raw.trimStart().startsWith("https://", true)) 4096 else 80
                if (length > limit) delete(if (raw[limit - 1].isHighSurrogate()) limit - 1 else limit, length)
            },
            textStyle = TextStyle(color = Ink, fontSize = 16.sp, lineHeight = 22.sp),
            cursorBrush = SolidColor(Mint),
            keyboardOptions = KeyboardOptions(imeAction = if (isLink) ImeAction.Go else ImeAction.Search),
            onKeyboardAction = { submit() },
            modifier = Modifier.weight(1f).focusRequester(requester).semantics { contentDescription = hint },
            decorator = { inner ->
                Box(Modifier.heightIn(min = 48.dp), Alignment.CenterStart) {
                    if (input.isEmpty()) Text(hint, color = Subtle, fontSize = 15.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            }
        )
        if (input.isEmpty()) {
            Tool(Art.Clipboard, "Paste") {
                val text = runCatching {
                    context.getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.text?.toString()
                }.getOrNull()?.trim().orEmpty()
                if (text.isEmpty()) clipboardError = true
                else {
                    val url = text.split(Regex("\\s+")).firstOrNull { Destination.parse(it) != null }
                    editor.setTextAndPlaceCursorAtEnd(url ?: queryText(text))
                }
                requester.requestFocus()
            }
        } else {
            Tool(Art.Close, "Clear", tint = Subtle) { editor.clearText(); requester.requestFocus() }
            if (isLink) Tool(Art.ForwardArrow, "Open link", tint = Mint, action = ::submit)
        }
    }
    if (clipboardError) Text("Paste from your keyboard or type a title.",
        Modifier.padding(horizontal = 20.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        color = Subtle, fontSize = 14.sp)
    LaunchedEffect(Unit) { if (input.isEmpty()) requester.requestFocus() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Sheet(title: String, close: () -> Unit, body: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        shape = Smooth(30.dp, sheet = true), containerColor = Paper, contentColor = Ink,
        scrimColor = Black.copy(alpha = .56f), dragHandle = null
    ) {
        Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp)
            .size(34.dp, 4.dp).background(Rule, Smooth(2.dp)))
        Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f).semantics { heading() }, color = Ink, fontSize = 24.sp,
                fontFamily = DisplayFace, fontWeight = FontWeight.ExtraBold, letterSpacing = (-.8).sp)
            Tool(Art.Close, "Close", action = close)
        }
        body()
    }
}

@Composable
private fun SortPicker(ui: ViewerState, model: ViewerModel, close: () -> Unit) {
    Sheet("Sort by", close) {
        LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (ui.showingSaved) {
                items(LocalOrder.entries) { item ->
                    SortRow(item.label, item == ui.localOrder) { model.localOrder(item); close() }
                }
            } else {
                val video = ui.section == Section.Videos
                items(Order.entries.filter { (it == Order.Videos || it == Order.PopularVideos) == video }) { item ->
                    SortRow(item.label, item == ui.listing.order) { model.order(item); close() }
                }
            }
        }
    }
}

@Composable
private fun SortRow(title: String, active: Boolean, choose: () -> Unit) {
    Row(Modifier.fillMaxWidth().semantics { selected = active }.press(scale = .985f, onClick = choose)
        .background(if (active) Tint else Color.Transparent, Smooth(16.dp)).heightIn(min = 52.dp)
        .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), color = if (active) Mint else Ink, fontSize = 16.sp, lineHeight = 21.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
        if (active) Glyph(Art.Check, Mint)
    }
}

@Composable
private fun DisplayPicker(ui: ViewerState, model: ViewerModel, close: () -> Unit) {
    Sheet("View options", close) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)
            .padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Layout", color = Subtle, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (layout in Presentation.entries) {
                    Choice(layout.label, when (layout) {
                        Presentation.Showcase -> Art.Stack
                        Presentation.Tiles -> Art.Grid
                        Presentation.Rows -> Art.ListView
                    }, ui.display.layout == layout) { model.configure(ui.display.copy(layout = layout)) }
                }
            }
            Spacer(Modifier.height(2.dp))
            Text("Theme", color = Subtle, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (theme in ThemeMode.entries) {
                    Choice(theme.label, when (theme) {
                        ThemeMode.Dark -> Art.Dark
                        ThemeMode.Light -> Art.Light
                        ThemeMode.System -> Art.System
                    }, ui.display.theme == theme) { model.configure(ui.display.copy(theme = theme)) }
                }
            }
            if (ui.displayTemporary) Text("Check storage to keep these settings.", color = ErrorInk)
        }
    }
}

@Composable
private fun RowScope.Choice(label: String, art: Art, active: Boolean, click: () -> Unit) {
    val surface by animateColorAsState(if (active) Tint else Panel, label = "Option")
    val fg = if (active) Mint else Ink
    Column(Modifier.weight(1f).background(surface, Smooth(15.dp))
        .then(if (active) Modifier.border(1.dp, Mint, Smooth(15.dp)) else Modifier)
        .semantics { selected = active }.press(onClick = click).padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Glyph(art, fg)
        Text(label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}
