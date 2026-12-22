package dev.trinitymoin.cosplay

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
fun Brand(size: Dp) {
    Box(Modifier.size(size).background(Mint, Smooth(size * .27f)), Alignment.Center) {
        Glyph(Art.Stack, OnMint, size * .68f)
    }
}

private val Section.symbol: Art get() = when (this) {
    Section.Albums -> Art.Albums
    Section.Videos -> Art.Film
    Section.Search -> Art.Search
    Section.Saved -> Art.Bookmark
}

@Composable
fun LibraryShell(ui: ViewerState, grids: Map<Section, LazyGridState>, model: ViewerModel, panels: SaveableStateHolder) {
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    fun choose(section: Section) {
        focus.clearFocus()
        if (ui.section == section) scope.launch { grids.getValue(section).animateScrollToItem(0) }
        else model.select(section)
    }
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        val rail = maxWidth >= 600.dp
        val height = maxHeight
        val showBottom = !rail && !WindowInsets.isImeVisible
        Row(Modifier.fillMaxSize()) {
            if (rail) {
                Column(Modifier.width(90.dp).fillMaxHeight().padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(if (height < 460.dp) 0.dp else 7.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    if (height > 470.dp) {
                        Brand(38.dp)
                        Spacer(Modifier.height(22.dp))
                    }
                    for (section in Section.entries) {
                        NavTarget(section, section == ui.section, Modifier.fillMaxWidth()
                            .weight(1f, fill = false)) { choose(section) }
                    }
                }
                Spacer(Modifier.fillMaxHeight().width(1.dp).background(Rule.copy(alpha = .65f)))
            }
            Column(Modifier.weight(1f)) {
                AnimatedContent(ui, Modifier.weight(1f), contentKey = { it.section },
                    transitionSpec = {
                        val sign = if (targetState.section.ordinal > initialState.section.ordinal) 1 else -1
                        (fadeIn(tween(160)) + slideInHorizontally(tween(210)) { sign * it / 16 })
                            .togetherWith(fadeOut(tween(110)) + slideOutHorizontally(tween(165)) { -sign * it / 18 })
                    }, label = "Destination") { panel ->
                    panels.SaveableStateProvider(panel.section.name) {
                        CatalogScreen(panel, grids.getValue(panel.section), model)
                    }
                }
                if (showBottom) {
                    Spacer(Modifier.fillMaxWidth().height(1.dp).background(Rule.copy(alpha = .55f)))
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp, horizontal = 5.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        for (section in Section.entries) {
                            NavTarget(section, section == ui.section, Modifier.weight(1f)) { choose(section) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavTarget(section: Section, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val plate by animateColorAsState(if (active) Mint else Color.Transparent, tween(165), label = "Destination plate")
    val color by animateColorAsState(if (active) OnMint else Subtle, tween(165), label = "Destination icon")
    Column(modifier.testTag("destination-$section").heightIn(min = 58.dp).semantics(mergeDescendants = true) {
        selected = active
        role = Role.Tab
    }.press(scale = .94f, onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Box(Modifier.size(54.dp, 30.dp).background(plate, Smooth(10.dp)), Alignment.Center) {
            Glyph(if (section == Section.Saved && active) Art.Saved else section.symbol, color, 20.dp)
        }
        Text(section.label, color = if (active) Ink else Subtle, fontFamily = DisplayFace,
            fontSize = 11.sp, lineHeight = 15.sp, textAlign = TextAlign.Center,
            fontWeight = if (active) FontWeight.ExtraBold else FontWeight.SemiBold)
    }
}
