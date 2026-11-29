package com.jason.cleandialer

import android.Manifest
import android.app.Activity
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.database.ContentObserver
import android.provider.ContactsContract
import android.telephony.SubscriptionManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Gif
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

// ---------------------------------------------------------------------------------------------
// Chat rows
// ---------------------------------------------------------------------------------------------

private sealed interface ChatRow {
    val key: String
}

private class StampRow(val time: Long, before: String) : ChatRow {
    override val key: String = "s_$before"
}

private class BubbleRow(val sms: Sms, val first: Boolean, val last: Boolean) : ChatRow {
    override val key: String = "m_${sms.uid}"
}

private const val HOUR_MS = 3_600_000L

private fun buildChatRows(list: List<Sms>): List<ChatRow> {
    val out = ArrayList<ChatRow>()
    for (i in list.indices) {
        val m = list[i]
        val prev = list.getOrNull(i - 1)
        val next = list.getOrNull(i + 1)
        val newStamp = prev == null || m.date - prev.date > HOUR_MS || !sameDay(prev.date, m.date)
        if (newStamp) out.add(StampRow(m.date, m.uid))
        val first = prev == null || newStamp || prev.incoming != m.incoming
        val last = next == null || next.incoming != m.incoming || next.date - m.date > HOUR_MS || !sameDay(next.date, m.date)
        out.add(BubbleRow(m, first, last))
    }
    return out
}

// ---------------------------------------------------------------------------------------------
// SIM cards, location and pickers
// ---------------------------------------------------------------------------------------------

class SmsSim(val subId: Int, val label: String)

/** SIM cards that can send texts. */
fun loadSims(context: Context): List<SmsSim> {
    if (!context.has(Manifest.permission.READ_PHONE_STATE)) return emptyList()
    return try {
        val manager = context.getSystemService(SubscriptionManager::class.java)
        val infos = manager.activeSubscriptionInfoList.orEmpty().sortedBy { it.simSlotIndex }
        infos.map { info ->
            val carrier = info.carrierName?.toString()?.takeIf { it.isNotBlank() } ?: info.displayName?.toString().orEmpty()
            SmsSim(info.subscriptionId, "SIM ${info.simSlotIndex + 1}" + if (carrier.isNotBlank()) " · $carrier" else "")
        }
    } catch (e: Exception) {
        emptyList()
    }
}

private fun fetchLocation(context: Context, onResult: (Location?) -> Unit) {
    val manager = context.getSystemService(LocationManager::class.java)
    val fine = context.has(Manifest.permission.ACCESS_FINE_LOCATION)
    val wanted = if (fine) listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER) else listOf(LocationManager.NETWORK_PROVIDER)
    val provider = wanted.firstOrNull {
        try {
            manager.isProviderEnabled(it)
        } catch (e: Exception) {
            false
        }
    }
    if (provider == null) {
        onResult(null)
        return
    }
    try {
        if (Build.VERSION.SDK_INT >= 30) {
            manager.getCurrentLocation(provider, null, ContextCompat.getMainExecutor(context)) { loc -> onResult(loc) }
        } else {
            @Suppress("MissingPermission")
            val last = manager.getLastKnownLocation(provider)
            onResult(last)
        }
    } catch (e: Exception) {
        onResult(null)
    }
}

private fun pickDateTime(context: Context, onPicked: (Long) -> Unit) {
    val now = Calendar.getInstance()
    DatePickerDialog(
        context,
        { _, year, month, day ->
            TimePickerDialog(
                context,
                { _, hour, minute ->
                    val c = Calendar.getInstance()
                    c.set(year, month, day, hour, minute, 0)
                    c.set(Calendar.MILLISECOND, 0)
                    onPicked(c.timeInMillis)
                },
                now.get(Calendar.HOUR_OF_DAY),
                now.get(Calendar.MINUTE),
                true,
            ).show()
        },
        now.get(Calendar.YEAR),
        now.get(Calendar.MONTH),
        now.get(Calendar.DAY_OF_MONTH),
    ).show()
}

private fun appendLine(existing: String, extra: String): String =
    if (existing.isBlank()) extra else existing.trimEnd() + "\n" + extra

