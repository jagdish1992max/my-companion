package com.aicreatorlab.companion

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class Bubble(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val time: String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()),
    val isError: Boolean = false
)

data class SceneItem(
    val id: String,
    val title: String,
    val description: String,
    val prompt: String
)

private val MEMORY_TABS = listOf("Guard", "Self", "Cares", "Diary", "Plan", "People", "Wiki")

private val READY_SCENES = listOf(
    SceneItem("message_desk", "Message desk", "Drafts crisp replies for important messages and leaves the rest alone.", "Help me draft a short, polite reply to this message."),
    SceneItem("daily_profit", "Daily profit check", "Quickly summarizes today's earnings, petrol, and net profit.", "Calculate my daily net profit from the numbers I share."),
    SceneItem("meeting_notes", "Meeting notes", "Turns rough notes into clear minutes and action reminders.", "Turn these notes into crisp minutes and 3 action items."),
    SceneItem("reel_script", "Reel script helper", "Creates punchy 30-45 second Hinglish hooks and scripts.", "Write a 30-second Hinglish Reel script with a strong hook."),
    SceneItem("sub_cleanup", "Subscription cleanup", "Reviews recurring charges and lists what you can cancel.", "List subscriptions to keep vs cancel based on what I share.")
)

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        setContent {
            CompanionApp(
                onSpeak = { speakText(it) },
                onStopSpeak = { tts?.stop() }
            )
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("hi", "IN")
            ttsReady = true
        }
    }

    private fun speakText(text: String) {
        if (!ttsReady) return
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }
}

private object Prefs {
    private const val FILE = "my_companion_prefs"

    fun get(ctx: Context, key: String, def: String = ""): String =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(key, def) ?: def

    fun put(ctx: Context, key: String, value: String) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(key, value).apply()
    }

    fun getBool(ctx: Context, key: String, def: Boolean): Boolean =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(key, def)

    fun putBool(ctx: Context, key: String, value: Boolean) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(key, value).apply()
    }

    fun loadAdopted(ctx: Context): Set<String> {
        val raw = get(ctx, "adopted_scenes", "[]")
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.getString(it) }.toSet()
        }.getOrDefault(emptySet())
    }

    fun saveAdopted(ctx: Context, ids: Set<String>) {
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        put(ctx, "adopted_scenes", arr.toString())
    }
}

