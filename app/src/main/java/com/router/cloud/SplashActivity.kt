package com.router.cloud

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream

/**
 * Splash screen v1.7: memutar video intro VyokerDEV sampai selesai
 * (~5,7 detik), lalu buka MainActivity.
 *
 * TIDAK BISA di-skip (perintah Alfi): ketukan layar tidak melakukan apa-apa.
 * Fail-open: bila video gagal dimuat/diputar, langsung ke MainActivity supaya
 * aplikasi tidak pernah macet di splash.
 *
 * Video disimpan di repo sebagai base64 text (res/raw/vyoker_intro_b64.txt)
 * karena push API GitHub hanya menerima file teks; di-decode ke cache saat
 * pertama kali splash dibuka, lalu dipakai ulang.
 */
class SplashActivity : AppCompatActivity() {

    companion object {
        // Ukuran asli vyoker_intro.webm (byte) — dipakai memvalidasi hasil decode.
        private const val VIDEO_BYTES = 229626L
    }

    private var started = false
    private var videoView: VideoView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val video = VideoView(this)
        video.setBackgroundColor(android.graphics.Color.BLACK)
        videoView = video
        setContentView(video)
        try {
            val file = introFile()
            if (file == null) {
                goMain()
                return
            }
            video.setVideoURI(Uri.fromFile(file))
            video.setOnPreparedListener { it.isLooping = false; video.start() }
            video.setOnCompletionListener { goMain() }
            video.setOnErrorListener { _, _, _ -> goMain(); true }
            // Pengaman: bila video tidak kunjung diputar (codec/file
            // bermasalah), tetap lanjut ke MainActivity setelah 8 detik.
            video.postDelayed({
                try {
                    if (!started && !video.isPlaying) goMain()
                } catch (e: Exception) {
                    goMain()
                }
            }, 8000)
        } catch (e: Exception) {
            goMain()
        }
    }

    /** Decode aset base64 ke cache (dipakai ulang bila sudah ada dan utuh). */
    private fun introFile(): File? {
        return try {
            val out = File(cacheDir, "vyoker_intro.webm")
            if (out.exists() && out.length() == VIDEO_BYTES) return out
            val raw = resources.openRawResource(R.raw.vyoker_intro_b64).readBytes()
            val bytes = Base64.decode(String(raw, Charsets.UTF_8).trim(), Base64.DEFAULT)
            FileOutputStream(out).use { it.write(bytes) }
            if (out.length() == VIDEO_BYTES) out else null
        } catch (e: Exception) {
            null
        }
    }

    private fun goMain() {
        if (started) return
        started = true
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    override fun onDestroy() {
        try { videoView?.stopPlayback() } catch (e: Exception) { /* abaikan */ }
        videoView = null
        super.onDestroy()
    }
}
