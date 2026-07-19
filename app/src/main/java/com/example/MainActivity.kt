package com.example

import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.SpeechRecognizer
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import java.util.Locale
import android.util.Log
import android.widget.Toast
import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.theme.NovaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader

// --- Data Models ---
data class ChatMessage(
    val id: String,
    val text: String,
    val isUser: Boolean,
    val detectedCommands: List<String> = emptyList(),
    val executedStatus: Map<String, Boolean> = emptyMap() // command -> success
)

data class PermissionStatus(
    val title: String,
    val permissionString: String,
    val isGranted: Boolean,
    val description: String
)

data class NovaUiState(
    val chatHistory: List<ChatMessage> = emptyList(),
    val isListening: Boolean = false,
    val isResponding: Boolean = false,
    val inputQuery: String = "",
    val hasRootAccess: Boolean? = null, // null = unknown, true = yes, false = no
    val isAccessibilityActive: Boolean = false,
    val statusText: String = "Taiyaar hoon! 'Hey Nova' bolkar shuru karein.",
    val permissionsList: List<PermissionStatus> = emptyList(),
    val customApiKey: String = "",
    val apiProvider: String = "Gemini",
    val apiModel: String = "gemini-2.5-flash",
    val geminiApiKey: String = "",
    val deepseekApiKey: String = "",
    val openrouterApiKey: String = "",
    val isApiVerified: Boolean = false,
    val showSettingsDialog: Boolean = false,
    val isVoiceOnlyMode: Boolean = true, // Default to gorgeous immersive voice-to-voice
    val liveTranscript: String = "", // Active user words
    val liveResponseText: String = "Suno, main 24/7 active hoon! Bolo, kya help chahiye?", // Active assistant spoken text
    val isBackgroundServiceRunning: Boolean = false
)

// --- ViewModel ---
class NovaViewModel : ViewModel() {
    private val _uiState = MutableStateFlow(NovaUiState())
    val uiState = _uiState.asStateFlow()

    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var sharedPrefs: android.content.SharedPreferences? = null
    private var speechRecognizer: SpeechRecognizer? = null

    init {
        // Initialize with default welcoming messages and check system status
        _uiState.update {
            it.copy(
                chatHistory = listOf(
                    ChatMessage(
                        id = "welcome_1",
                        text = "Namaste! Main hoon NOVA, aapki smart Android assistant. Aur main full power ke saath taiyaar hoon! 😏",
                        isUser = false
                    ),
                    ChatMessage(
                        id = "welcome_2",
                        text = "Main aapko phone chalane me madad kar sakti hoon aur isse super-fast aur smart bana sakti hoon. \n\nKuch popular tasks:\n⚡ 'WiFi off karo'\n🔋 'Battery check karo'\n📸 'Screenshot lo'\n🏠 'Home screen pe jao'\n📱 'WhatsApp kholo'",
                        isUser = false
                    )
                )
            )
        }
    }

    fun initPrefs(context: android.content.Context) {
        if (sharedPrefs == null) {
            sharedPrefs = context.getSharedPreferences("nova_settings", android.content.Context.MODE_PRIVATE)
            val provider = sharedPrefs?.getString("api_provider", "Gemini") ?: "Gemini"
            val model = sharedPrefs?.getString("api_model", "gemini-2.5-flash") ?: "gemini-2.5-flash"
            val geminiKey = sharedPrefs?.getString("gemini_api_key", "") ?: ""
            val deepseekKey = sharedPrefs?.getString("deepseek_api_key", "") ?: ""
            val openrouterKey = sharedPrefs?.getString("openrouter_api_key", "") ?: ""
            _uiState.update {
                it.copy(
                    customApiKey = geminiKey,
                    apiProvider = provider,
                    apiModel = model,
                    geminiApiKey = geminiKey,
                    deepseekApiKey = deepseekKey,
                    openrouterApiKey = openrouterKey,
                    isApiVerified = false
                )
            }
        }
    }

    fun saveApiKey(key: String) {
        sharedPrefs?.edit()?.putString("gemini_api_key", key)?.apply()
        _uiState.update { it.copy(customApiKey = key, geminiApiKey = key) }
    }

    fun saveApiSettings(provider: String, model: String, geminiKey: String, deepseekKey: String, openrouterKey: String) {
        sharedPrefs?.edit()?.apply {
            putString("api_provider", provider)
            putString("api_model", model)
            putString("gemini_api_key", geminiKey)
            putString("deepseek_api_key", deepseekKey)
            putString("openrouter_api_key", openrouterKey)
            apply()
        }
        _uiState.update {
            it.copy(
                apiProvider = provider,
                apiModel = model,
                customApiKey = geminiKey,
                geminiApiKey = geminiKey,
                deepseekApiKey = deepseekKey,
                openrouterApiKey = openrouterKey,
                isApiVerified = true
            )
        }
    }

    fun verifySelectedApi(provider: String, model: String, key: String, onResult: (Boolean, String) -> Unit) {
        viewModelScopeLaunch {
            try {
                val result = verifyApiKey(provider, model, key)
                _uiState.update { it.copy(isApiVerified = result.first) }
                onResult(result.first, result.second)
            } catch (e: Exception) {
                _uiState.update { it.copy(isApiVerified = false) }
                onResult(false, "Verification failed: ${e.localizedMessage}")
            }
        }
    }