private suspend fun callGemini(
    apiKey: String,
    preferredModel: String,
    deepThinking: String, // Off, Auto, On
    memoryMap: Map<String, String>,
    activeScene: SceneItem?,
    history: List<Bubble>,
    userText: String
): String = withContext(Dispatchers.IO) {
    if (apiKey.isBlank()) {
        throw Exception("API key missing. Tap ⚙️ Settings and paste your Gemini key.")
    }

    val guard = memoryMap["Guard"].orEmpty().ifBlank { "Always ask before money, privacy, or destructive actions." }
    val self = memoryMap["Self"].orEmpty().ifBlank { "You are a warm, calm, friendly personal companion who speaks crisp Hinglish (Roman script)." }
    val memBlock = MEMORY_TABS.filter { it != "Guard" && it != "Self" }
        .mapNotNull { k -> memoryMap[k]?.takeIf { it.isNotBlank() }?.let { "$k: $it" } }
        .joinToString("\n")
    val sceneLine = activeScene?.let { "\nActive Scene: ${it.title} (${it.prompt})" }.orEmpty()

    val sys = """TOP PRIORITY GUARD: $guard
IDENTITY: $self$sceneLine
${if (memBlock.isNotBlank()) "MEMORY:\n$memBlock" else ""}
Reply naturally, concisely, and warmly."""

    val models = listOf(preferredModel, "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-2.5-flash-lite")
        .filter { it.isNotBlank() }
        .distinct()

    val contents = JSONArray()
    history.filter { !it.isError }.takeLast(6).forEach {
        contents.put(JSONObject().apply {
            put("role", if (it.isUser) "user" else "model")
            put("parts", JSONArray().put(JSONObject().put("text", it.text)))
        })
    }
    contents.put(JSONObject().apply {
        put("role", "user")
        put("parts", JSONArray().put(JSONObject().put("text", userText)))
    })

    var lastErr = "Could not connect to Gemini"
    for (model in models) {
        try {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/${URLEncoder.encode(model, "UTF-8")}:generateContent?key=${URLEncoder.encode(apiKey, "UTF-8")}"
            fun exec(sendThinking: Boolean): Pair<Int, String> {
                val payload = JSONObject().apply {
                    put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sys))))
                    put("contents", contents)
                    if (sendThinking) {
                        put("generationConfig", JSONObject().put("thinkingConfig", JSONObject().put("thinkingBudget", 0)))
                    }
                }
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 12000
                    readTimeout = 25000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
                OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.let { BufferedReader(InputStreamReader(it)).readText() } ?: ""
                conn.disconnect()
                return code to body
            }

            val tryOff = deepThinking == "Off"
            var (code, body) = exec(tryOff)
            if (code == 400 && tryOff) {
                val retry = exec(false)
                code = retry.first
                body = retry.second
            }
            if (code == 429 || code == 503 || code == 404) {
                lastErr = "$model returned HTTP $code"
                continue
            }
            if (code !in 200..299) {
                lastErr = "HTTP $code"
                continue
            }
            val text = JSONObject(body).optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text", "")
                .orEmpty()
                .trim()
            if (text.isNotBlank()) return@withContext text
        } catch (e: Exception) {
            lastErr = e.message ?: "Network error"
        }
    }
    throw Exception(lastErr)
}

