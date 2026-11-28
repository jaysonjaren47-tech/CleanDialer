package com.jason.cleandialer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.os.Bundle
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.BitmapFactory
import android.Manifest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.Arrangement

/** Round avatar: contact photo if there is one, otherwise the first letter on an iOS-style purple-grey circle. */
@Composable
fun Avatar(name: String?, photoUri: String?, size: Dp = 48.dp) {
    val context = LocalContext.current
    var bitmap by remember(photoUri) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(photoUri) {
        bitmap = if (photoUri.isNullOrBlank()) null else try {
            context.contentResolver.openInputStream(Uri.parse(photoUri))?.use {
                BitmapFactory.decodeStream(it)?.asImageBitmap()
            }
        } catch (e: Exception) {
            null
        }
    }

    val shown = bitmap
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

/** "01:06" style duration used in the Recents list. */
fun formatDuration(seconds: Long): String = "%02d:%02d".format(seconds / 60, seconds % 60)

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

/** SIMs that can place calls right now (empty if permission is missing). */
fun callCapableAccounts(context: Context): List<PhoneAccountHandle> {
    if (!context.has(Manifest.permission.READ_PHONE_STATE)) return emptyList()
    return try {
        context.getSystemService(TelecomManager::class.java).callCapablePhoneAccounts
    } catch (e: SecurityException) {
        emptyList()
    }
}

/** Human label for a SIM, e.g. "SIM 1" / carrier name. */
fun accountLabel(context: Context, handle: PhoneAccountHandle, index: Int): String {
    val label = try {
        context.getSystemService(TelecomManager::class.java).getPhoneAccount(handle)?.label?.toString()
    } catch (e: SecurityException) {
        null
    }
    return if (label.isNullOrBlank()) "SIM ${index + 1}" else "SIM ${index + 1} · $label"
}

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
    } catch (e: SecurityException) {
        Toast.makeText(context, "Could not place the call", Toast.LENGTH_SHORT).show()
    }
}

/** Opens the system contact editor / viewer, used for the info button and "add contact". */
fun openContact(context: Context, contactId: Long) {
    val uri = Uri.withAppendedPath(android.provider.ContactsContract.Contacts.CONTENT_URI, contactId.toString())
    context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

fun addContact(context: Context, number: String = "") {
    val intent = Intent(Intent.ACTION_INSERT, android.provider.ContactsContract.Contacts.CONTENT_URI)
        .putExtra(android.provider.ContactsContract.Intents.Insert.PHONE, number)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}
