package dev.trinitymoin.cosplay

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class VideoDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val full = mutableStateOf(false)
    private var retried = false

    private fun stage(playlist: String) {
        val root = File(context.cacheDir, "stage").also { it.mkdirs() }
        val assets = instrumentation.context.assets
        val files = assets.list("stage").orEmpty()
        if (InstrumentationRegistry.getArguments().getString("requireVideo") == "true") {
            assertTrue("Run bash ci/media.sh before assembling tests", files.isNotEmpty())
        }
        assumeTrue("Generate the video fixture with bash ci/media.sh", files.isNotEmpty())
        for (file in files) assets.open("stage/$file").use { input ->
            File(root, file).outputStream().use { input.copyTo(it) }
        }
        val detail = Detail("Stage", stream = android.net.Uri.fromFile(File(root, playlist)).toString())
        val sources = DefaultDataSource.Factory(context)
        compose.runOnUiThread {
            compose.activity.enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        }
        compose.setContent {
            ViewerTheme {
                Immersive(full.value)
                Box(Modifier.fillMaxSize().background(Ground)) {
                    VideoScreen(detail, 0, full.value, { full.value = it }, { retried = true }, sources)
                }
            }
        }
    }

    private fun icon(value: String) = compose.onNodeWithContentDescription(value)
    private fun awaitNode(matcher: SemanticsMatcher, timeout: Long = 15000) {
        compose.waitUntil(timeout) {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        }
    }

    // When the display check fails, inspect the decoder surface separately
    // to distinguish decoder output from window composition.
    private fun inspectSurface(name: String): String {
        fun find(view: View): SurfaceView? {
            if (view is SurfaceView) return view
            if (view is ViewGroup) for (i in 0 until view.childCount) {
                find(view.getChildAt(i))?.let { return it }
            }
            return null
        }
        val view = compose.runOnUiThread { find(compose.activity.window.decorView) }
            ?: return "SurfaceView missing"
        val image = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        val latch = CountDownLatch(1)
        var result = -1
        PixelCopy.request(view, image, { result = it; latch.countDown() }, Handler(Looper.getMainLooper()))
        if (!latch.await(2, TimeUnit.SECONDS)) return "Surface copy timed out"
        File(context.filesDir, "surface.png").outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        val green = (0 until image.width).count {
            val pixel = image.getPixel(it, 40)
            Color.green(pixel) > Color.red(pixel) + 30
        }
        image.recycle()
        return "$name surface copy $result, stripe width $green"
    }

    // The test video has a moving green bar against a grey grid. At the
    // midpoint it is at the left. Check the pixels away from the controls,
    // so neither a stale frame nor the play icon can pass the test.
    private fun expectFrame(name: String, afterSeek: Boolean) {
        val until = SystemClock.elapsedRealtime() + 10000
        do {
            SystemClock.sleep(160)
            val image = instrumentation.uiAutomation.takeScreenshot()
            val surface = icon("Video").fetchSemanticsNode().boundsInWindow
            val y = (surface.top + surface.height * .23f).toInt().coerceIn(0, image.height - 1)
            val end = (surface.left + surface.width * if (afterSeek) .29f else 1f).toInt()
            val visible = (surface.left.toInt().coerceAtLeast(0) until minOf(image.width, end) step 5).count {
                val pixel = image.getPixel(it, y)
                Color.green(pixel) > Color.red(pixel) + 30
            } > 3
            val done = visible || SystemClock.elapsedRealtime() >= until
            if (done) File(context.filesDir, "$name.png").outputStream().use {
                image.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            image.recycle()
            if (visible) return
            check(!done) { "No decoded stripe in $name ($surface) at row $y. ${inspectSurface(name)}. " +
                compose.onRoot().printToString().take(2000) }
        } while (true)
    }

    @Test fun decodeHighestStreamAndControlPlayback() {
        stage("master.m3u8")
        awaitNode(hasStateDescription("1280 by 720"))
        expectFrame("inline", false)
        icon("Play").assertIsDisplayed().performClick()
        awaitNode(hasContentDescription("Pause"))
        icon("Pause").performClick()
        icon("Full screen").performClick()
        icon("Exit full screen").assertIsDisplayed()
        icon("Video position").performTouchInput { click(center) }
        compose.waitForIdle()
        instrumentation.waitForIdleSync()
        expectFrame("playback", true)
        icon("Exit full screen").performClick()
        icon("Play").performClick()
        icon("Forward 10 seconds").performClick()
        awaitNode(hasContentDescription("Play"))
        icon("Play").performClick()
        awaitNode(hasContentDescription("Pause"))
        icon("Back 10 seconds").performClick()
        icon("Pause").performClick()
        icon("Stream options").performClick()
        compose.onNodeWithText("Open original stream").assertIsDisplayed()
    }

    @Test fun missingOriginalNeverPlaysTheAvailableSmallerVariant() {
        stage("unavailable.m3u8")
        awaitNode(hasText("Cannot play video"), 30000)
        compose.onNodeWithText("Try again").performClick()
        compose.runOnIdle { assertTrue(retried) }
        compose.onNodeWithText("Open original stream").assertIsDisplayed()
    }
}