@Composable
fun CompanionPet(petIndex: Int, speaking: Boolean, onTap: () -> Unit) {
    val infinite = rememberInfiniteTransition(label = "pet")
    val floatY by infinite.animateFloat(
        initialValue = -6f,
        targetValue = 6f,
        animationSpec = infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "float"
    )
    var blinking by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(3400)
            blinking = true
            delay(140)
            blinking = false
        }
    }

    Canvas(
        modifier = Modifier
            .size(126.dp)
            .offset(y = floatY.dp)
            .clickable { onTap() }
    ) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h * 0.56f
        val rad = w * 0.36f

        if (petIndex == 0) {
            // Golden Cat Ball (inspired by screenshot)
            val leftEar = Path().apply {
                moveTo(cx - rad * 0.78f, cy - rad * 0.32f)
                lineTo(cx - rad * 0.62f, cy - rad * 1.18f)
                lineTo(cx - rad * 0.16f, cy - rad * 0.72f)
                close()
            }
            val leftInner = Path().apply {
                moveTo(cx - rad * 0.65f, cy - rad * 0.45f)
                lineTo(cx - rad * 0.58f, cy - rad * 0.96f)
                lineTo(cx - rad * 0.30f, cy - rad * 0.68f)
                close()
            }
            val rightEar = Path().apply {
                moveTo(cx + rad * 0.78f, cy - rad * 0.32f)
                lineTo(cx + rad * 0.62f, cy - rad * 1.18f)
                lineTo(cx + rad * 0.16f, cy - rad * 0.72f)
                close()
            }
            val rightInner = Path().apply {
                moveTo(cx + rad * 0.65f, cy - rad * 0.45f)
                lineTo(cx + rad * 0.58f, cy - rad * 0.96f)
                lineTo(cx + rad * 0.30f, cy - rad * 0.68f)
                close()
            }
            drawPath(leftEar, Color(0xFFD2B263))
            drawPath(leftInner, Color(0xFFE0969E))
            drawPath(rightEar, Color(0xFFD2B263))
            drawPath(rightInner, Color(0xFFE0969E))

            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color(0xFFFFF3C2), Color(0xFFE4CA78), Color(0xFFB59A4B)),
                    center = Offset(cx - rad * 0.28f, cy - rad * 0.32f),
                    radius = rad * 1.45f
                ),
                radius = rad,
                center = Offset(cx, cy)
            )
            drawCircle(Color(0xFF8C7A3D).copy(alpha = 0.45f), rad, Offset(cx, cy), style = Stroke(3f))
        } else if (petIndex == 1) {
            // Soft Bunny Ball
            drawOval(Color(0xFFF1EFF7), Offset(cx - rad * 0.62f, cy - rad * 1.55f), Size(rad * 0.42f, rad * 1.05f))
            drawOval(Color(0xFFF2B6C4), Offset(cx - rad * 0.52f, cy - rad * 1.38f), Size(rad * 0.22f, rad * 0.68f))
            drawOval(Color(0xFFF1EFF7), Offset(cx + rad * 0.20f, cy - rad * 1.55f), Size(rad * 0.42f, rad * 1.05f))
            drawOval(Color(0xFFF2B6C4), Offset(cx + rad * 0.30f, cy - rad * 1.38f), Size(rad * 0.22f, rad * 0.68f))
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color(0xFFFFFFFF), Color(0xFFE9E6F5), Color(0xFFC5BEDB)),
                    center = Offset(cx - rad * 0.25f, cy - rad * 0.3f),
                    radius = rad * 1.45f
                ),
                radius = rad,
                center = Offset(cx, cy)
            )
        } else {
            // Sky Orb
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color(0xFFD6F3FF), Color(0xFF72B5F7), Color(0xFF4F46E5)),
                    center = Offset(cx - rad * 0.28f, cy - rad * 0.3f),
                    radius = rad * 1.45f
                ),
                radius = rad,
                center = Offset(cx, cy)
            )
        }

        // Eyes
        val eyeY = cy - rad * 0.12f
        val eyeOffset = rad * 0.36f
        if (blinking) {
            drawLine(Color(0xFF1F2433), Offset(cx - eyeOffset - 11f, eyeY), Offset(cx - eyeOffset + 11f, eyeY), 6f, StrokeCap.Round)
            drawLine(Color(0xFF1F2433), Offset(cx + eyeOffset - 11f, eyeY), Offset(cx + eyeOffset + 11f, eyeY), 6f, StrokeCap.Round)
        } else {
            drawOval(Color(0xFF1B2136), Offset(cx - eyeOffset - 13f, eyeY - 17f), Size(26f, 34f))
            drawOval(Color(0xFF1B2136), Offset(cx + eyeOffset - 13f, eyeY - 17f), Size(26f, 34f))
            drawCircle(Color.White, 6.5f, Offset(cx - eyeOffset - 3f, eyeY - 7f))
            drawCircle(Color.White, 6.5f, Offset(cx + eyeOffset - 3f, eyeY - 7f))
            drawCircle(Color(0xFF8FB8FF), 4f, Offset(cx - eyeOffset + 5f, eyeY + 8f))
            drawCircle(Color(0xFF8FB8FF), 4f, Offset(cx + eyeOffset + 5f, eyeY + 8f))
        }

        // Blush
        drawOval(Color(0xFFF29EA7).copy(alpha = 0.55f), Offset(cx - rad * 0.72f, cy + rad * 0.08f), Size(34f, 20f))
        drawOval(Color(0xFFF29EA7).copy(alpha = 0.55f), Offset(cx + rad * 0.72f - 34f, cy + rad * 0.08f), Size(34f, 20f))

        // Smile
        drawArc(
            color = Color(0xFF20222B),
            startAngle = 15f,
            sweepAngle = if (speaking) 150f else 145f,
            useCenter = false,
            topLeft = Offset(cx - rad * 0.28f, cy + rad * 0.06f),
            size = Size(rad * 0.56f, if (speaking) rad * 0.42f else rad * 0.30f),
            style = Stroke(width = 6f, cap = StrokeCap.Round)
        )
    }
}

