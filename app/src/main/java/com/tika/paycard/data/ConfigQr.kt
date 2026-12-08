package com.tika.paycard.data

import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

object ConfigQr {

    const val PREFIX = "GSAU-CARD-QR/1:"
    const val VALIDITY_MS = 10 * 60 * 1000L
    private const val MAX_LENGTH = 4096

    data class Encoded(val value: String, val expiresAt: Long)

    class ExpiredException : IllegalArgumentException()

    fun encode(config: String, now: Long = System.currentTimeMillis()): Encoded {
        val expiresAt = Math.addExact(now, VALIDITY_MS)
        val compressed = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).use { it.write(config.toByteArray(Charsets.UTF_8)) }
        }.toByteArray()
        val data = Base64.encodeToString(
            compressed,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return Encoded("$PREFIX$now:$expiresAt:$data", expiresAt)
    }

    fun decode(value: String, now: Long = System.currentTimeMillis()): AccountBackup.Config {
        require(value.startsWith(PREFIX) && value.length <= MAX_LENGTH) { "配置二维码无效" }
        val parts = value.removePrefix(PREFIX).split(':', limit = 3)
        require(parts.size == 3) { "配置二维码无效" }
        val issuedAt = parts[0].toLongOrNull()
            ?: throw IllegalArgumentException("配置二维码无效")
        val expiresAt = parts[1].toLongOrNull()
            ?: throw IllegalArgumentException("配置二维码无效")
        require(issuedAt >= 0L && expiresAt > issuedAt && expiresAt - issuedAt == VALIDITY_MS) {
            "配置二维码无效"
        }
        if (now >= expiresAt) throw ExpiredException()

        val compressed = Base64.decode(parts[2], Base64.URL_SAFE or Base64.NO_WRAP)
        val config = GZIPInputStream(ByteArrayInputStream(compressed)).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= AccountBackup.MAX_BYTES) {
                    "配置文件不能超过 1 MiB"
                }
                output.write(buffer, 0, count)
            }
            output.toString(Charsets.UTF_8.name())
        }
        return AccountBackup.decode(config)
    }
}
