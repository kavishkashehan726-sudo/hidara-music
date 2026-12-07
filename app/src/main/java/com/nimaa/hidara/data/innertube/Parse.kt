package com.nimaa.hidara.data.innertube

import com.nimaa.hidara.data.model.AlbumItem
import com.nimaa.hidara.data.model.AlbumRef
import com.nimaa.hidara.data.model.ArtistItem
import com.nimaa.hidara.data.model.ArtistRef
import com.nimaa.hidara.data.model.MusicItem
import com.nimaa.hidara.data.model.PlaylistItem
import com.nimaa.hidara.data.model.Shelf
import com.nimaa.hidara.data.model.Song
import kotlinx.serialization.json.JsonElement

/*
 * Turning YouTube Music's renderers into hidara's models. The same few
 * renderers appear on every page (list rows, two-row cards, queue rows), so
 * each has one parser here and the pages only pick where to look.
 */
internal object Parse {
    private val DURATION = Regex("""^\d{1,2}(:\d{2}){1,2}$""")
    private val TYPE_LABELS = setOf("Song", "Video", "Episode", "Album", "Single", "EP", "Playlist", "Artist", "Profile", "Podcast")
    private const val DOT = " • "

    /** The biggest thumbnail, resized up when it's a resizable Google image. */
    fun thumbnail(thumbnails: JsonElement?, size: Int = 544): String? {
        val url = thumbnails.arr?.lastOrNull().at("url").str ?: return null
        return upscale(url, size)
    }

    fun upscale(url: String, size: Int = 544): String = when {
        url.contains("googleusercontent.com") || url.contains("ggpht.com") ->
            url.replace(Regex("""=w\d+-h\d+.*$"""), "=w$size-h$size-l90-rj")
        // Video frames: the 16:9 one has no letterbox bars, so it crops cleanly to a square
        url.contains("i.ytimg.com") -> Regex("""/vi(?:_webp)?/([^/]+)/""").find(url)?.groupValues?.get(1)
            ?.let { "https://i.ytimg.com/vi/$it/hq720.jpg" } ?: url.substringBefore("?")
        else -> url
    }