@Composable
fun CompanionApp(onSpeak: (String) -> Unit, onStopSpeak: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var isLight by remember { mutableStateOf(Prefs.getBool(ctx, "light_mode", true)) }
    var stageMode by remember { mutableStateOf(false) } // false = Chat, true = Stage
    var keyboardMode by remember { mutableStateOf(false) }
    var petIndex by remember { mutableIntStateOf(0) }
    var ttsOn by remember { mutableStateOf(Prefs.getBool(ctx, "tts_on", true)) }

    var apiKey by remember { mutableStateOf(Prefs.get(ctx, "api_key", "")) }
    var modelName by remember { mutableStateOf(Prefs.get(ctx, "model", "gemini-3.5-flash-lite")) }
    var deepThinking by remember { mutableStateOf(Prefs.get(ctx, "deep_thinking", "Off")) }

    val memoryMap = remember {
        mutableStateMapOf<String, String>().apply {
            MEMORY_TABS.forEach { tab -> put(tab, Prefs.get(ctx, "mem_$tab", "")) }
        }
    }
    var adoptedIds by remember { mutableStateOf(Prefs.loadAdopted(ctx)) }
    var activeScene by remember { mutableStateOf<SceneItem?>(null) }

    // Modal overlay: null, "scenes", "memory", "selfcheck", "settings"
    var openSheet by remember { mutableStateOf<String?>(null) }

    var bubbles by remember { mutableStateOf(listOf(Bubble(isUser = false, text = "Hey! Main aapka companion hoon. Neeche 'Hold to talk' tap karo ya keyboard se likho. Top bar se Memory, Scenes aur Self-check khol sakte ho."))) }
    var input by remember { mutableStateOf("") }
    var thinking by remember { mutableStateOf(false) }

    val bgBrush = if (isLight) {
        Brush.verticalGradient(listOf(Color(0xFF83B1DB), Color(0xFFB3C7DC), Color(0xFF9EB0A8)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFF0E1525), Color(0xFF141C30), Color(0xFF0C101C)))
    }
    val cardBg = if (isLight) Color(0xFFFDFDFF) else Color(0xFF171E2E)
    val cardInner = if (isLight) Color(0xFFF1F3F7) else Color(0xFF212B40)
    val ink = if (isLight) Color(0xFF151822) else Color(0xFFF3F5FA)
    val muted = if (isLight) Color(0xFF5D6575) else Color(0xFF98A3B9)
    val glassBg = if (isLight) Color(0x70FFFFFF) else Color(0x55182034)
    val glassBorder = if (isLight) Color(0x88FFFFFF) else Color(0x33FFFFFF)

    fun send(raw: String) {
        val text = raw.trim()
        if (text.isEmpty() || thinking) return
        input = ""
        stageMode = false
        bubbles = bubbles + Bubble(isUser = true, text = text)
        thinking = true
        scope.launch {
            try {
                val reply = callGemini(apiKey.trim(), modelName.trim(), deepThinking, memoryMap, activeScene, bubbles, text)
                bubbles = bubbles + Bubble(isUser = false, text = reply)
                if (ttsOn) onSpeak(reply)
            } catch (e: Exception) {
                bubbles = bubbles + Bubble(isUser = false, text = "Error: ${e.message}", isError = true)
            } finally {
                thinking = false
            }
        }
    }

    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) send(spoken)
        }
    }

    val notifPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        Toast.makeText(ctx, if (it) "Notifications allowed!" else "Permission denied", Toast.LENGTH_SHORT).show()
    }

    fun startVoice() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Bolo...")
        }
        runCatching { voiceLauncher.launch(intent) }
            .onFailure { Toast.makeText(ctx, "Google voice input not available", Toast.LENGTH_SHORT).show() }
    }

    Box(modifier = Modifier.fillMaxSize().background(bgBrush)) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            // TOP FLOATING ICON PILL TOOLBAR
            Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp, end = 14.dp), horizontalArrangement = Arrangement.End) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(glassBg)
                        .border(1.dp, glassBorder, RoundedCornerShape(999.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("🗂️", fontSize = 16.sp, modifier = Modifier.clickable { openSheet = "scenes" })
                    Text("📓", fontSize = 16.sp, modifier = Modifier.clickable { openSheet = "memory" })
                    Text("🎨", fontSize = 16.sp, modifier = Modifier.clickable {
                        isLight = !isLight
                        Prefs.putBool(ctx, "light_mode", isLight)
                    })
                    Text("✅", fontSize = 16.sp, modifier = Modifier.clickable { openSheet = "selfcheck" })
                    Text("⚙️", fontSize = 16.sp, modifier = Modifier.clickable { openSheet = "settings" })
                    Text("⏻", fontSize = 15.sp, color = ink, modifier = Modifier.clickable { onStopSpeak(); thinking = false })
                }
            }

            // PET STAGE + SWITCH
            Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                CompanionPet(petIndex = petIndex, speaking = thinking) {
                    petIndex = (petIndex + 1) % 3
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(glassBg)
                            .border(1.dp, glassBorder, RoundedCornerShape(999.dp))
                            .padding(3.dp)
                    ) {
                        listOf("Stage" to true, "Chat" to false).forEach { (label, valStage) ->
                            val sel = stageMode == valStage
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (sel) Color.White else Color.Transparent)
                                    .clickable { stageMode = valStage }
                                    .padding(horizontal = 12.dp, vertical = 5.dp)
                            ) {
                                Text(label, fontSize = 12.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium, color = if (sel) Color(0xFF151822) else ink)
                            }
                        }
                    }

                    Text(
                        if (ttsOn) "🔊" else "🔇",
                        fontSize = 18.sp,
                        modifier = Modifier.clickable {
                            ttsOn = !ttsOn
                            if (!ttsOn) onStopSpeak()
                            Prefs.putBool(ctx, "tts_on", ttsOn)
                        }
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // CHAT OR STAGE BODY
            if (stageMode) {
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        activeScene?.title ?: "Tap character to switch look",
                        color = ink,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (thinking) "Thinking..." else "Hold or tap below to talk",
                        color = muted,
                        fontSize = 13.sp
                    )
                }
            } else {
                val listState = rememberLazyListState()
                LaunchedEffect(bubbles.size) {
                    if (bubbles.isNotEmpty()) listState.animateScrollToItem(bubbles.lastIndex)
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(bubbles, key = { it.id }) { b ->
                        val bg = when {
                            b.isError -> Color(0x88E58B8B)
                            b.isUser -> Color(0xCC4F6DF5)
                            isLight -> Color(0xB8FFFFFF)
                            else -> Color(0xB81E273B)
                        }
                        val txtColor = when {
                            b.isError -> Color(0xFF7D1414)
                            b.isUser -> Color.White
                            else -> ink
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(bg)
                                .border(1.dp, glassBorder, RoundedCornerShape(18.dp))
                                .padding(horizontal = 14.dp, vertical = 11.dp)
                        ) {
                            Text(
                                "${if (b.isError) "Error" else if (b.isUser) "You" else "Companion"} · ${b.time}",
                                fontSize = 11.sp,
                                color = if (b.isError) Color(0xFF8C1D1D) else if (b.isUser) Color.White.copy(0.8f) else muted
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(b.text, fontSize = 14.sp, color = txtColor)
                        }
                    }
                    if (thinking) {
                        item { Text("Soch raha hoon...", color = ink.copy(0.75f), fontSize = 12.sp, modifier = Modifier.padding(6.dp)) }
                    }
                }
            }

            // BOTTOM BAR (Hold to talk / Keyboard)
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (keyboardMode) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(999.dp))
                            .background(glassBg)
                            .border(1.dp, glassBorder, RoundedCornerShape(999.dp))
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextField(
                            value = input,
                            onValueChange = { input = it },
                            placeholder = { Text("Type message...", color = muted, fontSize = 14.sp) },
                            singleLine = true,
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                focusedTextColor = ink,
                                unfocusedTextColor = ink
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Text("➤", fontSize = 18.sp, color = Color(0xFF3F5FF5), modifier = Modifier.clickable { send(input) }.padding(8.dp))
                        Text("🎙️", fontSize = 17.sp, modifier = Modifier.clickable { keyboardMode = false }.padding(6.dp))
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(glassBg)
                            .border(1.dp, glassBorder, RoundedCornerShape(999.dp))
                            .clickable { startVoice() }
                            .padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("📷", fontSize = 17.sp, modifier = Modifier.clickable { Toast.makeText(ctx, "Coming soon", Toast.LENGTH_SHORT).show() })
                        Text("Hold to talk", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = ink)
                        Text("⌨️", fontSize = 18.sp, modifier = Modifier.clickable { keyboardMode = true })
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("tap pet: character · tap bar: talk · ⌨️: type", fontSize = 11.sp, color = ink.copy(0.65f))
            }
        }

        // MODALS (MATCHING ANDEE SHEETS)
        if (openSheet != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x55000000))
                    .clickable { openSheet = null },
                contentAlignment = Alignment.BottomCenter
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.84f)
                        .clickable(enabled = false) {},
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    color = cardBg
                ) {
                    when (openSheet) {
                        "memory" -> MemorySheet(
                            cardInner = cardInner,
                            ink = ink,
                            muted = muted,
                            memoryMap = memoryMap,
                            onSave = { k, v -> memoryMap[k] = v; Prefs.put(ctx, "mem_$k", v) },
                            onCopyAll = {
                                val all = MEMORY_TABS.joinToString("\n\n") { "[$it]\n${memoryMap[it].orEmpty()}" }
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Memory", all))
                                Toast.makeText(ctx, "All memory copied!", Toast.LENGTH_SHORT).show()
                            },
                            onClose = { openSheet = null }
                        )
                        "scenes" -> ScenesSheet(
                            cardInner = cardInner,
                            ink = ink,
                            muted = muted,
                            adoptedIds = adoptedIds,
                            activeScene = activeScene,
                            onAdopt = { s ->
                                adoptedIds = adoptedIds + s.id
                                Prefs.saveAdopted(ctx, adoptedIds)
                                activeScene = s
                                Toast.makeText(ctx, "${s.title} adopted & active!", Toast.LENGTH_SHORT).show()
                            },
                            onClearActive = { activeScene = null },
                            onClose = { openSheet = null }
                        )
                        "selfcheck" -> {
                            val notifOk = if (Build.VERSION.SDK_INT >= 33) {
                                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                            } else true
                            val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
                            val batteryOk = pm.isIgnoringBatteryOptimizations(ctx.packageName)

                            SelfCheckSheet(
                                cardInner = cardInner,
                                ink = ink,
                                muted = muted,
                                modelOk = apiKey.isNotBlank(),
                                notifOk = notifOk,
                                batteryOk = batteryOk,
                                onFixModel = { openSheet = "settings" },
                                onAllowNotif = {
                                    if (Build.VERSION.SDK_INT >= 33) notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                },
                                onOpenBattery = {
                                    runCatching { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                                },
                                onClose = { openSheet = null }
                            )
                        }
                        "settings" -> SettingsSheet(
                            cardInner = cardInner,
                            ink = ink,
                            muted = muted,
                            apiKey = apiKey,
                            modelName = modelName,
                            deepThinking = deepThinking,
                            isLight = isLight,
                            onSave = { k, m, d, l ->
                                apiKey = k; modelName = m; deepThinking = d; isLight = l
                                Prefs.put(ctx, "api_key", k)
                                Prefs.put(ctx, "model", m)
                                Prefs.put(ctx, "deep_thinking", d)
                                Prefs.putBool(ctx, "light_mode", l)
                                openSheet = null
                                Toast.makeText(ctx, "Settings saved!", Toast.LENGTH_SHORT).show()
                            },
                            onClose = { openSheet = null }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetHeader(title: String, subtitle: String? = null, ink: Color, muted: Color, onClose: () -> Unit, trailing: @Composable (() -> Unit)? = null) {
    Row(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = ink)
            if (subtitle != null) Text(subtitle, fontSize = 12.5.sp, color = muted)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            trailing?.invoke()
            Box(
                modifier = Modifier.size(34.dp).clip(CircleShape).background(muted.copy(alpha = 0.16f)).clickable { onClose() },
                contentAlignment = Alignment.Center
            ) { Text("✕", color = ink, fontSize = 14.sp) }
        }
    }
}

@Composable
private fun MemorySheet(
    cardInner: Color,
    ink: Color,
    muted: Color,
    memoryMap: Map<String, String>,
    onSave: (String, String) -> Unit,
    onCopyAll: () -> Unit,
    onClose: () -> Unit
) {
    var selTab by remember { mutableStateOf("Guard") }
    var draft by remember(selTab) { mutableStateOf(memoryMap[selTab].orEmpty()) }

    Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
        SheetHeader(
            title = "What it remembers",
            ink = ink,
            muted = muted,
            onClose = onClose,
            trailing = {
                Box(
                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(cardInner).clickable { onCopyAll() }.padding(horizontal = 12.dp, vertical = 7.dp)
                ) { Text("Copy all", fontSize = 12.sp, color = ink, fontWeight = FontWeight.SemiBold) }
            }
        )

        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MEMORY_TABS.forEach { t ->
                val sel = selTab == t
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (sel) cardInner else Color.Transparent)
                        .border(1.dp, if (sel) Color(0xFF4F6DF5) else muted.copy(0.25f), RoundedCornerShape(999.dp))
                        .clickable { selTab = t }
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                ) { Text(t, fontSize = 13.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium, color = ink) }
            }
        }

        Spacer(Modifier.height(14.dp))
        Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(cardInner).padding(16.dp)) {
            Text(selTab, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = ink)
            Spacer(Modifier.height(4.dp))
            Text(
                when (selTab) {
                    "Guard" -> "Top-priority rule your companion must follow no matter what."
                    "Self" -> "Who your companion is and how it talks (e.g., Hinglish, calm)."
                    "Cares" -> "What matters most to you right now."
                    "Diary" -> "Daily reflections and highlights."
                    "Plan" -> "Upcoming plans, goals, and reminders."
                    "People" -> "Friends, family, or clients to remember."
                    else -> "Facts and knowledge you want it to keep."
                },
                fontSize = 12.5.sp,
                color = muted
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it; onSave(selTab, it) },
                placeholder = { Text("Write here...", color = muted) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
                shape = RoundedCornerShape(14.dp)
            )
            Spacer(Modifier.height(6.dp))
            Text("${draft.length} / 2000", fontSize = 11.sp, color = muted)
        }
    }
}

