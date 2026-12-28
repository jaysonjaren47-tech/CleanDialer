package com.jason.cleandialer

import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.graphics.Shadow
import kotlin.math.abs
import android.telecom.CallAudioState
import android.widget.Toast
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CallMerge
import androidx.compose.material.icons.filled.SwapCalls
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.animation.core.*
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.cos
import kotlin.math.sin
import android.content.Intent
import android.os.Bundle
import android.telecom.Call
import android.telecom.PhoneAccountHandle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Full-screen call screen: dialing, in-call controls and incoming call (answer / decline). */
class InCallActivity : ComponentActivity() {

    private var slideRequested by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AppSettings.init(this)
        slideRequested = intent.getBooleanExtra(EXTRA_SLIDE, false)
        setContent { DialerTheme { CallUI(slideRequested, onFinish = { finish() }); TiltLight() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        slideRequested = intent.getBooleanExtra(EXTRA_SLIDE, slideRequested)
    }

    // While this screen is in front, the floating call pill is hidden. Leave it and the pill appears.
    override fun onStart() {
        super.onStart()
        CallManager.setScreenVisible(true)
    }

    override fun onStop() {
        CallManager.setScreenVisible(false)
        super.onStop()
    }

    companion object {
        const val EXTRA_SLIDE = "slide"
    }
}

@Composable
private fun CallUI(slideRequested: Boolean, onFinish: () -> Unit) {
    val context = LocalContext.current
    val snapshot by CallManager.snapshot.collectAsState()
    val speakerOn by CallManager.speakerOn.collectAsState()
    val muted by CallManager.muted.collectAsState()

    // Re-evaluated on every call change because the snapshot version changes.
    val call: Call? = snapshot.version.let { CallManager.primaryCall() }

    LaunchedEffect(snapshot.calls.isEmpty()) {
        if (snapshot.calls.isEmpty()) onFinish()
    }
    if (call == null) return

    // Clock that ticks once a second for the call timer.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }

    val number = call.details.handle?.schemeSpecificPart.orEmpty()
    val info = remember(number) { ContactLookup.infoFor(context, number) }
    val special = remember(number) { Specials.load(context, number) }
    val photo = rememberPhoto(special?.photo?.ifEmpty { null } ?: info.photoUri)
    val displayName = if (call.details.hasProperty(Call.Details.PROPERTY_CONFERENCE)) "Conference" else info.name
        ?: call.details.callerDisplayName?.takeIf { it.isNotBlank() }
        ?: "Unknown number"

    val state = call.state
    val statusText = when (state) {
        Call.STATE_RINGING -> "Incoming call"
        Call.STATE_ACTIVE -> {
            val start = call.details.connectTimeMillis
            val secs = if (start > 0) ((now - start) / 1000).coerceAtLeast(0) else 0
            formatDuration(secs)
        }
        Call.STATE_HOLDING -> "On hold"
        Call.STATE_SELECT_PHONE_ACCOUNT -> "Choose a SIM"
        Call.STATE_DISCONNECTED, Call.STATE_DISCONNECTING -> "Call ended"
        else -> "Dialing..."
    }

    var showKeypad by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }

    // Android asks the dialer to pick the SIM when the phone has two SIMs and no default for calls.
    if (state == Call.STATE_SELECT_PHONE_ACCOUNT) {
        val options = remember(call) {
            @Suppress("DEPRECATION")
            val handles = call.details.intentExtras
                ?.getParcelableArrayList<PhoneAccountHandle>(Call.AVAILABLE_PHONE_ACCOUNTS)
                ?: call.details.extras?.getParcelableArrayList<PhoneAccountHandle>(Call.AVAILABLE_PHONE_ACCOUNTS)
                ?: arrayListOf()
            handles.mapIndexed { i, h -> SimOption(h, simLabel(context, h, i)) }
        }
        SimChooserDialog(
            options = options,
            onPick = { call.phoneAccountSelected(it.handle, false) },
            onDismiss = { call.disconnect() },
        )
    }

