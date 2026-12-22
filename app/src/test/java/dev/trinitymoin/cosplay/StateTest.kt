package dev.trinitymoin.cosplay

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import java.time.LocalDate
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StateTest {
    private val card = Card(Key(Kind.Album, "album-one"))
    private val day = LocalDate.of(2026, 12, 18)
    private val photo = "https://static17.hentai-cosplay-xxx.com/upload/20260203/1/10/1.jpg"
    private val content = Detail("Studio", List(55) { photo.replace("1.jpg", "${it + 1}.jpg") })
    private val dateResult = CompletableDeferred<LocalDate>()
    private val albumResult = CompletableDeferred<Detail>()
    private val pages = mutableListOf<Int>()
    private val queries = mutableListOf<String>()
    private val savedState = SavedStateHandle()
    private var dates = 0
    private var reads = 0
    private var pageFailure: Failure? = null
    private var failWrite = false
    private val api = object : ViewerApi {
        override suspend fun page(listing: Listing, number: Int, refresh: Boolean): Page {
            pages += number
            queries += listing.query
            pageFailure?.let { throw it }
            return Page(listOf(card.copy(date = day)), true, false)
        }
        override suspend fun date(key: Key, refresh: Boolean): LocalDate { dates++; return dateResult.await() }
        override suspend fun detail(key: Key, refresh: Boolean): Detail { reads++; return albumResult.await() }
    }
    private val disk = object : LibraryStore {
        override val changes = MutableStateFlow(Library())
        override suspend fun configure(display: Display) { changes.value = changes.value.copy(display = display) }
        override suspend fun confirm() { changes.value = changes.value.copy(adult = true) }
        override suspend fun setSaved(item: Card, save: Boolean) {
            if (failWrite) throw java.io.IOException()
            changes.value = changes.value.copy(items = if (save) mapOf(item.key to item.copy(savedAt = 41)) else emptyMap())
        }
        override suspend fun addMissing(items: List<Card>): Int {
            val existing = changes.value.items
            val new = items.associateBy { it.key } - existing.keys
            changes.value = changes.value.copy(items = existing + new)
            return new.size
        }
        override suspend fun enrich(item: Card) {
            val old = changes.value.items[item.key] ?: return
            changes.value = Library(true, mapOf(item.key to item.copy(savedAt = old.savedAt)))
        }
    }
    private lateinit var vm: ViewerModel
    private val state get() = vm.ui.value

    @Before fun start() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        vm = ViewerModel(savedState, api, disk)
    }
    @After fun stop() {
        vm.viewModelScope.cancel()
        Dispatchers.resetMain()
    }
    private fun link() { vm.acceptLink(card.key.link); vm.confirm() }

    @Test fun noNetworkUntilConfirmationAndNoFeedOnDirectLink() {
        vm.acceptLink(card.key.link)
        assertEquals(Gate.Confirm, state.gate)
        assertEquals(0, reads + dates + queries.size)
        vm.confirm()
        assertEquals(1, dates)
        assertEquals(1, reads)
        assertTrue(queries.isEmpty())
        vm.back()
        assertEquals(1, queries.size)
    }

    @Test fun slowDateDoesNotBlockPhotosOrMoveEarlyBookmark() {
        link()
        vm.bookmark()
        albumResult.complete(content)
        assertEquals(55, state.open?.detail?.photos?.size)
        assertNull(state.open?.card?.date)
        dateResult.complete(day)
        assertEquals(day, state.open?.card?.date)
        val saved = state.saved.getValue(card.key)
        assertEquals(day, saved.date)
        assertEquals(photo, saved.cover)
        assertEquals(41L, saved.savedAt)
    }

    @Test fun dateFirstAndRemovalBeforePhotosCannotResurrectBookmark() {
        link()
        dateResult.complete(day)
        assertEquals(day, state.open?.card?.date)
        vm.bookmark()
        assertTrue(state.saved.isNotEmpty())
        vm.bookmark()
        albumResult.complete(content)
        assertTrue(state.saved.isEmpty())
        assertEquals(day, state.open?.card?.date)
    }

    @Test fun feedAndSavedDatesAvoidExtraLookup() {
        vm.confirm()
        vm.open(state.feed.cards.single())
        vm.bookmark()
        vm.back()
        vm.showSaved()
        vm.open(state.saved.getValue(card.key))
        assertEquals(0, dates)
        assertEquals(day, state.open?.card?.date)
    }

    @Test fun permissionOrDiskFailureCannotShowFalseSave() {
        link()
        failWrite = true
        vm.bookmark()
        assertEquals(SaveResult.Failed, state.open?.result)
        assertTrue(state.saved.isEmpty())
        failWrite = false
        vm.bookmark()
        assertTrue(card.key in state.saved)
    }

    @Test fun recoversNetworkAndTerminatesRepeatedPages() {
        pageFailure = Failure("offline")
        vm.confirm()
        assertTrue(state.feed.failure?.connection == true)
        pageFailure = null
        vm.reconnect()
        vm.more()
        vm.more()
        vm.more()
        assertFalse(state.feed.more)
        assertEquals(1, state.feed.cards.size)
        assertEquals(4, queries.size)
    }

    @Test fun searchDebouncesAndRestoresRank() = runTest {
        vm.confirm()
        vm.order(Order.Likes)
        vm.period(Period.Week)
        vm.search(true)
        vm.query("t")
        vm.query("tokyo")
        advanceTimeBy(321)
        assertFalse("t" in queries)
        assertEquals("tokyo", queries.last())
        vm.back()
        assertEquals(Listing(Order.Likes, Period.Week), state.listing)
    }

    @Test fun restoreReopensPhotoAndKeepsSavedParent() {
        vm.confirm()
        vm.showSaved()
        vm.open(card)
        albumResult.complete(content)
        vm.showPhoto(19)
        vm.viewModelScope.cancel()
        vm = ViewerModel(savedState, api, disk)
        assertEquals(19, state.open?.photo)
        assertTrue(vm.back())
        assertNull(state.open?.photo)
        assertTrue(vm.back())
        assertNull(state.open)
        assertTrue(state.showingSaved)
    }

    @Test fun resolutionWinsOverBitrateAndTrickStreamsAreExcluded() {
        val high = Rendition(1920, 1080, 4_000_000, 30f)
        val options = listOf(high.copy(width = 1280, height = 720, bitrate = 12_000_000),
            high.copy(width = 3840, height = 2160, preview = true), high, high.copy(fps = 60f))
        assertEquals(3, highest(options))
        assertEquals(1, highest(listOf(high, high.copy(bitrate = 5_000_000))))
        assertEquals(0, highest(listOf(high, high)))
        assertNull(highest(listOf(high.copy(preview = true))))
    }

    @Test fun zoomAndTimeBounds() {
        val size = androidx.compose.ui.unit.IntSize(300, 600)
        val point = androidx.compose.ui.geometry.Offset(510f, -430f)
        assertEquals(androidx.compose.ui.geometry.Offset.Zero, boundPan(point, 1f, size, 1f))
        assertEquals(androidx.compose.ui.geometry.Offset(150f, 0f), boundPan(point, 2f, size, 1f))
        assertEquals("1:02:03", timeLabel(3_723_000L))
    }
    @Test fun eachSectionOwnsItsRankingAndPages() {
        vm.confirm()
        vm.order(Order.Downloads)
        vm.period(Period.Month)
        val albumPage = state.feed
        val albumListing = state.listing
        vm.select(Section.Videos)
        assertEquals(Order.Videos, state.listing.order)
        vm.order(Order.PopularVideos)
        vm.more()
        val videos = state.feed
        val requests = queries.size
        vm.select(Section.Search)
        assertTrue(state.feed.cards.isEmpty())
        assertEquals(requests, queries.size)
        vm.back()
        assertEquals(Section.Videos, state.section)
        assertEquals(videos, state.feed)
        assertEquals(Order.PopularVideos, state.listing.order)
        vm.select(Section.Saved)
        vm.select(Section.Albums)
        assertEquals(albumPage, state.feed)
        assertEquals(albumListing, state.listing)
        assertEquals(requests, queries.size)
    }

    @Test fun badRefreshKeepsPreviousCards() {
        vm.confirm()
        val valid = state.feed.cards
        pageFailure = Failure("timeout")
        vm.refresh()
        assertEquals(valid, state.feed.cards)
        assertFalse(state.feed.loading)
        assertTrue(state.feed.failure?.connection == true)
        pageFailure = null
        vm.reconnect()
        assertEquals(listOf(1, 1, 1), pages)
        assertNull(state.feed.failure)
        assertEquals(valid, state.feed.cards)
        assertEquals(2, state.feed.next)
    }

    @Test fun retryResumesPaginationInsteadOfResettingTheFeed() {
        vm.confirm()
        pageFailure = Failure("timeout")
        vm.more()
        pageFailure = null
        vm.retryPage()
        assertEquals(listOf(1, 2, 2), pages)
        assertEquals(3, state.feed.next)
        assertNull(state.feed.failure)
    }

    @Test fun savedShortcutAndPresentationSurviveRecreation() {
        vm.confirm()
        vm.bookmark(card)
        assertTrue(card.key in state.saved)
        assertNull(state.open)
        vm.configure(Display(ThemeMode.Light, Presentation.Rows, true))
        vm.viewModelScope.cancel()
        vm = ViewerModel(savedState, api, disk)
        assertEquals(ThemeMode.Light, state.display.theme)
        assertEquals(Presentation.Rows, state.display.layout)
        assertTrue(state.display.contactSheet)
        vm.bookmark(card)
        assertFalse(card.key in state.saved)
        assertNull(state.open)
    }

    @Test fun transientHistorySharesMetadataWithoutPersistingTheList() {
        link()
        albumResult.complete(content)
        dateResult.complete(day)
        assertEquals(day, state.recent.single().date)
        vm.back()
        vm.open(card.copy(date = day))
        assertEquals(1, state.recent.size)
        vm.clearRecent()
        assertTrue(state.recent.isEmpty())
    }
}
