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

        player = ExoPlayer.Builder(this).build()
        view.player = player
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) PlayerHost.onEnded()
                if (state == Player.STATE_BUFFERING) tvMsg.text = "Đang tải…"
                else if (state == Player.STATE_READY) tvMsg.text = ""
            }

            override fun onPlayerError(error: PlaybackException) {
                showError("Lỗi phát: ${error.errorCodeName}")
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
        player.stop()
        tvMsg.text = "Đang tải: ${song.title}"
        io.execute {
            try {
                val r = StreamResolver.resolve(song)
                main.post {
                    if (isDestroyed || gen != PlayerHost.generation) return@post
                    player.setMediaSource(buildSource(r))
                    player.prepare()
                    player.playWhenReady = true
                }
            } catch (e: Exception) {
                main.post { if (gen == PlayerHost.generation) showError(RemoteServer.friendlyError(e)) }
            }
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
