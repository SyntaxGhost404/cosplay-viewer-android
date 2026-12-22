package dev.trinitymoin.cosplay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow

// Original geometric costume studies used only by the device tests.
// No network content or personal library entries enter a screenshot.
private fun study(context: Context, index: Int): String {
    val file = File(context.cacheDir, "mask-$index.png")
    if (!file.exists()) {
        val bitmap = Bitmap.createBitmap(720, 960, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val ink = Color.rgb(20, 22, 22)
        val white = Color.rgb(239, 239, 235)
        val mint = Color.rgb(94, 212, 150)
        val red = Color.rgb(238, 77, 98)
        val mid = Color.rgb(74, 79, 78)
        val bg = listOf(mint, red, white, mid, ink, red)[index % 6]
        val fg = when (index % 6) { 0, 2, 5 -> ink; else -> white }
        val accent = if (index % 2 == 0) red else mint
        canvas.drawColor(bg)
        fun polygon(color: Int, vararg points: Int) {
            val path = Path()
            path.moveTo(points[0].toFloat(), points[1].toFloat())
            for (i in 2 until points.size step 2) path.lineTo(points[i].toFloat(), points[i + 1].toFloat())
            path.close()
            paint.color = color
            canvas.drawPath(path, paint)
        }
        polygon(if (bg == ink) mid else Color.argb(36, 0, 0, 0), 0, 540, 720, 30, 720, 960, 0, 960)
        canvas.translate(360f, 495f)
        canvas.rotate(listOf(-10f, 14f, 0f, 8f, -16f, 12f)[index % 6])
        for (sign in intArrayOf(-1, 1)) {
            canvas.save()
            canvas.scale(sign * 1f, 1f)
            when (index % 3) {
                0 -> {
                    polygon(fg, -1,-140, 88,-118, 270,-350, 252,-36, 215,74, 0,296)
                    polygon(bg, 126,-111, 238,-267, 204,-63)
                    polygon(accent, 0,166, 196,78, 92,202, 0,285)
                    polygon(bg, 24,58, 205,-18, 148,70, 55,89)
                    polygon(ink, -1,190, 49,182, 0,222)
                    polygon(bg, -1,-118, 32,-81, 0,17)
                }
                1 -> {
                    for (i in 0..4) {
                        canvas.rotate(11f)
                        polygon(fg, 0,100, 34,-80, 54,-380, 90,-250, 74,-88)
                    }
                    canvas.rotate(-55f)
                    polygon(fg, -1,-92, 282,-113, 215,75, 106,104, 0,223)
                    polygon(bg, 27,-21, 181,-58, 127,12, 42,26)
                    polygon(accent, 5,-65, 124,-151, 36,-70, 0,-9)
                    polygon(accent, 35,73, 201,27, 110,89)
                }
                else -> {
                    polygon(fg, -1,295, 173,156, 229,-146, 0,-252)
                    polygon(fg, 129,-176, 285,-279, 246,-114, 195,-68)
                    polygon(bg, 17,-63, 191,-91, 175,50, 63,124)
                    polygon(accent, 10,-23, 189,-68, 144,-11, 29,31)
                    polygon(bg, 0,36, 110,144, 0,243)
                    polygon(accent, 0,64, 36,143, 0,213)
                }
            }
            canvas.restore()
        }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    return file.toURI().toString()
}

class Studio(context: Context) : ViewerApi, LibraryStore {
    private val images = List(6) { study(context, it) }
    val day: LocalDate = LocalDate.of(2026, 12, 18)
    val cards = listOf("Silver Fox · Winter studio", "Carnival · Velvet feathers", "Knight · Paper armour",
        "Forest spirit", "After dark", "Crimson guard").mapIndexed { i, title ->
        Card(Key(if (i == 1) Kind.Video else Kind.Album, "study-$i"), title, day.minusDays(i.toLong()), images[i])
    }
    override val changes = MutableStateFlow(Library())
    var calls = 0
    var dateCalls = 0
    var error = false
    var dateError = false
    override suspend fun configure(display: Display) { changes.value = changes.value.copy(display = display) }
    override suspend fun confirm() { changes.value = changes.value.copy(adult = true) }
    override suspend fun setSaved(item: Card, save: Boolean) {
        val items = changes.value.items.toMutableMap()
        if (save) items[item.key] = item.copy(savedAt = 1_797_595_200_000L + items.size)
        else items.remove(item.key)
        changes.value = changes.value.copy(items = items)
    }
    override suspend fun addMissing(items: List<Card>): Int {
        val existing = changes.value.items
        val new = items.associateBy { it.key } - existing.keys
        changes.value = changes.value.copy(items = existing + new)
        return new.size
    }
    override suspend fun enrich(item: Card) {
        val previous = changes.value.items[item.key] ?: return
        changes.value = Library(true, changes.value.items + (item.key to item.copy(savedAt = previous.savedAt)))
    }
    override suspend fun page(listing: Listing, number: Int, refresh: Boolean): Page {
        calls++
        if (error) throw Failure("blocked", 403)
        val videos = listing.order in listOf(Order.Videos, Order.PopularVideos)
        return Page(cards.filter { it.title.contains(listing.query, true) && (!videos || it.key.kind == Kind.Video) }, false, false)
    }
    override suspend fun detail(key: Key, refresh: Boolean): Detail {
        calls++
        val card = cards.first { it.key == key }
        if (key.kind == Kind.Video) return Detail(card.title, poster = card.cover)
        return Detail(card.title, List(55) { images[it % 6] + "#$it" })
    }
    override suspend fun date(key: Key, refresh: Boolean): LocalDate {
        dateCalls++
        if (dateError) throw Failure("unreachable")
        return day
    }
}
