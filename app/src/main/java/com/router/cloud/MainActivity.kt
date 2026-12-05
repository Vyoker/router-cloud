package com.router.cloud

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var oauthManager: OAuthManager
    private var popupDialog: Dialog? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        oauthManager = OAuthManager(this)

        webView = findViewById(R.id.webView)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.setSupportMultipleWindows(true)
        webView.settings.javaScriptCanOpenWindowsAutomatically = true
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                if (url.contains("index.html")) restoreStatus()
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            // Popup (dipakai login MediaFire) dibuka di dialog WebView sendiri.
            override fun onCreateWindow(
                view: WebView,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message
            ): Boolean {
                val popup = WebView(view.context)
                popup.settings.javaScriptEnabled = true
                popup.settings.domStorageEnabled = true
                popup.settings.setSupportMultipleWindows(true)
                popup.webViewClient = WebViewClient()
                popup.webChromeClient = object : WebChromeClient() {
                    override fun onCloseWindow(window: WebView) {
                        popupDialog?.dismiss()
                        popupDialog = null
                    }
                }
                val dialog = Dialog(view.context)
                dialog.setContentView(
                    popup,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                dialog.show()
                popupDialog = dialog
                (resultMsg.obj as WebView.WebViewTransport).webView = popup
                resultMsg.sendToTarget()
                return true
            }
        }
        webView.addJavascriptInterface(Bridge(), "Android")
        webView.loadUrl("file:///android_asset/www/index.html")

        // Deep link OAuth yang membuka aplikasi dari cold start.
        intent?.data?.let { handleDeepLink(it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.data?.let { handleDeepLink(it) }
    }

    private fun handleDeepLink(uri: Uri) {
        oauthManager.handleRedirect(uri) { ok, msg ->
            applyAuthResult(ok, msg)
        }
    }

    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        popupDialog?.dismiss()
        popupDialog = null
        super.onDestroy()
    }

    private fun restoreStatus() {
        val connected = oauthManager.connectedServices()
        if (connected.isEmpty()) {
            js("window.setStatus('Status: Disconnected', false)")
        } else {
            val label = connected.joinToString(", ")
            js("window.setStatus('Status: Terhubung - $label', true)")
        }
    }

    private fun applyAuthResult(ok: Boolean, msg: String) {
        if (ok) restoreStatus()
        js("window.showToast('${escapeJs(msg)}')")
        if (!ok) Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    private fun js(script: String) {
        runOnUiThread {
            if (::webView.isInitialized) webView.evaluateJavascript(script, null)
        }
    }

    private fun escapeJs(s: String): String =
        s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ")

    inner class Bridge {
        /**
         * Dipanggil JS saat tombol layanan ditekan.
         * Balikan dibaca langsung JS: "ok" | "need_config" | "error:..." .
         */
        @JavascriptInterface
        fun connect(service: String): String {
            if (!oauthManager.isConfigured(service)) {
                return "need_config"
            }
            return when (service) {
                "Google Drive", "Dropbox" -> {
                    runOnUiThread {
                        oauthManager.startAuth(service) { err ->
                            applyAuthResult(false, err)
                        }
                    }
                    "ok"
                }
                "Telegram" -> {
                    runOnUiThread {
                        oauthManager.verifyConnection("Telegram") { ok, msg ->
                            applyAuthResult(ok, msg)
                        }
                    }
                    "ok"
                }
                "MediaFire" -> {
                    runOnUiThread {
                        webView.loadUrl("file:///android_asset/www/mediafire.html")
                    }
                    "ok"
                }
                else -> "error:Layanan tidak dikenal."
            }
        }

        @JavascriptInterface
        fun saveConfig(json: String) {
            runOnUiThread {
                oauthManager.saveConfig(json)
                Toast.makeText(this@MainActivity, "Pengaturan disimpan.", Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun getConfig(): String = oauthManager.configJson()

        @JavascriptInterface
        fun mediafireToken(token: String) {
            runOnUiThread {
                popupDialog?.dismiss()
                popupDialog = null
                oauthManager.onMediaFireToken(token) { ok, msg ->
                    applyAuthResult(ok, msg)
                }
                webView.loadUrl("file:///android_asset/www/index.html")
            }
        }

        @JavascriptInterface
        fun mediafireError(message: String) {
            runOnUiThread {
                Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                webView.loadUrl("file:///android_asset/www/index.html")
            }
        }

        @JavascriptInterface
        fun toast(message: String) {
            runOnUiThread {
                Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun getStatus(): String {
            val connected = oauthManager.connectedServices()
            return if (connected.isEmpty()) "Disconnected" else "Terhubung - " + connected.joinToString(", ")
        }
    }
}
