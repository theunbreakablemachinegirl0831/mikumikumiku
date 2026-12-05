package kittoku.osc.timer

import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.CountDownTimer
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import kittoku.osc.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The launcher screen: a plain study timer.
 * Long-press the big clock to open the hidden sync (SSTP) screen.
 */
class TimerActivity : AppCompatActivity() {
    private lateinit var timeText: TextView
    private lateinit var statusText: TextView
    private lateinit var todayText: TextView
    private lateinit var startButton: Button
    private lateinit var prefs: SharedPreferences

    private var durationMs = 25 * 60_000L
    private var remainingMs = durationMs
    private var timer: CountDownTimer? = null
    private var running = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_timer)

        prefs = getSharedPreferences("focus_timer", MODE_PRIVATE)
        timeText = findViewById(R.id.timeText)
        statusText = findViewById(R.id.statusText)
        todayText = findViewById(R.id.todayText)
        startButton = findViewById(R.id.startButton)

        findViewById<Button>(R.id.preset25).setOnClickListener { setDuration(25) }
        findViewById<Button>(R.id.preset50).setOnClickListener { setDuration(50) }
        findViewById<Button>(R.id.preset90).setOnClickListener { setDuration(90) }
        findViewById<Button>(R.id.resetButton).setOnClickListener { reset() }
        startButton.setOnClickListener { if (running) pause() else start() }

        timeText.setOnLongClickListener {
            startActivity(Intent(this, SyncActivity::class.java))
            true
        }

        savedInstanceState?.also {
            durationMs = it.getLong("duration", durationMs)
            remainingMs = it.getLong("remaining", durationMs)
        }

        updateTime()
        updateToday()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong("duration", durationMs)
        outState.putLong("remaining", remainingMs)
    }

    override fun onResume() {
        super.onResume()
        updateToday()
    }

    private fun setDuration(minutes: Int) {
        if (running) return
        durationMs = minutes * 60_000L
        remainingMs = durationMs
        statusText.text = "준비"
        updateTime()
    }

    private fun start() {
        if (remainingMs <= 0) remainingMs = durationMs
        running = true
        startButton.text = "일시정지"
        statusText.text = "집중 중"
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        timer = object : CountDownTimer(remainingMs, 250) {
            override fun onTick(millisUntilFinished: Long) {
                remainingMs = millisUntilFinished
                updateTime()
            }

            override fun onFinish() {
                remainingMs = 0
                updateTime()
                finished()
            }
        }.start()
    }

    private fun pause() {
        timer?.cancel()
        timer = null
        running = false
        startButton.text = "시작"
        statusText.text = "일시정지"
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun reset() {
        pause()
        remainingMs = durationMs
        statusText.text = "준비"
        updateTime()
    }

    private fun finished() {
        timer = null
        running = false
        startButton.text = "시작"
        statusText.text = "완료! 수고했어요"
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        addToday(durationMs / 60_000L)

        try {
            getSystemService(Vibrator::class.java)?.vibrate(
                VibrationEffect.createWaveform(longArrayOf(0, 400, 200, 400), -1)
            )
        } catch (_: Exception) { }
    }

    private fun updateTime() {
        val totalSeconds = (remainingMs + 999) / 1000
        timeText.text = String.format(Locale.US, "%02d:%02d", totalSeconds / 60, totalSeconds % 60)
    }

    private fun todayKey(): String {
        return "day_" + SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
    }

    private fun addToday(minutes: Long) {
        val key = todayKey()
        prefs.edit().putLong(key, prefs.getLong(key, 0L) + minutes).apply()
        updateToday()
    }

    private fun updateToday() {
        todayText.text = "오늘 집중 ${prefs.getLong(todayKey(), 0L)}분"
    }

    override fun onDestroy() {
        timer?.cancel()
        super.onDestroy()
    }
}
