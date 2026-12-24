package com.jason.cleandialer

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTimeFilled
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Voicemail
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Tab(val label: String, val icon: ImageVector) {
    Favorites("Favorites", Icons.Filled.Star),
    Recents("Recents", Icons.Filled.AccessTimeFilled),
    Contacts("Contacts", Icons.Filled.Person),
    Keypad("Keypad", Icons.Filled.Dialpad),
    Voicemail("Voicemail", Icons.Filled.Voicemail),
}

class MainActivity : ComponentActivity() {

    /** A number passed in by another app (tap on a phone number) lands on the keypad. */
    private var dialNumber by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AppSettings.init(this)
        CallService.createChannel(this)
        dialNumber = numberFrom(intent)
        setContent { DialerTheme { DialerApp(dialNumber) { dialNumber = null }; UpdatePrompt(); TiltLight() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        dialNumber = numberFrom(intent)
    }

    private fun numberFrom(intent: Intent?): String? =
        if (intent?.action == Intent.ACTION_DIAL || intent?.action == Intent.ACTION_VIEW)
            intent.data?.schemeSpecificPart?.takeIf { it.isNotBlank() }
        else null
}

private fun requiredPermissions(): Array<String> {
    val list = mutableListOf(
        Manifest.permission.READ_CONTACTS,
        Manifest.permission.WRITE_CONTACTS,
        Manifest.permission.READ_CALL_LOG,
        Manifest.permission.WRITE_CALL_LOG,
        Manifest.permission.CALL_PHONE,
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.READ_PHONE_NUMBERS,
        Manifest.permission.ANSWER_PHONE_CALLS,
    )
    if (Build.VERSION.SDK_INT >= 33) list += Manifest.permission.POST_NOTIFICATIONS
    return list.toTypedArray()
}

private fun isDefaultDialer(context: Context): Boolean {
    val rm = context.getSystemService(RoleManager::class.java)
    return rm.isRoleAvailable(RoleManager.ROLE_DIALER) && rm.isRoleHeld(RoleManager.ROLE_DIALER)
}

@Composable
private fun DialerApp(incomingNumber: String?, onNumberUsed: () -> Unit) {
    val context = LocalContext.current
    var tab by remember { mutableStateOf(Tab.Recents) }
    var showSettings by remember { mutableStateOf(false) }
    var detailId by remember { mutableStateOf<Long?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var isDefault by remember { mutableStateOf(isDefaultDialer(context)) }
    var contacts by remember { mutableStateOf<List<Contact>>(emptyList()) }
    var calls by remember { mutableStateOf<List<CallEntry>>(emptyList()) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refresh++ }

    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        isDefault = isDefaultDialer(context)
        refresh++
    }

    // Ask for permissions once at the start.
    LaunchedEffect(Unit) {
        val missing = requiredPermissions().filter { !context.has(it) }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }

    // Reload data whenever we come back to the app or permissions change.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        isDefault = isDefaultDialer(context)
        refresh++
    }
    LaunchedEffect(refresh) {
        val (c, l) = withContext(Dispatchers.IO) {
            ContactsRepo.loadAll(context) to CallLogRepo.load(context)
        }
        contacts = c
        calls = l
    }

    // Coming back after 30 seconds or more away also opens Recents.
    var leftAt by remember { mutableStateOf(0L) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { leftAt = android.os.SystemClock.elapsedRealtime() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        if (leftAt > 0 && android.os.SystemClock.elapsedRealtime() - leftAt > 30_000 && incomingNumber == null) tab = Tab.Recents
    }

    // Jump to the keypad when another app asks us to dial a number.
    LaunchedEffect(incomingNumber) { if (incomingNumber != null) tab = Tab.Keypad }

    Box(Modifier.fillMaxSize().background(colors.background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            if (!isDefault) {
                DefaultBanner {
                    val rm = context.getSystemService(RoleManager::class.java)
                    if (rm.isRoleAvailable(RoleManager.ROLE_DIALER)) {
                        roleLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_DIALER))
                    }
                }
            }
            val canOverlay = remember(refresh, isDefault) { android.provider.Settings.canDrawOverlays(context) }
            if (isDefault && !canOverlay) {
                PermissionBanner("Allow the floating call pill: it shows incoming calls and your call in progress over other apps.") {
                    context.startActivity(
                        Intent(
                            android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            android.net.Uri.parse("package:" + context.packageName),
                        )
                    )
                }
            }
            Box(Modifier.weight(1f)) {
                when (tab) {
                    Tab.Favorites -> FavoritesScreen(contacts, onChanged = { refresh++ }, onOpenContact = { detailId = it.id })
                    Tab.Recents -> RecentsScreen(
                        calls, contacts,
                        onOpenSettings = { showSettings = true },
                        onOpenContact = { detailId = it.id },
                        onChanged = { refresh++ },
                    )
                    Tab.Contacts -> ContactsScreen(contacts, onOpenContact = { detailId = it.id }, onChanged = { refresh++ })
                    Tab.Keypad -> androidx.compose.runtime.key(incomingNumber) {
                        KeypadScreen(contacts, incomingNumber.orEmpty()) { detailId = it.id }
                    }
                    Tab.Voicemail -> VoicemailScreen(contacts)
                }
            }
        }

        TabBar(
            selected = tab,
            onSelect = { tab = it; if (it != Tab.Keypad) onNumberUsed() },
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        val detail = contacts.firstOrNull { it.id == detailId }
        if (detail != null) {
            ContactDetailScreen(detail, contacts, onBack = { detailId = null }, onChanged = { refresh++ })
            SpecialButton(detail.number, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp))
        }

        if (showSettings) SettingsScreen(onBack = { showSettings = false })
    }
}

@Composable
private fun PermissionBanner(text: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = colors.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text("Allow", color = colors.accent, fontSize = 16.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun DefaultBanner(onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Make this your default Phone app to receive and place calls with it.",
            color = colors.text, fontSize = 14.sp, modifier = Modifier.weight(1f),
        )
        Text("Set", color = colors.accent, fontSize = 16.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun TabBar(selected: Tab, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(36.dp)
    val tint = if (colors.background.luminance() < 0.5f) Color.White else Color.Gray
    BoxWithConstraints(
        modifier
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(colors.background.copy(alpha = 0.75f))
            .liquidGlass(shape, tint = tint)
            .padding(6.dp),
    ) {
        val width = maxWidth / Tab.values().size
        val x by animateDpAsState(width * selected.ordinal, spring(0.6f, 300f), label = "tab")
        // The glass drop that slides to the chosen tab.
        Box(Modifier.matchParentSize()) {
            Box(Modifier.offset(x = x).width(width).fillMaxHeight().liquidGlass(RoundedCornerShape(30.dp), tint = tint))
        }
        Row {
            Tab.values().forEach { t ->
                val color = if (t == selected) colors.accent else colors.text
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(30.dp)).clickable { onSelect(t) }.padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(t.icon, t.label, tint = color, modifier = Modifier.padding(bottom = 2.dp))
                    Text(t.label, color = color, fontSize = 11.sp)
                }
            }
        }
    }
}
