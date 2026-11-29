package com.jason.cleandialer

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.Telephony

/** Values of the "type" column of the system SMS database. */
object SmsType {
    const val INBOX = 1
    const val SENT = 2
    const val DRAFT = 3
    const val OUTBOX = 4
    const val FAILED = 5
    const val QUEUED = 6
}

/** Delivery report values of the "status" column. */
object SmsStatus {
    const val NONE = -1
    const val COMPLETE = 0
    const val PENDING = 32
    const val FAILED = 64
}

/** One piece of a picture message: a picture, a file, or the text. */
data class MmsPart(val id: Long, val contentType: String, val name: String?, val text: String?) {
    val isText get() = contentType.startsWith("text/plain", ignoreCase = true)
    val isSmil get() = contentType.startsWith("application/smil", ignoreCase = true)
    val isImage get() = contentType.startsWith("image/", ignoreCase = true)
    val isGif get() = contentType.equals("image/gif", ignoreCase = true)
    val isVideo get() = contentType.startsWith("video/", ignoreCase = true)
    val isAudio get() = contentType.startsWith("audio/", ignoreCase = true)
    val uri: Uri get() = Uri.parse("content://mms/part/$id")
}

/**
 * A text or a picture message. For picture messages [mms] is true, [body] holds only the typed text and
 * [parts] the pictures and files. [downloadPending] marks a picture message that is waiting on the network.
 */
data class Sms(
    val id: Long,
    val threadId: Long,
    val address: String,
    val body: String,
    val date: Long,
    val type: Int,
    val read: Boolean,
    val status: Int,
    val subId: Int,
    val mms: Boolean = false,
    val parts: List<MmsPart> = emptyList(),
    val downloadPending: Boolean = false,
    val size: Long = 0L,
) {
    /** Text and picture messages share numbers, so keys in lists must include the kind. */
    val uid: String get() = (if (mms) "m" else "s") + id

    val media: List<MmsPart> get() = parts.filter { !it.isText && !it.isSmil }

    /** A one-line description used in the chat list and notifications. */
    val preview: String
        get() {
            if (body.isNotBlank()) return body
            if (!mms) return body
            if (downloadPending) return "Picture message"
            val first = media.firstOrNull() ?: return "Picture message"
            return when {
                first.isGif -> "GIF"
                first.isImage -> if (media.size > 1) "${media.size} photos" else "Photo"
                first.isVideo -> "Video"
                first.isAudio -> "Audio"
                else -> first.name ?: "Attachment"
            }
        }

    val incoming get() = type == SmsType.INBOX
    val failed get() = type == SmsType.FAILED
    val pending get() = type == SmsType.OUTBOX || type == SmsType.QUEUED
    val delivered get() = type == SmsType.SENT && status == SmsStatus.COMPLETE
}

/** One row of the conversation list: the latest text plus counters. */
class Conversation(
    val threadId: Long,
    val address: String,
    val last: Sms,
    val unread: Int,
    val count: Int,
    val recentIncoming: List<String>,
)

/** Reads and writes the phone's shared SMS database. Writing only works while this app is the default SMS app. */
object SmsRepo {

    val SMS_URI: Uri = Uri.parse("content://sms")
    val INBOX_URI: Uri = Uri.parse("content://sms/inbox")

    private val BASE_PROJECTION = arrayOf("_id", "thread_id", "address", "body", "date", "type", "read", "status")

    private fun <T> queryRows(
        context: Context,
        selection: String?,
        args: Array<String>?,
        order: String,
        block: (Cursor, Boolean) -> T,
    ): T? {
        for (withSub in listOf(true, false)) {
            try {
                val projection = if (withSub) BASE_PROJECTION + "sub_id" else BASE_PROJECTION
                val cursor = context.contentResolver.query(SMS_URI, projection, selection, args, order) ?: return null
                return cursor.use { block(it, withSub) }
            } catch (e: SecurityException) {
                return null
            } catch (e: Exception) {
                // Some phones have no sub_id column: try again without it.
            }
        }
        return null
    }

