package com.jason.cleandialer

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The Messages app: its own icon, its own screen, same app as the Phone. */
class MessagesActivity : ComponentActivity() {

    private var launchScreen by mutableStateOf<MsgScreen?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AppSettings.init(this)
        MessagePrefs.init(this)
        MessageNotifications.createChannels(this)
        launchScreen = screenFrom(intent)
        setContent { DialerTheme { MessagesApp(launchScreen) { launchScreen = null }; UpdatePrompt() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        launchScreen = screenFrom(intent)
    }

    override fun onResume() {
        super.onResume()
        ActiveChat.visible = true
    }

    override fun onPause() {
        ActiveChat.visible = false
        super.onPause()
    }

    /** Notification taps and "text this number" links open the right chat directly. */
    private fun screenFrom(intent: Intent?): MsgScreen? {
        if (intent == null) return null
        val address = intent.getStringExtra(MsgExtra.ADDRESS)
        if (address != null) {
            val t = intent.getLongExtra(MsgExtra.THREAD_ID, -1L)
            return MsgScreen.Chat(address, if (t >= 0) t else null)
        }
        val data = intent.data
        val scheme = data?.scheme
        if ((intent.action == Intent.ACTION_SENDTO || intent.action == Intent.ACTION_VIEW) &&
            data != null && (scheme == "sms" || scheme == "smsto" || scheme == "mms" || scheme == "mmsto")
        ) {
            val raw = data.schemeSpecificPart.orEmpty()
            val number = Uri.decode(raw.substringBefore('?')).split(',', ';').firstOrNull().orEmpty().trim()
            val fromLink = if (raw.contains("body=")) Uri.decode(raw.substringAfter("body=").substringBefore('&')) else null
            val body = intent.getStringExtra("sms_body") ?: intent.getStringExtra(Intent.EXTRA_TEXT) ?: fromLink ?: ""
            return if (number.isBlank()) MsgScreen.NewMessage(body) else MsgScreen.Chat(number, null, body)
        }
        return null
    }
}

// ---------------------------------------------------------------------------------------------
// Default SMS app helpers
// ---------------------------------------------------------------------------------------------

private fun isDefaultSmsApp(context: Context): Boolean =
    try {
        Telephony.Sms.getDefaultSmsPackage(context) == context.packageName
    } catch (e: Exception) {
        false
    }

private fun smsRoleIntent(context: Context): Intent? =
    if (Build.VERSION.SDK_INT >= 29) {
        val rm = context.getSystemService(RoleManager::class.java)
        if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_SMS)) rm.createRequestRoleIntent(RoleManager.ROLE_SMS) else null
    } else {
        Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT)
            .putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, context.packageName)
    }

private fun messagePermissions(): Array<String> {
    val list = mutableListOf(
        Manifest.permission.READ_SMS,
        Manifest.permission.SEND_SMS,
        Manifest.permission.RECEIVE_SMS,
        Manifest.permission.READ_CONTACTS,
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.CALL_PHONE,
    )
    if (Build.VERSION.SDK_INT >= 33) list += Manifest.permission.POST_NOTIFICATIONS
    return list.toTypedArray()
}

