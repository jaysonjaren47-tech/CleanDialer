package com.jason.cleandialer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.*
import android.hardware.*
import android.media.*
import android.net.Uri
import android.os.*
import android.provider.*
import android.telecom.TelecomManager
import android.view.accessibility.AccessibilityEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Listens to the microphone during a call: drives the pill waves and records when asked. */
object CallAudio {
    @Volatile var level = 0f
    @Volatile var live = false
    var recording by mutableStateOf(false)
    var last by mutableStateOf<Uri?>(null)
    private var thread: Thread? = null

    fun start(c: Context) {
        if (thread != null || !c.has(Manifest.permission.RECORD_AUDIO)) return
        last = null
        thread = Thread { listenTo(c) }.also { it.start() }
    }

    fun stop() { thread?.interrupt(); thread = null; recording = false }

    @android.annotation.SuppressLint("MissingPermission")
    private fun listenTo(c: Context) {
        val mic = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 8000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 8000)
                .apply { startRecording() }
        }.getOrNull() ?: return
        val buf = ByteArray(800)
        val pcm = File(c.cacheDir, "call.pcm")
        var out: OutputStream? = null
        while (!Thread.currentThread().isInterrupted) {
            val n = mic.read(buf, 0, buf.size)
            if (n <= 0) break
            var peak = 0
            for (i in 0 until n - 1 step 2) peak = maxOf(peak, abs((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 255)))
            level = (peak / 9000f).coerceAtMost(1f)
            if (peak > 300) live = true
            if (recording) {
                val target = out ?: pcm.outputStream().also { out = it }
                target.write(buf, 0, n)
            } else out?.let { it.close(); out = null; save(c, pcm) }
        }
        mic.release()
        level = 0f
        live = false
        out?.let { it.close(); save(c, pcm) }
    }

    /** Writes a WAV file into Music/CallRecordings. */
    private fun save(c: Context, pcm: File) {
        runCatching {
            val size = pcm.length().toInt()
            val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16)
                .putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
                .put("data".toByteArray()).putInt(size)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "Call_${System.currentTimeMillis()}.wav")
                put(MediaStore.MediaColumns.MIME_TYPE, "audio/wav")
                if (Build.VERSION.SDK_INT >= 29) put(MediaStore.MediaColumns.RELATIVE_PATH, "Music/CallRecordings")
            }
            val uri = c.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)!!
            c.contentResolver.openOutputStream(uri)!!.use { o -> o.write(h.array()); pcm.inputStream().use { it.copyTo(o) } }
            last = uri
        }
    }
}

/** Android lets an ordinary app use the microphone in a call only while its accessibility service is on. */
class VoiceAccessService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
}

@Composable
fun RecordButton() {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) CallAudio.start(context.applicationContext)
    }
    TextButton(onClick = {
        val allowed = Settings.Secure.getString(context.contentResolver, "enabled_accessibility_services")
            ?.contains(context.packageName) == true
        when {
            !context.has(Manifest.permission.RECORD_AUDIO) -> ask.launch(Manifest.permission.RECORD_AUDIO)
            !allowed -> context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            else -> {
                CallAudio.start(context.applicationContext)
                CallAudio.recording = !CallAudio.recording
            }
        }
    }) { Text(if (CallAudio.recording) "\u25CF Stop recording" else "\u25CB Record call", color = Color.White) }
}

private fun sensorListener(f: (Float, Float) -> Unit) = object : SensorEventListener {
    override fun onSensorChanged(e: SensorEvent) = f(e.values[0], e.values[2])
    override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
}

object Tilt { var angle by mutableStateOf(0f) }

@Composable
fun TiltLight() {
    val context = LocalContext.current
    LifecycleResumeEffect(Unit) {
        val sensors = context.getSystemService(SensorManager::class.java)
        val listener = sensorListener { x, _ -> Tilt.angle = x * 0.35f }
        sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sensors.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI)
        }
        onPauseOrDispose { sensors.unregisterListener(listener) }
    }
}

/** While ringing: turning the phone face down silences it, and chosen people get a heartbeat vibration. */
class Ringer(private val context: Context) {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val vibrator = context.getSystemService(Vibrator::class.java)
    private var ringing = false
    private var wasUp = false
    private val listener = sensorListener { _, z ->
        if (z > 7) wasUp = true
        if (z < -8 && wasUp) {
            wasUp = false
            runCatching { context.getSystemService(TelecomManager::class.java).silenceRinger() }
            vibrator.cancel()
        }
    }

    fun update(number: String?) {
        if ((number != null) == ringing) return
        ringing = number != null
        if (number == null) {
            sensors.unregisterListener(listener)
            vibrator.cancel()
            wasUp = false
            return
        }
        sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sensors.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI)
        }
        val silent = context.getSystemService(AudioManager::class.java).ringerMode == AudioManager.RINGER_MODE_SILENT
        if (!silent && Specials.load(context, number)?.vibrate == true) {
            vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 120, 100, 300, 700), 0))
        }
    }
}

data class Special(val color: Int, val hearts: Boolean, val vibrate: Boolean, val photo: String)

