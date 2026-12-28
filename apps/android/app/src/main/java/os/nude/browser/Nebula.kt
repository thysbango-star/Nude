@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package os.nude.browser

import os.rovian.core.Security

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONObject

private enum class NebulaSection(val label: String) { ASK("Ask"), CHATS("Chats"), SPACES("Spaces"), MODES("Modes") }

private data class Quick(val label: String, val prompt: String, val page: Boolean)

private val QUICK = mapOf(
    "shopping" to listOf(
        Quick("Smart Compare", "Compare the main products on this page: price, quality signals, ratings and value. Recommend the best pick and why. Use product cards.", true),
        Quick("Mix & Match", "Give me outfit or combination ideas using the item I'm looking at and other items on this page.", true),
        Quick("Price Pulse", "Find the cheapest option on this page. Is anything on sale? Point out the best value.", true),
    ),
    "research" to listOf(
        Quick("Key facts", "List the key facts and claims on this page, with which parts are supported by evidence.", true),
        Quick("Fact-check", "Which claims on this page might be misleading or need verification?", true),
    ),
    "study" to listOf(
        Quick("Study guide", "Create a study guide from this page: key ideas, definitions and a short summary.", true),
        Quick("Quiz me", "Make 5 quiz questions (with answers at the end) from this page.", true),
    ),
    "focus" to listOf(Quick("TL;DR", "TL;DR of this page in 2 sentences.", true)),
    "everyday" to listOf(
        Quick("Summarise", "Summarise this page in five points.", true),
        Quick("Explain simply", "Explain this page like I'm in Grade 8.", true),
        Quick("Is this safe?", "Is this website safe?", false),
    ),
)

private val MODE_INFO = listOf(
    "everyday" to ("Everyday" to "Summaries, explanations and quick answers."),
    "shopping" to ("Shopping" to "Smart Compare, Mix & Match and Price Pulse."),
    "research" to ("Research" to "Key facts, sources and fact-checks."),
    "study" to ("Study" to "Study guides, notes and quizzes."),
    "focus" to ("Focus" to "Short answers about the page you're on."),
)

/** Nebula 3.6's glossy orb: a lit blue sphere with a slow light turning inside it, and a soft breathing glow. */
@Composable
internal fun NebulaOrb(size: androidx.compose.ui.unit.Dp, spinning: Boolean = true, glow: Boolean = false) {
    val t = rememberInfiniteTransition(label = "orb")
    val a by t.animateFloat(0f, 360f, infiniteRepeatable(tween(if (spinning) 6000 else 14000, easing = LinearEasing)), label = "a")
    val breathe by t.animateFloat(0.75f, 1f, infiniteRepeatable(tween(2500, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "b")
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        if (glow) Box(Modifier.requiredSize(size * 1.6f).graphicsLayer { alpha = breathe; scaleX = 0.92f + 0.08f * breathe; scaleY = 0.92f + 0.08f * breathe }
            .background(Brush.radialGradient(listOf(NebulaBlue.copy(alpha = 0.32f), NebulaBlue.copy(alpha = 0f))), CircleShape))
        Box(Modifier.fillMaxSize().clip(CircleShape).drawBehind {
            val r = this.size.minDimension / 2f
            // The sphere, lit from the top left.
            drawCircle(Brush.radialGradient(
                0f to Color.White, 0.16f to Color(0xFFA8C6FF), 0.5f to NebulaBlue, 1f to Color(0xFF0B2C96),
                center = androidx.compose.ui.geometry.Offset(this.size.width * 0.34f, this.size.height * 0.28f), radius = r * 2f))
            // A slow light turning inside.
            rotate(a) {
                drawCircle(Brush.sweepGradient(listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = 0.32f), Color.White.copy(alpha = 0f),
                    Color(0xFF8CB4FF).copy(alpha = 0.38f), Color.White.copy(alpha = 0f))), radius = r)
            }
            // Shade at the bottom right, and the shine.
            drawCircle(Brush.radialGradient(listOf(Color.Transparent, Color(0xFF041250).copy(alpha = 0.45f)),
                center = androidx.compose.ui.geometry.Offset(this.size.width * 0.4f, this.size.height * 0.35f), radius = r * 1.25f))
            drawOval(Color.White.copy(alpha = 0.5f), topLeft = androidx.compose.ui.geometry.Offset(this.size.width * 0.2f, this.size.height * 0.13f),
                size = androidx.compose.ui.geometry.Size(this.size.width * 0.32f, this.size.height * 0.15f))
        })
    }
}

