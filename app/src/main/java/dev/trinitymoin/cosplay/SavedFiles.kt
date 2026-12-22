package dev.trinitymoin.cosplay

import android.content.ContentResolver
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONObject

// Only portable bookmark fields. Never include the confirmation, search terms,
// playback credentials or media. Parse and validate everything before writing.
internal object SavedFiles {
    private const val name = "cosplay-viewer.saved"
    private const val limit = 8 * 1024 * 1024

    fun encode(items: Collection<Card>): ByteArray {
        val array = JSONArray()
        for (item in items.sortedBy { it.key.id }) {
            array.put(JSONObject(item.stored()).put("kind", item.key.kind.path).put("slug", item.key.slug))
        }
        val bytes = JSONObject().put("format", name).put("version", 1).put("items", array)
            .toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= limit)
        return bytes
    }

    fun decode(input: InputStream): List<Card> {
        val buffer = ByteArray(8192)
        val bytes = ByteArrayOutputStream()
        while (true) {
            val count = input.read(buffer)
            if (count == -1) break
            require(count > 0 && bytes.size() + count <= limit)
            bytes.write(buffer, 0, count)
        }
        val data = JSONObject(bytes.toString("UTF-8"))
        require(data.string("format") == name && data.getInt("version") == 1)
        val items = data.getJSONArray("items")
        val unique = linkedMapOf<Key, Card>()
        for (index in 0 until items.length()) {
            val obj = items.getJSONObject(index)
            val key = requireNotNull(Key.from(obj.getString("kind"), obj.getString("slug")))
            val item = requireNotNull(readCard(key.id, obj.toString()))
            unique.putIfAbsent(key, item)
        }
        return unique.values.toList()
    }

    fun write(resolver: ContentResolver, destination: Uri, items: Collection<Card>) {
        val bytes = encode(items)
        val stream = resolver.openOutputStream(destination) ?: throw IOException("No output")
        stream.use { it.write(bytes) }
    }

    fun read(resolver: ContentResolver, source: Uri): List<Card> {
        val stream = resolver.openInputStream(source) ?: throw IOException("No input")
        return stream.use(::decode)
    }
}
