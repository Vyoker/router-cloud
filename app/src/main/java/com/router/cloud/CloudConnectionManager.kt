package com.router.cloud

import android.content.Context
import android.widget.Button
import android.widget.TextView
import android.widget.Toast

class CloudConnectionManager(private val context: Context) {

    val services: Map<String, CloudService> = mapOf(
        "Google Drive" to GoogleDriveService(),
        "Dropbox" to DropboxService(),
        // BoxService: stub legacy (CloudConnectionManager) — implementasi
    // nyata ada di OAuthManager + CloudFiles. Dibuat supaya map layanan
    // lama tetap konsisten sesudah MediaFire diganti Box (v1.9).
    "Box" to BoxService(),
        "Telegram" to TelegramService()
    )

    fun connectService(name: String, button: Button, statusText: TextView) {
        val service = services[name] ?: run {
            Toast.makeText(context, "Service not supported: $name", Toast.LENGTH_SHORT).show()
            return
        }

        service.connect()
        updateStatus(service, statusText)
    }

    // Dipakai WebView (tanpa Button/TextView native): panggil service + beri tahu
    // user bahwa OAuth belum tersedia. Jangan pernah menampilkan "Connected" palsu.
    fun connectServiceByName(name: String) {
        val service = services[name] ?: run {
            Toast.makeText(context, "Service not supported: $name", Toast.LENGTH_SHORT).show()
            return
        }

        service.connect()
        Toast.makeText(context, "$name: OAuth belum tersedia", Toast.LENGTH_SHORT).show()
    }

    fun disconnectService(name: String, statusText: TextView) {
        val service = services[name] ?: run {
            Toast.makeText(context, "Service not supported: $name", Toast.LENGTH_SHORT).show()
            return
        }

        service.disconnect()
        updateStatus(service, statusText)
    }

    fun updateStatus(service: CloudService, statusText: TextView) {
        statusText.text = "Status: ${service.getStatus()}"
    }
}
