package dev.trinitymoin.cosplay

import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CatalogTest {
    private val album = Key(Kind.Album, "example")
    private val video = Key(Kind.Video, "example")
    private val base = "https://static17.hentai-cosplay-xxx.com/upload/20260101/401/100123/"

    @Test fun routesAreCanonicalAndHostBound() {
        assertEquals("album/example", album.id)
        assertEquals("$ORIGIN/image/example/", album.link)
        assertEquals("$ORIGIN/story/example/", album.detailUrl)
        assertEquals(Destination.Open(album), Destination.parse("$ORIGIN/IMAGE/EXAMPLE/?x=1"))
        assertEquals(Destination.Open(album), Destination.parse(album.detailUrl))
        assertEquals(Destination.Open(video), Destination.parse(video.link))
        assertEquals(Destination.Saved, Destination.parse("cosplay://library/saved"))
        for (s in listOf("$ORIGIN.evil/image/a", "$ORIGIN@bad.example/image/a",
            "$ORIGIN/image/../x", "$ORIGIN/image/a%2fb", "$ORIGIN/image/", "$ORIGIN/image/a/b",
            "$ORIGIN:8080/image/example", album.link.replace("https:", "http:"),
            "cosplay://other/saved", "cosplay://library:8080/saved", "$ORIGIN/saved", "$ORIGIN/album/a")) {
            assertNull(s, Destination.parse(s))
        }
    }

    @Test fun filtersGenerateCanonicalPaths() {
        val routes = listOf("search", "ranking", "ranking-download", "ranking-like", "ranking-bookmark",
            "recently", "recently-download", "recently-like", "recently-bookmark", "search-video", "ranking-video")
        assertEquals(routes.size, Order.entries.size)
        for ((order, path) in Order.entries.zip(routes)) {
            assertEquals("$ORIGIN/$path/", endpoint(Listing(order), 1).toString())
            for (period in Period.entries) {
                val range = if (order.ranged && period != Period.All) "type/${period.code}/" else ""
                assertEquals("$ORIGIN/$path/${range}page/3/", endpoint(Listing(order, period), 3).toString())
            }
        }
        val search = endpoint(Listing(query = "春 & tea + 1/?#"), 1)
        assertEquals("/search/keyword/%E6%98%A5+%26+tea+%2B+1%2F%3F%23/", search.encodedPath)
        assertNull(search.query)
        assertEquals("/search/keyword/blue+sky/page/2/", endpoint(Listing(query = "blue sky"), 2).encodedPath)
        assertThrows(IllegalArgumentException::class.java) { endpoint(Listing(), 5001) }
        assertThrows(IllegalArgumentException::class.java) { endpoint(Listing(), 0) }
        assertThrows(Failure::class.java) { endpoint(Listing(query = ".."), 1) }
    }

    @Test fun titlesDatesAndUnicodeBoundaries() {
        assertEquals("A B", cleanTitle("A \u2014 B\u2764\ufe0f"))
        assertEquals("Role-play", cleanTitle("Role-play"))
        assertEquals("a".repeat(79), queryText("a".repeat(79) + "\uD840\uDC00"))
        assertEquals("one two", queryText(" one\n  two "))
        assertNull(parseDay("2026-02-29"))
        assertEquals(LocalDate.of(2024, 2, 29), parseDay("2024-02-29"))
    }


    @Test fun savedRecordsKeepPublicationAndSaveDatesSeparate() {
        val card = Card(album, "Another", LocalDate.of(2026, 12, 18), base + "1.jpg", 417)
        assertEquals(card, readCard(album.id, card.stored()))
        assertNull(readCard(album.id, "bad"))
        val cards = listOf(card, Card(video, "Clip", savedAt = 418))
        assertEquals(video, savedList(cards, LocalOrder.Newest, MediaFilter.All, "").first().key)
        assertEquals(album, savedList(cards, LocalOrder.Oldest, MediaFilter.All, "").first().key)
        assertEquals(album, savedList(cards, LocalOrder.AZ, MediaFilter.Albums, "AN").single().key)
        assertEquals(video, savedList(cards, LocalOrder.ZA, MediaFilter.Videos, "").single().key)
    }
    @Test fun portableSavedFilesValidateAllRowsBeforeImport() {
        val one = Card(album, "Silver", LocalDate.of(2026, 1, 2), base + "3.webp", 42L)
        val two = Card(video, "Studio", savedAt = 1000L)
        val bytes = SavedFiles.encode(listOf(two, one, two))
        assertEquals(listOf(one, two), SavedFiles.decode(bytes.inputStream()))
        assertFalse(String(bytes).contains("adult"))
        val unsafe = String(bytes).replace(video.slug, "../escape")
        assertThrows(IllegalArgumentException::class.java) { SavedFiles.decode(unsafe.byteInputStream()) }
        val future = String(bytes).replace("\"version\":1", "\"version\":2")
        assertThrows(IllegalArgumentException::class.java) { SavedFiles.decode(future.byteInputStream()) }
        assertThrows(IllegalArgumentException::class.java) {
            SavedFiles.decode(ByteArray(8 * 1024 * 1024 + 1).inputStream())
        }
    }

    @Test fun aBackupCannotAddUntrustedMediaOrStreams() {
        val unsafe = Card(video, "Clip", cover = "https://example.org/not-a-cover", savedAt = 20)
        assertNull(SavedFiles.decode(SavedFiles.encode(listOf(unsafe)).inputStream()).single().cover)
        val data = JSONObject(String(SavedFiles.encode(listOf(unsafe))))
        data.getJSONArray("items").getJSONObject(0).put("cover", "file:///phone/private")
        assertNull(SavedFiles.decode(data.toString().byteInputStream()).single().cover)
    }
}