@Composable
private fun ScenesSheet(
    cardInner: Color,
    ink: Color,
    muted: Color,
    adoptedIds: Set<String>,
    activeScene: SceneItem?,
    onAdopt: (SceneItem) -> Unit,
    onClearActive: () -> Unit,
    onClose: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
        SheetHeader("Scenes", "Ways of working it worked out with you", ink, muted, onClose)
        if (activeScene != null) {
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF3F5FF5).copy(0.14f)).padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Active: ${activeScene.title}", color = ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text("Clear", color = Color(0xFF3F5FF5), fontWeight = FontWeight.Bold, modifier = Modifier.clickable { onClearActive() })
            }
            Spacer(Modifier.height(12.dp))
        }
        Text("Ready-made scenes", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = muted)
        Spacer(Modifier.height(8.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(READY_SCENES) { s ->
                val adopted = adoptedIds.contains(s.id)
                Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(cardInner).padding(14.dp)) {
                    Text(s.title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = ink)
                    Spacer(Modifier.height(3.dp))
                    Text(s.description, fontSize = 12.5.sp, color = muted)
                    Spacer(Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (adopted) Color(0xFF22C55E).copy(0.18f) else Color.White)
                            .border(1.dp, muted.copy(0.25f), RoundedCornerShape(999.dp))
                            .clickable { onAdopt(s) }
                            .padding(horizontal = 16.dp, vertical = 7.dp)
                    ) {
                        Text(if (activeScene?.id == s.id) "Active" else if (adopted) "Use again" else "Adopt", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF151822))
                    }
                }
            }
        }
    }
}

