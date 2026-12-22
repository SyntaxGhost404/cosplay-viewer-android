package dev.trinitymoin.cosplay

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import org.json.JSONObject

enum class ThemeMode(val label: String) { Dark("Dark"), Light("Light"), System("Device") }
enum class Presentation(val label: String) { Showcase("Gallery"), Tiles("Grid"), Rows("List") }
data class Display(
    val theme: ThemeMode = ThemeMode.Dark,
    val layout: Presentation = Presentation.Showcase,
    val contactSheet: Boolean = false
)
data class Library(
    val adult: Boolean = false,
    val items: Map<Key, Card> = emptyMap(),
    val display: Display = Display()
)

interface LibraryStore {
    val changes: Flow<Library>
    suspend fun confirm()
    suspend fun configure(display: Display)
    suspend fun setSaved(item: Card, save: Boolean)
    suspend fun enrich(item: Card)
    suspend fun addMissing(items: List<Card>): Int
}

private val Context.catalog by preferencesDataStore(name = "cosplay")
private val accepted = booleanPreferencesKey("adult")
private val theme = stringPreferencesKey("theme")
private val layout = stringPreferencesKey("layout")
private val contactSheet = booleanPreferencesKey("sheet")
private const val PREFIX = "bookmark/"

internal fun Card.stored(): String = JSONObject().apply {
    put("title", title)
    put("date", date?.toString())
    put("cover", Originals.cover(key.kind, cover))
    put("savedAt", savedAt)
}.toString()

internal fun readCard(id: String, raw: String?): Card? {
    if (raw == null) return null
    val parts = id.split('/')
    if (parts.size != 2) return null
    val key = Key.from(parts.first(), parts.last()) ?: return null
    return runCatching {
        val obj = JSONObject(raw)
        val savedAt = obj.getLong("savedAt")
        require(savedAt >= 0)
        val title = cleanTitle(obj.string("title").orEmpty()).ifBlank { Card(key).title }
        Card(key, title, parseDay(obj.string("date")), Originals.cover(key.kind, obj.string("cover")), savedAt)
    }.getOrNull()
}

class DeviceLibrary(context: Context) : LibraryStore {
    private val data = context.applicationContext.catalog
    override val changes = data.data.map { prefs ->
        val cards = buildMap {
            for ((field, value) in prefs.asMap()) {
                if (!field.name.startsWith(PREFIX)) continue
                val card = readCard(field.name.removePrefix(PREFIX), value as? String) ?: continue
                put(card.key, card)
            }
        }
        Library(prefs[accepted] == true, cards, Display(
            ThemeMode.entries.find { it.name == prefs[theme] } ?: ThemeMode.Dark,
            Presentation.entries.find { it.name == prefs[layout] } ?: Presentation.Showcase,
            prefs[contactSheet] == true
        ))
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    override suspend fun confirm() { data.edit { it[accepted] = true } }

    override suspend fun configure(display: Display) {
        data.edit {
            it[theme] = display.theme.name
            it[layout] = display.layout.name
            it[contactSheet] = display.contactSheet
        }
    }

    private fun field(key: Key): Preferences.Key<String> = stringPreferencesKey(PREFIX + key.id)

    override suspend fun setSaved(item: Card, save: Boolean) {
        data.edit { prefs ->
            val field = field(item.key)
            if (save) prefs[field] = item.copy(savedAt = System.currentTimeMillis()).stored()
            else prefs.remove(field)
        }
    }

    override suspend fun addMissing(items: List<Card>): Int {
        var imported = 0
        data.edit { prefs ->
            for (item in items) {
                val field = field(item.key)
                if (readCard(item.key.id, prefs[field]) == null) {
                    prefs[field] = item.stored()
                    imported++
                }
            }
        }
        return imported
    }

    // Late photo lists and publication dates can race a user's Remove tap.
    // Check membership inside the transaction and keep the original save time.
    override suspend fun enrich(item: Card) {
        data.edit { prefs ->
            val field = field(item.key)
            val old = readCard(item.key.id, prefs[field]) ?: return@edit
            prefs[field] = old.copy(
                title = item.title.ifBlank { old.title },
                cover = old.cover ?: item.cover,
                date = item.date ?: old.date
            ).stored()
        }
    }
}
