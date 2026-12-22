package dev.trinitymoin.cosplay

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.net.toUri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@SdkSuppress(minSdkVersion = 29)
@RunWith(AndroidJUnit4::class)
class DownloadDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val instrument get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrument.targetContext.applicationContext as ViewerApplication
    private val jobs get() = WorkManager.getInstance(app)
    private val studio by lazy { Studio(app) }
    private val album get() = studio.cards[0].key
    private val video get() = studio.cards[1].key
    private val stream = "https://video17.videos-uploader.com/video/2026/1218/mock/master.m3u8"
    private val assets get() = instrument.context.assets
    private val originalSource = { NetworkFileSource(app.api) }
    private val downloaded = mutableListOf<Uri>()
    private var model: ViewerModel? = null
    private val pause = CompletableDeferred<Unit>()
    private var hold = false
    private val network by lazy {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val name = chain.request().url.pathSegments.last()
            val body = assets.open("stage/$name").use { it.readBytes() }
            Response.Builder().code(200).request(chain.request()).message("OK").protocol(Protocol.HTTP_1_1)
                .body(body.toResponseBody()).build()
        }.build()
        NetworkFileSource(studio, client)
    }

    @Before fun prepare() {
        compose.runOnUiThread { compose.activity.enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0)) }
        app.fileSource = {
            object : FileSource {
                override suspend fun detail(key: Key) =
                    if (key == album) studio.detail(key, false) else Detail("Test", stream = stream)
                override suspend fun video(url: String) = network.video(url)
                override suspend fun fetch(part: Part, output: OutputStream, report: suspend (Float) -> Unit) {
                    if (hold) pause.await()
                    if (part.url.startsWith("file:")) {
                        File(requireNotNull(part.url.toUri().path)).inputStream().use { it.transferOriginal(output) }
                        report(1f)
                    } else network.fetch(part, output, report)
                }
            }
        }
    }

    @After fun cleanup() {
        pause.complete(Unit)
        app.fileSource = originalSource
        downloaded.forEach { app.contentResolver.delete(it, null, null) }
        model?.viewModelScope?.cancel()
    }

    private fun icon(label: String) = compose.onNodeWithContentDescription(label)

    private fun finished(target: DownloadTarget): Uri {
        val state = runBlocking {
            withTimeout(30_000) {
                jobs.getWorkInfosForUniqueWorkFlow(target.id).first { list ->
                    list.any { it.state.isFinished }
                }.first { it.state.isFinished }
            }
        }
        assertEquals(state.outputData.getString(DOWNLOAD_ERROR), WorkInfo.State.SUCCEEDED, state.state)
        assertEquals("Downloads/Cosplay", state.outputData.getString(FILE_LOCATION))
        return requireNotNull(state.outputData.getString(FILE_URI)).toUri().also { downloaded.add(it) }
    }

    private fun awaitIcon(label: String) {
        compose.waitUntil(12_000) {
            compose.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        instrument.waitForIdleSync()
        android.os.SystemClock.sleep(360)
        val screen = instrument.uiAutomation.takeScreenshot()
        File(app.filesDir, "$name.png").outputStream().use { screen.compress(Bitmap.CompressFormat.PNG, 100, it) }
        screen.recycle()
    }

    @Test fun headerAndLightboxWriteSeparateOriginalsToDownloads() {
        val studio = studio
        val images = runBlocking { studio.detail(album, false).photos }
        fun original(index: Int) = File(requireNotNull(images[index].toUri().path)).readBytes()
        hold = true
        compose.runOnUiThread {
            model = ViewerModel(SavedStateHandle(), studio, studio).apply { acceptLink(album.link) }
        }
        compose.setContent { Viewer(requireNotNull(model)) {} }
        compose.onNodeWithText("I'm 18 or older").performClick()
        icon("Download album").performClick()
        awaitIcon("Download progress")
        icon("Download progress").performClick()
        compose.onNodeWithText("Cancel download").assertIsDisplayed()
        capture("download")
        compose.onNodeWithText("Close").performClick()
        // A download must remain alive under the lightbox.
        icon("Photo 1 of 55").performClick()
        val pane = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle))
        pane.performTouchInput { swipeLeft() }
        compose.waitForIdle()
        compose.onNodeWithText("2 / 55").assertIsDisplayed()
        pause.complete(Unit)
        icon("Download photo").assertIsEnabled().performClick()
        val item = finished(DownloadTarget(album, 2, images[1]))
        assertArrayEquals(original(1), app.contentResolver.openInputStream(item)!!.use { it.readBytes() })
        val archive = finished(DownloadTarget(album))
        ZipInputStream(app.contentResolver.openInputStream(archive)!!).use { zip ->
            images.indices.forEach { i ->
                val entry = zip.nextEntry
                assertEquals((i + 1).toString().padStart(3, '0') + ".png", entry.name)
                assertArrayEquals(original(i), zip.readBytes())
            }
            assertNull(zip.nextEntry)
        }
        awaitIcon("Saved to Downloads/Cosplay")
        icon("Close photo").performClick()
        awaitIcon("Saved to Downloads/Cosplay")
        icon("Saved to Downloads/Cosplay").performClick()
        compose.onNodeWithText("Open file").assertIsDisplayed()
        capture("downloaded")
    }

    @Test fun highestVideoSegmentsInOnePlayableFile() {
        val target = DownloadTarget(video)
        compose.setContent { ViewerTheme { DownloadButton(target, true) } }
        icon("Download video").performClick()
        val file = finished(target)
        val actual = app.contentResolver.openInputStream(file)!!.use { it.readBytes() }
        val expected = List(6) { i -> assets.open("stage/original$i.ts").use { it.readBytes() } }.reduce { a, b -> a + b }
        assertArrayEquals(expected, actual)
        val extractor = android.media.MediaExtractor()
        try {
            extractor.setDataSource(app, file, null)
            val types = (0 until extractor.trackCount).map { extractor.getTrackFormat(it).getString("mime") }
            assertTrue("No video in $types", types.any { it?.startsWith("video/") == true })
            assertTrue("No audio in $types", types.any { it?.startsWith("audio/") == true })
        } finally { extractor.release() }
    }
}
