package com.jason.cleandialer

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import android.provider.CallLog
import androidx.compose.material.icons.filled.CallMade
import androidx.compose.material.icons.filled.CallMissed
import androidx.compose.material.icons.filled.CallReceived
import androidx.compose.material.icons.filled.RemoveCircle
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Info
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Call history. Tap a row to call back, tap the picture or the (i) to open the contact (or save an unknown
 * number), long-press a row to delete it, or use Edit to remove several / clear everything.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RecentsScreen(
    entries: List<CallEntry>,
    contacts: List<Contact>,
    onOpenSettings: () -> Unit,
    onOpenContact: (Contact) -> Unit,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val callStarter = rememberCallStarter()
    var missedOnly by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<CallEntry?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    fun contactFor(e: CallEntry): Contact? = contacts.firstOrNull { sameNumber(it.number, e.number) }
    fun nameOf(e: CallEntry): String? = e.name ?: contactFor(e)?.name

    val shown = entries.filter { e ->
        (!missedOnly || e.isMissed) &&
            (query.isBlank() ||
                (nameOf(e)?.contains(query, ignoreCase = true) == true) ||
                e.number.contains(query))
    }

    fun delete(e: CallEntry) {
        if (deleteCallLogEntries(context, e.ids)) onChanged()
        else Toast.makeText(context, "Could not delete", Toast.LENGTH_SHORT).show()
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (editing) "Done" else "Edit",
                    color = colors.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(colors.surface)
                        .clickable { editing = !editing }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                )
                if (editing) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Clear",
                        color = colors.red,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(colors.surface)
                            .clickable { confirmClear = true }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }
            if (!editing) {
                Row(
                    Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(50))
                        .background(colors.surface)
                        .padding(4.dp),
                ) {
                    Segment("All", !missedOnly) { missedOnly = false }
                    Segment("Missed", missedOnly) { missedOnly = true }
                }
            }
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(colors.surface)
                    .clickable(onClick = onOpenSettings),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Settings, "Display options", tint = colors.text) }
        }

        SearchBar(query) { query = it }

        val simSlots = remember(shown) { simSlotMap(context) }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp)) {
            itemsIndexed(shown, key = { index, e -> "${e.ids.firstOrNull() ?: index}_$index" }) { _, e ->
                val contact = contactFor(e)
                val name = nameOf(e)
                val title = name ?: "Unknown number"
                val subtitle = if (name != null) {
                    val label = contact?.label ?: "Mobile"
                    if (e.count > 1) "$label (${e.count})" else label
                } else e.number + if (e.count > 1) " (${e.count})" else ""

                fun openCard() {
                    if (contact != null) onOpenContact(contact) else addContact(context, e.number)
                }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = { if (!editing) callStarter(e.number) },
                            onLongClick = { pendingDelete = e },
                        )
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (editing) {
                        Icon(
                            Icons.Filled.RemoveCircle, "Delete", tint = colors.red,
                            modifier = Modifier.size(28.dp).clickable { delete(e) },
                        )
                        Spacer(Modifier.width(12.dp))
                    }
                    Box(Modifier.clip(CircleShape).clickable { openCard() }) {
                        Avatar(title, contact?.photoUri, 52.dp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            title,
                            color = if (e.isMissed) colors.missed else colors.text,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(subtitle, color = colors.secondary, fontSize = 15.sp, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                            Spacer(Modifier.weight(1f))
                            CallBadge(e, e.simAccountId?.let { simSlots[it] })
                        }
                    }
                    Text(formatCallDate(e.date), color = colors.secondary, fontSize = 15.sp)
                    Spacer(Modifier.width(10.dp))
                    Icon(
                        Icons.Outlined.Info, "Contact info", tint = colors.accent,
                        modifier = Modifier.size(28.dp).clickable { openCard() },
                    )
                }
            }
        }
    }

    val target = pendingDelete
    if (target != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = colors.surface,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Delete from Recents?", color = colors.text, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "${nameOf(target) ?: target.number.ifBlank { "Unknown" }}" +
                        if (target.count > 1) " (${target.count} calls)" else "",
                    color = colors.secondary,
                )
            },
            confirmButton = {
                TextButton(onClick = { pendingDelete = null; delete(target) }) {
                    Text("Delete", color = colors.red, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                Row {
                    BlockButton(target.number)
                    TextButton(onClick = { pendingDelete = null }) { Text("Cancel", color = colors.accent) }
                }
            },
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = colors.surface,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Clear all recents?", color = colors.text, fontWeight = FontWeight.Bold) },
            text = { Text("Your whole call history will be deleted from this phone.", color = colors.secondary) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    editing = false
                    if (clearCallLog(context)) onChanged()
                    else Toast.makeText(context, "Could not clear", Toast.LENGTH_SHORT).show()
                }) { Text("Clear All", color = colors.red, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel", color = colors.accent) } },
        )
    }
}

@Composable
private fun Segment(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) colors.key else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    }
}

/** Rounded search field used on Recents and Contacts. */
@Composable
fun SearchBar(query: String, onChange: (String) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(50))
            .background(colors.surface)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, null, tint = colors.secondary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text("Search", color = colors.secondary, fontSize = 17.sp)
            BasicTextField(
                value = query,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = colors.text, fontSize = 17.sp, fontFamily = InterFamily),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    Spacer(Modifier.height(4.dp))
}

/** Small marker at the end of a recents row: the kind of call and, with two SIMs, which SIM it used. */
@Composable
private fun CallBadge(e: CallEntry, slot: Int?) {
    val kindIcon = when (e.type) {
        CallLog.Calls.MISSED_TYPE, CallLog.Calls.REJECTED_TYPE, CallLog.Calls.BLOCKED_TYPE -> Icons.Filled.CallMissed
        CallLog.Calls.OUTGOING_TYPE -> Icons.Filled.CallMade
        CallLog.Calls.INCOMING_TYPE, CallLog.Calls.ANSWERED_EXTERNALLY_TYPE -> Icons.Filled.CallReceived
        else -> null
    }
    val kindColor = when {
        e.isMissed || e.type == CallLog.Calls.BLOCKED_TYPE -> colors.missed
        e.isOutgoing -> colors.green
        else -> colors.secondary
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (kindIcon != null) {
            Icon(kindIcon, null, tint = kindColor, modifier = Modifier.size(16.dp))
        }
        if (slot != null) {
            val simColor = if (slot == 0) colors.accent else Color(0xFFFF9F0A)
            Spacer(Modifier.width(6.dp))
            Row(
                Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(simColor.copy(alpha = 0.18f))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.SimCard, null, tint = simColor, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(2.dp))
                Text("${slot + 1}", color = simColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
