package com.tika.paycard.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONException
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConfigQrTest {

    @Test
    fun `配置二维码压缩并恢复完整配置`() {
        val accounts = listOf(
            Account("first", "9", name = "张三", alias = "饭卡"),
            Account("second", "10", name = "李四", alias = "另一张卡")
        )
        val config = AccountBackup.encode(accounts, 1)

        val encoded = ConfigQr.encode(config, NOW)

        assertEquals(NOW + ConfigQr.VALIDITY_MS, encoded.expiresAt)
        assertEquals(AccountBackup.decode(config), ConfigQr.decode(encoded.value, NOW))
    }

    @Test
    fun `十分钟后拒绝导入`() {
        val encoded = ConfigQr.encode(AccountBackup.encode(listOf(Account("first", "9")), 0), NOW)

        assertThrows(ConfigQr.ExpiredException::class.java) {
            ConfigQr.decode(encoded.value, encoded.expiresAt)
        }
    }

    @Test
    fun `篡改有效期或配置格式时拒绝导入`() {
        val encoded = ConfigQr.encode(AccountBackup.encode(listOf(Account("first", "9")), 0), NOW)
        val parts = encoded.value.removePrefix(ConfigQr.PREFIX).split(':', limit = 3)
        val extended = "${ConfigQr.PREFIX}${parts[0]}:${parts[1].toLong() + 1}:${parts[2]}"
        val invalidConfig = ConfigQr.encode("{}", NOW)

        assertThrows(IllegalArgumentException::class.java) { ConfigQr.decode(extended, NOW) }
        assertThrows(JSONException::class.java) { ConfigQr.decode(invalidConfig.value, NOW) }
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
