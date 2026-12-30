package vn.karaoke.tv

import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Lấy link phát trực tiếp của video YouTube (qua NewPipeExtractor) cho trình phát trong app. */
object StreamResolver {
    class Resolved(
        val video: String?,   // video không tiếng (nếu có thì ghép với audio)
        val audio: String?,
        val muxed: String?,   // video có sẵn tiếng
        val hls: String?,
        val at: Long = System.currentTimeMillis(),
    )

    private const val TTL_MS = 20 * 60 * 1000L
    private const val MAX_HEIGHT = 720

    private val cache = ConcurrentHashMap<String, Resolved>()
    private val io = Executors.newFixedThreadPool(2)

    /** Chạy đồng bộ: gọi từ luồng nền. */
    fun invalidate(id: String) { cache.remove(id) }

    /** preferMuxed: lần thử lại sau lỗi, ưu tiên luồng ghép sẵn (chất lượng thấp hơn nhưng ít lỗi hơn). */
    fun resolve(song: Song, preferMuxed: Boolean = false): Resolved {
        val r = resolveFull(song)
        return if (preferMuxed && (r.muxed != null || r.hls != null)) Resolved(null, null, r.muxed, r.hls) else r
    }

    private fun resolveFull(song: Song): Resolved {
        cache[song.id]?.let { if (System.currentTimeMillis() - it.at < TTL_MS) return it }
        val info = StreamInfo.getInfo(ServiceList.YouTube, song.url)
        val prog = DeliveryMethod.PROGRESSIVE_HTTP

        val audios = info.audioStreams.filter { it.deliveryMethod == prog && it.content.isNotBlank() }
        val audio = audios.filter { it.format?.suffix == "m4a" }.maxByOrNull { it.averageBitrate }
            ?: audios.maxByOrNull { it.averageBitrate }

        val videos = info.videoOnlyStreams.filter {
            it.deliveryMethod == prog && it.content.isNotBlank() && it.format?.suffix == "mp4" && it.height in 1..MAX_HEIGHT
        }
        val video = videos.maxByOrNull { it.height }

        val muxed = info.videoStreams
            .filter { it.deliveryMethod == prog && !it.isVideoOnly && it.content.isNotBlank() }
            .maxByOrNull { it.height }

        val hls = info.hlsUrl?.takeIf { it.isNotBlank() }
        if (!(video != null && audio != null) && muxed == null && hls == null) {
            error("Không lấy được luồng phát của video này")
        }
        val r = Resolved(video?.content, audio?.content, muxed?.content, hls)
        if (cache.size > 40) cache.clear()
        cache[song.id] = r
        return r
    }

    /** Lấy trước link của bài kế tiếp để chuyển bài nhanh hơn. */
    fun prefetch(song: Song?) {
        if (song == null || cache.containsKey(song.id)) return
        io.execute { try { resolve(song) } catch (e: Exception) { /* bỏ qua, sẽ thử lại lúc phát */ } }
    }

    fun userAgentFor(url: String): String = when {
        url.contains("c=IOS") -> "com.google.ios.youtube/19.45.4 (iPhone16,2; U; CPU iOS 18_1_0 like Mac OS X;)"
        url.contains("c=ANDROID") -> "com.google.android.youtube/19.44.38 (Linux; U; Android 11) gzip"
        else -> OkDownloader.USER_AGENT
    }
}
