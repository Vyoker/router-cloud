package com.router.cloud

import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var connectionManager: CloudConnectionManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        connectionManager = CloudConnectionManager(this)

        val statusText: TextView = findViewById(R.id.txtStatus)

        val buttons = mapOf(
            R.id.btnGoogleDrive to "Google Drive",
            R.id.btnDropbox to "Dropbox",
            R.id.btnMediafire to "MediaFire",
            R.id.btnTelegram to "Telegram"
        )

        for ((id, label) in buttons) {
            val button: Button = findViewById(id)
            button.setOnClickListener {
                connectionManager.connectService(label, button, statusText)
            }
        }

        // Status awal dari layanan pertama.
        connectionManager.updateStatus(
            connectionManager.services.values.first(),
            statusText
        )
    }
}