    private fun row(c: Cursor, withSub: Boolean) = Sms(
        id = c.getLong(0),
        threadId = c.getLong(1),
        address = c.getString(2).orEmpty(),
        body = c.getString(3).orEmpty(),
        date = c.getLong(4),
        type = c.getInt(5),
        read = c.getInt(6) == 1,
        status = c.getInt(7),
        subId = if (withSub) c.getInt(8) else -1,
    )

    /** Every chat, newest first. Text and picture messages are mixed by date. */
    fun loadConversations(context: Context): List<Conversation> {
        if (!context.has(Manifest.permission.READ_SMS)) return emptyList()
        val order = ArrayList<Long>()
        val lasts = HashMap<Long, Sms>()
        val unread = HashMap<Long, Int>()
        val counts = HashMap<Long, Int>()
        val recents = HashMap<Long, MutableList<String>>()

        fun consider(m: Sms) {
            val t = m.threadId
            val current = lasts[t]
            if (current == null) order.add(t)
            if (current == null || m.date > current.date) lasts[t] = m
            counts[t] = (counts[t] ?: 0) + 1
            if (m.incoming) {
                if (!m.read) unread[t] = (unread[t] ?: 0) + 1
                val r = recents.getOrPut(t) { mutableListOf() }
                if (r.size < 5 && !m.mms) r.add(m.body)
            }
        }

        queryRows(context, "type != 3", null, "date DESC") { c, withSub ->
            while (c.moveToNext()) consider(row(c, withSub))
        }
        for (m in MmsRepo.loadAll(context)) consider(m)

        val result = order.map { t ->
            var l = lasts.getValue(t)
            if (l.mms) l = MmsRepo.fill(context, l)
            Conversation(t, l.address, l, unread[t] ?: 0, counts[t] ?: 0, recents[t] ?: emptyList())
        }
        return result.sortedByDescending { it.last.date }
    }

    /** All messages of one chat, oldest first. */
    fun loadThread(context: Context, threadId: Long): List<Sms> {
        if (!context.has(Manifest.permission.READ_SMS)) return emptyList()
        val texts = queryRows(context, "thread_id = ? AND type != 3", arrayOf(threadId.toString()), "date ASC, _id ASC") { c, withSub ->
            val list = ArrayList<Sms>()
            while (c.moveToNext()) list.add(row(c, withSub))
            list
        } ?: emptyList()
        val pictures = MmsRepo.loadThread(context, threadId, texts.firstOrNull { it.address.isNotBlank() }?.address.orEmpty())
        if (pictures.isEmpty()) return texts
        return (texts + pictures).sortedWith(compareBy<Sms> { it.date }.thenBy { it.id })
    }

    /** Texts containing [query], newest first. */
    fun search(context: Context, query: String, limit: Int = 80): List<Sms> {
        if (query.isBlank() || !context.has(Manifest.permission.READ_SMS)) return emptyList()
        return queryRows(context, "body LIKE ? AND type != 3", arrayOf("%$query%"), "date DESC") { c, withSub ->
            val list = ArrayList<Sms>()
            while (c.moveToNext() && list.size < limit) list.add(row(c, withSub))
            list
        } ?: emptyList()
    }

    /** Unread received messages of a chat, oldest first (used for notifications). */
    fun unreadOf(context: Context, threadId: Long, limit: Int = 6): List<Sms> {
        if (!context.has(Manifest.permission.READ_SMS)) return emptyList()
        val texts = queryRows(context, "thread_id = ? AND type = 1 AND read = 0", arrayOf(threadId.toString()), "date DESC") { c, withSub ->
            val list = ArrayList<Sms>()
            while (c.moveToNext() && list.size < limit) list.add(row(c, withSub))
            list
        } ?: emptyList()
        val pictures = MmsRepo.unreadOf(context, threadId, limit)
        return (texts + pictures).sortedByDescending { it.date }.take(limit).reversed()
    }