    /**
     * Uploads (covers, remixes, "slowed" edits) often have no artist credit, only the uploader's channel, and
     * some channels are named with a single symbol. Then the artist is read from a title written as
     * "Artist - Song" when there is one; otherwise what YouTube gave is kept.
     */
    fun artistsOrFromTitle(title: String, artists: List<ArtistRef>): List<ArtistRef> {
        val meaningful = artists.filter { a -> a.name.count { it.isLetterOrDigit() } >= 2 }
        if (meaningful.isNotEmpty()) return artists
        val named = TITLE_ARTIST.find(title)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.count { c -> c.isLetterOrDigit() } >= 2 && it.length <= 60 }
            ?: return artists
        return named.split(Regex("""\s*(?:,|&|\bx\b|\bfeat\.|\bft\.)\s*""", RegexOption.IGNORE_CASE))
            .map { it.trim() }.filter { it.isNotEmpty() }.map { ArtistRef(it) }
    }

    private val TITLE_ARTIST = Regex("""^\s*(.+?)\s+[-–—~|]\s+\S""")

    fun durationMs(text: String?): Long? {
        if (text == null || !DURATION.matches(text)) return null
        return text.split(':').fold(0L) { total, part -> total * 60 + part.toLong() } * 1000
    }

    private fun browseId(node: JsonElement?): String? = node.at("navigationEndpoint", "browseEndpoint", "browseId").str

    /** Runs split on " • " into groups, e.g. [Song] [Artist & Artist] [Album] [3:21]. */
    private fun groups(runs: JsonElement?): List<List<JsonElement>> {
        val out = mutableListOf<MutableList<JsonElement>>(mutableListOf())
        for (run in runs.arr.orEmpty()) {
            if (run.at("text").str == DOT) out += mutableListOf<JsonElement>() else out.last() += run
        }
        return out.filter { it.isNotEmpty() }
    }

    private fun groupText(group: List<JsonElement>) = group.joinToString("") { it.at("text").str.orEmpty() }

    /** Artists, album and length from a song's byline, wherever YouTube put them. */
    private data class Byline(val artists: List<ArtistRef>, val album: AlbumRef?, val durationMs: Long?, val year: String?)

    private fun byline(runs: JsonElement?): Byline {
        var artists = emptyList<ArtistRef>()
        var album: AlbumRef? = null
        var duration: Long? = null
        var year: String? = null
        val rest = mutableListOf<List<JsonElement>>()
        for (group in groups(runs)) {
            val text = groupText(group).trim()
            val ids = group.mapNotNull { browseId(it) }
            when {
                ids.any { it.startsWith("UC") } -> artists = group.mapNotNull { run ->
                    val name = run.at("text").str?.trim()
                    if (name.isNullOrEmpty() || name == "&" || name == ",") null else ArtistRef(name, browseId(run))
                }
                ids.any { it.startsWith("MPREb") } -> album = AlbumRef(text, ids.first { it.startsWith("MPREb") })
                DURATION.matches(text) -> duration = durationMs(text)
                text.matches(Regex("""^\d{4}$""")) -> year = text
                text in TYPE_LABELS -> Unit
                text.endsWith(" views") || text.endsWith(" plays") -> Unit
                else -> rest += group
            }
        }
        // Artists without links (common for videos) come as plain text: the first unlabelled group
        if (artists.isEmpty()) {
            rest.firstOrNull()?.let { group ->
                artists = groupText(group).split(", ", " & ").map { ArtistRef(it.trim()) }.filter { it.name.isNotEmpty() }
            }
        }
        return Byline(artists, album, duration, year)
    }

    private fun pageType(node: JsonElement?): String? = node.at(
        "navigationEndpoint", "browseEndpoint", "browseEndpointContextSupportedConfigs",
        "browseEndpointContextMusicConfig", "pageType",
    ).str

    private fun itemForBrowse(id: String, title: String, subtitleRuns: JsonElement?, thumb: String?, pageType: String?): MusicItem? {
        val subtitle = subtitleRuns.text
        return when {
            id.startsWith("MPREb") || pageType == "MUSIC_PAGE_TYPE_ALBUM" -> {
                val line = byline(subtitleRuns)
                AlbumItem(id, title, line.artists, line.year, thumb, isSingle = subtitle?.startsWith("Single") == true)
            }
            id.startsWith("UC") || pageType == "MUSIC_PAGE_TYPE_ARTIST" || pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL" ->
                ArtistItem(id, title, subtitle, thumb)
            id.startsWith("VL") || pageType == "MUSIC_PAGE_TYPE_PLAYLIST" -> PlaylistItem(id.removePrefix("VL"), title, subtitle, thumb)
            else -> null
        }
    }

    /** A list row (search results, album tracks, top songs, history). */
    fun responsiveItem(node: JsonElement?): MusicItem? {
        val r = node.at("musicResponsiveListItemRenderer") ?: return null
        val flex = r.at("flexColumns").arr ?: return null
        val col0 = flex.getOrNull(0).at("musicResponsiveListItemFlexColumnRenderer", "text")
        val title = col0.text ?: return null
        val runs1 = flex.getOrNull(1).at("musicResponsiveListItemFlexColumnRenderer", "text", "runs")
        // Later columns hold plays and, on artist pages, the album
        val rest = flex.drop(2).map { byline(it.at("musicResponsiveListItemFlexColumnRenderer", "text", "runs")) }
        val thumb = thumbnail(r.at("thumbnail", "musicThumbnailRenderer", "thumbnail", "thumbnails"))
        val videoId = r.at("playlistItemData", "videoId").str
            ?: col0.at("runs", 0, "navigationEndpoint", "watchEndpoint", "videoId").str
            ?: r.at("overlay", "musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer",
                "playNavigationEndpoint", "watchEndpoint", "videoId").str
        if (videoId != null) {
            val line = byline(runs1)
            val fixed = r.at("fixedColumns", 0, "musicResponsiveListItemFixedColumnRenderer", "text").text
            val videoType = col0.at("runs", 0, "navigationEndpoint", "watchEndpoint", "watchEndpointMusicSupportedConfigs",
                "watchEndpointMusicConfig", "musicVideoType").str
            return Song(
                id = videoId,
                title = title,
                artists = artistsOrFromTitle(title, line.artists),
                album = line.album ?: rest.firstNotNullOfOrNull { it.album },
                durationMs = line.durationMs ?: rest.firstNotNullOfOrNull { it.durationMs } ?: durationMs(fixed),
                thumbnail = thumb,
                isVideo = videoType != null && videoType != "MUSIC_VIDEO_TYPE_ATV",
                explicit = r.find("badges")?.toString()?.contains("MUSIC_EXPLICIT_BADGE") == true,
            )
        }
        val id = browseId(r) ?: return null
        return itemForBrowse(id, title, runs1, thumb, pageType(r))
    }

    /** A card in a carousel (home shelves, an artist's albums). */
    fun twoRowItem(node: JsonElement?): MusicItem? {
        val r = node.at("musicTwoRowItemRenderer") ?: return null
        val title = r.at("title").text ?: return null
        val subtitle = r.at("subtitle", "runs")
        val thumb = thumbnail(r.at("thumbnailRenderer", "musicThumbnailRenderer", "thumbnail", "thumbnails"))
        val videoId = r.at("navigationEndpoint", "watchEndpoint", "videoId").str
        if (videoId != null) {
            val line = byline(subtitle)
            val videoType = r.at("navigationEndpoint", "watchEndpoint", "watchEndpointMusicSupportedConfigs",
                "watchEndpointMusicConfig", "musicVideoType").str
            return Song(videoId, title, artistsOrFromTitle(title, line.artists), line.album, line.durationMs, thumb,
                isVideo = videoType != null && videoType != "MUSIC_VIDEO_TYPE_ATV")
        }
        val id = browseId(r) ?: return null
        return itemForBrowse(id, title, subtitle, thumb, pageType(r))
    }

    /** A row of the play queue from the "next" endpoint. */
    fun queueItem(node: JsonElement?): Song? {
        val r = node.at("playlistPanelVideoRenderer")
            ?: node.at("playlistPanelVideoWrapperRenderer", "primaryRenderer", "playlistPanelVideoRenderer")
            ?: return null
        val id = r.at("videoId").str ?: return null
        val line = byline(r.at("longBylineText", "runs"))
        val title = r.at("title").text ?: return null
        return Song(
            id = id,
            title = title,
            artists = artistsOrFromTitle(title, line.artists),
            album = line.album,
            durationMs = durationMs(r.at("lengthText").text),
            thumbnail = thumbnail(r.at("thumbnail", "thumbnails")),
        )
    }

    fun item(node: JsonElement?): MusicItem? = responsiveItem(node) ?: twoRowItem(node)

    /** A shelf of any of the kinds YouTube Music uses for a titled row. */
    fun shelf(node: JsonElement?): Shelf? {
        node.at("musicCarouselShelfRenderer")?.let { s ->
            val header = s.at("header", "musicCarouselShelfBasicHeaderRenderer")
            val title = header.at("title").text ?: return null
            val items = s.at("contents").arr.orEmpty().mapNotNull { item(it) }
            return if (items.isEmpty()) null else Shelf(title, items, header.at("strapline").text)
        }
        node.at("musicShelfRenderer")?.let { s ->
            val items = s.at("contents").arr.orEmpty().mapNotNull { item(it) }
            return if (items.isEmpty()) null else Shelf(s.at("title").text.orEmpty(), items)
        }
        node.at("gridRenderer")?.let { s ->
            val items = s.at("items").arr.orEmpty().mapNotNull { item(it) }
            val title = s.at("header", "gridHeaderRenderer", "title").text.orEmpty()
            return if (items.isEmpty()) null else Shelf(title, items)
        }
        return null
    }

    /** The top-result card at the head of an unfiltered search. */
    fun cardShelfItem(node: JsonElement?): MusicItem? {
        val r = node.at("musicCardShelfRenderer") ?: return null
        val titleRun = r.at("title", "runs", 0)
        val title = titleRun.at("text").str ?: return null
        val thumb = thumbnail(r.at("thumbnail", "musicThumbnailRenderer", "thumbnail", "thumbnails"))
        val videoId = titleRun.at("navigationEndpoint", "watchEndpoint", "videoId").str
        if (videoId != null) {
            val line = byline(r.at("subtitle", "runs"))
            return Song(videoId, title, artistsOrFromTitle(title, line.artists), line.album, line.durationMs, thumb)
        }
        val id = titleRun.at("navigationEndpoint", "browseEndpoint", "browseId").str ?: return null
        return itemForBrowse(id, title, r.at("subtitle", "runs"), thumb, pageType(titleRun))
    }

    /** The token for the next page of a list, in either of the two places YouTube keeps it. */
    fun continuationToken(node: JsonElement?): String? =
        node.at("continuations", 0, "nextContinuationData", "continuation").str
            ?: node.at("contents").arr?.lastOrNull()
                .at("continuationItemRenderer", "continuationEndpoint", "continuationCommand", "token").str
}
