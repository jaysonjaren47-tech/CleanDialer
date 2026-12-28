package com.jason.cleandialer

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// ---------------------------------------------------------------------------------------------
// Photos and avatars
// ---------------------------------------------------------------------------------------------

/** Loads a contact photo off the main thread. Returns null while loading or when there is no photo. */
@Composable
fun rememberPhoto(photoUri: String?): ImageBitmap? {
    val context = LocalContext.current
    var bitmap by remember(photoUri) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(photoUri) {
        bitmap = if (photoUri.isNullOrBlank()) null else withContext(Dispatchers.IO) {
            try {
                context.contentResolver.openInputStream(Uri.parse(photoUri))?.use {
                    BitmapFactory.decodeStream(it)?.asImageBitmap()
                }
            } catch (e: Exception) {
                null
            }
        }
    }
    return bitmap
}

/** Round avatar: contact photo if there is one, otherwise the first letter on an iOS-style purple-grey circle. */
@Composable
fun Avatar(name: String?, photoUri: String?, size: Dp = 48.dp) {
    val shown = rememberPhoto(photoUri)
    if (shown != null) {
        Image(
            bitmap = shown,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(CircleShape),
        )
    } else {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(Color(0xFF9A9BC8), Color(0xFF6E70A8)))),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = name?.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "#",
                color = Color.White.copy(alpha = 0.9f),
                fontSize = (size.value * 0.42f).sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Formatting
// ---------------------------------------------------------------------------------------------

/** "01:06" style duration used in the Recents list and call timer. */
fun formatDuration(seconds: Long): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

/** Recents date label: time for today, "Yesterday", weekday for this week, otherwise a short date. */
fun formatCallDate(millis: Long): String {
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = millis }
    val dayDiff = (startOfDay(now) - startOfDay(then)) / 86_400_000L
    val date = Date(millis)
    return when {
        dayDiff <= 0L -> SimpleDateFormat("HH:mm", Locale.getDefault()).format(date)
        dayDiff == 1L -> "Yesterday"
        dayDiff < 7L -> SimpleDateFormat("EEEE", Locale.getDefault()).format(date)
        else -> SimpleDateFormat("dd/MM/yy", Locale.getDefault()).format(date)
    }
}

private fun startOfDay(c: Calendar): Long {
    val d = c.clone() as Calendar
    d.set(Calendar.HOUR_OF_DAY, 0); d.set(Calendar.MINUTE, 0)
    d.set(Calendar.SECOND, 0); d.set(Calendar.MILLISECOND, 0)
    return d.timeInMillis
}

// ---------------------------------------------------------------------------------------------
// SIM cards and placing calls
// ---------------------------------------------------------------------------------------------

data class SimOption(val handle: PhoneAccountHandle, val label: String)

/** USSD / service codes like *165# or #123#. The system shows its own result dialog for these. */
fun isServiceCode(number: String): Boolean {
    val n = number.trim()
    return n.length >= 2 && (n.startsWith("*") || n.startsWith("#")) && n.endsWith("#")
}

/** SIMs that can place calls right now (empty if permission is missing). */
fun callCapableAccounts(context: Context): List<PhoneAccountHandle> {
    if (!context.has(Manifest.permission.READ_PHONE_STATE)) return emptyList()
    return try {
        context.getSystemService(TelecomManager::class.java).callCapablePhoneAccounts ?: emptyList()
    } catch (e: SecurityException) {
        emptyList()
    }
}

/** Friendly SIM name such as "SIM 1 · Airtel". Falls back to the number of the SIM in the list. */
fun simLabel(context: Context, handle: PhoneAccountHandle, index: Int): String {
    var slot = -1
    var carrier: String? = null
    try {
        val sm = context.getSystemService(SubscriptionManager::class.java)
        val subId = if (Build.VERSION.SDK_INT >= 30) {
            context.getSystemService(TelephonyManager::class.java).getSubscriptionId(handle)
        } else {
            handle.id.toIntOrNull() ?: -1
        }
        val info = if (subId >= 0) sm.getActiveSubscriptionInfo(subId) else null
        if (info != null) {
            slot = info.simSlotIndex
            carrier = info.carrierName?.toString()?.takeIf { it.isNotBlank() } ?: info.displayName?.toString()
        }
    } catch (e: Exception) {
        // permission missing or unsupported: use the fallbacks below
    }
    val accountLabel = try {
        context.getSystemService(TelecomManager::class.java).getPhoneAccount(handle)?.label?.toString()
    } catch (e: Exception) {
        null
    }
    val name = carrier?.takeIf { it.isNotBlank() } ?: accountLabel
    val slotText = "SIM ${(if (slot >= 0) slot else index) + 1}"
    return if (name.isNullOrBlank()) slotText else "$slotText · $name"
}

/**
 * Maps the SIM ids found in the call log to a SIM slot (0 = SIM 1, 1 = SIM 2).
 * Returns an empty map when the phone has fewer than two active SIMs, so no badge is shown then.
 */
