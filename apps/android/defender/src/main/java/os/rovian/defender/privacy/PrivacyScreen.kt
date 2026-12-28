package os.rovian.defender.privacy

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Icon
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.view.animation.PathInterpolator
import androidx.core.content.ContextCompat
import os.rovian.defender.DefenderActivity
import os.rovian.defender.R
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Privacy Screen: Rovian Defender's take on the Galaxy S26's Privacy Display.
 *
 * Samsung's version is in the screen itself: its pixels only shine forwards. No app can change how pixels shine, so
 * this is the software version. A filter dims the screen and lays fine vertical lines over it, darker towards the
 * edges, so it's hard to read from beside you or at a distance; and when the phone turns away from you (left or
 * right, past the angle you choose), the screen goes black until you turn it back. The filter sits over every app,
 * calls and messages included. Android draws the status bar, notification pop-ups and the lock screen above all
 * apps, so those aren't covered.
 */
class PrivacyPrefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("rovian-defender-privacy", Context.MODE_PRIVATE)
    var enabled: Boolean
        get() = p.getBoolean("enabled", false)
        set(v) = p.edit().putBoolean("enabled", v).apply()
    /** How strong the filter is, 0.2 to 0.8. Android stops apps covering the screen more than 80% while you touch. */
    var strength: Float
        get() = p.getFloat("strength", 0.5f)
        set(v) = p.edit().putFloat("strength", v.coerceIn(0.2f, 0.8f)).apply()
    var tiltHide: Boolean
        get() = p.getBoolean("tiltHide", true)
        set(v) = p.edit().putBoolean("tiltHide", v).apply()
    /** Degrees the phone may turn away before the screen goes black. */
    var tiltDegrees: Int
        get() = p.getInt("tiltDegrees", 25)
        set(v) = p.edit().putInt("tiltDegrees", v.coerceIn(10, 45)).apply()
}

object PrivacyScreen {
    const val ACTION_START = "os.rovian.defender.privacy.START"
    const val ACTION_STOP = "os.rovian.defender.privacy.STOP"
    const val ACTION_UPDATE = "os.rovian.defender.privacy.UPDATE"
    /** CI only: shows the turned-away state for a few seconds, as if the phone had tilted. */
    const val ACTION_TILT_DEMO = "os.rovian.defender.privacy.TILT_DEMO"

    fun canDraw(ctx: Context) = Settings.canDrawOverlays(ctx)

    fun overlaySettings(ctx: Context) = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${ctx.packageName}"))

    /** Turns Privacy Screen on or off. Returns false if Android hasn't allowed drawing over other apps yet. */
    fun set(ctx: Context, on: Boolean): Boolean {
        val prefs = PrivacyPrefs(ctx)
        if (on && !canDraw(ctx)) return false
        prefs.enabled = on
        val i = Intent(ctx, PrivacyScreenService::class.java).setAction(if (on) ACTION_START else ACTION_STOP)
        return try { if (on) ContextCompat.startForegroundService(ctx, i) else ctx.startService(i); true } catch (_: Exception) { if (!on) true else { prefs.enabled = false; false } }
    }

    /** Settings changed in the app: the running filter picks them up at once. */
    fun refresh(ctx: Context) {
        if (PrivacyPrefs(ctx).enabled && canDraw(ctx)) runCatching { ctx.startService(Intent(ctx, PrivacyScreenService::class.java).setAction(ACTION_UPDATE)) }
    }
}

class PrivacyScreenService : Service(), SensorEventListener {
    private lateinit var wm: WindowManager
    private var overlay: PrivacyOverlay? = null
    private var params: WindowManager.LayoutParams? = null
    private var sensors: SensorManager? = null
    private val prefs by lazy { PrivacyPrefs(this) }

