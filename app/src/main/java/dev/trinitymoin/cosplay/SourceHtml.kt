package dev.trinitymoin.cosplay

import java.time.DateTimeException
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** Reads data only. No embedded script or resource is executed or loaded. */
internal object SourceHtml {
    private val count = Regex("""^[\d,]+""")
    private val listedDay = Regex("""^(\d{4})/(\d{1,2})/(\d{1,2})\b""")
    private val resolution = Regex("""\b(?:(\d{2,5})x)?(\d{3,5})p?\b""", RegexOption.IGNORE_CASE)
    private val suffix = Regex("""\s+-\s+Hentai Cosplay\s*$""", RegexOption.IGNORE_CASE)
    private val whitespace = Regex("""\s+""")

    private fun Element.asset(name: String): String {
        val value = attr(name).trim()
        return if (value.startsWith("//")) "https:$value" else value
    }

    private fun card(item: Element): Card? {
        val key = item.select("a[href]").firstNotNullOfOrNull { anchor ->
            val href = anchor.asset("href")
            val link = if (href.startsWith("/")) ORIGIN + href else href
            (Destination.parse(link) as? Destination.Open)?.key
        } ?: return null
        val image = item.selectFirst("img")
        val title = cleanTitle(item.selectFirst(".image-list-item-title a")?.text().orEmpty())
            .ifBlank { cleanTitle(image?.attr("alt").orEmpty()) }
            .ifBlank { Card(key).title }
        val date = listedDay.find(item.selectFirst(".image-list-item-regist-date")?.text().orEmpty())?.let {
            val (year, month, day) = it.destructured
            try { LocalDate.of(year.toInt(), month.toInt(), day.toInt()) }
            catch (_: DateTimeException) { null }
        }
        val cover = image?.let {
            listOf("data-original", "data-src", "src").firstNotNullOfOrNull { name ->
                Originals.fromPreview(key.kind, image.asset(name))
            }
        }
        return Card(key, title, date, cover)
    }

    fun page(html: String, number: Int): Page {
        val doc = Jsoup.parse(html)
        // The source reuses IDs across sections. Only the main heading lacks
        // a “Read more” link. Never fill an empty search with sidebar cards.
        val sections = doc.select("div[id=post_list_title], ul[id=image-list]")
        val index = sections.indexOfFirst { it.normalName() == "div" && it.selectFirst("a") == null }
        if (index == -1) throw Failure("unreadable")
        val stats = sections[index].selectFirst(".immoral_all_items")?.text().orEmpty()
        val total = count.find(stats)?.value?.replace(",", "")?.toLongOrNull()
        val list = sections.getOrNull(index + 1)?.takeIf { it.normalName() == "ul" }
        if (list == null && total != 0L) throw Failure("unreadable")
        val rows = list?.children().orEmpty().filter { it.normalName() == "li" }
        val cards = rows.mapNotNull(::card).distinctBy(Card::key)
        if (cards.isEmpty()) {
            if (rows.isNotEmpty() || (list?.childrenSize() ?: 0) > 0 || !list?.text().isNullOrEmpty() ||
                (number == 1 && total != null && total > 0)) throw Failure("unreadable")
            return Page(emptyList(), false, false)
        }
        val more = number < MAX_PAGE && doc.select("link[rel][href]").any {
            it.attr("href").isNotBlank() && it.attr("rel").split(whitespace).any { rel -> rel.equals("next", true) }
        }
        val limited = more && cards.size <= 5 && total != null && total > number * 20L
        return Page(cards, more, limited)
    }

    fun detail(key: Key, html: String): Detail {
        val doc = Jsoup.parse(html)
        return if (key.kind == Kind.Album) album(doc) else video(doc)
    }

    private fun album(doc: Document): Detail {
        val story = doc.selectFirst("amp-story") ?: throw Failure("unreadable")
        var folder = Originals.fromPreview(Kind.Album, story.asset("poster-portrait-src"))?.substringBeforeLast('/')
        val photos = linkedSetOf<String>()
        for (image in story.select("amp-img")) {
            val url = listOf("src", "data-original", "data-src").firstNotNullOfOrNull {
                Originals.cover(Kind.Album, image.asset(it))
            } ?: continue
            val parent = url.substringBeforeLast('/')
            if (folder == null) folder = parent
            if (folder == parent) photos.add(url)
        }
        if (photos.isEmpty()) throw Failure("unreadable")
        return Detail(cleanTitle(story.attr("title")), photos.toList())
    }

    private fun video(doc: Document): Detail {
        val player = doc.selectFirst("video#video_1") ?: doc.selectFirst("video") ?: throw Failure("unreadable")
        val sources = (listOf(player) + player.select("source")).mapNotNull { element ->
            val url = Originals.stream(element.asset("src"))
                ?: Originals.stream(element.asset("data-src")) ?: return@mapNotNull null
            val label = listOf("data-res", "res", "data-quality", "label")
                .firstNotNullOfOrNull { element.attr(it).takeIf(String::isNotBlank) }.orEmpty()
            val size = resolution.find(label)?.groupValues
            val width = size?.get(1)?.toIntOrNull() ?: 0
            val height = size?.get(2)?.toIntOrNull() ?: when {
                label.contains("8k", true) -> 4320
                label.contains("4k", true) -> 2160
                else -> 0
            }
            val bitrate = element.attr("data-bitrate").toIntOrNull() ?: 0
            url to Rendition(width, height, bitrate, 0f)
        }
        val best = highest(sources.map { it.second }) ?: throw Failure("unreadable")
        val title = doc.selectFirst("h1#post_title")?.text() ?: doc.title().replace(suffix, "")
        val poster = Originals.fromPreview(Kind.Video, player.asset("poster"))
        return Detail(cleanTitle(title), poster = poster, stream = sources[best].first)
    }

    // The media folder date is unrelated to publication. Match only the
    // requested post and retain its calendar date in the publisher's zone.
    fun date(key: Key, html: String): LocalDate {
        for (script in Jsoup.parse(html).select("script[type]")) {
            if (!script.attr("type").trim().equals("application/ld+json", true)) continue
            val data = try { JSONTokener(script.data()).nextValue() } catch (_: JSONException) { continue }
            val posts = (data as? JSONObject)?.optJSONArray("@graph") ?: (data as? JSONArray)
                ?: JSONArray().put(data)
            for (i in 0 until posts.length()) {
                val post = posts.optJSONObject(i) ?: continue
                if (post.string("@type") != "BlogPosting") continue
                val link = post.string("url") ?: post.optJSONObject("mainEntityOfPage")?.string("@id")
                if (link?.removeSuffix("/") != key.link.removeSuffix("/")) continue
                parseDay(post.string("datePublished")?.substringBefore('T'))?.let { return it }
            }
        }
        throw Failure("unreadable")
    }
}
