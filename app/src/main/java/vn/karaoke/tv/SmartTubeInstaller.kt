package vn.karaoke.tv

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.util.concurrent.TimeUnit

/** Tải bản SmartTube mới nhất (kể cả bản beta) từ GitHub và mở trình cài đặt. */
object SmartTubeInstaller {
    private const val RELEASES = "https://api.github.com/repos/yuliskov/SmartTube/releases?per_page=8"
    const val RELEASES_PAGE = "https://github.com/yuliskov/SmartTube/releases"

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    class Asset(val name: String, val url: String, val size: Long)

    /** Chọn file APK của bản mới nhất, ưu tiên đúng kiến trúc CPU của TV. Chạy ở luồng nền. */
    fun findLatest(): Asset {
        val req = Request.Builder().url(RELEASES)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "KaraokeTV").build()
        val body = client.newCall(req).execute().use {
            if (!it.isSuccessful) error("GitHub trả về mã ${it.code}")
            it.body?.string().orEmpty()
        }
        val releases = JSONArray(body)
        for (i in 0 until releases.length()) {
            val assets = releases.getJSONObject(i).optJSONArray("assets") ?: continue
            val apks = (0 until assets.length()).map { assets.getJSONObject(it) }
                .filter { it.optString("name").endsWith(".apk", true) }
                .map { Asset(it.optString("name"), it.optString("browser_download_url"), it.optLong("size")) }
            if (apks.isEmpty()) continue
            for (abi in Build.SUPPORTED_ABIS) {
                apks.firstOrNull { it.name.contains(abi, true) }?.let { return it }
            }
            // Không thấy tên kiến trúc: dùng file có vẻ là bản chung
            return apks.firstOrNull { it.name.contains("universal", true) } ?: apks.first()
        }
        error("Không tìm thấy file APK SmartTube")
    }

    /** Tải về, onProgress(phần trăm, -1 nếu không rõ). Chạy ở luồng nền. */
    fun download(context: Context, asset: Asset, onProgress: (Int) -> Unit): File {
        val dir = File(context.cacheDir, "apk").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val out = File(dir, "SmartTube.apk")
        val req = Request.Builder().url(asset.url).header("User-Agent", "KaraokeTV").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Tải thất bại (mã ${resp.code})")
            val body = resp.body ?: error("Tải thất bại")
            val total = body.contentLength().takeIf { it > 0 } ?: asset.size
            var done = 0L
            var last = -2
            body.byteStream().use { input ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        val p = if (total > 0) (done * 100 / total).toInt() else -1
                        if (p != last) { last = p; onProgress(p) }
                    }
                }
            }
        }
        return out
    }

    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    /** Mở màn cho phép "cài app không rõ nguồn" cho Karaoke TV. */
    fun openInstallPermission(context: Context): Boolean = try {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (e: Exception) { false }

    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun openReleasesPage(context: Context) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_PAGE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { /* TV không có trình duyệt */ }
    }
}
