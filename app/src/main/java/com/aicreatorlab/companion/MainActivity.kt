package com.aicreatorlab.companion

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.util.Base64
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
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
    val isError: Boolean = false,
    val hasImage: Boolean = false
)

data class SceneItem(
    val id: String,
    val title: String,
    val description: String,
    val prompt: String
)

private val MEMORY_TABS = listOf("Guard", "Self", "Cares", "Diary", "Plan", "People", "Wiki")

private val READY_SCENES = listOf(
    SceneItem("deep_teacher", "Deep teacher", "Explains every question in depth with examples, pros/cons, and practical steps.", "Explain deeply with structure, real examples, and practical takeaways."),
    SceneItem("message_desk", "Message desk", "Drafts crisp replies for important messages and explains the best tone.", "Help me draft a polite reply and briefly explain the tone choice."),
    SceneItem("daily_profit", "Daily profit check", "Breaks down earnings, petrol, costs, net profit, and saving tips.", "Calculate net profit and suggest practical ways to improve margin."),
    SceneItem("meeting_notes", "Meeting notes", "Turns rough notes into structured minutes, decisions, and action items.", "Turn these notes into structured minutes, decisions, and next steps."),
    SceneItem("reel_script", "Reel script helper", "Creates 30-45 second Hinglish hooks, full script, and caption ideas.", "Write a 35-second Hinglish Reel script with hook, body, and CTA.")
)

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var mediaPlayer: MediaPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        setContent {
            CompanionApp(
                onSpeakSystem = { text, pitch, speed -> speakSystem(text, pitch, speed) },
                onPlayAudioFile = { file -> playFile(file) },
                onStopSpeak = { stopAllAudio() }
            )
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("hi", "IN")
            // Prefer higher-quality local/network Hindi voice if available
            val bestVoice = tts?.voices?.firstOrNull { v ->
                v.locale.language == "hi" && !v.isNetworkConnectionRequired
            } ?: tts?.voices?.firstOrNull { it.locale.language == "hi" }
            if (bestVoice != null) tts?.voice = bestVoice
            ttsReady = true
        }
    }

    private fun speakSystem(text: String, pitch: Float, speed: Float) {
        if (!ttsReady) return
        stopAllAudio()
        val shortSpeech = text.replace(Regex("[*_`#]"), "").take(450)
        tts?.setPitch(pitch.coerceIn(0.6f, 1.6f))
        tts?.setSpeechRate(speed.coerceIn(0.6f, 1.5f))
        tts?.speak(shortSpeech, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
    }

    private fun playFile(file: File) {
        stopAllAudio()
        runCatching {
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .build()
                )
                setDataSource(file.absolutePath)
                setOnCompletionListener { it.release(); mediaPlayer = null }
                prepare()
                start()
            }
        }
    }

    private fun stopAllAudio() {
        tts?.stop()
        runCatching { mediaPlayer?.stop() }
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null
    }

    override fun onDestroy() {
        stopAllAudio()
        tts?.shutdown()
        super.onDestroy()
    }
}

private object Prefs {
    private const val FILE = "my_companion_v2_prefs"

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

    fun getFloat(ctx: Context, key: String, def: Float): Float =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getFloat(key, def)

    fun putFloat(ctx: Context, key: String, value: Float) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putFloat(key, value).apply()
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

    fun saveChat(ctx: Context, bubbles: List<Bubble>) {
        val arr = JSONArray()
        bubbles.takeLast(80).forEach {
            arr.put(JSONObject().apply {
                put("id", it.id)
                put("isUser", it.isUser)
                put("text", it.text)
                put("time", it.time)
                put("isError", it.isError)
                put("hasImage", it.hasImage)
            })
        }
        put(ctx, "chat_history", arr.toString())
    }

    fun loadChat(ctx: Context): List<Bubble> {
        val raw = get(ctx, "chat_history", "")
        if (raw.isBlank()) {
            return listOf(
                Bubble(
                    isUser = false,
                    text = "My Companion v2 ready hai! Ab main short jawab nahi, balki deep, detail aur examples ke saath samjhaunga. Seamless in-app mic, photo vision (📷), chat history save, aur natural voice controls sab add ho gaye hain!"
                )
            )
        }
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                Bubble(
                    id = o.optString("id"),
                    isUser = o.optBoolean("isUser"),
                    text = o.optString("text"),
                    time = o.optString("time"),
                    isError = o.optBoolean("isError"),
                    hasImage = o.optBoolean("hasImage")
                )
            }
        }.getOrDefault(emptyList())
    }
}

