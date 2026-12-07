package com.router.cloud

import android.util.Log

class BoxService : CloudService("Box") {

    override fun connect() {
        // TODO: Implement Box authentication
        Log.d(TAG, "Box connection started")
    }

    override fun disconnect() {
        Log.d(TAG, "Box disconnected")
    }

    override fun getStatus(): String {
        return "Disconnected"
    }

    override fun uploadFile(path: String, data: ByteArray) {
        // TODO: Implement Box file upload
        Log.d(TAG, "Uploading to Box: $path")
    }

    override fun downloadFile(path: String): ByteArray? {
        // TODO: Implement Box file download
        Log.d(TAG, "Downloading from Box: $path")
        return null
    }

    companion object {
        private const val TAG = "CloudService"
    }
}
