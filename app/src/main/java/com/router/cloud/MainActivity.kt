package com.router.cloud

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.browser.customtabs.CustomTabsIntent
import java.io.File
import java.io.FileOutputStream
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var oauthManager: OAuthManager
    private lateinit var cloudFiles: CloudFiles
    private lateinit var pickFileLauncher: ActivityResultLauncher<String>
    // Target upload yang dipilih di File Manager (diisi sebelum picker dibuka).
    private var pendingUploadService = ""
    private var pendingUploadFolder = ""

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        oauthManager = OAuthManager(this)
        cloudFiles = CloudFiles(this, oauthManager)
        // v2.0: hapus file cache preview yang tertinggal dari sesi sebelumnya.
        cloudFiles.clearPreviewCache()
        // v1.8: progres upload/download/pindah diteruskan ke panel di WebView.
        cloudFiles.progressListener = { json ->
            js("window.onTransferProgress('" + b64(json) + "')")
        }
        // v1.6: pulihkan daftar file Telegram dari cadangan di Documents
        // bila index lokal kosong (mis. habis uninstall saat update APK).
        Thread {
            val n = cloudFiles.restoreTelegramIndexIfNeeded()
            if (n > 0) {
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Daftar file Telegram dipulihkan ($n file). Hubungkan Telegram lagi untuk mengunduh.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }.start()
        // Pemilih file sistem (tanpa permission storage).
        pickFileLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) handlePickedFile(uri)
        }

        webView = findViewById(R.id.webView)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.setSupportMultipleWindows(true)
        webView.settings.javaScriptCanOpenWindowsAutomatically = true
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                if (url.contains("index.html")) restoreStatus()
            }
        }
        // v1.9: WebChromeClient WAJIB ada — tanpa ini, confirm() JavaScript
        // langsung mengembalikan false tanpa dialog (docs WebChromeClient:
        // "if WebChromeClient is not set at all, the default dialog will
        // be suppressed and false will be returned"), sehingga Hapus file,
        // Hapus folder, Putuskan akun, dan Hapus riwayat transfer di
        // app.js tidak pernah jalan. WebChromeClient() default sudah
        // menampilkan dialog sistem untuk confirm()/alert().
        webView.webChromeClient = WebChromeClient()
        webView.addJavascriptInterface(Bridge(), "Android")
        webView.loadUrl("file:///android_asset/www/index.html")

        // Deep link OAuth yang membuka aplikasi dari cold start.
        intent?.data?.let { handleDeepLink(it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.data?.let { handleDeepLink(it) }
    }

    private fun handleDeepLink(uri: Uri) {
        oauthManager.handleRedirect(uri) { ok, msg ->
            applyAuthResult(ok, msg)
        }
    }

    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
    }

    private fun restoreStatus() {
        val connected = oauthManager.connectedServices()
        if (connected.isEmpty()) {
            js("window.setStatus('Status: Disconnected', false)")
        } else {
            val label = connected.joinToString(", ")
            js("window.setStatus('Status: Terhubung - $label', true)")
        }
    }

    private fun applyAuthResult(ok: Boolean, msg: String) {
        if (ok) {
            restoreStatus()
            js("window.clearAuthError()")
        } else {
            // Pesan error ASLI (mis. dari Google) tampil juga sebagai
            // kartu di Beranda supaya bisa di-screenshot Alfi.
            js("window.showAuthError('${escapeJs(msg)}')")
        }
        js("window.showToast('${escapeJs(msg)}')")
        if (!ok) Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    private fun js(script: String) {
        runOnUiThread {
            if (::webView.isInitialized) webView.evaluateJavascript(script, null)
        }
    }

    private fun escapeJs(s: String): String =
        s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ")

    private fun b64(s: String): String =
        Base64.encodeToString(s.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    private fun errJsonStr(msg: String): String =
        JSONObject().put("ok", false).put("error", msg).toString()

    /**
     * Nama file unik di folder Downloads (v2.0, unduh banyak): bila nama
     * sudah dipakai — di batch ini atau sudah ada di folder Downloads —
     * tambah " (2)", " (3)", ... sebelum ekstensi. Jangan menimpa
     * file pengguna diam-diam.
     */
    @Suppress("DEPRECATION")
    private fun uniqueDownloadName(base: String, used: MutableSet<String>): String {
        var candidate = base
        var n = 2
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        while (used.contains(candidate) || File(dir, candidate).exists()) {
            val dot = base.lastIndexOf('.')
            candidate = if (dot > 0) base.substring(0, dot) + " (" + n + ")" + base.substring(dot)
            else base + " (" + n + ")"
            n++
        }
        used.add(candidate)
        return candidate
    }

    /** Download file ke folder Downloads lewat DownloadManager. */
    private val activeDownloads = mutableMapOf<Long, String>()

    private fun enqueueDownload(url: String, authHeader: String, fileName: String) {
        try {
            val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            val req = DownloadManager.Request(Uri.parse(url))
                .setTitle(fileName)
                .setDescription("Router Cloud")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(true)
            if (authHeader.isNotBlank()) req.addRequestHeader("Authorization", authHeader)
            val id = dm.enqueue(req)
            activeDownloads[id] = fileName
            pollDownloadProgress(id, fileName)
        } catch (e: Exception) {
            Toast.makeText(this, "Download gagal: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /** Poll DownloadManager tiap 500ms sampai unduhan selesai/gagal (v1.8). */
    private fun pollDownloadProgress(id: Long, fileName: String) {
        Thread {
            val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            val pid = "dl_$id"
            while (true) {
                var done = 0L
                var total = -1L
                var status = DownloadManager.STATUS_RUNNING
                var gone = false
                try {
                    dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                        if (c.moveToFirst()) {
                            done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                            total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                            status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                        } else {
                            gone = true
                        }
                    }
                } catch (e: Exception) {
                    activeDownloads.remove(id)
                    return@Thread
                }
                if (gone) {
                    js("window.onTransferProgress('" + b64(progressJson(pid, fileName, "download", done, total, "error", "Download dibatalkan.")) + "')")
                    activeDownloads.remove(id)
                    return@Thread
                }
                when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        js("window.onTransferProgress('" + b64(progressJson(pid, fileName, "download", done, total, "done", "Download selesai: $fileName")) + "')")
                        activeDownloads.remove(id)
                        return@Thread
                    }
                    DownloadManager.STATUS_FAILED -> {
                        js("window.onTransferProgress('" + b64(progressJson(pid, fileName, "download", done, total, "error", "Download gagal.")) + "')")
                        activeDownloads.remove(id)
                        return@Thread
                    }
                    else -> {
                        js("window.onTransferProgress('" + b64(progressJson(pid, fileName, "download", done, total, "running")) + "')")
                    }
                }
                try { Thread.sleep(500) } catch (e: Exception) { return@Thread }
            }
        }.start()
    }

    private fun progressJson(id: String, name: String, phase: String, done: Long, total: Long, status: String, message: String = ""): String =
        JSONObject().put("id", id).put("name", name).put("phase", phase)
            .put("done", done).put("total", total)
            .put("status", status).put("message", message).toString()

    private fun queryDisplayName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx)
            }
        }
        return null
    }

    private fun querySize(uri: Uri): Long {
        contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0) return c.getLong(idx)
            }
        }
        return -1
    }

    /** File dipilih dari picker -> salin ke cache -> upload ke layanan. */
    private fun handlePickedFile(uri: Uri) {
        val service = pendingUploadService
        val folder = pendingUploadFolder
        if (service.isBlank()) return
        Thread {
            try {
                val name = queryDisplayName(uri) ?: "file_${System.currentTimeMillis()}"
                val size = querySize(uri)
                if (size > CloudFiles.MAX_BYTES) {
                    js("window.onFilesOp('" + b64(errJsonStr("File terlalu besar (maks 50 MB).")) + "')")
                    return@Thread
                }
                val cache = File(cacheDir, "upload_${System.currentTimeMillis()}")
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(cache).use { output -> input.copyTo(output) }
                } ?: throw Exception("Tidak bisa membaca file.")
                cloudFiles.uploadFile(service, folder, cache, name) { json ->
                    cache.delete()
                    js("window.onFilesOp('" + b64(json) + "')")
                }
            } catch (e: Exception) {
                js("window.onFilesOp('" + b64(errJsonStr(e.message ?: "Upload gagal.")) + "')")
            }
        }.start()
    }

    inner class Bridge {
        /**
         * Dipanggil JS saat tombol layanan ditekan.
         * Balikan dibaca langsung JS: "ok" | "need_config" | "error:..." .
         */
        @JavascriptInterface
        fun connect(service: String): String {
            if (!oauthManager.isConfigured(service)) {
                return "need_config"
            }
            return when (service) {
                "Google Drive", "Dropbox", "Box" -> {
                    runOnUiThread {
                        oauthManager.startAuth(service) { err ->
                            applyAuthResult(false, err)
                        }
                    }
                    "ok"
                }
                "Telegram" -> {
                    runOnUiThread {
                        oauthManager.verifyConnection("Telegram") { ok, msg ->
                            applyAuthResult(ok, msg)
                        }
                    }
                    "ok"
                }
                else -> "error:Layanan tidak dikenal."
            }
        }

        @JavascriptInterface
        fun saveConfig(json: String) {
            runOnUiThread {
                oauthManager.saveConfig(json)
                Toast.makeText(this@MainActivity, "Pengaturan disimpan.", Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun getConfig(): String = oauthManager.configJson()

        @JavascriptInterface
        fun toast(message: String) {
            runOnUiThread {
                Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun getStatus(): String {
            val connected = oauthManager.connectedServices()
            return if (connected.isEmpty()) "Disconnected" else "Terhubung - " + connected.joinToString(", ")
        }

        // ---------- File Manager v1.3 ----------
        // Hasil operasi dikirim balik asinkron sebagai Base64(JSON) ke
        // window.onFilesResult / window.onFilesOp di app.js.

        @JavascriptInterface
        fun connectedList(): String {
            return JSONArray(oauthManager.connectedServices()).toString()
        }

        @JavascriptInterface
        fun listFiles(service: String, folderId: String) {
            cloudFiles.listFiles(service, folderId) { json ->
                js("window.onFilesResult('" + b64(json) + "')")
            }
        }

        @JavascriptInterface
        fun createFolder(service: String, parentId: String, name: String) {
            cloudFiles.createFolder(service, parentId, name) { json ->
                js("window.onFilesOp('" + b64(json) + "')")
            }
        }

        @JavascriptInterface
        fun deleteFile(service: String, id: String, isFolder: Boolean) {
            cloudFiles.deleteFile(service, id, isFolder) { json ->
                js("window.onFilesOp('" + b64(json) + "')")
            }
        }

        @JavascriptInterface
        fun downloadFile(service: String, id: String, name: String) {
            cloudFiles.downloadUrl(service, id, name) { json ->
                try {
                    val obj = JSONObject(json)
                    if (!obj.optBoolean("ok", false)) {
                        js("window.onFilesOp('" + b64(json) + "')")
                        return@downloadUrl
                    }
                    val url = obj.getString("url")
                    val header = obj.optString("header", "")
                    val fileName = obj.optString("name", name)
                    enqueueDownload(url, header, fileName)
                    val ok = JSONObject().put("ok", true)
                        .put("message", "Download dimulai: $fileName").toString()
                    js("window.onFilesOp('" + b64(ok) + "')")
                } catch (e: Exception) {
                    js("window.onFilesOp('" + b64(errJsonStr("Download gagal: ${e.message}")) + "')")
                }
            }
        }

        @JavascriptInterface
        fun uploadFile(service: String, folderId: String) {
            pendingUploadService = service
            pendingUploadFolder = folderId
            runOnUiThread { pickFileLauncher.launch("*/*") }
        }

        @JavascriptInterface
        fun renameFile(service: String, id: String, newName: String, isFolder: Boolean) {
            cloudFiles.renameFile(service, id, newName, isFolder) { json ->
                js("window.onFilesOp('" + b64(json) + "')")
            }
        }

        @JavascriptInterface
        fun transferFile(srcService: String, srcId: String, srcName: String, dstService: String, move: Boolean) {
            cloudFiles.transferFile(srcService, srcId, srcName, dstService, move) { json ->
                js("window.onFilesOp('" + b64(json) + "')")
            }
        }

        // ---------- Pilih banyak + preview v2.0 ----------
        // Hasil batch dikirim asinkron sebagai Base64(JSON) ke
        // window.onBatchResult di app.js (bentuk jujur per file).

        @JavascriptInterface
        fun deleteFiles(service: String, itemsJson: String) {
            try {
                val items = JSONArray(itemsJson)
                cloudFiles.deleteFiles(service, items) { json ->
                    js("window.onBatchResult('" + b64(json) + "')")
                }
            } catch (e: Exception) {
                js("window.onBatchResult('" + b64(errJsonStr("Hapus banyak gagal: ${e.message}")) + "')")
            }
        }

        @JavascriptInterface
        fun transferFiles(srcService: String, itemsJson: String, dstService: String, move: Boolean) {
            try {
                val items = JSONArray(itemsJson)
                cloudFiles.transferFiles(srcService, items, dstService, move) { json ->
                    js("window.onBatchResult('" + b64(json) + "')")
                }
            } catch (e: Exception) {
                js("window.onBatchResult('" + b64(errJsonStr("Transfer banyak gagal: ${e.message}")) + "')")
            }
        }

        @JavascriptInterface
        fun downloadFiles(service: String, itemsJson: String) {
            try {
                val items = JSONArray(itemsJson)
                val usedNames = mutableSetOf<String>()
                cloudFiles.downloadFiles(service, items, { url, header, fileName ->
                    val unique = uniqueDownloadName(fileName, usedNames)
                    runOnUiThread { enqueueDownload(url, header, unique) }
                }) { json ->
                    js("window.onBatchResult('" + b64(json) + "')")
                }
            } catch (e: Exception) {
                js("window.onBatchResult('" + b64(errJsonStr("Unduh banyak gagal: ${e.message}")) + "')")
            }
        }

        @JavascriptInterface
        fun previewFile(service: String, id: String, name: String) {
            cloudFiles.previewToCache(service, id, name) { json ->
                try {
                    val obj = JSONObject(json)
                    if (!obj.optBoolean("ok", false)) {
                        js("window.onFilesOp('" + b64(json) + "')")
                        return@previewToCache
                    }
                    val intent = Intent(this@MainActivity, PreviewActivity::class.java).apply {
                        putExtra(PreviewActivity.EXTRA_PATH, obj.getString("path"))
                        putExtra(PreviewActivity.EXTRA_NAME, obj.optString("name", name))
                        putExtra(PreviewActivity.EXTRA_MIME, obj.optString("mime", ""))
                    }
                    startActivity(intent)
                } catch (e: Exception) {
                    js("window.onFilesOp('" + b64(errJsonStr("Preview gagal: ${e.message}")) + "')")
                }
            }
        }

        // ---------- Tab Akun v1.4 ----------
        // Info akun + kuota tiap layanan (nama, email, used/total byte).

        @JavascriptInterface
        fun accountInfo(service: String) {
            cloudFiles.accountInfo(service) { json ->
                js("window.onAccountInfo('" + b64(json) + "')")
            }
        }

        @JavascriptInterface
        fun disconnect(service: String) {
            oauthManager.disconnect(service)
            runOnUiThread {
                restoreStatus()
                Toast.makeText(this@MainActivity, "$service diputuskan.", Toast.LENGTH_SHORT).show()
            }
        }

        // ---------- Panduan (walk-through) v1.5 ----------

        /**
         * SHA-1 fingerprint sertifikat penanda tangan APK yang TERPASANG.
         * Dipakai panduan Google untuk diagnosis: nilainya harus sama
         * dengan SHA-1 yang didaftarkan di Google Cloud Console.
         * "" bila tidak bisa dibaca.
         */
        @JavascriptInterface
        fun getSigningSha1(): String {
            return try {
                val pm = packageManager
                val sigs: Array<android.content.pm.Signature> = if (android.os.Build.VERSION.SDK_INT >= 28) {
                    @Suppress("DEPRECATION")
                    val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    info.signingInfo?.apkContentsSigners ?: emptyArray()
                } else {
                    @Suppress("DEPRECATION")
                    val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
                    info.signatures ?: emptyArray()
                }
                val sig = sigs.firstOrNull() ?: return ""
                val md = java.security.MessageDigest.getInstance("SHA-1")
                val digest = md.digest(sig.toByteArray())
                digest.joinToString(":") { "%02X".format(it) }
            } catch (e: Exception) {
                ""
            }
        }

        /** Salin teks ke clipboard (tombol Salin di panduan). */
        @JavascriptInterface
        fun copyText(text: String) {
            runOnUiThread {
                try {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Router Cloud", text))
                    Toast.makeText(this@MainActivity, "Disalin.", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "Gagal menyalin.", Toast.LENGTH_SHORT).show()
                }
            }
        }

        /** Buka URL konsol di Custom Tabs (tombol "Buka situs" di panduan). */
        @JavascriptInterface
        fun openUrl(url: String) {
            runOnUiThread {
                try {
                    CustomTabsIntent.Builder().build()
                        .launchUrl(this@MainActivity, Uri.parse(url))
                } catch (e: Exception) {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (e2: Exception) {
                        Toast.makeText(this@MainActivity, "Tidak bisa membuka tautan.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        // ---------- Tab Cadangan v1.4 (riwayat transfer) ----------

        @JavascriptInterface
        fun getTransferLog(): String = cloudFiles.transferLogJson()

        @JavascriptInterface
        fun clearTransferLog() {
            cloudFiles.clearTransferLog()
        }
    }
}