private val palette = listOf(
    "Pink" to Color(0xFFFF3D7F), "Blue" to Color(0xFF2F80FF), "Green" to Color(0xFF2ECC71), "Purple" to Color(0xFF9B51E0),
)

object Specials {
    private fun prefs(c: Context) = c.getSharedPreferences("special", 0)
    private fun key(n: String) = n.filter { it.isDigit() }.takeLast(9)
    fun load(c: Context, n: String): Special? = prefs(c).getString(key(n), null)?.split("|", limit = 4)
        ?.let { Special(it[0].toInt(), it[1].toBoolean(), it[2].toBoolean(), it[3]) }
    fun save(c: Context, n: String, s: Special?) =
        prefs(c).edit().putString(key(n), s?.run { "$color|$hearts|$vibrate|$photo" }).apply()
}

@Composable
fun SpecialButton(number: String, modifier: Modifier) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var s by remember(number) { mutableStateOf(Specials.load(context, number) ?: Special(0, true, true, "")) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            s = s.copy(photo = uri.toString())
        }
    }
    Text(
        "Special call screen", color = colors.accent, fontSize = 17.sp,
        modifier = modifier.fillMaxWidth().clickable { open = true }.padding(16.dp),
    )
    if (!open) return
    AlertDialog(
        onDismissRequest = { open = false },
        containerColor = colors.surface,
        shape = RoundedCornerShape(24.dp),
        title = { Text("Special call screen", color = colors.text, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                OptionRow("Colour", palette[s.color].first) { s = s.copy(color = (s.color + 1) % palette.size) }
                OptionRow("Floating hearts", if (s.hearts) "On" else "Off") { s = s.copy(hearts = !s.hearts) }
                OptionRow("Heartbeat vibration", if (s.vibrate) "On" else "Off") { s = s.copy(vibrate = !s.vibrate) }
                OptionRow("Photo", if (s.photo.isEmpty()) "Choose" else "Change") { pick.launch(arrayOf("image/*")) }
            }
        },
        confirmButton = { TextButton(onClick = { Specials.save(context, number, s); open = false }) { Text("Save", fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = { Specials.save(context, number, null); open = false }) { Text("Remove", color = colors.red) } },
    )
}

@Composable
private fun OptionRow(label: String, value: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp)) {
        Text(label, color = colors.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
        Text(value, color = colors.accent, fontSize = 16.sp)
    }
}

@Composable
fun SpecialOverlay(s: Special) {
    val color = palette[s.color].second
    val time = rememberInfiniteTransition(label = "special").animateFloat(
        0f, 1f, infiniteRepeatable(tween(6000, easing = LinearEasing)), label = "rise"
    )
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(color.copy(alpha = 0.45f), Color.Transparent, color.copy(alpha = 0.55f)))))
    if (!s.hearts) return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        repeat(9) { i ->
            Text(
                "\u2665", color = color.copy(alpha = 0.8f), fontSize = (18 + i % 3 * 10).sp,
                modifier = Modifier.offset {
                    IntOffset(w * (i * 37 % 100) / 100, (h * (1f - (time.value + i / 9f) % 1f)).toInt())
                },
            )
        }
    }
}

@Composable
fun BlockButton(number: String) {
    val context = LocalContext.current
    var blocked by remember(number) {
        mutableStateOf(runCatching { BlockedNumberContract.isBlocked(context, number) }.getOrDefault(false))
    }
    if (number.isBlank()) return
    TextButton(onClick = {
        runCatching {
            if (blocked) BlockedNumberContract.unblock(context, number)
            else context.contentResolver.insert(
                BlockedNumberContract.BlockedNumbers.CONTENT_URI,
                ContentValues().apply { put(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, number) },
            )
            blocked = !blocked
        }
    }) { Text(if (blocked) "Unblock" else "Block", color = Color.Red) }
}

class AfterCallActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.init(this)
        val number = intent.getStringExtra("number").orEmpty()
        val name = intent.getStringExtra("name").orEmpty()
        val length = intent.getStringExtra("length").orEmpty()
        fun go(next: Intent) { runCatching { startActivity(next) }; finish() }
        setContent {
            DialerTheme {
                AlertDialog(
                    onDismissRequest = { finish() },
                    title = { Text(name) },
                    text = { Text("Call ended, $length") },
                    confirmButton = {
                        Column(horizontalAlignment = Alignment.End) {
                            TextButton(onClick = { go(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number"))) }) { Text("Message") }
                            TextButton(onClick = {
                                go(Intent(AlarmClock.ACTION_SET_TIMER)
                                    .putExtra(AlarmClock.EXTRA_LENGTH, 3600)
                                    .putExtra(AlarmClock.EXTRA_MESSAGE, "Call back $name"))
                            }) { Text("Remind me to call back (1 hour)") }
                            CallAudio.last?.let { uri ->
                                TextButton(onClick = {
                                    val send = Intent(Intent.ACTION_SEND).setType("audio/wav")
                                        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    go(Intent.createChooser(send, "Share recording"))
                                }) { Text("Share recording") }
                            }
                            TextButton(onClick = { finish() }) { Text("Close") }
                        }
                    },
                )
            }
        }
    }
}