private fun uriToBase64Jpeg(ctx: Context, uri: Uri): String? = runCatching {
    val input = ctx.contentResolver.openInputStream(uri) ?: return null
    val bmp = BitmapFactory.decodeStream(input)
    input.close()
    if (bmp == null) return null
    val maxDim = 960
    val scale = minOf(1f, maxDim.toFloat() / maxOf(bmp.width, bmp.height).toFloat())
    val scaled = Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
    val bos = ByteArrayOutputStream()
    scaled.compress(Bitmap.CompressFormat.JPEG, 78, bos)
    Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
}.getOrNull()

private suspend fun callGeminiDeep(
    apiKey: String,
    preferredModel: String,
    deepMode: String, // "On", "Auto", "Off"
    memoryMap: Map<String, String>,
    activeScene: SceneItem?,
    history: List<Bubble>,
    userText: String,
    imageBase64: String?
): String = withContext(Dispatchers.IO) {
    if (apiKey.isBlank()) {
        throw Exception("API key missing. Top right ⚙️ Settings mein Gemini API key paste karo.")
    }

    val guard = memoryMap["Guard"].orEmpty().ifBlank { "Always ask before money, privacy, or destructive actions." }
    val self = memoryMap["Self"].orEmpty().ifBlank {
        "You are a thoughtful, warm personal AI companion who speaks clear Hinglish (Roman script)."
    }
    val memBlock = MEMORY_TABS.filter { it != "Guard" && it != "Self" }
        .mapNotNull { k -> memoryMap[k]?.takeIf { it.isNotBlank() }?.let { "$k: $it" } }
        .joinToString("\n")
    val sceneLine = activeScene?.let { "\nActive Scene: ${it.title} (${it.prompt})" }.orEmpty()

    val depthRule = if (deepMode == "Off") {
        "Keep replies clear and concise."
    } else {
        "IMPORTANT DEPTH RULE: Do NOT give shallow 1-2 line replies. For every question, give a DEEP, thorough, well-structured answer in natural Hinglish covering: (1) core explanation / why it happens, (2) practical step-by-step details or concrete examples, (3) key trade-offs, mistakes to avoid, or next actions."
    }

    val sys = """TOP PRIORITY GUARD: $guard
IDENTITY: $self$sceneLine
$depthRule
${if (memBlock.isNotBlank()) "MEMORY:\n$memBlock" else ""}"""

    val models = listOf(preferredModel, "gemini-3.5-flash-lite", "gemini-3.6-flash", "gemini-3.1-flash-lite", "gemini-2.5-flash-lite")
        .filter { it.isNotBlank() }
        .distinct()

    val contents = JSONArray()
    history.filter { !it.isError }.takeLast(8).forEach {
        contents.put(JSONObject().apply {
            put("role", if (it.isUser) "user" else "model")
            put("parts", JSONArray().put(JSONObject().put("text", it.text)))
        })
    }

    val userParts = JSONArray().apply {
        put(JSONObject().put("text", userText))
        if (!imageBase64.isNullOrBlank()) {
            put(JSONObject().put("inlineData", JSONObject().apply {
                put("mimeType", "image/jpeg")
                put("data", imageBase64)
            }))
        }
    }
    contents.put(JSONObject().apply {
        put("role", "user")
        put("parts", userParts)
    })

    var lastErr = "Could not connect to Gemini"
    for (model in models) {
        try {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/${URLEncoder.encode(model, "UTF-8")}:generateContent?key=${URLEncoder.encode(apiKey, "UTF-8")}"
            val payload = JSONObject().apply {
                put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sys))))
                put("contents", contents)
            }
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 35000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { BufferedReader(InputStreamReader(it)).readText() } ?: ""
            conn.disconnect()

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

