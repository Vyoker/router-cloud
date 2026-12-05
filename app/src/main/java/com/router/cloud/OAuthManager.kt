package com.router.cloud

import android.net.Uri
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.browser.customtabs.CustomTabsIntent
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

/**
 * Mesin OAuth2 + PKCE untuk Google Drive dan Dropbox (Custom Tabs —
 * JANGAN WebView, Google menolak login dari WebView),
 * plus verifikasi token Telegram (Bot API) dan MediaFire (session token
 * dari MF.login). Token disimpan terenkripsi lewat TokenStore.
 *
 * Semua callback (Boolean sukses, String pesan) dipanggil di UI thread.
 */
class OAuthManager(private val activity: AppCompatActivity) {

    private val store = TokenStore(activity)

    private var pendingService: String? = null
    private var pendingVerifier: String? = null
    private var pendingState: String? = null

    fun configJson(): String = store.configAsJson()

    fun saveConfig(json: String) {
        try {
            val obj = JSONObject(json)
            val keys = listOf(
                "google_client_id",
                "dropbox_client_id",
                "mediafire_api_id",
                "mediafire_api_key",
                "mediafire_email",
                "mediafire_password",
                "telegram_bot_token"
            )
            for (k in keys) {
                if (obj.has(k)) store.setConfig(k, obj.optString(k, ""))
            }
        } catch (e: Exception) {
            Log.e(TAG, "saveConfig gagal: ${e.message}")
        }
    }

    fun isConfigured(service: String): Boolean {
        return when (service) {
            "Google Drive" -> store.getConfig("google_client_id").isNotBlank()
            "Dropbox" -> store.getConfig("dropbox_client_id").isNotBlank()
            "MediaFire" -> store.getConfig("mediafire_api_id").isNotBlank() &&
                store.getConfig("mediafire_api_key").isNotBlank() &&
                store.getConfig("mediafire_email").isNotBlank() &&
                store.getConfig("mediafire_password").isNotBlank()
            "Telegram" -> store.getConfig("telegram_bot_token").isNotBlank()
            else -> false
        }
    }

    fun missingConfigLabel(service: String): String {
        return when (service) {
            "Google Drive" -> "Client ID Google"
            "Dropbox" -> "App Key Dropbox"
            "MediaFire" -> "App ID + API Key + Email + Password MediaFire"
            "Telegram" -> "Bot Token Telegram"
            else -> "pengaturan"
        }
    }

    fun connectedServices(): List<String> {
        return listOf("Google Drive", "Dropbox", "MediaFire", "Telegram")
            .filter { store.hasToken(it) && !store.isExpired(it) }
    }

    // ---------- OAuth2 PKCE: Google Drive & Dropbox ----------

    fun startAuth(service: String, onError: (String) -> Unit) {
        if (service != "Google Drive" && service != "Dropbox") {
            onError("Layanan $service tidak memakai OAuth2 di sini.")
            return
        }
        val clientId = if (service == "Google Drive") {
            store.getConfig("google_client_id")
        } else {
            store.getConfig("dropbox_client_id")
        }
        if (clientId.isBlank()) {
            onError("Isi dulu ${missingConfigLabel(service)} di Pengaturan.")
            return
        }
        val verifier = PkceUtil.generateVerifier()
        val challenge = PkceUtil.generateChallenge(verifier)
        val state = PkceUtil.generateState()
        pendingService = service
        pendingVerifier = verifier
        pendingState = state

        val params = linkedMapOf<String, String>()
        if (service == "Google Drive") {
            params["client_id"] = clientId
            params["redirect_uri"] = OAuthConfig.REDIRECT_URI
            params["response_type"] = "code"
            params["scope"] = OAuthConfig.GOOGLE_SCOPE
            params["code_challenge"] = challenge
            params["code_challenge_method"] = "S256"
            params["state"] = state
            params["access_type"] = "offline"
            params["prompt"] = "consent"
        } else {
            params["client_id"] = clientId
            params["redirect_uri"] = OAuthConfig.REDIRECT_URI
            params["response_type"] = "code"
            params["code_challenge"] = challenge
            params["code_challenge_method"] = "S256"
            params["state"] = state
            params["token_access_type"] = "offline"
        }
        val base = if (service == "Google Drive") {
            OAuthConfig.GOOGLE_AUTH_URL
        } else {
            OAuthConfig.DROPBOX_AUTH_URL
        }
        val url = base + "?" + params.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        try {
            CustomTabsIntent.Builder().build().launchUrl(activity, Uri.parse(url))
        } catch (e: Exception) {
            onError("Tidak bisa membuka browser login: ${e.message}")
        }
    }

