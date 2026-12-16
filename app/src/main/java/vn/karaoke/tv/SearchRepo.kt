package vn.karaoke.tv

import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Tìm bài trên YouTube qua NewPipeExtractor. Hàm chạy đồng bộ: gọi từ luồng nền. */
object SearchRepo {

    class Result(val songs: List<Song>, val nextToken: String?)

    private class Cursor(val query: String, val page: Page)

    // Lưu trang tiếp theo theo mã token để giao diện (TV/điện thoại) tải thêm
    private val cursors = ConcurrentHashMap<String, Cursor>()

    fun buildQuery(raw: String, addSuffix: Boolean): String {
        val q = raw.trim()
        if (!addSuffix || q.contains("karaoke", ignoreCase = true)) return q
        return "$q karaoke"
    }

    fun search(rawQuery: String, addSuffix: Boolean = Store.addKaraokeSuffix): Result {
        val query = buildQuery(rawQuery, addSuffix)
        val yt = ServiceList.YouTube
        val extractor = yt.getSearchExtractor(
            query,
            listOf(YoutubeSearchQueryHandlerFactory.VIDEOS),
            "",
        )
        extractor.fetchPage()
        val page = extractor.initialPage
        return Result(toSongs(page.items), saveCursor(query, page.nextPage))
    }

    fun more(token: String): Result {
        val cursor = cursors.remove(token) ?: return Result(emptyList(), null)
        val yt = ServiceList.YouTube
        val extractor = yt.getSearchExtractor(
            cursor.query,
            listOf(YoutubeSearchQueryHandlerFactory.VIDEOS),
            "",
        )
        val page = extractor.getPage(cursor.page)
        return Result(toSongs(page.items), saveCursor(cursor.query, page.nextPage))
    }

    private fun saveCursor(query: String, next: Page?): String? {
        if (next == null) return null
        if (cursors.size > 200) cursors.clear()
        val token = UUID.randomUUID().toString().substring(0, 12)
        cursors[token] = Cursor(query, next)
        return token
    }

    private fun toSongs(items: List<*>): List<Song> = items.mapNotNull { item ->
        val s = item as? StreamInfoItem ?: return@mapNotNull null
        val id = Song.extractId(s.url) ?: return@mapNotNull null
        val thumb = s.thumbnails
            .filter { it.height in 1..480 }
            .maxByOrNull { it.height }?.url
            ?: s.thumbnails.firstOrNull()?.url
            ?: "https://i.ytimg.com/vi/$id/mqdefault.jpg"
        Song(
            id = id,
            title = s.name ?: id,
            channel = s.uploaderName ?: "",
            thumb = thumb,
            duration = s.duration,
        )
    }
}