private suspend fun tryGeminiTtsAudio(ctx: Context, apiKey: String, text: String): File? = withContext(Dispatchers.IO) {
    if (apiKey.isBlank()) return@withContext null
    val snippet = text.replace(Regex("[*_`#]"), "").take(320)
    val ttsModels = listOf("gemini-3.8-flash-lite-tts", "gemini-3.8-flash-tts")
    for (m in ttsModels) {
        try {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/${URLEncoder.encode(m, "UTF-8")}:generateContent?key=${URLEncoder.encode(apiKey, "UTF-8")}"
            val payload = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "Speak warmly in natural Indian Hinglish: $snippet")))))
                put("generationConfig", JSONObject().apply {
                    put("responseModalities", JSONArray().put("AUDIO"))
                })
            }
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10000
                readTimeout = 20000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.let {
                BufferedReader(InputStreamReader(it)).readText()
            } ?: ""
            conn.disconnect()
            if (code !in 200..299) continue

            val parts = JSONObject(body).optJSONArray("candidates")
                ?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: continue
            for (i in 0 until parts.length()) {
                val inline = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                val dataB64 = inline.optString("data", "")
                val mime = inline.optString("mimeType", "audio/wav")
                if (dataB64.isNotBlank()) {
                    val bytes = Base64.decode(dataB64, Base64.DEFAULT)
                    val ext = if (mime.contains("mp3") || mime.contains("mpeg")) "mp3" else "wav"
                    val out = File(ctx.cacheDir, "companion_tts.$ext")
                    FileOutputStream(out).use { it.write(bytes) }
                    return@withContext out
                }
            }
        } catch (_: Exception) {}
    }
    null
}

