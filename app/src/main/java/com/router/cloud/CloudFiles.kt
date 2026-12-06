package com.router.cloud

import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.appcompat.app.AppCompatActivity
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/**
 * File manager v1.3 — operasi file tiap layanan, dipanggil WebView
 * lewat bridge di MainActivity. Semua operasi jaringan jalan di thread
 * background; hasil dikembalikan sebagai JSON string lewat callback
 * yang dipanggil di UI thread.
 *
 * Hasil JSON:
 *   list  -> {"ok":true,"files":[{"id","name","type":"file|folder",
 *             "size":123,"modified":"...","mime":"..."}], "telegram_note":true?}
 *   aksi  -> {"ok":true,"message":"..."} atau
 *            {"ok":false,"error":"...","code":"relogin_google"?}
 *
 * Pola HTTP sama seperti OAuthManager (HttpURLConnection, tanpa
 * library tambahan). TIDAK ada secret/token di file ini — token
 * diambil dari TokenStore / OAuthManager (tersimpan terenkripsi di HP).
 *
 * Batasan jujur (jangan dipalsukan di UI):
 * - Telegram TIDAK punya folder/listing: "list" hanya menampilkan
 *   file yang pernah di-upload dari aplikasi ini (index lokal
 *   terenkripsi). Buat folder & pindah di dalam Telegram tidak ada.
 * - Pindah/salin antar cloud = download ke cache lalu upload ke
 *   tujuan (root layanan tujuan). File dibatasi 50 MB.
 * - MediaFire memakai Core API 1.5 dengan session token v1 dari
 *   user/get_session_token (v1.4 — MF.login dicabut). Token v1
 *   berlaku 10 menit dan diperpanjang otomatis (mfToken()).
 * - Google Drive: scope penuh (v1.3). Token lama ber-scope
 *   drive.file akan ditolak server (HTTP 403) -> code
 *   "relogin_google" supaya UI menyuruh login ulang.
 */
class CloudFiles(private val activity: AppCompatActivity, private val oauth: OAuthManager) {

    private val store = TokenStore(activity)

    // ---------- Progres transfer v1.8 ----------
    // Dilaporkan ke JS lewat progressListener (MainActivity meneruskan ke
    // window.onTransferProgress). Di-throttle max 1x/200ms per id, kecuali
    // status akhir (done/error) yang selalu dikirim.
    // JSON: {"id","name","phase":"upload|download","done","total",
    //        "status":"running|done|error","message"}; total -1 = tak diketahui.

    var progressListener: ((String) -> Unit)? = null

    private val progressLastAt = mutableMapOf<String, Long>()

    private data class Prog(val id: String, val name: String)

    private fun reportProgress(
        id: String,
        name: String,
        phase: String,
        done: Long,
        total: Long,
        status: String,
        message: String = ""
    ) {
        val now = System.currentTimeMillis()
        if (status == "running") {
            val last = progressLastAt[id] ?: 0L
            if (now - last < 200) return
            progressLastAt[id] = now
        } else {
            progressLastAt.remove(id)
        }
        val json = JSONObject()
            .put("id", id).put("name", name).put("phase", phase)
            .put("done", done).put("total", total)
            .put("status", status).put("message", message).toString()
        try { progressListener?.invoke(json) } catch (e: Exception) { /* abaikan */ }
    }