private fun copyToClipboard(context: Context, text: String, toast: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard?.setPrimaryClip(ClipData.newPlainText("message", text))
    Toast.makeText(context, toast, Toast.LENGTH_SHORT).show()
}

// ---------------------------------------------------------------------------------------------
// The chat
// ---------------------------------------------------------------------------------------------

@Composable
fun ChatScreen(
    address: String,
    initialThreadId: Long?,
    prefill: String,
    index: ContactIndex,
    onBack: () -> Unit,
    onOpenInfo: () -> Unit,
    onForward: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val key = remember(address) { addrKey(address) }
    val contact = index.find(address)
    val name = contact?.name ?: address
    val callStarter = rememberCallStarter()

    var threadId by remember { mutableStateOf(initialThreadId) }
    var messages by remember { mutableStateOf<List<Sms>>(emptyList()) }
    var tick by remember { mutableIntStateOf(0) }
    var draft by remember { mutableStateOf(prefill) }
    var showAttach by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<Sms?>(null) }
    var confirmDelete by remember { mutableStateOf<Sms?>(null) }
    val attachments = remember { mutableStateListOf<Attachment>() }
    var showStickers by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<MmsPart?>(null) }
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }

    val sims = remember { loadSims(context) }
    var sub by remember(address) {
        val saved = MessagePrefs.simFor(key)
        mutableIntStateOf(if (saved >= 0 && sims.any { it.subId == saved }) saved else -1)
    }

    BackHandler(onBack = onBack)
    BackHandler(enabled = showAttach) { showAttach = false }
    BackHandler(enabled = showStickers) { showStickers = false }
    BackHandler(enabled = viewing != null) { viewing = null }

    // Remember that this chat is on screen so new texts in it do not make a notification.
    DisposableEffect(key) {
        ActiveChat.key = key
        onDispose { if (ActiveChat.key == key) ActiveChat.key = null }
    }

    // Reload when the phone's message database changes.
    DisposableEffect(Unit) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                tick++
            }
        }
        context.contentResolver.registerContentObserver(SmsRepo.SMS_URI, true, observer)
        context.contentResolver.registerContentObserver(MmsRepo.MMS_URI, true, observer)
        context.contentResolver.registerContentObserver(Uri.parse("content://mms-sms/"), true, observer)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }

    LaunchedEffect(address) {
        if (threadId == null) threadId = withContext(Dispatchers.IO) { SmsRepo.threadIdFor(context, address) }
    }

    LaunchedEffect(threadId, tick) {
        val t = threadId
        if (t != null) {
            val list = withContext(Dispatchers.IO) { SmsRepo.loadThread(context, t) }
            messages = list
            if (list.any { it.incoming && !it.read }) {
                withContext(Dispatchers.IO) { SmsRepo.markThreadRead(context, t) }
            }
            MessageNotifications.cancel(context, address)
        }
    }

    // With two SIMs, answer on the SIM the last text arrived on.
    LaunchedEffect(messages) {
        if (sub < 0 && sims.size > 1) {
            val incomingSub = messages.lastOrNull { it.incoming && it.subId >= 0 }?.subId
            if (incomingSub != null && sims.any { it.subId == incomingSub }) sub = incomingSub
        }
    }

    val rows = remember(messages) { buildChatRows(messages) }
    val display = remember(rows) { rows.asReversed() }
    val lastOutgoingId = remember(messages) { messages.lastOrNull { !it.incoming }?.uid }
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(0)
    }

    val scheduledHere = MessagePrefs.scheduled.filter { addrKey(it.address) == key }.sortedBy { it.time }
    val shownSub = if (sub >= 0) sub else SmsSender.defaultSubId()
    val currentSim = sims.firstOrNull { it.subId == shownSub } ?: sims.firstOrNull()

    fun send() {
        val text = draft.trim()
        val picked = attachments.toList()
        if (text.isEmpty() && picked.isEmpty()) return
        draft = ""
        attachments.clear()
        val useSub = if (sims.size > 1) (currentSim?.subId ?: -1) else -1
        if (useSub >= 0) MessagePrefs.setSim(key, useSub)
        scope.launch(Dispatchers.IO) {
            if (picked.isNotEmpty()) {
                val problem = MmsSender.send(context, address, text, picked, useSub)
                if (problem != null) withContext(Dispatchers.Main) {
                    Toast.makeText(context, problem, Toast.LENGTH_LONG).show()
                }
            } else {
                val ok = SmsSender.send(context, address, text, useSub)
                if (!ok) withContext(Dispatchers.Main) {
                    Toast.makeText(context, "Could not send this message", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /** Adds picked photos, GIFs or files to the message being written. */
    fun addPicked(uris: List<Uri>, sticker: Boolean = false) {
        for (uri in uris) {
            if (attachments.size >= 6) {
                Toast.makeText(context, "You can send up to 6 items in one message", Toast.LENGTH_SHORT).show()
                break
            }
            val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
            val (name, _) = MmsMedia.describe(context, uri)
            attachments.add(Attachment(uri, mime, name, sticker))
        }
    }

    val galleryPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { uris ->
        addPicked(uris)
    }
    val gifPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        addPicked(uris)
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        addPicked(uris)
    }
    val stickerPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        addPicked(uris, sticker = true)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val path = cameraPath
        cameraPath = null
        if (taken && path != null) {
            val file = java.io.File(path)
            if (file.exists() && file.length() > 0) {
                addPicked(listOf(MmsFiles.uriFor(context, file)))
            }
        }
    }

    fun openCamera() {
        try {
            val file = java.io.File(MmsFiles.dir(context, "camera"), "photo_${System.currentTimeMillis()}.jpg")
            cameraPath = file.path
            camera.launch(MmsFiles.uriFor(context, file))
        } catch (e: Exception) {
            Toast.makeText(context, "Could not open the camera", Toast.LENGTH_SHORT).show()
        }
    }

    fun insertLocation() {
        Toast.makeText(context, "Finding your location…", Toast.LENGTH_SHORT).show()
        fetchLocation(context) { loc ->
            if (loc != null) {
                draft = appendLine(draft, "https://maps.google.com/?q=${loc.latitude},${loc.longitude}")
            } else {
                Toast.makeText(context, "Could not find your location. Check that Location is on.", Toast.LENGTH_LONG).show()
            }
        }
    }

    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) insertLocation()
        else Toast.makeText(context, "Location permission is needed to share where you are", Toast.LENGTH_LONG).show()
    }

    val contactPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null) {
            try {
                context.contentResolver.query(
                    uri,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ),
                    null, null, null,
                )?.use { c ->
                    if (c.moveToFirst()) draft = appendLine(draft, "${c.getString(0)}: ${c.getString(1)}")
                }
            } catch (e: Exception) {
                Toast.makeText(context, "Could not read that contact", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun scheduleSend() {
        if (attachments.isNotEmpty()) {
            Toast.makeText(context, "Scheduled sending works for text only. Remove the attachments first.", Toast.LENGTH_LONG).show()
            return
        }
        val text = draft.trim()
        if (text.isEmpty()) {
            Toast.makeText(context, "Type your message first, then choose Schedule send", Toast.LENGTH_SHORT).show()
            return
        }
        val useSub = if (sims.size > 1) (currentSim?.subId ?: -1) else -1
        pickDateTime(context) { time ->
            if (time <= System.currentTimeMillis() + 30_000L) {
                Toast.makeText(context, "Pick a time in the future", Toast.LENGTH_SHORT).show()
            } else {
                val item = ScheduledSms(System.currentTimeMillis(), address, text, time, useSub)
                MessagePrefs.addScheduled(item)
                Scheduler.schedule(context, item)
                draft = ""
                Toast.makeText(context, "Scheduled for ${formatChatStamp(time)}", Toast.LENGTH_LONG).show()
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            // ---- Top bar -----------------------------------------------------------------
            Box(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp)) {
                Box(Modifier.align(Alignment.CenterStart)) {
                    GlassCircle(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Back", onClick = onBack)
                }
                Column(
                    Modifier
                        .align(Alignment.Center)
                        .widthIn(max = 220.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(onClick = onOpenInfo)
                        .padding(horizontal = 12.dp, vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Avatar(name, contact?.photoUri, 46.dp)
                    Text(
                        name,
                        color = colors.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
                if (!isAutomatedSender(address)) {
                    Box(Modifier.align(Alignment.CenterEnd)) {
                        GlassCircle(Icons.Filled.Phone, "Call") { callStarter(address) }
                    }
                }
            }

            // ---- Messages ----------------------------------------------------------------
            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                items(display, key = { it.key }) { row ->
                    when (row) {
                        is StampRow -> Text(
                            formatChatStamp(row.time),
                            color = colors.secondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp),
                        )
                        is BubbleRow -> Bubble(
                            row = row,
                            isLastOutgoing = row.sms.uid == lastOutgoingId,
                            onLongPress = { menuFor = row.sms },
                            onCopyCode = { code -> copyToClipboard(context, code, "Code copied") },
                            onRetry = {
                                scope.launch(Dispatchers.IO) {
                                    if (row.sms.mms) {
                                        val problem = MmsSender.resend(context, row.sms.id)
                                        if (problem != null) withContext(Dispatchers.Main) {
                                            Toast.makeText(context, problem, Toast.LENGTH_LONG).show()
                                        }
                                    } else {
                                        SmsSender.retry(context, row.sms)
                                    }
                                }
                            },
                            onDownload = { scope.launch(Dispatchers.IO) { MmsDownloader.retry(context, row.sms.id) } },
                            onOpenMedia = { part ->
                                if (part.isImage) viewing = part
                                else if (!MmsFiles.open(context, part)) {
                                    Toast.makeText(context, "No app can open this file", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onOpenLink = { link ->
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(openableLink(link))))
                                } catch (e: Exception) {
                                    Toast.makeText(context, "No app can open this link", Toast.LENGTH_SHORT).show()
                                }
                            },
                        )
                    }
                }
            }

            // ---- Composer ----------------------------------------------------------------
            Column(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                for (item in scheduledHere) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.surface)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Schedule, null, tint = colors.secondary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "${formatChatStamp(item.time)}: ${item.body}",
                            color = colors.text,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "Cancel",
                            color = colors.red,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable {
                                    Scheduler.cancel(context, item.id)
                                    MessagePrefs.removeScheduled(item.id)
                                }
                                .padding(start = 10.dp, top = 4.dp, bottom = 4.dp),
                        )
                    }
                }

                if (sims.size > 1 && currentSim != null) {
                    Text(
                        "Sending with ${currentSim.label}  ›",
                        color = colors.accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .padding(start = 52.dp, bottom = 4.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable {
                                val i = sims.indexOfFirst { it.subId == currentSim.subId }
                                sub = sims[(i + 1) % sims.size].subId
                            }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }

                if (attachments.isNotEmpty()) {
                    AttachmentStrip(attachments.toList()) { attachments.remove(it) }
                }

                Row(verticalAlignment = Alignment.Bottom) {
                    Box(
                        Modifier
                            .size(42.dp)
                            .glass(CircleShape)
                            .clickable { showAttach = !showAttach },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Add, "More", tint = colors.text) }
                    Spacer(Modifier.width(8.dp))
                    Row(
                        Modifier
                            .weight(1f)
                            .heightIn(min = 42.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .border(1.dp, colors.divider, RoundedCornerShape(22.dp))
                            .padding(start = 14.dp, end = 5.dp, top = 4.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Box(Modifier.weight(1f).padding(vertical = 5.dp)) {
                            if (draft.isEmpty()) Text(if (attachments.isEmpty()) "Text Message" else "Add a caption", color = colors.secondary, fontSize = 17.sp)
                            BasicTextField(
                                value = draft,
                                onValueChange = { draft = it },
                                maxLines = 6,
                                textStyle = TextStyle(color = colors.text, fontSize = 17.sp, fontFamily = InterFamily),
                                cursorBrush = SolidColor(colors.accent),
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (draft.isNotBlank() || attachments.isNotEmpty()) {
                            Box(
                                Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(colors.accent)
                                    .clickable { send() },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.ArrowUpward, "Send", tint = Color.White, modifier = Modifier.size(20.dp)) }
                        }
                    }
                }
            }
        }

        // ---- Attach panel --------------------------------------------------------------------
        if (showAttach) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        showAttach = false
                    },
            )
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(colors.surface)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    AttachItem(Icons.Filled.Image, "Gallery") {
                        showAttach = false
                        try {
                            galleryPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                        } catch (e: Exception) {
                            Toast.makeText(context, "No gallery app found", Toast.LENGTH_SHORT).show()
                        }
                    }
                    AttachItem(Icons.Filled.PhotoCamera, "Camera") {
                        showAttach = false
                        openCamera()
                    }
                    AttachItem(Icons.Filled.Gif, "GIFs") {
                        showAttach = false
                        try {
                            gifPicker.launch(arrayOf("image/gif"))
                        } catch (e: Exception) {
                            Toast.makeText(context, "No file picker found", Toast.LENGTH_SHORT).show()
                        }
                    }
                    AttachItem(Icons.Filled.EmojiEmotions, "Stickers") {
                        showAttach = false
                        showStickers = true
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    AttachItem(Icons.Filled.AttachFile, "Files") {
                        showAttach = false
                        try {
                            filePicker.launch(arrayOf("*/*"))
                        } catch (e: Exception) {
                            Toast.makeText(context, "No file picker found", Toast.LENGTH_SHORT).show()
                        }
                    }
                    AttachItem(Icons.Filled.LocationOn, "Location") {
                        showAttach = false
                        if (context.has(Manifest.permission.ACCESS_FINE_LOCATION) || context.has(Manifest.permission.ACCESS_COARSE_LOCATION)) {
                            insertLocation()
                        } else {
                            locationPermission.launch(
                                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                            )
                        }
                    }
                    AttachItem(Icons.Filled.Person, "Contact") {
                        showAttach = false
                        try {
                            contactPicker.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
                        } catch (e: Exception) {
                            Toast.makeText(context, "No contacts app found", Toast.LENGTH_SHORT).show()
                        }
                    }
                    AttachItem(Icons.Filled.Schedule, "Schedule send") {
                        showAttach = false
                        scheduleSend()
                    }
                }
                Text(
                    "Pictures, GIFs, stickers and files are sent as a picture message (MMS). Your SIM needs Mobile data on and picture-message settings from the carrier.",
                    color = colors.secondary,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 14.dp, start = 8.dp, end = 8.dp),
                )
            }
        }
        if (showStickers) {
            StickerSheet(
                onPick = { emoji ->
                    showStickers = false
                    val uri = MmsMedia.renderSticker(context, emoji)
                    if (uri != null) attachments.add(Attachment(uri, "image/png", "sticker.png", sticker = true))
                    else Toast.makeText(context, "Could not make this sticker", Toast.LENGTH_SHORT).show()
                },
                onFromPhone = {
                    showStickers = false
                    try {
                        stickerPicker.launch(arrayOf("image/png", "image/webp", "image/jpeg"))
                    } catch (e: Exception) {
                        Toast.makeText(context, "No file picker found", Toast.LENGTH_SHORT).show()
                    }
                },
                onClose = { showStickers = false },
            )
        }

        val shownPart = viewing
        if (shownPart != null) ImageViewer(shownPart) { viewing = null }
    }

    // ---- Long-press menu of a message ------------------------------------------------------
    val target = menuFor
    if (target != null) {
        val actions = mutableListOf<SheetAction>()
        if (target.body.isNotBlank()) actions += SheetAction("Copy") { copyToClipboard(context, target.body, "Copied") }
        val picture = target.media.firstOrNull { it.isImage }
        if (picture != null) actions += SheetAction("Save picture") { saveToGallery(context, picture) }
        val code = if (target.incoming) extractOtp(target.body) else null
        if (code != null) actions += SheetAction("Copy code $code") { copyToClipboard(context, code, "Code copied") }
        val link = findLinks(target.body).firstOrNull()
        if (link != null) actions += SheetAction("Open link") {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(openableLink(link))))
            } catch (e: Exception) {
                Toast.makeText(context, "No app can open this link", Toast.LENGTH_SHORT).show()
            }
        }
        if (target.body.isNotBlank()) actions += SheetAction("Forward") { onForward(target.body) }
        actions += SheetAction("Delete", destructive = true) { confirmDelete = target }
        ActionDialog(formatChatStamp(target.date), actions) { menuFor = null }
    }

    val toDelete = confirmDelete
    if (toDelete != null) {
        ConfirmDialog(
            title = "Delete message?",
            message = "This message will be deleted from this phone.",
            confirmLabel = "Delete",
            onConfirm = { scope.launch(Dispatchers.IO) { SmsRepo.delete(context, toDelete) } },
            onDismiss = { confirmDelete = null },
        )
    }
}

