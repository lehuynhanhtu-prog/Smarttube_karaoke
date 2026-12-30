package vn.karaoke.tv

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

/**
 * Trạng thái trình phát trong app: bài đang phát và hàng chờ phát.
 * Mọi hàm gọi được từ luồng nào cũng được, việc thực hiện chạy ở luồng chính.
 */
object PlayerHost {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var appContext: Context

    @Volatile var current: Song? = null
        private set
    private val queue = ArrayList<Song>()
    /** Tăng mỗi lần đổi bài, để trình phát biết cần tải lại (kể cả khi chọn lại đúng bài đó). */
    @Volatile var generation = 0
        private set
    private var activity: PlayerActivity? = null

    /** Lỗi phát gần nhất (hiện trên trang điện thoại để biết vì sao không phát được). */
    @Volatile var lastError: String? = null

    fun init(context: Context) { appContext = context.applicationContext }

    @Synchronized fun queued(): List<Song> = queue.toList()
    @Synchronized fun hasQueued() = queue.isNotEmpty()
    fun isActive() = current != null

    fun attach(a: PlayerActivity) { activity = a }
    fun detach(a: PlayerActivity) { if (activity === a) activity = null }

    /** Dừng bài đang hát, phát ngay bài này. Hàng chờ giữ nguyên. */
    fun playNow(song: Song) = main.post {
        synchronized(this) { queue.removeAll { it.id == song.id } }
        current = song
        changed()
    }

    /** Thêm vào hàng chờ; nếu chưa có bài nào đang phát thì phát luôn bài đầu. */
    fun enqueue(songs: List<Song>) = main.post {
        if (songs.isEmpty()) return@post
        synchronized(this) { songs.forEach { s -> if (s.id != current?.id && queue.none { it.id == s.id }) queue.add(s) } }
        if (current == null) advance() else activity?.refreshInfo()
        if (current != null && activity == null) changed()
    }

    /** Bỏ bài đang phát, sang bài kế tiếp. */
    fun skip() = main.post { advance() }

    /** Trình phát báo bài đã hết hoặc lỗi. */
    fun onEnded() = main.post { advance() }

    /** Dừng hết (bấm Back trên TV). */
    fun stopAll() = main.post {
        synchronized(this) { queue.clear() }
        current = null
        generation++
    }

    private fun advance() {
        current = synchronized(this) { if (queue.isEmpty()) null else queue.removeAt(0) }
        changed()
    }

    private fun changed() {
        generation++
        val a = activity
        if (a != null) { a.onHostChanged(); return }
        if (current == null) return
        try {
            appContext.startActivity(
                Intent(appContext, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) { /* thiếu quyền mở app từ nền: bài vẫn nằm trong hàng chờ */ }
    }
}
