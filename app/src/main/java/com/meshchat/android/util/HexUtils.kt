package com.meshchat.android.util

fun ByteArray.toHexString(): String {
    return this.joinToString("") { "%02x".format(it) }
}

fun ByteArray.hexEncodedString(): String {
    if (this.isEmpty()) return ""
    return this.joinToString("") { "%02x".format(it) }
}

fun String.dataFromHexString(): ByteArray? {
    val len = this.length / 2
    val data = ByteArray(len)

    for (i in 0 until len) {
        val hexByte = this.substring(i * 2, i * 2 + 2)
        val byte = hexByte.toIntOrNull(16)?.toByte() ?: return null
        data[i] = byte
    }

    return data
}
