package com.router.cloud

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.cardview.widget.CardView
import com.router.cloud.R

class MainActivity : AppCompatActivity() {

    private lateinit var connectionManager: CloudConnectionManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        connectionManager = CloudConnectionManager(this)

        // Set status bar color
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        )

        // Get UI elements
        val statusText: TextView = findViewById(R.id.txtStatus)
        val buttons = mapOf(
            R.id.btnGoogleDrive to "Google Drive",
            R.id.btnDropbox to "Dropbox",
            R.id.btnMediafire to "MediaFire",
            R.id.btnTelegram to "Telegram"
        )

        // Setup buttons click listeners
        for ((id, label) in buttons) {
            val button: Button = findViewById(id)
            button.setOnClickListener {
                connectionManager.connectService(label, button, statusText)
            }
        }

        // Setup disconnect (could be done with long press or menu)
        // For now, show initial status
        connectionManager.updateStatus(
            CloudConnectionManager(this).services.values.first(),
            statusText
        )
    }
}