@Composable
private fun AttachItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(60.dp).clip(CircleShape).background(colors.key),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, label, tint = colors.text, modifier = Modifier.size(26.dp)) }
        Text(label, color = colors.text, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(top = 6.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(
    row: BubbleRow,
    isLastOutgoing: Boolean,
    onLongPress: () -> Unit,
    onCopyCode: (String) -> Unit,
    onRetry: () -> Unit,
    onOpenLink: (String) -> Unit,
    onDownload: () -> Unit,
    onOpenMedia: (MmsPart) -> Unit,
) {
    val m = row.sms
    val mine = !m.incoming
    val maxWidth = (LocalConfiguration.current.screenWidthDp * 0.78f).dp
    val bubbleColor = if (mine) colors.accent else colors.key
    val textColor = if (mine) Color.White else colors.text
    val shape = RoundedCornerShape(
        topStart = 20.dp,
        topEnd = 20.dp,
        bottomStart = if (!mine && row.last) 5.dp else 20.dp,
        bottomEnd = if (mine && row.last) 5.dp else 20.dp,
    )
    val code = remember(m.body, mine) { if (mine) null else extractOtp(m.body) }
    val links = remember(m.body) { findLinks(m.body) }
    val note = if (m.mms) MmsNotes.notes[m.id] else null
    val showText = !m.mms || m.body.isNotBlank()

    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = if (row.first) 6.dp else 2.dp),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        if (m.mms) {
            if (m.downloadPending) {
                DownloadTile(m.size, note, onDownload, Modifier.alpha(1f))
            } else {
                for (part in m.media) {
                    val tileModifier = Modifier.padding(bottom = 3.dp).alpha(if (m.pending) 0.6f else 1f)
                    if (part.isImage) {
                        Box(
                            tileModifier
                                .clip(RoundedCornerShape(20.dp))
                                .combinedClickable(onClick = { onOpenMedia(part) }, onLongClick = onLongPress),
                        ) {
                            PartImage(part, width = 230.dp)
                        }
                    } else {
                        Box(Modifier.combinedClickable(onClick = { onOpenMedia(part) }, onLongClick = onLongPress)) {
                            FileTile(part, mine, onClick = { onOpenMedia(part) }, modifier = tileModifier)
                        }
                    }
                }
            }
        }

        if (showText) {
            Box(
                Modifier
                    .widthIn(max = maxWidth)
                    .alpha(if (m.pending) 0.6f else 1f)
                    .clip(shape)
                    .background(bubbleColor)
                    .combinedClickable(
                        onClick = { links.firstOrNull()?.let(onOpenLink) },
                        onLongClick = onLongPress,
                    )
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(
                    styledBody(m.body, if (mine) Color.White else colors.accent),
                    color = textColor,
                    fontSize = 17.sp,
                )
            }
        }

        if (code != null) {
            Row(
                Modifier
                    .padding(top = 4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(colors.surface)
                    .clickable { onCopyCode(code) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.ContentCopy, null, tint = colors.accent, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text("Copy code $code", color = colors.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        if (mine && (isLastOutgoing || m.failed)) {
            val label = when {
                m.failed -> "Not Delivered · Tap to retry"
                m.pending -> "Sending…"
                m.delivered -> "Delivered"
                else -> "Sent"
            }
            Text(
                label,
                color = if (m.failed) colors.red else colors.secondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .padding(top = 3.dp, end = 4.dp)
                    .clickable(enabled = m.failed, onClick = onRetry),
            )
            if (m.failed && note != null && note != MmsNotes.DOWNLOADING) {
                Text(
                    note,
                    color = colors.secondary,
                    fontSize = 12.sp,
                    textAlign = TextAlign.End,
                    modifier = Modifier.padding(top = 2.dp, end = 4.dp).widthIn(max = maxWidth),
                )
            }
        }
    }
}