@Composable
private fun SelfCheckSheet(
    cardInner: Color,
    ink: Color,
    muted: Color,
    modelOk: Boolean,
    notifOk: Boolean,
    batteryOk: Boolean,
    onFixModel: () -> Unit,
    onAllowNotif: () -> Unit,
    onOpenBattery: () -> Unit,
    onClose: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SheetHeader("Self-check", "Where this device stands right now.", ink, muted, onClose)

        CheckCard(cardInner, ink, muted, modelOk, "Model", if (modelOk) "Gemini key saved with auto-fallback." else "API key missing.", "Open settings", onFixModel)
        CheckCard(cardInner, ink, muted, notifOk, "Post notifications", if (notifOk) "Allowed." else "Blocked by system.", "Allow", onAllowNotif)
        CheckCard(cardInner, ink, muted, batteryOk, "Background running", if (batteryOk) "Exempt from battery optimization." else "Not exempt yet.", "Open settings", onOpenBattery)
    }
}

@Composable
private fun CheckCard(cardInner: Color, ink: Color, muted: Color, ok: Boolean, title: String, desc: String, actionLabel: String, onAction: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(cardInner).padding(14.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(if (ok) Color(0xFF22C55E) else Color(0xFFF59E0B)))
                Text(title, fontWeight = FontWeight.Bold, color = ink, fontSize = 14.5.sp)
            }
            if (!ok) {
                Text(actionLabel, color = Color(0xFF3F5FF5), fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, modifier = Modifier.clickable { onAction() })
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(desc, color = muted, fontSize = 12.5.sp)
    }
}