fun simSlotMap(context: Context): Map<String, Int> {
    if (!context.has(Manifest.permission.READ_PHONE_STATE)) return emptyMap()
    val map = HashMap<String, Int>()
    try {
        val sm = context.getSystemService(SubscriptionManager::class.java)
        val subs = sm.activeSubscriptionInfoList ?: emptyList()
        if (subs.size == 1) return emptyMap()
        for (info in subs) {
            map[info.subscriptionId.toString()] = info.simSlotIndex
            val icc = try { info.iccId } catch (e: Exception) { null }
            if (!icc.isNullOrBlank()) map[icc] = info.simSlotIndex
        }
        // Some phones use their own account ids: translate through the call accounts too.
        for (handle in callCapableAccounts(context)) {
            val subId = if (Build.VERSION.SDK_INT >= 30) {
                context.getSystemService(TelephonyManager::class.java).getSubscriptionId(handle)
            } else {
                handle.id.toIntOrNull() ?: -1
            }
            val info = subs.firstOrNull { it.subscriptionId == subId } ?: continue
            map[handle.id] = info.simSlotIndex
        }
    } catch (e: Exception) {
        return emptyMap()
    }
    // Some Android versions hide the SIM id: fall back to the order of the two SIMs.
    val accounts = callCapableAccounts(context)
    if (accounts.size >= 2) accounts.forEachIndexed { index, handle -> if (handle.id !in map) map[handle.id] = index }
    return map
}

fun simOptions(context: Context): List<SimOption> =
    callCapableAccounts(context).mapIndexed { i, h -> SimOption(h, simLabel(context, h, i)) }

/** Places a call through Telecom. Passing a SIM handle skips the system SIM chooser. */
fun placeCall(context: Context, number: String, account: PhoneAccountHandle? = null) {
    if (number.isBlank()) return
    if (!context.has(Manifest.permission.CALL_PHONE)) {
        Toast.makeText(context, "Allow the Phone permission first", Toast.LENGTH_SHORT).show()
        return
    }
    val extras = Bundle()
    if (account != null) extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, account)
    try {
        context.getSystemService(TelecomManager::class.java)
            .placeCall(Uri.fromParts("tel", number, null), extras)
    } catch (e: Exception) {
        Toast.makeText(context, "Could not place the call", Toast.LENGTH_SHORT).show()
    }
}

/** iOS-style "Call with" chooser shown when the phone has more than one SIM. */
@Composable
fun SimChooserDialog(options: List<SimOption>, onPick: (SimOption) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Call with", color = colors.text, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                options.forEach { option ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .glass(RoundedCornerShape(18.dp), colors.key)
                            .clickable { onPick(option) }
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.SimCard, null, tint = colors.accent, modifier = Modifier.size(26.dp))
                        Spacer(Modifier.width(14.dp))
                        Text(option.label, color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = colors.accent) } },
    )
}

/**
 * Returns a function that starts a call. With two or more SIMs it first asks which SIM to use,
 * with one SIM (or none detected) it calls straight away. Works for normal numbers and USSD codes.
 */
@Composable
fun rememberCallStarter(): (String) -> Unit {
    val context = LocalContext.current
    var pendingNumber by remember { mutableStateOf<String?>(null) }
    var options by remember { mutableStateOf<List<SimOption>>(emptyList()) }

    val number = pendingNumber
    if (number != null) {
        SimChooserDialog(
            options = options,
            onPick = { pick ->
                pendingNumber = null
                placeCall(context, number, pick.handle)
            },
            onDismiss = { pendingNumber = null },
        )
    }

    return { dial: String ->
        if (dial.isNotBlank()) {
            val sims = simOptions(context)
            if (sims.size > 1) {
                options = sims
                pendingNumber = dial
            } else {
                placeCall(context, dial, sims.firstOrNull()?.handle)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Contacts app shortcuts
// ---------------------------------------------------------------------------------------------

private fun safeStart(context: Context, intent: Intent) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        Toast.makeText(context, "No contacts app found", Toast.LENGTH_SHORT).show()
    }
}

/** Opens the phone's contact card. */
fun openContact(context: Context, contactId: Long) {
    val uri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, contactId.toString())
    safeStart(context, Intent(Intent.ACTION_VIEW, uri))
}

/** Opens the full contact editor (numbers, emails, addresses, birthday and so on). */
fun editContact(context: Context, contactId: Long) {
    val uri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, contactId.toString())
    val intent = Intent(Intent.ACTION_EDIT)
        .setDataAndType(uri, ContactsContract.Contacts.CONTENT_ITEM_TYPE)
        .putExtra("finishActivityOnSaveCompleted", true)
    safeStart(context, intent)
}

/** New contact form with the number already filled in. */
fun addContact(context: Context, number: String = "") {
    val intent = Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI)
        .putExtra(ContactsContract.Intents.Insert.PHONE, number)
    safeStart(context, intent)
}
