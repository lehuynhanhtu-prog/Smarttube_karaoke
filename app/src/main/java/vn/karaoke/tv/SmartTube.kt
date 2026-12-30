package vn.karaoke.tv

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import java.util.ArrayDeque

/**
 * Gửi bài sang SmartTube.
 * SmartTube (bản mới) hiểu cờ "add_to_queue": nếu trình phát đang mở, video được thêm vào
 * hàng chờ phát thay vì cắt ngang bài đang hát; nếu chưa mở thì video phát luôn.
 */
object SmartTube {
    private const val TAG = "KaraokeSmartTube"
    const val EXTRA_ADD_TO_QUEUE = "add_to_queue"

    /** Các tên gói SmartTube đã từng dùng (mới trước, cũ sau). */
    val KNOWN_PACKAGES = listOf(
        "org.smarttube.beta",
        "org.smarttube.stable",
        "app.smarttube",
        "app.smarttube.fdroid",
        "com.liskovsoft.smarttubetv.beta",
        "com.liskovsoft.smarttubetv",
        "com.teamsmart.videomanager.tv",
    )

    fun findPackage(context: Context): String? {
        val pm = context.packageManager
        for (pkg in KNOWN_PACKAGES) {
            if (isInstalled(pm, pkg)) return pkg
        }
        // Phòng khi tên gói đổi: tìm app nào mở được link YouTube có chữ "smarttube"
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        @Suppress("DEPRECATION")
        val list = pm.queryIntentActivities(probe, 0)
        return list.map { it.activityInfo.packageName }
            .firstOrNull { it.contains("smarttube", ignoreCase = true) }
    }

    private fun isInstalled(pm: PackageManager, pkg: String): Boolean = try {
        @Suppress("DEPRECATION")
        pm.getPackageInfo(pkg, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    fun versionName(context: Context, pkg: String): String = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(pkg, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    /** Android 10+ chặn app chạy nền tự mở app khác, trừ khi có quyền "Hiển thị trên app khác". */
    fun needsOverlayPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !Settings.canDrawOverlays(context)

    /** Gửi một bài. Trả về null nếu thành công, ngược lại là thông báo lỗi. */
    fun send(context: Context, song: Song, addToQueue: Boolean = true): String? {
        val pkg = findPackage(context) ?: return "Chưa cài SmartTube trên TV"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(song.url)).apply {
            setPackage(pkg)
            putExtra(EXTRA_ADD_TO_QUEUE, addToQueue)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            null
        } catch (e: ActivityNotFoundException) {
            "SmartTube không nhận link YouTube"
        } catch (e: Exception) {
            Log.w(TAG, "send failed", e)
            "Không mở được SmartTube: ${e.message}"
        }
    }

    fun openApp(context: Context): String? {
        val pkg = findPackage(context) ?: return "Chưa cài SmartTube trên TV"
        val pm = context.packageManager
        val launch = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
            ?: return "Không mở được SmartTube"
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try { context.startActivity(launch); null } catch (e: Exception) { e.message }
    }
}

/**
 * Hàng đợi gửi: các bài được gửi lần lượt, cách nhau vài giây, để bài đầu kịp mở trình phát
 * và các bài sau được SmartTube xếp vào hàng chờ thay vì phát đè.
 */
object Dispatcher {
    private const val GAP_AFTER_FIRST_MS = 7000L   // chờ trình phát mở xong
    private const val GAP_MS = 2500L

    private val handler = Handler(Looper.getMainLooper())
    private class Item(val song: Song, val replace: Boolean)
    private val queue = ArrayDeque<Item>()
    private var lastSendAt = 0L
    private var lastWasFirst = false
    private var scheduled = false
    private lateinit var appContext: Context

    /** Gọi khi có lỗi gửi (để hiện thông báo trên TV). */
    var onError: ((String) -> Unit)? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun pendingCount(): Int = synchronized(queue) { queue.size }

    /** Xếp các bài vào hàng chờ của SmartTube (không cắt bài đang hát). */
    fun enqueue(songs: List<Song>) {
        if (songs.isEmpty()) return
        if (Store.builtinPlayer) {
            PlayerHost.enqueue(songs)
            songs.forEach { Store.addHistory(it); Store.markSent(it.id) }
            return
        }
        enqueueSmartTube(songs)
    }

    private fun enqueueSmartTube(songs: List<Song>) {
        synchronized(queue) { songs.forEach { queue.addLast(Item(it, false)) } }
        handler.post { schedule() }
    }

    fun enqueue(song: Song) = enqueue(listOf(song))

    /**
     * Trình phát trong app lỗi: chuyển bài đầu và các bài sau sang SmartTube.
     * Trả về false nếu TV chưa cài SmartTube.
     */
    fun fallbackToSmartTube(songs: List<Song>): Boolean {
        if (songs.isEmpty() || SmartTube.findPackage(appContext) == null) return false
        if (SmartTube.send(appContext, songs.first(), addToQueue = false) != null) return false
        lastSendAt = System.currentTimeMillis()
        lastWasFirst = true
        handler.post { enqueueSmartTube(songs.drop(1)) }
        return true
    }

    /** Dừng bài đang hát và phát ngay bài này. Các bài xếp hàng sau đó vẫn được gửi tiếp. */
    fun playNow(song: Song) {
        if (Store.builtinPlayer) {
            PlayerHost.playNow(song)
            handler.post { Store.addHistory(song); Store.markSent(song.id) }
            return
        }
        handler.post {
            val err = SmartTube.send(appContext, song, addToQueue = false)
            if (err == null) {
                Store.addHistory(song)
                Store.markSent(song.id)
                lastSendAt = System.currentTimeMillis()
                lastWasFirst = true   // chờ trình phát mở xong rồi mới gửi bài xếp hàng tiếp theo
            } else onError?.invoke("${song.title}: $err")
        }
    }

    private fun schedule() {
        if (scheduled) return
        val empty = synchronized(queue) { queue.isEmpty() }
        if (empty) return
        val now = System.currentTimeMillis()
        val gap = if (lastWasFirst) GAP_AFTER_FIRST_MS else GAP_MS
        val wait = (lastSendAt + gap - now).coerceAtLeast(0)
        scheduled = true
        handler.postDelayed({ scheduled = false; sendNext() }, wait)
    }

    private fun sendNext() {
        val song = (synchronized(queue) { queue.pollFirst() } ?: return).song
        val now = System.currentTimeMillis()
        // Nếu lâu rồi chưa gửi gì thì coi như trình phát có thể chưa mở: lần sau chờ lâu hơn
        lastWasFirst = now - lastSendAt > 15 * 60 * 1000L
        lastSendAt = now
        val err = SmartTube.send(appContext, song, addToQueue = true)
        if (err == null) {
            Store.addHistory(song)
            Store.markSent(song.id)
        } else {
            onError?.invoke("${song.title}: $err")
        }
        schedule()
    }
}