@Composable
private fun SettingsSheet(
    cardInner: Color,
    ink: Color,
    muted: Color,
    apiKey: String,
    modelName: String,
    deepThinking: String,
    isLight: Boolean,
    onSave: (String, String, String, Boolean) -> Unit,
    onClose: () -> Unit
) {
    var k by remember { mutableStateOf(apiKey) }
    var m by remember { mutableStateOf(modelName) }
    var d by remember { mutableStateOf(deepThinking) }
    var l by remember { mutableStateOf(isLight) }

    Column(modifier = Modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SheetHeader("Settings", "Backend, voice & appearance", ink, muted, onClose)

        Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(cardInner).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Backend", fontWeight = FontWeight.Bold, color = ink)
            OutlinedTextField(
                value = k,
                onValueChange = { k = it },
                label = { Text("Gemini API key") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = m,
                onValueChange = { m = it },
                label = { Text("Model (auto-fallback active)") },
                modifier = Modifier.fillMaxWidth()
            )
            Text("Base URL: https://generativelanguage.googleapis.com", fontSize = 11.5.sp, color = muted)
            Text("Deep thinking", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = ink)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Auto", "On", "Off").forEach { opt ->
                    FilterChip(selected = d == opt, onClick = { d = opt }, label = { Text(opt) })
                }
            }
            Text("Hearing: Google  ·  Speaking: System", fontSize = 12.sp, color = muted)
        }

        Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(cardInner).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Appearance", fontWeight = FontWeight.Bold, color = ink)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = l, onClick = { l = true }, label = { Text("Light") })
                FilterChip(selected = !l, onClick = { l = false }, label = { Text("Dark") })
            }
        }

        Button(
            onClick = { onSave(k, m, d, l) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3F5FF5))
        ) { Text("Save", color = Color.White, fontWeight = FontWeight.Bold) }
    }
}