    fun openContactCard() {
        val id = info.contactId
        if (id != null) openContact(context, id) else addContact(context, number)
    }

    Box(Modifier.fillMaxSize()) {
        CallBackground(photo)
        special?.let { SpecialOverlay(it) }

        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(28.dp))
            Text(statusText, color = Color.White.copy(alpha = 0.75f), fontSize = 18.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                displayName, color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center, maxLines = 2,
            )
            if (displayName != number && number.isNotBlank()) {
                Text(number, color = Color.White.copy(alpha = 0.75f), fontSize = 20.sp)
            }

            Spacer(Modifier.weight(1f))

            if (showKeypad && state != Call.STATE_RINGING) {
                InCallKeypad(typed) { digit ->
                    typed += digit
                    CallManager.sendDigit(call, digit)
                }
            } else {
                // Tap the picture to open the contact (or to save an unknown number).
                GlassAvatar(displayName, photo, onClick = { openContactCard() })
            }

            Spacer(Modifier.weight(1f))

            if (state == Call.STATE_RINGING) {
                val locked = remember {
                    context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
                }
                val useSlider = when (AppSettings.slideMode) {
                    SlideMode.Always -> true
                    SlideMode.OnlyLocked -> slideRequested || locked
                    SlideMode.Never -> false
                }
                Column(
                    Modifier.fillMaxWidth().padding(bottom = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (useSlider) {
                        SlideControl("slide to answer", Icons.Filled.Call, Color(0xFF30B94D), toRight = true) {
                            CallManager.answer(call)
                        }
                        Spacer(Modifier.height(16.dp))
                        SlideControl("slide to decline", Icons.Filled.CallEnd, Color(0xFFE0222D), toRight = false) {
                            CallManager.decline(call)
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            CallButton(Icons.Filled.CallEnd, "Decline", container = Color(0xFFD0101B)) {
                                CallManager.decline(call)
                            }
                            CallButton(Icons.Filled.Call, "Accept", container = Color(0xFF248A3D)) {
                                CallManager.answer(call)
                            }
                        }
                    }
                    if (number.isNotBlank()) QuickReply(call, number)
                }
            } else {
                val canHold = call.details.can(Call.Details.CAPABILITY_HOLD)

                Column(Modifier.padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    Box(Modifier.align(Alignment.CenterHorizontally)) { RecordButton() }
                    val held = snapshot.calls.firstOrNull { it.state == Call.STATE_HOLDING && it != call && it.parent == null }
                    if (held != null) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            CallButton(Icons.Filled.SwapCalls, "Swap") { held.unhold() }
                            CallButton(Icons.Filled.CallMerge, "Merge") { CallManager.merge(call, held) }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        AudioButton(speakerOn)
                        CallButton(Icons.Filled.Pause, "Hold", on = state == Call.STATE_HOLDING, enabled = canHold) {
                            CallManager.toggleHold(call)
                        }
                        CallButton(if (muted) Icons.Filled.MicOff else Icons.Filled.Mic, "Mute", on = muted) {
                            CallManager.toggleMute()
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        CallButton(Icons.Filled.Add, "Add") {
                            // The call keeps going in the background and the call pill shows at the top.
                            context.startActivity(
                                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                        CallButton(Icons.Filled.CallEnd, "End call", container = Color(0xFFD0101B)) {
                            CallManager.end(call)
                        }
                        CallButton(Icons.Filled.Dialpad, if (showKeypad) "Hide" else "Keypad", on = showKeypad) {
                            showKeypad = !showKeypad
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Liquid glass pieces
// ---------------------------------------------------------------------------------------------

@Composable
private fun AudioButton(speakerOn: Boolean) {
    val route by CallManager.route.collectAsState()
    var open by remember { mutableStateOf(false) }
    val bluetooth = route == CallAudioState.ROUTE_BLUETOOTH
    Box {
        CallButton(
            if (bluetooth) Icons.Filled.Bluetooth else Icons.AutoMirrored.Filled.VolumeUp,
            if (bluetooth) "Bluetooth" else "Speaker",
            on = speakerOn || bluetooth,
        ) { if (CallManager.bluetoothAvailable()) open = true else CallManager.toggleSpeaker() }
        DropdownMenu(open, { open = false }) {
            listOf(
                "Phone" to CallAudioState.ROUTE_WIRED_OR_EARPIECE,
                "Speaker" to CallAudioState.ROUTE_SPEAKER,
                "Bluetooth" to CallAudioState.ROUTE_BLUETOOTH,
            ).forEach { (label, target) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { open = false; CallManager.setRoute(target) })
            }
        }
    }
}

@Composable
private fun QuickReply(call: Call, number: String) {
    val context = LocalContext.current.applicationContext
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text("Reply with message", color = Color.White) }
        DropdownMenu(open, { open = false }) {
            listOf(
                "I'll call you back.", "I'm in a meeting.", "I'm busy right now.",
                "I'm driving. I'll call later.", "Please text me.",
            ).forEach { message ->
                DropdownMenuItem(text = { Text(message) }, onClick = {
                    open = false
                    CallManager.decline(call)
                    val ok = SmsSender.send(context, number, message, -1)
                    Toast.makeText(context, if (ok) "Sending message" else "Message not sent", Toast.LENGTH_SHORT).show()
                })
            }
        }
    }
}

private val GlassRim = Brush.linearGradient(
    listOf(Color.White.copy(alpha = 0.75f), Color.White.copy(alpha = 0.06f), Color.White.copy(alpha = 0.4f))
)

/**
 * Soft, blurry colourful backdrop like the glass reference. With a contact photo, the photo is blurred and
 * used as the backdrop instead.
 */
@Composable
private fun CallBackground(photo: ImageBitmap?) {
    val drift = rememberInfiniteTransition(label = "backdrop").animateFloat(
        0f, 6.2832f, infiniteRepeatable(tween(14000, easing = LinearEasing)), label = "drift"
    )
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (photo != null) {
            Image(
                bitmap = photo,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    val zoom = 1.18f + 0.08f * sin(drift.value)
                    scaleX = zoom
                    scaleY = zoom
                }.blur(48.dp),
            )
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.38f)))
        } else {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF4E6E9E), Color(0xFFB39466), Color(0xFF55627F), Color(0xFF2A3420))
                    )
                )
            )
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                fun glow(color: Color, x: Float, y: Float, radius: Float) {
                    val cx = x + sin(drift.value + radius) * w * 0.16f
                    val cy = y + cos(drift.value + radius) * h * 0.08f
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(color.copy(alpha = 0.85f), Color.Transparent),
                            center = Offset(cx, cy),
                            radius = radius,
                        ),
                        radius = radius,
                        center = Offset(cx, cy),
                    )
                }
                glow(Color(0xFFFFC67D), w * 0.15f, h * 0.36f, w * 0.75f)
                glow(Color(0xFF8DB4E8), w * 0.9f, h * 0.12f, w * 0.7f)
                glow(Color(0xFFE8A06A), w * 0.7f, h * 0.5f, w * 0.6f)
                glow(Color(0xFF6C8B3E), w * 0.2f, h * 0.92f, w * 0.7f)
            }
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.12f)))
        }
    }
}

