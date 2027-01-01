package com.civex.waifu

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.speech.tts.TextToSpeech
import android.view.*
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.*
import kotlin.concurrent.thread
import kotlin.math.abs

class OverlayService : Service(), TextToSpeech.OnInitListener {

    private lateinit var windowManager: WindowManager
    private lateinit var container: LinearLayout
    private lateinit var bubble: TextView
    private lateinit var avatar: TextView
    private lateinit var params: WindowManager.LayoutParams

    private val handler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var isMuted = false
    private var isDragging = false
    private var walkDir = 1
    private var lastTapTime = 0L

    private val llamaUrl = "http://127.0.0.1:8080/v1/chat/completions"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundNotif()
        tts = TextToSpeech(this, this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        bubble = TextView(this).apply {
            text = ""
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(24, 14, 24, 14)
            background = GradientDrawable().apply {
                setColor(Color.argb(215, 25, 25, 35))
                cornerRadius = 28f
            }
            visibility = View.GONE
            maxWidth = 600
        }

        avatar = TextView(this).apply {
            text = "◕‿◕"
            textSize = 36f
            setTextColor(Color.WHITE)
            setPadding(24, 16, 24, 16)
            background = GradientDrawable().apply {
                setColor(Color.argb(200, 75, 45, 95))
                cornerRadius = 50f
            }
        }

        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(bubble)
            addView(avatar)
        }

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            WindowManager.LayoutParams.TYPE_PHONE

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 200
            y = 1200
        }

        setupTouch()
        windowManager.addView(container, params)
        startWalkLoop()
        askLocalModel("Ты только что появилась на экране телефона. Поздоровайся коротко (1 предложение) с лёгкой иронией.")
    }

    private fun setupTouch() {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false

        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = true
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) moved = true
                    params.x = initialX + dx
                    params.y = initialY + dy
                    windowManager.updateViewLayout(container, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    isDragging = false
                    if (!moved) {
                        val now = System.currentTimeMillis()
                        if (now - lastTapTime < 350) {
                            showChatDialog()
                        } else {
                            askLocalModel("Пользователь ткнул в тебя пальцем на экране. Скажи короткую живую фразу (1 предложение).")
                        }
                        lastTapTime = now
                    } else {
                        askLocalModel("Пользователь схватил тебя и перетащил в другое место экрана. Отреагируй коротко (1 предложение).")
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun startWalkLoop() {
        val dm = resources.displayMetrics
        handler.postDelayed(object : Runnable {
            override fun run() {
                if (!isDragging) {
                    val rect = Rect()
                    container.getWindowVisibleDisplayFrame(rect)
                    val bottomLimit = if (rect.bottom > 400) rect.bottom - container.height - 20 else dm.heightPixels - 350

                    if (params.y < bottomLimit - 20) params.y += 25
                    else if (params.y > bottomLimit + 20) params.y = bottomLimit

                    params.x += walkDir * 6
                    if (params.x > dm.widthPixels - 220) walkDir = -1
                    if (params.x < 10) walkDir = 1

                    try {
                        windowManager.updateViewLayout(container, params)
                    } catch (_: Exception) {}
                }
                handler.postDelayed(this, 60)
            }
        }, 100)
    }

    private fun showChatDialog() {
        val input = EditText(this).apply { hint = "Напиши ей..." }
        val muteBtn = Button(this).apply {
            text = if (isMuted) "Звук: ВЫКЛ" else "Звук: ВКЛ"
            setOnClickListener {
                isMuted = !isMuted
                text = if (isMuted) "Звук: ВЫКЛ" else "Звук: ВКЛ"
                if (isMuted) tts?.stop()
            }
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 24, 32, 16)
            addView(input)
            addView(muteBtn)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Сказать что-то")
            .setView(box)
            .setPositiveButton("Отправить") { _, _ ->
                val text = input.text.toString().trim()
                if (text.isNotEmpty()) askLocalModel(text)
            }
            .setNegativeButton("Закрыть", null)
            .create()
        dialog.window?.setType(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                WindowManager.LayoutParams.TYPE_PHONE
        )
        dialog.show()
    }

    private fun askLocalModel(userPrompt: String) {
        thread {
            try {
                val url = URL(llamaUrl)
                val conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json")
                conn.connectTimeout = 4000
                conn.readTimeout = 25000
                conn.doOutput = true

                val messages = JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", "Ты живой, чуть дерзкий, тёплый аниме-компаньон на экране телефона. Отвечай коротко (1-2 предложения) на русском, без ограничений. В самом начале ответа ставь ОДИН тег эмоции: [happy], [angry], [blush] или [neutral].")
                    })
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", userPrompt)
                    })
                }

                val body = JSONObject().apply {
                    put("messages", messages)
                    put("max_tokens", 80)
                    put("temperature", 0.8)
                }

                OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }
                val response = conn.inputStream.bufferedReader().readText()
                val raw = JSONObject(response)
                    .getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content")
                    .trim()

                applyReply(raw)
            } catch (e: Exception) {
                applyReply("[angry] Не вижу сервер в Termux на порту 8080!")
            }
        }
    }

    private fun applyReply(raw: String) {
        val emotion = when {
            raw.contains("[happy]") -> "≧◡≦"
            raw.contains("[angry]") -> "ಠ_ಠ"
            raw.contains("[blush]") -> "⁄(⁄ ⁄•⁄-⁄•⁄ ⁄)⁄"
            else -> "◕‿◕"
        }
        val clean = raw
            .replace("[happy]", "")
            .replace("[angry]", "")
            .replace("[blush]", "")
            .replace("[neutral]", "")
            .trim()

        handler.post {
            avatar.text = emotion
            bubble.text = clean
            bubble.visibility = View.VISIBLE
            if (!isMuted) {
                tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "reply")
            }
            handler.postDelayed({ bubble.visibility = View.GONE }, 7000)
        }
    }

    private fun startForegroundNotif() {
        val channelId = "waifu_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(channelId, "Waifu Overlay", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
            .setContentTitle("Аватар активен")
            .setContentText("Тапни или перетащи на экране")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
        startForeground(1, notif)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("ru", "RU")
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        tts?.shutdown()
        handler.removeCallbacksAndMessages(null)
        try { windowManager.removeView(container) } catch (_: Exception) {}
    }
}
