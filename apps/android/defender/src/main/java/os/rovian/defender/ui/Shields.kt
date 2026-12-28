package os.rovian.defender.ui

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import os.rovian.core.glass.GlassButton
import os.rovian.core.glass.GlassCard
import os.rovian.core.glass.LocalGlass
import os.rovian.defender.calls.CallGuard
import os.rovian.defender.calls.CallGuardPrefs
import os.rovian.defender.calls.GuardLevel
import os.rovian.defender.privacy.PrivacyPrefs
import os.rovian.defender.privacy.PrivacyScreen
import kotlin.math.abs

private val TILT_CHOICES = listOf(35 to "Gentle", 25 to "Normal", 15 to "Sensitive")

/** Privacy Screen: the switch, a live picture of what it does, the filter's strength, onlooker watch and the tilt angle. */
@Composable
fun PrivacyScreenCard(tick: Int) {
    val c = LocalGlass.current
    val ctx = LocalContext.current
    val prefs = remember { PrivacyPrefs(ctx) }
    val canDraw = remember(tick) { PrivacyScreen.canDraw(ctx) }
    var on by remember(tick) { mutableStateOf(prefs.enabled && canDraw) }
    var strength by remember { mutableFloatStateOf(prefs.strength) }
    var tilt by remember { mutableStateOf(prefs.tiltHide) }
    var degrees by remember { mutableIntStateOf(prefs.tiltDegrees) }
    fun cameraOk() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var faces by remember(tick) { mutableStateOf(prefs.watchFaces && cameraOk()) }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        faces = ok; prefs.watchFaces = ok
        // A new camera permission needs a fresh start, so Android lets the running filter use the camera.
        if (ok && prefs.enabled) { PrivacyScreen.set(ctx, false); PrivacyScreen.set(ctx, true) } else PrivacyScreen.refresh(ctx)
    }
    GlassCard(Modifier.fillMaxWidth().animateContentSize(), tint = if (on) c.electric else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(Icons.Default.Lock, c.cyan, 38)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Privacy Screen", color = c.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                AnimatedContent(on, transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) }, label = "ps-sub") { o ->
                    Text(if (o) "On, over every app" else "Keep your screen to yourself", color = c.muted, fontSize = 12.5.sp)
                }
            }
            Switch(on, onCheckedChange = { want ->
                if (want && !PrivacyScreen.canDraw(ctx)) ctx.startActivity(PrivacyScreen.overlaySettings(ctx).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                else on = PrivacyScreen.set(ctx, want) && want
            })
        }
        Spacer(Modifier.height(12.dp))
        PrivacyPreview(strength, tilt, degrees, faces)
        AnimatedVisibility(!canDraw, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column {
                Text("Android asks once before an app can draw over other apps. Allow it for Rovian Defender, then come back and turn Privacy Screen on.",
                    color = c.ink, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 10.dp))
                Spacer(Modifier.height(8.dp))
                GlassButton("Allow drawing over apps", { ctx.startActivity(PrivacyScreen.overlaySettings(ctx).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }, quiet = true)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("Filter strength", color = c.faint, fontSize = 12.sp)
        Slider(strength, onValueChange = { strength = it }, valueRange = 0.2f..0.8f,
            onValueChangeFinished = { prefs.strength = strength; PrivacyScreen.refresh(ctx) })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Darken when someone else looks", color = c.ink, fontSize = 13.5.sp)
                Text("Defender looks for a second face near your screen. Pictures never leave the phone and aren't saved.", color = c.muted, fontSize = 12.sp, lineHeight = 16.sp)
            }
            Spacer(Modifier.width(10.dp))
            Switch(faces, onCheckedChange = { want ->
                if (want && !cameraOk()) askCamera.launch(Manifest.permission.CAMERA)
                else { faces = want; prefs.watchFaces = want; if (want && prefs.enabled) { PrivacyScreen.set(ctx, false); PrivacyScreen.set(ctx, true) } else PrivacyScreen.refresh(ctx) }
            })
        }
        AnimatedVisibility(faces, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Text("It uses the front camera a few times a second while the screen is on, so Android shows its camera dot. When another app needs the camera, Defender lets go.",
                color = c.faint, fontSize = 11.5.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 6.dp))
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Black out when it turns away", color = c.ink, fontSize = 13.5.sp)
                Text("Tilt the phone left or right, towards someone else, and the screen goes black until you turn it back.", color = c.muted, fontSize = 12.sp, lineHeight = 16.sp)
            }
            Spacer(Modifier.width(10.dp))
            Switch(tilt, onCheckedChange = { tilt = it; prefs.tiltHide = it; PrivacyScreen.refresh(ctx) })
        }
        AnimatedVisibility(tilt, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TILT_CHOICES.forEach { (d, label) -> Chip("$label, $d°", degrees == d) { degrees = d; prefs.tiltDegrees = d; PrivacyScreen.refresh(ctx) } }
            }
        }
        Text("The Galaxy S26 does this in the screen itself, aiming its pixels straight ahead. Other phones can't aim their pixels, so Privacy Screen darkens the picture instead, without blurring it. Android draws the status bar, notification pop-ups and the lock screen above every app, so those stay as they are.",
            color = c.faint, fontSize = 11.5.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 12.dp))
    }
}