    // Tilt tracking: the angle the phone has turned about its long axis, against a slowly following baseline.
    private val q = FloatArray(4); private var base: FloatArray? = null
    private var hidden = false; private var overSince = 0L; private var lastT = 0L; private var demoUntil = 0L

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> { unregisterSensor(); setHidden(false, animate = false) }
                Intent.ACTION_USER_PRESENT, Intent.ACTION_SCREEN_ON -> { base = null; registerSensor() }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WindowManager::class.java)
        sensors = getSystemService(SensorManager::class.java)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == PrivacyScreen.ACTION_STOP) { prefs.enabled = false; stopForegroundCompat(); stopSelf(); return START_NOT_STICKY }
        if (intent?.action == PrivacyScreen.ACTION_TILT_DEMO) {
            if (overlay != null) {
                demoUntil = System.currentTimeMillis() + 8000   // the sensor would otherwise turn it straight back
                setHidden(true, animate = true)
                overlay?.postDelayed({ demoUntil = 0L; setHidden(false, animate = true) }, 8000)
            }
            return START_STICKY
        }
        goForeground()
        if (!PrivacyScreen.canDraw(this)) { prefs.enabled = false; stopForegroundCompat(); stopSelf(); return START_NOT_STICKY }
        if (overlay == null) addOverlay() else applyStrength()
        if (prefs.tiltHide) registerSensor() else { unregisterSensor(); setHidden(false, animate = true) }
        PrivacyTile.requestUpdate(this)
        return START_STICKY
    }

    override fun onDestroy() {
        unregisterSensor()
        runCatching { unregisterReceiver(screen) }
        overlay?.let { runCatching { wm.removeView(it) } }
        overlay = null
        PrivacyTile.requestUpdate(this)
        super.onDestroy()
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("privacy-screen", "Privacy Screen", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Shown while Privacy Screen is on, with a button to turn it off."; setShowBadge(false)
        })
        val stop = PendingIntent.getService(this, 1, Intent(this, PrivacyScreenService::class.java).setAction(PrivacyScreen.ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 2, Intent(this, DefenderActivity::class.java).putExtra("tab", "privacy").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "privacy-screen")
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentTitle("Privacy Screen is on")
            .setContentText(if (prefs.tiltHide) "The screen goes black when it turns away from you." else "Your screen is filtered against people beside you.")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stat_shield), "Turn off", stop).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(41, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(41, n)
        val f = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT) }
        runCatching { unregisterReceiver(screen) }
        ContextCompat.registerReceiver(this, screen, f, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun stopForegroundCompat() { runCatching { stopForeground(STOP_FOREGROUND_REMOVE) } }

    private fun addOverlay() {
        val v = PrivacyOverlay(this)
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            alpha = prefs.strength.coerceAtMost(MAX_PASSTHROUGH)
            title = "Rovian Defender Privacy Screen"
        }
        overlay = v; params = p
        wm.addView(v, p)
        v.fadeIn()
    }

    private fun applyStrength() {
        val p = params ?: return
        if (!hidden) { p.alpha = prefs.strength.coerceAtMost(MAX_PASSTHROUGH); runCatching { wm.updateViewLayout(overlay, p) } }
    }

    /**
     * Black when tilted away. While black the overlay is opaque and catches touches (you're not using the phone then);
     * otherwise it lets every touch through, which Android only allows at 80% opacity or less.
     */
    private fun setHidden(h: Boolean, animate: Boolean) {
        if (h == hidden) return
        hidden = h
        val v = overlay ?: return; val p = params ?: return
        if (h) {
            p.alpha = 1f
            p.flags = p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            p.alpha = prefs.strength.coerceAtMost(MAX_PASSTHROUGH)
            p.flags = p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        runCatching { wm.updateViewLayout(v, p) }
        v.setShield(h, animate)
    }

    private fun registerSensor() {
        if (!prefs.tiltHide) return
        val sm = sensors ?: return
        val s = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) ?: sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (s != null) { sm.unregisterListener(this); sm.registerListener(this, s, SensorManager.SENSOR_DELAY_UI) }
        else sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.unregisterListener(this); sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    private fun unregisterSensor() { sensors?.unregisterListener(this); base = null }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        if (System.currentTimeMillis() < demoUntil) return
        val now = e.timestamp / 1_000_000L
        val dt = if (lastT == 0L) 0f else ((now - lastT).coerceIn(0, 200)) / 1000f
        lastT = now
        val landscape = when (wm.defaultDisplay.rotation) { Surface.ROTATION_90, Surface.ROTATION_270 -> true; else -> false }
        val angle = if (e.sensor.type == Sensor.TYPE_ACCELEROMETER) accelAngle(e.values, landscape, dt) else rotationAngle(e.values, landscape, dt)
        val limit = prefs.tiltDegrees.toFloat()
        if (!hidden) {
            if (abs(angle) > limit) { if (overSince == 0L) overSince = now; if (now - overSince > 160) setHidden(true, animate = true) }
            else overSince = 0L
        } else if (abs(angle) < limit - 8f) { overSince = 0L; setHidden(false, animate = true) }
    }

    /** Turn about the long axis (the device's y axis upright, x axis in landscape), from the rotation sensor. */
    private fun rotationAngle(v: FloatArray, landscape: Boolean, dt: Float): Float {
        SensorManager.getQuaternionFromVector(q, v)   // w, x, y, z
        val b = base ?: q.copyOf().also { base = it }
        // Relative rotation r = conj(b) * q, in the baseline's own frame.
        val w = b[0] * q[0] + b[1] * q[1] + b[2] * q[2] + b[3] * q[3]
        val x = b[0] * q[1] - b[1] * q[0] - b[2] * q[3] + b[3] * q[2]
        val y = b[0] * q[2] + b[1] * q[3] - b[2] * q[0] - b[3] * q[1]
        // Twist about the chosen axis: the screen turning towards someone beside you.
        val a = Math.toDegrees(2.0 * atan2((if (landscape) x else y).toDouble(), w.toDouble())).toFloat().let { wrap(it) }
        // The baseline follows slowly while you hold the phone normally, so it's always "facing you".
        if (abs(a) < prefs.tiltDegrees / 2f && !hidden) follow(b, q, (dt / 6f).coerceIn(0f, 0.05f))
        return a
    }

    private var accBase = Float.NaN
    private val g = FloatArray(3)
    private fun accelAngle(v: FloatArray, landscape: Boolean, dt: Float): Float {
        for (i in 0..2) g[i] = g[i] + (v[i] - g[i]) * 0.15f
        val side = if (landscape) g[1] else g[0]
        val roll = Math.toDegrees(atan2(side.toDouble(), sqrt((g[2] * g[2]).toDouble() + 0.0001))).toFloat()
        if (accBase.isNaN()) accBase = roll
        val a = wrap(roll - accBase)
        if (abs(a) < prefs.tiltDegrees / 2f && !hidden) accBase += (roll - accBase) * (dt / 6f).coerceIn(0f, 0.05f)
        return a
    }

    private fun wrap(d: Float): Float { var x = d; while (x > 180f) x -= 360f; while (x < -180f) x += 360f; return x }

    private fun follow(b: FloatArray, t: FloatArray, k: Float) {
        val dot = b[0] * t[0] + b[1] * t[1] + b[2] * t[2] + b[3] * t[3]
        val s = if (dot < 0) -1f else 1f
        for (i in 0..3) b[i] = b[i] + (s * t[i] - b[i]) * k
        val n = sqrt(b[0] * b[0] + b[1] * b[1] + b[2] * b[2] + b[3] * b[3])
        for (i in 0..3) b[i] /= n
    }

    companion object { const val MAX_PASSTHROUGH = 0.8f }
}

