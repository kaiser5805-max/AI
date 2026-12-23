package com.babygpt.voice

import android.Manifest
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.app.AlertDialog
import android.os.Build
import android.os.Bundle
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
            fun stopListening() { runOnUiThread { stopListeningService() } }
        }, "JarvisNative")
        web.webViewClient = object : android.webkit.WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: android.webkit.WebResourceRequest) =
                assetLoader.shouldInterceptRequest(request.url)

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                if (url == "https://appassets.androidplatform.net/assets/index.html") {
                    view.postDelayed({ view.evaluateJavascript("window.jarvisStartFromNative?.()", null) }, 250)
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
        if (stopReceiverRegistered) unregisterReceiver(listeningStoppedReceiver)
        web.destroy()
        super.onDestroy()
    }
}
