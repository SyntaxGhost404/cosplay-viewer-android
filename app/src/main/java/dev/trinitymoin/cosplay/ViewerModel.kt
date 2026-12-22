package dev.trinitymoin.cosplay

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

enum class Gate { Reading, Confirm, Ready }
enum class SaveResult { Saved, Removed, Failed }

data class Feed(
    val cards: List<Card> = emptyList(),
    val next: Int = 1,
    val loading: Boolean = false,
    val more: Boolean = true,
    val limited: Boolean = false,
    val repeated: Int = 0,
    val refreshFailed: Boolean = false,
    val failure: Failure? = null
) {
    fun append(page: Page): Feed {
        val known = cards.mapTo(hashSetOf()) { it.key }
        val fresh = page.cards.filter { known.add(it.key) }
        val repeated = if (fresh.isEmpty() && page.more) repeated + 1 else 0
        return Feed(cards + fresh, next + 1, more = page.more && next < 5000 && repeated < 2,
            limited = limited || page.limited, repeated = repeated)
    }
}

data class OpenPage(
    val card: Card,
    val detail: Detail? = null,
    val loading: Boolean = true,
    val failure: Failure? = null,
    val dateFailed: Boolean = false,
    val saving: Boolean = false,
    val result: SaveResult? = null,
    val photo: Int? = null
)

data class FileStatus(val message: String? = null, val busy: Boolean = false, val error: Boolean = false)

enum class Section(val label: String) { Albums("Albums"), Videos("Videos"), Search("Search"), Saved("Saved") }

data class ViewerState(
    val gate: Gate = Gate.Reading,
    val sessionOnly: Boolean = false,
    val saved: Map<Key, Card> = emptyMap(),
    val section: Section = Section.Albums,
    val display: Display = Display(),
    val displayTemporary: Boolean = false,
    val albumOrder: Order = Order.Recent,
    val albumPeriod: Period = Period.All,
    val videoOrder: Order = Order.Videos,
    val searchTerm: String = "",
    val recent: List<Card> = emptyList(),
    val saving: Set<Key> = emptySet(),
    val failedSave: Key? = null,
    val localOrder: LocalOrder = LocalOrder.Newest,
    val filter: MediaFilter = MediaFilter.All,
    val localSearch: Boolean = false,
    val localQuery: String = "",
    val feeds: Map<Section, Feed> = emptyMap(),
    val open: OpenPage? = null,
    val networkRevision: Int = 0,
    val files: FileStatus? = null,
    val invalidLink: Boolean = false
) {
    val showingSaved get() = section == Section.Saved
    val searching get() = if (showingSaved) localSearch else section == Section.Search
    val query get() = if (showingSaved) localQuery else searchTerm
    val listing get() = when (section) {
        Section.Videos -> Listing(order = videoOrder)
        Section.Search -> Listing(query = searchTerm)
        else -> Listing(order = albumOrder, period = albumPeriod)
    }
    val feed get() = feeds[section] ?: Feed()
}