internal val NebulaBlue = Color(0xFF1F6BFF)

/**
 * Nebula as a calm panel over the page, in Nebula 3.6's look: the glossy orb, round pills and the Nebula composer.
 * It grows out of its button (bottom right); a slow blue light runs round its edge, brighter while Nebula works;
 * the page behind frosts over on Android 12+.
 */
@Composable
internal fun NebulaOverlay(browser: Browser, visible: Boolean, onDismiss: () -> Unit) {
    val tab = browser.active
    // Matte glass: frost the live page behind Nebula (RenderEffect needs Android 12).
    LaunchedEffect(visible, tab?.id) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            browser.tabs.forEach { it.webView?.setRenderEffect(null) }
            if (visible) tab?.webView?.setRenderEffect(RenderEffect.createBlurEffect(48f, 48f, Shader.TileMode.CLAMP))
        }
    }
    val scrim by animateFloatAsState(if (visible) 1f else 0f, tween(220), label = "scrim")
    if (scrim > 0f) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = scrim }.background(Color.Black.copy(alpha = 0.28f))
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss))
    }
    AnimatedVisibility(
        visible,
        enter = scaleIn(spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow), initialScale = 0.6f, transformOrigin = TransformOrigin(0.92f, 1f)) + fadeIn(tween(160)),
        exit = scaleOut(tween(150), targetScale = 0.9f, transformOrigin = TransformOrigin(0.92f, 1f)) + fadeOut(tween(130)),
    ) {
        NebulaPanel(browser, onDismiss)
    }
}

private val QUICK_ICONS = mapOf(
    "Summarise" to Icons.Default.List, "Explain simply" to Icons.Default.Info, "Is this safe?" to Icons.Default.Lock,
    "Smart Compare" to Icons.Default.Menu, "Mix & Match" to Icons.Default.Favorite, "Price Pulse" to Icons.Default.ShoppingCart,
    "Key facts" to Icons.Default.CheckCircle, "Fact-check" to Icons.Default.Search, "Study guide" to Icons.Default.Create,
    "Quiz me" to Icons.Default.Done, "TL;DR" to Icons.Default.Star,
)

