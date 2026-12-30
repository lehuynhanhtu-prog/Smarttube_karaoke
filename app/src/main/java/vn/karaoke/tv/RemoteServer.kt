package vn.karaoke.tv

import android.content.Context
import android.util.Log
import fi.iki.elonen.NanoHTTPD
import org.json.JSONObject

/**
 * Máy chủ web nhỏ chạy trên TV. Điện thoại cùng wifi quét mã QR để mở trang chọn bài.
 *
 * API:
 *  GET  /                       trang điều khiển
 *  GET  /api/search?q=&suffix=1 tìm bài
 *  GET  /api/more?token=        tải thêm kết quả
 *  GET  /api/state              yêu thích, danh sách chờ, đã hát
 *  POST /api/sing     {song}    dừng bài đang hát, phát ngay bài này
 *  POST /api/next               hát bài chưa gửi đầu tiên trong danh sách chờ (phát ngay)
 *  POST /api/pending  {song}    thêm vào danh sách chờ trên TV
 *  POST /api/fav      {song}    bật/tắt yêu thích
 *  POST /api/link     {url}     gửi một link YouTube bất kỳ
 *  GET  /api/catalog            thư viện bài hát theo thể loại
 *  POST /api/quick    {q,mode}  tìm bài, lấy kết quả đầu: mode=pending (danh sách chờ) hoặc sing (gửi ngay)
 */
class RemoteServer(private val context: Context, port: Int) : NanoHTTPD(port) {