@Composable
fun CompanionPet(petIndex: Int, mood: String, onTap: () -> Unit) {
    // mood: idle, listening, thinking, happy, error
    val infinite = rememberInfiniteTransition(label = "pet")
    val floatY by infinite.animateFloat(
        initialValue = -5f,
        targetValue = 5f,
        animationSpec = infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "float"
    )
    val pulse by infinite.animateFloat(
        initialValue = 1.0f,
        targetValue = if (mood == "listening") 1.18f else 1.03f,
        animationSpec = infiniteRepeatable(tween(800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse"
    )
    var blinking by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(3200)
            blinking = true
            delay(130)
            blinking = false
        }
    }

    Canvas(
        modifier = Modifier
            .size(128.dp)
            .offset(y = floatY.dp)
            .clickable { onTap() }
    ) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h * 0.56f
        val rad = w * 0.35f

        if (mood == "listening" || mood == "thinking") {
            drawCircle(
                color = if (mood == "listening") Color(0xFF22D3EE).copy(alpha = 0.36f) else Color(0xFFA855F7).copy(alpha = 0.28f),
                radius = rad * 1.18f * pulse,
                center = Offset(cx, cy)
            )
        }

        if (petIndex == 0) {
            val leftEar = Path().apply {
                moveTo(cx - rad * 0.78f, cy - rad * 0.32f)
                lineTo(cx - rad * 0.62f, cy - rad * 1.18f)
                lineTo(cx - rad * 0.16f, cy - rad * 0.72f); close()
            }
            val leftInner = Path().apply {
                moveTo(cx - rad * 0.65f, cy - rad * 0.45f)
                lineTo(cx - rad * 0.58f, cy - rad * 0.96f)
                lineTo(cx - rad * 0.30f, cy - rad * 0.68f); close()
            }
            val rightEar = Path().apply {
                moveTo(cx + rad * 0.78f, cy - rad * 0.32f)
                lineTo(cx + rad * 0.62f, cy - rad * 1.18f)
                lineTo(cx + rad * 0.16f, cy - rad * 0.72f); close()
            }
            val rightInner = Path().apply {
                moveTo(cx + rad * 0.65f, cy - rad * 0.45f)
                lineTo(cx + rad * 0.58f, cy - rad * 0.96f)
                lineTo(cx + rad * 0.30f, cy - rad * 0.68f); close()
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
                radius = rad, center = Offset(cx, cy)
            )
            drawCircle(Color(0xFF8C7A3D).copy(alpha = 0.42f), rad, Offset(cx, cy), style = Stroke(3f))
        } else if (petIndex == 1) {
            drawOval(Color(0xFFF1EFF7), Offset(cx - rad * 0.62f, cy - rad * 1.55f), Size(rad * 0.42f, rad * 1.05f))
            drawOval(Color(0xFFF2B6C4), Offset(cx - rad * 0.52f, cy - rad * 1.38f), Size(rad * 0.22f, rad * 0.68f))
            drawOval(Color(0xFFF1EFF7), Offset(cx + rad * 0.20f, cy - rad * 1.55f), Size(rad * 0.42f, rad * 1.05f))
            drawOval(Color(0xFFF2B6C4), Offset(cx + rad * 0.30f, cy - rad * 1.38f), Size(rad * 0.22f, rad * 0.68f))
            drawCircle(
                brush = Brush.radialGradient(listOf(Color.White, Color(0xFFE9E6F5), Color(0xFFC5BEDB)), center = Offset(cx - rad * 0.25f, cy - rad * 0.3f), radius = rad * 1.45f),
                radius = rad, center = Offset(cx, cy)
            )
        } else {
            drawCircle(
                brush = Brush.radialGradient(listOf(Color(0xFFD6F3FF), Color(0xFF72B5F7), Color(0xFF4F46E5)), center = Offset(cx - rad * 0.28f, cy - rad * 0.3f), radius = rad * 1.45f),
                radius = rad, center = Offset(cx, cy)
            )
        }

        val eyeY = cy - rad * (if (mood == "thinking") 0.20f else 0.12f)
        val eyeOffset = rad * 0.36f
        if (blinking) {
            drawLine(Color(0xFF1F2433), Offset(cx - eyeOffset - 11f, eyeY), Offset(cx - eyeOffset + 11f, eyeY), 6f, StrokeCap.Round)
            drawLine(Color(0xFF1F2433), Offset(cx + eyeOffset - 11f, eyeY), Offset(cx + eyeOffset + 11f, eyeY), 6f, StrokeCap.Round)
        } else {
            drawOval(Color(0xFF1B2136), Offset(cx - eyeOffset - 13f, eyeY - 17f), Size(26f, if (mood == "listening") 38f else 34f))
            drawOval(Color(0xFF1B2136), Offset(cx + eyeOffset - 13f, eyeY - 17f), Size(26f, if (mood == "listening") 38f else 34f))
            drawCircle(Color.White, 6.5f, Offset(cx - eyeOffset - 3f, eyeY - 7f))
            drawCircle(Color.White, 6.5f, Offset(cx + eyeOffset - 3f, eyeY - 7f))
        }

        drawOval(Color(0xFFF29EA7).copy(alpha = if (mood == "happy") 0.72f else 0.52f), Offset(cx - rad * 0.72f, cy + rad * 0.08f), Size(34f, 20f))
        drawOval(Color(0xFFF29EA7).copy(alpha = if (mood == "happy") 0.72f else 0.52f), Offset(cx + rad * 0.72f - 34f, cy + rad * 0.08f), Size(34f, 20f))

        // Expression mouth
        if (mood == "error") {
            drawArc(Color(0xFF5A1D1D), 200f, 140f, false, Offset(cx - rad * 0.24f, cy + rad * 0.18f), Size(rad * 0.48f, rad * 0.24f), style = Stroke(6f, cap = StrokeCap.Round))
        } else {
            drawArc(
                color = Color(0xFF20222B),
                startAngle = 15f,
                sweepAngle = 150f,
                useCenter = false,
                topLeft = Offset(cx - rad * 0.28f, cy + rad * 0.06f),
                size = Size(rad * 0.56f, if (mood == "happy" || mood == "listening") rad * 0.40f else rad * 0.28f),
                style = Stroke(width = 6f, cap = StrokeCap.Round)
            )
        }
    }
}

