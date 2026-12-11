package com.router.cloud

import android.content.ContentValues
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import android.webkit.MimeTypeMap
import android.widget.Button
import android.widget.ImageView
import android.widget.MediaController
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileInputStream

/**
 * Preview file di dalam aplikasi (v2.0).
 * Gambar (jpg/png/webp/gif/bmp — gif hanya frame pertama),
 * teks (txt/md/csv/log, 200 KB pertama), video (mp4/webm/mov).
 * PDF TIDAK ikut v2.0 (ditunda). File cache dihapus saat activity
 * ditutup — jangan simpan file preview di tempat lain.
 */
class PreviewActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PATH = "path"
        const val EXTRA_NAME = "name"
        const val EXTRA_MIME = "mime"
        private const val TEXT_MAX_BYTES = 200 * 1024
    }

    private var previewFile: File? = null
    private var videoView: VideoView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_preview)

        val path = intent.getStringExtra(EXTRA_PATH) ?: ""
        val name = intent.getStringExtra(EXTRA_NAME) ?: "File"
        val mime = intent.getStringExtra(EXTRA_MIME) ?: ""
        val file = File(path)
        if (path.isBlank() || !file.exists()) {
            Toast.makeText(this, "File preview tidak ditemukan.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        previewFile = file

        findViewById<TextView>(R.id.previewTitle).text = name
        findViewById<Button>(R.id.previewClose).setOnClickListener { finish() }
        findViewById<Button>(R.id.previewDownload).setOnClickListener {
            saveToDownloads(file, name)
        }
        findViewById<Button>(R.id.previewOpenWith).setOnClickListener {
            openWith(file, mime)
        }

        when (previewKind(name)) {
            "image" -> showImage(file)
            "text" -> showText(file)
            "video" -> showVideo(file)
            else -> {
                Toast.makeText(this, "Tipe file ini tidak bisa di-preview.", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    override fun onDestroy() {
        try { videoView?.stopPlayback() } catch (e: Exception) { /* abaikan */ }
        // Cache preview selalu dihapus saat preview ditutup (v2.0).
        try { previewFile?.delete() } catch (e: Exception) { /* abaikan */ }
        super.onDestroy()
    }

    private fun previewKind(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "jpg", "jpeg", "png", "webp", "gif", "bmp" -> "image"
            "txt", "md", "csv", "log" -> "text"
            "mp4", "webm", "mov" -> "video"
            else -> ""
        }
    }

    /** Decode gambar dengan sampling supaya gambar besar tidak kehabisan memori. */
    private fun showImage(file: File) {
        val imageView = findViewById<ImageView>(R.id.previewImage)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeFile(file.absolutePath, opts)
        if (bmp == null) {
            Toast.makeText(this, "Gambar tidak bisa dibuka.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        imageView.setImageBitmap(bmp)
        imageView.visibility = View.VISIBLE
    }

    /** Teks: 200 KB pertama + catatan bila dipotong. */
    private fun showText(file: File) {
        val scroll = findViewById<ScrollView>(R.id.previewTextScroll)
        val textView = findViewById<TextView>(R.id.previewText)
        val buf = ByteArray(TEXT_MAX_BYTES)
        val n = FileInputStream(file).use { it.read(buf) }
        val read = if (n < 0) 0 else n
        var text = String(buf, 0, read, Charsets.UTF_8)
        if (file.length() > TEXT_MAX_BYTES) {
            text += "\n\n[Dipotong — hanya 200 KB pertama ditampilkan.]"
        }
        textView.text = text
        scroll.visibility = View.VISIBLE
    }

    private fun showVideo(file: File) {
        val video = findViewById<VideoView>(R.id.previewVideo)
        videoView = video
        val mc = MediaController(this)
        mc.setAnchorView(video)
        video.setMediaController(mc)
        video.setVideoPath(file.absolutePath)
        video.setOnPreparedListener { it.start() }
        video.setOnErrorListener { _, _, _ ->
            Toast.makeText(this, "Video tidak bisa diputar.", Toast.LENGTH_LONG).show()
            true
        }
        video.visibility = View.VISIBLE
    }

    /** Simpan salinan file preview ke folder Downloads (MediaStore, API 29+). */
    private fun saveToDownloads(file: File, displayName: String) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val name = uniqueDownloadsName(displayName)
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, guessMime(displayName))
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw Exception("Tidak bisa membuat file di Downloads.")
                contentResolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(file).use { input -> input.copyTo(out) }
                } ?: throw Exception("Tidak bisa menulis file.")
                Toast.makeText(this, "Disimpan ke Downloads: $name", Toast.LENGTH_LONG).show()
            } else {
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!dir.exists()) dir.mkdirs()
                val dest = File(dir, displayName)
                file.copyTo(dest, overwrite = true)
                Toast.makeText(this, "Disimpan ke Downloads: $displayName", Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal menyimpan: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /** Nama unik di Downloads (API 29+): tambah " (2)", " (3)", ... bila bentrok. */
    private fun uniqueDownloadsName(displayName: String): String {
        var candidate = displayName
        var n = 2
        while (downloadsNameExists(candidate)) {
            val dot = displayName.lastIndexOf('.')
            candidate = if (dot > 0) displayName.substring(0, dot) + " (" + n + ")" + displayName.substring(dot)
            else displayName + " (" + n + ")"
            n++
        }
        return candidate
    }

    private fun downloadsNameExists(displayName: String): Boolean {
        return try {
            val uri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val projection = arrayOf(MediaStore.Downloads._ID)
            val selection = MediaStore.MediaColumns.DISPLAY_NAME + "=?"
            contentResolver.query(uri, projection, selection, arrayOf(displayName), null)?.use { c ->
                c.moveToFirst()
            } ?: false
        } catch (e: Exception) {
            false
        }
    }

    /** Buka file dengan aplikasi lain (FileProvider, v2.0). */
    private fun openWith(file: File, mime: String) {
        try {
            val uri: Uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, if (mime.isNotBlank()) mime else guessMime(file.name))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Buka dengan"))
        } catch (e: Exception) {
            Toast.makeText(this, "Tidak ada aplikasi yang bisa membuka file ini.", Toast.LENGTH_LONG).show()
        }
    }

    private fun guessMime(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext.isEmpty()) return "application/octet-stream"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream"
    }
}
