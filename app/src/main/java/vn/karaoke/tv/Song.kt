package vn.karaoke.tv

import org.json.JSONArray
import org.json.JSONObject

/** Một bài hát (một video YouTube). duration tính bằng giây, -1 nếu không rõ. */
data class Song(
    val id: String,
    val title: String,
    val channel: String = "",
    val thumb: String = "",
    val duration: Long = -1,
) {
    val url: String get() = "https://www.youtube.com/watch?v=$id"

    fun durationText(): String {
        if (duration <= 0) return ""
        val h = duration / 3600
        val m = (duration % 3600) / 60
        val s = duration % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("channel", channel)
        .put("thumb", thumb)
        .put("duration", duration)
        .put("durationText", durationText())

    companion object {
        private val ID_RE = Regex("^[A-Za-z0-9_-]{11}$")

        fun isValidId(id: String?) = id != null && ID_RE.matches(id)

        fun fromJson(o: JSONObject): Song? {
            val id = o.optString("id")
            if (!isValidId(id)) return null
            return Song(
                id = id,
                title = o.optString("title").ifBlank { id },
                channel = o.optString("channel"),
                thumb = o.optString("thumb"),
                duration = o.optLong("duration", -1),
            )
        }

        /** Lấy mã video từ link YouTube (watch?v=, youtu.be/, shorts/). */
        fun extractId(url: String): String? {
            val patterns = listOf(
                Regex("[?&]v=([A-Za-z0-9_-]{11})"),
                Regex("youtu\\.be/([A-Za-z0-9_-]{11})"),
                Regex("/shorts/([A-Za-z0-9_-]{11})"),
                Regex("/embed/([A-Za-z0-9_-]{11})"),
            )
            for (p in patterns) p.find(url)?.let { return it.groupValues[1] }
            return if (isValidId(url.trim())) url.trim() else null
        }

        fun listToJson(list: List<Song>): JSONArray = JSONArray().apply { list.forEach { put(it.toJson()) } }

        fun listFromJson(arr: JSONArray?): MutableList<Song> {
            val out = mutableListOf<Song>()
            if (arr == null) return out
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { fromJson(it) }?.let { out.add(it) }
            return out
        }
    }
}
