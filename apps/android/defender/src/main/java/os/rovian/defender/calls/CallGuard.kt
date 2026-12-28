package os.rovian.defender.calls

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import android.telecom.Connection
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import os.rovian.defender.DefenderActivity
import os.rovian.defender.R

/** One call Call Guard stopped. */
data class StoppedCall(val time: Long, val number: String?, val reason: Reason, val textedBack: Boolean) {
    fun toJson(): JSONObject = JSONObject().put("time", time).put("number", number ?: "").put("reason", reason.name).put("texted", textedBack)
    companion object {
        fun fromJson(j: JSONObject) = StoppedCall(j.getLong("time"), j.optString("number").ifEmpty { null },
            Reason.entries.firstOrNull { it.name == j.optString("reason") } ?: Reason.BLOCKED, j.optBoolean("texted"))
    }
}

/**
 * Call Guard's settings and its record of stopped calls. Plain shared preferences, read fresh on every call, so the
 * screening service and the app always agree. Nothing leaves the phone.
 */
class CallGuardPrefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("rovian-defender-calls", Context.MODE_PRIVATE)

    var level: GuardLevel
        get() = GuardLevel.of(p.getString("level", null))
        set(v) = p.edit().putString("level", v.name).apply()
    var blockHidden: Boolean
        get() = p.getBoolean("blockHidden", false)
        set(v) = p.edit().putBoolean("blockHidden", v).apply()
    var notify: Boolean
        get() = p.getBoolean("notify", true)
        set(v) = p.edit().putBoolean("notify", v).apply()
    /** Off unless you turn it on: a text costs what your plan charges and tells the caller the number is in use. */
    var textBack: Boolean
        get() = p.getBoolean("textBack", false)
        set(v) = p.edit().putBoolean("textBack", v).apply()

    val blocked: Set<String> get() = p.getStringSet("blocked", emptySet())!!.toSet()
    val allowed: Set<String> get() = p.getStringSet("allowed", emptySet())!!.toSet()
    fun block(number: String) { val n = CallRules.normalize(number); if (n.length >= 3) p.edit().putStringSet("blocked", blocked + n).putStringSet("allowed", allowed.filterNot { CallRules.same(it, n) }.toSet()).apply() }
    fun unblock(number: String) = p.edit().putStringSet("blocked", blocked.filterNot { CallRules.same(it, number) }.toSet()).apply()
    fun allow(number: String) { val n = CallRules.normalize(number); p.edit().putStringSet("allowed", allowed + n).putStringSet("blocked", blocked.filterNot { CallRules.same(it, n) }.toSet()).apply() }
    fun disallow(number: String) = p.edit().putStringSet("allowed", allowed.filterNot { CallRules.same(it, number) }.toSet()).apply()

    /** Newest first, at most 100. */
    val stopped: List<StoppedCall>
        get() = runCatching { JSONArray(p.getString("stopped", "[]")).let { a -> (0 until a.length()).map { StoppedCall.fromJson(a.getJSONObject(it)) } } }.getOrDefault(emptyList())

    @Synchronized fun addStopped(s: StoppedCall) {
        val a = JSONArray().put(s.toJson())
        stopped.take(99).forEach { a.put(it.toJson()) }
        p.edit().putString("stopped", a.toString()).putString("unseen", unseenJson().apply { put(s.toJson()) }.toString()).apply()
    }

    private fun unseenJson() = runCatching { JSONArray(p.getString("unseen", "[]")) }.getOrDefault(JSONArray())

    /** Stopped calls the app hasn't put in the Activity list yet; taking them clears the list. */
    @Synchronized fun takeUnseen(): List<StoppedCall> {
        val a = unseenJson()
        p.edit().remove("unseen").apply()
        return (0 until a.length()).map { StoppedCall.fromJson(a.getJSONObject(it)) }
    }

    fun clearStopped() = p.edit().remove("stopped").remove("unseen").apply()

    fun recentStops(): Map<String, Long> = stopped.mapNotNull { s -> s.number?.let { it to s.time } }.toMap()

    fun lastTexted(number: String): Long = p.getLong("texted:" + CallRules.normalize(number), 0L)
    fun markTexted(number: String) = p.edit().putLong("texted:" + CallRules.normalize(number), System.currentTimeMillis()).apply()
}

object CallGuard {
    private const val CHANNEL = "call-guard"
    const val TEXT_BACK = "This phone is protected by Rovian Defender, which didn't put your call through. If you know this person, send them a message instead."

