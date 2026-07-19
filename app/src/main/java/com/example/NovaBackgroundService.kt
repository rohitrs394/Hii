package com.example

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import android.widget.Toast
import java.util.Locale

class NovaBackgroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false

    companion object {
        const val CHANNEL_ID = "nova_background_service_channel"
        const val NOTIFICATION_ID = 9001
        
        const val ACTION_START = "com.example.nova.ACTION_START"
        const val ACTION_STOP = "com.example.nova.ACTION_STOP"
        const val ACTION_TRIGGER_VOICE = "com.example.nova.ACTION_TRIGGER_VOICE"
        const val ACTION_SCREEN_SCAN = "com.example.nova.ACTION_SCREEN_SCAN"

        private var isServiceRunning = false
        fun isRunning(): Boolean = isServiceRunning
    }

    override fun onCreate() {
        super.onCreate()
        Log.d("NOVA_SERVICE", "Service onCreate")

        val hasMicPermission = androidx.core.content.ContextCompat.checkSelfPermission(
            this,
            android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

        if (!hasMicPermission) {
            Log.e("NOVA_SERVICE", "Microphone permission not granted in Service onCreate. Stopping service.")
            stopSelf()
            return
        }

        acquireWakeLock()
        createNotificationChannel()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                buildNotification("Nova background service is active!"),
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, buildNotification("Nova background service is active!"))
        }

        isServiceRunning = true

        val prefs = getSharedPreferences("nova_settings", Context.MODE_PRIVATE)
        val bgListenerEnabled = prefs.getBoolean("bg_listener_enabled", true)
        if (bgListenerEnabled) {
            initSpeechRecognizer()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d("NOVA_SERVICE", "Service onStartCommand: ${intent?.action}")
        when (intent?.action) {
            ACTION_START, "com.example.nova.ACTION_START_BG_LISTENING" -> {
                val prefs = getSharedPreferences("nova_settings", Context.MODE_PRIVATE)
                prefs.edit().putBoolean("bg_listener_enabled", true).apply()
                if (speechRecognizer == null) {
                    initSpeechRecognizer()
                } else {
                    startContinuousListening()
                }
            }
            ACTION_STOP -> {
                stopSelf()
            }
            "com.example.nova.ACTION_STOP_BG_LISTENING" -> {
                val prefs = getSharedPreferences("nova_settings", Context.MODE_PRIVATE)
                prefs.edit().putBoolean("bg_listener_enabled", false).apply()
                isListening = false
                try {
                    speechRecognizer?.stopListening()
                } catch (e: Exception) {}
            }
            ACTION_TRIGGER_VOICE -> {
                sendLocalBroadcast("TRIGGER_VOICE_MODE")
            }
            ACTION_SCREEN_SCAN -> {
                sendLocalBroadcast("TRIGGER_SCREEN_SCAN")
            }
        }
        return START_STICKY
    }

    private fun acquireWakeLock() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Nova::BackgroundWakeLock").apply {
            acquire()
        }
        Log.d("NOVA_SERVICE", "WakeLock acquired")
    }

    private fun releaseWakeLock() {
        wakeLock?.let {
            if (it.isHeld) {
                it.release()
            }
        }
        wakeLock = null
        Log.d("NOVA_SERVICE", "WakeLock released")
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Nova Background Engine",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Nova persistent engine for continuous listening, wake-word activation and screen actions"
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val mainIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val mainPendingIntent = PendingIntent.getActivity(
            this, 0, mainIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val voiceIntent = Intent(this, NovaBackgroundService::class.java).apply { action = ACTION_TRIGGER_VOICE }
        val voicePendingIntent = PendingIntent.getService(this, 1, voiceIntent, PendingIntent.FLAG_IMMUTABLE)

        val scanIntent = Intent(this, NovaBackgroundService::class.java).apply { action = ACTION_SCREEN_SCAN }
        val scanPendingIntent = PendingIntent.getService(this, 2, scanIntent, PendingIntent.FLAG_IMMUTABLE)

        val stopIntent = Intent(this, NovaBackgroundService::class.java).apply { action = ACTION_STOP }
        val stopPendingIntent = PendingIntent.getService(this, 3, stopIntent, PendingIntent.FLAG_IMMUTABLE)

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        return builder
            .setContentTitle("Nova AI System Core Active")
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(mainPendingIntent)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(android.R.drawable.ic_btn_speak_now, "Talk", voicePendingIntent)
            .addAction(android.R.drawable.ic_menu_search, "Scan Screen", scanPendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop Service", stopPendingIntent)
            .build()
    }

    private fun initSpeechRecognizer() {
        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: android.os.Bundle?) {
                        Log.d("NOVA_SPEECH", "Ready for speech")
                    }

                    override fun onBeginningOfSpeech() {
                        Log.d("NOVA_SPEECH", "Speech started")
                    }

                    override fun onRmsChanged(rmsdB: Float) {}

                    override fun onBufferReceived(buffer: ByteArray?) {}

                    override fun onEndOfSpeech() {
                        Log.d("NOVA_SPEECH", "Speech ended")
                    }

                    override fun onError(error: Int) {
                        Log.d("NOVA_SPEECH", "Speech recognizer error: $error")
                        if (isListening) {
                            val delay = when (error) {
                                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 2500L
                                SpeechRecognizer.ERROR_AUDIO -> 3000L
                                SpeechRecognizer.ERROR_CLIENT -> 4000L
                                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> 5000L
                                else -> 1000L
                            }
                            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                                if (isListening) {
                                    startListeningLoop()
                                }
                            }, delay)
                        }
                    }

                    override fun onResults(results: android.os.Bundle?) {
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        Log.d("NOVA_SPEECH", "Speech results matches: $matches")
                        matches?.forEach { match ->
                            val text = match.lowercase(Locale.getDefault())
                            if (text.contains("hey nova") || text.contains("wake up") || text.contains("nova")) {
                                Log.d("NOVA_SPEECH", "Wake-word triggered!")
                                triggerWakeWordAction()
                                return
                            }
                        }
                        if (isListening) {
                            startListeningLoop()
                        }
                    }

                    override fun onPartialResults(partialResults: android.os.Bundle?) {
                        val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        matches?.forEach { match ->
                            val text = match.lowercase(Locale.getDefault())
                            if (text.contains("hey nova") || text.contains("wake up") || text.contains("nova")) {
                                Log.d("NOVA_SPEECH", "Partial wake-word triggered!")
                                triggerWakeWordAction()
                                return
                            }
                        }
                    }

                    override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
                })
            }
            startContinuousListening()
        } else {
            Log.e("NOVA_SPEECH", "Speech recognition not available on this device")
        }
    }

    private fun startContinuousListening() {
        isListening = true
        startListeningLoop()
    }

    private fun startListeningLoop() {
        try {
            val recognizerIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            speechRecognizer?.startListening(recognizerIntent)
        } catch (e: Exception) {
            Log.e("NOVA_SPEECH", "Failed to start listening: ${e.message}")
        }
    }

    private fun triggerWakeWordAction() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("WOKE_UP", true)
        }
        startActivity(intent)
    }

    private fun sendLocalBroadcast(actionStr: String) {
        val intent = Intent("com.example.nova.LOCAL_BROADCAST").apply {
            putExtra("ACTION", actionStr)
        }
        sendBroadcast(intent)
    }

    override fun onDestroy() {
        isServiceRunning = false
        isListening = false
        try {
            speechRecognizer?.destroy()
        } catch (e: Exception) {
            // Ignored
        }
        releaseWakeLock()
        Log.d("NOVA_SERVICE", "Service onDestroy")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
