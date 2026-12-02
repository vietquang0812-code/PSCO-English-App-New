package com.psco.casestudybuddy

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var ttsService: TtsForegroundService? = null
    private var serviceBound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as TtsForegroundService.LocalBinder
            ttsService = binder.getService().apply {
                onUtteranceDone = { uttId ->
                    runOnUiThread {
                        webView.evaluateJavascript("window.onAndroidTtsDone && window.onAndroidTtsDone('$uttId');", null)
                    }
                }
                onTtsReady = {
                    runOnUiThread {
                        webView.evaluateJavascript("window.refreshAndroidVoices && window.refreshAndroidVoices();", null)
                    }
                }
                onMediaAction = { action ->
                    runOnUiThread {
                        when (action) {
                            "play" -> webView.evaluateJavascript("window.resumeCurrentPlayback && window.resumeCurrentPlayback();", null)
                            "pause" -> webView.evaluateJavascript("window.pauseCurrentPlayback && window.pauseCurrentPlayback();", null)
                            "toggle" -> webView.evaluateJavascript("window.togglePauseResume && window.togglePauseResume();", null)
                            "next" -> webView.evaluateJavascript("window.androidMediaNext && window.androidMediaNext();", null)
                            "prev" -> webView.evaluateJavascript("window.androidMediaPrev && window.androidMediaPrev();", null)
                            "stop" -> webView.evaluateJavascript("window.stopAllAudio && window.stopAllAudio();", null)
                        }
                    }
                }
            }
            serviceBound = true
            webView.evaluateJavascript("window.refreshAndroidVoices && window.refreshAndroidVoices();", null)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceBound = false
            ttsService = null
        }
    }

    inner class AndroidBridge {
        @JavascriptInterface
        fun speak(utteranceId: String, text: String, lang: String, rate: Float, pitch: Float, voiceName: String) {
            ttsService?.speak(utteranceId, text, lang, rate, pitch, voiceName)
        }

        @JavascriptInterface
        fun sleep(sleepId: String, ms: Long) {
            ttsService?.scheduleSleep(sleepId, ms)
        }

        @JavascriptInterface
        fun getVoicesJson(): String {
            return ttsService?.getVoicesJson() ?: "[]"
        }

        @JavascriptInterface
        fun stop() {
            ttsService?.stopSpeaking()
        }

        @JavascriptInterface
        fun updateMediaState(title: String, isPlaying: Boolean) {
            ttsService?.updateMediaState(title, isPlaying)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        val serviceIntent = Intent(this, TtsForegroundService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
        bindService(serviceIntent, connection, Context.BIND_AUTO_CREATE)

        webView = WebView(this)
        setContentView(webView)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = true
            cacheMode = WebSettings.LOAD_DEFAULT
        }
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                webView.evaluateJavascript("window.refreshAndroidVoices && window.refreshAndroidVoices();", null)
            }
        }
        webView.webChromeClient = WebChromeClient()
        webView.addJavascriptInterface(AndroidBridge(), "AndroidTTS")
        webView.loadUrl("file:///android_asset/psco_case_study_buddy.html")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) webView.goBack()
                else moveTaskToBack(true)
            }
        })
    }

    override fun onPause() {
        super.onPause()
        webView.resumeTimers()
    }

    override fun onStop() {
        super.onStop()
        webView.resumeTimers()
    }

    override fun onDestroy() {
        if (serviceBound) {
            unbindService(connection)
            serviceBound = false
        }
        super.onDestroy()
    }
}
