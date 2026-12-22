package dev.trinitymoin.cosplay

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ViewerDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val studio by lazy { Studio(instrumentation.targetContext) }
    private lateinit var model: ViewerModel

    private fun start(link: String? = null) {
        val repo = studio
        compose.runOnUiThread {
            compose.activity.enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
            model = ViewerModel(SavedStateHandle(), repo, repo)
            if (link != null) model.acceptLink(link)
        }
        compose.setContent { Viewer(model) {} }
        text("Adults only").assertIsDisplayed()
        assertEquals(0, studio.calls)
        if (link == null && !wide) capture("confirmation")
        text("I'm 18 or older").performClick()
        compose.waitForIdle()
    }

    @After fun cleanup() {
        if (::model.isInitialized) compose.runOnUiThread { model.viewModelScope.cancel() }
    }
    private fun nav(value: String) = compose.onNodeWithTag("destination-$value")
    private fun text(value: String) = compose.onNodeWithText(value)
    private fun icon(value: String) = compose.onNodeWithContentDescription(value)
    private fun waitFor(value: String) {
        compose.waitUntil(7000) { compose.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun capture(name: String) {
        compose.waitForIdle()
        // Semantics can update several frames before the emulator presents them.
        instrumentation.waitForIdleSync()
        android.os.SystemClock.sleep(550)
        compose.waitForIdle()
        val destination = File(instrumentation.targetContext.filesDir, "$name.png")
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        destination.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private val wide get() = InstrumentationRegistry.getArguments().getString("wide") == "true"

    @Test fun adaptiveNavigationAndReading() {
        start()
        val albums = nav("Albums").assertIsSelected().fetchSemanticsNode().boundsInWindow
        val saved = nav("Saved").assertIsDisplayed().fetchSemanticsNode().boundsInWindow
        if (wide) {
            assertTrue(albums.bottom <= saved.top)
            capture("wide")
        } else assertTrue(albums.right <= saved.left)
        text(studio.cards[0].title).assertIsDisplayed().performClick()
        icon("Photo grid").performClick()
        icon("Photo 2 of 55").assertIsDisplayed()
        if (wide) capture("wide-reader")
        icon("Back").performClick()
        nav("Saved").performClick()
        text("Nothing saved yet").assertIsDisplayed()
    }

    @Test fun browseSearchSortSaveAndRemove() {
        start()
        text(studio.cards[0].title).assertIsDisplayed()
        capture("feed")
        icon("Sort").performClick()
        text("Sort by").assertIsDisplayed()
        capture("sort")
        text("Most liked").performClick()
        text("This week").performScrollTo().performClick()
        assertEquals(Period.Week, model.ui.value.listing.period)
        nav("Search").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Silver")
        waitFor(studio.cards[0].title)
        text(studio.cards[1].title).assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performImeAction()
        capture("search")
        text(studio.cards[0].title).performClick()
        text("55 photos · " + studio.day.label()).assertIsDisplayed()
        assertEquals(0, studio.dateCalls)
        icon("Save").performClick()
        icon("Remove from Saved").assertIsSelected()
        capture("album")
        icon("Back").performClick()
        nav("Saved").performClick()
        icon("Sort").performClick()
        text("Recently saved").assertIsDisplayed().performClick()
        text(studio.cards[0].title).assertIsDisplayed()
        capture("saved")
        compose.onNodeWithTag("filter-Videos").performScrollTo().performClick()
        text("No matches").assertIsDisplayed()
        compose.onNodeWithTag("filter-Albums").performScrollTo().performClick()
        text(studio.cards[0].title).performClick()
        icon("Copy link").assertDoesNotExist()
        icon("Share").assertIsDisplayed()
        icon("Download album").assertIsDisplayed().assertIsEnabled()
        icon("Remove from Saved").performClick()
        icon("Back").performClick()
        text("Nothing saved yet").assertIsDisplayed()
    }

    @Test fun coldAlbumHasDateAndFullScreenGestures() {
        start(studio.cards[0].key.link)
        assertEquals(1, studio.calls)
        assertEquals(1, studio.dateCalls)
        text("55 photos · " + studio.day.label()).assertIsDisplayed()
        icon("Photo 1 of 55").performClick()
        text("1 / 55").assertIsDisplayed()
        icon("Download photo").assertIsDisplayed().assertIsEnabled()
        icon("Download album").assertDoesNotExist()
        icon("Open original").assertIsDisplayed()
        capture("viewer")
        val pane = compose.onNode(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.PaneTitle))
        pane.performTouchInput { swipeLeft() }
        waitFor("2 / 55")
        pane.performTouchInput { doubleClick(center) }
        compose.waitForIdle()
        compose.onNode(hasStateDescription("Zoomed in")).assertExists()
        pane.performTouchInput { swipeLeft() }
        text("2 / 55").assertIsDisplayed()
        pane.performTouchInput { doubleClick(center) }
        compose.waitForIdle()
        compose.onNode(hasStateDescription("Fit to screen")).assertExists()
        pane.performTouchInput {
            pinch(center - Offset(50f, 0f), center - Offset(175f, 0f),
                center + Offset(50f, 0f), center + Offset(175f, 0f))
        }
        compose.waitForIdle()
        compose.onNode(hasStateDescription("Zoomed in")).assertExists()
        pane.performTouchInput { swipeRight() }
        text("2 / 55").assertIsDisplayed()
        pane.performTouchInput { doubleClick(center) }
        compose.waitForIdle()
        compose.onNode(hasStateDescription("Fit to screen")).assertExists()
        pane.performTouchInput { swipe(center, Offset(centerX, height * .92f), 350) }
        compose.waitForIdle()
        assertEquals(null, model.ui.value.open?.photo)
        icon("Close photo").assertDoesNotExist()
        icon("Photo 2 of 55").assertIsDisplayed()
    }

    @Test fun errorsRetryAndVideoNavigation() {
        studio.error = true
        start()
        compose.onNodeWithText("HTTP 403", substring = true).assertIsDisplayed()
        capture("retry")
        studio.error = false
        text("Try again").performClick()
        text(studio.cards[0].title).assertIsDisplayed()
        nav("Videos").performClick()
        capture("videos")
        text(studio.cards[1].title).assertIsDisplayed().performClick()
        icon("Download video").assertIsDisplayed().assertIsNotEnabled()
        icon("Copy link").assertDoesNotExist()
        icon("Share").assertIsDisplayed()
        capture("video")
        assertEquals(Kind.Video, model.ui.value.open?.card?.key?.kind)
        waitFor("Video unavailable")
        text("Video unavailable").assertIsDisplayed()
        icon("Save").performClick()
        icon("Remove from Saved").assertIsSelected()
        icon("Back").performClick()
        nav("Saved").performClick()
        text(studio.cards[1].title).assertIsDisplayed()
    }

    @Test fun missingDateHasIndependentRetry() {
        studio.dateError = true
        start(studio.cards[0].key.link)
        text("55 photos").assertIsDisplayed()
        studio.dateError = false
        icon("Retry date").performClick()
        text("55 photos · " + studio.day.label()).assertIsDisplayed()
        assertEquals(1, studio.calls)
        assertEquals(2, studio.dateCalls)
    }

    @Test fun pastedLinkBypassesTheSearchEndpoint() {
        start()
        val before = studio.calls
        nav("Search").performClick()
        compose.onNode(hasSetTextAction()).performTextInput(studio.cards.first().key.link)
        icon("Open link").performClick()
        text("55 photos · " + studio.day.label()).assertIsDisplayed()
        assertEquals(before + 1, studio.calls)
    }
    @Test fun backupAddsOnlyMissingItemsAndExplainsDeniedAccess() {
        start()
        nav("Saved").performClick()
        icon("Import or export").performClick()
        text("Export").assertIsNotEnabled()
        val old = studio.cards[0].copy(savedAt = 42L)
        compose.runOnIdle { model.importSaved { listOf(old) } }
        waitFor("Added 1 item.")
        compose.runOnIdle { model.importSaved { listOf(old.copy(savedAt = 9999L)) } }
        waitFor("No new items.")
        assertEquals(42L, studio.changes.value.items[old.key]?.savedAt)
        compose.runOnIdle { model.exportSaved { throw SecurityException("denied") } }
        waitFor("Access denied. Choose another file or folder.")
        compose.runOnIdle { model.exportSaved { SavedFiles.encode(it) } }
        waitFor("Backup saved.")
        text("Close").performClick()
        text(old.title).assertIsDisplayed()
    }
    @Test fun gallerySwipeSavedShortcutAndThemes() {
        start()
        capture("home")
        icon(studio.cards[0].title).performTouchInput { swipeLeft() }
        text(studio.cards[1].title).assertIsDisplayed()
        icon("Save " + studio.cards[1].title).performClick()
        icon("Unsave " + studio.cards[1].title).assertIsSelected()
        icon("View options").performClick()
        capture("options")
        text("Grid").performClick()
        text("Light").performClick()
        icon("Close").performClick()
        assertEquals(ThemeMode.Light, model.ui.value.display.theme)
        capture("tiles")
        icon("View options").performClick()
        text("List").performClick()
        icon("Close").performClick()
        assertEquals(Presentation.Rows, model.ui.value.display.layout)
        capture("list")
        nav("Saved").performClick()
        text(studio.cards[1].title).assertIsDisplayed()
    }

    @Test fun switchReadingLayoutAndReturnToSelectedPhoto() {
        start(studio.cards[0].key.link)
        icon("Photo grid").performClick()
        icon("Photo 5 of 55").assertIsDisplayed()
        capture("contact")
        icon("Photo 5 of 55").performClick()
        text("5 / 55").assertIsDisplayed()
        icon("Close photo").performClick()
        icon("Photo 5 of 55").assertIsDisplayed()
        icon("Read vertically").performClick()
        assertFalse(model.ui.value.display.contactSheet)
    }
}
