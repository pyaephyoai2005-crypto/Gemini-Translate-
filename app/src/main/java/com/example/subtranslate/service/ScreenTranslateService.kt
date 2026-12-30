package com.example.subtranslate.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.example.subtranslate.data.TranslationRepository
import com.example.subtranslate.model.LangCode
import com.example.subtranslate.model.TranslationEngine
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await

class ScreenTranslateService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var windowManager: WindowManager
    private var subtitleView: TextView? = null
    private val repository = TranslationRepository()

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var loopJob: Job? = null
    private var hideJob: Job? = null
    private var lastOcrText = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        startAsForeground()
        showOverlay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val resultCode = intent?.getIntExtra("resultCode", Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val projectionData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra("projectionData", Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra("projectionData")
        }

        if (resultCode == Activity.RESULT_OK && projectionData != null && mediaProjection == null) {
            setupProjection(resultCode, projectionData)
        }

        val intervalMs = intent?.getLongExtra("intervalMs", 2500L) ?: 2500L
        val durationMs = intent?.getLongExtra("displayDurationMs", 4000L) ?: 4000L
        val source = LangCode.valueOf(intent?.getStringExtra("source") ?: "ZH")
        val target = LangCode.valueOf(intent?.getStringExtra("target") ?: "MY")
        val engine = TranslationEngine.valueOf(intent?.getStringExtra("engine") ?: "AI_GEMINI")
        val apiKey = intent?.getStringExtra("apiKey") ?: ""

        loopJob?.cancel()
        loopJob = serviceScope.launch {
            while (isActive) {
                val text = captureRegionAndOcr(source)
                if (text.isNotBlank() && text != lastOcrText) {
                    lastOcrText = text
                    val translated = runCatching {
                        repository.translate(text, source, target, engine, apiKey)
                    }.getOrElse { "Translate error: ${it.message}" }
                    renderSubtitle(translated, durationMs)
                }
                delay(intervalMs)
            }
        }
        return START_STICKY
    }

    private fun startAsForeground() {
        val notification = createNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                101,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(101, notification)
        }
    }

    private fun setupProjection(resultCode: Int, data: Intent) {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val density = metrics.densityDpi

        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = mgr.getMediaProjection(resultCode, data)
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "SubTranslateDisplay",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            null
        )
    }

    private suspend fun captureRegionAndOcr(source: LangCode): String = withContext(Dispatchers.IO) {
        val reader = imageReader ?: return@withContext ""
        val image = reader.acquireLatestImage() ?: return@withContext ""
        try {
            val plane = image.planes[0]
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width

            val fullBitmap = Bitmap.createBitmap(
                image.width + rowPadding / pixelStride,
                image.height,
                Bitmap.Config.ARGB_8888
            )
            fullBitmap.copyPixelsFromBuffer(plane.buffer)

            val cropTop = (fullBitmap.height * 0.72f).toInt().coerceAtLeast(0)
            val cropHeight = (fullBitmap.height * 0.22f).toInt()
                .coerceAtMost(fullBitmap.height - cropTop)
            val cropped = Bitmap.createBitmap(fullBitmap, 0, cropTop, fullBitmap.width, cropHeight)
            fullBitmap.recycle()

            val recognizer = when (source) {
                LangCode.ZH -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                LangCode.JA -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
                LangCode.KO -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
                else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            }

            val result = recognizer.process(InputImage.fromBitmap(cropped, 0)).await()
            cropped.recycle()
            recognizer.close()
            result.text.trim()
        } finally {
            image.close()
        }
    }

    private fun showOverlay() {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 120
        }

        subtitleView = TextView(this).apply {
            setBackgroundColor(Color.parseColor("#CC0B0F17"))
            setTextColor(Color.WHITE)
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(32, 18, 32, 18)
            text = "Subtitle Overlay Ready"
        }
        windowManager.addView(subtitleView, params)
    }

    private fun renderSubtitle(text: String, durationMs: Long) {
        subtitleView?.text = text
        hideJob?.cancel()
        hideJob = serviceScope.launch {
            delay(durationMs)
            subtitleView?.text = ""
        }
    }

    private fun createNotification(): Notification {
        val channelId = "sub_translate_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Screen Subtitle Translator",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("SubTranslate MY Running")
            .setContentText("Capturing region for translation...")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .build()
    }

    override fun onDestroy() {
        loopJob?.cancel()
        hideJob?.cancel()
        serviceScope.cancel()
        virtualDisplay?.release()
        imageReader?.close()
        mediaProjection?.stop()
        subtitleView?.let { windowManager.removeView(it) }
        super.onDestroy()
    }
}