/** Big translucent circle with a bright rim. Shows the photo if there is one, otherwise the first letter. */
@Composable
private fun GlassAvatar(name: String, photo: ImageBitmap?, onClick: () -> Unit) {
    Box(
        Modifier
            .size(260.dp)
            .liquidGlass(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (photo != null) {
            Image(
                bitmap = photo,
                contentDescription = "Contact",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "#",
                color = Color.White.copy(alpha = 0.88f),
                fontSize = 120.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun CallButton(
    icon: ImageVector,
    label: String,
    container: Color? = null,
    on: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    // Glass circle by default. A toggled-on button turns bright white with a dark icon, like the iPhone.
    val fillModifier = when {
        container != null -> Modifier.background(container, CircleShape)
        on -> Modifier.background(Color.White.copy(alpha = 0.92f), CircleShape)
        else -> Modifier
    }
    val iconColor = if (container == null && on) Color(0xFF14102A) else Color.White
    val dim = if (enabled) 1f else 0.45f
    val press = remember { MutableInteractionSource() }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(84.dp)
                .liquidGlass(CircleShape, press)
                .then(fillModifier)
                .clickable(press, LocalIndication.current, enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, label, tint = iconColor.copy(alpha = dim), modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(label, color = Color.White.copy(alpha = dim), fontSize = 16.sp)
    }
}

/** Drag the round button along the track: to the right to answer, to the left to decline. */
@Composable
private fun SlideControl(label: String, icon: ImageVector, color: Color, toRight: Boolean, onDone: () -> Unit) {
    val density = LocalDensity.current
    val knob = 64.dp
    var trackWidthPx by remember { mutableStateOf(0f) }
    var offsetPx by remember { mutableStateOf(0f) }
    val maxOffset = (trackWidthPx - with(density) { (knob + 8.dp).toPx() }).coerceAtLeast(1f)
    val direction = if (toRight) 1 else -1
    val phase = rememberInfiniteTransition(label = "chevrons").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "wave"
    )

    Box(
        Modifier
            .fillMaxWidth()
            .height(72.dp)
            .liquidGlass(RoundedCornerShape(50))
            .onSizeChanged { trackWidthPx = it.width.toFloat() },
        contentAlignment = if (toRight) Alignment.CenterStart else Alignment.CenterEnd,
    ) {
        val fade = (1f - offsetPx / maxOffset).coerceIn(0f, 1f)
        Row(
            Modifier.align(Alignment.Center).padding(start = if (toRight) knob else 0.dp, end = if (toRight) 0.dp else knob),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val words: @Composable () -> Unit = {
                Text(label, color = Color.White.copy(alpha = 0.9f * fade), fontSize = 17.sp, modifier = Modifier.padding(horizontal = 8.dp))
            }
            // Three arrows that light up one after another in the sliding direction.
            val arrows: @Composable () -> Unit = {
                repeat(3) { i ->
                    val order = if (toRight) i else 2 - i
                    val shine = (1f - abs(phase.value * 5f - 1f - order)).coerceAtLeast(0f)
                    val alpha = (0.25f + 0.75f * shine) * fade
                    Text(
                        if (toRight) "\u203A" else "\u2039",
                        color = Color.White.copy(alpha = alpha),
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        style = LocalTextStyle.current.copy(
                            shadow = Shadow(color.copy(alpha = fade), blurRadius = 4f + 28f * shine)
                        ),
                    )
                }
            }
            if (toRight) { arrows(); words() } else { words(); arrows() }
        }
        Box(
            Modifier
                .padding(horizontal = 4.dp)
                .offset { IntOffset(direction * offsetPx.toInt(), 0) }
                .size(knob)
                .clip(CircleShape)
                .background(color)
                .pointerInput(maxOffset) {
                    detectHorizontalDragGestures(
                        onDragEnd = { if (offsetPx >= maxOffset * 0.85f) onDone() else offsetPx = 0f },
                        onDragCancel = { offsetPx = 0f },
                    ) { change, drag ->
                        change.consume()
                        offsetPx = (offsetPx + direction * drag).coerceIn(0f, maxOffset)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, label, tint = Color.White, modifier = Modifier.size(30.dp))
        }
    }
}

/** Dial pad shown during a call; every key is sent to the other side as a tone. */
@Composable
private fun InCallKeypad(typed: String, onDigit: (Char) -> Unit) {
    val rows = listOf("123", "456", "789", "*0#")
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(typed.takeLast(14), color = Color.White, fontSize = 30.sp, modifier = Modifier.height(44.dp))
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                row.forEach { ch ->
                    val press = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .size(70.dp)
                            .liquidGlass(CircleShape, press)
                            .clickable(press, LocalIndication.current) { onDigit(ch) },
                        contentAlignment = Alignment.Center,
                    ) { Text(ch.toString(), color = Color.White, fontSize = 28.sp) }
                }
            }
        }
    }
}
