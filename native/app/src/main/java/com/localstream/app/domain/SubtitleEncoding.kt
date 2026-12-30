package com.localstream.app.domain

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Conversion des fichiers de sous-titres en UTF-8 (UTF-16 et Windows-1252 sont fréquents). */
object SubtitleEncoding {

    private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    private val UTF16_LE_BOM = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
    private val UTF16_BE_BOM = byteArrayOf(0xFE.toByte(), 0xFF.toByte())

    private fun hasPrefix(bytes: ByteArray, prefix: ByteArray): Boolean {
        return bytes.size >= prefix.size && prefix.indices.none { bytes[it] != prefix[it] }
    }

    @Suppress("ReturnCount")
    fun toUtf8(bytes: ByteArray): ByteArray {
        if (hasPrefix(bytes, UTF8_BOM)) {
            return bytes.copyOfRange(UTF8_BOM.size, bytes.size)
        }
        if (hasPrefix(bytes, UTF16_LE_BOM)) {
            return String(bytes, UTF16_LE_BOM.size, bytes.size - UTF16_LE_BOM.size, Charsets.UTF_16LE)
                .toByteArray(Charsets.UTF_8)
        }
        if (hasPrefix(bytes, UTF16_BE_BOM)) {
            return String(bytes, UTF16_BE_BOM.size, bytes.size - UTF16_BE_BOM.size, Charsets.UTF_16BE)
                .toByteArray(Charsets.UTF_8)
        }

        val isUtf8 = runCatching {
            val decoder = Charsets.UTF_8.newDecoder()
            decoder.onMalformedInput(CodingErrorAction.REPORT)
            decoder.onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes))
            true
        }.getOrDefault(false)

        return if (isUtf8) {
            bytes
        } else {
            val cp1252 = Charset.forName("windows-1252")
            String(bytes, cp1252).toByteArray(Charsets.UTF_8)
        }
    }
}
