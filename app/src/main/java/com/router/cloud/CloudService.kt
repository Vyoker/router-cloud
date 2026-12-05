package com.router.cloud

abstract class CloudService(val name: String) {
    abstract fun connect()
    abstract fun disconnect()
    abstract fun getStatus(): String
    abstract fun uploadFile(path: String, data: ByteArray)
    abstract fun downloadFile(path: String): ByteArray?
}
