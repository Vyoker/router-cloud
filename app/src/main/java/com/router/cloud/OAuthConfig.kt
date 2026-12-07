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
 * Dropbox: PKCE, tanpa secret. Box: OAuth2 + PKCE, token ditukar
 * dengan client_secret (diisi user di Pengaturan, tersimpan
 * terenkripsi di HP). Telegram: BUKAN OAuth2 — pakai token bot.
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

    // Box — OAuth2 + PKCE (Custom App, User Authentication).
    // v1.9: menggantikan MediaFire (pendaftaran API key MediaFire tidak
    // self-service). Docs resmi developer.box.com (dibaca 8 Des 2026):
    // authorize di account.box.com, tukar kode di api.box.com/oauth2/token
    // (grant authorization_code / refresh_token, wajib client_secret),
    // API di api.box.com/2.0, upload di upload.box.com/api/2.0.
    // Scope diatur di Configuration aplikasi Box (Read + Write all files
    // and folders) — tidak dikirim di URL authorize. Folder root Box = "0".
    const val BOX_AUTH_URL = "https://account.box.com/api/oauth2/authorize"
    const val BOX_TOKEN_URL = "https://api.box.com/oauth2/token"
    const val BOX_API = "https://api.box.com/2.0"
    const val BOX_UPLOAD = "https://upload.box.com/api/2.0"
    const val BOX_VERIFY_URL = "https://api.box.com/2.0/users/me"

    // Telegram — Bot API (bukan OAuth2)
    const val TELEGRAM_API_BASE = "https://api.telegram.org/bot"
}