/**
 * The filter, drawn as plain Android graphics (it lives in a window over other apps, not in Compose): a dark veil
 * with fine vertical lines, heavier towards the edges, and the black shield when the phone turns away.
 */
class PrivacyOverlay(ctx: Context) : View(ctx) {
    private val veil = Paint().apply { color = Color.BLACK; alpha = 150 }
    private val line = Paint().apply { color = Color.BLACK; alpha = 235; strokeWidth = 1f * ctx.resources.displayMetrics.density.coerceAtMost(2f) }
    private val edge = Paint()
    private val black = Paint().apply { color = Color.BLACK }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(255, 99, 225, 255); style = Paint.Style.STROKE; strokeWidth = 3f * ctx.resources.displayMetrics.density }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 243, 247, 255); textSize = 15f * ctx.resources.displayMetrics.scaledDensity; textAlign = Paint.Align.CENTER }
    private val icon = ContextCompat.getDrawable(ctx, R.drawable.ic_stat_shield)?.mutate()?.apply { setTint(Color.argb(255, 99, 225, 255)) }
    private var shield = 0f   // 0 = filter, 1 = black
    private var anim: ValueAnimator? = null
    private val ease = PathInterpolator(0.2f, 0f, 0f, 1f)

    init { alpha = 0f }

    fun fadeIn() { animate().alpha(1f).setDuration(380).setInterpolator(ease).start() }

    fun setShield(on: Boolean, animate: Boolean) {
        anim?.cancel()
        if (!animate) { shield = if (on) 1f else 0f; invalidate(); return }
        anim = ValueAnimator.ofFloat(shield, if (on) 1f else 0f).apply {
            duration = if (on) 220 else 320; interpolator = ease
            addUpdateListener { shield = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val r = maxOf(w, h) * 0.75f
        edge.shader = RadialGradient(w / 2f, h / 2f, r, intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(170, 0, 0, 0)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (shield < 1f) {
            c.drawRect(0f, 0f, w, h, veil)
            val step = 3f * resources.displayMetrics.density.coerceAtMost(2f)
            var x = 0f
            while (x < w) { c.drawLine(x, 0f, x, h, line); x += step }
            c.drawRect(0f, 0f, w, h, edge)
        }
        if (shield > 0f) {
            black.alpha = (255 * shield).toInt(); c.drawRect(0f, 0f, w, h, black)
            val d = resources.displayMetrics.density
            val cx = w / 2f; val cy = h / 2f
            ring.alpha = (255 * shield).toInt(); text.alpha = (220 * shield).toInt()
            c.drawCircle(cx, cy - 12 * d, 34 * d * (0.85f + 0.15f * shield), ring)
            icon?.let { val s = (20 * d).toInt(); it.setBounds((cx - s).toInt(), (cy - 12 * d - s).toInt(), (cx + s).toInt(), (cy - 12 * d + s).toInt()); it.alpha = (255 * shield).toInt(); it.draw(c) }
            c.drawText("Privacy Screen", cx, cy + 50 * d, text)
            c.drawText("Turn the phone back to you", cx, cy + 72 * d, text)
        }
    }
}

/** A Quick Settings tile, like the S26's Privacy Display tile: one tap on, one tap off. */
class PrivacyTile : TileService() {
    override fun onStartListening() { refresh() }

    override fun onClick() {
        val on = !PrivacyPrefs(this).enabled
        if (on && !PrivacyScreen.canDraw(this)) { openApp(); return }
        if (!PrivacyScreen.set(this, on)) openApp()
        refresh()
    }

    private fun openApp() {
        val i = Intent(this, DefenderActivity::class.java).putExtra("tab", "privacy").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 3, i, PendingIntent.FLAG_IMMUTABLE))
        else @Suppress("DEPRECATION") startActivityAndCollapse(i)
    }

    private fun refresh() {
        val t = qsTile ?: return
        val on = PrivacyPrefs(this).enabled
        t.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = "Privacy Screen"
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = if (on) "On" else "Off"
        t.updateTile()
    }

    companion object {
        fun requestUpdate(ctx: Context) {
            runCatching { requestListeningState(ctx, android.content.ComponentName(ctx, PrivacyTile::class.java)) }
        }
    }
}