    /** Whether Android has made Rovian Defender the phone's call screener. */
    // Android 8 and 9 have no call-screening role: only the phone's own dialer app may screen calls there.
    fun isScreener(ctx: Context): Boolean = Build.VERSION.SDK_INT >= 29 &&
        ctx.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true

    /** Android's own prompt: "Set Rovian Defender as your default caller ID and spam app?" */
    fun requestScreener(ctx: Context): Intent? = if (Build.VERSION.SDK_INT < 29) null else ctx.getSystemService(RoleManager::class.java)
        ?.takeIf { it.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) }?.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)

    fun canText(ctx: Context) = ContextCompat.checkSelfPermission(ctx, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED

    fun homeCallingCode(ctx: Context): String? {
        val tm = ctx.getSystemService(TelephonyManager::class.java) ?: return null
        val iso = (tm.simCountryIso.takeIf { !it.isNullOrBlank() } ?: tm.networkCountryIso)?.lowercase() ?: return null
        return CallRules.callingCodes[iso]
    }

    fun notifyStopped(ctx: Context, s: StoppedCall) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Calls Call Guard stopped", NotificationManager.IMPORTANCE_LOW).apply {
            description = "A quiet note each time Rovian Defender stops a suspected scam call."
        })
        val open = PendingIntent.getActivity(ctx, 7, Intent(ctx, DefenderActivity::class.java).putExtra("tab", "privacy").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentTitle("Call Guard stopped a call from ${s.number ?: "a hidden number"}")
            .setContentText(s.reason.title + (if (s.textedBack) ". They were sent a text." else "."))
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(2000 + (s.time % 1000).toInt(), n) } catch (_: SecurityException) {}
    }
}

/**
 * Android asks this service about each incoming call from a number that isn't in your contacts, before the phone
 * rings. It answers in milliseconds from Call Guard's rules; a stopped call never rings and goes to the call log as
 * declined. Android doesn't let any app speak into a call, so Rovian Defender stops the call instead of answering it.
 */
class CallGuardService : CallScreeningService() {
    override fun onScreenCall(details: Call.Details) {
        if (details.callDirection != Call.Details.DIRECTION_INCOMING) { respondToCall(details, CallResponse.Builder().build()); return }
        val prefs = CallGuardPrefs(this)
        val number = details.handle?.schemeSpecificPart?.takeIf { it.isNotBlank() }
        val hidden = number == null || details.handlePresentation != TelecomManager.PRESENTATION_ALLOWED
        val verification = if (Build.VERSION.SDK_INT >= 30) when (details.callerNumberVerificationStatus) {
            Connection.VERIFICATION_STATUS_FAILED -> Verification.FAILED
            Connection.VERIFICATION_STATUS_PASSED -> Verification.PASSED
            else -> Verification.NOT_VERIFIED
        } else Verification.NOT_VERIFIED
        val v = runCatching {
            CallRules.decide(IncomingCall(number, hidden, verification), prefs.level, prefs.blockHidden, prefs.blocked, prefs.allowed,
                prefs.recentStops(), CallGuard.homeCallingCode(this), System.currentTimeMillis())
        }.getOrDefault(Verdict(false))   // if anything goes wrong, the call rings as normal
        if (!v.block) { respondToCall(details, CallResponse.Builder().build()); return }
        respondToCall(details, CallResponse.Builder()
            .setDisallowCall(true).setRejectCall(true).setSkipCallLog(false).setSkipNotification(true).build())
        val reason = v.reason ?: Reason.BLOCKED
        var texted = false
        if (prefs.textBack && reason.textBackAllowed && number != null && !hidden && CallGuard.canText(this) &&
            System.currentTimeMillis() - prefs.lastTexted(number) > 24 * 3600_000L) {
            texted = runCatching {
                val sms = if (Build.VERSION.SDK_INT >= 31) getSystemService(SmsManager::class.java) else @Suppress("DEPRECATION") SmsManager.getDefault()
                sms.sendTextMessage(number, null, CallGuard.TEXT_BACK, null, null); prefs.markTexted(number); true
            }.getOrDefault(false)
        }
        val s = StoppedCall(System.currentTimeMillis(), if (hidden) null else number, reason, texted)
        prefs.addStopped(s)
        android.util.Log.i("CallGuard", "stopped ${if (hidden) "hidden" else "number"}: ${reason.name}")
        if (prefs.notify) CallGuard.notifyStopped(this, s)
    }
}
