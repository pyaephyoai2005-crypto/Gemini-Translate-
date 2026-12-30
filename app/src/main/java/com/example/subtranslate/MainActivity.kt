package com.example.subtranslate

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.subtranslate.model.LangCode
import com.example.subtranslate.model.TranslationEngine
import com.example.subtranslate.service.ScreenTranslateService

class MainActivity : ComponentActivity() {

    private var pendingExtras: Bundle? = null

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                val intent = Intent(this, ScreenTranslateService::class.java).apply {
                    pendingExtras?.let { putExtras(it) }
                    putExtra("resultCode", result.resultCode)
                    putExtra("projectionData", result.data)
                }
                startForegroundService(intent)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val projectionManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        setContent {
            var source by remember { mutableStateOf(LangCode.ZH) }
            val target = LangCode.MY
            var engine by remember { mutableStateOf(TranslationEngine.AI_GEMINI) }
            var intervalSec by remember { mutableFloatStateOf(2.5f) }
            var durationSec by remember { mutableFloatStateOf(4.0f) }
            var apiKey by remember { mutableStateOf("") }

            MaterialTheme {
                Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("SubTranslate MY", style = MaterialTheme.typography.headlineSmall)
                    Text("Source: ${source.label} -> Target: ${target.label}")

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(LangCode.ZH, LangCode.JA, LangCode.EN, LangCode.KO).forEach { lang ->
                            FilterChip(
                                selected = source == lang,
                                onClick = { source = lang },
                                label = { Text(lang.code.uppercase()) }
                            )
                        }
                    }

                    Button(onClick = {
                        engine = if (engine == TranslationEngine.AI_GEMINI)
                            TranslationEngine.GOOGLE_TRANSLATE else TranslationEngine.AI_GEMINI
                    }) {
                        Text("Engine: ${engine.name}")
                    }

                    Text("Auto Interval: ${"%.1f".format(intervalSec)}s")
                    Slider(value = intervalSec, onValueChange = { intervalSec = it }, valueRange = 1f..8f)

                    Text("Display Duration: ${"%.1f".format(durationSec)}s")
                    Slider(value = durationSec, onValueChange = { durationSec = it }, valueRange = 1.5f..10f)

                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text("Gemini API Key") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = {
                            if (!Settings.canDrawOverlays(this@MainActivity)) {
                                startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:$packageName")
                                    )
                                )
                                return@Button
                            }
                            pendingExtras = Bundle().apply {
                                putString("source", source.name)
                                putString("target", target.name)
                                putString("engine", engine.name)
                                putLong("intervalMs", (intervalSec * 1000).toLong())
                                putLong("displayDurationMs", (durationSec * 1000).toLong())
                                putString("apiKey", apiKey)
                            }
                            projectionLauncher.launch(projectionManager.createScreenCaptureIntent())
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Start Region Translator")
                    }
                }
            }
        }
    }
}
