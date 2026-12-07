package com.router.cloud

import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream

/**
 * Splash screen v1.9: logo statis VyokerDEV sebagai latar, video intro
 * diputar DI ATASNYA sampai selesai (~4,4 detik), lalu MainActivity.
 *
 * TIDAK BISA di-skip (perintah Alfi): ketukan layar tidak melakukan apa-apa.
 * Fail-open: bila video gagal dimuat/diputar, logo statis tetap terlihat
 * sebentar lalu lanjut ke MainActivity, supaya aplikasi tidak pernah
 * macet di splash dan layar tidak pernah hitam kosong.
 *
 * Latar v1.9 (bug v1.8 TERBUKTI: video mp4 isinya ~93% hitam —
 * kecerahan frame 0–18/255, puncak 17,9 di 3,5 dtk — di atas background
 * hitam, layar praktis hitam total meski video berputar normal).
 * Logo statis = frame 3,5 dtk video yang dicerahkan (gamma 2.0,
 * YAVG 31 -> 83), disimpan sebagai base64 text di res/raw
 * (splash_logo_b64.txt, pola yang sama dengan video) karena push API
 * GitHub hanya menerima file teks; di-decode ke cache saat splash
 * dibuka, lalu dipakai ulang. VideoView dibuat transparan supaya logo
 * kelihatan sebelum video mulai diputar.
 *
 * Video disimpan di repo sebagai base64 text (res/raw/vyoker_intro_b64.txt)
 * karena push API GitHub hanya menerima file teks; di-decode ke cache saat
 * pertama kali splash dibuka, lalu dipakai ulang.
 */
class SplashActivity : AppCompatActivity() {

    companion object {
        // Ukuran vyoker_intro.mp4 (byte) — dipakai memvalidasi hasil decode.
        private const val VIDEO_BYTES = 298486L
        // Ukuran splash_logo.png (byte) — frame 3,5 dtk dicerahkan gamma 2.0.
        private const val LOGO_BYTES = 67635L
    }

    private var started = false
    private var videoView: VideoView? = null
    private var logoView: ImageView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Latar jendela hitam pekat — jangan biarkan tema (#121212) bocor.
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        // Logo statis di BELAKANG video (FIT_CENTER: kotak 480x480 diskala
        // ke lebar layar dan dipusatkan — posisinya sama dengan kotak video).
        val logo = ImageView(this)
        logo.setBackgroundColor(Color.BLACK)
        logo.scaleType = ImageView.ScaleType.FIT_CENTER
        logo.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        root.addView(logo)
        logoView = logo
        try {
            logoFile()?.let { f ->
                BitmapFactory.decodeFile(f.absolutePath)?.let { bmp ->
                    logo.setImageBitmap(bmp)
                }
            }
        } catch (e: Exception) { /* logo gagal — video tetap jalan */ }
        val video = VideoView(this)
        // Transparan supaya logo kelihatan sebelum video mulai diputar.
        video.setBackgroundColor(Color.TRANSPARENT)
        val params = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        params.gravity = Gravity.CENTER
        video.layoutParams = params
        root.addView(video)
        videoView = video
        setContentView(root)
        try {
            val file = introFile()
            if (file == null) {
                showLogoThenMain()
                return
            }
            video.setVideoURI(Uri.fromFile(file))
            video.setOnPreparedListener { it.isLooping = false; video.start() }
            video.setOnCompletionListener { goMain() }
            video.setOnErrorListener { _, _, _ -> showLogoThenMain(); true }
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
            showLogoThenMain()
        }
    }

    /**
     * Video gagal: sembunyikan VideoView supaya logo statis kelihatan,
     * lalu lanjut ke MainActivity setelah 2,5 detik (logo sempat terlihat,
     * aplikasi tidak pernah macet di splash).
     */
    private fun showLogoThenMain() {
        if (started) return
        try { videoView?.visibility = android.view.View.GONE } catch (e: Exception) { /* abaikan */ }
        logoView?.postDelayed({ goMain() }, 2500)
    }

    /** Decode aset base64 logo ke cache (dipakai ulang bila sudah ada dan utuh). */
    private fun logoFile(): File? {
        return try {
            val out = File(cacheDir, "splash_logo.png")
            if (out.exists() && out.length() == LOGO_BYTES) return out
            val raw = resources.openRawResource(R.raw.splash_logo_b64).readBytes()
            val bytes = Base64.decode(String(raw, Charsets.UTF_8).trim(), Base64.DEFAULT)
            FileOutputStream(out).use { it.write(bytes) }
            if (out.length() == LOGO_BYTES) out else null
        } catch (e: Exception) {
            null
        }
    }

    /** Decode aset base64 ke cache (dipakai ulang bila sudah ada dan utuh). */
    private fun introFile(): File? {
        return try {
            val out = File(cacheDir, "vyoker_intro.mp4")
            if (out.exists() && out.length() == VIDEO_BYTES) return out
            // Cache lama v1.7 (webm) dibersihkan supaya tidak tertukar.
            try {
                val old = File(cacheDir, "vyoker_intro.webm")
                if (old.exists()) old.delete()
            } catch (e: Exception) { /* abaikan */ }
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
        logoView = null
        super.onDestroy()
    }
}