    /** Dipanggil dari MainActivity saat deep link kembali. True bila URI ini milik OAuth. */
    fun handleRedirect(uri: Uri, onResult: (Boolean, String) -> Unit): Boolean {
        if (uri.scheme != "com.router.cloud" || uri.path != "/oauth2redirect") return false
        val service = pendingService
        val verifier = pendingVerifier
        val expectedState = pendingState
        pendingService = null
        pendingVerifier = null
        pendingState = null
        if (service == null || verifier == null || expectedState == null) {
            onResult(false, "Sesi login sudah berakhir, coba lagi.")
            return true
        }
        val error = uri.getQueryParameter("error")
        if (error != null) {
            // Tampilkan pesan ASLI Google (error + error_description) apa
            // adanya — jangan ditelan jadi toast generik — plus petunjuk
            // singkat supaya Alfi tahu yang harus diperbaiki.
            val desc = uri.getQueryParameter("error_description") ?: ""
            val raw = "Login Google ditolak ($error)" +
                if (desc.isNotBlank()) ": $desc" else ""
            onResult(false, raw + googleErrorHint(error))
            return true
        }
        val code = uri.getQueryParameter("code")
        val state = uri.getQueryParameter("state")
        if (code.isNullOrBlank() || state != expectedState) {
            onResult(false, "Kode login tidak valid, coba lagi.")
            return true
        }
        exchangeCode(service, code, verifier, onResult)
        return true
    }

    private fun exchangeCode(
        service: String,
        code: String,
        verifier: String,
        onResult: (Boolean, String) -> Unit
    ) {
        Thread {
            try {
                val clientId = if (service == "Google Drive") {
                    store.getConfig("google_client_id")
                } else {
                    store.getConfig("dropbox_client_id")
                }
                val tokenUrl = if (service == "Google Drive") {
                    OAuthConfig.GOOGLE_TOKEN_URL
                } else {
                    OAuthConfig.DROPBOX_TOKEN_URL
                }
                val body = postForm(
                    tokenUrl,
                    mapOf(
                        "grant_type" to "authorization_code",
                        "code" to code,
                        "redirect_uri" to OAuthConfig.REDIRECT_URI,
                        "client_id" to clientId,
                        "code_verifier" to verifier
                    )
                )
                val obj = JSONObject(body)
                val access = obj.getString("access_token")
                val refresh = obj.optString("refresh_token", "")
                val expiresIn = obj.optLong("expires_in", 3600)
                store.saveToken(service, access, refresh.ifBlank { null }, expiresIn)
                verifyConnection(service, onResult)
            } catch (e: Exception) {
                Log.e(TAG, "exchangeCode $service gagal: ${e.message}")
                ui { onResult(false, "Gagal tukar kode jadi token: ${shortErr(e)}") }
            }
        }.start()
    }

    private fun refreshAccessToken(service: String, onResult: (String?) -> Unit) {
        val refresh = store.refreshToken(service)
        if (refresh.isNullOrBlank()) {
            onResult(null)
            return
        }
        Thread {
            try {
                val clientId = if (service == "Google Drive") {
                    store.getConfig("google_client_id")
                } else {
                    store.getConfig("dropbox_client_id")
                }
                val tokenUrl = if (service == "Google Drive") {
                    OAuthConfig.GOOGLE_TOKEN_URL
                } else {
                    OAuthConfig.DROPBOX_TOKEN_URL
                }
                val body = postForm(
                    tokenUrl,
                    mapOf(
                        "grant_type" to "refresh_token",
                        "refresh_token" to refresh,
                        "client_id" to clientId
                    )
                )
                val obj = JSONObject(body)
                val access = obj.getString("access_token")
                val newRefresh = obj.optString("refresh_token", refresh)
                val expiresIn = obj.optLong("expires_in", 3600)
                store.saveToken(service, access, newRefresh, expiresIn)
                ui { onResult(access) }
            } catch (e: Exception) {
                Log.e(TAG, "refresh $service gagal: ${e.message}")
                ui { onResult(null) }
            }
        }.start()
    }