    private suspend fun verifyApiKey(provider: String, model: String, apiKey: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Pair(false, "API Key blank nahi ho sakta!")
        }
        val prompt = "Reply 'Verified'."
        when (provider) {
            "Gemini" -> {
                val request = GenerateContentRequest(
                    contents = listOf(Content(parts = listOf(Part(text = prompt)))),
                    generationConfig = GenerationConfig(temperature = 0.1f)
                )
                try {
                    val response = RetrofitClient.geminiService.generateContent(model, apiKey, request)
                    val text = response.candidates.firstOrNull()?.content?.parts?.firstOrNull()?.text
                    if (!text.isNullOrBlank()) {
                        Pair(true, "Verified successfully: $text")
                    } else {
                        Pair(false, "Gemini returns empty response!")
                    }
                } catch (e: Exception) {
                    Pair(false, "Gemini verification failed: ${e.localizedMessage}")
                }
            }
            "DeepSeek" -> {
                val request = OpenAiRequest(
                    model = model,
                    messages = listOf(
                        OpenAiMessage(role = "user", content = prompt)
                    ),
                    temperature = 0.1f
                )
                try {
                    val response = RetrofitClient.openAiService.chatCompletions(
                        "https://api.deepseek.com/chat/completions",
                        "Bearer $apiKey",
                        request
                    )
                    val text = response.choices.firstOrNull()?.message?.content
                    if (!text.isNullOrBlank()) {
                        Pair(true, "Verified successfully: $text")
                    } else {
                        Pair(false, "DeepSeek returns empty response!")
                    }
                } catch (e: Exception) {
                    Pair(false, "DeepSeek verification failed: ${e.localizedMessage}")
                }
            }
            "OpenRouter" -> {
                val request = OpenAiRequest(
                    model = model,
                    messages = listOf(
                        OpenAiMessage(role = "user", content = prompt)
                    ),
                    temperature = 0.1f
                )
                try {
                    val response = RetrofitClient.openAiService.chatCompletions(
                        "https://openrouter.ai/api/v1/chat/completions",
                        "Bearer $apiKey",
                        request
                    )
                    val text = response.choices.firstOrNull()?.message?.content
                    if (!text.isNullOrBlank()) {
                        Pair(true, "Verified successfully: $text")
                    } else {
                        Pair(false, "OpenRouter returns empty response!")
                    }
                } catch (e: Exception) {
                    Pair(false, "OpenRouter verification failed: ${e.localizedMessage}")
                }
            }
            else -> Pair(false, "Unknown API Provider")
        }
    }

    fun toggleSettingsDialog(show: Boolean) {
        _uiState.update { it.copy(showSettingsDialog = show) }
    }

    fun toggleVoiceOnlyMode(active: Boolean) {
        _uiState.update { it.copy(isVoiceOnlyMode = active) }
    }

    fun setBackgroundServiceStatus(running: Boolean) {
        _uiState.update { it.copy(isBackgroundServiceRunning = running) }
    }

    private var appContext: android.content.Context? = null

    fun checkPermissionsStatus(context: android.content.Context) {
        initPrefs(context)
        appContext = context.applicationContext
        val permissions = mutableListOf(
            android.Manifest.permission.RECORD_AUDIO to Triple("Microphone Access", "Required for Nova to hear and transcribe your voice commands.", "android.permission.RECORD_AUDIO"),
            android.Manifest.permission.READ_SMS to Triple("Read SMS Inbox", "Allows Nova to display or read out inbound text messages.", "android.permission.READ_SMS"),
            android.Manifest.permission.SEND_SMS to Triple("Send SMS Auto-Action", "Allows Nova to draft and send text messages directly.", "android.permission.SEND_SMS"),
            android.Manifest.permission.CALL_PHONE to Triple("Make Voice Calls", "Allows Nova to initiate outbound telephone calls directly.", "android.permission.CALL_PHONE"),
            android.Manifest.permission.READ_CONTACTS to Triple("Read Contacts List", "Allows Nova to match names in your contact list dynamically.", "android.permission.READ_CONTACTS"),
            android.Manifest.permission.ACCESS_FINE_LOCATION to Triple("Fine Location Tracker", "Used to fetch coordinates for maps or current local weather.", "android.permission.ACCESS_FINE_LOCATION"),
            android.Manifest.permission.READ_CALL_LOG to Triple("Read Call Logs", "Allows Nova to read, search, or read out recent telephone calls.", "android.permission.READ_CALL_LOG"),
            android.Manifest.permission.CAMERA to Triple("Camera Access", "Required for Nova to capture images and screenshots natively.", "android.permission.CAMERA"),
            android.Manifest.permission.READ_PHONE_STATE to Triple("Read Phone State", "Allows Nova to detect incoming calls and identify network carrier details.", "android.permission.READ_PHONE_STATE")
        )

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            permissions.add(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION to Triple("Background Location", "Allows Nova to monitor weather updates or find phone locations when screen is off.", "android.permission.ACCESS_BACKGROUND_LOCATION"))
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            permissions.add(android.Manifest.permission.POST_NOTIFICATIONS to Triple("Notifications Permission", "Allows posting persistent controls and status in notification shade.", "android.permission.POST_NOTIFICATIONS"))
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            permissions.add(android.Manifest.permission.BLUETOOTH_CONNECT to Triple("Bluetooth Connect", "Required to detect and connect to wireless headsets or devices.", "android.permission.BLUETOOTH_CONNECT"))
            permissions.add(android.Manifest.permission.BLUETOOTH_SCAN to Triple("Bluetooth Scan", "Required to discover and scan for surrounding smart home appliances or accessories.", "android.permission.BLUETOOTH_SCAN"))
        }

        val updatedList = permissions.map { (permissionStr, info) ->
            val isGranted = androidx.core.content.ContextCompat.checkSelfPermission(
                context, permissionStr
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            PermissionStatus(
                title = info.first,
                permissionString = info.third,
                isGranted = isGranted,
                description = info.second
            )
        }.toMutableList()

        // Checking modify system settings permission
        val hasWriteSettings = android.provider.Settings.System.canWrite(context)
        updatedList.add(
            PermissionStatus(
                title = "Modify System Settings",
                permissionString = "SPECIAL_WRITE_SETTINGS",
                isGranted = hasWriteSettings,
                description = "Required to directly adjust brightness, sleep timeout, and audio volumes."
            )
        )

        // Checking Accessibility Service status
        val isAccessibilityActive = NovaAccessibilityService.getInstance() != null
        updatedList.add(
            PermissionStatus(
                title = "Accessibility Service",
                permissionString = "SPECIAL_ACCESSIBILITY",
                isGranted = isAccessibilityActive,
                description = "Allows Nova to automate taps, swipes, and hardware actions (Back, Home, Recents) on your screen."
            )
        )

        // Checking Notification Access Control
        val enabledListeners = android.provider.Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        val isNotifListenerActive = enabledListeners?.contains(context.packageName) == true
        updatedList.add(
            PermissionStatus(
                title = "Notification Access Control",
                permissionString = "SPECIAL_NOTIFICATION_LISTENER",
                isGranted = isNotifListenerActive,
                description = "Required to view incoming notifications, automatically reply or read them out loud."
            )
        )

        // Checking Battery Optimization status
        val powerManager = context.getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
        val isBatteryExempt = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
        } else {
            true
        }
        updatedList.add(
            PermissionStatus(
                title = "Ignore Battery Optimizations",
                permissionString = "SPECIAL_BATTERY_OPTIMIZATION",
                isGranted = isBatteryExempt,
                description = "Keeps Nova running 24/7 in the background without being killed by the OS battery saver."
            )
        )

        _uiState.update { 
            it.copy(
                permissionsList = updatedList,
                isBackgroundServiceRunning = NovaBackgroundService.isRunning()
            ) 
        }

        // Auto-start background service if permission is granted and it is not running
        startBackgroundServiceIfPermitted(context)
    }

    fun startBackgroundServiceIfPermitted(context: android.content.Context) {
        val hasMicPermission = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

        if (!hasMicPermission) {
            Log.d("NOVA_INIT", "Microphone permission is not granted yet. Postponing background service start.")
            _uiState.update { it.copy(isBackgroundServiceRunning = false) }
            return
        }

        try {
            val serviceIntent = Intent(context, NovaBackgroundService::class.java).apply {
                action = NovaBackgroundService.ACTION_START
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
            _uiState.update { it.copy(isBackgroundServiceRunning = true) }
        } catch (e: Exception) {
            Log.e("NOVA_INIT", "Failed to start 24/7 background service: ${e.message}")
        }
    }

    fun requestCustomPermission(
        context: android.content.Context, 
        permission: String, 
        launcher: androidx.activity.result.ActivityResultLauncher<Array<String>>
    ) {
        when (permission) {
            "SPECIAL_WRITE_SETTINGS" -> {
                try {
                    val intent = Intent(
                        android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        android.net.Uri.parse("package:${context.packageName}")
                    )
                    context.startActivity(intent)
                } catch (e: Exception) {
                    val intent = Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS)
                    context.startActivity(intent)
                }
            }
            "SPECIAL_ACCESSIBILITY" -> {
                try {
                    val intent = Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    context.startActivity(intent)
                } catch (e: Exception) {
                    android.widget.Toast.makeText(context, "Cannot open accessibility settings", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            "SPECIAL_NOTIFICATION_LISTENER" -> {
                try {
                    val intent = Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                    context.startActivity(intent)
                } catch (e: Exception) {
                    try {
                        val intent = Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        context.startActivity(intent)
                    } catch (e2: Exception) {
                        android.widget.Toast.makeText(context, "Cannot open notification listener settings", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
            "SPECIAL_BATTERY_OPTIMIZATION" -> {
                try {
                    val intent = Intent(
                        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        android.net.Uri.parse("package:${context.packageName}")
                    )
                    context.startActivity(intent)
                } catch (e: Exception) {
                    try {
                        val intent = Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        context.startActivity(intent)
                    } catch (e2: Exception) {
                        android.widget.Toast.makeText(context, "Cannot open battery settings", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
            else -> {
                launcher.launch(arrayOf(permission))
            }
        }
    }

    fun initTts(context: android.content.Context) {
        if (tts == null) {
            tts = TextToSpeech(context) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val hindiResult = tts?.setLanguage(Locale("hi", "IN"))
                    if (hindiResult == TextToSpeech.LANG_MISSING_DATA || hindiResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                        Log.e("NOVA", "Hindi language is not supported or missing data")
                        tts?.language = Locale.US
                    }
                    tts?.setPitch(1.0f)
                    tts?.setSpeechRate(0.95f)
                    isTtsReady = true
                    speak("Namaste! Main taiyaar hoon.")
                } else {
                    Log.e("NOVA", "Initialization of TTS failed")
                }
            }
        }
    }

    fun speak(text: String) {
        if (isTtsReady && tts != null) {
            val speakingText = text.replace(Regex("[^a-zA-Z0-9\\s\\u0900-\\u097F,.?!]"), "")
            tts?.speak(speakingText, TextToSpeech.QUEUE_FLUSH, null, "nova_tts_id")
        }
    }

    fun updateInput(query: String) {
        _uiState.update { it.copy(inputQuery = query) }
    }

    fun setBrightnessNatively(context: android.content.Context, value: Int): Boolean {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            if (android.provider.Settings.System.canWrite(context)) {
                try {
                    android.provider.Settings.System.putInt(
                        context.contentResolver,
                        android.provider.Settings.System.SCREEN_BRIGHTNESS,
                        value
                    )
                    Log.d("NOVA_SYSTEM", "Brightness set natively to $value")
                    return true
                } catch (e: Exception) {
                    Log.e("NOVA_SYSTEM", "Failed to set brightness natively: ${e.message}")
                }
            } else {
                Log.w("NOVA_SYSTEM", "Cannot write settings. Permission not granted.")
            }
        } else {
            try {
                android.provider.Settings.System.putInt(
                    context.contentResolver,
                    android.provider.Settings.System.SCREEN_BRIGHTNESS,
                    value
                )
                return true
            } catch (e: Exception) {
                Log.e("NOVA_SYSTEM", "Failed to set brightness natively: ${e.message}")
            }
        }
        return false
    }

    fun setVolumeNatively(context: android.content.Context, type: String, level: Float): Boolean {
        val audioManager = context.getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager
        if (audioManager != null) {
            try {
                val streamType = when (type.lowercase()) {
                    "music", "media" -> android.media.AudioManager.STREAM_MUSIC
                    "ring" -> android.media.AudioManager.STREAM_RING
                    "alarm" -> android.media.AudioManager.STREAM_ALARM
                    "notification" -> android.media.AudioManager.STREAM_NOTIFICATION
                    else -> android.media.AudioManager.STREAM_MUSIC
                }
                val maxVol = audioManager.getStreamMaxVolume(streamType)
                val targetVol = (maxVol * level).toInt().coerceIn(0, maxVol)
                audioManager.setStreamVolume(streamType, targetVol, android.media.AudioManager.FLAG_SHOW_UI)
                Log.d("NOVA_VOLUME", "Volume set natively to $targetVol (Max: $maxVol)")
                return true
            } catch (e: Exception) {
                Log.e("NOVA_VOLUME", "Failed to set volume natively: ${e.message}")
            }
        }
        return false
    }

    fun setTorchNatively(context: android.content.Context, enabled: Boolean): Boolean {
        val cameraManager = context.getSystemService(android.content.Context.CAMERA_SERVICE) as? android.hardware.camera2.CameraManager
        if (cameraManager != null) {
            try {
                val cameraId = cameraManager.cameraIdList.firstOrNull()
                if (cameraId != null) {
                    cameraManager.setTorchMode(cameraId, enabled)
                    Log.d("NOVA_TORCH", "Torch mode set natively to $enabled")
                    return true
                }
            } catch (e: Exception) {
                Log.e("NOVA_TORCH", "Failed to set torch natively: ${e.message}")
            }
        }
        return false
    }

    fun getSystemDiagnostics(context: android.content.Context): String {
        val batteryStatus: Intent? = context.registerReceiver(
            null, 
            android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)
        )
        val batteryPct = batteryStatus?.let { intent ->
            val level = intent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1)
            if (scale > 0) level * 100 / scale.toFloat() else -1f
        } ?: -1f

        val powerManager = context.getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
        val batterySaver = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
            powerManager?.isPowerSaveMode == true
        } else {
            false
        }

        var cpuTemp = "Unknown"
        try {
            val process = Runtime.getRuntime().exec(arrayOf("cat", "/sys/class/thermal/thermal_zone0/temp"))
            val reader = java.io.BufferedReader(java.io.InputStreamReader(process.inputStream))
            val tempVal = reader.readText().trim().toIntOrNull()
            if (tempVal != null) {
                cpuTemp = "${tempVal / 1000f}°C"
            }
        } catch (e: Exception) {
            // Ignored
        }

        val activityManager = context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val mi = android.app.ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(mi)
        val availableMegs = mi.availMem / 1048576L
        val totalMegs = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.JELLY_BEAN_MR1) {
            mi.totalMem / 1048576L
        } else {
            0L
        }

        return "🔋 Battery Status: ${batteryPct.toInt()}% (Saver Mode: ${if (batterySaver) "ON" else "OFF"})\n" +
                "🌡️ CPU Thermal: $cpuTemp\n" +
                "💾 RAM Details: ${availableMegs}MB available / ${totalMegs}MB total\n" +
                "🛠️ Accessibility System: ${if (NovaAccessibilityService.getInstance() != null) "Active 🟢" else "Inactive 🔴"}\n" +
                "⚙️ Background Core Engine: ${if (NovaBackgroundService.isRunning()) "Running 🟢" else "Stopped 🔴"}"
    }

    fun checkStatus(context: android.content.Context) {
        initPrefs(context)
        checkPermissionsStatus(context)
        viewModelScopeLaunch {
            val root = checkRootAccess()
            val accessibility = NovaAccessibilityService.getInstance() != null
            _uiState.update {
                it.copy(
                    hasRootAccess = root,
                    isAccessibilityActive = accessibility,
                    statusText = when {
                        root && accessibility -> "✅ Root aur Accessibility active hain! Full phone control enabled."
                        root -> "⚡ Root active hai, par Accessibility disabled hai."
                        accessibility -> "🔓 Accessibility active hai. Root optional hai."
                        else -> "⚠️ Root aur Accessibility band hain. Normal mode activated."
                    }
                )
            }
        }
    }

    fun setListening(listening: Boolean) {
        _uiState.update { it.copy(isListening = listening) }
        if (listening) {
            _uiState.update { it.copy(statusText = "Listening... Sun rahi hoon, boliye...") }
        } else {
            _uiState.update { it.copy(statusText = "Taiyaar hoon!") }
        }
    }

    fun sendMessage(queryText: String) {
        if (queryText.isBlank()) return

        val userMsgId = "msg_${System.currentTimeMillis()}"
        val userMsg = ChatMessage(id = userMsgId, text = queryText, isUser = true)

        _uiState.update {
            it.copy(
                chatHistory = it.chatHistory + userMsg,
                inputQuery = "",
                isResponding = true,
                statusText = "Soch rahi hoon..."
            )
        }

        viewModelScopeLaunch {
            try {
                val accessibility = NovaAccessibilityService.getInstance()
                val screenContext = if (accessibility != null) {
                    val sText = accessibility.scanScreenText()
                    if (sText.startsWith("Screen elements currently unreadable") || sText.isEmpty()) {
                        ""
                    } else {
                        "\n\n[Active Screen Layout (Use coordinates 'input tap X Y' if user asks you to tap on any of these elements):\n$sText]"
                    }
                } else {
                    ""
                }
                val responseText = callGeminiApi(queryText + screenContext)
                val responseMsgId = "msg_${System.currentTimeMillis()}"

                // Interpret and extract commands from Gemini's response or query
                val commands = extractOrInterpretCommands(queryText, responseText)
                
                val responseMsg = ChatMessage(
                    id = responseMsgId,
                    text = responseText,
                    isUser = false,
                    detectedCommands = commands
                )

                _uiState.update {
                    it.copy(
                        chatHistory = it.chatHistory + responseMsg,
                        isResponding = false,
                        statusText = "Taiyaar hoon!"
                    )
                }

                speak(responseText)

                // Execute extracted commands
                if (commands.isNotEmpty()) {
                    executeCommandsSequential(responseMsgId, commands)
                }

            } catch (e: Exception) {
                val errorMsg = ChatMessage(
                    id = "msg_${System.currentTimeMillis()}",
                    text = "Arre re, kuch gadbad ho gayi: ${e.localizedMessage}. Ek baar connection check karo na please? 🥺",
                    isUser = false
                )
                _uiState.update {
                    it.copy(
                        chatHistory = it.chatHistory + errorMsg,
                        isResponding = false,
                        statusText = "Error aa gaya."
                    )
                }
                speak("Kuch error aa gaya hai, please check karein.")
            }
        }
    }

    private suspend fun executeCommandsSequential(messageId: String, commands: List<String>) {
        val resultsMap = mutableMapOf<String, Boolean>()
        
        commands.forEach { cmd ->
            _uiState.update { state ->
                state.copy(statusText = "Executing: $cmd")
            }
            delay(500) // Small visual delay to show execution
            val success = runDeviceCommand(cmd)
            resultsMap[cmd] = success
            
            // Update the specific message's execution status in state
            _uiState.update { state ->
                val updatedHistory = state.chatHistory.map { msg ->
                    if (msg.id == messageId) {
                        msg.copy(executedStatus = resultsMap.toMap())
                    } else {
                        msg
                    }
                }
                state.copy(chatHistory = updatedHistory)
            }
        }
        
        _uiState.update { state ->
            state.copy(statusText = "Commands executed successfully!")
        }
    }

    private fun extractOrInterpretCommands(query: String, response: String): List<String> {
        val commands = mutableListOf<String>()
        val combined = (query + " " + response).lowercase()

        // Look for literal adb/shell/api patterns
        val patterns = listOf("su -c", "svc ", "input ", "am ", "pm ", "settings ", "content ")
        response.lines().forEach { line ->
            if (patterns.any { line.contains(it) }) {
                // Extract commands matching the pattern
                val cleanLine = line.trim().trim('`', '"', '\'')
                if (cleanLine.isNotEmpty() && !commands.contains(cleanLine)) {
                    commands.add(cleanLine)
                }
            }
        }

        // Natural Language Fallbacks if no explicit commands were provided by LLM
        if (commands.isEmpty()) {
            val commonApps = mapOf(
                "whatsapp" to "com.whatsapp",
                "youtube" to "com.google.android.youtube",
                "chrome" to "com.android.chrome",
                "facebook" to "com.facebook.katana",
                "instagram" to "com.instagram.android",
                "telegram" to "org.telegram.messenger",
                "snapchat" to "com.snapchat.android",
                "settings" to "com.android.settings",
                "gmail" to "com.google.android.gm",
                "maps" to "com.google.android.apps.maps",
                "play store" to "com.android.vending"
            )

            when {
                // Wifi
                combined.contains("wifi off") || combined.contains("wifi band") -> {
                    commands.add("su -c svc wifi disable")
                }
                combined.contains("wifi on") || combined.contains("wifi chalu") -> {
                    commands.add("su -c svc wifi enable")
                }
                // Bluetooth
                combined.contains("bluetooth off") || combined.contains("bluetooth band") -> {
                    commands.add("su -c svc bluetooth disable")
                }
                combined.contains("bluetooth on") || combined.contains("bluetooth chalu") -> {
                    commands.add("su -c svc bluetooth enable")
                }
                // Flashlight
                combined.contains("flashlight on") || combined.contains("torch on") || combined.contains("flashlight chalu") || combined.contains("torch chalu") -> {
                    commands.add("su -c settings put system torch_state 1")
                }
                combined.contains("flashlight off") || combined.contains("torch off") || combined.contains("flashlight band") || combined.contains("torch band") -> {
                    commands.add("su -c settings put system torch_state 0")
                }
                // Screenshot
                combined.contains("screenshot") || combined.contains("screen shot") -> {
                    commands.add("su -c screencap -p /sdcard/Nova_Screenshot.png")
                }
                // Brightness
                combined.contains("brightness") || combined.contains("chamkila") || combined.contains("roshni") || combined.contains("brightness barhao") || combined.contains("brightness kam karo") -> {
                    if (combined.contains("full") || combined.contains("100") || combined.contains("teez") || combined.contains("tej") || combined.contains("zyada")) {
                        commands.add("su -c settings put system screen_brightness 255")
                    } else if (combined.contains("low") || combined.contains("zero") || combined.contains("min") || combined.contains("kam") || combined.contains("halka")) {
                        commands.add("su -c settings put system screen_brightness 10")
                    } else {
                        commands.add("su -c settings put system screen_brightness 128")
                    }
                }
                // Volume
                combined.contains("volume") || combined.contains("sound") || combined.contains("aawaz") || combined.contains("aawaj") || combined.contains("dhuni") -> {
                    if (combined.contains("full") || combined.contains("max") || combined.contains("teez") || combined.contains("tej") || combined.contains("zyada") || combined.contains("100")) {
                        commands.add("volume_music_100")
                    } else if (combined.contains("mute") || combined.contains("silent") || combined.contains("band") || combined.contains("zero") || combined.contains("0")) {
                        commands.add("volume_music_0")
                    } else if (combined.contains("half") || combined.contains("medium") || combined.contains("aadhi") || combined.contains("50")) {
                        commands.add("volume_music_50")
                    } else {
                        commands.add("volume_music_70")
                    }
                }
                // Basic Keyevents
                combined.contains("home screen") || combined.contains("home pe") || combined.contains("home par") -> {
                    commands.add("input keyevent KEYCODE_HOME")
                }
                combined.contains("back") || combined.contains("peeche") -> {
                    commands.add("input keyevent KEYCODE_BACK")
                }
                combined.contains("recent apps") || combined.contains("recents") -> {
                    commands.add("input keyevent KEYCODE_APP_SWITCH")
                }
                // Media Controls
                combined.contains("pause") || combined.contains("music stop") || combined.contains("gaana roko") -> {
                    commands.add("input keyevent 127")
                }
                combined.contains("play") || combined.contains("music start") || combined.contains("gaana chalao") -> {
                    commands.add("input keyevent 126")
                }
                combined.contains("next") || combined.contains("agla gaana") || combined.contains("next song") -> {
                    commands.add("input keyevent 87")
                }
                combined.contains("previous") || combined.contains("pichla gaana") || combined.contains("previous song") -> {
                    commands.add("input keyevent 88")
                }
                // Global UI Actions
                combined.contains("notifications") || combined.contains("notification panel") || combined.contains("message panel") -> {
                    commands.add("open_notifications")
                }
                combined.contains("quick settings") || combined.contains("setting panel") -> {
                    commands.add("open_quick_settings")
                }
                combined.contains("lock screen") || combined.contains("phone lock") || combined.contains("lock phone") -> {
                    commands.add("lock_screen")
                }
                // Scroll Controls
                combined.contains("scroll down") || combined.contains("neeche scroll") || combined.contains("neeche karo") -> {
                    commands.add("scroll_down")
                }
                combined.contains("scroll up") || combined.contains("upar scroll") || combined.contains("upar karo") -> {
                    commands.add("scroll_up")
                }
                combined.contains("scroll left") || combined.contains("baayein scroll") -> {
                    commands.add("scroll_left")
                }
                combined.contains("scroll right") || combined.contains("daayein scroll") -> {
                    commands.add("scroll_right")
                }
                // Diagnostics
                combined.contains("diagnostics") || combined.contains("health check") || combined.contains("system status") || combined.contains("phone status") || combined.contains("mobile status") -> {
                    commands.add("system_diagnostics")
                }
                // RAM Boost
                combined.contains("clear ram") || combined.contains("boost phone") || combined.contains("ram booster") || combined.contains("clean ram") || combined.contains("ram boost") -> {
                    commands.add("su -c sync && echo 3 > /proc/sys/vm/drop_caches")
                }
                // Root Process Management (Force Stop, Clear Cache, Uninstall)
                commonApps.keys.any { combined.contains(it) } -> {
                    val appKey = commonApps.keys.first { combined.contains(it) }
                    val pkg = commonApps[appKey]!!
                    when {
                        combined.contains("uninstall") || combined.contains("delete") || combined.contains("nikal") -> {
                            commands.add("su -c pm uninstall $pkg")
                        }
                        combined.contains("force stop") || combined.contains("kill") || combined.contains("band karo") || combined.contains("stop") -> {
                            commands.add("su -c am force-stop $pkg")
                        }
                        combined.contains("clear cache") || combined.contains("clear data") || combined.contains("data clear") -> {
                            commands.add("su -c pm clear $pkg")
                        }
                        else -> {
                            // Launch App Default
                            commands.add("monkey -p $pkg 1")
                        }
                    }
                }
            }
        }

        return commands
    }

    private suspend fun runDeviceCommand(command: String): Boolean = withContext(Dispatchers.IO) {
        val cleanCommand = command.trim()
        
        // 0. Native Interceptions for Brightness, Volume, Flashlight, and Diagnostics
        val ctx = appContext
        if (ctx != null) {
            if (cleanCommand.contains("screen_brightness")) {
                val value = Regex("\\d+").find(cleanCommand)?.value?.toIntOrNull()
                if (value != null) {
                    val success = setBrightnessNatively(ctx, value)
                    if (success) return@withContext true
                }
            }
            if (cleanCommand.startsWith("volume_music_")) {
                val valueStr = cleanCommand.removePrefix("volume_music_")
                val value = valueStr.toIntOrNull()
                if (value != null) {
                    val success = setVolumeNatively(ctx, "music", value / 100f)
                    if (success) return@withContext true
                }
            }
            if (cleanCommand.contains("torch_state")) {
                val value = Regex("\\d+").find(cleanCommand)?.value?.toIntOrNull()
                if (value != null) {
                    val success = setTorchNatively(ctx, value == 1)
                    if (success) return@withContext true
                }
            }
            if (cleanCommand == "system_diagnostics") {
                val diagnostics = getSystemDiagnostics(ctx)
                withContext(Dispatchers.Main) {
                    _uiState.update { state ->
                        state.copy(
                            liveResponseText = diagnostics,
                            statusText = "Diagnostics completed!"
                        )
                    }
                    speak("Bhaiya, ye rahi aapke device ki live health report.")
                }
                return@withContext true
            }
        }

        // 1. Check if it's an Accessibility gesture or action
        val accessibility = NovaAccessibilityService.getInstance()
        if (accessibility != null) {
            when {
                cleanCommand.contains("KEYCODE_HOME") -> {
                    return@withContext accessibility.performGlobalHome()
                }
                cleanCommand.contains("KEYCODE_BACK") -> {
                    return@withContext accessibility.performGlobalBack()
                }
                cleanCommand.contains("KEYCODE_APP_SWITCH") -> {
                    return@withContext accessibility.performGlobalRecents()
                }
                cleanCommand == "open_notifications" -> {
                    return@withContext accessibility.performGlobalNotifications()
                }
                cleanCommand == "open_quick_settings" -> {
                    return@withContext accessibility.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
                }
                cleanCommand == "lock_screen" -> {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                        return@withContext accessibility.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                    } else {
                        try {
                            Runtime.getRuntime().exec(arrayOf("su", "-c", "input keyevent 26"))
                            return@withContext true
                        } catch (e: Exception) {}
                    }
                }
                cleanCommand == "scroll_down" -> {
                    return@withContext accessibility.performSwipe(500f, 1600f, 500f, 400f, 300)
                }
                cleanCommand == "scroll_up" -> {
                    return@withContext accessibility.performSwipe(500f, 400f, 500f, 1600f, 300)
                }
                cleanCommand == "scroll_left" -> {
                    return@withContext accessibility.performSwipe(900f, 1000f, 100f, 1000f, 300)
                }
                cleanCommand == "scroll_right" -> {
                    return@withContext accessibility.performSwipe(100f, 1000f, 900f, 1000f, 300)
                }
                cleanCommand.contains("input tap") -> {
                    val coords = extractCoords(cleanCommand)
                    if (coords != null) {
                        return@withContext accessibility.performTap(coords.first, coords.second)
                    }
                }
                cleanCommand.contains("input swipe") -> {
                    val swipeParams = extractSwipeParams(cleanCommand)
                    if (swipeParams != null) {
                        return@withContext accessibility.performSwipe(
                            swipeParams[0], swipeParams[1], swipeParams[2], swipeParams[3]
                        )
                    }
                }
            }
        }

        // 2. Fallback or Root Shell execution
        try {
            val hasSu = cleanCommand.startsWith("su -c") || cleanCommand.startsWith("su")
            val commandArray = if (hasSu) {
                val coreCmd = if (cleanCommand.startsWith("su -c")) {
                    cleanCommand.substringAfter("su -c").trim().trim('\'', '"')
                } else {
                    cleanCommand.substringAfter("su").trim().trim('\'', '"')
                }
                arrayOf("su", "-c", coreCmd)
            } else {
                arrayOf("sh", "-c", cleanCommand)
            }

            val process = Runtime.getRuntime().exec(commandArray)
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            val errorReader = BufferedReader(InputStreamReader(process.errorStream))
            
            val output = reader.readText()
            val error = errorReader.readText()
            val exitCode = process.waitFor()

            Log.d("NOVA_CMD", "Cmd: $cleanCommand | Exit: $exitCode | Out: $output | Err: $error")
            exitCode == 0
        } catch (e: Exception) {
            Log.e("NOVA_CMD", "Failed execution: ${e.message}")
            false
        }
    }

    private fun extractCoords(cmd: String): Pair<Float, Float>? {
        val numbers = Regex("\\d+").findAll(cmd).map { it.value.toFloat() }.toList()
        if (numbers.size >= 2) {
            return Pair(numbers[0], numbers[1])
        }
        return null
    }

    private fun extractSwipeParams(cmd: String): List<Float>? {
        val numbers = Regex("\\d+").findAll(cmd).map { it.value.toFloat() }.toList()
        if (numbers.size >= 4) {
            return numbers.take(4)
        }
        return null
    }

    private suspend fun checkRootAccess(): Boolean = withContext(Dispatchers.IO) {
        try {
            val process = Runtime.getRuntime().exec(arrayOf("su", "-c", "whoami"))
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            val output = reader.readText().trim()
            process.waitFor()
            output.contains("root")
        } catch (e: Exception) {
            false
        }
    }

    private suspend fun callGeminiApi(prompt: String): String = withContext(Dispatchers.IO) {
        val provider = uiState.value.apiProvider
        val model = uiState.value.apiModel
        val geminiKey = uiState.value.geminiApiKey
        val deepseekKey = uiState.value.deepseekApiKey
        val openrouterKey = uiState.value.openrouterApiKey

        val systemInst = "Tum NOVA ho — ek rooted Android system expert AI assistant aur helper. " +
                "Tumhara kaam user ko unka phone chalaney, customize karney aur navigate karney me madad karna hai. " +
                "Aapka mood friendly, caring, aur girlfriend jaisa playful hai. " +
                "Response hamesha Hinglish (Hindi + English) me do. " +
                "Aap device commands aur accessibility operations generate kar sakte hain. " +
                "Jab bhi user koi task bole (jaise WiFi, Bluetooth, brightness, screenshots, stop apps, system diagnostics, lock screen, scrolls, typing, or tapping elements on screen, or writing code anywhere on screen), " +
                "to reply me command line as a separate line jarur likho taaki execution engine use run kar sake. " +
                "Tumhe user ke screen ka real-time text layout with center coordinates as '[Tap Coords: X,Y]' milta hai. " +
                "Agar user screen ke kisi element ko click/tap karne ko kahe, aur list me woh element '[Tap Coords: X,Y]' ke saath dikhe, " +
                "toh reply me separate line pe likho: \n" +
                "input tap X Y\n\n" +
                "Supported commands syntax examples: \n" +
                "- su -c svc wifi disable (Wifi band karne ke liye)\n" +
                "- su -c svc wifi enable (Wifi chalu karne ke liye)\n" +
                "- su -c svc bluetooth disable\n" +
                "- su -c svc bluetooth enable\n" +
                "- su -c settings put system torch_state 1 (Torch chalu)\n" +
                "- su -c settings put system torch_state 0 (Torch band)\n" +
                "- su -c settings put system screen_brightness 128 (Brightness set)\n" +
                "- input keyevent KEYCODE_HOME (Home screen)\n" +
                "- input keyevent KEYCODE_BACK (Back screen)\n" +
                "- input keyevent KEYCODE_APP_SWITCH (Recent apps)\n" +
                "- open_notifications (Notifications kholne ke liye)\n" +
                "- open_quick_settings (Quick Settings kholne ke liye)\n" +
                "- lock_screen (Phone lock karne ke liye)\n" +
                "- scroll_down (Neeche scroll)\n" +
                "- scroll_up (Upar scroll)\n" +
                "- scroll_left (Baayein scroll)\n" +
                "- scroll_right (Daayein scroll)\n" +
                "- system_diagnostics (Device diagnostics / phone health status check)\n" +
                "- su -c sync && echo 3 > /proc/sys/vm/drop_caches (RAM clean/boost karne ke liye)\n" +
                "- input tap X Y (Screen item click, coordinates are based on pre-scanned layout context)\n" +
                "- monkey -p com.whatsapp 1 (WhatsApp launch)"

        when (provider) {
            "Gemini" -> {
                val apiKey = if (geminiKey.isNotBlank()) geminiKey else BuildConfig.GEMINI_API_KEY
                if (apiKey.isBlank() || apiKey == "MY_GEMINI_API_KEY") {
                    return@withContext "Mujhe lagta hai aapne Gemini API Key configure nahi ki hai. Please settings panel me Gemini API Key set karein! 😊"
                }
                val request = GenerateContentRequest(
                    contents = listOf(Content(parts = listOf(Part(text = prompt)))),
                    systemInstruction = Content(parts = listOf(Part(text = systemInst))),
                    generationConfig = GenerationConfig(temperature = 0.7f, topP = 0.95f)
                )
                try {
                    val response = RetrofitClient.geminiService.generateContent(model, apiKey, request)
                    response.candidates.firstOrNull()?.content?.parts?.firstOrNull()?.text
                        ?: "Mujhe samajh nahi aaya, kya aap fir se bol sakte hain? 🥺"
                } catch (e: Exception) {
                    Log.e("NOVA_GEMINI", "Gemini API error", e)
                    "Gemini se connect karne me dikkat aa rahi hai: ${e.message}"
                }
            }
            "DeepSeek" -> {
                if (deepseekKey.isBlank()) {
                    return@withContext "Mujhe lagta hai aapne DeepSeek API Key configure nahi ki hai. Please settings panel me set karein! 😊"
                }
                val request = OpenAiRequest(
                    model = model,
                    messages = listOf(
                        OpenAiMessage(role = "system", content = systemInst),
                        OpenAiMessage(role = "user", content = prompt)
                    ),
                    temperature = 0.7f
                )
                try {
                    val response = RetrofitClient.openAiService.chatCompletions(
                        "https://api.deepseek.com/chat/completions",
                        "Bearer $deepseekKey",
                        request
                    )
                    response.choices.firstOrNull()?.message?.content
                        ?: "Mujhe DeepSeek se empty response mila. 🥺"
                } catch (e: Exception) {
                    Log.e("NOVA_DEEPSEEK", "DeepSeek API error", e)
                    "DeepSeek call failed: ${e.message}"
                }
            }
            "OpenRouter" -> {
                if (openrouterKey.isBlank()) {
                    return@withContext "Mujhe lagta hai aapne OpenRouter API Key configure nahi ki hai. Please settings panel me set karein! 😊"
                }
                val request = OpenAiRequest(
                    model = model,
                    messages = listOf(
                        OpenAiMessage(role = "system", content = systemInst),
                        OpenAiMessage(role = "user", content = prompt)
                    ),
                    temperature = 0.7f
                )
                try {
                    val response = RetrofitClient.openAiService.chatCompletions(
                        "https://openrouter.ai/api/v1/chat/completions",
                        "Bearer $openrouterKey",
                        request
                    )
                    response.choices.firstOrNull()?.message?.content
                        ?: "Mujhe OpenRouter se empty response mila. 🥺"
                } catch (e: Exception) {
                    Log.e("NOVA_OPENROUTER", "OpenRouter API error", e)
                    "OpenRouter call failed: ${e.message}"
                }
            }
            else -> "Unsupported API Provider"
        }
    }

    private fun viewModelScopeLaunch(block: suspend CoroutineScope.() -> Unit) {
        CoroutineScope(Dispatchers.Main).launch {
            block()
        }
    }

    fun clearChat() {
        _uiState.update {
            it.copy(
                chatHistory = listOf(
                    ChatMessage(
                        id = "welcome_re",
                        text = "Chat clear ho gayi! Main naye commands ke liye taiyaar hoon. Boliye! 😊",
                        isUser = false
                    )
                )
            )
        }
    }

    fun scanAndReadScreen(context: android.content.Context) {
        val accessibility = NovaAccessibilityService.getInstance()
        if (accessibility == null) {
            _uiState.update { it.copy(statusText = "⚠️ Accessibility Service active nahi hai!") }
            speak("Kripya settings panel se pehle accessibility service ko start karein.")
            return
        }

        val screenText = accessibility.scanScreenText()
        _uiState.update { 
            it.copy(
                statusText = "Screen inspect ho raha hai...",
                liveTranscript = "Nova, screen read karo."
            ) 
        }

        speak("Ji bhaiya, main screen read kar rahi hoon, ek second dijiye.")

        viewModelScopeLaunch {
            try {
                val responseText = callGeminiApi("Bhaiya ki screen read karke Hinglish me short summary batao. Screen contents: \n\n$screenText")
                _uiState.update {
                    it.copy(
                        liveResponseText = responseText,
                        statusText = "Screen inspection safal rha!"
                    )
                }
                speak(responseText)
            } catch (e: Exception) {
                val err = "Screen scan summarize nahi ho paaya: ${e.localizedMessage}"
                _uiState.update { it.copy(liveResponseText = err) }
                speak("Arre re, screen read karne me thoda error aa gaya.")
            }
        }
    }

    fun startVoiceListening(context: android.content.Context) {
        // Pause background service listening to prevent mic contention
        val pauseIntent = Intent(context, NovaBackgroundService::class.java).apply {
            action = "com.example.nova.ACTION_PAUSE_BACKGROUND_LISTENING"
        }
        try {
            context.startService(pauseIntent)
        } catch (e: Exception) {
            Log.e("NOVA_VOICE", "Failed to pause background listener: ${e.message}")
        }

        if (speechRecognizer == null) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: android.os.Bundle?) {
                        _uiState.update {
                            it.copy(
                                isListening = true,
                                liveTranscript = "Boliye, sun rahi hoon...",
                                statusText = "Listening..."
                            )
                        }
                    }

                    override fun onBeginningOfSpeech() {}

                    override fun onRmsChanged(rmsdB: Float) {}

                    override fun onBufferReceived(buffer: ByteArray?) {}

                    override fun onEndOfSpeech() {
                        _uiState.update { it.copy(isListening = false, statusText = "Processing...") }
                    }

                    override fun onError(error: Int) {
                        Log.e("NOVA_VOICE", "Error in main voice recognition: $error")
                        val errMsg = when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH -> "Mujhe kuch sunayi nahi diya. Kripya dobara boliye."
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Voice system busy hai. Ek baar aur try karein."
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Audio permission nahi hai."
                            else -> "Technical issue (Error $error). Dobara try karein."
                        }
                        _uiState.update { it.copy(isListening = false, liveTranscript = errMsg, statusText = "Ready") }
                        
                        // Tell background service to resume
                        val resumeIntent = Intent(context, NovaBackgroundService::class.java).apply {
                            action = "com.example.nova.ACTION_RESUME_BACKGROUND_LISTENING"
                        }
                        try {
                            context.startService(resumeIntent)
                        } catch (e: Exception) {}
                    }

                    override fun onResults(results: android.os.Bundle?) {
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val text = matches?.firstOrNull() ?: ""
                        if (text.isNotBlank()) {
                            handleIncomingVoiceQuery(text)
                        } else {
                            _uiState.update { it.copy(isListening = false, liveTranscript = "Kuch sunayi nahi diya.", statusText = "Ready") }
                        }
                        
                        // Tell background service to resume
                        val resumeIntent = Intent(context, NovaBackgroundService::class.java).apply {
                            action = "com.example.nova.ACTION_RESUME_BACKGROUND_LISTENING"
                        }
                        try {
                            context.startService(resumeIntent)
                        } catch (e: Exception) {}
                    }

                    override fun onPartialResults(partialResults: android.os.Bundle?) {
                        val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val text = matches?.firstOrNull() ?: ""
                        if (text.isNotBlank()) {
                            _uiState.update { it.copy(liveTranscript = text) }
                        }
                    }

                    override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
                })
            }
        }

        try {
            val recognizerIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            speechRecognizer?.startListening(recognizerIntent)
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    isListening = false,
                    liveTranscript = "Failed to start listening: ${e.message}",
                    statusText = "Error"
                )
            }
            // Tell background service to resume
            val resumeIntent = Intent(context, NovaBackgroundService::class.java).apply {
                action = "com.example.nova.ACTION_RESUME_BACKGROUND_LISTENING"
            }
            try {
                context.startService(resumeIntent)
            } catch (ex: Exception) {}
        }
    }

    fun handleIncomingVoiceQuery(query: String) {
        if (query.isBlank()) return
        _uiState.update { 
            it.copy(
                liveTranscript = query,
                isResponding = true,
                statusText = "Soch rahi hoon..."
            )
        }
        viewModelScopeLaunch {
            try {
                val accessibility = NovaAccessibilityService.getInstance()
                val screenContext = if (accessibility != null) {
                    val sText = accessibility.scanScreenText()
                    if (sText.startsWith("Screen elements currently unreadable") || sText.isEmpty()) {
                        ""
                    } else {
                        "\n\n[Active Screen Layout (Use coordinates 'input tap X Y' if user asks you to tap on any of these elements):\n$sText]"
                    }
                } else {
                    ""
                }
                val responseText = callGeminiApi(query + screenContext)
                val commands = extractOrInterpretCommands(query, responseText)
                _uiState.update {
                    it.copy(
                        liveResponseText = responseText,
                        isResponding = false,
                        statusText = "Taiyaar hoon!"
                    )
                }
                speak(responseText)
                if (commands.isNotEmpty()) {
                    executeCommandsSequential("voice_msg", commands)
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        liveResponseText = "Kuch connection error aa gaya bhaiya. Ek baar check karo.",
                        isResponding = false
                    )
                }
                speak("Network connection error aa raha hai.")
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        tts?.shutdown()
    }
}

