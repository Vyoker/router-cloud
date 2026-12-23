package com.router.cloud

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.view.View
import android.webkit.MimeTypeMap
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileInputStream

/**
 * Preview file di dalam aplikasi.
 * Gambar (jpg/png/webp/gif/bmp — gif hanya frame pertama),
 * teks (txt/md/csv/log, 200 KB pertama), video (mp4/webm/mov),
 * PDF halaman satu-satu (PdfRenderer, tanpa zoom cubit, v2.1),
 * musik (mp3/wav/ogg/flac/m4a, MediaPlayer, tanpa background, v2.1).
 * File cache dihapus saat activity ditutup — jangan simpan file
 * preview di tempat lain.
 */
class PreviewActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PATH = "path"
        const val EXTRA_NAME = "name"
        const val EXTRA_MIME = "mime"
        private const val TEXT_MAX_BYTES = 200 * 1024
        // Batas resolusi render halaman PDF (anti-OOM di halaman raksasa).
        private const val PDF_MAX_WIDTH = 1600
        private const val PDF_MAX_HEIGHT = 2400
    }

    private var previewFile: File? = null
    private var videoView: VideoView? = null
    private var pdfRenderer: PdfRenderer? = null
    private var pdfFd: ParcelFileDescriptor? = null
    private var pdfPageIndex = 0
    private var pdfRenderSeq = 0
    private var audioPlayer: MediaPlayer? = null
    private val audioHandler = Handler(Looper.getMainLooper())
    private var audioTicker: Runnable? = null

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
            "pdf" -> showPdf(file)
            "audio" -> showAudio(file)
            else -> {
                Toast.makeText(this, "Tipe file ini tidak bisa di-preview.", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    override fun onDestroy() {
        try { videoView?.stopPlayback() } catch (e: Exception) { /* abaikan */ }
        // Musik berhenti saat preview ditutup (tanpa background, v2.1).
        audioTicker?.let { audioHandler.removeCallbacks(it) }
        try { audioPlayer?.stop() } catch (e: Exception) { /* abaikan */ }
        try { audioPlayer?.release() } catch (e: Exception) { /* abaikan */ }
        audioPlayer = null
        // Renderer + file descriptor PDF ditutup sebelum cache dihapus.
        try { pdfRenderer?.close() } catch (e: Exception) { /* abaikan */ }
        pdfRenderer = null
        try { pdfFd?.close() } catch (e: Exception) { /* abaikan */ }
        pdfFd = null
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
            "pdf" -> "pdf"
            "mp3", "wav", "ogg", "flac", "m4a" -> "audio"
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

    /**
     * PDF (v2.1): PdfRenderer bawaan Android, halaman satu-satu pas
     * lebar layar, tombol sebelumnya/berikutnya + "Halaman N dari M".
     * Tanpa zoom cubit. Render di background thread; PdfRenderer tidak
     * thread-safe jadi open/render/close halaman disinkronkan.
     */
    private fun showPdf(file: File) {
        val renderer = try {
            val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            pdfFd = fd
            PdfRenderer(fd)
        } catch (e: Exception) {
            Toast.makeText(this, "PDF tidak bisa dibuka.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        if (renderer.pageCount <= 0) {
            Toast.makeText(this, "PDF tidak punya halaman.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        pdfRenderer = renderer
        findViewById<ScrollView>(R.id.previewPdfScroll).visibility = View.VISIBLE
        findViewById<LinearLayout>(R.id.previewPdfBar).visibility = View.VISIBLE
        findViewById<Button>(R.id.previewPdfPrev).setOnClickListener {
            renderPdfPage(pdfPageIndex - 1)
        }
        findViewById<Button>(R.id.previewPdfNext).setOnClickListener {
            renderPdfPage(pdfPageIndex + 1)
        }
        renderPdfPage(0)
    }

    private fun renderPdfPage(index: Int) {
        val renderer = pdfRenderer ?: return
        if (index < 0 || index >= renderer.pageCount) return
        pdfPageIndex = index
        findViewById<TextView>(R.id.previewPdfPageLabel).text =
            "Halaman ${index + 1} dari ${renderer.pageCount}"
        findViewById<Button>(R.id.previewPdfPrev).isEnabled = index > 0
        findViewById<Button>(R.id.previewPdfNext).isEnabled = index < renderer.pageCount - 1
        val seq = ++pdfRenderSeq
        val targetWidth = minOf(resources.displayMetrics.widthPixels, PDF_MAX_WIDTH)
        Thread {
            try {
                val bmp = synchronized(renderer) {
                    val page = renderer.openPage(index)
                    try {
                        val scale = minOf(
                            targetWidth.toFloat() / page.width,
                            PDF_MAX_HEIGHT.toFloat() / page.height
                        )
                        val w = maxOf(1, (page.width * scale).toInt())
                        val h = maxOf(1, (page.height * scale).toInt())
                        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        // Halaman PDF transparan — isi putih dulu supaya
                        // teks hitam terbaca di latar gelap aplikasi.
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap
                    } finally {
                        page.close()
                    }
                }
                runOnUiThread {
                    if (seq == pdfRenderSeq && !isFinishing && !isDestroyed) {
                        val scroll = findViewById<ScrollView>(R.id.previewPdfScroll)
                        findViewById<ImageView>(R.id.previewPdfImage).setImageBitmap(bmp)
                        scroll.scrollTo(0, 0)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(this, "Halaman PDF tidak bisa ditampilkan.", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }.start()
    }

    /**
     * Musik (v2.1): MediaPlayer dari file cache, play/pause, seek bar
     * yang bisa digeser, teks posisi/durasi. Berhenti saat preview
     * ditutup (onDestroy) — tanpa background playback.
     */
    private fun showAudio(file: File) {
        val box = findViewById<LinearLayout>(R.id.previewAudioBox)
        val playBtn = findViewById<Button>(R.id.previewAudioPlay)
        val seek = findViewById<SeekBar>(R.id.previewAudioSeek)
        val timeLabel = findViewById<TextView>(R.id.previewAudioTime)
        box.visibility = View.VISIBLE
        playBtn.isEnabled = false
        timeLabel.text = "Memuat musik..."

        val player = MediaPlayer()
        audioPlayer = player
        try {
            player.setDataSource(file.absolutePath)
        } catch (e: Exception) {
            Toast.makeText(this, "Musik tidak bisa diputar.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        player.setOnPreparedListener { mp ->
            seek.max = maxOf(1, mp.duration)
            seek.progress = 0
            timeLabel.text = "0:00 / " + formatDuration(mp.duration)
            playBtn.isEnabled = true
            playBtn.text = getString(R.string.preview_play)
        }
        player.setOnCompletionListener {
            playBtn.text = getString(R.string.preview_play)
            seek.progress = seek.max
            timeLabel.text = formatDuration(player.duration) + " / " + formatDuration(player.duration)
        }
        player.setOnErrorListener { _, _, _ ->
            Toast.makeText(this, "Musik tidak bisa diputar.", Toast.LENGTH_LONG).show()
            playBtn.isEnabled = false
            true
        }
        playBtn.setOnClickListener {
            try {
                if (player.isPlaying) {
                    player.pause()
                    playBtn.text = getString(R.string.preview_play)
                } else {
                    // Sudah selesai putar -> mulai dari awal lagi.
                    if (player.duration > 0 && player.currentPosition >= player.duration) {
                        player.seekTo(0)
                    }
                    player.start()
                    playBtn.text = getString(R.string.preview_pause)
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Musik tidak bisa diputar.", Toast.LENGTH_LONG).show()
            }
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    try { player.seekTo(progress) } catch (e: Exception) { /* abaikan */ }
                    timeLabel.text = formatDuration(progress) + " / " + formatDuration(player.duration)
                }
            }
            override fun onStartTrackingTouch(bar: SeekBar?) { /* tidak ada aksi */ }
            override fun onStopTrackingTouch(bar: SeekBar?) { /* tidak ada aksi */ }
        })
        // Progres berjalan tiap 500 ms selama layar preview terbuka.
        val ticker = object : Runnable {
            override fun run() {
                try {
                    if (player.duration > 0) {
                        seek.progress = player.currentPosition
                        timeLabel.text = formatDuration(player.currentPosition) +
                            " / " + formatDuration(player.duration)
                    }
                } catch (e: Exception) { /* player sudah dilepas */ }
                audioHandler.postDelayed(this, 500)
            }
        }
        audioTicker = ticker
        audioHandler.postDelayed(ticker, 500)
        try {
            player.prepareAsync()
        } catch (e: Exception) {
            Toast.makeText(this, "Musik tidak bisa diputar.", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun formatDuration(ms: Int): String {
        val totalSec = maxOf(0, ms / 1000)
        val min = totalSec / 60
        val sec = totalSec % 60
        return min.toString() + ":" + sec.toString().padStart(2, '0')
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
