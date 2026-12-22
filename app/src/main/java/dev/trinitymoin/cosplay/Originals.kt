package dev.trinitymoin.cosplay

/** Accept only complete image files and playlists on the source's media hosts. */
internal object Originals {
    private val album = Regex("""https://static\d*\.hentai-cosplay-xxx\.com/upload/\d{8}/\d+/\d+/\d+\.(?:jpe?g|png|gif|webp|avif)""", RegexOption.IGNORE_CASE)
    private val poster = Regex("""https://static\d*\.videos-uploader\.com/video/\d{4}/\d{4}/[a-zA-Z0-9]+/image-\d+\.(?:jpe?g|png|webp|avif)""")
    private val playlist = Regex("""https://video\d*\.videos-uploader\.com/video/\d{4}/\d{4}/[a-zA-Z0-9]+/[a-zA-Z0-9_-]+\.m3u8(?:\?[^\s"'<>#]+)?""")
    private val resize = Regex("""/p=\d+(?:x\d+)?/(?=[^/]+$)""")

    fun cover(kind: Kind, url: String?): String? = url?.takeIf {
        when (kind) {
            Kind.Album -> album.matches(it)
            Kind.Video -> poster.matches(it)
        }
    }

    fun fromPreview(kind: Kind, url: String): String? = cover(kind, url.replace(resize, "/"))

    fun stream(url: String): String? = url.takeIf(playlist::matches)
}
