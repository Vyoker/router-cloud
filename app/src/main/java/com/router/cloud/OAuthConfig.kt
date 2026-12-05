package com.router.cloud

/**
 * Konfigurasi OAuth tiap layanan.
 *
 * Client ID / App Key / API ID di sini hanya nilai DEFAULT (kosong).
 * Nilai sebenarnya diisi Alfi lewat panel Pengaturan di aplikasi
 * (disimpan terenkripsi di HP lewat AppConfig) — JANGAN menaruh
 * client secret, bot token, atau password apa pun di file ini,
 * karena repo ini PUBLIK.
 *
 * Google: client Android butuh package name + SHA-1 keystore penanda
 * tangan. SHA-1 berubah tiap build selama workflow masih membuat
 * keystore debug baru — jadi untuk Google login yang awet, pakai
 * keystore permanen (lihat build-apk.yml v5 di root repo).
 * Dropbox: PKCE, tanpa secret. MediaFire: login langsung via Core
 * API 1.5 user/get_session_token (v1.4 — MF.login JS SDK dicabut,
 * lihat komentar di bawah). Telegram: BUKAN OAuth2 — pakai token bot.
 */
object OAuthConfig {
    const val REDIRECT_URI = "com.router.cloud:/oauth2redirect"

    // Google Drive — OAuth2 + PKCE
    // v1.3: scope PENUH — file manager harus melihat SEMUA file Drive,
    // bukan hanya file buatan aplikasi (drive.file). Token lama yang
    // ber-scope drive.file TIDAK bisa di-refresh ke scope baru:
    // Alfi WAJIB login ulang Google Drive setelah update ini (ketuk
    // tombol Google Drive; consent screen mode Testing tetap jalan
    // dengan test user).
    const val GOOGLE_AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
    const val GOOGLE_TOKEN_URL = "https://oauth2.googleapis.com/token"
    const val GOOGLE_SCOPE = "https://www.googleapis.com/auth/drive"
    const val GOOGLE_VERIFY_URL = "https://www.googleapis.com/drive/v3/about?fields=user"
    const val GOOGLE_ABOUT_URL = "https://www.googleapis.com/drive/v3/about?fields=user,storageQuota"

    // Dropbox — OAuth2 + PKCE
    const val DROPBOX_AUTH_URL = "https://www.dropbox.com/oauth2/authorize"
    const val DROPBOX_TOKEN_URL = "https://api.dropboxapi.com/oauth2/token"
    const val DROPBOX_VERIFY_URL = "https://api.dropboxapi.com/2/users/get_current_account"
    const val DROPBOX_SPACE_URL = "https://api.dropboxapi.com/2/users/get_space_usage"

    // MediaFire — Core API 1.5, login LANGSUNG via user/get_session_token.
    // v1.4: MF.login JS SDK + popup WebView DICABUT. Alasan (terverifikasi
    // 6 Des 2026): SDK dan API-nya sendiri masih hidup (200), tapi alur
    // popup window.open/window.name/postMessage TIDAK bisa mengembalikan
    // token di WebView Android, dan halaman developer lama sudah mati
    // (developers.mediafire.com 403, myaccount/developer 404) sehingga
    // Alfi tidak bisa daftar App ID. Login baru: email + password akun
    // MediaFire + App ID + API Key, signature SHA1(email + password +
    // app_id + api_key), token v1 (10 menit, diperpanjang otomatis via
    // renew_session_token). Kredensial hanya dikirim ke mediafire.com
    // via HTTPS dan tersimpan terenkripsi di HP.
    const val MF_GET_SESSION_TOKEN_URL = "https://www.mediafire.com/api/1.5/user/get_session_token.php"
    const val MF_RENEW_TOKEN_URL = "https://www.mediafire.com/api/1.5/user/renew_session_token.php"
    const val MF_GET_INFO_URL = "https://www.mediafire.com/api/1.5/user/get_info.php"
    const val MF_GET_SETTINGS_URL = "https://www.mediafire.com/api/1.5/user/get_settings.php"

    // Telegram — Bot API (bukan OAuth2)
    const val TELEGRAM_API_BASE = "https://api.telegram.org/bot"
}
