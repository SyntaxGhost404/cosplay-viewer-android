package dev.trinitymoin.cosplay

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.CheckedOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class DownloadTarget(val key: Key, val photoNumber: Int = 0, val photoUrl: String? = null) {
    init {
        require((photoNumber == 0 && photoUrl == null) ||
            (photoNumber > 0 && key.kind == Kind.Album && !photoUrl.isNullOrEmpty()))
    }
    val single get() = photoNumber > 0
    val item get() = if (single) "photo" else key.kind.path
    val id get() = "original/${key.id}/$photoNumber"
    val name get() = key.slug.take(112).trim('_', '-').ifEmpty { "Cosplay" } +
        if (single) "_${photoNumber.toString().padStart(3, '0')}" else ""
}

internal data class Part(val url: String, val start: Long = 0, val length: Long? = null) {
    init {
        require(start >= 0 && if (length == null) start == 0L else length > 0 && start <= Long.MAX_VALUE - length)
    }
    val range get() = length?.let { "bytes=$start-${start + it - 1}" }
}

internal class DownloadProblem(message: String, val transient: Boolean = false) : IOException(message)
internal fun unavailable(): Nothing = throw DownloadProblem("Original unavailable. Reopen the page and retry.")
internal fun incomplete(): Nothing = throw DownloadProblem("Incomplete file. Try again.", transient = true)

private val videoHost = Regex("""video\d{0,3}\.videos-uploader\.com""")
private val videoPath = Regex("""/video/\d{4}/\d{4}/[a-zA-Z0-9]+/(?:[a-zA-Z0-9_-]+/){0,4}[\w.-]+\.(?:m3u8|ts|mp4|m4s)""", RegexOption.IGNORE_CASE)

internal fun videoAddress(value: String): String {
    val url = value.toHttpUrlOrNull() ?: unavailable()
    if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() ||
        !videoHost.matches(url.host) || !videoPath.matches(url.encodedPath) || url.fragment != null) unavailable()
    return url.toString()
}

internal data class FileType(val extension: String, val mime: String)
internal val transportStream = FileType("ts", "video/mp2t")
internal val fragmentedVideo = FileType("mp4", "video/mp4")

// The CDN can serve WebP even when the URL ends in .jpg. Name the
// downloaded file from its bytes without decoding or altering them.
internal fun imageFile(bytes: ByteArray): FileType {
    fun tag(at: Int, value: String) = bytes.size >= at + value.length &&
        value.indices.all { (bytes[at + it].toInt() and 255) == value[it].code }
    return when {
        tag(0, "\u00ff\u00d8\u00ff") -> FileType("jpg", "image/jpeg")
        tag(0, "\u0089PNG\r\n\u001a\n") -> FileType("png", "image/png")
        tag(0, "RIFF") && tag(8, "WEBP") -> FileType("webp", "image/webp")
        tag(0, "GIF89a") || tag(0, "GIF87a") -> FileType("gif", "image/gif")
        tag(4, "ftyp") && (tag(8, "avif") || tag(8, "avis")) -> FileType("avif", "image/avif")
        else -> incomplete()
    }
}

internal fun File.prefix(count: Int = 16): ByteArray = inputStream().use { stream ->
    val bytes = ByteArray(count)
    var size = 0
    while (size < count) {
        val amount = stream.read(bytes, size, count - size)
        if (amount < 0) break
        size += amount
    }
    bytes.copyOf(size)
}

internal suspend fun InputStream.transferOriginal(
    output: OutputStream,
    expected: Long = -1,
    onBytes: suspend (Long) -> Unit = {}
): Long {
    val context = currentCoroutineContext()
    val buffer = ByteArray(65536)
    var bytes = 0L
    while (true) {
        context.ensureActive()
        val read = read(buffer)
        if (read < 0) break
        output.write(buffer, 0, read)
        bytes += read
        onBytes(bytes)
    }
    if (bytes == 0L || (expected >= 0 && bytes != expected)) incomplete()
    return bytes
}

internal data class DownloadedFile(val uri: String, val name: String)

internal fun interface DestinationFolder {
    suspend fun write(name: String, mime: String, content: suspend (OutputStream) -> Unit): DownloadedFile
}

internal data class SegmentList(val parts: List<Part>, val type: FileType)