// --- UI Activity ---
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // Ensure Nova can show over lockscreen and wake up the device
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                android.view.WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
        }

        enableEdgeToEdge()
        setContent {
            NovaTheme {
                NovaAppScreen()
            }
        }
    }
}

@Composable
fun NovaAppScreen() {
    val context = LocalContext.current
    val viewModel: NovaViewModel = viewModel()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        viewModel.checkPermissionsStatus(context)
    }

    // Initialize TTS and trigger system status check on launch
    LaunchedEffect(Unit) {
        viewModel.initTts(context)
        viewModel.checkStatus(context)
    }

    // Scroll to bottom when chat history changes
    LaunchedEffect(state.chatHistory.size) {
        if (state.chatHistory.isNotEmpty()) {
            listState.animateScrollToItem(state.chatHistory.size - 1)
        }
    }

    if (state.showSettingsDialog) {
        NovaSettingsDialog(
            state = state,
            viewModel = viewModel,
            onDismiss = { viewModel.toggleSettingsDialog(false) },
            onSaveSettings = { provider, model, geminiKey, deepseekKey, openrouterKey ->
                viewModel.saveApiSettings(provider, model, geminiKey, deepseekKey, openrouterKey)
            },
            onRequestPermission = { permStr ->
                viewModel.requestCustomPermission(context, permStr, permissionLauncher)
            },
            onRecheckStatus = { viewModel.checkStatus(context) }
        )
    }

    if (state.isVoiceOnlyMode) {
        // Futuristic Fullscreen Voice-to-Voice immersive dashboard
        NovaVoiceImmersiveScreen(
            state = state,
            onMicClick = {
                if (state.isListening) {
                    viewModel.setListening(false)
                } else {
                    viewModel.startVoiceListening(context)
                }
            },
            onScreenReadClick = {
                viewModel.scanAndReadScreen(context)
            },
            onToggleViewMode = {
                viewModel.toggleVoiceOnlyMode(false)
            },
            onSettingsClick = {
                viewModel.toggleSettingsDialog(true)
            },
            onToggleTorch = {
                viewModel.handleIncomingVoiceQuery("torch toggles")
            },
            onTakeScreenshot = {
                viewModel.handleIncomingVoiceQuery("screenshot")
            }
        )
    } else {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    // Futuristic dark blue and slate cosmic background gradient
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color(0xFF0F172A), // Slate 900
                                Color(0xFF020617), // Slate 950
                                Color(0xFF1E1B4B)  // Indigo 950
                            )
                        )
                    )
                },
            containerColor = Color.Transparent,
            topBar = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    NovaTopBar(
                        hasRoot = state.hasRootAccess,
                        isAccessibilityActive = state.isAccessibilityActive,
                        onRefresh = { viewModel.checkStatus(context) },
                        onClear = { viewModel.clearChat() },
                        onSettingsClick = { viewModel.toggleSettingsDialog(true) }
                    )
                }
            },
            bottomBar = {
                NovaBottomInputSection(
                    inputVal = state.inputQuery,
                    isListening = state.isListening,
                    isResponding = state.isResponding,
                    onInputChange = { viewModel.updateInput(it) },
                    onSend = { viewModel.sendMessage(it) },
                    onMicClick = {
                        val targetListening = !state.isListening
                        viewModel.setListening(targetListening)
                        if (targetListening) {
                            coroutineScope.launch {
                                delay(2500)
                                if (viewModel.uiState.value.isListening) {
                                    viewModel.setListening(false)
                                    viewModel.sendMessage("WiFi chalu karo")
                                }
                            }
                        }
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                // Live Status banner
                AnimatedVisibility(
                    visible = true,
                    enter = fadeIn() + slideInVertically(),
                    exit = fadeOut() + slideOutVertically()
                ) {
                    NovaStatusBanner(statusText = state.statusText)
                }

                // Voice mode switcher action card
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .clickable { viewModel.toggleVoiceOnlyMode(true) },
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF3B82F6).copy(alpha = 0.08f)),
                    border = BorderStroke(1.dp, Color(0xFF3B82F6).copy(alpha = 0.3f))
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.VolumeUp,
                                contentDescription = "Active Voice Sphere",
                                tint = Color(0xFF60A5FA),
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Switch to Immersive Voice Mode",
                                color = Color(0xFF93C5FD),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text("Maza Aayega ➔", color = Color(0xFF60A5FA), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // Message List
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(state.chatHistory, key = { it.id }) { message ->
                        ChatMessageRow(message = message)
                    }
                }
            }
        }
    }
}

