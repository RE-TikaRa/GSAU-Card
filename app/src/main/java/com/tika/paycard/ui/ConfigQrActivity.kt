package com.tika.paycard.ui

import android.os.Bundle
import android.text.format.DateUtils
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.zxing.WriterException
import com.tika.paycard.R
import com.tika.paycard.data.AccountStore
import com.tika.paycard.data.ConfigQr
import com.tika.paycard.databinding.ActivityConfigQrBinding
import com.tika.paycard.qr.QrGenerator
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class ConfigQrActivity : AppCompatActivity() {

    private lateinit var binding: ActivityConfigQrBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ColorManager.applyOverlay(this)
        binding = ActivityConfigQrBinding.inflate(layoutInflater)
        setContentView(binding.root)
        SystemBars.apply(this, binding.root)

        binding.topbar.topbarTitle.text = getString(R.string.config_qr_title)
        binding.topbar.btnBack.setOnClickListener { finish() }

        val store = AccountStore.get(this)
        if (store.list().isEmpty()) {
            binding.configQrStatus.setText(R.string.config_qr_no_accounts)
            return
        }
        val encoded = try {
            ConfigQr.encode(store.exportConfig())
        } catch (e: Exception) {
            binding.configQrStatus.setText(R.string.config_qr_too_large)
            return
        }
        val bitmap = try {
            QrGenerator.encode(
                encoded.value,
                QrGenerator.SIZE_FULLSCREEN,
                background = android.graphics.Color.WHITE,
                margin = 4
            )
        } catch (e: WriterException) {
            binding.configQrStatus.setText(R.string.config_qr_too_large)
            return
        }
        binding.configQrImage.setImageBitmap(bitmap)

        lifecycleScope.launch {
            while (isActive) {
                val remaining = ((encoded.expiresAt - System.currentTimeMillis() + 999) / 1000)
                    .coerceAtLeast(0L)
                if (remaining == 0L) {
                    binding.configQrImage.setImageDrawable(null)
                    binding.configQrStatus.setText(R.string.config_qr_expired)
                    return@launch
                }
                binding.configQrStatus.text = getString(
                    R.string.config_qr_remaining,
                    DateUtils.formatElapsedTime(remaining)
                )
                delay(1000L)
            }
        }
    }
}
