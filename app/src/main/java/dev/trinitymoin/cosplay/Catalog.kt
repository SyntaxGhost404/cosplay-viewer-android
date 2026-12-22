package dev.trinitymoin.cosplay

import java.net.URI
import java.text.Normalizer
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal const val SOURCE_HOST = "hentai-cosplay-xxx.com"
internal const val ORIGIN = "https://$SOURCE_HOST"
private val slugPattern = Regex("[a-z0-9_-]{1,320}")

enum class Kind(val path: String) { Album("album"), Video("video") }

data class Key(val kind: Kind, val slug: String) {
    init { require(slugPattern.matches(slug)) }
    val id get() = "${kind.path}/$slug"
    val link get() = if (kind == Kind.Album) "$ORIGIN/image/$slug/" else "$ORIGIN/video/$slug/"
    val detailUrl get() = if (kind == Kind.Album) "$ORIGIN/story/$slug/" else link

    companion object {
        fun from(kind: String, slug: String): Key? {
            if (!slugPattern.matches(slug)) return null
            return Kind.entries.find { it.path == kind }?.let { Key(it, slug) }
        }
    }
}

sealed interface Destination {
    data object Saved : Destination
    data class Open(val key: Key) : Destination

    companion object {
        fun parse(value: String): Destination? {
            if (value.length > 4096) return null
            val url = runCatching { URI(value.trim()) }.getOrNull() ?: return null
            if (url.userInfo != null) return null
            val path = url.rawPath.orEmpty().lowercase(Locale.ROOT).removeSuffix("/")
            if (url.scheme.equals("cosplay", true) && url.host.equals("library", true) &&
                url.port == -1 && path == "/saved") return Saved
            if (!url.scheme.equals("https", true) || url.port !in listOf(-1, 443) ||
                !url.host.equals(SOURCE_HOST, true)) return null
            val parts = path.removePrefix("/").split('/')
            if (parts.size != 2) return null
            val kind = when (parts.first()) {
                "image", "story" -> Kind.Album
                "video" -> Kind.Video
                else -> return null
            }
            return Key.from(kind.path, parts.last())?.let(::Open)
        }
    }
}

enum class Order(val code: String, val label: String, val ranged: Boolean = false) {
    Recent("recent", "Most recent"),
    Popular("popular", "Most popular"),
    Downloads("downloads", "Most downloaded", true),
    Likes("likes", "Most liked", true),
    Bookmarks("bookmarks", "Most bookmarked", true),
    RecentPopular("recently-popular", "Recently popular"),
    RecentDownloads("recent-downloads", "Recent downloads"),
    RecentLikes("recent-likes", "Recent likes"),
    RecentBookmarks("recent-bookmarks", "Recent bookmarks"),
    Videos("videos", "Most recent videos"),
    PopularVideos("popular-videos", "Most popular videos")
}

enum class Period(val code: String, val label: String) {
    All("all", "All time"), Day("day", "Today"), Week("week", "This week"),
    Month("month", "This month"), Year("year", "This year")
}
enum class LocalOrder(val label: String) {
    Newest("Recently saved"), Oldest("First saved"), AZ("Title A to Z"), ZA("Title Z to A")
}
enum class MediaFilter(val label: String, val kind: Kind?) {
    All("All", null), Albums("Albums", Kind.Album), Videos("Videos", Kind.Video)
}

data class Listing(val order: Order = Order.Recent, val period: Period = Period.All, val query: String = "")
data class Card(
    val key: Key,
    val title: String = key.slug.replace(Regex("[-_]+"), " ").trim(),
    val date: LocalDate? = null,
    val cover: String? = null,
    val savedAt: Long = 0
)
data class Page(val cards: List<Card>, val more: Boolean, val limited: Boolean)
data class Detail(val title: String, val photos: List<String> = emptyList(), val poster: String? = null, val stream: String? = null)

fun LocalDate.label(): String = format(DateTimeFormatter.ofPattern("d MMM uuuu", Locale.getDefault()))

fun queryText(value: String): String = value.replace(Regex("[\\p{Cc}\\s\\p{Z}]+"), " ")
    .trim().take(80).trimEnd { it.isHighSurrogate() || it.isWhitespace() }

private val symbols = Regex("[\\x{1F000}-\\x{1FAFF}\\u2300-\\u23FF\\u2600-\\u27BF\\u2B00-\\u2BFF\\u200D\\uFE0E\\uFE0F\\u20E3\\u00A9\\u00AE\\u2122\\u3030\\u303D\\u3297\\u3299]")
private val separator = Regex("(?<![\\p{L}\\p{N}])[-\\p{Pd}\\u2212]+|[-\\p{Pd}\\u2212]+(?![\\p{L}\\p{N}])")

fun cleanTitle(raw: String): String = raw.replace(symbols, "")
    .replace(separator, " ")
    .replace(Regex("[\\p{Pd}\\u2212]"), "-")
    .replace(Regex("[\\p{Cc}\\p{Cf}\\p{Z}\\s]+"), " ")
    .trim().take(300).trimEnd { it.isHighSurrogate() || it.isWhitespace() }

fun savedList(cards: Collection<Card>, order: LocalOrder, filter: MediaFilter, query: String): List<Card> {
    fun String.normalize() = Normalizer.normalize(this, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
    val term = query.normalize()
    val list = cards.filter { (filter.kind == null || it.key.kind == filter.kind) && (term.isBlank() || term in it.title.normalize()) }
    val byAge = compareByDescending<Card> { it.savedAt }.thenBy { it.key.id }
    val byTitle = compareBy<Card> { it.title.normalize() }
    return list.sortedWith(when (order) {
        LocalOrder.Newest -> byAge
        LocalOrder.Oldest -> byAge.reversed()
        LocalOrder.AZ -> byTitle.then(byAge)
        LocalOrder.ZA -> byTitle.reversed().then(byAge)
    })
}