    /** Ambil access token yang masih berlaku (refresh otomatis bila perlu). */
    fun getValidAccessToken(service: String, onResult: (String?) -> Unit) {
        val token = store.accessToken(service)
        if (token == null) {
            onResult(null)
            return
        }
        if (!store.isExpired(service)) {
            onResult(token)
            return
        }
        refreshAccessToken(service, onResult)
    }

    // ---------- Verifikasi: token benar-benar jalan ----------

    fun verifyConnection(service: String, onResult: (Boolean, String) -> Unit) {
        when (service) {
            "Telegram" -> verifyTelegram(onResult)
            "MediaFire" -> {
                // Session token MediaFire tidak punya endpoint verifikasi
                // ringan di sini; token tersimpan = terhubung (tes folder menyusul).
                val ok = store.hasToken("MediaFire")
                ui { onResult(ok, if (ok) "MediaFire terhubung." else "Token MediaFire tidak ada.") }
            }
            "Google Drive", "Dropbox" -> getValidAccessToken(service) { token ->
                if (token == null) {
                    ui { onResult(false, "Token $service habis, login ulang.") }
                    return@getValidAccessToken
                }
                Thread {
                    try {
                        if (service == "Google Drive") {
                            val res = getJson(OAuthConfig.GOOGLE_VERIFY_URL, token)
                            val name = JSONObject(res).optJSONObject("user")
                                ?.optString("displayName", "")
                                ?: ""
                            ui { onResult(true, "Google Drive terhubung" + if (name.isNotBlank()) " ($name)." else ".") }
                        } else {
                            val res = postJson(OAuthConfig.DROPBOX_VERIFY_URL, token, "{}")
                            val display = JSONObject(res).optJSONObject("name")
                                ?.optString("display_name", "") ?: ""
                            ui { onResult(true, "Dropbox terhubung" + if (display.isNotBlank()) " ($display)." else ".") }
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "verify $service gagal: ${e.message}")
                        ui { onResult(false, "Token $service ditolak server: ${shortErr(e)}") }
                    }
                }.start()
            }
            else -> ui { onResult(false, "Layanan tidak dikenal: $service") }
        }
    }

    private fun verifyTelegram(onResult: (Boolean, String) -> Unit) {
        val botToken = store.getConfig("telegram_bot_token")
        if (botToken.isBlank()) {
            ui { onResult(false, "Isi dulu Bot Token Telegram di Pengaturan.") }
            return
        }
        Thread {
            try {
                val url = OAuthConfig.TELEGRAM_API_BASE + botToken + "/getMe"
                val res = getJson(url, null)
                val obj = JSONObject(res)
                if (obj.optBoolean("ok", false)) {
                    val username = obj.optJSONObject("result")?.optString("username", "") ?: ""
                    store.saveSessionToken("Telegram", botToken)
                    ui { onResult(true, "Telegram terhubung" + if (username.isNotBlank()) " (@$username)." else ".") }
                } else {
                    ui { onResult(false, "Bot token Telegram ditolak.") }
                }
            } catch (e: Exception) {
                Log.e(TAG, "verify Telegram gagal: ${e.message}")
                ui { onResult(false, "Tidak bisa cek bot Telegram: ${shortErr(e)}") }
            }
        }.start()
    }

    /** Dipanggil WebView saat MF.login MediaFire berhasil. */
    fun onMediaFireToken(token: String, onResult: (Boolean, String) -> Unit) {
        if (token.isBlank()) {
            onResult(false, "Token MediaFire kosong.")
            return
        }
        store.saveSessionToken("MediaFire", token)
        verifyConnection("MediaFire", onResult)
    }

