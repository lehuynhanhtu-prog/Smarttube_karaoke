package vn.karaoke.tv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.graphics.PixelFormat
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/** Dịch vụ chạy nền giữ máy chủ web, để điện thoại vẫn chọn bài được khi SmartTube đang phát. */
class RemoteService : Service() {

    private var server: RemoteServer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        startServer()
    }

    private var overlay: View? = null

    /**
     * Cửa sổ trong suốt 1px: Android 10+ chỉ cho app chạy nền mở SmartTube khi app có cửa sổ đang hiện.
     * Cần quyền "Hiển thị trên ứng dụng khác".
     */
    private fun ensureOverlay() {
        if (overlay != null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) return
        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
            val lp = WindowManager.LayoutParams(
                1, 1, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            )
            val v = View(this)
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(v, lp)
            overlay = v
        } catch (e: Exception) {
            Log.w(TAG, "overlay failed", e)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (server == null) startServer()
        ensureOverlay()
        return START_STICKY
    }

    private fun startServer() {
        for (p in PORTS) {
            try {
                val s = RemoteServer(applicationContext, p)
                s.start(SOCKET_TIMEOUT_MS, false)
                server = s
                port = p
                Log.i(TAG, "Server on port $p")
                return
            } catch (e: Exception) {
                Log.w(TAG, "Port $p busy: ${e.message}")
            }
        }
        port = 0
    }

    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Karaoke remote", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("Đang mở trang chọn bài cho điện thoại")
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTI_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTI_ID, n)
            }
        } catch (e: Exception) {
            Log.w(TAG, "startForeground failed", e)
        }
    }

    override fun onDestroy() {
        overlay?.let { try { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(it) } catch (e: Exception) {} }
        overlay = null
        server?.stop()
        server = null
        port = 0
        super.onDestroy()
    }

    companion object {
        private const val TAG = "KaraokeService"
        private const val CHANNEL = "remote"
        private const val NOTI_ID = 7
        private const val SOCKET_TIMEOUT_MS = 30_000
        private val PORTS = listOf(8080, 8088, 8181, 8282, 9090)

        @Volatile var port: Int = 0
            private set

        fun start(context: Context) {
            val i = Intent(context, RemoteService::class.java)
            try {
                ContextCompat.startForegroundService(context, i)
            } catch (e: Exception) {
                Log.w(TAG, "start failed", e)
            }
        }
    }
}