@Composable
private fun NebulaPanel(browser: Browser, onDismiss: () -> Unit) {
    val store = browser.store
    val scope = rememberCoroutineScope()
    val tab = browser.active
    val activity = LocalContext.current as MainActivity
    val nudeApp = LocalContext.current.applicationContext as NudeApplication
    val accounts = nudeApp.accounts
    val groq = nudeApp.groq
    val chats = nudeApp.chats
    LaunchedEffect(accounts.current?.id) { chats.sync() }
    val dark = when (store.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val messages = remember { NebulaMemory.messages }
    var input by remember { mutableStateOf("") }
    var sharePage by remember(tab?.id) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var section by remember { mutableStateOf(NebulaSection.ASK) }
    var mode by remember { mutableStateOf(store.mode) }
    var speed by remember { mutableStateOf(store.nebulaSpeed) }
    var flare by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(900); flare = false }
    val listState = rememberLazyListState()
    val web = tab != null && tab.url.startsWith("http") && !tab.isHome
    val host = tab?.url?.let { Omnibox.host(it).removePrefix("www.") }.orEmpty()

    fun send(text: String) {
        if (text.isBlank() || busy) return
        section = NebulaSection.ASK
        messages += ChatMessage("user", text.trim())
        input = ""
        busy = true
        scope.launch {
            val sources = mutableListOf<JSONObject>()
            val used = mutableListOf<String>()
            val wv = tab?.webView
            if (sharePage && tab != null && wv != null && tab.url.startsWith("http")) {
                val (title, body) = NudeAi.pageText(wv)
                sources += JSONObject().put("id", "S1").put("kind", "page").put("title", title).put("url", tab.url).put("content", body)
                val v = Security.analyze(tab.url, store.level)
                sources += JSONObject().put("id", "S2").put("kind", "security").put("title", "Rovian Defender site check").put("url", tab.url)
                    .put("content", JSONObject().put("action", v.action.name).put("confirmed", v.confirmed).put("signals", v.signals.joinToString("; ") { it.message }).toString())
                used += title
            }
            val useGroq = groq.hasKey && (store.nebulaEngine == "groq" || store.aiGateway.isBlank())
            if (!useGroq && store.aiGateway.isBlank()) {
                val local = NudeAi.localAnswer(text, tab?.url, store.level)
                messages += if (local != null) ChatMessage("assistant", local, note = "Answered on your phone by Rovian Defender.")
                else ChatMessage("assistant", "Nebula isn't set up yet. Add your Groq key in Settings → Nebula (free at console.groq.com), the same engine as the Nebula app. Safety questions like \"Is this website safe?\" work without it.", error = true)
                busy = false
                return@launch
            }
            messages += ChatMessage("assistant", "", sources = used)
            val idx = messages.lastIndex
            val onDelta: (String) -> Unit = { delta -> activity.runOnUiThread { if (idx < messages.size) messages[idx] = messages[idx].copy(text = messages[idx].text + delta) } }
            val r = if (useGroq) groq.ask(messages.dropLast(1), sources, mode, speed, onDelta)
                else NudeAi.ask(store.aiGateway, store.serviceToken, messages.dropLast(1), sources, mode = mode, speed = speed, onDelta = onDelta)
            r.onFailure { e ->
                val local = NudeAi.localAnswer(text, tab?.url, store.level)
                if (idx < messages.size) messages[idx] = if (local != null) ChatMessage("assistant", local, note = "Answered on your phone — Nebula isn't reachable.")
                else ChatMessage("assistant", "Nebula isn't reachable (${e.message}).", error = true)
            }
            // Saved and synced to your other devices, except in private tabs.
            if (r.isSuccess && tab?.isPrivate != true) NebulaMemory.chatId = chats.save(NebulaMemory.chatId, messages.toList())
            busy = false
        }
    }

    fun nextMode() {
        val keys = MODE_INFO.map { it.first }
        mode = keys[(keys.indexOf(mode) + 1).mod(keys.size)]
        store.mode = mode
        browser.toast = "${MODE_INFO.first { it.first == mode }.second.first} mode: ${MODE_INFO.first { it.first == mode }.second.second}"
    }

    LaunchedEffect(Unit) { NebulaMemory.pending?.let { NebulaMemory.pending = null; send(it) } }
    LaunchedEffect(messages.size, messages.lastOrNull()?.text?.length) { if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex) }

    val bg = if (dark) Color(0xFF0D0C0B) else Color(0xFFF2F1EF)
    val ink = if (dark) Color(0xFFF5F2EF) else Color(0xFF141312)
    val sub = ink.copy(alpha = 0.6f)
    val glassFill = if (dark) Color(0xFF1C1B1A).copy(alpha = 0.92f) else Color.White.copy(alpha = 0.92f)
    val glassEdge = if (dark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f)
    val chip = ink.copy(alpha = if (dark) 0.10f else 0.06f)
    val modeName = MODE_INFO.firstOrNull { it.first == mode }?.second?.first ?: "Everyday"
    // The calm blue light round the edge (Nebula 3.6's rim): one lap in 14 s, brighter while Nebula works.
    val rimT = rememberInfiniteTransition(label = "rim")
    val angle by rimT.animateFloat(0f, 360f, infiniteRepeatable(tween(14000, easing = LinearEasing)), label = "angle")
    val rim by animateFloatAsState(if (busy || flare) 1f else 0.45f, tween(500), label = "rimAlpha")
    val drift by rimT.animateFloat(0f, 1f, infiniteRepeatable(tween(18000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "drift")

    Box(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(10.dp)
            .drawBehind {
                rotate(angle) {
                    drawRoundRect(Brush.sweepGradient(listOf(NebulaBlue.copy(alpha = 0f), NebulaBlue.copy(alpha = 0f), Color(0xFF5C93FF), Color.White, NebulaBlue.copy(alpha = 0f)), center),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(36.dp.toPx()), style = Stroke(2.dp.toPx()), alpha = rim)
                }
            }
            .padding(1.5.dp)
            .clip(RoundedCornerShape(34.dp)).background(bg)
            .drawBehind {
                // A soft blue glow drifting low in the panel.
                drawCircle(Brush.radialGradient(listOf(NebulaBlue.copy(alpha = 0.14f), NebulaBlue.copy(alpha = 0f)),
                    center = androidx.compose.ui.geometry.Offset(size.width * (0.1f + 0.3f * drift), size.height * 0.95f), radius = size.width * 0.55f),
                    radius = size.width * 0.55f, center = androidx.compose.ui.geometry.Offset(size.width * (0.1f + 0.3f * drift), size.height * 0.95f))
            }
            .border(1.dp, glassEdge, RoundedCornerShape(34.dp)),
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp)) {
            // Header: mode, the three sections, close.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(42.dp).clip(CircleShape).background(chip).clickable { nextMode() }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Menu, "Mode: $modeName", tint = ink, modifier = Modifier.size(20.dp))
                }
                Box(Modifier.weight(1f).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                    Row(Modifier.wrapContentWidth(unbounded = true).clip(RoundedCornerShape(22.dp)).background(glassFill).border(1.dp, glassEdge, RoundedCornerShape(22.dp)).padding(4.dp)) {
                        listOf(NebulaSection.ASK, NebulaSection.CHATS, NebulaSection.SPACES).forEach { s ->
                            val on = s == section
                            val lens by animateFloatAsState(if (on) 1f else 0f, tween(260), label = "seg")
                            Box(Modifier.clip(RoundedCornerShape(18.dp)).background(ink.copy(alpha = (if (dark) 0.14f else 0.07f) * lens)).clickable { section = s }
                                .padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text(s.label, color = if (on) ink else sub, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
                if (messages.isNotEmpty()) {
                    Box(Modifier.size(44.dp).clip(CircleShape).clickable { messages.clear(); NebulaMemory.chatId = null; section = NebulaSection.ASK }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Edit, "New conversation", tint = sub, modifier = Modifier.size(19.dp))
                    }
                }
                Box(Modifier.size(42.dp).clip(CircleShape).background(chip).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Close, "Close Nebula", tint = sub, modifier = Modifier.size(18.dp))
                }
            }

            AnimatedContent(section, Modifier.weight(1f).padding(top = 12.dp), transitionSpec = {
                (fadeIn(tween(220, 60)) + slideInVertically(tween(300, easing = FastOutSlowInEasing)) { it / 16 }) togetherWith fadeOut(tween(120))
            }, label = "section") { s ->
                when (s) {
                    NebulaSection.ASK -> if (messages.isEmpty()) Column(Modifier.fillMaxSize()) {
                        Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            var shown by remember { mutableStateOf(false) }
                            LaunchedEffect(Unit) { shown = true }
                            val p by animateFloatAsState(if (shown) 1f else 0f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessLow), label = "orbIn")
                            Box(Modifier.graphicsLayer { alpha = p; scaleX = 0.8f + 0.2f * p; scaleY = 0.8f + 0.2f * p }) { NebulaOrb(150.dp, spinning = false, glow = true) }
                            Spacer(Modifier.height(26.dp))
                            Text(if (web) "Ask about this page" else accounts.current?.let { "Hi ${it.firstName}, I'm Nebula" } ?: "Hi, I'm Nebula",
                                fontSize = 22.sp, fontWeight = FontWeight.Bold, color = ink)
                            Box(Modifier.padding(top = 8.dp).clip(RoundedCornerShape(15.dp)).background(NebulaBlue.copy(alpha = 0.10f)).clickable { nextMode() }.padding(horizontal = 12.dp, vertical = 6.dp)) {
                                Text("$modeName mode", color = if (dark) Color(0xFF5C93FF) else Color(0xFF1A5CE6), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (!web) Text("Open a page and I can read it when you ask.", color = sub, fontSize = 13.5.sp, modifier = Modifier.padding(top = 10.dp))
                        }
                        val quick = (QUICK[mode] ?: QUICK.getValue("everyday")).filter { !it.page || web }
                        quick.chunked(2).forEach { row ->
                            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                row.forEach { q ->
                                    Row(Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(26.dp)).background(glassFill).border(1.dp, glassEdge, RoundedCornerShape(26.dp))
                                        .clickable { sharePage = q.page; send(q.prompt) }.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(QUICK_ICONS[q.label] ?: Icons.Default.Star, null, tint = NebulaBlue, modifier = Modifier.size(19.dp))
                                        Spacer(Modifier.width(10.dp))
                                        Text(q.label, color = ink, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    } else LazyColumn(Modifier.fillMaxSize(), state = listState, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        itemsIndexed(messages) { i, m -> NebulaMessage(m, ink, sub, glassFill, glassEdge, busy && i == messages.lastIndex) }
                        item { Spacer(Modifier.height(4.dp)) }
                    }
                    NebulaSection.CHATS -> ChatsView(chats, accounts.current != null, ink, sub, glassFill, onOpen = { c ->
                        messages.clear(); messages.addAll(c.messages); NebulaMemory.chatId = c.id; section = NebulaSection.ASK
                    }, onDelete = { c -> scope.launch { chats.remove(c.id); if (NebulaMemory.chatId == c.id) { NebulaMemory.chatId = null; messages.clear() } } })
                    NebulaSection.SPACES -> SpacesView(browser, ink, sub, glassFill, onPick = { t -> browser.activeId = t.id; onDismiss() })
                    NebulaSection.MODES -> Box(Modifier.fillMaxSize())
                }
            }

            // Share this page: a plain switch, so you always know what Nebula can see.
            if (web) Row(Modifier.fillMaxWidth().padding(top = 12.dp, start = 4.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(22.dp).clip(RoundedCornerShape(7.dp)).background(Color(0xFF1A5CE6)), contentAlignment = Alignment.Center) {
                    Text(host.take(1).uppercase(), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(8.dp))
                Text(if (sharePage) "Nebula can see $host" else "Share $host with Nebula", Modifier.weight(1f), color = sub, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Switch(sharePage, { sharePage = it }, colors = SwitchDefaults.colors(checkedTrackColor = NebulaBlue, checkedThumbColor = Color.White, checkedBorderColor = NebulaBlue))
            }

            // The Nebula composer.
            Row(Modifier.fillMaxWidth().padding(top = 8.dp).height(62.dp).clip(RoundedCornerShape(31.dp)).background(glassFill).border(1.dp, glassEdge, RoundedCornerShape(31.dp)).padding(7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.height(48.dp).clip(RoundedCornerShape(24.dp)).background(chip).clickable {
                    speed = when (speed) { "auto" -> "fast"; "fast" -> "thorough"; else -> "auto" }
                    store.nebulaSpeed = speed
                    browser.toast = mapOf("auto" to "Auto: fast for chat, deep when you share a page", "fast" to "Fast answers", "thorough" to "Deep answers: slower, more careful").getValue(speed)
                }.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                    Text(mapOf("auto" to "Auto", "fast" to "Fast", "thorough" to "Deep").getValue(speed), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ink)
                }
                Box(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    if (input.isEmpty()) Text(if (sharePage) "Ask about this page" else "Ask Nebula", color = sub, fontSize = 16.5.sp)
                    BasicTextField(input, { input = it }, Modifier.fillMaxWidth(), textStyle = androidx.compose.ui.text.TextStyle(color = ink, fontSize = 16.5.sp), cursorBrush = SolidColor(NebulaBlue), maxLines = 4)
                }
                val canSend = input.isNotBlank() && !busy
                val sendScale by animateFloatAsState(if (canSend) 1f else 0.9f, spring(dampingRatio = 0.6f), label = "send")
                Box(Modifier.size(48.dp).graphicsLayer { scaleX = sendScale; scaleY = sendScale }.clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(Color(0xFF5C93FF), NebulaBlue, Color(0xFF1A4FD0))), alpha = if (canSend) 1f else 0.4f)
                    .clickable(enabled = canSend) { send(input) }, contentAlignment = Alignment.Center) {
                    if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                    else Icon(Icons.Default.KeyboardArrowUp, "Send", tint = Color.White, modifier = Modifier.size(22.dp))
                }
            }
            Text("Nebula only sees what you share. It can make mistakes.", fontSize = 11.sp, color = sub, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp))
        }
    }
}

@Composable
private fun NebulaMessage(m: ChatMessage, ink: Color, sub: Color, card: Color, edge: Color, streaming: Boolean) {
    val mine = m.role == "user"
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    // Each message rises in when it arrives.
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val p by animateFloatAsState(if (shown) 1f else 0f, tween(280, easing = FastOutSlowInEasing), label = "msg")
    Column(Modifier.fillMaxWidth().graphicsLayer { alpha = p; translationY = (1 - p) * 24f }) {
        if (mine) {
            Box(Modifier.align(Alignment.End).widthIn(max = 300.dp).clip(RoundedCornerShape(22.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFF5C93FF), NebulaBlue, Color(0xFF1A4FD0)))).padding(horizontal = 16.dp, vertical = 11.dp)) {
                Text(m.text, color = Color.White, fontSize = 15.5.sp, lineHeight = 21.sp)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NebulaOrb(28.dp, spinning = streaming)
                if (m.text.isEmpty()) Text("Thinking…", color = sub, fontSize = 15.sp, modifier = Modifier.padding(start = 10.dp))
            }
            if (m.text.isNotEmpty()) Column(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(card).border(1.dp, edge, RoundedCornerShape(24.dp)).padding(16.dp)) {
                Text(markdown(m.text), color = if (m.error) MaterialTheme.colorScheme.error else ink, fontSize = 15.sp, lineHeight = 22.sp)
                if (m.sources.isNotEmpty()) FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    m.sources.forEachIndexed { i, src ->
                        Row(Modifier.clip(RoundedCornerShape(15.dp)).background(ink.copy(alpha = 0.06f)).padding(start = 6.dp, end = 10.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(18.dp).clip(CircleShape).background(NebulaBlue), contentAlignment = Alignment.Center) { Text("${i + 1}", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                            Spacer(Modifier.width(6.dp))
                            Text(src.take(36), color = ink, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                } else if (!m.error && !streaming) Text("No page content was shared.", fontSize = 11.5.sp, color = sub, modifier = Modifier.padding(top = 8.dp))
                m.note?.let { Text(it, fontSize = 11.5.sp, color = sub, modifier = Modifier.padding(top = 6.dp)) }
                if (!streaming && !m.error) Row(Modifier.padding(top = 4.dp)) {
                    TextButton({ clip.setText(androidx.compose.ui.text.AnnotatedString(m.text)) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Copy", color = sub, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
}

/** Spaces on a phone: your open tabs, grouped by site, the current one highlighted in Nebula blue. */
@Composable
private fun SpacesView(browser: Browser, ink: Color, sub: Color, card: Color, onPick: (Tab) -> Unit) {
    val groups = browser.tabs.groupBy { if (it.isHome || !it.url.startsWith("http")) "New tabs" else Omnibox.host(it.url).removePrefix("www.") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        groups.entries.forEachIndexed { gi, (name, tabs) ->
            val current = tabs.any { it.id == browser.activeId }
            var shown by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { kotlinx.coroutines.delay(gi * 40L); shown = true }
            val p by animateFloatAsState(if (shown) 1f else 0f, tween(280, easing = FastOutSlowInEasing), label = "space")
            Column(Modifier.fillMaxWidth().graphicsLayer { alpha = p; translationY = (1 - p) * 30f }.clip(RoundedCornerShape(24.dp))
                .background(if (current) NebulaBlue else card).padding(vertical = 8.dp)) {
                val c = if (current) Color.White else ink
                Text(name, fontWeight = FontWeight.SemiBold, color = c.copy(alpha = 0.8f), modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                tabs.forEach { t ->
                    Row(Modifier.fillMaxWidth().clickable { onPick(t) }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(t.title.ifBlank { t.url }, Modifier.weight(1f), color = c, fontWeight = if (t.id == browser.activeId) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(Icons.Default.Close, "Close tab", Modifier.size(18.dp).clip(CircleShape).clickable { browser.closeTab(t) }, tint = c.copy(alpha = 0.5f))
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** Keeps the conversation while Nebula is closed and reopened. */
internal object NebulaMemory {
    val messages = mutableStateListOf<ChatMessage>()
    /** A question typed in the address bar, sent when Nebula opens. */
    var pending: String? = null
    /** The saved chat the current conversation belongs to, or null for a new one. */
    var chatId: String? = null
}

@Composable
private fun ChatsView(chats: NebulaChats, signedIn: Boolean, ink: Color, sub: Color, card: Color, onOpen: (SavedChat) -> Unit, onDelete: (SavedChat) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(if (signedIn) "Your conversations from Nude on every device and the Nebula app." else "Saved on this phone. Sign in with your Nude ID to see them on your computer too.",
                color = sub, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp))
        }
        if (chats.chats.isEmpty()) item { Text("No conversations yet.", color = sub, fontSize = 14.sp, modifier = Modifier.padding(top = 20.dp)) }
        items(chats.chats, key = { it.id }) { c ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(card).clickable { onOpen(c) }.padding(start = 12.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                NebulaOrb(30.dp, spinning = false)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.title, color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text("${chatSource(c.source)} · ${android.text.format.DateUtils.getRelativeTimeSpanString(c.updated)}", color = sub, fontSize = 12.sp)
                }
                IconButton({ onDelete(c) }) { Icon(Icons.Default.Delete, "Delete conversation", tint = sub) }
            }
        }
    }
}

private fun chatSource(s: String) = when (s) {
    "nude-android" -> "Nude on this phone"; "nude-desktop" -> "Nude on your computer"
    "nebula-android", "nebula-desktop" -> "Nebula app"; else -> "Another device"
}
