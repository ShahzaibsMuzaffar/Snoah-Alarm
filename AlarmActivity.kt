package com.pomo.timer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.*
import android.view.View
import android.view.WindowManager
import android.view.animation.*
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton

class AlarmActivity : AppCompatActivity() {

    private lateinit var prefs: PomodoroPrefs
    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private lateinit var mode: PomodoroMode

    // Views
    private lateinit var rootView: View
    private lateinit var tvTitle: TextView
    private lateinit var tvSubtitle: TextView
    private lateinit var tvTask: TextView
    private lateinit var ivBell: ImageView
    private lateinit var btnDismiss: MaterialButton
    private lateinit var btnSnooze: MaterialButton

    // Ripple views
    private val rippleViews = mutableListOf<View>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Show over lock screen
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }

        setContentView(R.layout.activity_alarm)

        prefs = PomodoroPrefs(this)
        mode  = PomodoroMode.valueOf(
            intent.getStringExtra(Actions.EXTRA_MODE) ?: PomodoroMode.FOCUS.name
        )

        bindViews()
        applyModeTheme()
        startAlarmSound()
        startVibration()
        startRippleAnimation()
        startBellAnimation()
    }

    private fun bindViews() {
        rootView   = findViewById(R.id.alarmRoot)
        tvTitle    = findViewById(R.id.tvAlarmTitle)
        tvSubtitle = findViewById(R.id.tvAlarmSubtitle)
        tvTask     = findViewById(R.id.tvAlarmTask)
        ivBell     = findViewById(R.id.ivAlarmBell)
        btnDismiss = findViewById(R.id.btnDismiss)
        btnSnooze  = findViewById(R.id.btnSnooze)

        rippleViews.add(findViewById(R.id.ripple1))
        rippleViews.add(findViewById(R.id.ripple2))
        rippleViews.add(findViewById(R.id.ripple3))
        rippleViews.add(findViewById(R.id.ripple4))

        val task = prefs.lastTask
        if (task.isNotBlank()) {
            tvTask.text = "✓  $task"
            tvTask.visibility = View.VISIBLE
        } else {
            tvTask.visibility = View.GONE
        }

        btnDismiss.setOnClickListener { dismiss() }
        btnSnooze.setOnClickListener  { snooze() }

        // Only show snooze for focus sessions
        btnSnooze.visibility = if (mode == PomodoroMode.FOCUS) View.VISIBLE else View.GONE
    }

    private fun applyModeTheme() {
        val color = mode.color

        tvTitle.text = when (mode) {
            PomodoroMode.FOCUS       -> "TIME'S UP"
            PomodoroMode.SHORT_BREAK -> "BREAK OVER"
            PomodoroMode.LONG_BREAK  -> "BREAK DONE"
        }
        tvSubtitle.text = "${mode.sessionLabel} Complete"

        tvTitle.setTextColor(color)
        btnDismiss.strokeColor = android.content.res.ColorStateList.valueOf(color)
        btnDismiss.setTextColor(color)

        rippleViews.forEach { it.background?.setTint(color) }
        ivBell.setColorFilter(color)
    }

    // ── Sound ────────────────────────────────────────────────────
    private fun startAlarmSound() {
        val uriString = prefs.alarmSoundUri
        val soundUri: Uri = when {
            uriString != null -> Uri.parse(uriString)
            else -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        }

        try {
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(this@AlarmActivity, soundUri)
                isLooping = true
                prepare()

                // Crescendo: start at 10% volume, ramp to 100% over 20 seconds
                setVolume(0.1f, 0.1f)
                start()
                crescendoVolume(durationMs = 20_000L)
            }
        } catch (e: Exception) {
            // Fallback to default alarm
            try {
                val fallback = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                mediaPlayer = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .build()
                    )
                    setDataSource(this@AlarmActivity, fallback)
                    isLooping = true
                    prepare()
                    start()
                }
            } catch (e2: Exception) { /* silent fail */ }
        }
    }

    private fun crescendoVolume(durationMs: Long) {
        val steps = 40
        val intervalMs = durationMs / steps
        val handler = Handler(Looper.getMainLooper())
        var step = 0

        val r = object : Runnable {
            override fun run() {
                if (mediaPlayer == null || !mediaPlayer!!.isPlaying) return
                step++
                val vol = (step.toFloat() / steps).coerceAtMost(1f)
                mediaPlayer?.setVolume(vol, vol)
                if (step < steps) handler.postDelayed(this, intervalMs)
            }
        }
        handler.postDelayed(r, intervalMs)
    }

    private fun stopSound() {
        mediaPlayer?.apply {
            if (isPlaying) stop()
            release()
        }
        mediaPlayer = null
    }

    // ── Vibration ────────────────────────────────────────────────
    private fun startVibration() {
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }

        // Android Clock-style vibration: short-short-long repeating
        val pattern = longArrayOf(0, 400, 200, 400, 200, 800, 600)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val amplitudes = intArrayOf(0, 180, 0, 180, 0, 255, 0)
            vibrator?.vibrate(VibrationEffect.createWaveform(pattern, amplitudes, 0))
        } else {
            @Suppress("DEPRECATION")
            vibrator?.vibrate(pattern, 0)
        }
    }

    private fun stopVibration() {
        vibrator?.cancel()
    }

    // ── Animations ───────────────────────────────────────────────
    private fun startRippleAnimation() {
        rippleViews.forEachIndexed { i, view ->
            val delay = i * 650L
            val anim = AnimationUtils.loadAnimation(this, R.anim.ripple_expand).apply {
                startOffset = delay
            }
            view.startAnimation(anim)
        }
    }

    private fun startBellAnimation() {
        val rotate = RotateAnimation(
            -14f, 14f,
            Animation.RELATIVE_TO_SELF, 0.5f,
            Animation.RELATIVE_TO_SELF, 0.15f
        ).apply {
            duration = 420
            interpolator = AccelerateDecelerateInterpolator()
            repeatCount = Animation.INFINITE
            repeatMode  = Animation.REVERSE
        }
        ivBell.startAnimation(rotate)
    }

    // ── Actions ──────────────────────────────────────────────────
    private fun dismiss() {
        stopSound()
        stopVibration()
        rippleViews.forEach { it.clearAnimation() }
        ivBell.clearAnimation()

        // Update session count
        if (mode == PomodoroMode.FOCUS) {
            prefs.completedSessions = prefs.completedSessions + 1
        }

        // Return to main
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(Actions.EXTRA_MODE, mode.name)
            putExtra("dismissed", true)
        }
        startActivity(intent)
        finish()
    }

    private fun snooze() {
        stopSound()
        stopVibration()

        // Return to main with snooze flag (5 min snooze)
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("snooze", true)
            putExtra(Actions.EXTRA_MODE, mode.name)
        }
        startActivity(intent)
        finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onDestroy() {
        stopSound()
        stopVibration()
        super.onDestroy()
    }

    // Don't allow back button to skip alarm
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // No-op: must use Dismiss
    }
}