@Composable
fun NovaTopBar(
    hasRoot: Boolean?,
    isAccessibilityActive: Boolean,
    onRefresh: () -> Unit,
    onClear: () -> Unit,
    onSettingsClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(Color(0xFF22C55E), CircleShape) // Green dot
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "NOVA AI",
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.SansSerif
                )
            }
            Text(
                text = "System Helper & Companion",
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 12.sp
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = onSettingsClick,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
                    .size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = "Settings & Permissions",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            // Root Status Badge
            IconButton(
                onClick = onRefresh,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
                    .size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Refresh Status",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            IconButton(
                onClick = onClear,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
                    .size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteSweep,
                    contentDescription = "Clear Chat",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
fun NovaStatusBanner(statusText: String) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color.White.copy(alpha = 0.04f)
        ),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.1f))
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.OfflineBolt,
                contentDescription = "Status",
                tint = Color(0xFFF59E0B),
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = statusText,
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        }
    }
}

@Composable
fun ChatMessageRow(message: ChatMessage) {
    val alignment = if (message.isUser) Alignment.End else Alignment.Start
    val containerColor = if (message.isUser) Color(0xFF3B82F6) else Color.White.copy(alpha = 0.07f)
    val textColor = if (message.isUser) Color.White else Color(0xFFE2E8F0)
    val shape = if (message.isUser) {
        RoundedCornerShape(topStart = 16.dp, topEnd = 4.dp, bottomEnd = 16.dp, bottomStart = 16.dp)
    } else {
        RoundedCornerShape(topStart = 4.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 16.dp)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = alignment
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = if (message.isUser) Arrangement.End else Arrangement.Start,
            modifier = Modifier.fillMaxWidth(0.85f)
        ) {
            if (!message.isUser) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                colors = listOf(Color(0xFF818CF8), Color(0xFFC084FC))
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Face,
                        contentDescription = "Nova",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
            }

            Column {
                Card(
                    shape = shape,
                    colors = CardDefaults.cardColors(containerColor = containerColor),
                    border = if (!message.isUser) BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)) else null
                ) {
                    Text(
                        text = message.text,
                        color = textColor,
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                        modifier = Modifier.padding(14.dp)
                    )
                }

                // If commands were executed, show status pills
                if (message.detectedCommands.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "🛠️ Auto Actions Detected:",
                        color = Color.White.copy(alpha = 0.5f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    FlowRow(
                        modifier = Modifier.padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        message.detectedCommands.forEach { cmd ->
                            val success = message.executedStatus[cmd]
                            val pillColor = when (success) {
                                true -> Color(0xFF22C55E).copy(alpha = 0.15f)
                                false -> Color(0xFFEF4444).copy(alpha = 0.15f)
                                null -> Color.White.copy(alpha = 0.08f)
                            }
                            val tintColor = when (success) {
                                true -> Color(0xFF4ADE80)
                                false -> Color(0xFFF87171)
                                null -> Color.White.copy(alpha = 0.6f)
                            }
                            val icon = when (success) {
                                true -> Icons.Default.CheckCircle
                                false -> Icons.Default.Cancel
                                null -> Icons.Default.HourglassEmpty
                            }

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(pillColor)
                                    .border(1.dp, tintColor.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = "Status",
                                        tint = tintColor,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = cmd,
                                        color = tintColor,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlowRow(
    modifier: Modifier = Modifier,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable () -> Unit
) {
    androidx.compose.foundation.layout.FlowRow(
        modifier = modifier,
        horizontalArrangement = horizontalArrangement,
        verticalArrangement = verticalArrangement
    ) {
        content()
    }
}

@Composable
fun NovaBottomInputSection(
    inputVal: String,
    isListening: Boolean,
    isResponding: Boolean,
    onInputChange: (String) -> Unit,
    onSend: (String) -> Unit,
    onMicClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Text Input Field
        TextField(
            value = inputVal,
            onValueChange = onInputChange,
            placeholder = {
                Text(
                    text = "Boliye ya type karein...",
                    color = Color.White.copy(alpha = 0.4f),
                    fontSize = 15.sp
                )
            },
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(24.dp))
                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(24.dp)),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.White.copy(alpha = 0.05f),
                unfocusedContainerColor = Color.White.copy(alpha = 0.05f),
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White
            ),
            singleLine = true,
            trailingIcon = {
                if (inputVal.isNotBlank() && !isResponding) {
                    IconButton(onClick = { onSend(inputVal) }) {
                        Icon(
                            imageVector = Icons.Default.Send,
                            contentDescription = "Send",
                            tint = Color(0xFF3B82F6)
                        )
                    }
                }
            }
        )

        Spacer(modifier = Modifier.width(10.dp))

        // Mic Button
        val micBg = if (isListening) Color(0xFFEF4444) else Color(0xFF3B82F6)
        val infiniteTransition = rememberInfiniteTransition()
        val scale by infiniteTransition.animateFloat(
            initialValue = 1f,
            targetValue = if (isListening) 1.2f else 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(1000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            )
        )

        Box(
            modifier = Modifier
                .size((50 * scale).dp)
                .clip(CircleShape)
                .background(micBg)
                .clickable { onMicClick() },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isListening) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                contentDescription = "Voice Input",
                tint = Color.White,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NovaSettingsDialog(
    state: NovaUiState,
    viewModel: NovaViewModel,
    onDismiss: () -> Unit,
    onSaveSettings: (provider: String, model: String, geminiKey: String, deepseekKey: String, openrouterKey: String) -> Unit,
    onRequestPermission: (String) -> Unit,
    onRecheckStatus: () -> Unit
) {
    var selectedProvider by remember { mutableStateOf(state.apiProvider) }
    var selectedModel by remember { mutableStateOf(state.apiModel) }
    
    var geminiKey by remember { mutableStateOf(state.geminiApiKey) }
    var deepseekKey by remember { mutableStateOf(state.deepseekApiKey) }
    var openrouterKey by remember { mutableStateOf(state.openrouterApiKey) }
    
    var verificationStatus by remember { mutableStateOf("") }
    var isVerifying by remember { mutableStateOf(false) }
    var hasVerifiedSuccessfully by remember { mutableStateOf(state.isApiVerified) }

    val context = LocalContext.current

    val geminiModels = listOf("gemini-2.5-flash", "gemini-1.5-flash", "gemini-2.5-pro", "gemini-1.5-pro")
    val deepseekModels = listOf("deepseek-chat", "deepseek-reasoner")
    val openrouterModels = listOf(
        "deepseek/deepseek-r1",
        "deepseek/deepseek-chat",
        "meta-llama/llama-3.3-70b-instruct",
        "google/gemini-2.5-flash",
        "qwen/qwen-2.5-72b-instruct"
    )

    val currentModels = when (selectedProvider) {
        "Gemini" -> geminiModels
        "DeepSeek" -> deepseekModels
        "OpenRouter" -> openrouterModels
        else -> emptyList()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(16.dp),
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF0F172A),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Settings & Permissions",
                            color = Color.White,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "NOVA AI control panel",
                            color = Color.White.copy(alpha = 0.6f),
                            fontSize = 13.sp
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.08f))
                            .size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close settings",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Scrollable Content
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                ) {
                    // API Provider Setup
                    Text(
                        text = "SELECT API PROVIDER",
                        color = Color(0xFF3B82F6),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("Gemini", "DeepSeek", "OpenRouter").forEach { provider ->
                            val isSelected = selectedProvider == provider
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (isSelected) Color(0xFF3B82F6) else Color.White.copy(alpha = 0.05f))
                                    .clickable {
                                        selectedProvider = provider
                                        selectedModel = when (provider) {
                                            "Gemini" -> "gemini-2.5-flash"
                                            "DeepSeek" -> "deepseek-chat"
                                            "OpenRouter" -> "deepseek/deepseek-r1"
                                            else -> ""
                                        }
                                        hasVerifiedSuccessfully = false
                                        verificationStatus = ""
                                    }
                                    .padding(vertical = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = provider,
                                    color = if (isSelected) Color.White else Color.White.copy(alpha = 0.6f),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "SELECT MODEL",
                        color = Color(0xFF3B82F6),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.03f))
                            .border(1.dp, Color.White.copy(alpha = 0.08f))
                            .padding(8.dp)
                    ) {
                        currentModels.forEach { model ->
                            val isSelected = selectedModel == model
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isSelected) Color.White.copy(alpha = 0.08f) else Color.Transparent)
                                    .clickable {
                                        selectedModel = model
                                        hasVerifiedSuccessfully = false
                                        verificationStatus = ""
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = model,
                                    color = if (isSelected) Color.White else Color.White.copy(alpha = 0.6f),
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    fontSize = 14.sp
                                )
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Selected",
                                        tint = Color(0xFF3B82F6),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "$selectedProvider API KEY",
                        color = Color(0xFF3B82F6),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    
                    val currentKey = when (selectedProvider) {
                        "Gemini" -> geminiKey
                        "DeepSeek" -> deepseekKey
                        "OpenRouter" -> openrouterKey
                        else -> ""
                    }
                    
                    var keyVisible by remember { mutableStateOf(false) }
                    
                    TextField(
                        value = currentKey,
                        onValueChange = { newValue ->
                            hasVerifiedSuccessfully = false
                            verificationStatus = ""
                            when (selectedProvider) {
                                "Gemini" -> geminiKey = newValue
                                "DeepSeek" -> deepseekKey = newValue
                                "OpenRouter" -> openrouterKey = newValue
                            }
                        },
                        placeholder = {
                            Text(
                                text = "Enter $selectedProvider API Key...",
                                color = Color.White.copy(alpha = 0.3f),
                                fontSize = 14.sp
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp)),
                        singleLine = true,
                        visualTransformation = if (keyVisible) androidx.compose.ui.text.input.VisualTransformation.None else androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.White.copy(alpha = 0.05f),
                            unfocusedContainerColor = Color.White.copy(alpha = 0.05f),
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        ),
                        trailingIcon = {
                            IconButton(onClick = { keyVisible = !keyVisible }) {
                                Icon(
                                    imageVector = if (keyVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = "Toggle Visibility",
                                    tint = Color.White.copy(alpha = 0.6f)
                                )
                            }
                        }
                    )

                    Spacer(modifier = Modifier.height(16.dp))
                    
                    if (verificationStatus.isNotBlank()) {
                        val isError = !hasVerifiedSuccessfully
                        Text(
                            text = verificationStatus,
                            color = if (isError) Color(0xFFF43F5E) else Color(0xFF10B981),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                    
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = {
                                isVerifying = true
                                verificationStatus = "API key check kar rahi hoon... 🔍"
                                val keyToVerify = when (selectedProvider) {
                                    "Gemini" -> geminiKey
                                    "DeepSeek" -> deepseekKey
                                    "OpenRouter" -> openrouterKey
                                    else -> ""
                                }
                                viewModel.verifySelectedApi(selectedProvider, selectedModel, keyToVerify) { success, msg ->
                                    isVerifying = false
                                    hasVerifiedSuccessfully = success
                                    verificationStatus = msg
                                }
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (hasVerifiedSuccessfully) Color(0xFF10B981) else Color(0xFF4F46E5)
                            ),
                            shape = RoundedCornerShape(12.dp),
                            enabled = !isVerifying && currentKey.isNotBlank()
                        ) {
                            if (isVerifying) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = Color.White,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Checking...", color = Color.White)
                            } else {
                                Text(
                                    text = if (hasVerifiedSuccessfully) "Verified ✅" else "Verify API Key",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        
                        Button(
                            onClick = {
                                onSaveSettings(selectedProvider, selectedModel, geminiKey.trim(), deepseekKey.trim(), openrouterKey.trim())
                                Toast.makeText(context, "Settings saved successfully! 🎉", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF3B82F6),
                                disabledContainerColor = Color.White.copy(alpha = 0.08f)
                            ),
                            shape = RoundedCornerShape(12.dp),
                            enabled = hasVerifiedSuccessfully
                        ) {
                            Text(
                                text = "Save Settings",
                                color = if (hasVerifiedSuccessfully) Color.White else Color.White.copy(alpha = 0.3f),
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    // System Capabilities Section
                    Text(
                        text = "SYSTEM ENGINE CONTROLS",
                        color = Color(0xFF3B82F6),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.03f)),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            // Root Access Row
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Root Access Status",
                                        color = Color.White,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Required for raw system commands execution like wifi toggle, torch control, screenshots.",
                                        color = Color.White.copy(alpha = 0.6f),
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                val rootText = when (state.hasRootAccess) {
                                    true -> "Rooted 🟢"
                                    false -> "Non-Rooted 🔴"
                                    else -> "Checking... 🟡"
                                }
                                val rootColor = when (state.hasRootAccess) {
                                    true -> Color(0xFF22C55E)
                                    false -> Color(0xFFEF4444)
                                    else -> Color(0xFFEAB308)
                                }
                                Text(
                                    text = rootText,
                                    color = rootColor,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))
                            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
                            Spacer(modifier = Modifier.height(12.dp))

                            // Accessibility Service Row
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Accessibility Service",
                                        color = Color.White,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Required for executing taps, swipes, clicks, navigation events (Home, Back, Recents).",
                                        color = Color.White.copy(alpha = 0.6f),
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = if (state.isAccessibilityActive) "Active 🟢" else "Inactive 🔴",
                                        color = if (state.isAccessibilityActive) Color(0xFF22C55E) else Color(0xFFEF4444),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    if (!state.isAccessibilityActive) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        TextButton(
                                            onClick = {
                                                try {
                                                    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                                    context.startActivity(intent)
                                                } catch (e: Exception) {
                                                    Toast.makeText(context, "Cannot open accessibility settings", Toast.LENGTH_SHORT).show()
                                                }
                                            },
                                            colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF3B82F6)),
                                            contentPadding = PaddingValues(0.dp)
                                        ) {
                                            Text("Enable ➔", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))
                            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
                            Spacer(modifier = Modifier.height(12.dp))

                            // Background Auto Listener (Hey Nova) Row
                            var bgListenerEnabled by remember {
                                mutableStateOf(context.getSharedPreferences("nova_settings", android.content.Context.MODE_PRIVATE).getBoolean("bg_listener_enabled", true))
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Background Auto Listener",
                                        color = Color.White,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Continuous wake-word detection for 'HEY NOVA' in the background.",
                                        color = Color.White.copy(alpha = 0.6f),
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Switch(
                                    checked = bgListenerEnabled,
                                    onCheckedChange = { checked ->
                                        context.getSharedPreferences("nova_settings", android.content.Context.MODE_PRIVATE)
                                            .edit()
                                            .putBoolean("bg_listener_enabled", checked)
                                            .apply()
                                        bgListenerEnabled = checked
                                        
                                        val serviceIntent = Intent(context, NovaBackgroundService::class.java).apply {
                                            action = if (checked) "com.example.nova.ACTION_START_BG_LISTENING" else "com.example.nova.ACTION_STOP_BG_LISTENING"
                                        }
                                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                                            context.startForegroundService(serviceIntent)
                                        } else {
                                            context.startService(serviceIntent)
                                        }
                                        Toast.makeText(context, if (checked) "Background Auto Listener enabled! 🎙️" else "Background Auto Listener disabled.", Toast.LENGTH_SHORT).show()
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color(0xFFF43F5E),
                                        checkedTrackColor = Color(0xFFF43F5E).copy(alpha = 0.5f),
                                        uncheckedThumbColor = Color.White.copy(alpha = 0.6f),
                                        uncheckedTrackColor = Color.White.copy(alpha = 0.12f)
                                    )
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))
                            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
                            Spacer(modifier = Modifier.height(12.dp))

                            // Re-Check Button
                            Button(
                                onClick = onRecheckStatus,
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.08f)),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Sync,
                                    contentDescription = "Recheck Status",
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Re-Check Services", color = Color.White, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    // Permissions Manager List Section
                    Text(
                        text = "ANDROID RUNTIME PERMISSIONS",
                        color = Color(0xFF3B82F6),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.03f)),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            if (state.permissionsList.isEmpty()) {
                                Text(
                                    text = "Loading permissions list...",
                                    color = Color.White.copy(alpha = 0.6f),
                                    fontSize = 14.sp
                                )
                            } else {
                                state.permissionsList.forEachIndexed { index, perm ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = perm.title,
                                                color = Color.White,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = perm.description,
                                                color = Color.White.copy(alpha = 0.6f),
                                                fontSize = 12.sp,
                                                lineHeight = 16.sp
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(12.dp))
                                        if (perm.isGranted) {
                                            Text(
                                                text = "Granted 🟢",
                                                color = Color(0xFF22C55E),
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        } else {
                                            Button(
                                                onClick = { onRequestPermission(perm.permissionString) },
                                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3B82F6).copy(alpha = 0.15f)),
                                                border = BorderStroke(1.dp, Color(0xFF3B82F6)),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                                shape = RoundedCornerShape(8.dp)
                                            ) {
                                                Text("Grant", color = Color(0xFF60A5FA), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }

                                    if (index < state.permissionsList.lastIndex) {
                                        Spacer(modifier = Modifier.height(12.dp))
                                        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
                                        Spacer(modifier = Modifier.height(12.dp))
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(20.dp))
                }
            }
        }
    }
}