@Composable
fun CompanionApp(
    onSpeakSystem: (String, Float, Float) -> Unit,
    onPlayAudioFile: (File) -> Unit,
    onStopSpeak: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var isLight by remember { mutableStateOf(Prefs.getBool(ctx, "light_mode", true)) }
    var stageMode by remember { mutableStateOf(false) }
    var keyboardMode by remember { mutableStateOf(false) }
    var petIndex by remember { mutableIntStateOf(0) }
    var ttsOn by remember { mutableStateOf(Prefs.getBool(ctx, "tts_on", true)) }
    var voiceMode by remember { mutableStateOf(Prefs.get(ctx, "voice_mode", "gemini")) } // gemini or system
    var voicePitch by remember { mutableFloatStateOf(Prefs.getFloat(ctx, "voice_pitch", 1.05f)) }
    var voiceSpeed by remember { mutableFloatStateOf(Prefs.getFloat(ctx, "voice_speed", 0.96f)) }

    var apiKey by remember { mutableStateOf(Prefs.get(ctx, "api_key", "")) }
    var modelName by remember { mutableStateOf(Prefs.get(ctx, "model", "gemini-3.5-flash-lite")) }
    var deepThinking by remember { mutableStateOf(Prefs.get(ctx, "deep_thinking", "On")) }

    val memoryMap = remember {
        mutableStateMapOf<String, String>().apply {
            MEMORY_TABS.forEach { tab -> put(tab, Prefs.get(ctx, "mem_$tab", "")) }
        }
    }
    var adoptedIds by remember { mutableStateOf(Prefs.loadAdopted(ctx)) }
    var activeScene by remember { mutableStateOf<SceneItem?>(null) }
    var openSheet by remember { mutableStateOf<String?>(null) }

    var bubbles by remember { mutableStateOf(Prefs.loadChat(ctx)) }
    var input by remember { mutableStateOf("") }
    var thinking by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var mood by remember { mutableStateOf("idle") }
    var attachedImageUri by remember { mutableStateOf<Uri?>(null) }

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

    fun speakReply(reply: String) {
        if (!ttsOn) return
        if (voiceMode == "gemini" && apiKey.isNotBlank()) {
            scope.launch {
                val audioFile = tryGeminiTtsAudio(ctx, apiKey.trim(), reply)
                if (audioFile != null) {
                    onPlayAudioFile(audioFile)
                } else {
                    onSpeakSystem(reply, voicePitch, voiceSpeed)
                }
            }
        } else {
            onSpeakSystem(reply, voicePitch, voiceSpeed)
        }
    }

    fun send(raw: String) {
        val text = raw.trim().ifBlank { if (attachedImageUri != null) "Is photo ko detail mein samjhao." else "" }
        if (text.isEmpty() || thinking) return
        val imgUri = attachedImageUri
        attachedImageUri = null
        input = ""
        stageMode = false

        val nextUser = Bubble(isUser = true, text = if (imgUri != null) "📷 $text" else text, hasImage = imgUri != null)
        bubbles = bubbles + nextUser
        Prefs.saveChat(ctx, bubbles)
        thinking = true
        mood = "thinking"

        scope.launch {
            try {
                val imgB64 = imgUri?.let { withContext(Dispatchers.IO) { uriToBase64Jpeg(ctx, it) } }
                val reply = callGeminiDeep(apiKey.trim(), modelName.trim(), deepThinking, memoryMap, activeScene, bubbles, text, imgB64)
                bubbles = bubbles + Bubble(isUser = false, text = reply)
                Prefs.saveChat(ctx, bubbles)
                mood = "happy"
                speakReply(reply)
            } catch (e: Exception) {
                bubbles = bubbles + Bubble(isUser = false, text = "Error: ${e.message}", isError = true)
                Prefs.saveChat(ctx, bubbles)
                mood = "error"
            } finally {
                thinking = false
            }
        }
    }

    // Seamless in-app SpeechRecognizer (NO Google popup dialog!)
    val speechRecognizer = remember {
        if (SpeechRecognizer.isRecognitionAvailable(ctx)) SpeechRecognizer.createSpeechRecognizer(ctx) else null
    }
    DisposableEffect(Unit) {
        onDispose { speechRecognizer?.destroy() }
    }

    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) Toast.makeText(ctx, "Mic permission allow karo", Toast.LENGTH_SHORT).show()
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            attachedImageUri = uri
            keyboardMode = true
            Toast.makeText(ctx, "Photo attached! Ab sawaal likho ya bhejo.", Toast.LENGTH_SHORT).show()
        }
    }

    val notifPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        Toast.makeText(ctx, if (it) "Notifications allowed!" else "Permission denied", Toast.LENGTH_SHORT).show()
    }

    fun toggleInAppVoice() {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        val rec = speechRecognizer
        if (rec == null) {
            Toast.makeText(ctx, "Speech recognition available nahi hai", Toast.LENGTH_SHORT).show()
            return
        }
        if (listening) {
            rec.stopListening()
            listening = false
            mood = "idle"
            return
        }
        onStopSpeak()
        rec.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { listening = true; mood = "listening" }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { listening = false }
            override fun onError(error: Int) { listening = false; mood = "idle" }
            override fun onResults(results: Bundle?) {
                listening = false
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!spoken.isNullOrBlank()) send(spoken) else mood = "idle"
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
        }
        rec.startListening(intent)
    }

    Box(modifier = Modifier.fillMaxSize().background(bgBrush)) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            // TOP PILL TOOLBAR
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
                        isLight = !isLight; Prefs.putBool(ctx, "light_mode", isLight)
                    })
                    Text("✅", fontSize = 16.sp, modifier = Modifier.clickable { openSheet = "selfcheck" })
                    Text("⚙️", fontSize = 16.sp, modifier = Modifier.clickable { openSheet = "settings" })
                    Text("⏻", fontSize = 15.sp, color = ink, modifier = Modifier.clickable { onStopSpeak(); thinking = false; listening = false; mood = "idle" })
                }
            }

            // PET STAGE
            Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                CompanionPet(petIndex = petIndex, mood = mood) { petIndex = (petIndex + 1) % 3 }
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
                        listOf("Stage" to true, "Chat" to false).forEach { (label, v) ->
                            val sel = stageMode == v
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (sel) Color.White else Color.Transparent)
                                    .clickable { stageMode = v }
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
                            ttsOn = !ttsOn; if (!ttsOn) onStopSpeak()
                            Prefs.putBool(ctx, "tts_on", ttsOn)
                        }
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            if (stageMode) {
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(activeScene?.title ?: "Deep Companion Mode", color = ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        when {
                            listening -> "Sun raha hoon... (tap bar to stop)"
                            thinking -> "Soch raha hoon..."
                            else -> "Tap mic bar below to talk seamlessly"
                        },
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
                            isLight -> Color(0xC2FFFFFF)
                            else -> Color(0xC21E273B)
                        }
                        val txtColor = if (b.isError) Color(0xFF7D1414) else if (b.isUser) Color.White else ink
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
                            Text(b.text, fontSize = 14.sp, color = txtColor, lineHeight = 20.sp)
                        }
                    }
                    if (thinking) {
                        item { Text("Deep answer tayar kar raha hoon...", color = ink.copy(0.75f), fontSize = 12.sp, modifier = Modifier.padding(6.dp)) }
                    }
                }
            }

            // BOTTOM BAR
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (attachedImageUri != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(12.dp)).background(glassBg).padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("📷 Photo attached", fontSize = 12.sp, color = ink, fontWeight = FontWeight.Medium)
                        Text("Remove", fontSize = 12.sp, color = Color(0xFFEF4444), modifier = Modifier.clickable { attachedImageUri = null })
                    }
                }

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
                        Text("📷", fontSize = 17.sp, modifier = Modifier.clickable { imagePicker.launch("image/*") }.padding(6.dp))
                        TextField(
                            value = input,
                            onValueChange = { input = it },
                            placeholder = { Text("Ask deeply...", color = muted, fontSize = 14.sp) },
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
                            .height(52.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (listening) Color(0x9922D3EE) else glassBg)
                            .border(1.dp, glassBorder, RoundedCornerShape(999.dp))
                            .clickable { toggleInAppVoice() }
                            .padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("📷", fontSize = 17.sp, modifier = Modifier.clickable { imagePicker.launch("image/*") })
                        Text(if (listening) "Listening... tap to stop" else "Tap to talk", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = ink)
                        Text("⌨️", fontSize = 18.sp, modifier = Modifier.clickable { keyboardMode = true })
                    }
                }
                Spacer(Modifier.height(5.dp))
                Text("Deep mode: $deepThinking · Voice: ${if (voiceMode == "gemini") "Studio AI" else "System"}", fontSize = 11.sp, color = ink.copy(0.68f))
            }
        }

        // MODALS
        if (openSheet != null) {
            Box(
                modifier = Modifier.fillMaxSize().background(Color(0x55000000)).clickable { openSheet = null },
                contentAlignment = Alignment.BottomCenter
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth().fillMaxHeight(0.86f).clickable(enabled = false) {},
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    color = cardBg
                ) {
                    when (openSheet) {
                        "memory" -> MemorySheet(cardInner, ink, muted, memoryMap,
                            onSave = { k, v -> memoryMap[k] = v; Prefs.put(ctx, "mem_$k", v) },
                            onCopyAll = {
                                val all = MEMORY_TABS.joinToString("\n\n") { "[$it]\n${memoryMap[it].orEmpty()}" }
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Memory", all))
                                Toast.makeText(ctx, "Copied!", Toast.LENGTH_SHORT).show()
                            },
                            onClose = { openSheet = null }
                        )
                        "scenes" -> ScenesSheet(cardInner, ink, muted, adoptedIds, activeScene,
                            onAdopt = { s ->
                                adoptedIds = adoptedIds + s.id
                                Prefs.saveAdopted(ctx, adoptedIds)
                                activeScene = s
                                openSheet = null
                                Toast.makeText(ctx, "${s.title} active!", Toast.LENGTH_SHORT).show()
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
                            SelfCheckSheet(cardInner, ink, muted, apiKey.isNotBlank(), notifOk, batteryOk,
                                onFixModel = { openSheet = "settings" },
                                onAllowNotif = { if (Build.VERSION.SDK_INT >= 33) notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                                onOpenBattery = { runCatching { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } },
                                onClose = { openSheet = null }
                            )
                        }
                        "settings" -> SettingsSheet(
                            cardInner, ink, muted, apiKey, modelName, deepThinking, isLight, voiceMode, voicePitch, voiceSpeed,
                            onSave = { k, m, d, l, vm, vp, vs ->
                                apiKey = k; modelName = m; deepThinking = d; isLight = l
                                voiceMode = vm; voicePitch = vp; voiceSpeed = vs
                                Prefs.put(ctx, "api_key", k)
                                Prefs.put(ctx, "model", m)
                                Prefs.put(ctx, "deep_thinking", d)
                                Prefs.putBool(ctx, "light_mode", l)
                                Prefs.put(ctx, "voice_mode", vm)
                                Prefs.putFloat(ctx, "voice_pitch", vp)
                                Prefs.putFloat(ctx, "voice_speed", vs)
                                openSheet = null
                                Toast.makeText(ctx, "Settings saved!", Toast.LENGTH_SHORT).show()
                            },
                            onClearChat = {
                                bubbles = emptyList()
                                Prefs.saveChat(ctx, bubbles)
                                openSheet = null
                                Toast.makeText(ctx, "Chat cleared!", Toast.LENGTH_SHORT).show()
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
            Box(modifier = Modifier.size(34.dp).clip(CircleShape).background(muted.copy(0.16f)).clickable { onClose() }, contentAlignment = Alignment.Center) {
                Text("✕", color = ink, fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun MemorySheet(cardInner: Color, ink: Color, muted: Color, memoryMap: Map<String, String>, onSave: (String, String) -> Unit, onCopyAll: () -> Unit, onClose: () -> Unit) {
    var selTab by remember { mutableStateOf("Guard") }
    var draft by remember(selTab) { mutableStateOf(memoryMap[selTab].orEmpty()) }
    Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
        SheetHeader("What it remembers", ink = ink, muted = muted, onClose = onClose, trailing = {
            Box(modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(cardInner).clickable { onCopyAll() }.padding(horizontal = 12.dp, vertical = 7.dp)) {
                Text("Copy all", fontSize = 12.sp, color = ink, fontWeight = FontWeight.SemiBold)
            }
        })
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MEMORY_TABS.forEach { t ->
                val sel = selTab == t
                Box(modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(if (sel) cardInner else Color.Transparent).border(1.dp, if (sel) Color(0xFF4F6DF5) else muted.copy(0.25f), RoundedCornerShape(999.dp)).clickable { selTab = t }.padding(horizontal = 14.dp, vertical = 7.dp)) {
                    Text(t, fontSize = 13.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium, color = ink)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(cardInner).padding(16.dp)) {
            Text(selTab, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = ink)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = draft, onValueChange = { draft = it; onSave(selTab, it) }, placeholder = { Text("Write here...", color = muted) }, modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp), shape = RoundedCornerShape(14.dp))
            Spacer(Modifier.height(6.dp))
            Text("${draft.length} / 2000", fontSize = 11.sp, color = muted)
        }
    }
}

@Composable
private fun ScenesSheet(cardInner: Color, ink: Color, muted: Color, adoptedIds: Set<String>, activeScene: SceneItem?, onAdopt: (SceneItem) -> Unit, onClearActive: () -> Unit, onClose: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
        SheetHeader("Scenes", "Ways of working it worked out with you", ink, muted, onClose)
        if (activeScene != null) {
            Row(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF3F5FF5).copy(0.14f)).padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Active: ${activeScene.title}", color = ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text("Clear", color = Color(0xFF3F5FF5), fontWeight = FontWeight.Bold, modifier = Modifier.clickable { onClearActive() })
            }
            Spacer(Modifier.height(12.dp))
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(READY_SCENES) { s ->
                val adopted = adoptedIds.contains(s.id)
                Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(cardInner).padding(14.dp)) {
                    Text(s.title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = ink)
                    Text(s.description, fontSize = 12.5.sp, color = muted)
                    Spacer(Modifier.height(8.dp))
                    Box(modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(if (adopted) Color(0xFF22C55E).copy(0.18f) else Color.White).clickable { onAdopt(s) }.padding(horizontal = 16.dp, vertical = 7.dp)) {
                        Text(if (activeScene?.id == s.id) "Active" else "Adopt", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF151822))
                    }
                }
            }
        }
    }
}

@Composable
private fun SelfCheckSheet(cardInner: Color, ink: Color, muted: Color, modelOk: Boolean, notifOk: Boolean, batteryOk: Boolean, onFixModel: () -> Unit, onAllowNotif: () -> Unit, onOpenBattery: () -> Unit, onClose: () -> Unit) {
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
            if (!ok) Text(actionLabel, color = Color(0xFF3F5FF5), fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, modifier = Modifier.clickable { onAction() })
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
    voiceMode: String,
    voicePitch: Float,
    voiceSpeed: Float,
    onSave: (String, String, String, Boolean, String, Float, Float) -> Unit,
    onClearChat: () -> Unit,
    onClose: () -> Unit
) {
    var k by remember { mutableStateOf(apiKey) }
    var m by remember { mutableStateOf(modelName) }
    var d by remember { mutableStateOf(deepThinking) }
    var l by remember { mutableStateOf(isLight) }
    var vm by remember { mutableStateOf(voiceMode) }
    var vp by remember { mutableFloatStateOf(voicePitch) }
    var vs by remember { mutableFloatStateOf(voiceSpeed) }

    Column(modifier = Modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SheetHeader("Settings", "Deep answers, AI voice & appearance", ink, muted, onClose)

        Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(cardInner).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Backend", fontWeight = FontWeight.Bold, color = ink)
            OutlinedTextField(value = k, onValueChange = { k = it }, label = { Text("Gemini API key") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = m, onValueChange = { m = it }, label = { Text("Model (auto-fallback active)") }, modifier = Modifier.fillMaxWidth())
            Text("Deep answers mode", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = ink)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("On", "Auto", "Off").forEach { opt ->
                    FilterChip(selected = d == opt, onClick = { d = opt }, label = { Text(opt) })
                }
            }
        }

        Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(cardInner).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Voice (Speaking)", fontWeight = FontWeight.Bold, color = ink)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = vm == "gemini", onClick = { vm = "gemini" }, label = { Text("Gemini AI Voice") })
                FilterChip(selected = vm == "system", onClick = { vm = "system" }, label = { Text("System TTS") })
            }
            Text("System Pitch: ${"%.2f".format(vp)}", fontSize = 12.sp, color = muted)
            Slider(value = vp, onValueChange = { vp = it }, valueRange = 0.7f..1.4f)
            Text("System Speed: ${"%.2f".format(vs)}", fontSize = 12.sp, color = muted)
            Slider(value = vs, onValueChange = { vs = it }, valueRange = 0.7f..1.35f)
        }

        Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(cardInner).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Appearance", fontWeight = FontWeight.Bold, color = ink)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = l, onClick = { l = true }, label = { Text("Light") })
                FilterChip(selected = !l, onClick = { l = false }, label = { Text("Dark") })
            }
        }

        Button(
            onClick = { onSave(k, m, d, l, vm, vp, vs) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3F5FF5))
        ) { Text("Save", color = Color.White, fontWeight = FontWeight.Bold) }

        OutlinedButton(onClick = onClearChat, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(999.dp)) {
            Text("Clear chat history", color = Color(0xFFEF4444))
        }
    }
}
