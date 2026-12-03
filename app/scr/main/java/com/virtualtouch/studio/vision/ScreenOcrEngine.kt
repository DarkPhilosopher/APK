package com.virtualtouch.studio.vision

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.virtualtouch.studio.model.OcrAutoTapRule
import com.virtualtouch.studio.model.OcrDetectedBox
import java.util.concurrent.atomic.AtomicBoolean

class ScreenOcrEngine(
    private val context: Context,
    private val screenWidth: Int,
    private val screenHeight: Int,
    private val densityDpi: Int
) {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private val isProcessing = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var loopRunnable: Runnable? = null

    val isCapturing: Boolean
        get() = mediaProjection != null && virtualDisplay != null

    fun startProjection(
        resultCode: Int,
        resultData: Intent,
        getIntervalMs: () -> Long,
        getRules: () -> List<OcrAutoTapRule>,
        isOcrEnabled: () -> Boolean,
        onBoxesUpdated: (List<OcrDetectedBox>, OcrDetectedBox?, OcrAutoTapRule?) -> Unit
    ) {
        stopProjection()
        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mgr.getMediaProjection(resultCode, resultData) ?: return
        mediaProjection = projection

        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopProjection()
            }
        }, mainHandler)

        val reader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        virtualDisplay = projection.createVirtualDisplay(
            "VtsOcrCapture",
            screenWidth,
            screenHeight,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            mainHandler
        )

        val ticker = object : Runnable {
            override fun run() {
                if (isOcrEnabled()) {
                    captureAndAnalyze(getRules(), onBoxesUpdated)
                } else {
                    onBoxesUpdated(emptyList(), null, null)
                }
                mainHandler.postDelayed(this, getIntervalMs().coerceIn(150L, 3000L))
            }
        }
        loopRunnable = ticker
        mainHandler.postDelayed(ticker, 250L)
    }

    fun scanOnce(
        rules: List<OcrAutoTapRule>,
        onBoxesUpdated: (List<OcrDetectedBox>, OcrDetectedBox?, OcrAutoTapRule?) -> Unit
    ) {
        captureAndAnalyze(rules, onBoxesUpdated)
    }

    private fun captureAndAnalyze(
        rules: List<OcrAutoTapRule>,
        onBoxesUpdated: (List<OcrDetectedBox>, OcrDetectedBox?, OcrAutoTapRule?) -> Unit
    ) {
        val reader = imageReader ?: return
        if (!isProcessing.compareAndSet(false, true)) return

        val image = runCatching { reader.acquireLatestImage() }.getOrNull()
        if (image == null) {
            isProcessing.set(false)
            return
        }

        val bitmap = try {
            val plane = image.planes[0]
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * screenWidth
            val paddedBitmap = Bitmap.createBitmap(
                screenWidth + rowPadding / pixelStride,
                screenHeight,
                Bitmap.Config.ARGB_8888
            )
            paddedBitmap.copyPixelsFromBuffer(plane.buffer)
            Bitmap.createBitmap(paddedBitmap, 0, 0, screenWidth, screenHeight).also {
                if (it !== paddedBitmap) paddedBitmap.recycle()
            }
        } catch (_: Throwable) {
            null
        } finally {
            image.close()
        }

        if (bitmap == null) {
            isProcessing.set(false)
            return
        }

        val inputImage = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(inputImage)
            .addOnSuccessListener { visionText ->
                val detected = mutableListOf<OcrDetectedBox>()
                var matchedBox: OcrDetectedBox? = null
                var matchedRule: OcrAutoTapRule? = null

                for (block in visionText.textBlocks) {
                    for (line in block.lines) {
                        val rect = line.boundingBox ?: continue
                        val text = line.text.trim()
                        if (text.isEmpty()) continue

                        val rule = rules.firstOrNull { r ->
                            r.enabled && if (r.exactMatch) {
                                text.equals(r.matchText, ignoreCase = true)
                            } else {
                                text.contains(r.matchText, ignoreCase = true)
                            }
                        }

                        val box = OcrDetectedBox(
                            text = text,
                            left = rect.left.toFloat(),
                            top = rect.top.toFloat(),
                            right = rect.right.toFloat(),
                            bottom = rect.bottom.toFloat(),
                            matchedRuleId = rule?.id
                        )
                        detected += box

                        if (rule != null && matchedBox == null) {
                            matchedBox = box
                            matchedRule = rule
                        }
                    }
                }

                onBoxesUpdated(detected, matchedBox, matchedRule)
            }
            .addOnCompleteListener {
                bitmap.recycle()
                isProcessing.set(false)
            }
    }

    fun stopProjection() {
        loopRunnable?.let { mainHandler.removeCallbacks(it) }
        loopRunnable = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { mediaProjection?.stop() }
        mediaProjection = null
        isProcessing.set(false)
    }

    fun shutdown() {
        stopProjection()
        runCatching { recognizer.close() }
    }
}
