package dev.trinitymoin.cosplay

import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SourceHtmlTest {
    private val album = Key(Kind.Album, "example")
    private val video = Key(Kind.Video, "clip")
    private val base = "https://static17.hentai-cosplay-xxx.com/upload/20260101/401/100123/"
    private val poster = "https://static03.videos-uploader.com/video/2026/1122/ABC/"
    private val stream = "https://video03.videos-uploader.com/video/2026/1122/ABC/"
    private val heading = """<div id="post_list_title">Images <span class="immoral_all_items">3,000</span></div>"""
    private val sidebar = """
        <div id=post_list_title>Related <a>Read more</a></div>
        <ul id=image-list><li><a href="/image/unrelated/">Other</a></li></ul>
    """
    private val row = """
        <li>
            <a href="https://example.org/image/other/"><img data-src="${base}p=160x200/6.webp" alt="Other"></a>
            <p class="image-list-item-title"><a href="/image/example/">One &amp; <b>two</b></a></p>
            <p class="image-list-item-regist-date"><span>2026/12/8</span></p>
        </li>
    """

    @Test fun listingFiltersSidebarDuplicatesAndUntrustedItems() {
        val html = """
            <link rel="alternate NEXT" href="/search/page/2/">
            $sidebar
            $heading
            <ul id=image-list>$row<li>Ad</li>$row</ul>
            $sidebar
        """
        val page = SourceHtml.page(html, 1)
        assertEquals(Card(album, "One & two", LocalDate.of(2026, 12, 8), base + "6.webp"), page.cards.single())
        assertTrue(page.more)
        assertTrue(page.limited)
        val end = SourceHtml.page(html, MAX_PAGE)
        assertFalse(end.more)
        assertFalse(end.limited)
    }

    @Test fun emptySearchAndInvalidPagesAreDifferent() {
        val empty = heading.replace("3,000", "0") + sidebar
        assertEquals(Page(emptyList(), false, false), SourceHtml.page(empty, 1))
        assertEquals(Page(emptyList(), false, false), SourceHtml.page(heading + "<ul id=image-list></ul>", 2))
        for (body in listOf("", sidebar, heading + sidebar, heading + "<ul id=image-list><li>Unknown</li></ul>",
            heading + "<ul id=image-list></ul>", "<script>$heading<ul id=image-list>$row</ul></script>")) {
            assertThrows(Failure::class.java) { SourceHtml.page(body, 1) }
        }
    }

    @Test fun videoCardPromotesPosterAndHandlesMissingTitle() {
        val html = """
            $heading <ul id=image-list>
            <li><a href="//$SOURCE_HOST/video/clip/"><img src="${poster}p=700/image-001.jpg" alt="Clip"></a>
            <span class="image-list-item-regist-date">2023/2/29</span></li>
            </ul>
        """
        val card = SourceHtml.page(html, 1).cards.single()
        assertEquals(Card(video, "Clip", null, poster + "image-001.jpg"), card)
    }

    @Test fun longStoryMaintainsEveryOriginalInReadingOrder() {
        val files = List(1626) { "$base${it + 1}.webp" }
        val pages = files.joinToString("") { "<amp-story-page><amp-img src='$it'></amp-img></amp-story-page>" }
        val html = """<amp-story title="Example" poster-portrait-src="${base}p=200/1.webp">$pages</amp-story>"""
        val detail = SourceHtml.detail(album, html)
        assertEquals(files, detail.photos)
        assertEquals("Example", detail.title)
    }

    @Test fun storyRejectsResizesAndRelatedImagesOutsideTheOriginalFolder() {
        val original = base + "3.webp"
        val alt = base.replace("100123", "300123")
        val html = """
            <amp-story title="A &amp; B" poster-portrait-src="${base}p=300/1.webp">
                <amp-img src="${alt}1.webp"></amp-img>
                <amp-img src="${base}p=150/2.webp" data-original="$original"></amp-img>
                <amp-img src="$original"></amp-img>
                <amp-img src="${base}p=150/5.webp"></amp-img>
                <amp-img data-src="${base.removePrefix("https:")}4.jpg"></amp-img>
            </amp-story>
            <amp-img src="${base}6.webp"></amp-img>
        """
        val detail = SourceHtml.detail(album, html)
        assertEquals("A & B", detail.title)
        assertEquals(listOf(original, base + "4.jpg"), detail.photos)
        for (bad in listOf("p=50/1.jpg", "../1.jpg", "x.jpg", "4.jpg?size=small")) {
            assertNull(Originals.cover(Kind.Album, base + bad))
        }
        assertNull(Originals.cover(Kind.Album, base.replace("17.", "17.fake.") + "1.jpg"))
        assertThrows(Failure::class.java) {
            SourceHtml.detail(album, "<amp-story><amp-img src='${base}p=150/5.webp'></amp-img></amp-story>")
        }
    }

    @Test fun signedVideoUsesTheLargestCompleteSourceInTheMainPlayer() {
        val html = """
            <title>Clip - Hentai Cosplay</title>
            <video src="${stream}ad.m3u8"></video>
            <video id=video_1 poster="${poster}p=700/image-001.jpg">
              <source src="${stream}small.m3u8" data-res="1920x1080" data-bitrate="9000">
              <source data-src="${stream}full.m3u8" label="4K" data-bitrate="3000">
              <source src="${stream}best.m3u8?sig=ab%2Fc&amp;t=1" data-quality="2160p" data-bitrate="4500">
              <source src="https://example.org/not-media.m3u8" res="8K">
            </video>
        """
        val result = SourceHtml.detail(video, html)
        assertEquals("Clip", result.title)
        assertEquals(stream + "best.m3u8?sig=ab%2Fc&t=1", result.stream)
        assertEquals(poster + "image-001.jpg", result.poster)
        assertNull(JSONObject(Card(video, cover = result.stream).stored()).string("cover"))
        assertThrows(Failure::class.java) {
            SourceHtml.detail(video, "<video src='${stream.replace("video03.", "video03.fake.")}x.m3u8'></video>")
        }
    }

    @Test fun publicationDateBelongsToThisPostInLocalTime() {
        val html = """
            <script type="application/ld+json">not JSON</script>
            <script type="application/ld+json">{"@graph":[
              {"@type":"BlogPosting","url":"$ORIGIN/image/other/","datePublished":"2026-09-01"},
              {"@type":"BlogPosting","url":"${album.link}","datePublished":"2026-02-29"},
              {"@type":"BlogPosting","mainEntityOfPage":{"@id":"${album.link.dropLast(1)}"},
               "datePublished":"2026-12-18T01:05:02+0900"}
            ]}</script>
        """
        assertEquals(LocalDate.of(2026, 12, 18), SourceHtml.date(album, html))
        assertThrows(Failure::class.java) { SourceHtml.date(Key(Kind.Album, "missing"), html) }
    }
}