    private val page: String by lazy {
        context.assets.open("remote.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    override fun serve(session: IHTTPSession): Response = try {
        route(session)
    } catch (e: Exception) {
        Log.w("KaraokeServer", "error", e)
        json(JSONObject().put("ok", false).put("message", friendlyError(e)), Response.Status.OK)
    }

    private fun route(s: IHTTPSession): Response {
        val path = s.uri.trimEnd('/').ifEmpty { "/" }
        return when {
            path == "/" || path == "/index.html" ->
                newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", page)

            path == "/api/search" -> {
                val q = s.parms["q"].orEmpty()
                if (q.isBlank()) return ok("message", "Nhập tên bài")
                val suffix = s.parms["suffix"]?.let { it == "1" } ?: Store.addKaraokeSuffix
                val r = SearchRepo.search(q, suffix)
                Store.addSearch(q)
                result(r)
            }

            path == "/api/more" -> result(SearchRepo.more(s.parms["token"].orEmpty()))

            path == "/api/state" -> json(
                JSONObject()
                    .put("ok", true)
                    .put("favorites", Song.listToJson(Store.favorites()))
                    .put("pending", org.json.JSONArray().apply {
                        Store.pending().forEach { put(it.toJson().put("sent", Store.isSent(it.id))) }
                    })
                    .put("history", Song.listToJson(Store.history().take(100)))
                    .put("searches", org.json.JSONArray(Store.searches()))
                    .put("overlay", Store.builtinPlayer || !SmartTube.needsOverlayPermission(context))
                    .put("builtin", Store.builtinPlayer)
                    .put("playerError", PlayerHost.lastError ?: JSONObject.NULL)
                    .put("now", PlayerHost.current?.title ?: JSONObject.NULL)
                    .put("queue", org.json.JSONArray(PlayerHost.queued().map { it.title }))
                    .put("sending", Dispatcher.pendingCount())
                    .put("suffix", Store.addKaraokeSuffix)
            )

            path == "/api/sing" -> {
                val song = bodySong(s) ?: return bad()
                Dispatcher.playNow(song)
                ok("message", if (!Store.builtinPlayer && SmartTube.needsOverlayPermission(context))
                    "Đã gửi, nhưng TV chưa cấp quyền \"Hiển thị trên ứng dụng khác\" nên có thể không phát. Cấp quyền trên TV."
                else "Đang phát: ${song.title}")
            }

            path == "/api/next" -> {
                if (Store.builtinPlayer && PlayerHost.hasQueued()) {
                    PlayerHost.skip()
                    return ok("message", "Chuyển bài tiếp theo")
                }
                val song = Store.unsentPending().firstOrNull() ?: return ok("message", "Không còn bài chưa hát trong danh sách chờ")
                Dispatcher.playNow(song)
                ok("message", "Đang phát: ${song.title}")
            }

            path == "/api/pending/clear_sent" -> { Store.clearSentPending(); ok("message", "Đã xóa các bài đã gửi") }

            path == "/api/pending" -> {
                val song = bodySong(s) ?: return bad()
                val added = Store.addPending(song)
                ok("message", if (added) "Đã thêm vào danh sách chờ" else "Bài đã có trong danh sách chờ")
            }

            path == "/api/pending/remove" -> {
                val song = bodySong(s) ?: return bad()
                Store.removePending(song.id)
                ok("message", "Đã xóa khỏi danh sách chờ")
            }

            path == "/api/pending/sing" -> {
                val all = Store.unsentPending()
                Dispatcher.enqueue(all)
                ok("message", if (all.isEmpty()) "Không còn bài chưa gửi" else "Đã gửi ${all.size} bài vào hàng chờ SmartTube")
            }

            path == "/api/fav" -> {
                val song = bodySong(s) ?: return bad()
                val fav = Store.toggleFavorite(song)
                json(JSONObject().put("ok", true).put("favorite", fav)
                    .put("message", if (fav) "Đã thêm vào yêu thích" else "Đã bỏ yêu thích"))
            }

            path == "/api/link" -> {
                val body = readBody(s)
                val id = Song.extractId(body.optString("url")) ?: return ok("message", "Link YouTube không hợp lệ")
                val song = Song(id = id, title = body.optString("title").ifBlank { "Video $id" },
                    thumb = "https://i.ytimg.com/vi/$id/mqdefault.jpg")
                Dispatcher.playNow(song)
                ok("message", "Đang phát link")
            }

            path == "/api/search/clear" -> { Store.clearSearches(); ok("message", "Đã xóa lịch sử tìm kiếm") }

            path == "/api/catalog" ->
                newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", Catalog.rawJson(context))

            path == "/api/quick" -> {
                val body = readBody(s)
                val q = body.optString("q")
                if (q.isBlank()) return ok("message", "Thiếu tên bài")
                val song = SearchRepo.search(q).songs.firstOrNull() ?: return ok("message", "Không tìm thấy bài trên YouTube")
                if (body.optString("mode") == "sing") {
                    Dispatcher.playNow(song)
                    ok("message", "Đang phát: ${song.title}")
                } else {
                    val added = Store.addPending(song)
                    ok("message", (if (added) "Đã thêm: " else "Đã có trong danh sách chờ: ") + song.title)
                }
            }

            else -> newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")
        }
    }

    private fun result(r: SearchRepo.Result): Response = json(
        JSONObject()
            .put("ok", true)
            .put("items", Song.listToJson(r.songs))
            .put("next", r.nextToken ?: JSONObject.NULL)
    )

    private fun readBody(s: IHTTPSession): JSONObject {
        val files = HashMap<String, String>()
        s.parseBody(files)
        val raw = files["postData"] ?: return JSONObject()
        return try { JSONObject(raw) } catch (e: Exception) { JSONObject() }
    }

    private fun bodySong(s: IHTTPSession): Song? = Song.fromJson(readBody(s))

    private fun ok(key: String, value: Any) = json(JSONObject().put("ok", true).put(key, value))

    private fun bad() = json(JSONObject().put("ok", false).put("message", "Dữ liệu bài hát không hợp lệ"))

    private fun json(o: JSONObject, status: Response.Status = Response.Status.OK): Response =
        newFixedLengthResponse(status, "application/json; charset=utf-8", o.toString()).apply {
            addHeader("Cache-Control", "no-store")
        }

    companion object {
        fun friendlyError(e: Exception): String = when (e) {
            is java.net.UnknownHostException -> "TV chưa có mạng internet"
            is java.net.SocketTimeoutException -> "Mạng chậm, thử lại"
            is org.schabi.newpipe.extractor.exceptions.ReCaptchaException ->
                "YouTube tạm chặn tìm kiếm, đợi vài phút rồi thử lại"
            else -> "Lỗi: ${e.message ?: e.javaClass.simpleName}"
        }
    }
}
