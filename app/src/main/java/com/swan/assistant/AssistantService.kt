package com.swan.assistant

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import android.view.WindowManager
import android.provider.AlarmClock
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.DateFormat
import java.util.Date
import kotlin.concurrent.thread

class AssistantService : Service() {
    private lateinit var tts: TextToSpeech
    private lateinit var bubble: TextView
    private lateinit var windows: WindowManager
    private var recognizer: SpeechRecognizer? = null
    private var active = false
    private var awake = false
    private val handler = Handler(Looper.getMainLooper())
    private val loop = Runnable { startListening() }
    private val shrink = Runnable { bubble.text = "🎤" }
    private val prefs by lazy { getSharedPreferences("s", MODE_PRIVATE) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        if (active) return START_NOT_STICKY
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("s", "Assistant", NotificationManager.IMPORTANCE_LOW))
        val note = Notification.Builder(this, "s").setContentTitle("Swan is listening")
            .setContentText("Hold the bubble to close").setSmallIcon(android.R.drawable.ic_btn_speak_now).build()
        if (Build.VERSION.SDK_INT >= 30) startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(1, note)
        active = true
        tts = TextToSpeech(this) {}
        addBubble()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle?) {
                    results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { heard(it) }
                    again()
                }
                override fun onError(error: Int) = again(1000)
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rms: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partial: Bundle?) {}
                override fun onEvent(type: Int, params: Bundle?) {}
            })
        }
        again()
        return START_NOT_STICKY
    }

    private fun addBubble() {
        windows = getSystemService(WINDOW_SERVICE) as WindowManager
        val size = (64 * resources.displayMetrics.density).toInt()
        val p = WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
        p.gravity = Gravity.TOP or Gravity.START
        p.y = size * 3
        bubble = TextView(this).apply {
            text = "🎤"; textSize = 16f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            minWidth = size; minHeight = size; maxWidth = size * 4; maxLines = 8
            setPadding(24, 24, 24, 24)
            background = GradientDrawable().apply { setColor(Color.parseColor("#2563EB")); cornerRadius = size / 2f }
        }
        var x = 0f; var y = 0f; var startX = 0; var startY = 0; var moved = false
        bubble.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { x = e.rawX; y = e.rawY; startX = p.x; startY = p.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - x).toInt(); val dy = (e.rawY - y).toInt()
                    if (dx * dx + dy * dy > 400) moved = true
                    if (moved) { p.x = startX + dx; p.y = startY + dy; windows.updateViewLayout(bubble, p) }
                }
                MotionEvent.ACTION_UP -> if (!moved) {
                    if (e.eventTime - e.downTime > 600) stopSelf() else listen()
                }
            }
            true
        }
        windows.addView(bubble, p)
    }

    private fun show(text: String) {
        handler.removeCallbacks(shrink)
        bubble.text = text
        handler.postDelayed(shrink, 8000)
    }

    private fun listen() {
        tts.stop()
        awake = true
        show("Listening…")
        recognizer?.cancel()
        again(200)
    }

    private fun again(delay: Long = 700) {
        handler.removeCallbacks(loop)
        if (active) handler.postDelayed(loop, delay)
    }

    private fun startListening() {
        if (tts.isSpeaking) return again()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return again(2000)
        recognizer?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM))
    }

    private fun heard(said: String) {
        val wake = Regex("\\bswan\\b", RegexOption.IGNORE_CASE).find(said)
        if (!awake && wake == null) return
        val command = if (wake != null) said.substring(wake.range.last + 1).trim(' ', ',', '.') else said
        awake = command.isEmpty()
        if (awake) return say("Yes?")
        show(command)
        try { handle(command) } catch (e: Exception) { say("I couldn't do that.") }
    }

    private fun handle(said: String) {
        val s = said.lowercase()
        val timer = Regex("timer.*?(\\d+) (second|minute|hour)").find(s)
        when {
            s.startsWith("open ") -> openApp(s.removePrefix("open ").trim())
            s.startsWith("search ") -> {
                open(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(s.removePrefix("search ")))))
                say("Searching.")
            }
            timer != null -> {
                val (n, unit) = timer.destructured
                val secs = n.toInt() * when (unit) { "second" -> 1; "minute" -> 60; else -> 3600 }
                open(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, secs))
                say("Setting your timer.")
            }
            "what time" in s -> say("It's " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date()))
            else -> ask(said)
        }
    }

    private fun openApp(name: String) {
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val app = packageManager.queryIntentActivities(main, 0)
            .firstOrNull { it.loadLabel(packageManager).toString().equals(name, true) }
        val launch = app?.let { packageManager.getLaunchIntentForPackage(it.activityInfo.packageName) }
        if (launch == null) say("I can't find $name.") else { say("Opening $name."); open(launch) }
    }

    private fun ask(question: String) {
        val apiKey = prefs.getString("key", "").orEmpty()
        if (apiKey.isEmpty()) return say("Add an API key and I can answer questions.")
        thread {
            val answer = try {
                val messages = JSONArray()
                    .put(JSONObject().put("role", "system").put("content", "You are Swan, a concise voice assistant."))
                    .put(JSONObject().put("role", "user").put("content", question))
                val body = JSONObject().put("model", "gpt-6.1-terra").put("messages", messages)
                val c = URL("https://api.openai.com/v1/chat/completions").openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Authorization", "Bearer $apiKey")
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                if (c.responseCode != 200) "The AI service returned error ${c.responseCode}."
                else JSONObject(c.inputStream.bufferedReader().readText())
                    .getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
            } catch (e: Exception) { "I couldn't reach the AI service." }
            handler.post { if (active) say(answer) }
        }
    }

    private fun open(intent: Intent) = startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun say(text: String) {
        show(text)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "s")
    }

    override fun onDestroy() {
        if (active) {
            active = false
            handler.removeCallbacksAndMessages(null)
            recognizer?.destroy()
            windows.removeView(bubble)
            tts.shutdown()
        }
        super.onDestroy()
    }
}
