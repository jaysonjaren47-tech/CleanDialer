package com.jason.cleandialer

import android.content.Intent
import android.os.Bundle
import android.telecom.Call
import android.telecom.CallAudioState
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Full-screen call screen: dialing, in-call controls and incoming call (answer / decline). */
class InCallActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AppSettings.init(this)
        setContent { DialerTheme { CallUI(onFinish = { finish() }) } }
    }
}

@Composable
private fun CallUI(onFinish: () -> Unit) {
    val context = LocalContext.current
    val snapshot by CallManager.snapshot.collectAsState()
    val audio by CallManager.audio.collectAsState()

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
    val displayName = info.name
        ?: call.details.callerDisplayName?.takeIf { it.isNotBlank() }
        ?: number.ifBlank { "Unknown" }

    val state = call.state
    val statusText = when (state) {
        Call.STATE_RINGING -> "Incoming call"
        Call.STATE_ACTIVE -> {
            val start = call.details.connectTimeMillis
            val secs = if (start > 0) ((now - start) / 1000).coerceAtLeast(0) else 0
            formatDuration(secs)
        }
        Call.STATE_HOLDING -> "On hold"
        Call.STATE_DISCONNECTED, Call.STATE_DISCONNECTING -> "Call ended"
        else -> "Dialing..."
    }

    var showKeypad by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF626872), Color(0xFF2A2440), Color(0xFF14102A))))
    ) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(28.dp))
            Text(statusText, color = Color.White.copy(alpha = 0.7f), fontSize = 18.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                displayName, color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center, maxLines = 2,
            )
            if (displayName != number && number.isNotBlank()) {
                Text(number, color = Color.White.copy(alpha = 0.7f), fontSize = 20.sp)
            }

            Spacer(Modifier.weight(1f))

            if (showKeypad && state != Call.STATE_RINGING) {
                InCallKeypad(typed) { digit ->
                    typed += digit
                    CallManager.sendDigit(call, digit)
                }
            } else {
                Avatar(displayName, info.photoUri, size = 280.dp)
            }

            Spacer(Modifier.weight(1f))

            if (state == Call.STATE_RINGING) {
                val locked = remember {
                    context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
                }
                val useSlider = when (AppSettings.slideMode) {
                    SlideMode.Always -> true
                    SlideMode.OnlyLocked -> locked
                    SlideMode.Never -> false
                }
                Column(
                    Modifier.fillMaxWidth().padding(bottom = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (useSlider) {
                        SlideToAnswer(onAnswer = { CallManager.answer(call) })
                        Spacer(Modifier.height(28.dp))
                        CallButton(Icons.Filled.CallEnd, "Decline", Color(0xFFD70015), Color.White) {
                            CallManager.decline(call)
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            CallButton(Icons.Filled.CallEnd, "Decline", Color(0xFFD70015), Color.White) {
                                CallManager.decline(call)
                            }
                            CallButton(Icons.Filled.Call, "Accept", Color(0xFF248A3D), Color.White) {
                                CallManager.answer(call)
                            }
                        }
                    }
                }
            } else {
                val speakerOn = audio?.route == CallAudioState.ROUTE_SPEAKER
                val muted = audio?.isMuted == true
                val canHold = call.details.can(Call.Details.CAPABILITY_HOLD)

                Column(Modifier.padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        CallButton(Icons.AutoMirrored.Filled.VolumeUp, "Speaker", on = speakerOn) {
                            CallManager.toggleSpeaker()
                        }
                        CallButton(Icons.Filled.Pause, "Hold", on = state == Call.STATE_HOLDING, enabled = canHold) {
                            CallManager.toggleHold(call)
                        }
                        CallButton(if (muted) Icons.Filled.MicOff else Icons.Filled.Mic, "Mute", on = muted) {
                            CallManager.toggleMute()
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        CallButton(Icons.Filled.Add, "Add") {
                            context.startActivity(
                                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                        CallButton(Icons.Filled.CallEnd, "End call", Color(0xFFB00010), Color.White) {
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

@Composable
private fun CallButton(
    icon: ImageVector,
    label: String,
    container: Color? = null,
    content: Color = Color.White,
    on: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    // Toggled buttons turn white with a dark icon, like the iOS in-call screen.
    val bg = container ?: if (on) Color.White else Color.White.copy(alpha = 0.18f)
    val fg = if (container == null && on) Color(0xFF14102A) else content
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(88.dp)
                .clip(CircleShape)
                .background(bg.copy(alpha = if (enabled) bg.alpha else bg.alpha * 0.5f))
                .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, label, tint = fg.copy(alpha = if (enabled) 1f else 0.5f), modifier = Modifier.size(36.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(label, color = Color.White.copy(alpha = if (enabled) 1f else 0.5f), fontSize = 16.sp)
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
                    Box(
                        Modifier
                            .size(70.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.18f))
                            .clickable { onDigit(ch) },
                        contentAlignment = Alignment.Center,
                    ) { Text(ch.toString(), color = Color.White, fontSize = 28.sp) }
                }
            }
        }
    }
}

/** Drag the green knob to the right end to answer, like the iPhone lock-screen slider. */
@Composable
private fun SlideToAnswer(onAnswer: () -> Unit) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val knob = 64.dp
    val trackHeight = 72.dp
    var trackWidthPx by remember { mutableStateOf(0f) }
    var offsetPx by remember { mutableStateOf(0f) }
    val knobPx = with(density) { knob.toPx() }
    val maxOffset = (trackWidthPx - knobPx - with(density) { 8.dp.toPx() }).coerceAtLeast(1f)

    Box(
        Modifier
            .fillMaxWidth()
            .height(trackHeight)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.18f))
            .androidx_onSizeChanged { trackWidthPx = it.width.toFloat() },
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            "slide to answer",
            color = Color.White.copy(alpha = (1f - offsetPx / maxOffset).coerceIn(0f, 1f) * 0.9f),
            fontSize = 20.sp,
            modifier = Modifier.align(Alignment.Center),
        )
        Box(
            Modifier
                .padding(start = 4.dp)
                .offset { androidx.compose.ui.unit.IntOffset(offsetPx.toInt(), 0) }
                .size(knob)
                .clip(CircleShape)
                .background(Color(0xFF30B94D))
                .pointerInput(maxOffset) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (offsetPx >= maxOffset * 0.85f) onAnswer() else offsetPx = 0f
                        },
                        onDragCancel = { offsetPx = 0f },
                    ) { change, drag ->
                        change.consume()
                        offsetPx = (offsetPx + drag).coerceIn(0f, maxOffset)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Call, "Answer", tint = Color.White, modifier = Modifier.size(30.dp))
        }
    }
}

private fun Modifier.androidx_onSizeChanged(onSize: (androidx.compose.ui.unit.IntSize) -> Unit): Modifier =
    this.onSizeChanged(onSize)