    /** Salin stream dengan batas 50 MB + laporan progres (upload/download). */
    private fun copyWithProgress(
        input: InputStream,
        out: OutputStream,
        total: Long,
        prog: Prog?,
        phase: String,
        maxBytes: Long = MAX_BYTES
    ) {
        val buf = ByteArray(32 * 1024)
        var done = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            done += n
            if (done > maxBytes) throw Exception("File terlalu besar (maks 50 MB).")
            out.write(buf, 0, n)
            if (prog != null) reportProgress(prog.id, prog.name, phase, done, total, "running")
        }
    }

    // ---------- API publik ----------

    fun listFiles(service: String, folderId: String, cb: (String) -> Unit) {
        Thread {
            try {
                val json = when (service) {
                    "Google Drive" -> listDrive(folderId)
                    "Dropbox" -> listDropbox(folderId)
                    "MediaFire" -> listMediaFire(folderId)
                    "Telegram" -> listTelegram()
                    else -> throw Exception("Layanan tidak dikenal: $service")
                }
                ui { cb(json) }
            } catch (e: Exception) {
                Log.e(TAG, "listFiles $service gagal: ${e.message}")
                ui { cb(errJson(e, driveCode(service, e))) }
            }
        }.start()
    }

    fun createFolder(service: String, parentId: String, name: String, cb: (String) -> Unit) {
        Thread {
            try {
                val msg = when (service) {
                    "Google Drive" -> {
                        val token = validTokenBlocking("Google Drive")
                            ?: throw Exception("Token Google Drive habis, login ulang.")
                        val body = JSONObject()
                            .put("name", name)
                            .put("mimeType", "application/vnd.google-apps.folder")
                            .put("parents", JSONArray().put(if (parentId.isEmpty()) "root" else parentId))
                            .toString()
                        postJson(DRIVE_FILES, token, body)
                        "Folder \"$name\" dibuat."
                    }
                    "Dropbox" -> {
                        val token = validTokenBlocking("Dropbox")
                            ?: throw Exception("Token Dropbox habis, login ulang.")
                        postJson(
                            "$DBX_API/2/files/create_folder_v2",
                            token,
                            JSONObject().put("path", joinDbxPath(parentId, name))
                                .put("autorename", false).toString()
                        )
                        "Folder \"$name\" dibuat."
                    }
                    "MediaFire" -> {
                        val token = mfToken()
                        val params = "session_token=${enc(token)}" +
                            "&folder_key=${enc(parentId)}" +
                            "&foldername=${enc(name)}&response_format=json"
                        val res = postForm("$MF_API/1.5/folder/create.php", params)
                        mfCheck(JSONObject(res))
                        "Folder \"$name\" dibuat."
                    }
                    else -> throw Exception("Buat folder tidak didukung untuk $service.")
                }
                ui { cb(okJson(msg)) }
            } catch (e: Exception) {
                Log.e(TAG, "createFolder $service gagal: ${e.message}")
                ui { cb(errJson(e, driveCode(service, e))) }
            }
        }.start()
    }

    fun deleteFile(service: String, id: String, isFolder: Boolean, cb: (String) -> Unit) {
        Thread {
            try {
                if (service == "MediaFire" && isFolder) {
                    val token = mfToken()
                    val res = postForm(
                        "$MF_API/1.5/folder/delete.php",
                        "session_token=${enc(token)}&folder_key=${enc(id)}&response_format=json"
                    )
                    mfCheck(JSONObject(res))
                } else {
                    deleteSource(service, id)
                }
                ui { cb(okJson("Dihapus.")) }
            } catch (e: Exception) {
                Log.e(TAG, "deleteFile $service gagal: ${e.message}")
                ui { cb(errJson(e, driveCode(service, e))) }
            }
        }.start()
    }

    fun uploadFile(service: String, folderId: String, file: File, fileName: String, cb: (String) -> Unit) {
        Thread {
            val prog = Prog("up_" + System.currentTimeMillis(), fileName)
            try {
                uploadFileToService(service, folderId, file, fileName, prog)
                reportProgress(prog.id, fileName, "upload", file.length(), file.length(), "done", "Upload selesai: $fileName")
                ui { cb(okJson("Upload selesai: $fileName")) }
            } catch (e: Exception) {
                Log.e(TAG, "uploadFile $service gagal: ${e.message}")
                reportProgress(prog.id, fileName, "upload", 0, file.length(), "error", e.message ?: "Gagal.")
                ui { cb(errJson(e, driveCode(service, e))) }
            }
        }.start()
    }

    /**
     * Ganti nama file v1.8. Google Drive: PATCH files/{id} {"name":...}.
     * Dropbox: move_v2 dari path lama ke path baru di folder yang sama.
     * MediaFire: file/update.php (quick_key + filename — parameter resmi
     * "filename", bukan "file_name") / folder/update.php (folder_key +
     * foldername). Telegram: file di server TIDAK bisa diganti nama —
     * hanya nama tampilan di index lokal yang diubah (dijelaskan di pesan).
     */
    fun renameFile(service: String, id: String, newName: String, isFolder: Boolean, cb: (String) -> Unit) {
        Thread {
            try {
                val msg = when (service) {
                    "Google Drive" -> {
                        val token = validTokenBlocking("Google Drive")
                            ?: throw Exception("Token Google Drive habis, login ulang.")
                        patchJson(
                            "$DRIVE_FILES/${enc(id)}",
                            token,
                            JSONObject().put("name", newName).toString()
                        )
                        "Nama diubah menjadi \"$newName\"."
                    }
                    "Dropbox" -> {
                        val token = validTokenBlocking("Dropbox")
                            ?: throw Exception("Token Dropbox habis, login ulang.")
                        val parent = id.substringBeforeLast("/", "")
                        val toPath = if (parent.isEmpty()) "/$newName" else "$parent/$newName"
                        postJson(
                            "$DBX_API/2/files/move_v2",
                            token,
                            JSONObject().put("from_path", id).put("to_path", toPath)
                                .put("autorename", false).toString()
                        )
                        "Nama diubah menjadi \"$newName\"."
                    }
                    "MediaFire" -> {
                        val token = mfToken()
                        if (isFolder) {
                            val res = postForm(
                                "$MF_API/1.5/folder/update.php",
                                "session_token=${enc(token)}&folder_key=${enc(id)}" +
                                    "&foldername=${enc(newName)}&response_format=json"
                            )
                            mfCheck(JSONObject(res))
                        } else {
                            val res = postForm(
                                "$MF_API/1.5/file/update.php",
                                "session_token=${enc(token)}&quick_key=${enc(id)}" +
                                    "&filename=${enc(newName)}&response_format=json"
                            )
                            mfCheck(JSONObject(res))
                        }
                        "Nama diubah menjadi \"$newName\"."
                    }
                    "Telegram" -> {
                        renameTelegramDisplay(id, newName)
                        "Nama tampilan diubah menjadi \"$newName\" (hanya di aplikasi — file di server Telegram tidak bisa diganti nama)."
                    }
                    else -> throw Exception("Layanan tidak dikenal: $service")
                }
                ui { cb(okJson(msg)) }
            } catch (e: Exception) {
                Log.e(TAG, "renameFile $service gagal: ${e.message}")
                ui { cb(errJson(e, driveCode(service, e))) }
            }
        }.start()
    }

    /** Ubah nama tampilan entri Telegram di index lokal (+ cadangan). */
    private fun renameTelegramDisplay(fileId: String, newName: String) {
        val idx = telegramIndex()
        var found = false
        for (i in 0 until idx.length()) {
            val e = idx.getJSONObject(i)
            if (e.optString("file_id") == fileId) {
                e.put("name", newName)
                found = true
            }
        }
        if (!found) throw Exception("File Telegram tidak ditemukan di daftar.")
        saveTelegramIndex(idx)
    }

    /**
     * Link download langsung untuk DownloadManager (MainActivity).
     * Google Drive: URL alt=media + header Authorization (dikembalikan
     * di field "header"). Dropbox: temporary link. MediaFire: link
     * normal_download. Telegram: URL file api.telegram.org.
     */
    fun downloadUrl(service: String, id: String, name: String, cb: (String) -> Unit) {
        Thread {
            try {
                val result = when (service) {
                    "Google Drive" -> {
                        val token = validTokenBlocking("Google Drive")
                            ?: throw Exception("Token Google Drive habis, login ulang.")
                        JSONObject().put("ok", true)
                            .put("url", "$DRIVE_FILES/${enc(id)}?alt=media")
                            .put("header", "Bearer $token")
                            .put("name", name).toString()
                    }
                    "Dropbox" -> {
                        val token = validTokenBlocking("Dropbox")
                            ?: throw Exception("Token Dropbox habis, login ulang.")
                        val res = postJson(
                            "$DBX_API/2/files/get_temporary_link",
                            token,
                            JSONObject().put("path", id).toString()
                        )
                        val link = JSONObject(res).optString("link", "")
                        if (link.isBlank()) throw Exception("Dropbox tidak memberi link download.")
                        JSONObject().put("ok", true).put("url", link)
                            .put("header", "").put("name", name).toString()
                    }
                    "MediaFire" -> {
                        val link = mediaFireDownloadLink(id)
                        JSONObject().put("ok", true).put("url", link)
                            .put("header", "").put("name", name).toString()
                    }
                    "Telegram" -> {
                        val bot = store.getConfig("telegram_bot_token")
                        if (bot.isBlank()) throw Exception("Isi dulu Bot Token Telegram di Pengaturan.")
                        val res = get("${OAuthConfig.TELEGRAM_API_BASE}$bot/getFile?file_id=${enc(id)}", null)
                        val obj = JSONObject(res)
                        if (!obj.optBoolean("ok", false)) throw Exception("Telegram: file tidak ditemukan.")
                        val path = obj.getJSONObject("result").optString("file_path", "")
                        if (path.isBlank()) throw Exception("Telegram: file_path kosong.")
                        JSONObject().put("ok", true)
                            .put("url", "https://api.telegram.org/file/bot$bot/$path")
                            .put("header", "").put("name", name).toString()
                    }
                    else -> throw Exception("Layanan tidak dikenal: $service")
                }
                ui { cb(result) }
            } catch (e: Exception) {
                Log.e(TAG, "downloadUrl $service gagal: ${e.message}")
                ui { cb(errJson(e, driveCode(service, e))) }
            }
        }.start()
    }

    /**
     * Pindah/salin antar cloud: download sumber ke cache, upload ke
     * root layanan tujuan, lalu hapus sumber bila move=true.
     * Hanya file (bukan folder). Setiap percobaan dicatat ke log
     * transfer (tab Cadangan) — sukses maupun gagal.
     */
    fun transferFile(
        srcService: String,
        srcId: String,
        srcName: String,
        dstService: String,
        move: Boolean,
        cb: (String) -> Unit
    ) {
        Thread {
            val cache = File(activity.cacheDir, "transfer_${System.currentTimeMillis()}")
            val prog = Prog("tr_" + System.currentTimeMillis(), srcName)
            try {
                downloadToFile(srcService, srcId, cache, prog)
                reportProgress(prog.id, srcName, "download", cache.length(), cache.length(), "done")
                uploadFileToService(dstService, "", cache, srcName, prog)
                val msg = if (move) "Dipindah ke $dstService." else "Disalin ke $dstService."
                reportProgress(prog.id, srcName, "upload", cache.length(), cache.length(), "done", msg)
                if (move) deleteSource(srcService, srcId)
                logTransfer(srcName, srcService, dstService, move, true, msg)
                ui { cb(okJson(msg)) }
            } catch (e: Exception) {
                Log.e(TAG, "transferFile gagal: ${e.message}")
                reportProgress(prog.id, srcName, "transfer", 0, 0, "error", e.message ?: "Gagal.")
                logTransfer(srcName, srcService, dstService, move, false, e.message ?: "Gagal.")
                ui { cb(errJson(e, driveCode(srcService, e))) }
            } finally {
                cache.delete()
            }
        }.start()
    }

    fun transferLogJson(): String = store.transferLogJson()

    fun clearTransferLog() = store.clearTransferLog()

    private fun logTransfer(
        file: String,
        src: String,
        dst: String,
        move: Boolean,
        ok: Boolean,
        message: String
    ) {
        try {
            store.appendTransferLog(
                JSONObject()
                    .put("ts", System.currentTimeMillis())
                    .put("file", file)
                    .put("src", src)
                    .put("dst", dst)
                    .put("mode", if (move) "move" else "copy")
                    .put("ok", ok)
                    .put("message", message.take(200))
            )
        } catch (e: Exception) {
            Log.w(TAG, "logTransfer gagal (diabaikan): ${e.message}")
        }
    }

    /**
     * Info akun + kuota untuk tab Akun.
     * Hasil: {"ok":true,"service","name","email","used":byte|-1,"total":byte|-1}
     * used/total -1 = tidak diketahui (jangan dipalsukan di UI).
     */
    fun accountInfo(service: String, cb: (String) -> Unit) {
        Thread {
            try {
                val json = when (service) {
                    "Google Drive" -> {
                        val token = validTokenBlocking("Google Drive")
                            ?: throw Exception("Token Google Drive habis, login ulang.")
                        val res = get(OAuthConfig.GOOGLE_ABOUT_URL, token)
                        val obj = JSONObject(res)
                        val user = obj.optJSONObject("user")
                        val quota = obj.optJSONObject("storageQuota")
                        JSONObject().put("ok", true).put("service", service)
                            .put("name", user?.optString("displayName", "") ?: "")
                            .put("email", user?.optString("emailAddress", "") ?: "")
                            .put("used", quota?.optLong("usage", -1) ?: -1)
                            .put("total", quota?.optLong("limit", -1) ?: -1).toString()
                    }
                    "Dropbox" -> {
                        val token = validTokenBlocking("Dropbox")
                            ?: throw Exception("Token Dropbox habis, login ulang.")
                        val me = JSONObject(postJson(OAuthConfig.DROPBOX_VERIFY_URL, token, "{}"))
                        val space = JSONObject(postJson(OAuthConfig.DROPBOX_SPACE_URL, token, "{}"))
                        val alloc = space.optJSONObject("allocation")
                        JSONObject().put("ok", true).put("service", service)
                            .put("name", me.optJSONObject("name")?.optString("display_name", "") ?: "")
                            .put("email", me.optString("email", ""))
                            .put("used", space.optLong("used", -1))
                            .put("total", alloc?.optLong("allocated", -1) ?: -1).toString()
                    }
                    "MediaFire" -> {
                        val token = mfToken()
                        val info = JSONObject(
                            get(
                                "${OAuthConfig.MF_GET_INFO_URL}?session_token=${enc(token)}&response_format=json",
                                null
                            )
                        )
                        val u = info.optJSONObject("response")?.optJSONObject("user_info")
                        val set = JSONObject(
                            get(
                                "${OAuthConfig.MF_GET_SETTINGS_URL}?session_token=${enc(token)}&response_format=json",
                                null
                            )
                        )
                        val settings = set.optJSONObject("response")
                        JSONObject().put("ok", true).put("service", service)
                            .put("name", u?.optString("display_name", "") ?: "")
                            .put("email", u?.optString("email", "") ?: "")
                            .put("used", settings?.optString("used_storage_size", "")?.toLongOrNull() ?: -1)
                            .put("total", settings?.optString("storage_limit", "")?.toLongOrNull() ?: -1).toString()
                    }
                    "Telegram" -> {
                        val bot = store.getConfig("telegram_bot_token")
                        if (bot.isBlank()) throw Exception("Isi dulu Bot Token Telegram di Pengaturan.")
                        // Pulihkan daftar dari cadangan bila index lokal kosong
                        // (mis. habis uninstall saat update APK).
                        restoreTelegramIndexIfNeeded()
                        val res = get("${OAuthConfig.TELEGRAM_API_BASE}$bot/getMe", null)
                        val r = JSONObject(res).optJSONObject("result")
                        val idx = telegramIndex()
                        var total = 0L
                        for (i in 0 until idx.length()) total += idx.getJSONObject(i).optLong("size", 0)
                        JSONObject().put("ok", true).put("service", service)
                            .put("name", r?.optString("username", "") ?: "")
                            .put("email", "")
                            .put("used", total).put("total", -1)
                            .put("file_count", idx.length()).toString()
                    }
                    else -> throw Exception("Layanan tidak dikenal: $service")
                }
                ui { cb(json) }
            } catch (e: Exception) {
                Log.e(TAG, "accountInfo $service gagal: ${e.message}")
                ui { cb(errJson(e, driveCode(service, e))) }
            }
        }.start()
    }

    /**
     * Session token MediaFire v1 (berlaku 10 menit) — perpanjang
     * otomatis via renew_session_token bila sudah berumur > 8 menit.
     * Token lama dari MF.login (v1.2) tidak punya waktu simpan, jadi
     * percobaan perpanjangnya gagal dan user diminta login ulang
     * lewat alur API baru — itu yang diharapkan.
     */
    private fun mfToken(): String {
        val token = store.accessToken("MediaFire")
            ?: throw Exception("Token MediaFire tidak ada, login ulang MediaFire.")
        val age = System.currentTimeMillis() - store.mfTokenTime()
        if (age < 8 * 60 * 1000) return token
        val res = postForm(
            OAuthConfig.MF_RENEW_TOKEN_URL,
            "session_token=${enc(token)}&response_format=json"
        )
        val resp = JSONObject(res).optJSONObject("response")
            ?: throw Exception("Token MediaFire habis, login ulang MediaFire.")
        if (resp.optString("result") != "Success") {
            throw Exception("Token MediaFire habis, login ulang MediaFire.")
        }
        val fresh = resp.optString("session_token", token)
        store.saveSessionToken("MediaFire", fresh)
        store.setMfTokenTime(System.currentTimeMillis())
        return fresh
    }

    // ---------- List ----------

    private fun listDrive(folderId: String): String {
        val token = validTokenBlocking("Google Drive")
            ?: throw Exception("Token Google Drive habis, login ulang.")
        val parent = if (folderId.isEmpty()) "root" else folderId
        val q = "'$parent' in parents and trashed = false"
        val url = DRIVE_FILES +
            "?q=${enc(q)}" +
            "&fields=${enc("files(id,name,mimeType,size,modifiedTime)")}" +
            "&pageSize=100&orderBy=${enc("folder,name")}"
        val res = get(url, token)
        val arr = JSONArray()
        val files = JSONObject(res).optJSONArray("files") ?: JSONArray()
        for (i in 0 until files.length()) {
            val f = files.getJSONObject(i)
            val mime = f.optString("mimeType")
            val item = JSONObject()
            item.put("id", f.optString("id"))
            item.put("name", f.optString("name"))
            item.put("type", if (mime == "application/vnd.google-apps.folder") "folder" else "file")
            item.put("mime", mime)
            item.put("size", f.optLong("size", 0))
            item.put("modified", f.optString("modifiedTime", ""))
            arr.put(item)
        }
        return JSONObject().put("ok", true).put("files", arr).toString()
    }

    private fun listDropbox(path: String): String {
        val token = validTokenBlocking("Dropbox")
            ?: throw Exception("Token Dropbox habis, login ulang.")
        val arr = JSONArray()
        var cursor = ""
        var hasMore: Boolean
        var first = true
        do {
            val body = if (first) {
                JSONObject().put("path", path).put("recursive", false).put("limit", 200).toString()
            } else {
                JSONObject().put("cursor", cursor).toString()
            }
            val url = if (first) "$DBX_API/2/files/list_folder"
            else "$DBX_API/2/files/list_folder/continue"
            val res = postJson(url, token, body)
            val obj = JSONObject(res)
            val entries = obj.optJSONArray("entries") ?: JSONArray()
            for (i in 0 until entries.length()) {
                val e = entries.getJSONObject(i)
                val item = JSONObject()
                item.put("id", e.optString("path_lower"))
                item.put("name", e.optString("name"))
                item.put("type", if (e.optString(".tag") == "folder") "folder" else "file")
                item.put("mime", "")
                item.put("size", e.optLong("size", 0))
                item.put("modified", e.optString("client_modified", ""))
                arr.put(item)
            }
            hasMore = obj.optBoolean("has_more", false)
            cursor = obj.optString("cursor", "")
            first = false
        } while (hasMore)
        return JSONObject().put("ok", true).put("files", arr).toString()
    }

    private fun listMediaFire(folderKey: String): String {
        val token = mfToken()
        val arr = JSONArray()
        for (contentType in listOf("folders", "files")) {
            val url = StringBuilder(
                "$MF_API/1.5/folder/get_content.php?session_token=${enc(token)}" +
                    "&response_format=json&content_type=$contentType"
            )
            if (folderKey.isNotEmpty()) url.append("&folder_key=").append(enc(folderKey))
            val res = get(url.toString(), null)
            val obj = JSONObject(res)
            mfCheck(obj)
            val content = obj.optJSONObject("response")?.optJSONObject("folder_content") ?: continue
            if (contentType == "folders") {
                val folders = content.optJSONArray("folders") ?: JSONArray()
                for (i in 0 until folders.length()) {
                    val f = folders.getJSONObject(i)
                    val item = JSONObject()
                    item.put("id", f.optString("folderkey"))
                    item.put("name", f.optString("name"))
                    item.put("type", "folder")
                    item.put("mime", "")
                    item.put("size", 0)
                    item.put("modified", f.optString("created", ""))
                    arr.put(item)
                }
            } else {
                val files = content.optJSONArray("files") ?: JSONArray()
                for (i in 0 until files.length()) {
                    val f = files.getJSONObject(i)
                    val item = JSONObject()
                    item.put("id", f.optString("quickkey"))
                    item.put("name", f.optString("filename"))
                    item.put("type", "file")
                    item.put("mime", f.optString("mimetype", ""))
                    item.put("size", f.optLong("size", 0))
                    item.put("modified", f.optString("created", ""))
                    arr.put(item)
                }
            }
        }
        return JSONObject().put("ok", true).put("files", arr).toString()
    }

    private fun listTelegram(): String {
        // Index lokal bisa kosong habis uninstall (update APK) — pulihkan
        // dari cadangan di Documents bila ada.
        restoreTelegramIndexIfNeeded()
        val idx = telegramIndex()
        // Lengkapi ukuran entri lama (size 0) lewat getFile; kegagalan
        // per entri diabaikan supaya daftar tetap tampil.
        var changed = false
        for (i in 0 until idx.length()) {
            val e = idx.getJSONObject(i)
            if (e.optLong("size", 0) <= 0) {
                val sz = telegramFileSize(e.optString("file_id"))
                if (sz != null && sz > 0) {
                    e.put("size", sz)
                    changed = true
                }
            }
        }
        if (changed) saveTelegramIndex(idx)
        val arr = JSONArray()
        for (i in 0 until idx.length()) {
            val e = idx.getJSONObject(i)
            val item = JSONObject()
            item.put("id", e.optString("file_id"))
            item.put("name", e.optString("name"))
            item.put("type", "file")
            item.put("mime", "")
            item.put("size", e.optLong("size", 0))
            item.put("modified", e.optLong("date", 0))
            arr.put(item)
        }
        return JSONObject().put("ok", true).put("files", arr)
            .put("telegram_note", true).toString()
    }

    /** Ukuran file Telegram lewat getFile (dipakai melengkapi entri lama). null bila gagal. */
    private fun telegramFileSize(fileId: String): Long? {
        return try {
            val bot = store.getConfig("telegram_bot_token")
            if (bot.isBlank() || fileId.isBlank()) return null
            val res = get("${OAuthConfig.TELEGRAM_API_BASE}$bot/getFile?file_id=${enc(fileId)}", null)
            val sz = JSONObject(res).optJSONObject("result")?.optLong("file_size", 0) ?: 0
            if (sz > 0) sz else null
        } catch (e: Exception) {
            null
        }
    }

    // ---------- Upload per layanan ----------

    private fun uploadFileToService(service: String, folderId: String, file: File, fileName: String, prog: Prog? = null) {
        when (service) {
            "Google Drive" -> uploadDrive(file, fileName, folderId, prog)
            "Dropbox" -> uploadDropbox(file, fileName, folderId, prog)
            "MediaFire" -> uploadMediaFire(file, fileName, folderId, prog)
            "Telegram" -> uploadTelegram(file, fileName, prog)
            else -> throw Exception("Layanan tidak dikenal: $service")
        }
    }

    private fun uploadDrive(file: File, fileName: String, folderId: String, prog: Prog? = null) {
        val token = validTokenBlocking("Google Drive")
            ?: throw Exception("Token Google Drive habis, login ulang.")
        val boundary = "routercloud_${System.currentTimeMillis()}"
        val meta = JSONObject().put("name", fileName)
            .put("parents", JSONArray().put(if (folderId.isEmpty()) "root" else folderId))
            .toString()
        val conn = (URL("$DRIVE_UPLOAD/files?uploadType=multipart").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 30_000
            readTimeout = 120_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
            setChunkedStreamingMode(64 * 1024)
        }
        conn.outputStream.use { out ->
            val w = OutputStreamWriter(out, Charsets.UTF_8)
            w.write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n")
            w.write(meta)
            w.write("\r\n--$boundary\r\nContent-Type: ${guessMime(fileName)}\r\n\r\n")
            w.flush()
            FileInputStream(file).use { input -> copyWithProgress(input, out, file.length(), prog, "upload") }
            w.write("\r\n--$boundary--\r\n")
            w.flush()
        }
        readResponse(conn)
    }

    private fun uploadDropbox(file: File, fileName: String, folderPath: String, prog: Prog? = null) {
        val token = validTokenBlocking("Dropbox")
            ?: throw Exception("Token Dropbox habis, login ulang.")
        val arg = JSONObject()
            .put("path", joinDbxPath(folderPath, fileName))
            .put("mode", "add").put("autorename", true).put("mute", false).toString()
        val conn = (URL("$DBX_CONTENT/2/files/upload").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 30_000
            readTimeout = 120_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Dropbox-API-Arg", arg)
            setRequestProperty("Content-Type", "application/octet-stream")
            setChunkedStreamingMode(64 * 1024)
        }
        conn.outputStream.use { out -> FileInputStream(file).use { input -> copyWithProgress(input, out, file.length(), prog, "upload") } }
        readResponse(conn)
    }

    private fun uploadMediaFire(file: File, fileName: String, folderKey: String, prog: Prog? = null) {
        val token = mfToken()
        // 1. upload/check -> uploadkey
        val checkParams = StringBuilder(
            "session_token=${enc(token)}&filename=${enc(fileName)}&response_format=json"
        )
        if (folderKey.isNotEmpty()) checkParams.append("&folder_key=").append(enc(folderKey))
        val checkRes = postForm("$MF_API/1.5/upload/check.php", checkParams.toString())
        val checkObj = JSONObject(checkRes)
        mfCheck(checkObj)
        val uploadKey = checkObj.optJSONObject("response")
            ?.optJSONObject("doupload")?.optString("uploadkey", "")
        if (uploadKey.isNullOrBlank()) throw Exception("MediaFire tidak memberi upload key.")
        // 2. upload/simple -> POST isi file mentah (bukan multipart form)
        val simpleUrl = "$MF_API/1.5/upload/simple.php" +
            "?session_token=${enc(token)}&uploadkey=${enc(uploadKey)}&response_format=json"
        val conn = (URL(simpleUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 30_000
            readTimeout = 120_000
            setRequestProperty("Content-Type", "application/octet-stream")
            setRequestProperty("x-filesize", file.length().toString())
            setRequestProperty("x-filetype", guessMime(fileName))
            setFixedLengthStreamingMode(file.length())
        }
        conn.outputStream.use { out -> FileInputStream(file).use { input -> copyWithProgress(input, out, file.length(), prog, "upload") } }
        mfCheck(JSONObject(readResponse(conn)))
        // 3. upload/poll_upload -> quickkey
        var quickKey = ""
        for (attempt in 0 until 15) {
            Thread.sleep(2000)
            val pollRes = postForm(
                "$MF_API/1.5/upload/poll_upload.php",
                "session_token=${enc(token)}&key=${enc(uploadKey)}&response_format=json"
            )
            val pollObj = JSONObject(pollRes)
            val resp = pollObj.optJSONObject("response")
            if (resp == null || resp.optString("result") != "Success") break
            quickKey = resp.optJSONObject("doupload")?.optString("quickkey", "") ?: ""
            if (quickKey.isNotBlank()) break
        }
        if (quickKey.isBlank()) {
            throw Exception("Upload MediaFire selesai tapi quickkey tidak didapat (cek di akun MediaFire).")
        }
    }

    private fun uploadTelegram(file: File, fileName: String, prog: Prog? = null) {
        val bot = store.getConfig("telegram_bot_token")
        if (bot.isBlank()) throw Exception("Isi dulu Bot Token Telegram di Pengaturan.")
        val chatId = ensureTelegramChatId(bot)
        val boundary = "routercloud_${System.currentTimeMillis()}"
        val conn = (URL("${OAuthConfig.TELEGRAM_API_BASE}$bot/sendDocument").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 30_000
            readTimeout = 120_000
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setChunkedStreamingMode(64 * 1024)
        }
        conn.outputStream.use { out ->
            val w = OutputStreamWriter(out, Charsets.UTF_8)
            w.write("--$boundary\r\nContent-Disposition: form-data; name=\"chat_id\"\r\n\r\n")
            w.write(chatId)
            w.write("\r\n--$boundary\r\nContent-Disposition: form-data; name=\"document\"; filename=\"$fileName\"\r\nContent-Type: ${guessMime(fileName)}\r\n\r\n")
            w.flush()
            FileInputStream(file).use { input -> copyWithProgress(input, out, file.length(), prog, "upload") }
            w.write("\r\n--$boundary--\r\n")
            w.flush()
        }
        val res = readResponse(conn)
        val obj = JSONObject(res)
        if (!obj.optBoolean("ok", false)) {
            throw Exception("Telegram menolak upload: ${obj.optString("description", "")}")
        }
        val result = obj.optJSONObject("result") ?: throw Exception("Respons Telegram tidak dikenal.")
        val doc = result.optJSONObject("document") ?: throw Exception("Respons Telegram tidak dikenal.")
        val idx = telegramIndex()
        val entry = JSONObject()
        entry.put("file_id", doc.optString("file_id"))
        entry.put("name", doc.optString("file_name", fileName))
        entry.put("size", doc.optLong("file_size", file.length()))
        entry.put("date", System.currentTimeMillis())
        entry.put("message_id", result.optLong("message_id", 0))
        idx.put(entry)
        saveTelegramIndex(idx)
    }

    // ---------- Download ke file cache (untuk pindah antar cloud) ----------

    private fun downloadToFile(service: String, id: String, out: File, prog: Prog? = null) {
        when (service) {
            "Google Drive" -> {
                val token = validTokenBlocking("Google Drive")
                    ?: throw Exception("Token Google Drive habis, login ulang.")
                streamToFile(openGet("$DRIVE_FILES/${enc(id)}?alt=media", token), out, prog)
            }
            "Dropbox" -> {
                val token = validTokenBlocking("Dropbox")
                    ?: throw Exception("Token Dropbox habis, login ulang.")
                val conn = (URL("$DBX_CONTENT/2/files/download").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 30_000
                    readTimeout = 120_000
                    setRequestProperty("Authorization", "Bearer $token")
                    setRequestProperty("Dropbox-API-Arg", JSONObject().put("path", id).toString())
                }
                streamToFile(conn, out, prog)
            }
            "MediaFire" -> {
                val link = mediaFireDownloadLink(id)
                streamToFile(openGet(link, null), out, prog)
            }
            "Telegram" -> {
                val bot = store.getConfig("telegram_bot_token")
                if (bot.isBlank()) throw Exception("Isi dulu Bot Token Telegram di Pengaturan.")
                val res = get("${OAuthConfig.TELEGRAM_API_BASE}$bot/getFile?file_id=${enc(id)}", null)
                val obj = JSONObject(res)
                if (!obj.optBoolean("ok", false)) throw Exception("Telegram: file tidak ditemukan.")
                val path = obj.getJSONObject("result").optString("file_path", "")
                if (path.isBlank()) throw Exception("Telegram: file_path kosong.")
                streamToFile(openGet("https://api.telegram.org/file/bot$bot/$path", null), out, prog)
            }
            else -> throw Exception("Layanan tidak dikenal: $service")
        }
    }

    private fun mediaFireDownloadLink(quickKey: String): String {
        val token = mfToken()
        val res = get(
            "$MF_API/1.5/file/get_links.php?session_token=${enc(token)}" +
                "&quick_key=${enc(quickKey)}&link_type=download&response_format=json",
            null
        )
        val obj = JSONObject(res)
        mfCheck(obj)
        val links = obj.optJSONObject("response")?.optJSONArray("links") ?: JSONArray()
        for (i in 0 until links.length()) {
            val dl = links.getJSONObject(i).optString("normal_download", "")
            if (dl.isNotBlank()) return dl
        }
        throw Exception("MediaFire tidak memberi link download.")
    }

    // ---------- Hapus sumber (dipakai delete + pindah) ----------

    private fun deleteSource(service: String, id: String) {
        when (service) {
            "Google Drive" -> {
                val token = validTokenBlocking("Google Drive")
                    ?: throw Exception("Token Google Drive habis, login ulang.")
                delete("$DRIVE_FILES/${enc(id)}", token)
            }
            "Dropbox" -> {
                val token = validTokenBlocking("Dropbox")
                    ?: throw Exception("Token Dropbox habis, login ulang.")
                postJson("$DBX_API/2/files/delete_v2", token, JSONObject().put("path", id).toString())
            }
            "MediaFire" -> {
                val token = mfToken()
                val res = postForm(
                    "$MF_API/1.5/file/delete.php",
                    "session_token=${enc(token)}&quick_key=${enc(id)}&response_format=json"
                )
                mfCheck(JSONObject(res))
            }
            "Telegram" -> deleteTelegramByFileId(id)
            else -> throw Exception("Layanan tidak dikenal: $service")
        }
    }

    private fun deleteTelegramByFileId(fileId: String) {
        val idx = telegramIndex()
        val next = JSONArray()
        var messageId = 0L
        for (i in 0 until idx.length()) {
            val e = idx.getJSONObject(i)
            if (e.optString("file_id") == fileId) {
                messageId = e.optLong("message_id", 0)
            } else {
                next.put(e)
            }
        }
        saveTelegramIndex(next)
        val chatId = store.getConfig("telegram_chat_id")
        val bot = store.getConfig("telegram_bot_token")
        if (chatId.isNotBlank() && bot.isNotBlank() && messageId != 0L) {
            try {
                postJson(
                    "${OAuthConfig.TELEGRAM_API_BASE}$bot/deleteMessage",
                    null,
                    JSONObject().put("chat_id", chatId).put("message_id", messageId).toString()
                )
            } catch (e: Exception) {
                Log.w(TAG, "deleteMessage Telegram gagal (diabaikan): ${e.message}")
            }
        }
    }

    // ---------- Telegram: chat_id + index lokal ----------

    private fun ensureTelegramChatId(bot: String): String {
        val saved = store.getConfig("telegram_chat_id")
        if (saved.isNotBlank()) return saved
        val res = get("${OAuthConfig.TELEGRAM_API_BASE}$bot/getUpdates", null)
        val obj = JSONObject(res)
        val results = obj.optJSONArray("result") ?: JSONArray()
        for (i in results.length() - 1 downTo 0) {
            val r = results.getJSONObject(i)
            val chat = r.optJSONObject("message")?.optJSONObject("chat")
                ?: r.optJSONObject("channel_post")?.optJSONObject("chat")
            val id = chat?.optString("id", "")
            if (!id.isNullOrBlank()) {
                store.setConfig("telegram_chat_id", id)
                return id
            }
        }
        throw Exception("Buka Telegram, kirim /start ke bot, lalu coba upload lagi.")
    }

    private fun telegramIndex(): JSONArray {
        val raw = store.getConfig("telegram_file_index")
        if (raw.isBlank()) return JSONArray()
        return try {
            JSONArray(raw)
        } catch (e: Exception) {
            JSONArray()
        }
    }

    private fun saveTelegramIndex(arr: JSONArray) {
        store.setConfig("telegram_file_index", arr.toString())
        // Cadangan ke penyimpanan publik — tidak ikut terhapus saat uninstall.
        try {
            backupTelegramIndex(arr.toString())
        } catch (e: Exception) {
            Log.w(TAG, "backup index Telegram gagal (diabaikan): ${e.message}")
        }
    }

    // ---------- Cadangan index Telegram (v1.6) ----------
    //
    // Akar masalah daftar hilang tiap update: update APK wajib uninstall
    // (tanda tangan berubah), dan uninstall menghapus EncryptedShared-
    // Preferences beserta index lokal Telegram. File di chat bot sendiri
    // aman, tapi Bot API tidak bisa mengambil riwayat chat lama, jadi
    // daftar tidak bisa dibangun ulang dari server.
    //
    // Solusi: setiap kali index berubah, tulis juga salinannya ke
    // Documents/RouterCloud/telegram-index.json (lokasi publik — TIDAK
    // ikut terhapus saat uninstall). Saat start / saat daftar dibuka,
    // bila index lokal kosong tapi cadangan ada, impor otomatis.
    // Index lokal terenkripsi tetap jadi penyimpanan utama.

    private fun backupTelegramIndex(json: String) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val resolver = activity.contentResolver
                val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val projection = arrayOf(MediaStore.Files.FileColumns._ID)
                val selection = MediaStore.Files.FileColumns.RELATIVE_PATH + "=? AND " +
                    MediaStore.Files.FileColumns.DISPLAY_NAME + "=?"
                val args = arrayOf("Documents/RouterCloud/", BACKUP_FILE_NAME)
                var uri: Uri? = null
                resolver.query(collection, projection, selection, args, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val id = c.getLong(c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID))
                        uri = ContentUris.withAppendedId(collection, id)
                    }
                }
                if (uri == null) {
                    val values = ContentValues().apply {
                        put(MediaStore.Files.FileColumns.DISPLAY_NAME, BACKUP_FILE_NAME)
                        put(MediaStore.Files.FileColumns.MIME_TYPE, "application/json")
                        put(MediaStore.Files.FileColumns.RELATIVE_PATH, "Documents/RouterCloud/")
                    }
                    uri = resolver.insert(collection, values)
                }
                // Salin ke val lokal supaya smart cast jalan di dalam closure use{}.
                val outUri = uri
                if (outUri != null) {
                    resolver.openOutputStream(outUri, "wt")?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    }
                }
            } else {
                // API < 29: lokasi app-specific (tidak sekuat MediaStore,
                // tapi tetap lebih baik daripada tidak ada cadangan).
                @Suppress("DEPRECATION")
                val dir = File(
                    activity.getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS),
                    "RouterCloud"
                )
                if (!dir.exists()) dir.mkdirs()
                File(dir, BACKUP_FILE_NAME).writeText(json, Charsets.UTF_8)
            }
        } catch (e: Exception) {
            Log.w(TAG, "backupTelegramIndex gagal: ${e.message}")
        }
    }

    private fun readTelegramIndexBackup(): String {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val resolver = activity.contentResolver
                val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val projection = arrayOf(MediaStore.Files.FileColumns._ID)
                val selection = MediaStore.Files.FileColumns.RELATIVE_PATH + "=? AND " +
                    MediaStore.Files.FileColumns.DISPLAY_NAME + "=?"
                val args = arrayOf("Documents/RouterCloud/", BACKUP_FILE_NAME)
                resolver.query(collection, projection, selection, args, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val id = c.getLong(c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID))
                        val uri = ContentUris.withAppendedId(collection, id)
                        resolver.openInputStream(uri)?.use { input ->
                            return input.readBytes().toString(Charsets.UTF_8)
                        }
                    }
                }
                return ""
            } else {
                @Suppress("DEPRECATION")
                val f = File(
                    File(
                        activity.getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS),
                        "RouterCloud"
                    ),
                    BACKUP_FILE_NAME
                )
                return if (f.exists()) f.readText(Charsets.UTF_8) else ""
            }
        } catch (e: Exception) {
            Log.w(TAG, "readTelegramIndexBackup gagal: ${e.message}")
            return ""
        }
    }

    /**
     * Pulihkan index Telegram dari cadangan bila index lokal kosong.
     * Kembalikan jumlah file yang dipulihkan (0 = tidak ada yang dipulihkan).
     * Aman dipanggil berulang: bila index lokal sudah terisi, tidak ngapa-ngapain.
     */
    fun restoreTelegramIndexIfNeeded(): Int {
        return try {
            if (telegramIndex().length() > 0) return 0
            val raw = readTelegramIndexBackup()
            if (raw.isBlank()) return 0
            val arr = try {
                JSONArray(raw)
            } catch (e: Exception) {
                return 0
            }
            if (arr.length() == 0) return 0
            saveTelegramIndex(arr)
            arr.length()
        } catch (e: Exception) {
            Log.w(TAG, "restoreTelegramIndexIfNeeded gagal: ${e.message}")
            0
        }
    }

    // ---------- HTTP kecil (tanpa library tambahan) ----------

    private fun openGet(url: String, bearer: String?): HttpURLConnection {
        return (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 30_000
            readTimeout = 120_000
            if (bearer != null) setRequestProperty("Authorization", "Bearer $bearer")
        }
    }

    private fun get(url: String, bearer: String?): String = readResponse(openGet(url, bearer))

    private fun postJson(url: String, bearer: String?, json: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 30_000
            readTimeout = 60_000
            setRequestProperty("Content-Type", "application/json")
            if (bearer != null) setRequestProperty("Authorization", "Bearer $bearer")
        }
        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(json) }
        return readResponse(conn)
    }

    private fun postForm(url: String, formBody: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 30_000
            readTimeout = 60_000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(formBody) }
        return readResponse(conn)
    }

    private fun patchJson(url: String, bearer: String, json: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "PATCH"
            doOutput = true
            connectTimeout = 30_000
            readTimeout = 60_000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $bearer")
        }
        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(json) }
        return readResponse(conn)
    }

    private fun delete(url: String, bearer: String?): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "DELETE"
            connectTimeout = 30_000
            readTimeout = 60_000
            if (bearer != null) setRequestProperty("Authorization", "Bearer $bearer")
        }
        return readResponse(conn)
    }

    private fun readResponse(conn: HttpURLConnection): String {
        val code = conn.responseCode
        val text = readText(if (code in 200..299) conn.inputStream else conn.errorStream)
        if (code !in 200..299) throw Exception("HTTP $code: ${text.take(200)}")
        return text
    }

    private fun readText(stream: InputStream?): String {
        if (stream == null) return ""
        return BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
    }

    private fun streamToFile(conn: HttpURLConnection, out: File, prog: Prog? = null) {
        val code = conn.responseCode
        if (code !in 200..299) {
            val err = readText(conn.errorStream)
            throw Exception("HTTP $code: ${err.take(200)}")
        }
        // Content-Length bisa -1 (chunked) — progres tetap jalan tanpa persen.
        val total = conn.contentLengthLong
        conn.inputStream.use { input ->
            FileOutputStream(out).use { output ->
                copyWithProgress(input, output, total, prog, "download")
            }
        }
    }

    // ---------- Util ----------

    /** Token OAuth yang masih berlaku (refresh otomatis bila perlu). */
    private fun validTokenBlocking(service: String): String? {
        var result: String? = null
        val latch = CountDownLatch(1)
        oauth.getValidAccessToken(service) { t ->
            result = t
            latch.countDown()
        }
        latch.await(30, TimeUnit.SECONDS)
        return result
    }

    private fun mfCheck(obj: JSONObject) {
        val resp = obj.optJSONObject("response")
            ?: throw Exception("Respons MediaFire tidak dikenal.")
        if (resp.optString("result") != "Success") {
            throw Exception("MediaFire: " + resp.optString("message", resp.optString("result", "gagal")))
        }
    }

    private fun joinDbxPath(parent: String, name: String): String {
        return if (parent.isEmpty()) "/$name" else "$parent/$name"
    }

    private fun guessMime(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext.isEmpty()) return "application/octet-stream"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream"
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun ui(block: () -> Unit) = activity.runOnUiThread(block)

    private fun okJson(msg: String): String =
        JSONObject().put("ok", true).put("message", msg).toString()

    private fun errJson(e: Exception, code: String? = null): String {
        val obj = JSONObject().put("ok", false)
            .put("error", (e.message ?: "Gagal.").take(200))
        if (code != null) obj.put("code", code)
        return obj.toString()
    }

    /** HTTP 403 di Google Drive sesudah ganti scope = token lama, minta login ulang. */
    private fun driveCode(service: String, e: Exception): String? {
        if (service == "Google Drive" && (e.message ?: "").contains("403")) return "relogin_google"
        return null
    }

    companion object {
        private const val TAG = "CloudFiles"
        const val MAX_BYTES = 50L * 1024 * 1024
        private const val BACKUP_FILE_NAME = "telegram-index.json"
        private const val DRIVE_FILES = "https://www.googleapis.com/drive/v3/files"
        private const val DRIVE_UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
        private const val DBX_API = "https://api.dropboxapi.com"
        private const val DBX_CONTENT = "https://content.dropboxapi.com"
        private const val MF_API = "https://www.mediafire.com/api"
    }
}
