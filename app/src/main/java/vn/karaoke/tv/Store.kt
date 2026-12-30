package vn.karaoke.tv

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Lưu danh sách: yêu thích, danh sách chờ (chưa gửi sang SmartTube), đã hát (đã gửi).
 * Tất cả hàm đều an toàn khi gọi từ nhiều luồng (server web chạy luồng riêng).
 */
object Store {
    private const val MAX_HISTORY = 300
    private lateinit var prefs: SharedPreferences
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    private val favorites = mutableListOf<Song>()
    private val pending = mutableListOf<Song>()
    private val history = mutableListOf<Song>()
    private val searches = mutableListOf<String>()
    private val sent = mutableSetOf<String>()   // mã bài trong danh sách chờ đã gửi sang SmartTube

    var addKaraokeSuffix: Boolean = true
        set(value) {
            field = value
            prefs.edit().putBoolean("suffix", value).apply()
        }

    /** true: phát bằng trình phát trong app; false: gửi sang SmartTube. */
    var builtinPlayer: Boolean = false
        set(value) {
            field = value
            prefs.edit().putBoolean("builtin", value).apply()
            main.post { listeners.forEach { it() } }
        }

    fun init(context: Context) {
        prefs = context.getSharedPreferences("karaoke", Context.MODE_PRIVATE)
        synchronized(this) {
            favorites += Song.listFromJson(load("favorites"))
            pending += Song.listFromJson(load("pending"))
            history += Song.listFromJson(load("history"))
            load("sent")?.let { a -> for (i in 0 until a.length()) sent.add(a.optString(i)) }
            load("searches")?.let { a -> for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotBlank() }?.let { searches.add(it) } }
        }
        addKaraokeSuffix = prefs.getBoolean("suffix", true)
        builtinPlayer = prefs.getBoolean("builtin", false)
    }

    private fun load(key: String): JSONArray? = try {
        prefs.getString(key, null)?.let { JSONArray(it) }
    } catch (e: Exception) {
        null
    }

    private fun save() {
        prefs.edit()
            .putString("favorites", Song.listToJson(favorites).toString())
            .putString("pending", Song.listToJson(pending).toString())
            .putString("history", Song.listToJson(history).toString())
            .putString("sent", JSONArray(sent.toList()).toString())
            .putString("searches", JSONArray(searches).toString())
            .apply()
        main.post { listeners.forEach { it() } }
    }

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }

    // ----- Yêu thích -----
    @Synchronized fun favorites(): List<Song> = favorites.toList()
    @Synchronized fun isFavorite(id: String) = favorites.any { it.id == id }

    /** Trả về true nếu sau khi bấm bài đang nằm trong yêu thích. */
    @Synchronized fun toggleFavorite(song: Song): Boolean {
        val idx = favorites.indexOfFirst { it.id == song.id }
        val nowFav = if (idx >= 0) { favorites.removeAt(idx); false } else { favorites.add(0, song); true }
        save()
        return nowFav
    }

    // ----- Danh sách chờ (chọn trên TV, chưa gửi) -----
    @Synchronized fun pending(): List<Song> = pending.toList()

    @Synchronized fun addPending(song: Song): Boolean {
        if (pending.any { it.id == song.id }) {
            if (sent.remove(song.id)) { save(); return true }   // thêm lại bài đã gửi
            return false
        }
        pending.add(song)
        save()
        return true
    }

    @Synchronized fun isSent(id: String) = sent.contains(id)

    /** Đánh dấu bài (nếu đang trong danh sách chờ) là đã gửi sang SmartTube. */
    @Synchronized fun markSent(id: String) {
        if (pending.any { it.id == id } && sent.add(id)) save()
    }

    @Synchronized fun unsentPending(): List<Song> = pending.filter { it.id !in sent }

    @Synchronized fun clearSentPending() {
        pending.removeAll { it.id in sent }
        sent.clear()
        save()
    }

    @Synchronized fun removePending(id: String) {
        pending.removeAll { it.id == id }
        sent.remove(id)
        save()
    }

    @Synchronized fun movePending(id: String, delta: Int) {
        val i = pending.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j < 0 || j >= pending.size) return
        val s = pending.removeAt(i)
        pending.add(j, s)
        save()
    }

    @Synchronized fun takeAllPending(): List<Song> {
        val all = pending.toList()
        pending.clear()
        save()
        return all
    }

    // ----- Đã hát (đã gửi sang SmartTube) -----
    @Synchronized fun history(): List<Song> = history.toList()

    @Synchronized fun addHistory(song: Song) {
        history.add(0, song)
        while (history.size > MAX_HISTORY) history.removeAt(history.size - 1)
        save()
    }

    @Synchronized fun clearHistory() {
        history.clear()
        save()
    }

    // ----- Lịch sử tìm kiếm -----
    @Synchronized fun searches(): List<String> = searches.toList()

    @Synchronized fun addSearch(q: String) {
        val t = q.trim()
        if (t.isEmpty()) return
        searches.removeAll { it.equals(t, ignoreCase = true) }
        searches.add(0, t)
        while (searches.size > 40) searches.removeAt(searches.size - 1)
        save()
    }

    @Synchronized fun clearSearches() {
        searches.clear()
        save()
    }
}
