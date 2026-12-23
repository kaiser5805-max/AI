package com.babygpt.voice

import android.Manifest
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.app.AlertDialog
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONObject
import java.util.Locale
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewAssetLoader

class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private var pendingRequest: PermissionRequest? = null
    private var stopReceiverRegistered = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var nativeListening = false
    private var nativeSpeaking = false
    private var nativeEnabled = false
    private var ttsReady = false
    private var pendingSpeechText: String? = null
    private val listeningStoppedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            if (::web.isInitialized) web.evaluateJavascript("window.jarvisStopFromNative?.()", null)
        }
    }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) DailyCheckInReceiver.schedule(this)
        }

    private val listeningNotificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* foreground service remains active if denied */ }

    private val audioPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val request = pendingRequest
            if (granted) {
                startListeningService()
                request?.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                requestListeningNotificationPermission()
                if (request == null) startNativeRecognition()
            } else request?.deny()
            pendingRequest = null
        }

    private val assetLoader by lazy {
        WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
    }

    private fun startListeningService() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        ContextCompat.startForegroundService(this, Intent(this, ListeningService::class.java))
    }

    private fun requestListeningNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            listeningNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun stopListeningService() {
        stopService(Intent(this, ListeningService::class.java))
    }

    private fun ensureNativeAudioPermission() {
        nativeEnabled = true
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startListeningService()
            startNativeRecognition()
        } else {
            pendingRequest = null
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun initializeTextToSpeech() {
        if (textToSpeech != null) return
        textToSpeech = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (status != TextToSpeech.SUCCESS) {
                pendingSpeechText = null
                nativeSpeaking = false
                web.evaluateJavascript("window.jarvisOnNativeError?.('휴대폰의 한국어 음성 엔진을 시작하지 못했습니다.')", null)
                if (nativeEnabled) mainHandler.postDelayed({ startNativeRecognition() }, 700)
                return@TextToSpeech
            }
            if (ttsReady) {
                val languageStatus = textToSpeech?.setLanguage(Locale.KOREAN) ?: TextToSpeech.LANG_NOT_SUPPORTED
                if (languageStatus == TextToSpeech.LANG_MISSING_DATA || languageStatus == TextToSpeech.LANG_NOT_SUPPORTED) {
                    ttsReady = false
                    web.evaluateJavascript("window.jarvisOnNativeError?.('한국어 음성 엔진이 준비되지 않았습니다. 휴대폰의 TTS 음성 데이터를 확인해 주세요.')", null)
                    nativeSpeaking = false
                    if (nativeEnabled) mainHandler.postDelayed({ startNativeRecognition() }, 500)
                    return@TextToSpeech
                }
                // A lower pitch and measured rate give a warm, masculine mid-low Korean delivery.
                textToSpeech?.setPitch(0.78f)
                textToSpeech?.setSpeechRate(0.92f)
                textToSpeech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        runOnUiThread { web.evaluateJavascript("window.jarvisOnTtsStarted?.()", null) }
                    }
                    override fun onDone(utteranceId: String?) {
                        runOnUiThread {
                            web.evaluateJavascript("window.jarvisOnTtsFinished?.()", null)
                            nativeSpeaking = false
                            if (nativeEnabled && !isFinishing) mainHandler.postDelayed({ startNativeRecognition() }, 250)
                        }
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        runOnUiThread {
                            nativeSpeaking = false
                            web.evaluateJavascript("window.jarvisOnNativeError?.('음성 재생에 실패했어요. 한국어 TTS 음성 데이터를 확인해 주세요.')", null)
                            if (nativeEnabled && !isFinishing) mainHandler.postDelayed({ startNativeRecognition() }, 500)
                        }
                    }
                })
                val queued = pendingSpeechText
                pendingSpeechText = null
                if (!queued.isNullOrBlank()) mainHandler.post { speakText(queued) }
            }
        }
    }

    private fun speakText(text: String) {
        val safeText = text.trim().take(1800)
        if (safeText.isEmpty()) {
            startNativeRecognition()
            return
        }
        nativeSpeaking = true
        nativeListening = false
        try { speechRecognizer?.cancel() } catch (_: Exception) {}
        if (!ttsReady) {
            pendingSpeechText = safeText
            initializeTextToSpeech()
            return
        }
        val utteranceId = "junho-${System.currentTimeMillis()}"
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
            putFloat(TextToSpeech.Engine.KEY_PARAM_PAN, 0.0f)
        }
        val result = textToSpeech?.speak(safeText, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
        if (result == TextToSpeech.ERROR) {
            nativeSpeaking = false
            web.evaluateJavascript("window.jarvisOnNativeError?.('한국어 음성 출력에 실패했습니다.')", null)
            if (nativeEnabled) mainHandler.postDelayed({ startNativeRecognition() }, 500)
        }
    }

    private fun startNativeRecognition() {
        if (!nativeEnabled || isFinishing || isDestroyed || nativeListening || nativeSpeaking) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            web.evaluateJavascript("window.jarvisOnNativeError?.('이 기기에서 음성 인식 서비스를 사용할 수 없습니다.')", null)
            return
        }
        try {
            if (speechRecognizer == null) {
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).also { recognizer ->
                    recognizer.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {
                            web.evaluateJavascript("window.jarvisOnNativeListening?.()", null)
                        }
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onError(error: Int) {
                            nativeListening = false
                            if (nativeEnabled && error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                                mainHandler.postDelayed({ startNativeRecognition() }, if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1100 else 650)
                            }
                        }
                        override fun onResults(results: Bundle?) {
                            nativeListening = false
                            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                            if (text.isNotBlank() && nativeEnabled) {
                                web.evaluateJavascript("window.jarvisOnSpeech(${JSONObject.quote(text)})", null)
                            } else if (nativeEnabled) {
                                mainHandler.postDelayed({ startNativeRecognition() }, 250)
                            }
                        }
                        override fun onPartialResults(partialResults: Bundle?) {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                }
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ko-KR")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            }
            nativeListening = true
            speechRecognizer?.startListening(intent)
        } catch (error: Exception) {
            nativeListening = false
            web.evaluateJavascript("window.jarvisOnNativeError?.(${JSONObject.quote(error.message ?: "음성 인식 시작 실패")})", null)
            mainHandler.postDelayed({ startNativeRecognition() }, 1500)
        }
    }

    private fun stopNativeRecognition() {
        nativeEnabled = false
        nativeSpeaking = false
        pendingSpeechText = null
        nativeListening = false
        mainHandler.removeCallbacksAndMessages(null)
        try { speechRecognizer?.cancel() } catch (_: Exception) {}
        try { speechRecognizer?.destroy() } catch (_: Exception) {}
        speechRecognizer = null
    }

    @Suppress("DEPRECATION")
    private fun enterImmersiveMode() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enterImmersiveMode()
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.mediaPlaybackRequiresUserGesture = false
        web.settings.allowFileAccess = false
        web.addJavascriptInterface(object {
            @JavascriptInterface
            fun startListening() { runOnUiThread { ensureNativeAudioPermission() } }
            @JavascriptInterface
            fun stopListening() { runOnUiThread { try { textToSpeech?.stop() } catch (_: Exception) {}; stopNativeRecognition(); stopListeningService() } }
            @JavascriptInterface
            fun speak(text: String) { runOnUiThread { speakText(text) } }
        }, "JarvisNative")
        web.webViewClient = object : android.webkit.WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: android.webkit.WebResourceRequest) =
                assetLoader.shouldInterceptRequest(request.url)

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                if (url == "https://appassets.androidplatform.net/assets/index.html") {
                    initializeTextToSpeech()
                    view.postDelayed({ view.evaluateJavascript("window.jarvisStartFromNative?.()", null) }, 350)
                }
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    val audioRequested = request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                    if (!audioRequested) {
                        request.deny()
                    } else if (ContextCompat.checkSelfPermission(
                            this@MainActivity, Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED) {
                        startListeningService()
                        request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                        requestListeningNotificationPermission()
                    } else {
                        pendingRequest?.deny()
                        pendingRequest = request
                        audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest) {
                if (pendingRequest == request) pendingRequest = null
            }
        }
        setContentView(web)
        ContextCompat.registerReceiver(this, listeningStoppedReceiver, IntentFilter(StopListeningReceiver.ACTION_STOPPED), ContextCompat.RECEIVER_NOT_EXPORTED)
        stopReceiverRegistered = true
        DailyCheckInReceiver.cancel(this)
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html")
    }

    private fun offerDailyCheckIn() {
        val prefs = getSharedPreferences("jarvis_preferences", MODE_PRIVATE)
        if (prefs.getBoolean("daily_checkin_prompted", false)) return
        prefs.edit().putBoolean("daily_checkin_prompted", true).apply()
        showDailyCheckInSettings(firstRun = true)
    }

    private fun showDailyCheckInSettings(firstRun: Boolean = false) {
        val prefs = getSharedPreferences("jarvis_preferences", MODE_PRIVATE)
        val enabled = prefs.getBoolean("daily_checkin_enabled", false)
        val builder = AlertDialog.Builder(this)
            .setTitle("자비스의 일상 체크인")
            .setMessage(if (enabled) "매일 오전 10시에 안부 알림을 보내고 있어요. 알림을 누르면 앱이 열리고, 구체를 눌러 대화를 시작할 수 있어요." else "하루 한 번 오전 10시에 가벼운 안부 알림을 받을까요? 알림을 누르면 앱이 열려 바로 대화를 시작할 수 있어요.")
        if (enabled) {
            builder.setPositiveButton("알림 끄기") { _, _ -> DailyCheckInReceiver.cancel(this) }
        } else {
            builder.setPositiveButton("알림 받기") { _, _ ->
                if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else DailyCheckInReceiver.schedule(this)
            }
        }
        builder.setNegativeButton(if (firstRun) "나중에" else "닫기", null).show()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersiveMode()
    }

    override fun onDestroy() {
        pendingRequest?.deny()
        pendingRequest = null
        stopNativeRecognition()
        try { textToSpeech?.stop(); textToSpeech?.shutdown() } catch (_: Exception) {}
        textToSpeech = null
        if (stopReceiverRegistered) unregisterReceiver(listeningStoppedReceiver)
        web.destroy()
        super.onDestroy()
    }
}
