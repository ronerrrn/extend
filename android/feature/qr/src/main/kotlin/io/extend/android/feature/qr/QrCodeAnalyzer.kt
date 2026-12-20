package io.extend.android.feature.qr

import android.graphics.ImageFormat
import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import io.extend.android.core.protocol.EndpointParser
import io.extend.android.core.protocol.PairingQrPayload
import java.util.EnumMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure offline QR analyzer reading directly from CameraX YUV_420_888 luminance plane
 * without RGB conversion, bitmap allocation, or Google Play Services dependencies.
 */
class QrCodeAnalyzer(
    private val onValidPayload: (PairingQrPayload) -> Unit,
    private val onInvalidQr: (String) -> Unit,
) : ImageAnalysis.Analyzer {

    private val delivered = AtomicBoolean(false)
    private val reader = MultiFormatReader().apply {
        val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java)
        hints[DecodeHintType.POSSIBLE_FORMATS] = listOf(BarcodeFormat.QR_CODE)
        hints[DecodeHintType.CHARACTER_SET] = "UTF-8"
        setHints(hints)
    }

    private var yBuffer = ByteArray(0)
    private var lastAnalyzeMs = 0L
    private var lastInvalidFeedbackMs = 0L

    override fun analyze(image: ImageProxy) {
        try {
            if (delivered.get()) return
            val now = SystemClock.elapsedRealtime()
            if (now - lastAnalyzeMs < ANALYZE_INTERVAL_MS) return
            lastAnalyzeMs = now

            if (image.format != ImageFormat.YUV_420_888 || image.planes.isEmpty()) return

            val width = image.width
            val height = image.height
            val yPlane = image.planes[0]
            val rowStride = yPlane.rowStride
            val pixelStride = yPlane.pixelStride
            val buffer = yPlane.buffer
            buffer.rewind()

            val needed = width * height
            if (yBuffer.size < needed) {
                yBuffer = ByteArray(needed)
            }

            if (pixelStride == 1 && rowStride == width) {
                buffer.get(yBuffer, 0, needed)
            } else {
                val rowScratch = ByteArray(rowStride)
                for (row in 0 until height) {
                    val remaining = buffer.remaining()
                    if (remaining <= 0) break
                    val toRead = minOf(rowStride, remaining)
                    buffer.get(rowScratch, 0, toRead)
                    if (pixelStride == 1) {
                        System.arraycopy(rowScratch, 0, yBuffer, row * width, minOf(width, toRead))
                    } else {
                        var dst = row * width
                        var col = 0
                        while (col < width && col * pixelStride < toRead) {
                            yBuffer[dst++] = rowScratch[col * pixelStride]
                            col++
                        }
                    }
                }
            }

            val rawText = decodeQr(yBuffer, width, height) ?: return
            val parsed = EndpointParser.parseQrPayload(rawText)
            parsed.onSuccess { payload ->
                if (delivered.compareAndSet(false, true)) {
                    onValidPayload(payload)
                }
            }.onFailure { err ->
                if (now - lastInvalidFeedbackMs > INVALID_FEEDBACK_COOLDOWN_MS) {
                    lastInvalidFeedbackMs = now
                    onInvalidQr(err.message ?: "Этот QR-код не подходит для Extend")
                }
            }
        } finally {
            image.close()
        }
    }

    private fun decodeQr(data: ByteArray, width: Int, height: Int): String? {
        // 1. Center square crop (fast path, eliminates noisy edges)
        val cropSize = (minOf(width, height) * 0.78f).toInt().coerceAtLeast(1)
        val left = (width - cropSize) / 2
        val top = (height - cropSize) / 2
        tryDecode(data, width, height, left, top, cropSize, cropSize)?.let { return it }

        // 2. Full frame fallback (handles off-center QR codes)
        return tryDecode(data, width, height, 0, 0, width, height)
    }

    private fun tryDecode(
        data: ByteArray,
        dataWidth: Int,
        dataHeight: Int,
        left: Int,
        top: Int,
        width: Int,
        height: Int,
    ): String? {
        val source = PlanarYUVLuminanceSource(
            data,
            dataWidth,
            dataHeight,
            left,
            top,
            width,
            height,
            false,
        )
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        return try {
            reader.decodeWithState(bitmap).text
        } catch (_: NotFoundException) {
            null
        } catch (_: Throwable) {
            null
        } finally {
            reader.reset()
        }
    }

    companion object {
        private const val ANALYZE_INTERVAL_MS = 140L
        private const val INVALID_FEEDBACK_COOLDOWN_MS = 1800L
    }
}
