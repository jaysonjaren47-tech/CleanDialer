package com.jason.cleandialer

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------------------------------------
// New message: pick a contact or type a number
// ---------------------------------------------------------------------------------------------

@Composable
fun NewMessageScreen(contacts: List<Contact>, onBack: () -> Unit, onPick: (String) -> Unit) {
    BackHandler(onBack = onBack)
    var to by remember { mutableStateOf("") }
    val q = to.trim()

    val people = remember(contacts) { contacts.sortedBy { it.name.lowercase() } }
    val shown = remember(people, q) {
        if (q.isEmpty()) people
        else people.filter { it.name.contains(q, true) || it.number.filter { c -> c.isDigit() }.contains(q.filter { c -> c.isDigit() }.ifEmpty { "\u0000" }) }
    }
    val looksLikeNumber = q.count { it.isDigit() } >= 3 && q.none { it.isLetter() }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                "Cancel",
                color = colors.accent,
                fontSize = 17.sp,
                modifier = Modifier.align(Alignment.CenterStart).clip(RoundedCornerShape(50)).clickable(onClick = onBack).padding(8.dp),
            )
            Text("New Message", color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Center))
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surface)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("To:", color = colors.secondary, fontSize = 17.sp)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                if (to.isEmpty()) Text("Name or number", color = colors.secondary.copy(alpha = 0.7f), fontSize = 17.sp)
                BasicTextField(
                    value = to,
                    onValueChange = { to = it },
                    singleLine = true,
                    textStyle = TextStyle(color = colors.text, fontSize = 17.sp, fontFamily = InterFamily),
                    cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (looksLikeNumber) {
                item(key = "typed") {
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(q) }.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar(q, null, 44.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Send to $q", color = colors.accent, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            items(shown, key = { "${it.id}_${it.number}" }) { c ->
                Row(
                    Modifier.fillMaxWidth().clickable { onPick(c.number) }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(c.name, c.photoUri, 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(c.name, color = colors.text, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${c.label}  ${c.number}", color = colors.secondary, fontSize = 14.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Chat details: contact, mute, pin, promotions, block, delete
// ---------------------------------------------------------------------------------------------

@Composable
private fun InfoSwitch(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surface)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = colors.text, fontSize = 17.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun InfoButton(title: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    Text(
        title,
        color = color,
        fontSize = 17.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 15.dp),
    )
}

@Composable
fun ChatInfoScreen(
    address: String,
    threadId: Long?,
    index: ContactIndex,
    isPromo: Boolean,
    onBack: () -> Unit,
    onDeleted: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val callStarter = rememberCallStarter()
    val contact = index.find(address)
    val name = contact?.name ?: address
    val key = addrKey(address)
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmBlock by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Box(Modifier.align(Alignment.CenterStart)) {
                GlassCircle(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Back", onClick = onBack)
            }
            Text("Details", color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Center))
        }

        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(name, contact?.photoUri, 96.dp)
                Text(name, color = colors.text, fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp))
                if (contact != null) Text(address, color = colors.secondary, fontSize = 15.sp)
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!isAutomatedSender(address)) {
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(18.dp))
                            .background(colors.surface)
                            .clickable { callStarter(address) }
                            .padding(vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(Icons.Filled.Call, "Call", tint = colors.accent, modifier = Modifier.size(24.dp))
                        Text("Call", color = colors.accent, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
                    }
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(18.dp))
                            .background(colors.surface)
                            .clickable {
                                if (contact != null) openContact(context, contact.id) else addContact(context, address)
                            }
                            .padding(vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(Icons.Filled.Person, "Contact", tint = colors.accent, modifier = Modifier.size(24.dp))
                        Text(
                            if (contact != null) "Contact" else "Add Contact",
                            color = colors.accent, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }

            InfoSwitch("Hide Alerts", MessagePrefs.muted.contains(key)) { MessagePrefs.setMuted(key, it) }
            InfoSwitch("Pinned", MessagePrefs.pinned.contains(key)) { MessagePrefs.setPinned(key, it) }
            InfoSwitch("Show in Promotions", isPromo) { MessagePrefs.setPromo(key, it) }

            Spacer(Modifier.height(4.dp))
            InfoButton("Block this Sender", colors.red) { confirmBlock = true }
            InfoButton("Delete Conversation", colors.red) { confirmDelete = true }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmBlock) {
        ConfirmDialog(
            title = "Block $name?",
            message = "Texts from this sender will no longer alert you or appear in your list. You can unblock under More > Blocked Numbers.",
            confirmLabel = "Block",
            onConfirm = {
                MessagePrefs.setBlocked(key, true)
                Toast.makeText(context, "Blocked", Toast.LENGTH_SHORT).show()
                onDeleted()
            },
            onDismiss = { confirmBlock = false },
        )
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete conversation?",
            message = "All the messages in it will be deleted from this phone.",
            confirmLabel = "Delete",
            onConfirm = {
                scope.launch(Dispatchers.IO) {
                    val id = threadId ?: SmsRepo.threadIdFor(context, address)
                    if (id != null) SmsRepo.deleteThread(context, id)
                    withContext(Dispatchers.Main) { onDeleted() }
                }
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Blocked numbers
// ---------------------------------------------------------------------------------------------

@Composable
fun BlockedScreen(index: ContactIndex, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val blocked = MessagePrefs.blocked.toList().sorted()

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Box(Modifier.align(Alignment.CenterStart)) {
                GlassCircle(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Back", onClick = onBack)
            }
            Text("Blocked Numbers", color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Center))
        }
        if (blocked.isEmpty()) {
            Text(
                "No blocked senders",
                color = colors.secondary,
                fontSize = 17.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 60.dp),
            )
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (key in blocked) {
                val name = index.find(key)?.name ?: key
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.surface)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(name, color = colors.text, fontSize = 17.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "Unblock",
                        color = colors.accent,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable { MessagePrefs.setBlocked(key, false) }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}