@Composable
fun MessagesApp(launch: MsgScreen?, onLaunchHandled: () -> Unit) {
    val context = LocalContext.current
    var isDefault by remember { mutableStateOf(isDefaultSmsApp(context)) }
    var tick by remember { mutableIntStateOf(0) }
    var permTick by remember { mutableIntStateOf(0) }
    var conversations by remember { mutableStateOf<List<Conversation>>(emptyList()) }
    var contacts by remember { mutableStateOf<List<Contact>>(emptyList()) }
    val stack = remember { mutableStateListOf<MsgScreen>() }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permTick++
        tick++
    }
    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        isDefault = isDefaultSmsApp(context)
        permTick++
        tick++
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        isDefault = isDefaultSmsApp(context)
        tick++
    }

    // Once this is the default SMS app, ask for whatever permission is still missing.
    LaunchedEffect(isDefault) {
        if (isDefault) {
            val missing = messagePermissions().filter { !context.has(it) }
            if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
        }
    }

    // Reload the list whenever the phone's messages change.
    DisposableEffect(isDefault) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                tick++
            }
        }
        if (isDefault) {
            context.contentResolver.registerContentObserver(SmsRepo.SMS_URI, true, observer)
            context.contentResolver.registerContentObserver(Uri.parse("content://mms-sms/"), true, observer)
        }
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }

    LaunchedEffect(isDefault, permTick) {
        if (isDefault) contacts = withContext(Dispatchers.IO) { ContactsRepo.loadAll(context) }
    }

    LaunchedEffect(isDefault, tick, permTick) {
        if (isDefault) {
            delay(150)
            conversations = withContext(Dispatchers.IO) { SmsRepo.loadConversations(context) }
        }
    }

    LaunchedEffect(launch) {
        if (launch != null) {
            stack.clear()
            stack.add(launch)
            onLaunchHandled()
        }
    }

    if (!isDefault) {
        DefaultSmsPrompt {
            val intent = smsRoleIntent(context)
            if (intent != null) roleLauncher.launch(intent)
        }
        return
    }

    val index = remember(contacts) { ContactIndex(contacts) }

    fun push(screen: MsgScreen) {
        if (stack.lastOrNull() != screen) stack.add(screen)
    }

    fun pop() {
        if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
    }

    Box(Modifier.fillMaxSize().background(colors.background)) {
        MessagesListScreen(
            conversations = conversations,
            index = index,
            onOpenChat = { address, threadId -> push(MsgScreen.Chat(address, threadId)) },
            onNewMessage = { push(MsgScreen.NewMessage()) },
            onOpenBlocked = { push(MsgScreen.Blocked) },
            onOpenDisplay = { push(MsgScreen.Display) },
            onChanged = { tick++ },
        )

        for (screen in stack.toList()) {
            key(screen) {
                SlideIn {
                    when (screen) {
                        is MsgScreen.Chat -> ChatScreen(
                            address = screen.address,
                            initialThreadId = screen.threadId,
                            prefill = screen.prefill,
                            index = index,
                            onBack = { pop() },
                            onOpenInfo = { push(MsgScreen.Info(screen.address, screen.threadId)) },
                            onForward = { body -> push(MsgScreen.NewMessage(body)) },
                        )
                        is MsgScreen.NewMessage -> NewMessageScreen(
                            contacts = contacts,
                            onBack = { pop() },
                            onPick = { number ->
                                pop()
                                push(MsgScreen.Chat(number, null, screen.prefill))
                            },
                        )
                        is MsgScreen.Info -> {
                            val conv = conversations.firstOrNull { addrKey(it.address) == addrKey(screen.address) }
                            val promo = isPromoChat(screen.address, conv?.recentIncoming ?: emptyList(), index.find(screen.address) != null)
                            ChatInfoScreen(
                                address = screen.address,
                                threadId = screen.threadId,
                                index = index,
                                isPromo = promo,
                                onBack = { pop() },
                                onDeleted = {
                                    pop()
                                    pop()
                                    tick++
                                },
                            )
                        }
                        is MsgScreen.Blocked -> BlockedScreen(index) { pop() }
                        is MsgScreen.Display -> SettingsScreen(onBack = { pop() })
                    }
                }
            }
        }
    }
}

/** Shown until this app has been made the default SMS app. */
@Composable
private fun DefaultSmsPrompt(onSet: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(90.dp))
        Box(
            Modifier.size(110.dp).clip(CircleShape).background(colors.accent),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.ChatBubble, null, tint = Color.White, modifier = Modifier.size(56.dp)) }
        Spacer(Modifier.height(26.dp))
        Text("Messages", color = colors.text, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Text(
            "Make Messages your default SMS app to receive and send text messages with it. No ads, ever.",
            color = colors.secondary,
            fontSize = 17.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(30.dp))
        Text(
            "Set as Default",
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(50))
                .background(colors.accent)
                .clickable(onClick = onSet)
                .padding(vertical = 16.dp),
        )
        Spacer(Modifier.height(22.dp))
        Text(
            "If Android says this permission is blocked: open Settings > Apps > Phone, tap the three dots at the top right, choose \"Allow restricted settings\", then come back and tap Set as Default again.",
            color = colors.secondary,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
    }
}