    /**
     * Login MediaFire v1.4 — langsung via Core API 1.5
     * user/get_session_token (tanpa MF.login / popup WebView).
     * Signature: SHA1(email + password + app_id + api_key).
     * Token v1 berlaku 10 menit — CloudFiles memperpanjang otomatis.
     */
    fun mediaFireLogin(onResult: (Boolean, String) -> Unit) {
        val appId = store.getConfig("mediafire_api_id")
        val apiKey = store.getConfig("mediafire_api_key")
        val email = store.getConfig("mediafire_email")
        val password = store.getConfig("mediafire_password")
        if (appId.isBlank() || apiKey.isBlank() || email.isBlank() || password.isBlank()) {
            ui { onResult(false, "Isi dulu App ID + API Key + Email + Password MediaFire di Pengaturan.") }
            return
        }
        Thread {
            try {
                val sig = sha1Hex(email + password + appId + apiKey)
                val body = postForm(
                    OAuthConfig.MF_GET_SESSION_TOKEN_URL,
                    mapOf(
                        "application_id" to appId,
                        "signature" to sig,
                        "email" to email,
                        "password" to password,
                        "token_version" to "1",
                        "response_format" to "json"
                    )
                )
                val obj = JSONObject(body)
                val resp = obj.optJSONObject("response")
                    ?: throw Exception("Respons MediaFire tidak dikenal.")
                if (resp.optString("result") != "Success") {
                    throw Exception("MediaFire: " + resp.optString("message", resp.optString("result", "gagal")))
                }
                val token = resp.optString("session_token", "")
                if (token.isBlank()) throw Exception("MediaFire tidak memberi session token.")
                store.saveSessionToken("MediaFire", token)
                store.setMfTokenTime(System.currentTimeMillis())
                val info = getJson(
                    OAuthConfig.MF_GET_INFO_URL +
                        "?session_token=${URLEncoder.encode(token, "UTF-8")}&response_format=json",
                    null
                )
                val ui = JSONObject(info).optJSONObject("response")?.optJSONObject("user_info")
                val name = ui?.optString("display_name", "")
                    ?.takeIf { it.isNotBlank() }
                    ?: listOfNotNull(
                        ui?.optString("first_name", "")?.takeIf { it.isNotBlank() },
                        ui?.optString("last_name", "")?.takeIf { it.isNotBlank() }
                    ).joinToString(" ").takeIf { it.isNotBlank() }
                    ?: ""
                ui { onResult(true, "MediaFire terhubung" + if (name.isNotBlank()) " ($name)." else ".") }
            } catch (e: Exception) {
                Log.e(TAG, "mediaFireLogin gagal: ${e.message}")
                ui { onResult(false, "Login MediaFire gagal: ${shortErr(e)}") }
            }
        }.start()
    }

    private fun sha1Hex(s: String): String {
        val md = java.security.MessageDigest.getInstance("SHA-1")
        val bytes = md.digest(s.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /** Petunjuk singkat untuk error OAuth Google yang paling umum. */
    private fun googleErrorHint(error: String): String {
        return when (error) {
            "access_denied" -> " — Pastikan akun Google-mu terdaftar sebagai Test user di OAuth consent screen (mode Testing)."
            "redirect_uri_mismatch" -> " — Redirect URI tidak cocok. OAuth Client harus tipe Android, package com.router.cloud."
            "invalid_client" -> " — Client ID salah, atau SHA-1 build ini tidak cocok dengan yang didaftarkan di Google Cloud Console (build debug vs keystore permanen)."
            "unauthorized_client" -> " — Client ini tidak diizinkan. Periksa tipe OAuth Client (Android) di Google Cloud Console."
            else -> ""
        }
    }

    fun disconnect(service: String) {
        store.clear(service)
    }

    // ---------- HTTP kecil (tanpa library tambahan) ----------

    private fun postForm(url: String, params: Map<String, String>): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 20_000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("Accept", "application/json")
        }
        val body = params.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
        return readResponse(conn)
    }

    private fun postJson(url: String, bearer: String?, json: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 20_000
            setRequestProperty("Content-Type", "application/json")
            if (bearer != null) setRequestProperty("Authorization", "Bearer $bearer")
        }
        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(json) }
        return readResponse(conn)
    }

    private fun getJson(url: String, bearer: String?): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20_000
            readTimeout = 20_000
            if (bearer != null) setRequestProperty("Authorization", "Bearer $bearer")
        }
        return readResponse(conn)
    }

    private fun readResponse(conn: HttpURLConnection): String {
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
        if (code !in 200..299) throw Exception("HTTP $code: ${text.take(200)}")
        return text
    }

    private fun ui(block: () -> Unit) = activity.runOnUiThread(block)

    private fun shortErr(e: Exception): String = (e.message ?: "error").take(120)

    companion object {
        private const val TAG = "OAuthManager"
    }
}