    /** The chat id for a number or sender name. Creates it if the phone has no such chat yet. */
    fun threadIdFor(context: Context, address: String): Long? = try {
        Telephony.Threads.getOrCreateThreadId(context, address)
    } catch (e: Exception) {
        null
    }

    private fun insert(context: Context, uri: Uri, values: ContentValues): Uri? {
        return try {
            context.contentResolver.insert(uri, values)
        } catch (e: Exception) {
            // Retry without the SIM column in case this phone does not know it.
            if (values.containsKey("sub_id")) {
                values.remove("sub_id")
                try {
                    context.contentResolver.insert(uri, values)
                } catch (e2: Exception) {
                    null
                }
            } else null
        }
    }

    /** Stores a text that is about to be sent. */
    fun insertOutgoing(context: Context, address: String, body: String, subId: Int, type: Int = SmsType.OUTBOX): Uri? {
        val v = ContentValues()
        v.put("address", address)
        v.put("body", body)
        v.put("date", System.currentTimeMillis())
        v.put("read", 1)
        v.put("seen", 1)
        v.put("type", type)
        if (subId >= 0) v.put("sub_id", subId)
        val tid = threadIdFor(context, address)
        if (tid != null) v.put("thread_id", tid)
        return insert(context, SMS_URI, v)
    }

    /** Stores a received text. A blocked sender is stored as already read so it never alerts. */
    fun insertIncoming(context: Context, address: String, body: String, dateSent: Long, subId: Int, alreadyRead: Boolean): Uri? {
        val v = ContentValues()
        v.put("address", address)
        v.put("body", body)
        v.put("date", System.currentTimeMillis())
        v.put("date_sent", dateSent)
        v.put("read", if (alreadyRead) 1 else 0)
        v.put("seen", if (alreadyRead) 1 else 0)
        v.put("type", SmsType.INBOX)
        if (subId >= 0) v.put("sub_id", subId)
        val tid = threadIdFor(context, address)
        if (tid != null) v.put("thread_id", tid)
        return insert(context, INBOX_URI, v)
    }

    fun updateOutgoing(context: Context, uri: Uri, type: Int, status: Int? = null): Boolean {
        val v = ContentValues()
        v.put("type", type)
        if (status != null) v.put("status", status)
        return try {
            context.contentResolver.update(uri, v, null, null) > 0
        } catch (e: Exception) {
            false
        }
    }

    fun markThreadRead(context: Context, threadId: Long) {
        val v = ContentValues()
        v.put("read", 1)
        v.put("seen", 1)
        try {
            context.contentResolver.update(SMS_URI, v, "thread_id = ? AND read = 0", arrayOf(threadId.toString()))
        } catch (e: Exception) {
            // Not the default SMS app (yet): nothing to update.
        }
        MmsRepo.markThreadRead(context, threadId)
    }

    fun markThreadUnread(context: Context, threadId: Long) {
        // Flag only the newest received text of the chat as unread.
        try {
            val newest = loadThread(context, threadId).lastOrNull { it.incoming } ?: return
            val v = ContentValues()
            v.put("read", 0)
            context.contentResolver.update(Uri.withAppendedPath(SMS_URI, newest.id.toString()), v, null, null)
        } catch (e: Exception) {
            // ignore
        }
    }

    /** Deletes a text or a picture message. */
    fun delete(context: Context, m: Sms): Boolean = if (m.mms) MmsRepo.delete(context, m.id) else deleteMessage(context, m.id)

    fun deleteMessage(context: Context, id: Long): Boolean = try {
        context.contentResolver.delete(Uri.withAppendedPath(SMS_URI, id.toString()), null, null) > 0
    } catch (e: Exception) {
        false
    }

    fun deleteThread(context: Context, threadId: Long): Boolean {
        var ok = false
        try {
            ok = context.contentResolver.delete(SMS_URI, "thread_id = ?", arrayOf(threadId.toString())) > 0
        } catch (e: Exception) {
            // ignore
        }
        try {
            context.contentResolver.delete(Uri.parse("content://mms-sms/conversations/$threadId"), null, null)
        } catch (e: Exception) {
            // ignore
        }
        return ok
    }
}
