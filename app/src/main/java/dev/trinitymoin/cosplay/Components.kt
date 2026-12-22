package dev.trinitymoin.cosplay

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

fun Modifier.press(
    enabled: Boolean = true,
    label: String? = null,
    scale: Float = .95f,
    onClick: () -> Unit
) = composed {
    val interactions = remember { MutableInteractionSource() }
    val down by interactions.collectIsPressedAsState()
    val focus by interactions.collectIsFocusedAsState()
    val ratio by animateFloatAsState(if (down) scale else 1f, tween(if (down) 75 else 160), label = "Press")
    graphicsLayer { scaleX = ratio; scaleY = ratio }
        .then(if (focus) Modifier.border(1.dp, Mint, Smooth(12.dp)) else Modifier)
        .clickable(interactionSource = interactions, indication = null, enabled = enabled,
            role = Role.Button, onClickLabel = label, onClick = onClick)
}

@Composable
fun Tool(
    art: Art, label: String, modifier: Modifier = Modifier, tint: Color = Ink,
    plate: Color = Color.Transparent, enabled: Boolean = true, selected: Boolean? = null,
    compact: Boolean = false, action: () -> Unit
) {
    val color by animateColorAsState(if (enabled) tint else Subtle, tween(150), label = "Ink")
    Box(modifier.size(48.dp).semantics {
        contentDescription = label
        if (selected != null) this.selected = selected
    }.press(enabled) { action() }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(if (compact) 34.dp else 42.dp).background(plate, Smooth(if (compact) 10.dp else 13.dp)), Alignment.Center) {
            AnimatedContent(art, transitionSpec = {
                val saved = targetState == Art.Saved
                (fadeIn(tween(130)) + scaleIn(
                    animationSpec = spring(dampingRatio = if (saved) .48f else .8f, stiffness = 620f),
                    initialScale = if (saved) .55f else 1.14f
                )) togetherWith (fadeOut(tween(100)) + scaleOut(tween(110), targetScale = if (saved) 1.15f else .68f))
            }, label = "Button feedback") { icon -> Glyph(icon, color, if (compact) 18.dp else 22.dp) }
        }
    }
}

@Composable
fun Action(
    title: String, modifier: Modifier = Modifier, icon: Art? = null, primary: Boolean = false,
    enabled: Boolean = true, onClick: () -> Unit
) {
    val text = if (!enabled) Subtle else if (primary) OnMint else Ink
    Row(modifier.heightIn(min = 48.dp).press(enabled, scale = .975f, onClick = onClick)
        .background(if (primary && enabled) Mint else Panel, Smooth(15.dp))
        .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        if (icon != null) Glyph(icon, text, 19.dp)
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp, color = text,
            textAlign = TextAlign.Center)
    }
}

@Composable
fun LoadingLine(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "Loading")
    val fraction by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(930, easing = FastOutSlowInEasing),
        RepeatMode.Reverse), label = "Progress")
    val track = Panel
    val progress = Mint
    Canvas(modifier.fillMaxWidth().height(2.dp).semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }) {
        drawRect(track)
        val segment = size.width * .33f
        drawRect(progress, androidx.compose.ui.geometry.Offset((size.width - segment) * fraction, 0f),
            androidx.compose.ui.geometry.Size(segment, size.height))
    }
}

@Composable
fun Notice(
    title: String, body: String? = null, icon: Art = Art.Note,
    retry: (() -> Unit)? = null, second: @Composable (() -> Unit)? = null
) {
    Column(Modifier.widthIn(max = 400.dp).padding(16.dp).fillMaxWidth()
        .background(Paper, Smooth(22.dp)).padding(22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(46.dp).background(Raised, Smooth(14.dp)), Alignment.Center) { Glyph(icon) }
        Text(title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 23.sp,
            textAlign = TextAlign.Center)
        if (body != null) Text(body, fontSize = 14.sp, color = Subtle, lineHeight = 20.sp, textAlign = TextAlign.Center)
        if (retry != null) Action("Try again", icon = Art.Retry, onClick = retry)
        second?.invoke()
    }
}

@Composable
fun PanelDialog(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = close) {
        Column(Modifier.widthIn(max = 420.dp).background(Panel, Smooth(23.dp))
            .verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(title, Modifier.semantics { heading() }, color = Ink, fontSize = 20.sp,
                lineHeight = 26.sp, fontWeight = FontWeight.Bold)
            content()
            Action("Close", Modifier.fillMaxWidth(), primary = true, onClick = close)
        }
    }
}

@Composable
fun ManualLink(url: String, close: () -> Unit) {
    PanelDialog("Select and copy the link", close) {
        SelectionContainer {
            Text(url, Modifier.fillMaxWidth().background(Ground, Smooth(12.dp)).padding(14.dp),
                color = Ink, fontSize = 14.sp, lineHeight = 20.sp)
        }
    }
}
