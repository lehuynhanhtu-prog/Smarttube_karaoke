package vn.karaoke.tv

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private enum class Tab { SEARCH, FAV, PENDING, HISTORY }

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private lateinit var etSearch: EditText
    private lateinit var cbSuffix: CheckBox
    private lateinit var tvHeader: TextView
    private lateinit var tvHint: TextView
    private lateinit var tvEmpty: TextView
    private lateinit var tvSmartTube: TextView
    private lateinit var tvUrl: TextView
    private lateinit var tvOverlayWarn: TextView
    private lateinit var ivQr: ImageView
    private lateinit var btnPermission: Button
    private lateinit var btnSingAll: Button
    private lateinit var tabButtons: Map<Tab, Button>
    private lateinit var rv: RecyclerView
    private lateinit var adapter: SongAdapter

    private var tab = Tab.SEARCH
    private val searchResults = mutableListOf<Song>()
    private var nextToken: String? = null
    private var loading = false
    private var lastQuery = ""
    private var shownUrl: String? = null

    private val storeListener: () -> Unit = { refreshCounts(); if (tab != Tab.SEARCH) showTab(tab, keepFocus = true) else adapter.notifyDataSetChanged() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etSearch = findViewById(R.id.etSearch)
        cbSuffix = findViewById(R.id.cbSuffix)
        tvHeader = findViewById(R.id.tvHeader)
        tvHint = findViewById(R.id.tvHint)
        tvEmpty = findViewById(R.id.tvEmpty)
        tvSmartTube = findViewById(R.id.tvSmartTube)
        tvUrl = findViewById(R.id.tvUrl)
        tvOverlayWarn = findViewById(R.id.tvOverlayWarn)
        ivQr = findViewById(R.id.ivQr)
        btnPermission = findViewById(R.id.btnPermission)
        btnSingAll = findViewById(R.id.btnSingAll)
        rv = findViewById(R.id.rvSongs)

        tabButtons = mapOf(
            Tab.SEARCH to findViewById(R.id.btnTabSearch),
            Tab.FAV to findViewById(R.id.btnTabFav),
            Tab.PENDING to findViewById(R.id.btnTabPending),
            Tab.HISTORY to findViewById(R.id.btnTabHistory),
        )
        tabButtons.forEach { (t, b) -> b.setOnClickListener { showTab(t) } }

        adapter = SongAdapter(
            onClick = { song, _ -> onSongClick(song) },
            onLongClick = { song, _ -> onSongMenu(song) },
            badge = { song -> badgeFor(song) },
        )
        val lm = GridLayoutManager(this, 3)
        rv.layoutManager = lm
        rv.adapter = adapter
        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (tab == Tab.SEARCH && !loading && nextToken != null &&
                    lm.findLastVisibleItemPosition() >= adapter.itemCount - 4
                ) loadMore()
            }
        })

        cbSuffix.isChecked = Store.addKaraokeSuffix
        cbSuffix.setOnCheckedChangeListener { _, checked -> Store.addKaraokeSuffix = checked }

        findViewById<Button>(R.id.btnSearch).setOnClickListener { doSearch() }
        etSearch.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE || enter) {
                doSearch(); true
            } else false
        }

        btnSingAll.setOnClickListener { singAll() }
        findViewById<Button>(R.id.btnNext).setOnClickListener { singNext() }
        findViewById<Button>(R.id.btnPlayerMode).setOnClickListener {
            Store.builtinPlayer = !Store.builtinPlayer
            toast(if (Store.builtinPlayer) "Phát bằng trình phát trong app (thử nghiệm)" else "Phát bằng SmartTube")
        }
        findViewById<Button>(R.id.btnLibrary).setOnClickListener { showCategories() }
        findViewById<Button>(R.id.btnSearchHistory).setOnClickListener { showSearchHistory() }
        findViewById<Button>(R.id.btnOpenSmartTube).setOnClickListener {
            if (SmartTube.findPackage(this) == null) offerInstallSmartTube()
            else SmartTube.openApp(this)?.let { toast(it) }
        }
        btnPermission.setOnClickListener { askOverlayPermission() }

        Dispatcher.onError = { msg -> toast(msg) }
        RemoteService.start(this)

        showTab(Tab.SEARCH)
        etSearch.requestFocus()
        if (savedInstanceState == null && !Store.builtinPlayer && SmartTube.findPackage(this) == null) offerInstallSmartTube()
    }

    override fun onResume() {
        super.onResume()
        Store.addListener(storeListener)
        RemoteService.start(this)
        refreshStatus()
        refreshCounts()
        // Máy chủ khởi động trong vài trăm ms: cập nhật mã QR lại sau đó
        main.postDelayed({ refreshQr() }, 800)
    }

    override fun onPause() {
        Store.removeListener(storeListener)
        super.onPause()
    }

    override fun onDestroy() {
        if (Dispatcher.onError != null) Dispatcher.onError = null
        io.shutdownNow()
        super.onDestroy()
    }

    // ---------------- Trạng thái ----------------

    private fun refreshStatus() {
        val pkg = SmartTube.findPackage(this)
        tvSmartTube.text = if (pkg == null) {
            "⚠ Chưa cài SmartTube"
        } else {
            "SmartTube ${SmartTube.versionName(this, pkg)}"
        }
        val needPerm = SmartTube.needsOverlayPermission(this)
        tvOverlayWarn.visibility = if (needPerm) View.VISIBLE else View.GONE
        btnPermission.visibility = if (needPerm) View.VISIBLE else View.GONE
        refreshQr()
    }

    private fun refreshQr() {
        val ip = NetUtil.localIp()
        val port = RemoteService.port
        val url = if (ip != null && port > 0) "http://$ip:$port" else null
        if (url == shownUrl) return
        shownUrl = url
        if (url == null) {
            tvUrl.text = if (ip == null) "TV chưa kết nối mạng nội bộ" else "Đang mở máy chủ…"
            ivQr.setImageDrawable(null)
            if (ip != null) main.postDelayed({ refreshQr() }, 1500)
        } else {
            tvUrl.text = url
            ivQr.setImageBitmap(NetUtil.qrBitmap(url))
        }
    }

    private fun refreshCounts() {
        findViewById<Button>(R.id.btnPlayerMode).text =
            if (Store.builtinPlayer) "🎬  Trình phát: Trong app" else "🎬  Trình phát: SmartTube"
        val n = Store.pending().size
        tabButtons[Tab.PENDING]?.text = if (n > 0) "📋  Danh sách chờ ($n)" else "📋  Danh sách chờ"
        btnSingAll.text = if (n > 0) "▶  Hát danh sách chờ ($n)" else "▶  Hát danh sách chờ"
    }

    // ---------------- Tab ----------------

    private fun showTab(t: Tab, keepFocus: Boolean = false) {
        tab = t
        tabButtons.forEach { (k, b) -> b.isSelected = k == t }
        findViewById<View>(R.id.searchRow).visibility = if (t == Tab.SEARCH) View.VISIBLE else View.GONE
        val list: List<Song>
        when (t) {
            Tab.SEARCH -> {
                tvHeader.text = if (lastQuery.isBlank()) "Tìm bài hát" else "Kết quả: $lastQuery"
                tvHint.text = "OK: thêm vào danh sách chờ  •  Giữ OK: hát ngay / yêu thích"
                list = searchResults
                tvEmpty.text = if (lastQuery.isBlank()) "Nhập tên bài rồi bấm Tìm" else if (loading) "Đang tìm…" else "Không có kết quả"
            }
            Tab.FAV -> {
                tvHeader.text = "Bài yêu thích"
                tvHint.text = "OK: thêm vào danh sách chờ  •  Giữ OK: hát ngay / bỏ yêu thích"
                list = Store.favorites()
                tvEmpty.text = "Chưa có bài yêu thích. Giữ OK trên một bài để thêm."
            }
            Tab.PENDING -> {
                tvHeader.text = "Danh sách chờ"
                tvHint.text = "Bấm \"Hát danh sách chờ\" để gửi tất cả sang SmartTube  •  OK: sắp xếp / xóa"
                list = Store.pending()
                tvEmpty.text = "Danh sách chờ trống"
            }
            Tab.HISTORY -> {
                tvHeader.text = "Đã hát"
                tvHint.text = "OK: thêm lại vào danh sách chờ  •  Giữ OK: hát ngay"
                list = Store.history()
                tvEmpty.text = "Chưa hát bài nào"
            }
        }
        adapter.submit(list)
        tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        if (!keepFocus && t != Tab.SEARCH && list.isNotEmpty()) {
            rv.post { rv.layoutManager?.findViewByPosition(0)?.requestFocus() }
        }
    }

    // ---------------- Tìm kiếm ----------------

    /** Thư viện: chọn thể loại rồi chọn bài, bài được tìm trên YouTube để chọn bản karaoke. */
    private fun showCategories() {
        val cats = try { Catalog.categories(this) } catch (e: Exception) { toast("Không đọc được thư viện"); return }
        AlertDialog.Builder(this)
            .setTitle("📚 Thư viện – chọn thể loại")
            .setItems(cats.map { "${it.name} (${it.songs.size})" }.toTypedArray()) { _, i -> showCatalogSongs(cats[i]) }
            .show()
    }

    private fun showCatalogSongs(cat: Catalog.Category) {
        AlertDialog.Builder(this)
            .setTitle(cat.name)
            .setItems(cat.songs.map { it.label }.toTypedArray()) { _, i ->
                etSearch.setText(cat.songs[i].query)
                doSearch()
            }
            .setNegativeButton("‹ Thể loại") { _, _ -> showCategories() }
            .show()
    }

    private fun showSearchHistory() {
        val list = Store.searches()
        if (list.isEmpty()) { toast("Chưa có lịch sử tìm kiếm"); return }
        AlertDialog.Builder(this)
            .setTitle("🕓 Tìm gần đây")
            .setItems(list.toTypedArray()) { _, i -> etSearch.setText(list[i]); doSearch() }
            .setNegativeButton("Đóng", null)
            .setNeutralButton("Xóa lịch sử") { _, _ -> Store.clearSearches(); toast("Đã xóa lịch sử tìm kiếm") }
            .show()
    }

    private fun doSearch() {
        val q = etSearch.text.toString().trim()
        if (q.isEmpty()) { toast("Nhập tên bài hát"); return }
        Store.addSearch(q)
        hideKeyboard()
        lastQuery = q
        loading = true
        searchResults.clear()
        nextToken = null
        showTab(Tab.SEARCH)
        val suffix = cbSuffix.isChecked
        io.execute {
            try {
                val r = SearchRepo.search(q, suffix)
                main.post {
                    loading = false
                    if (lastQuery != q) return@post
                    searchResults.addAll(r.songs)
                    nextToken = r.nextToken
                    showTab(Tab.SEARCH)
                    rv.post { rv.layoutManager?.findViewByPosition(0)?.requestFocus() }
                }
            } catch (e: Exception) {
                main.post {
                    loading = false
                    showTab(Tab.SEARCH)
                    tvEmpty.text = RemoteServer.friendlyError(e)
                    tvEmpty.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun loadMore() {
        val token = nextToken ?: return
        loading = true
        val q = lastQuery
        io.execute {
            try {
                val r = SearchRepo.more(token)
                main.post {
                    loading = false
                    if (lastQuery != q) return@post
                    val start = searchResults.size
                    val fresh = r.songs.filter { s -> searchResults.none { it.id == s.id } }
                    searchResults.addAll(fresh)
                    nextToken = r.nextToken
                    if (tab == Tab.SEARCH) adapter.appended(searchResults, start, fresh.size)
                }
            } catch (e: Exception) {
                main.post { loading = false; nextToken = null }
            }
        }
    }

    // ---------------- Hành động trên bài ----------------

    private fun badgeFor(song: Song): String {
        val parts = mutableListOf<String>()
        if (Store.isFavorite(song.id)) parts += "★"
        if (tab == Tab.PENDING) { if (Store.isSent(song.id)) parts += "✓ Đã gửi" }
        else if (Store.pending().any { it.id == song.id }) parts += if (Store.isSent(song.id)) "✓ Đã gửi" else "Đang chờ"
        return parts.joinToString(" ")
    }

    private fun onSongClick(song: Song) {
        when (tab) {
            Tab.PENDING -> onPendingMenu(song)
            else -> {
                if (Store.addPending(song)) toast("Đã thêm vào danh sách chờ (${Store.pending().size} bài)")
                else toast("Bài đã có trong danh sách chờ")
            }
        }
    }

    private fun onSongMenu(song: Song) {
        if (tab == Tab.PENDING) { onPendingMenu(song); return }
        val fav = Store.isFavorite(song.id)
        val items = arrayOf(
            "▶ Hát ngay (gửi sang SmartTube)",
            "📋 Thêm vào danh sách chờ",
            if (fav) "☆ Bỏ yêu thích" else "★ Thêm vào yêu thích",
        )
        AlertDialog.Builder(this)
            .setTitle(song.title)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> singNow(listOf(song))
                    1 -> onSongClick(song)
                    2 -> toast(if (Store.toggleFavorite(song)) "Đã thêm vào yêu thích" else "Đã bỏ yêu thích")
                }
            }
            .show()
    }

    private fun onPendingMenu(song: Song) {
        val items = arrayOf("▶ Hát bài này ngay", "⬆ Lên trên", "⬇ Xuống dưới", "✖ Xóa khỏi danh sách")
        AlertDialog.Builder(this)
            .setTitle(song.title)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> singNow(listOf(song))
                    1 -> Store.movePending(song.id, -1)
                    2 -> Store.movePending(song.id, +1)
                    3 -> Store.removePending(song.id)
                }
            }
            .show()
    }

    private fun singAll() {
        val all = Store.unsentPending()
        if (all.isEmpty()) { toast("Không còn bài chưa gửi trong danh sách chờ"); return }
        singNow(all, queue = true)
    }

    private fun singNext() {
        val next = Store.unsentPending().firstOrNull()
        if (next == null) { toast("Không còn bài chưa hát trong danh sách chờ"); return }
        singNow(listOf(next))
    }

    /** queue=false: dừng bài đang hát và phát ngay (bài đầu); queue=true: xếp hết vào hàng chờ SmartTube. */
    private fun singNow(songs: List<Song>, queue: Boolean = false) {
        if (!Store.builtinPlayer && SmartTube.findPackage(this) == null) {
            songs.forEach { Store.addPending(it) }
            offerInstallSmartTube()
            return
        }
        if (queue) {
            if (songs.size > 1) toast("Đang gửi ${songs.size} bài vào hàng chờ SmartTube…")
            Dispatcher.enqueue(songs)
        } else {
            songs.forEach { Dispatcher.playNow(it) }
        }
    }

    // ---------------- Cài SmartTube ----------------

    private fun offerInstallSmartTube() {
        AlertDialog.Builder(this)
            .setTitle("Chưa cài SmartTube")
            .setMessage("Tải bản SmartTube mới nhất từ GitHub và cài ngay? (cần mạng, khoảng vài chục MB). Các bài đã chọn được giữ trong danh sách chờ.")
            .setPositiveButton("Tải và cài") { _, _ -> downloadSmartTube() }
            .setNegativeButton("Để sau", null)
            .show()
    }

    private fun downloadSmartTube() {
        if (!SmartTubeInstaller.canInstall(this)) {
            AlertDialog.Builder(this)
                .setTitle("Cho phép cài ứng dụng")
                .setMessage("Bật \"Cho phép từ nguồn này\" cho Karaoke TV ở màn hình sắp mở, rồi quay lại và bấm Tải và cài lần nữa.")
                .setPositiveButton("Mở cài đặt") { _, _ ->
                    if (!SmartTubeInstaller.openInstallPermission(this)) toast("TV không có màn hình này, cài thủ công bằng adb hoặc USB")
                }
                .show()
            return
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Đang tải SmartTube")
            .setMessage("Đang tìm bản mới nhất…")
            .setCancelable(false)
            .show()
        io.execute {
            try {
                val asset = SmartTubeInstaller.findLatest()
                main.post { dialog.setMessage("Đang tải ${asset.name}…") }
                val apk = SmartTubeInstaller.download(applicationContext, asset) { p ->
                    main.post { dialog.setMessage("Đang tải ${asset.name}… " + if (p >= 0) "$p%" else "") }
                }
                main.post {
                    dialog.dismiss()
                    SmartTubeInstaller.install(this, apk)
                }
            } catch (e: Exception) {
                main.post {
                    dialog.dismiss()
                    AlertDialog.Builder(this)
                        .setTitle("Không tải được SmartTube")
                        .setMessage(RemoteServer.friendlyError(e) + "\n\nBạn có thể tải thủ công tại:\n" + SmartTubeInstaller.RELEASES_PAGE)
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }
    }

    // ---------------- Quyền ----------------

    private fun askOverlayPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        try {
            startActivity(intent)
        } catch (e: Exception) {
            AlertDialog.Builder(this)
                .setTitle("Cấp quyền bằng máy tính")
                .setMessage(
                    "TV này không có màn hình cấp quyền. Dùng máy tính có adb, kết nối TV rồi chạy:\n\n" +
                        "adb shell appops set $packageName SYSTEM_ALERT_WINDOW allow"
                )
                .setPositiveButton("OK", null)
                .show()
        }
    }

    // ---------------- Tiện ích ----------------

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(etSearch.windowToken, 0)
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
