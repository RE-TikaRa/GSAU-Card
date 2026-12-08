package com.tika.paycard.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.view.Surface
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.tika.paycard.R
import com.tika.paycard.data.ConfigQr
import com.tika.paycard.databinding.ActivityConfigQrScanBinding
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class ConfigQrScanActivity : AppCompatActivity() {

    private lateinit var binding: ActivityConfigQrScanBinding
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val scanCompleted = AtomicBoolean()
    private val reader = QRCodeReader()

    private val requestCameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera()
            else binding.scanHint.setText(R.string.config_qr_camera_permission)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ColorManager.applyOverlay(this)
        binding = ActivityConfigQrScanBinding.inflate(layoutInflater)
        setContentView(binding.root)
        SystemBars.apply(this, binding.root)

        binding.topbar.topbarTitle.text = getString(R.string.config_qr_scan_title)
        binding.topbar.btnBack.setOnClickListener { finish() }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            requestCameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            runCatching {
                val provider = providerFuture.get()
                val rotation = binding.cameraPreview.display?.rotation ?: Surface.ROTATION_0
                val preview = Preview.Builder()
                    .setTargetRotation(rotation)
                    .build()
                    .also { it.setSurfaceProvider(binding.cameraPreview.surfaceProvider) }
                val analysis = ImageAnalysis.Builder()
                    .setTargetRotation(rotation)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(cameraExecutor) { image ->
                    try {
                        scan(image)
                    } finally {
                        image.close()
                    }
                }
                provider.unbindAll()
                provider.bindToLifecycle(
                    this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis
                )
            }.onFailure {
                Log.w(TAG, "无法启动配置二维码扫描", it)
                binding.scanHint.setText(R.string.config_qr_camera_unavailable)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun scan(image: ImageProxy) {
        if (scanCompleted.get()) return
        val width = image.width
        val height = image.height
        val plane = image.planes[0]
        val buffer = plane.buffer
        val data = ByteArray(width * height)
        val bufferStart = buffer.position()
        for (y in 0 until height) {
            for (x in 0 until width) {
                val sourceIndex = bufferStart + y * plane.rowStride + x * plane.pixelStride
                data[y * width + x] = buffer.get(sourceIndex)
            }
        }

        val frame = rotate(data, width, height, image.imageInfo.rotationDegrees)
        val value = try {
            val source = PlanarYUVLuminanceSource(
                frame.data, frame.width, frame.height, 0, 0, frame.width, frame.height, false
            )
            reader.decode(BinaryBitmap(HybridBinarizer(source))).text
        } catch (_: ReaderException) {
            null
        } finally {
            reader.reset()
        }
        if (value?.startsWith(ConfigQr.PREFIX) != true ||
            !scanCompleted.compareAndSet(false, true)
        ) return

        runOnUiThread {
            setResult(RESULT_OK, Intent().putExtra(EXTRA_CONFIG_QR, value))
            finish()
        }
    }

    private fun rotate(data: ByteArray, width: Int, height: Int, degrees: Int): Frame = when (degrees) {
        90 -> {
            val rotated = ByteArray(data.size)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    rotated[x * height + height - y - 1] = data[y * width + x]
                }
            }
            Frame(rotated, height, width)
        }
        180 -> {
            val rotated = ByteArray(data.size)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    rotated[(height - y - 1) * width + width - x - 1] = data[y * width + x]
                }
            }
            Frame(rotated, width, height)
        }
        270 -> {
            val rotated = ByteArray(data.size)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    rotated[(width - x - 1) * height + y] = data[y * width + x]
                }
            }
            Frame(rotated, height, width)
        }
        else -> Frame(data, width, height)
    }

    override fun onDestroy() {
        cameraExecutor.shutdown()
        super.onDestroy()
    }

    private data class Frame(val data: ByteArray, val width: Int, val height: Int)

    companion object {
        const val EXTRA_CONFIG_QR = "config_qr"
        private const val TAG = "ConfigQrScan"
    }
}
