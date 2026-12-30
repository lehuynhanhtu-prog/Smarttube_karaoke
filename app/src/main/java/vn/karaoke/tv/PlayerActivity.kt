package vn.karaoke.tv

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import java.util.concurrent.Executors

/** Trình phát video trong app (ExoPlayer) với hàng chờ do PlayerHost quản lý. */
class PlayerActivity : AppCompatActivity() {

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var player: ExoPlayer
    private lateinit var view: PlayerView
    private lateinit var tvInfo: TextView
    private lateinit var tvMsg: TextView
    private var loadedGen = -1
    private var retries = 0
    private var lastUrl: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = FrameLayout(this)
        view = PlayerView(this).apply {
            useController = true
            controllerShowTimeoutMs = 4000
            setShowNextButton(false)
            setShowPreviousButton(false)
        }
        root.addView(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        tvInfo = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt()); textSize = 18f
            setBackgroundColor(0x99000000.toInt()); setPadding(32, 16, 32, 16)
        }
        root.addView(tvInfo, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        tvMsg = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt()); textSize = 24f; gravity = Gravity.CENTER
        }
        root.addView(tvMsg, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        setContentView(root)

        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
            tvInfo.visibility = if (v == View.VISIBLE) View.VISIBLE else View.GONE
        })

        // Bộ đệm vừa phải cho TV box: đủ để không giật khi mạng chập chờn
        val load = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(30_000, 90_000, 1_000, 3_000)
            .build()
        player = ExoPlayer.Builder(this).setLoadControl(load).build()
        view.player = player
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) PlayerHost.onEnded()
                if (state == Player.STATE_BUFFERING) tvMsg.text = "Đang tải…"
                else if (state == Player.STATE_READY) tvMsg.text = ""
            }

            override fun onPlayerError(error: PlaybackException) {
                val http = generateSequence<Throwable>(error) { it.cause }
                    .filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>().firstOrNull()
                val detail = buildString {
                    append(error.errorCodeName)
                    if (http != null) append(" HTTP ${http.responseCode}")
                    (error.cause?.message)?.let { append(" – ").append(it.take(80)) }
                    lastUrl?.let { u -> Regex("[?&]c=([A-Z_]+)").find(u)?.let { append(" • client ").append(it.groupValues[1]) } }
                    append(" • ").append(player.currentPosition / 1000).append("s")
                }
                recover("Lỗi phát: $detail", player.currentPosition, http?.responseCode == 403)
            }
        })

        PlayerHost.attach(this)
        onHostChanged()
    }

    /** Hàng chờ thay đổi nhưng bài đang phát giữ nguyên. */
    fun refreshInfo() {
        val cur = PlayerHost.current
        val q = PlayerHost.queued()
        tvInfo.text = if (cur == null) "" else
            "▶ ${cur.title}" + if (q.isNotEmpty()) "\nTiếp theo: ${q.first().title}  (${q.size} bài chờ)" else "\nKhông còn bài chờ"
        StreamResolver.prefetch(q.firstOrNull())
    }

    /** Đổi bài (hoặc hết bài). */
    fun onHostChanged() {
        val gen = PlayerHost.generation
        val song = PlayerHost.current
        refreshInfo()
        if (song == null) {
            player.stop()
            tvMsg.text = "Hết danh sách. Chọn bài trên điện thoại."
            main.postDelayed({ if (PlayerHost.current == null) finish() }, 2500)
            return
        }
        if (gen == loadedGen) return
        loadedGen = gen
        retries = 0
        player.stop()
        tvMsg.text = "Đang tải: ${song.title}"
        startLoad(song, gen, 0L)
    }

    private fun startLoad(song: Song, gen: Int, startMs: Long) {
        val muxed = retries >= 2   // lần thử cuối: dùng luồng ghép sẵn
        io.execute {
            try {
                val r = StreamResolver.resolve(song, preferMuxed = muxed)
                main.post {
                    if (isDestroyed || gen != PlayerHost.generation) return@post
                    lastUrl = r.video ?: r.muxed ?: r.hls
                    player.setMediaSource(buildSource(r))
                    player.prepare()
                    if (startMs > 3000) player.seekTo(startMs)
                    player.playWhenReady = true
                }
            } catch (e: Exception) {
                main.post {
                    if (gen == PlayerHost.generation)
                        recover("Không lấy được luồng: ${e.javaClass.simpleName}: ${(e.message ?: "").take(100)}", startMs)
                }
            }
        }
    }

    /**
     * Lỗi phát (thường do link hết hạn hoặc YouTube chặn giữa chừng): lấy link mới và phát tiếp tại vị trí cũ,
     * tối đa 2 lần. Vẫn lỗi thì chuyển bài này và các bài chờ sang SmartTube.
     */
    private fun recover(reason: String, positionMs: Long, forbidden: Boolean = false) {
        val song = PlayerHost.current ?: return
        val gen = PlayerHost.generation
        PlayerHost.lastError = "${song.title}: $reason"
        // 403 lặp lại nghĩa là YouTube chặn luồng này: thử đúng 1 lần với link mới rồi chuyển sang SmartTube
        if (retries < (if (forbidden) 1 else 2)) {
            retries++
            tvMsg.text = "$reason\nĐang thử lại ($retries/2)…"
            StreamResolver.invalidate(song.id)
            player.stop()
            startLoad(song, gen, positionMs)
            return
        }
        val all = listOf(song) + PlayerHost.queued()
        if (Dispatcher.fallbackToSmartTube(all)) {
            PlayerHost.stopAll()
            finish()
        } else {
            showError(reason)
        }
    }

    private fun factoryFor(url: String) =
        ProgressiveMediaSource.Factory(
            DefaultHttpDataSource.Factory()
                .setUserAgent(StreamResolver.userAgentFor(url))
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(20000)
        )

    private fun buildSource(r: StreamResolver.Resolved): MediaSource {
        if (r.video != null && r.audio != null) {
            return MergingMediaSource(
                factoryFor(r.video).createMediaSource(MediaItem.fromUri(r.video)),
                factoryFor(r.audio).createMediaSource(MediaItem.fromUri(r.audio)),
            )
        }
        if (r.muxed != null) return factoryFor(r.muxed).createMediaSource(MediaItem.fromUri(r.muxed))
        val hls = r.hls!!
        return HlsMediaSource.Factory(DefaultHttpDataSource.Factory().setUserAgent(OkDownloader.USER_AGENT))
            .createMediaSource(MediaItem.fromUri(hls))
    }

    private fun showError(msg: String) {
        tvMsg.text = "$msg\nChuyển bài tiếp theo…"
        val gen = PlayerHost.generation
        main.postDelayed({ if (gen == PlayerHost.generation) PlayerHost.onEnded() }, 2500)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD -> {
                PlayerHost.skip(); return true
            }
            KeyEvent.KEYCODE_BACK -> {
                PlayerHost.stopAll(); finish(); return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        PlayerHost.detach(this)
        player.release()
        io.shutdownNow()
        super.onDestroy()
    }
}
