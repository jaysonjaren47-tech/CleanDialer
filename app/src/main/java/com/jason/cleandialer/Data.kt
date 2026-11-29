package com.jason.cleandialer

import android.content.Context
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import android.Manifest
import android.content.pm.PackageManager

data class Contact(
    val id: Long,
    val name: String,
    val number: String,
    val photoUri: String?,
    val starred: Boolean,
    val label: String,
)

data class CallEntry(
    val number: String,
    val name: String?,
    val type: Int,
    val date: Long,
    val durationSec: Long,
    val count: Int,
    val ids: List<Long> = emptyList(),
    /** Id of the phone account (SIM) that made or received the call, as stored in the call log. */
    val simAccountId: String? = null,
) {
    val isMissed get() = type == CallLog.Calls.MISSED_TYPE || type == CallLog.Calls.REJECTED_TYPE
    val isOutgoing get() = type == CallLog.Calls.OUTGOING_TYPE
}

data class CallerInfo(val name: String?, val photoUri: String?, val contactId: Long? = null)

fun Context.has(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

/** Keeps only digits and a leading '+', so "+256 756-047041" and "0756047041" can be compared. */
fun normalizeNumber(raw: String): String {
    val trimmed = raw.trim()
    val digits = trimmed.filter { it.isDigit() }
    return if (trimmed.startsWith("+")) "+$digits" else digits
}

/** Compares the last 9 digits, which is enough to match local vs international formats. */
fun sameNumber(a: String, b: String): Boolean {
    val x = a.filter { it.isDigit() }
    val y = b.filter { it.isDigit() }
    if (x.isEmpty() || y.isEmpty()) return false
    return x.takeLast(9) == y.takeLast(9)
}

object ContactLookup {

    fun nameFor(context: Context, number: String): String? = infoFor(context, number).name

    fun infoFor(context: Context, number: String): CallerInfo {
        if (number.isBlank() || !context.has(Manifest.permission.READ_CONTACTS)) return CallerInfo(null, null)
        val uri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)
        )
        val projection = arrayOf(
            ContactsContract.PhoneLookup.DISPLAY_NAME,
            ContactsContract.PhoneLookup.PHOTO_URI,
            ContactsContract.PhoneLookup._ID,
        )
        return try {
            context.contentResolver.query(uri, projection, null, null, null)?.use { c ->
                if (c.moveToFirst()) CallerInfo(c.getString(0), c.getString(1), c.getLong(2)) else CallerInfo(null, null)
            } ?: CallerInfo(null, null)
        } catch (e: Exception) {
            CallerInfo(null, null)
        }
    }
}

object ContactsRepo {

    fun loadAll(context: Context): List<Contact> {
        if (!context.has(Manifest.permission.READ_CONTACTS)) return emptyList()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI,
            ContactsContract.CommonDataKinds.Phone.STARRED,
            ContactsContract.CommonDataKinds.Phone.TYPE,
        )
        val result = mutableListOf<Contact>()
        val seen = HashSet<String>()
        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection, null, null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} COLLATE NOCASE ASC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val name = c.getString(1) ?: continue
                    val number = c.getString(2) ?: continue
                    val key = "$id|${normalizeNumber(number).takeLast(9)}"
                    if (!seen.add(key)) continue
                    val label = when (c.getInt(5)) {
                        ContactsContract.CommonDataKinds.Phone.TYPE_HOME -> "Home"
                        ContactsContract.CommonDataKinds.Phone.TYPE_WORK -> "Work"
                        else -> "Mobile"
                    }
                    result += Contact(id, name, number, c.getString(3), c.getInt(4) == 1, label)
                }
            }
        } catch (e: Exception) {
            // Permission revoked or provider unavailable: show an empty list instead of crashing.
        }
        return result
    }
}

object CallLogRepo {

    /** Loads recent calls and merges consecutive calls with the same number and type, e.g. "Mobile (2)". */
    fun load(context: Context, limit: Int = 300): List<CallEntry> {
        if (!context.has(Manifest.permission.READ_CALL_LOG)) return emptyList()
        val projection = arrayOf(
            CallLog.Calls.NUMBER,
            CallLog.Calls.CACHED_NAME,
            CallLog.Calls.TYPE,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION,
            CallLog.Calls._ID,
            CallLog.Calls.PHONE_ACCOUNT_ID,
        )
        val raw = mutableListOf<CallEntry>()
        try {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI, projection, null, null, "${CallLog.Calls.DATE} DESC"
            )?.use { c ->
                while (c.moveToNext() && raw.size < limit) {
                    raw += CallEntry(
                        number = c.getString(0).orEmpty(),
                        name = c.getString(1)?.takeIf { it.isNotBlank() },
                        type = c.getInt(2),
                        date = c.getLong(3),
                        durationSec = c.getLong(4),
                        count = 1,
                        ids = listOf(c.getLong(5)),
                        simAccountId = c.getString(6)?.takeIf { it.isNotBlank() },
                    )
                }
            }
        } catch (e: Exception) {
            return emptyList()
        }

        val merged = mutableListOf<CallEntry>()
        for (entry in raw) {
            val last = merged.lastOrNull()
            if (last != null && last.number == entry.number && last.type == entry.type) {
                merged[merged.lastIndex] = last.copy(count = last.count + 1, ids = last.ids + entry.ids)
            } else {
                merged += entry
            }
        }
        return merged
    }
}

/** Deletes call-log rows by id. Returns true if something was removed. */
fun deleteCallLogEntries(context: Context, ids: List<Long>): Boolean {
    if (ids.isEmpty()) return false
    return try {
        context.contentResolver.delete(
            CallLog.Calls.CONTENT_URI, "${CallLog.Calls._ID} IN (${ids.joinToString(",")})", null
        ) > 0
    } catch (e: Exception) {
        false
    }
}

/** Wipes the whole call log. */
fun clearCallLog(context: Context): Boolean = try {
    context.contentResolver.delete(CallLog.Calls.CONTENT_URI, null, null)
    true
} catch (e: Exception) {
    false
}

/** Permanently deletes a contact (all of its numbers, emails and so on). */
fun deleteContact(context: Context, contactId: Long): Boolean = try {
    val uri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, contactId.toString())
    context.contentResolver.delete(uri, null, null) > 0
} catch (e: Exception) {
    false
}
