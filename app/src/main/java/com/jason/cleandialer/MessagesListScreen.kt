package com.jason.cleandialer

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class ConvRow(
    val conv: Conversation,
    val name: String,
    val contact: Contact?,
    val key: String,
    val promo: Boolean,
)

private val PinColor = Color(0xFFFF9F0A)
private val MuteColor = Color(0xFF7D5BD6)
private val DeleteColor = Color(0xFFFF3B30)

/** The conversation list: Messages / Promotions, search, pinned chats, swipe actions and Edit mode. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessagesListScreen(
    conversations: List<Conversation>,
    index: ContactIndex,
    onOpenChat: (String, Long?) -> Unit,
    onNewMessage: () -> Unit,
    onOpenBlocked: () -> Unit,
    onOpenDisplay: () -> Unit,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showPromo by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var menuOpen by remember { mutableStateOf(false) }
    var rowMenu by remember { mutableStateOf<ConvRow?>(null) }
    var confirmDelete by remember { mutableStateOf<List<Long>?>(null) }
    var bodyHits by remember { mutableStateOf<List<Sms>>(emptyList()) }

    val pinnedKeys = MessagePrefs.pinned
    val mutedKeys = MessagePrefs.muted
    val blockedKeys = MessagePrefs.blocked
    val forcePromo = MessagePrefs.forcePromo
    val forceMain = MessagePrefs.forceMain

    val rows = remember(conversations, index, forcePromo, forceMain, blockedKeys) {
        conversations
            .filter { !blockedKeys.contains(addrKey(it.address)) }
            .map { c ->
                val contact = index.find(c.address)
                ConvRow(
                    conv = c,
                    name = contact?.name ?: c.address.ifBlank { "Unknown" },
                    contact = contact,
                    key = addrKey(c.address),
                    promo = isPromoChat(c.address, c.recentIncoming, contact != null),
                )
            }
    }

    val q = query.trim()
    val searching = q.isNotEmpty()
    val tabRows = rows.filter { it.promo == showPromo }
    val pinnedRows = if (!showPromo) tabRows.filter { pinnedKeys.contains(it.key) } else emptyList()
    val listRows = if (editing || showPromo) tabRows else tabRows.filter { !pinnedKeys.contains(it.key) }
    val matches = if (searching) {
        rows.filter {
            it.name.contains(q, true) || it.conv.address.contains(q, true) || it.conv.last.preview.contains(q, true)
        }
    } else emptyList()

    val mainUnread = rows.filter { !it.promo }.sumOf { it.conv.unread }
    val promoUnread = rows.filter { it.promo }.sumOf { it.conv.unread }

    BackHandler(enabled = editing) {
        editing = false
        selected = emptySet()
    }

    LaunchedEffect(query) {
        val text = query.trim()
        if (text.length < 2) {
            bodyHits = emptyList()
        } else {
            delay(300)
            bodyHits = withContext(Dispatchers.IO) { SmsRepo.search(context, text) }
        }
    }

    fun markRead(threadIds: Collection<Long>) {
        scope.launch(Dispatchers.IO) {
            threadIds.forEach { SmsRepo.markThreadRead(context, it) }
            withContext(Dispatchers.Main) { onChanged() }
        }
    }

    fun deleteThreads(ids: List<Long>) {
        scope.launch(Dispatchers.IO) {
            ids.forEach { SmsRepo.deleteThread(context, it) }
            withContext(Dispatchers.Main) {
                selected = emptySet()
                editing = false
                onChanged()
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (editing) "Done" else "Edit",
                    color = colors.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(colors.surface)
                        .clickable {
                            editing = !editing
                            selected = emptySet()
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                )
                Spacer(Modifier.weight(1f))
                if (!editing) {
                    Box {
                        GlassCircle(Icons.Filled.MoreHoriz, "More") { menuOpen = true }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Mark All as Read") },
                                onClick = {
                                    menuOpen = false
                                    markRead(rows.filter { it.conv.unread > 0 }.map { it.conv.threadId })
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Blocked Numbers") },
                                onClick = {
                                    menuOpen = false
                                    onOpenBlocked()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Display Options") },
                                onClick = {
                                    menuOpen = false
                                    onOpenDisplay()
                                },
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    GlassCircle(Icons.Filled.Edit, "New message", onClick = onNewMessage)
                }
            }

            Text(
                if (showPromo) "Promotions" else "Messages",
                color = colors.text,
                fontSize = 32.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 20.dp, bottom = 8.dp),
            )

            SegmentedTabs(
                options = listOf("Messages", "Promotions"),
                selected = if (showPromo) 1 else 0,
                badges = listOf(mainUnread, promoUnread),
                onSelect = { showPromo = it == 1 },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            )

            SearchBar(query) { query = it }

            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = if (editing) 110.dp else 24.dp),
            ) {
                if (!searching) {
                    if (pinnedRows.isNotEmpty() && !editing) {
                        item(key = "pinned_grid") {
                            PinnedGrid(
                                pinnedRows,
                                onOpen = { onOpenChat(it.conv.address, it.conv.threadId) },
                                onLongClick = { rowMenu = it },
                            )
                        }
                    }
                    items(listRows, key = { it.conv.threadId }) { row ->
                        ConversationItem(
                            row = row,
                            muted = mutedKeys.contains(row.key),
                            editing = editing,
                            selected = selected.contains(row.conv.threadId),
                            onClick = {
                                if (editing) {
                                    val id = row.conv.threadId
                                    selected = if (selected.contains(id)) selected - id else selected + id
                                } else {
                                    onOpenChat(row.conv.address, row.conv.threadId)
                                }
                            },
                            onLongClick = { if (!editing) rowMenu = row },
                            onPin = { MessagePrefs.setPinned(row.key, !pinnedKeys.contains(row.key)) },
                            pinned = pinnedKeys.contains(row.key),
                            onMute = { MessagePrefs.setMuted(row.key, !mutedKeys.contains(row.key)) },
                            onDelete = { confirmDelete = listOf(row.conv.threadId) },
                        )
                    }
                    if (listRows.isEmpty() && pinnedRows.isEmpty()) {
                        item(key = "empty") {
                            Text(
                                if (showPromo) "No promotions" else "No messages",
                                color = colors.secondary,
                                fontSize = 17.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(top = 60.dp),
                            )
                        }
                    }
                } else {
                    if (matches.isNotEmpty()) {
                        item(key = "label_chats") { SectionLabel("Conversations") }
                        items(matches, key = { "m_${it.conv.threadId}" }) { row ->
                            ConversationContent(
                                row = row,
                                muted = mutedKeys.contains(row.key),
                                editing = false,
                                selected = false,
                                onClick = { onOpenChat(row.conv.address, row.conv.threadId) },
                                onLongClick = {},
                            )
                        }
                    }
                    if (bodyHits.isNotEmpty()) {
                        item(key = "label_messages") { SectionLabel("Messages") }
                        items(bodyHits, key = { "b_${it.id}" }) { hit ->
                            val contact = index.find(hit.address)
                            val name = contact?.name ?: hit.address
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenChat(hit.address, hit.threadId) }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Avatar(name, contact?.photoUri, 44.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Row {
                                        Text(
                                            name, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                                        )
                                        Text(formatCallDate(hit.date), color = colors.secondary, fontSize = 14.sp)
                                    }
                                    Text(
                                        hit.body.replace('\n', ' '),
                                        color = colors.secondary, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    if (matches.isEmpty() && bodyHits.isEmpty()) {
                        item(key = "no_results") {
                            Text(
                                "No Results",
                                color = colors.secondary,
                                fontSize = 17.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(top = 60.dp),
                            )
                        }
                    }
                }
            }
        }

        if (editing) {
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .fillMaxWidth()
                    .glass(RoundedCornerShape(30.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Read All",
                    color = colors.accent,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable {
                            val targets = if (selected.isNotEmpty()) selected.toList() else tabRows.map { it.conv.threadId }
                            markRead(targets)
                            editing = false
                            selected = emptySet()
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                )
                Spacer(Modifier.weight(1f))
                Text(
                    if (selected.isEmpty()) "Delete" else "Delete (${selected.size})",
                    color = if (selected.isEmpty()) colors.secondary else colors.red,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(enabled = selected.isNotEmpty()) { confirmDelete = selected.toList() }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                )
            }
        }
    }

    // Long-press menu of a chat
    val menuRow = rowMenu
    if (menuRow != null) {
        val key = menuRow.key
        val actions = mutableListOf<SheetAction>()
        actions += SheetAction(if (pinnedKeys.contains(key)) "Unpin" else "Pin") {
            MessagePrefs.setPinned(key, !pinnedKeys.contains(key))
        }
        actions += SheetAction(if (mutedKeys.contains(key)) "Unmute" else "Mute") {
            MessagePrefs.setMuted(key, !mutedKeys.contains(key))
        }
        if (menuRow.conv.unread > 0) {
            actions += SheetAction("Mark as Read") { markRead(listOf(menuRow.conv.threadId)) }
        } else {
            actions += SheetAction("Mark as Unread") {
                scope.launch(Dispatchers.IO) {
                    SmsRepo.markThreadUnread(context, menuRow.conv.threadId)
                    withContext(Dispatchers.Main) { onChanged() }
                }
            }
        }
        actions += SheetAction(if (menuRow.promo) "Move to Messages" else "Move to Promotions") {
            MessagePrefs.setPromo(key, !menuRow.promo)
        }
        actions += SheetAction("Block Sender") {
            MessagePrefs.setBlocked(key, true)
            Toast.makeText(context, "Blocked. Manage this under More > Blocked Numbers", Toast.LENGTH_SHORT).show()
        }
        actions += SheetAction("Delete", destructive = true) { confirmDelete = listOf(menuRow.conv.threadId) }
        ActionDialog(menuRow.name, actions) { rowMenu = null }
    }

    val toDelete = confirmDelete
    if (toDelete != null) {
        ConfirmDialog(
            title = if (toDelete.size == 1) "Delete conversation?" else "Delete ${toDelete.size} conversations?",
            message = "All the messages in it will be deleted from this phone.",
            confirmLabel = "Delete",
            onConfirm = { deleteThreads(toDelete) },
            onDismiss = { confirmDelete = null },
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        color = colors.secondary,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 4.dp),
    )
}

@Composable
private fun ConversationItem(
    row: ConvRow,
    muted: Boolean,
    pinned: Boolean,
    editing: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onPin: () -> Unit,
    onMute: () -> Unit,
    onDelete: () -> Unit,
) {
    if (editing) {
        ConversationContent(row, muted, true, selected, onClick, onLongClick)
    } else {
        SwipeRow(
            actionWidth = 216.dp,
            actions = { close ->
                Row(Modifier.fillMaxSize()) {
                    SwipeButton(Icons.Filled.PushPin, if (pinned) "Unpin" else "Pin", PinColor) { close(); onPin() }
                    SwipeButton(
                        if (muted) Icons.Filled.Notifications else Icons.Filled.NotificationsOff,
                        if (muted) "Unmute" else "Mute", MuteColor,
                    ) { close(); onMute() }
                    SwipeButton(Icons.Filled.Delete, "Delete", DeleteColor) { close(); onDelete() }
                }
            },
        ) {
            ConversationContent(row, muted, false, false, onClick, onLongClick)
        }
    }
}

@Composable
private fun RowScope.SwipeButton(icon: ImageVector, label: String, color: Color, onClick: () -> Unit) {
    Column(
        Modifier
            .weight(1f)
            .fillMaxHeight()
            .background(color)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size(24.dp))
        Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationContent(
    row: ConvRow,
    muted: Boolean,
    editing: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val last = row.conv.last
    val snippet = (if (last.failed) "Not Delivered: " else "") + last.preview.replace('\n', ' ')
    Column(Modifier.fillMaxWidth().background(colors.background)) {
        Row(
            Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(start = 8.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(22.dp), contentAlignment = Alignment.Center) {
                if (editing) {
                    Icon(
                        if (selected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                        null,
                        tint = if (selected) colors.accent else colors.secondary,
                        modifier = Modifier.size(22.dp),
                    )
                } else if (row.conv.unread > 0) {
                    Box(Modifier.size(11.dp).clip(CircleShape).background(colors.accent))
                }
            }
            Spacer(Modifier.width(6.dp))
            Avatar(row.name, row.contact?.photoUri, 54.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        row.name,
                        color = colors.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (muted) {
                        Icon(
                            Icons.Filled.NotificationsOff, "Muted", tint = colors.secondary,
                            modifier = Modifier.padding(horizontal = 6.dp).size(14.dp),
                        )
                    }
                    Text(formatCallDate(last.date), color = colors.secondary, fontSize = 15.sp)
                }
                Text(
                    snippet,
                    color = if (last.failed) colors.red else colors.secondary,
                    fontSize = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(Modifier.padding(start = 90.dp).fillMaxWidth().height(0.5.dp).background(colors.divider))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PinnedGrid(rows: List<ConvRow>, onOpen: (ConvRow) -> Unit, onLongClick: (ConvRow) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        rows.chunked(3).forEach { chunk ->
            Row(Modifier.fillMaxWidth()) {
                chunk.forEach { r ->
                    Column(
                        Modifier
                            .weight(1f)
                            .combinedClickable(onClick = { onOpen(r) }, onLongClick = { onLongClick(r) }),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box {
                            Avatar(r.name, r.contact?.photoUri, 84.dp)
                            if (r.conv.unread > 0) {
                                Box(
                                    Modifier
                                        .align(Alignment.TopStart)
                                        .size(16.dp)
                                        .clip(CircleShape)
                                        .background(colors.accent),
                                )
                            }
                        }
                        Text(
                            r.name,
                            color = colors.text,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp),
                        )
                    }
                }
                repeat(3 - chunk.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