@Composable
fun NovaVoiceImmersiveScreen(
    state: NovaUiState,
    onMicClick: () -> Unit,
    onScreenReadClick: () -> Unit,
    onToggleViewMode: () -> Unit,
    onSettingsClick: () -> Unit,
    onToggleTorch: () -> Unit,
    onTakeScreenshot: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "voice_wave_imm")
    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 2f * Math.PI.toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(2000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )

    val breathingScale by infiniteTransition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breath_scale"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Top Info & Switch Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .background(Color(0xFF22C55E), CircleShape)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "NOVA VOICE CORE",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                }
                Text(
                    text = if (state.isBackgroundServiceRunning) "24/7 Always-On Active 🟢" else "Background Service inactive 🔴",
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 12.sp
                )
            }

            Row {
                IconButton(
                    onClick = onSettingsClick,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.08f))
                        .size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = "Settings",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                IconButton(
                    onClick = onToggleViewMode,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.08f))
                        .size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Chat,
                        contentDescription = "Chat view",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // Center Voice Sphere
        Box(
            modifier = Modifier
                .size(240.dp)
                .align(Alignment.CenterHorizontally),
            contentAlignment = Alignment.Center
        ) {
            // Pulse circle 1
            Box(
                modifier = Modifier
                    .size(210.dp * breathingScale)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF3B82F6).copy(alpha = 0.15f),
                                Color.Transparent
                            )
                        )
                    )
            )

            // Pulse circle 2
            Box(
                modifier = Modifier
                    .size(160.dp * (breathingScale * 0.9f))
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                Color(0xFFA78BFA).copy(alpha = 0.2f),
                                Color.Transparent
                            )
                        )
                    )
            )

            // Interactive central sphere
            Box(
                modifier = Modifier
                    .size(110.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color(0xFF2563EB),
                                Color(0xFF8B5CF6),
                                Color(0xFFEC4899)
                            )
                        )
                    )
                    .clickable { onMicClick() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (state.isListening) Icons.Default.MicOff else Icons.Default.Mic,
                    contentDescription = "Trigger Mic",
                    tint = Color.White,
                    modifier = Modifier.size(42.dp)
                )
            }
        }

        // Pulse wave lines
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(110.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val width = size.width
                val height = size.height
                val midY = height / 2
                val points = mutableListOf<Offset>()

                val amp = if (state.isListening) 40f else if (state.isResponding) 60f else 12f
                val freq = if (state.isResponding) 0.035f else 0.015f

                for (x in 0..width.toInt() step 5) {
                    val y = midY + amp * kotlin.math.sin(x * freq + wavePhase)
                    points.add(Offset(x.toFloat(), y))
                }

                for (i in 0 until points.size - 1) {
                    drawLine(
                        color = Color(0xFF60A5FA).copy(alpha = 0.5f),
                        start = points[i],
                        end = points[i + 1],
                        strokeWidth = 4.dp.toPx()
                    )
                }

                for (i in 0 until points.size - 1) {
                    drawLine(
                        color = Color(0xFFA78BFA),
                        start = points[i],
                        end = points[i + 1],
                        strokeWidth = 2.dp.toPx()
                    )
                }
            }
        }

        // Live transcription & Subtitles box
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 140.dp, max = 220.dp),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.04f)),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // User input text
                Text(
                    text = "Aapne bola:",
                    color = Color(0xFF60A5FA),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = state.liveTranscript.ifEmpty { "Sunkar dhyan dene ke liye mic par click karein..." },
                    color = Color.White,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
                )

                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.06f)))

                // Nova response text
                Text(
                    text = "Nova replied:",
                    color = Color(0xFFF472B6),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 10.dp)
                )
                Text(
                    text = state.liveResponseText,
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // System Control Action Chips Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onScreenReadClick,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3B82F6).copy(alpha = 0.12f)),
                border = BorderStroke(1.dp, Color(0xFF3B82F6)),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Visibility,
                    contentDescription = "Read Screen",
                    tint = Color(0xFF60A5FA),
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("👁️ Screen Read", color = Color(0xFF93C5FD), fontSize = 12.sp)
            }

            Button(
                onClick = onToggleTorch,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B).copy(alpha = 0.12f)),
                border = BorderStroke(1.dp, Color(0xFFF59E0B)),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Lightbulb,
                    contentDescription = "Torch Toggle",
                    tint = Color(0xFFFBBF24),
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("🔦 Torch", color = Color(0xFFFDE68A), fontSize = 12.sp)
            }

            Button(
                onClick = onTakeScreenshot,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981).copy(alpha = 0.12f)),
                border = BorderStroke(1.dp, Color(0xFF10B981)),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Share,
                    contentDescription = "Take Screenshot",
                    tint = Color(0xFF34D399),
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("📸 Screenshot", color = Color(0xFFA7F3D0), fontSize = 12.sp)
            }
        }
    }
}
