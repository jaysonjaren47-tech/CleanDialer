package com.jason.cleandialer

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

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KeypadScreen(contacts: List<Contact>, initialNumber: String = "") {
    val context = LocalContext.current
    var number by remember { mutableStateOf(initialNumber) }
    var simChoices by remember { mutableStateOf<List<android.telecom.PhoneAccountHandle>?>(null) }

    // Contact suggestion as you type: first contact whose number contains what has been typed.
    val digits = number.filter { it.isDigit() }
    val match = remember(number, contacts) {
        if (digits.length < 3) null
        else contacts.firstOrNull { normalizeNumber(it.number).filter { c -> c.isDigit() }.contains(digits) }
    }

    fun call() {
        if (number.isBlank()) return
        val sims = callCapableAccounts(context)
        if (sims.size > 1) simChoices = sims else placeCall(context, number)
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(24.dp))

        // Number display. Long-press the backspace to clear everything.
        Box(Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.Center) {
            Text(
                text = number,
                color = colors.text,
                fontSize = if (number.length > 12) 28.sp else 38.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            if (number.isNotEmpty()) {
                Icon(
                    Icons.Filled.PersonAdd,
                    contentDescription = "Add contact",
                    tint = colors.accent,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .size(26.dp)
                        .combinedClickable(onClick = { addContact(context, number) }),
                )
            }
        }

        Box(Modifier.fillMaxWidth().height(36.dp), contentAlignment = Alignment.Center) {
            if (match != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(match.name, color = colors.text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1)
                    Spacer(Modifier.size(8.dp))
                    Text(match.number, color = colors.secondary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        Spacer(Modifier.weight(1f))

        for (row in keys.chunked(3)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                for ((main, sub, ch) in row) {
                    KeyButton(
                        main, sub,
                        onLongPress = if (ch == '0') ({ number += "+" }) else null,
                    ) { number += ch }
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
                    .clip(CircleShape)
                    .background(colors.green)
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
                        onClick = { if (number.isNotEmpty()) number = number.dropLast(1) },
                        onLongClick = { number = "" },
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

    val sims = simChoices
    if (sims != null) {
        AlertDialog(
            onDismissRequest = { simChoices = null },
            title = { Text("Call with") },
            text = {
                Column {
                    sims.forEachIndexed { i, handle ->
                        TextButton(onClick = {
                            simChoices = null
                            placeCall(context, number, handle)
                        }) { Text(accountLabel(context, handle, i)) }
                    }
                }
            },
            confirmButton = {},
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun KeyButton(main: String, sub: String, onLongPress: (() -> Unit)? = null, onPress: () -> Unit) {
    Box(
        modifier = Modifier
            .size(78.dp)
            .clip(CircleShape)
            .background(colors.key)
            .combinedClickable(onClick = onPress, onLongClick = onLongPress),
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