// Keep identities and navigation in the saved state bundle. Lists, media,
// signed stream URLs and requests live only in memory.
class ViewerModel(
    private val state: SavedStateHandle,
    private val api: ViewerApi,
    private val library: LibraryStore
) : ViewModel() {
    private var pending = state.get<String>("link")?.let(Destination::parse)
    private var restorePhoto = state.get<Int>("photo")
    private val mutable = MutableStateFlow(ViewerState(
        section = Section.entries.find { it.name == state.get<String>("screen") }
            ?: if (state.get<Boolean>("saved") == true) Section.Saved else Section.Albums,
        albumOrder = Order.entries.find { it.code == state.get<String>("order") } ?: Order.Recent,
        videoOrder = Order.entries.find { it.code == state.get<String>("videoOrder") } ?: Order.Videos,
        albumPeriod = Period.entries.find { it.code == state.get<String>("period") } ?: Period.All,
        searchTerm = state["search"] ?: "",
        localSearch = state["localSearching"] ?: false,
        localQuery = state["localQuery"] ?: "",
        localOrder = LocalOrder.entries.firstOrNull { it.name == state.get<String>("localOrder") } ?: LocalOrder.Newest,
        filter = MediaFilter.entries.firstOrNull { it.name == state.get<String>("filter") } ?: MediaFilter.All
    ))
    val ui = mutable.asStateFlow()
    private var current: ViewerState
        get() = mutable.value
        set(value) { mutable.value = value }
    private var storageJob: Job? = null
    private val listJobs = mutableMapOf<Section, Job>()
    private var searchParent = Section.entries.find { it.name == state.get<String>("parent") } ?: Section.Albums
    private var configJob: Job? = null
    private var saveErrorJob: Job? = null
    private var detailJob: Job? = null
    private var dateJob: Job? = null
    private var feedbackJob: Job? = null
    private var confirmJob: Job? = null

    init { readLibrary() }

    fun readLibrary() {
        storageJob?.cancel()
        storageJob = viewModelScope.launch {
            library.changes.catch {
                current = current.copy(sessionOnly = true,
                    gate = if (current.gate == Gate.Reading) Gate.Confirm else current.gate)
            }.collect { data ->
                current = current.copy(saved = data.items, sessionOnly = false,
                    display = if (current.displayTemporary || configJob?.isActive == true) current.display else data.display)
                if (data.adult) enter()
                else if (current.gate == Gate.Reading) current = current.copy(gate = Gate.Confirm)
            }
        }
    }

    fun confirm() {
        if (confirmJob?.isActive == true || current.gate != Gate.Confirm) return
        confirmJob = viewModelScope.launch {
            try {
                library.confirm()
            } catch (error: Exception) {
                error.failure()
                current = current.copy(sessionOnly = true)
            }
            enter()
        }
    }

    private fun enter() {
        if (current.gate == Gate.Ready) return
        current = current.copy(gate = Gate.Ready)
        val destination = pending
        pending = null
        if (destination != null) navigate(destination) else ensurePage()
    }

    fun acceptLink(value: String) {
        val target = Destination.parse(value)
        if (target == null) {
            current = current.copy(invalidLink = true)
            return
        }
        restorePhoto = null
        state.remove<Int>("photo")
        current = current.copy(invalidLink = false, files = null)
        if (current.gate == Gate.Ready) navigate(target)
        else {
            pending = target
            state["link"] = value
        }
    }

    private fun navigate(target: Destination) = when (target) {
        Destination.Saved -> showSaved()
        is Destination.Open -> open(current.saved[target.key] ?: current.feeds.values.asSequence().flatMap { it.cards }.firstOrNull { it.key == target.key } ?: Card(target.key))
    }

    fun dismissInvalid() { current = current.copy(invalidLink = false) }

    private fun ensurePage() {
        if (current.showingSaved || current.open != null) return
        if (current.section == Section.Search && current.searchTerm.isBlank()) return
        val feed = current.feed
        if (feed.next == 1 && !feed.loading && feed.failure == null) more()
    }

    fun select(section: Section) {
        if (current.gate != Gate.Ready) return
        if (current.open != null) closeDetail()
        if (section == Section.Search && current.section != Section.Search) {
            searchParent = current.section
            state["parent"] = searchParent.name
        }
        state["screen"] = section.name
        current = current.copy(section = section, files = null)
        ensurePage()
    }

    fun showSaved() = select(Section.Saved)

    fun configure(value: Display) {
        current = current.copy(display = value, displayTemporary = false)
        configJob?.cancel()
        configJob = viewModelScope.launch {
            try {
                library.configure(value)
            } catch (e: Exception) {
                e.failure()
                current = current.copy(displayTemporary = true)
            }
        }
    }

    fun clearRecent() { current = current.copy(recent = emptyList()) }

    fun filePanel(status: FileStatus?) {
        current = current.copy(files = status)
    }

    private fun transfer(importing: Boolean, operation: suspend () -> String) {
        if (current.gate != Gate.Ready || current.files?.busy != false) return
        filePanel(FileStatus(busy = true))
        viewModelScope.launch {
            val result = try {
                FileStatus(withContext(Dispatchers.IO) { operation() })
            } catch (e: Exception) {
                e.failure()
                FileStatus(when (e) {
                    is SecurityException -> "Access denied. Choose another file or folder."
                    is IllegalArgumentException, is org.json.JSONException ->
                        if (importing) "Choose a valid Cosplay backup up to 8 MB." else "Backup exceeds 8 MB."
                    else -> if (importing) "Cannot import. Check the file and free space."
                        else "Cannot export. Choose another folder or free up space."
                }, error = true)
            }
            if (current.files?.busy == true) filePanel(result)
        }
    }

    fun exportSaved(write: (Collection<Card>) -> Unit) {
        val items = current.saved.values
        transfer(importing = false) {
            write(items)
            "Backup saved."
        }
    }

    fun importSaved(read: () -> List<Card>) = transfer(importing = true) {
        when (val count = library.addMissing(read())) {
            0 -> "No new items."
            1 -> "Added 1 item."
            else -> "Added $count items."
        }
    }

    fun localOrder(value: LocalOrder) {
        state["localOrder"] = value.name
        current = current.copy(localOrder = value)
    }

    fun filter(value: MediaFilter) {
        state["filter"] = value.name
        current = current.copy(filter = value)
    }

    fun order(value: Order) {
        if (value == current.listing.order) return
        if (value == Order.Videos || value == Order.PopularVideos) {
            state["videoOrder"] = value.code
            current = current.copy(videoOrder = value)
            if (current.section != Section.Videos) { select(Section.Videos); return }
        } else {
            state["order"] = value.code
            current = current.copy(albumOrder = value)
            if (current.section != Section.Albums) { select(Section.Albums); return }
        }
        reload()
    }

    fun period(value: Period) {
        if (value == current.albumPeriod) return
        state["period"] = value.code
        current = current.copy(albumPeriod = value)
        reload()
    }

    fun search(active: Boolean) {
        if (current.showingSaved) {
            state["localSearching"] = active
            current = current.copy(localSearch = active)
            if (!active) query("")
        } else select(if (active) Section.Search else searchParent)
    }

    fun query(raw: String) {
        val value = queryText(raw)
        if (current.showingSaved) {
            state["localQuery"] = value
            current = current.copy(localQuery = value)
        } else if (current.section == Section.Search && current.searchTerm != value) {
            state["search"] = value
            current = current.copy(searchTerm = value)
            reload(debounce = true)
        }
    }

    private fun setFeed(section: Section, feed: Feed) {
        current = current.copy(feeds = current.feeds + (section to feed))
    }

    private fun reload(debounce: Boolean = false) {
        val page = current.section
        listJobs[page]?.cancel()
        setFeed(page, Feed())
        if (page == Section.Search) {
            val query = current.searchTerm
            if (query.isBlank()) return
            if (query.codePoints().noneMatch { Character.isLetterOrDigit(it) }) {
                setFeed(page, Feed(more = false, failure = Failure("bad_query")))
                return
            }
        }
        more(debounce = debounce)
    }

    fun more(refresh: Boolean = false, debounce: Boolean = false) {
        val feed = current.feed
        val section = current.section
        if (section == Section.Saved || (section == Section.Search && current.searchTerm.isBlank())) return
        if (current.gate != Gate.Ready || feed.loading || !feed.more || (feed.failure != null && !refresh)) return
        val listing = current.listing
        setFeed(section, feed.copy(loading = true, failure = null))
        listJobs[section] = viewModelScope.launch {
            if (debounce) delay(320)
            try {
                val result = api.page(listing, feed.next, refresh)
                setFeed(section, feed.append(result))
            } catch (error: Exception) {
                setFeed(section, feed.copy(failure = error.failure()))
            }
        }
    }

    fun retryPage() {
        if (current.feed.refreshFailed) refresh() else more(refresh = true)
    }

    fun refresh() {
        val section = current.section
        if (section == Section.Saved || (section == Section.Search && current.searchTerm.isBlank())) return
        val old = current.feed
        val listing = current.listing
        listJobs[section]?.cancel()
        setFeed(section, old.copy(loading = true, failure = null))
        listJobs[section] = viewModelScope.launch {
            try {
                setFeed(section, Feed().append(api.page(listing, 1, refresh = true)))
            } catch (e: Exception) {
                setFeed(section, old.copy(loading = false, failure = e.failure(), refreshFailed = true))
            }
        }
    }

    fun open(card: Card) {
        if (current.gate != Gate.Ready) return
        val photo = restorePhoto
        restorePhoto = null
        closeDetail()
        state["link"] = card.key.link
        if (photo != null) state["photo"] = photo
        val saved = current.saved[card.key]
        current = current.copy(open = OpenPage(card.copy(
            date = card.date ?: saved?.date, cover = card.cover ?: saved?.cover
        ), photo = photo))
        requestDetail(false)
        requestDate(false)
    }

    private fun updatePage(key: Key, change: (OpenPage) -> OpenPage) {
        val page = current.open ?: return
        if (page.card.key == key) current = current.copy(open = change(page))
    }

    fun retryDetail() {
        requestDetail(true)
        requestDate(true)
    }

    private fun requestDetail(refresh: Boolean) {
        val key = current.open?.card?.key ?: return
        detailJob?.cancel()
        updatePage(key) { it.copy(loading = true, failure = null) }
        detailJob = viewModelScope.launch {
            try {
                val data = api.detail(key, refresh)
                updatePage(key) { view ->
                    val updated = view.card.copy(
                        title = data.title.ifBlank { view.card.title },
                        cover = view.card.cover ?: data.poster ?: data.photos.firstOrNull()
                    )
                    val photo = view.photo?.takeIf { it in data.photos.indices }
                    if (photo == null) state.remove<Int>("photo")
                    view.copy(card = updated, detail = data, loading = false, photo = photo)
                }
                current.open?.card?.takeIf { it.key == key }?.let { latest ->
                    current = current.copy(recent = (listOf(latest) + current.recent.filter { it.key != key }).take(12))
                }
                completeBookmark(key)
            } catch (error: Exception) {
                val failure = error.failure()
                updatePage(key) { it.copy(loading = false, failure = failure) }
            }
        }
    }

    fun requestDate(refresh: Boolean = true) {
        val page = current.open ?: return
        val key = page.card.key
        if (key.kind != Kind.Album || page.card.date != null || dateJob?.isActive == true) return
        updatePage(key) { it.copy(dateFailed = false) }
        dateJob = viewModelScope.launch {
            try {
                val day = api.date(key, refresh)
                updatePage(key) { it.copy(card = it.card.copy(date = day)) }
                current = current.copy(recent = current.recent.map { if (it.key == key) it.copy(date = day) else it })
                completeBookmark(key)
            } catch (error: Exception) {
                error.failure()
                updatePage(key) { it.copy(dateFailed = true) }
            }
        }
    }

    private suspend fun completeBookmark(key: Key) {
        val card = current.open?.card ?: return
        if (card.key == key && key in current.saved) {
            try { library.enrich(card) } catch (e: Exception) { e.failure() }
        }
    }

    fun bookmark() { current.open?.card?.let(::bookmark) }

    fun bookmark(card: Card) {
        val key = card.key
        if (key in current.saving || current.gate != Gate.Ready) return
        val saving = key !in current.saved
        current = current.copy(saving = current.saving + key, failedSave = null)
        if (current.open?.card?.key == key) feedbackJob?.cancel()
        updatePage(key) { it.copy(saving = true, result = null) }
        viewModelScope.launch {
            val event = try {
                library.setSaved(card, saving)
                if (saving) {
                    current.open?.card?.takeIf { it.key == key && it != card }?.let { library.enrich(it) }
                    SaveResult.Saved
                } else SaveResult.Removed
            } catch (error: Exception) {
                error.failure()
                SaveResult.Failed
            }
            current = current.copy(saving = current.saving - key)
            if (event == SaveResult.Failed) {
                current = current.copy(failedSave = key)
                saveErrorJob?.cancel()
                saveErrorJob = viewModelScope.launch {
                    delay(2400)
                    if (current.failedSave == key) current = current.copy(failedSave = null)
                }
            }
            updatePage(key) { it.copy(saving = false, result = event) }
            if (current.open?.card?.key == key) {
                feedbackJob = viewModelScope.launch {
                    delay(1500)
                    updatePage(key) { it.copy(result = null) }
                }
            }
        }
    }

    fun showPhoto(index: Int?) {
        val page = current.open ?: return
        if (index != null && index !in page.detail?.photos.orEmpty().indices) return
        state["photo"] = index
        current = current.copy(open = page.copy(photo = index))
    }

    private fun closeDetail() {
        detailJob?.cancel()
        dateJob?.cancel()
        feedbackJob?.cancel()
        state.remove<String>("link")
        state.remove<Int>("photo")
        current = current.copy(open = null)
    }

    fun back(): Boolean {
        when {
            current.files != null -> filePanel(null)
            current.invalidLink -> dismissInvalid()
            current.open?.photo != null -> showPhoto(null)
            current.open != null -> { closeDetail(); ensurePage() }
            current.searching -> search(false)
            current.section != Section.Albums -> select(Section.Albums)
            else -> return false
        }
        return true
    }

    fun reconnect() {
        if (current.gate != Gate.Ready) return
        current = current.copy(networkRevision = current.networkRevision + 1)
        if (current.feed.failure?.connection == true) retryPage()
        if (current.open?.failure?.connection == true) requestDetail(true)
        if (current.open?.dateFailed == true) requestDate()
    }
}
