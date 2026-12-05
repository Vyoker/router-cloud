package com.router.cloud

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys

/**
 * Token OAuth + konfigurasi (client ID, bot token) disimpan terenkripsi
 * di HP. Satu file prefs, kunci berbeda per layanan.
 * Kunci: "<layanan>.access_token", ".refresh_token", ".expires_at".
 * Config: "cfg.google_client_id", "cfg.dropbox_client_id",
 * "cfg.mediafire_api_id", "cfg.mediafire_api_key", "cfg.telegram_bot_token".
 *
 * Catatan API: security-crypto 1.0.0 (stabil) BELUM punya kelas MasterKey
 * dan create(context, file, key, ...) — itu baru ada di 1.1.0-alpha.
 * Di 1.0.0 pakai MasterKeys.getOrCreate(...) + create(file, alias, context, ...).
 */
class TokenStore(context: Context) {

    private val prefs = EncryptedSharedPreferences.create(
        "router_cloud_secure",
        MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC),
        context,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    fun saveToken(service: String, accessToken: String, refreshToken: String?, expiresInSec: Long) {
        prefs.edit()
            .putString("$service.access_token", accessToken)
            .putString("$service.refresh_token", refreshToken ?: "")
            .putLong("$service.expires_at", System.currentTimeMillis() + expiresInSec * 1000)
            .apply()
    }

    fun saveSessionToken(service: String, token: String) {
        // Token yang tidak kedaluwarsa (mis. session token MediaFire):
        // simpan dengan masa berlaku sangat panjang.
        saveToken(service, token, null, 365L * 24 * 3600)
    }

    fun accessToken(service: String): String? =
        prefs.getString("$service.access_token", null)?.takeIf { it.isNotEmpty() }

    fun refreshToken(service: String): String? =
        prefs.getString("$service.refresh_token", null)?.takeIf { it.isNotEmpty() }

    fun isExpired(service: String): Boolean {
        val at = accessToken(service) ?: return true
        val expiresAt = prefs.getLong("$service.expires_at", 0)
        // Anggap kedaluwarsa 60 detik lebih awal supaya tidak mepet.
        return System.currentTimeMillis() + 60_000 > expiresAt
    }

    fun hasToken(service: String): Boolean = accessToken(service) != null

    fun clear(service: String) {
        prefs.edit()
            .remove("$service.access_token")
            .remove("$service.refresh_token")
            .remove("$service.expires_at")
            .apply()
    }

    fun getConfig(key: String): String =
        prefs.getString("cfg.$key", "") ?: ""

    fun setConfig(key: String, value: String) {
        prefs.edit().putString("cfg.$key", value).apply()
    }

    fun configAsJson(): String {
        val keys = listOf(
            "google_client_id",
            "dropbox_client_id",
            "mediafire_api_id",
            "mediafire_api_key",
            "telegram_bot_token"
        )
        val sb = StringBuilder("{")
        for ((i, k) in keys.withIndex()) {
            if (i > 0) sb.append(",")
            sb.append("\"").append(k).append("\":\"")
                .append(getConfig(k).replace("\\", "\\\\").replace("\"", "\\\""))
                .append("\"")
        }
        sb.append("}")
        return sb.toString()
    }
}
