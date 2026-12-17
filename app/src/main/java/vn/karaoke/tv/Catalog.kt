package vn.karaoke.tv

import android.content.Context
import org.json.JSONObject

/** Thư viện bài hát karaoke thông dụng, chia theo thể loại (assets/catalog.json). */
object Catalog {
    class Entry(val title: String, val artist: String) {
        /** Chuỗi tìm kiếm trên YouTube (chưa gồm chữ "karaoke", do SearchRepo thêm). */
        val query: String get() = if (artist.isBlank()) title else "$title $artist"
        val label: String get() = if (artist.isBlank()) title else "$title – $artist"
    }

    class Category(val name: String, val songs: List<Entry>)

    @Volatile private var cache: List<Category>? = null
    @Volatile private var raw: String? = null

    fun rawJson(context: Context): String =
        raw ?: context.assets.open("catalog.json").bufferedReader(Charsets.UTF_8).use { it.readText() }.also { raw = it }

    fun categories(context: Context): List<Category> = cache ?: run {
        val arr = JSONObject(rawJson(context)).getJSONArray("categories")
        val out = (0 until arr.length()).map { i ->
            val c = arr.getJSONObject(i)
            val ss = c.getJSONArray("songs")
            Category(c.getString("name"), (0 until ss.length()).map {
                val o = ss.getJSONObject(it)
                Entry(o.getString("t"), o.optString("a"))
            })
        }
        cache = out
        out
    }
}
