package com.jason.cleandialer

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import android.media.AudioManager
import android.media.ToneGenerator
import kotlinx.coroutines.awaitCancellation
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val keys = listOf(
    Triple("1", "", '1'), Triple("2", "ABC", '2'), Triple("3", "DEF", '3'),
    Triple("4", "GHI", '4'), Triple("5", "JKL", '5'), Triple("6", "MNO", '6'),
    Triple("7", "PQRS", '7'), Triple("8", "TUV", '8'), Triple("9", "WXYZ", '9'),
    Triple("*", "", '*'), Triple("0", "+", '0'), Triple("#", "", '#'),
)

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun KeypadScreen(contacts: List<Contact>, initialNumber: String = "", onOpenContact: (Contact) -> Unit = {}) {
    val context = LocalContext.current
    var field by remember { mutableStateOf(TextFieldValue(initialNumber, TextRange(initialNumber.length))) }
    val number = field.text
    // Typing and deleting happen where the cursor is.
    fun type(s: String) {
        val a = field.selection.min
        field = TextFieldValue(number.replaceRange(a, field.selection.max, s), TextRange(a + s.length))
    }
    fun erase() {
        val end = field.selection.max
        val start = if (field.selection.collapsed) end - 1 else field.selection.min
        if (start >= 0) field = TextFieldValue(number.removeRange(start, end), TextRange(start))
    }
    val tones = remember { runCatching { ToneGenerator(AudioManager.STREAM_DTMF, 80) }.getOrNull() }
    DisposableEffect(Unit) { onDispose { tones?.release() } }
    fun beep(c: Char) {
        // Quiet when the phone is on silent or vibrate.
        if (context.getSystemService(AudioManager::class.java).ringerMode == AudioManager.RINGER_MODE_NORMAL) {
            tones?.startTone("0123456789*#".indexOf(c), 120)
        }
    }
    val callStarter = rememberCallStarter()

    // Contact suggestion as you type: first contact whose number contains what has been typed.
    val digits = number.filter { it.isDigit() }
    val match = remember(number, contacts) {
        if (digits.length < 3) null
        else contacts.firstOrNull { normalizeNumber(it.number).filter { c -> c.isDigit() }.contains(digits) }
    }

    fun call() {
        if (number.isBlank()) return
        // Asks which SIM to use when there are two, calls straight away with one. Works for USSD codes too.
        callStarter(number)
        field = TextFieldValue()
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(24.dp))

        // Number display: shrinks to fit, with a blinking cursor and no system keyboard.
        val focus = remember { FocusRequester() }
        val measurer = rememberTextMeasurer()
        LaunchedEffect(Unit) { focus.requestFocus() }
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            BoxWithConstraints(Modifier.weight(1f)) {
                val base = LocalTextStyle.current.merge(
                    TextStyle(color = colors.text, fontSize = 38.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
                )
                val wide = measurer.measure(number, base, maxLines = 1, softWrap = false).size.width
                val room = constraints.maxWidth * 0.95f
                val size = if (wide > room) (38f * room / wide).coerceAtLeast(16f) else 38f
                InterceptPlatformTextInput(PlatformTextInputInterceptor { _, _ -> awaitCancellation() }) {
                    BasicTextField(
                        value = field,
                        onValueChange = { field = it },
                        textStyle = base.copy(fontSize = size.sp),
                        singleLine = true,
                        cursorBrush = SolidColor(colors.accent),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                }
            }
            if (number.isNotEmpty()) {
                Icon(
                    Icons.Filled.PersonAdd,
                    contentDescription = "Add contact",
                    tint = colors.accent,
                    modifier = Modifier.padding(start = 8.dp).size(26.dp)
                        .combinedClickable(onClick = { addContact(context, number) }),
                )
            }
        }

        // Saved contact: tap the name to view, tap the green phone to call.
        Box(Modifier.fillMaxWidth().height(44.dp), contentAlignment = Alignment.Center) {
            if (match != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.weight(1f, fill = false).clickable { onOpenContact(match) }.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(match.name, color = colors.text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1)
                        Spacer(Modifier.size(8.dp))
                        Text(match.number, color = colors.secondary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(
                        Icons.Filled.Call, "Call ${match.name}", tint = colors.green,
                        modifier = Modifier.clickable { callStarter(match.number); field = TextFieldValue() }.padding(8.dp),
                    )
                }
            }
        }

        Spacer(Modifier.weight(1f))

        for (row in keys.chunked(3)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                for ((main, sub, ch) in row) {
                    KeyButton(
                        main, sub,
                        onLongPress = if (ch == '0') ({ beep(ch); type("+") }) else null,
                    ) { beep(ch); type(ch.toString()) }
                }
            }
            Spacer(Modifier.height(14.dp))
        }

        Row(
            Modifier.fillMaxWidth().height(80.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.size(78.dp))
            Box(
                Modifier
                    .size(78.dp)
                    .liquidGlass(CircleShape)
                    .background(colors.green.copy(alpha = 0.8f))
                    .combinedClickable(onClick = { call() }),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Call, "Call", tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(34.dp))
            }
            Box(
                Modifier
                    .size(78.dp)
                    .clip(CircleShape)
                    .combinedClickable(
                        onClick = { erase() },
                        onLongClick = { field = TextFieldValue() },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (number.isNotEmpty()) {
                    Icon(Icons.AutoMirrored.Filled.Backspace, "Delete", tint = colors.secondary, modifier = Modifier.size(30.dp))
                }
            }
        }

        // Space so the content clears the floating tab bar.
        Spacer(Modifier.height(110.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun KeyButton(main: String, sub: String, onLongPress: (() -> Unit)? = null, onPress: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    val tint = if (colors.background.luminance() < 0.5f) Color.White else Color.Gray
    Box(
        modifier = Modifier
            .size(78.dp)
            .liquidGlass(CircleShape, press, tint)
            .combinedClickable(press, LocalIndication.current, onClick = onPress, onLongClick = onLongPress),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(main, color = colors.text, fontSize = if (main == "*") 36.sp else 32.sp, fontWeight = FontWeight.Normal)
            if (sub.isNotEmpty()) {
                Text(sub, color = colors.text.copy(alpha = 0.8f), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            }
        }
    }
}