/**
 * A small phone that turns slowly from side to side: filtered while it faces you, darker while a second face drifts
 * past (with onlooker watch on), black once it turns past the angle you chose. Grey placeholder lines, not content.
 */
@Composable
private fun PrivacyPreview(strength: Float, tilt: Boolean, degrees: Int, faces: Boolean) {
    val c = LocalGlass.current
    val turn by rememberInfiniteTransition(label = "turn").animateFloat(-42f, 42f, infiniteRepeatable(tween(3600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "turn-angle")
    val black by animateFloatAsState(if (tilt && abs(turn) > degrees) 1f else 0f, tween(220), label = "black")
    // A second face drifts in from the side and away again, every few seconds.
    val drift by rememberInfiniteTransition(label = "onlooker").animateFloat(0f, 1f, infiniteRepeatable(tween(7000, easing = LinearEasing)), label = "onlooker-t")
    val looking = faces && drift in 0.35f..0.65f && !(tilt && abs(turn) > degrees)
    val shade by animateFloatAsState(if (looking) 1f else 0f, tween(if (looking) 300 else 600), label = "shade")
    Box(Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(18.dp)), contentAlignment = Alignment.Center) {
        if (faces) {
            // The onlooker: a simple head-and-shoulders mark drifting past behind the phone.
            val x = (drift * 2f - 1f) * 130f
            Canvas(Modifier.size(34.dp, 40.dp).graphicsLayer { translationX = x * density; alpha = if (drift in 0.2f..0.8f) 0.9f else 0f }.align(Alignment.TopCenter).padding(top = 2.dp)) {
                drawCircle(c.muted.copy(alpha = 0.7f), radius = size.width * 0.22f, center = Offset(size.width / 2f, size.height * 0.3f))
                drawRoundRect(c.muted.copy(alpha = 0.5f), Offset(size.width * 0.18f, size.height * 0.58f), Size(size.width * 0.64f, size.height * 0.42f), CornerRadius(size.width * 0.3f))
            }
        }
        Canvas(Modifier.size(84.dp, 156.dp).graphicsLayer { rotationY = turn; cameraDistance = 12f * density }) {
            val r = CornerRadius(14.dp.toPx())
            drawRoundRect(Color(0xFF0B1230), cornerRadius = r)
            val pad = 9.dp.toPx(); val w = size.width - pad * 2
            drawRoundRect(Color(0xFFEAF2FF), Offset(pad, pad), Size(w, size.height - pad * 2), CornerRadius(8.dp.toPx()))
            // Placeholder lines standing in for whatever is on the screen.
            var y = pad + 10.dp.toPx()
            listOf(0.8f, 0.55f, 0.95f, 0.7f, 0.85f, 0.4f, 0.9f, 0.6f).forEach { f ->
                drawRoundRect(Color(0xFF8FA3CC), Offset(pad + 7.dp.toPx(), y), Size((w - 14.dp.toPx()) * f, 5.dp.toPx()), CornerRadius(3.dp.toPx())); y += 13.dp.toPx()
            }
            // The filter: a smooth veil, darker edges, and a deeper shade while someone else is looking.
            drawRoundRect(Color.Black.copy(alpha = 0.65f * strength), cornerRadius = r)
            drawRoundRect(Brush.radialGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f * strength)), center = center, radius = size.height * 0.7f), cornerRadius = r)
            if (shade > 0f) drawRoundRect(Color.Black.copy(alpha = 0.8f * shade), cornerRadius = r)
            if (black > 0f) {
                drawRoundRect(Color.Black.copy(alpha = black), cornerRadius = r)
                drawCircle(c.cyan.copy(alpha = black), radius = 13.dp.toPx(), center = center, style = Stroke(2.dp.toPx()))
            }
        }
        Text(when { tilt && abs(turn) > degrees -> "Turned away: black"; looking -> "Someone else looking: darker"; else -> "Facing you: filtered" }, color = c.muted, fontSize = 11.5.sp,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp))
    }
}