internal interface FileSource {
    suspend fun detail(key: Key): Detail
    suspend fun video(url: String): SegmentList
    suspend fun fetch(part: Part, output: OutputStream, report: suspend (Float) -> Unit)
}

// Keep only one original or segment in scratch space. Failed transfers
// can restart that part without appending incomplete bytes to the output.
internal class OriginalDownloads(private val source: FileSource, private val scratch: File) {
    suspend fun save(
        target: DownloadTarget,
        folder: DestinationFolder,
        progress: suspend (Float) -> Unit
    ): DownloadedFile {
        val temp = File.createTempFile("original", ".part", scratch)
        try {
            val detail = if (target.single) null else source.detail(target.key)
            return when {
                target.single -> {
                    val file = photo(temp, requireNotNull(target.photoUrl), progress)
                    folder.write("${target.name}.${file.type.extension}", file.type.mime) { out ->
                        temp.inputStream().use { it.transferOriginal(out, temp.length()) }
                    }
                }
                target.key.kind == Kind.Album -> {
                    val photos = detail?.photos?.takeIf { it.isNotEmpty() } ?: unavailable()
                    folder.write("${target.name}.zip", "application/zip") { out ->
                        archive(out, temp, photos, progress)
                    }
                }
                else -> {
                    val video = source.video(detail?.stream ?: unavailable())
                    if (video.parts.isEmpty()) unavailable()
                    folder.write("${target.name}.${video.type.extension}", video.type.mime) { out ->
                        for ((index, part) in video.parts.withIndex()) {
                            stage(temp, part, { progress((index + it) / video.parts.size) }) {
                                validateSegment(temp, video.type, index)
                            }
                            temp.inputStream().use { it.transferOriginal(out, temp.length()) }
                            progress((index + 1f) / video.parts.size)
                        }
                    }
                }
            }
        } finally {
            temp.delete()
        }
    }

    private data class Image(val type: FileType, val checksum: Long)

    private suspend fun photo(file: File, url: String, report: suspend (Float) -> Unit): Image {
        return stage(file, Part(url), report) { Image(imageFile(file.prefix()), it) }
    }

    private suspend fun <T> stage(file: File, part: Part, report: suspend (Float) -> Unit, verify: (Long) -> T): T {
        for (attempt in 0..2) {
            currentCoroutineContext().ensureActive()
            try {
                val checksum = CRC32()
                CheckedOutputStream(file.outputStream().buffered(65536), checksum).use {
                    source.fetch(part, it, report)
                }
                return verify(checksum.value)
            } catch (e: DownloadProblem) {
                if (!e.transient || attempt == 2) throw e
                kotlinx.coroutines.delay(450L shl attempt)
            }
        }
        unavailable()
    }

    private suspend fun archive(out: OutputStream, file: File, urls: List<String>, progress: suspend (Float) -> Unit) {
        val digits = maxOf(3, urls.size.toString().length)
        // The destination closes its own stream before publishing the file.
        val wrapped = object : java.io.FilterOutputStream(out) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() = flush()
        }
        ZipOutputStream(wrapped).use { zip ->
            for ((index, url) in urls.withIndex()) {
                val image = photo(file, url) { progress((index + it) / urls.size) }
                val entry = ZipEntry((index + 1).toString().padStart(digits, '0') + "." + image.type.extension)
                entry.method = ZipEntry.STORED
                entry.size = file.length()
                entry.compressedSize = entry.size
                entry.crc = image.checksum
                zip.putNextEntry(entry)
                file.inputStream().use { it.transferOriginal(zip, entry.size) }
                zip.closeEntry()
                progress((index + 1f) / urls.size)
            }
        }
    }

    private fun validateSegment(file: File, type: FileType, index: Int) {
        val bytes = file.prefix(376)
        if (type == transportStream) {
            if (file.length() % 188L != 0L || bytes.size < 376 || bytes[0] != 0x47.toByte() ||
                bytes[188] != 0x47.toByte()) incomplete()
        } else {
            if (bytes.size < 12) incomplete()
            val box = String(bytes, 4, 4, Charsets.US_ASCII)
            if (index == 0 && box !in setOf("ftyp", "moov")) unavailable()
            if (index > 0 && box !in setOf("styp", "sidx", "moof", "emsg", "prft")) incomplete()
        }
    }
}
