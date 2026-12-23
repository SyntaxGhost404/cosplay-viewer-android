package dev.trinitymoin.cosplay

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory

class MainActivity : ComponentActivity() {
    private val model by viewModels<ViewerModel> {
        viewModelFactory {
            initializer { ViewerModel(createSavedStateHandle(), (application as ViewerApplication).api, DeviceLibrary(applicationContext)) }
        }
    }

    private var watching = false
    private var offline = false
    private val network by lazy { getSystemService(ConnectivityManager::class.java) }
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onLost(network: Network) = runOnUiThread { offline = true }
        override fun onAvailable(network: Network) = runOnUiThread {
            if (offline && watching) model.reconnect()
            offline = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        if (savedInstanceState == null) route(intent)
        setContent { Viewer(model, onLeave = { finish() }) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        route(intent)
    }

    private fun route(intent: Intent) {
        when (intent.action) {
            Intent.ACTION_VIEW -> model.acceptLink(intent.dataString.orEmpty())
            Intent.ACTION_SEND -> {
                val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.take(4096).orEmpty()
                val link = text.split(Regex("\\s+")).firstOrNull { Destination.parse(it) != null }
                model.acceptLink(link.orEmpty())
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Manual retries remain available on devices without network callbacks.
        watching = runCatching {
            val manager = network ?: return@runCatching false
            if (manager.activeNetwork == null) offline = true
            manager.registerDefaultNetworkCallback(callback)
            true
        }.getOrDefault(false)
    }

    override fun onStop() {
        if (watching) {
            try { network?.unregisterNetworkCallback(callback) }
            catch (_: RuntimeException) { /* Callback already removed by the system. */ }
        }
        watching = false
        super.onStop()
    }
}

fun Context.copyLink(url: String): Boolean = runCatching {
    val manager = getSystemService(ClipboardManager::class.java) ?: return false
    manager.setPrimaryClip(ClipData.newPlainText("Cosplay", url))
    true
}.getOrDefault(false)

fun Context.openOriginal(url: String): Boolean = runCatching {
    startActivity(Intent(Intent.ACTION_VIEW, MediaTransport.external(url).toUri()))
    true
}.getOrDefault(false)

@Composable
fun Immersive(active: Boolean) {
    val view = LocalView.current
    DisposableEffect(active, view) {
        val controller = view.context.activity()?.let { WindowInsetsControllerCompat(it.window, view) }
        if (active) {
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (active) controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

@Composable
fun Viewer(model: ViewerModel, onLeave: () -> Unit) {
    val ui by model.ui.collectAsStateWithLifecycle()
    val grids = Section.entries.associateWith { key(it) { rememberLazyGridState() } }
    val panels = rememberSaveableStateHolder()
    BackHandler(ui.gate == Gate.Ready && (ui.open != null || ui.section != Section.Albums ||
            ui.invalidLink || ui.files != null)) { model.back() }
    ViewerTheme(ui.display.theme, fullscreen = ui.open?.photo != null) {
        Box(Modifier.fillMaxSize().background(Ground), Alignment.Center) {
            when (ui.gate) {
                Gate.Reading -> LoadingLine(Modifier.widthIn(max = 120.dp))
                Gate.Confirm -> GateView(ui.sessionOnly, model::confirm, onLeave)
                Gate.Ready -> {
                    AnimatedContent(
                        targetState = ui,
                        contentKey = { it.open?.card?.key ?: "library" },
                        transitionSpec = {
                            val forward = targetState.open != null
                            (fadeIn(tween(175)) + slideInVertically(tween(255)) { if (forward) it / 10 else -it / 24 })
                                .togetherWith(fadeOut(tween(130)) + slideOutVertically(tween(220)) { if (forward) -it / 25 else it / 10 })
                        },
                        label = "Reader"
                    ) { screen ->
                        val page = screen.open
                        if (page == null) {
                            LibraryShell(screen, grids, model, panels)
                        } else DetailScreen(page, page.card.key in screen.saved, screen.networkRevision,
                            screen.display, model)
                    }
                    ui.files?.let { SavedPanel(it, ui, model) }
                    if (ui.invalidLink) PanelDialog("Cannot open link", model::dismissInvalid) {
                        Text("Use an album or video link from $SOURCE_HOST.", color = Subtle)
                    }
                }
            }
        }
    }
}

@Composable
fun GateView(sessionOnly: Boolean, confirm: () -> Unit, leave: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.Center) {
        val split = maxWidth >= 630.dp && maxHeight < 600.dp
        Row(Modifier.widthIn(max = if (split) 880.dp else 470.dp).fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically) {
            if (split) Box(Modifier.weight(.76f), Alignment.Center) { MastheadArt() }
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())
                .padding(horizontal = 26.dp, vertical = 24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Brand(30.dp)
                    Text("Cosplay", fontFamily = DisplayFace, fontWeight = FontWeight.ExtraBold,
                        fontSize = 21.sp, letterSpacing = (-.8).sp)
                }
                Spacer(Modifier.height(22.dp))
                if (!split) Box(Modifier.fillMaxWidth().weight(1f).heightIn(min = 130.dp),
                    Alignment.Center) { MastheadArt() }
                Spacer(Modifier.height(16.dp))
                Text("Adults only", Modifier.semantics { heading() }, fontSize = 38.sp, lineHeight = 46.sp,
                    fontFamily = DisplayFace, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1.7).sp)
                Spacer(Modifier.height(12.dp))
                Text("Cosplay contains explicit photos and videos. You must be 18 or older to enter.",
                    fontSize = 16.sp, lineHeight = 24.sp, color = Subtle)
                Spacer(Modifier.height(30.dp))
                Action("I'm 18 or older", Modifier.fillMaxWidth().heightIn(min = 56.dp), Art.ForwardArrow,
                    primary = true, onClick = confirm)
                Spacer(Modifier.height(8.dp))
                Text("Leave", Modifier.fillMaxWidth().press(onClick = leave).padding(14.dp),
                    textAlign = TextAlign.Center, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                if (sessionOnly) Text("Storage unavailable. You'll be asked again.", color = Subtle,
                    fontSize = 13.sp, lineHeight = 17.sp)
            }
        }
    }
}

@Composable
private fun MastheadArt() {
    Box(Modifier.sizeIn(maxWidth = 286.dp, maxHeight = 278.dp).fillMaxSize(), Alignment.Center) {
        Box(Modifier.fillMaxHeight(.7f).aspectRatio(.77f, matchHeightConstraintsFirst = true)
            .graphicsLayer { rotationZ = -13f; translationX = -size.width * .22f }
            .background(Tint, Smooth(22.dp)).border(1.dp, Mint.copy(alpha = .32f), Smooth(22.dp)))
        Box(Modifier.fillMaxHeight(.7f).aspectRatio(.77f, matchHeightConstraintsFirst = true)
            .graphicsLayer { rotationZ = 8f; translationX = size.width * .18f }
            .background(Mint, Smooth(22.dp)).padding(10.dp)) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(.86f).background(Ground, Smooth(14.dp)),
                Alignment.Center) { Brand(56.dp) }
            Row(Modifier.align(Alignment.BottomStart).padding(start = 3.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(3) { Box(Modifier.size(7.dp, 4.dp).background(OnMint, Smooth(1.dp))) }
            }
        }
    }
}
