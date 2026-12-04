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
import java.util.concurrent.Executors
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

    @Volatile var lastFrame: Bitmap? = null
        private set
    @Volatile var lastFrameTime = 0L
        private set
    var frameListener: ((Bitmap) -> Unit)? = null
    var wantFrames: () -> Boolean = { false }
    private val worker = Executors.newSingleThreadExecutor()
    private val workerBusy = AtomicBoolean(false)

    val isCapturing: Boolean get() = mediaProjection != null && virtualDisplay != null

    fun startProjection(
        resultCode: Int,
        resultData: Intent,
        getIntervalMs: () -> Long,
        getRules: () -> List<OcrAutoTapRule>,
        isOcrEnabled: () -> Boolean,
        onBoxesUpdated: (List<OcrDetectedBox>, OcrDetectedBox?, OcrAutoTapRule?) -> Unit
    ) {
        stopProjection()
        try {
            val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = manager.getMediaProjection(resultCode, resultData) ?: return
            mediaProjection = projection
            projection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    cleanupProjection(stopToken = false)
                }
            }, mainHandler)

            val reader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2)
            imageReader = reader
            val display = projection.createVirtualDisplay(
                "VtsOcrCapture", screenWidth, screenHeight, densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, mainHandler
            ) ?: run {
                cleanupProjection(stopToken = true)
                return
            }
            virtualDisplay = display

            val ticker = object : Runnable {
                override fun run() {
                    if (!isCapturing) return
                    val ocr = isOcrEnabled()
                    if (ocr || wantFrames()) captureAndAnalyze(getRules(), ocr, onBoxesUpdated)
                    else onBoxesUpdated(emptyList(), null, null)
                    if (isCapturing) mainHandler.postDelayed(this, getIntervalMs().coerceIn(500L, 3000L))
                }
            }
            loopRunnable = ticker
            mainHandler.postDelayed(ticker, 700L)
        } catch (_: SecurityException) {
            cleanupProjection(stopToken = true)
        } catch (_: IllegalStateException) {
            cleanupProjection(stopToken = true)
        } catch (_: RuntimeException) {
            cleanupProjection(stopToken = true)
        }
    }

    fun scanOnce(rules: List<OcrAutoTapRule>, onBoxesUpdated: (List<OcrDetectedBox>, OcrDetectedBox?, OcrAutoTapRule?) -> Unit) {
        captureAndAnalyze(rules, true, onBoxesUpdated)
    }

    private fun grabFrame(): Bitmap? {
        val reader = imageReader ?: return null
        val image = try { reader.acquireLatestImage() } catch (_: IllegalStateException) { null } catch (_: RuntimeException) { null } ?: return null
        val bitmap = try {
            val plane = image.planes[0]
            val pixelStride = plane.pixelStride
            val rowPadding = plane.rowStride - pixelStride * screenWidth
            val padded = Bitmap.createBitmap(screenWidth + rowPadding / pixelStride, screenHeight, Bitmap.Config.ARGB_8888)
            padded.copyPixelsFromBuffer(plane.buffer)
            Bitmap.createBitmap(padded, 0, 0, screenWidth, screenHeight).also { if (it !== padded) padded.recycle() }
        } catch (_: Throwable) {
            null
        } finally {
            image.close()
        }
        if (bitmap != null) { lastFrame = bitmap; lastFrameTime = System.currentTimeMillis() }
        return bitmap
    }

    private fun captureAndAnalyze(
        rules: List<OcrAutoTapRule>,
        runOcr: Boolean,
        onBoxesUpdated: (List<OcrDetectedBox>, OcrDetectedBox?, OcrAutoTapRule?) -> Unit
    ) {
        val fresh = grabFrame()
        val listener = frameListener
        val frame = fresh ?: lastFrame
        if (listener != null && frame != null && workerBusy.compareAndSet(false, true)) {
            worker.execute { try { listener(frame) } finally { workerBusy.set(false) } }
        }
        val bitmap = fresh
        if (!runOcr || bitmap == null) return
        if (!isProcessing.compareAndSet(false, true)) return
        try {
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { visionText ->
                    val detected = mutableListOf<OcrDetectedBox>()
                    var matchBox: OcrDetectedBox? = null
                    var matchRule: OcrAutoTapRule? = null
                    for (block in visionText.textBlocks) for (line in block.lines) {
                        val rect = line.boundingBox ?: continue
                        val text = line.text.trim()
                        if (text.isEmpty()) continue
                        val rule = rules.firstOrNull { candidate ->
                            candidate.enabled && if (candidate.exactMatch) text.equals(candidate.matchText, true) else text.contains(candidate.matchText, true)
                        }
                        val box = OcrDetectedBox(text, rect.left.toFloat(), rect.top.toFloat(), rect.right.toFloat(), rect.bottom.toFloat(), rule?.id)
                        detected += box
                        if (rule != null && matchBox == null) { matchBox = box; matchRule = rule }
                    }
                    onBoxesUpdated(detected, matchBox, matchRule)
                }
                .addOnCompleteListener { isProcessing.set(false) }
        } catch (_: RuntimeException) {
            isProcessing.set(false)
        }
    }

    fun recognize(bitmap: Bitmap, onDone: (List<OcrDetectedBox>) -> Unit) {
        try {
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { vt ->
                    onDone(vt.textBlocks.flatMap { it.lines }.mapNotNull { l ->
                        val r = l.boundingBox ?: return@mapNotNull null
                        val t = l.text.trim()
                        if (t.isEmpty()) null else OcrDetectedBox(t, r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat())
                    })
                }
                .addOnFailureListener { onDone(emptyList()) }
        } catch (_: RuntimeException) { onDone(emptyList()) }
    }

    fun stopProjection() = cleanupProjection(stopToken = true)

    private fun cleanupProjection(stopToken: Boolean) {
        loopRunnable?.let { mainHandler.removeCallbacks(it) }
        loopRunnable = null
        try { virtualDisplay?.release() } catch (_: RuntimeException) { }
        virtualDisplay = null
        try { imageReader?.close() } catch (_: RuntimeException) { }
        imageReader = null
        val projection = mediaProjection
        mediaProjection = null
        if (stopToken) try { projection?.stop() } catch (_: RuntimeException) { }
        isProcessing.set(false)
    }

    fun shutdown() {
        stopProjection()
        worker.shutdownNow()
        try { recognizer.close() } catch (_: RuntimeException) { }
    }
}