/** Call Guard: whether Android lets Defender screen calls, how strict it is, your lists, and what it stopped. */
@Composable
fun CallGuardCard(s: DefenderState, tick: Int) {
    val c = LocalGlass.current
    val ctx = LocalContext.current
    val prefs = remember { CallGuardPrefs(ctx) }
    var screener by remember(tick) { mutableStateOf(CallGuard.isScreener(ctx)) }
    var level by remember { mutableStateOf(prefs.level) }
    var hidden by remember { mutableStateOf(prefs.blockHidden) }
    var notify by remember { mutableStateOf(prefs.notify) }
    var textBack by remember(tick) { mutableStateOf(prefs.textBack && CallGuard.canText(ctx)) }
    var version by remember { mutableIntStateOf(0) }
    val stopped = remember(tick, version) { prefs.stopped }
    val blocked = remember(tick, version) { prefs.blocked.sorted() }
    val allowed = remember(tick, version) { prefs.allowed.sorted() }
    var entry by remember { mutableStateOf("") }
    val role = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { screener = CallGuard.isScreener(ctx) }
    val sms = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> textBack = ok; prefs.textBack = ok }

    GlassCard(Modifier.fillMaxWidth().animateContentSize(), tint = if (screener && level != GuardLevel.OFF) c.good else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(Icons.Default.Call, c.good, 38)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Call Guard", color = c.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(when {
                    !screener -> "Off: Android hasn't let Defender screen calls"
                    level == GuardLevel.OFF -> "Only stops numbers you've blocked"
                    else -> "Stops suspected scam calls before they ring"
                }, color = c.muted, fontSize = 12.5.sp)
            }
        }
        AnimatedVisibility(!screener, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column {
                Text("Make Rovian Defender your caller ID and spam app. Android then asks it about each call from a number that isn't in your contacts, before your phone rings. Your contacts always ring.",
                    color = c.ink, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 10.dp))
                Spacer(Modifier.height(8.dp))
                if (android.os.Build.VERSION.SDK_INT >= 29) GlassButton("Turn on Call Guard", { CallGuard.requestScreener(ctx)?.let { role.launch(it) } })
                else Text("Call Guard needs Android 10 or newer. On this phone only your dialer app can screen calls.",
                    color = c.muted, fontSize = 12.5.sp, lineHeight = 17.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Protection", color = c.faint, fontSize = 12.sp)
        Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GuardLevel.entries.forEach { l -> Chip(l.label, level == l) { level = l; prefs.level = l } }
        }
        AnimatedContent(level, transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) }, label = "level") { l ->
            Text(l.blurb, color = c.muted, fontSize = 12.5.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 6.dp))
        }
        GuardToggle("Stop hidden numbers", "Callers who hide their number. Some doctors and banks call this way.", hidden) { hidden = it; prefs.blockHidden = it }
        GuardToggle("Tell me when a call is stopped", "A quiet notification, no sound.", notify) { notify = it; prefs.notify = it }
        GuardToggle("Text them back", "Sends: \u201c${CallGuard.TEXT_BACK}\u201d Never to a faked or hidden number, at most once a day each. A text costs what your plan charges and tells the caller your number is in use.", textBack) { want ->
            if (want && !CallGuard.canText(ctx)) sms.launch(Manifest.permission.SEND_SMS) else { textBack = want; prefs.textBack = want }
        }

        Spacer(Modifier.height(14.dp))
        Text("Block a number", color = c.faint, fontSize = 12.sp)
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(entry, { entry = it.filter { ch -> ch.isDigit() || ch == '+' || ch == ' ' }.take(20) }, Modifier.weight(1f),
                placeholder = { Text("+27 82 555 0100", fontSize = 13.sp) }, singleLine = true, shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
            Spacer(Modifier.width(8.dp))
            GlassButton("Block", { if (entry.count { it.isDigit() } >= 3) { prefs.block(entry); entry = ""; version++ } }, quiet = true)
        }
        blocked.forEach { n -> NumberRow(n, "Blocked", "Unblock") { prefs.unblock(n); version++ } }
        allowed.forEach { n -> NumberRow(n, "Always rings", "Remove") { prefs.disallow(n); version++ } }

        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Stopped calls", color = c.faint, fontSize = 12.sp, modifier = Modifier.weight(1f))
            if (stopped.isNotEmpty()) Text("Clear", color = c.cyan, fontSize = 12.5.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { prefs.clearStopped(); version++ }.padding(6.dp))
        }
        if (stopped.isEmpty()) Text(if (screener) "None yet." else "Turn on Call Guard to start.", color = c.muted, fontSize = 12.5.sp, modifier = Modifier.padding(top = 4.dp))
        stopped.take(6).forEach { st ->
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(st.number ?: "Hidden number", color = c.ink, fontSize = 13.5.sp)
                    Text("${st.reason.title} · ${ago(st.time)}${if (st.textedBack) " · texted" else ""}", color = c.muted, fontSize = 11.5.sp)
                }
                st.number?.let { n -> Text("Let through", color = c.cyan, fontSize = 13.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { prefs.allow(n); version++ }.padding(6.dp)) }
            }
        }
        Text("Android doesn't let any app speak into a phone call, so Rovian Defender can't answer a scammer for you. It stops the call before your phone rings, and can text the caller if you turn that on.",
            color = c.faint, fontSize = 11.5.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 12.dp))
    }
}

@Composable
private fun GuardToggle(title: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val c = LocalGlass.current
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = c.ink, fontSize = 13.5.sp)
            Text(detail, color = c.muted, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Spacer(Modifier.width(10.dp))
        Switch(on, onCheckedChange = onChange)
    }
}

@Composable
private fun NumberRow(number: String, what: String, action: String, onAction: () -> Unit) {
    val c = LocalGlass.current
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(number, color = c.ink, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
        Text(what, color = c.muted, fontSize = 11.5.sp)
        Spacer(Modifier.width(8.dp))
        Text(action, color = c.cyan, fontSize = 13.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onAction).padding(6.dp))
    }
}
