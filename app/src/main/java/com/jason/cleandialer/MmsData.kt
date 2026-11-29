package com.jason.cleandialer

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri

/** Reads and writes picture messages (MMS) in the phone's shared message database. */
object MmsRepo {

    val MMS_URI: Uri = Uri.parse("content://mms")
    private val PART_URI: Uri = Uri.parse("content://mms/part")

    /** Message types of the "m_type" column. */
    private const val M_SEND_REQ = 128
    private const val M_NOTIFICATION = 130
    private const val M_RETRIEVE = 132

    private const val ADDR_FROM = 137
    private const val ADDR_TO = 151

    private val BASE = arrayOf("_id", "thread_id", "date", "msg_box", "read", "m_type", "m_size")

    private fun <T> query(context: Context, selection: String?, args: Array<String>?, order: String?, block: (Cursor, Boolean) -> T): T? {
        for (withSub in listOf(true, false)) {
            try {
                val projection = if (withSub) BASE + "sub_id" else BASE
                val cursor = context.contentResolver.query(MMS_URI, projection, selection, args, order) ?: return null
                return cursor.use { block(it, withSub) }
            } catch (e: SecurityException) {
                return null
            } catch (e: Exception) {
                // No sub_id column on this phone: try again without it.
            }
        }
        return null
    }

    private fun row(c: Cursor, withSub: Boolean): Sms {
        val box = c.getInt(3)
        val mType = c.getInt(5)
        return Sms(
            id = c.getLong(0),
            threadId = c.getLong(1),
            address = "",
            body = "",
            date = c.getLong(2) * 1000L,
            type = when (box) {
                2 -> SmsType.SENT
                4 -> SmsType.OUTBOX
                5 -> SmsType.FAILED
                else -> SmsType.INBOX
            },
            read = c.getInt(4) == 1,
            status = SmsStatus.NONE,
            subId = if (withSub) c.getInt(7) else -1,
            mms = true,
            downloadPending = mType == M_NOTIFICATION,
            size = c.getLong(6),
        )
    }

    /** Every picture message (without its address or parts), for building the chat list. */
    fun loadAll(context: Context): List<Sms> =
        query(context, "msg_box != 3", null, "date DESC") { c, withSub ->
            val list = ArrayList<Sms>()
            while (c.moveToNext()) list.add(row(c, withSub))
            list
        } ?: emptyList()

    /** The picture messages of one chat, with their parts, oldest first. */
    fun loadThread(context: Context, threadId: Long, fallbackAddress: String): List<Sms> {
        val rows = query(context, "thread_id = ? AND msg_box != 3", arrayOf(threadId.toString()), "date ASC, _id ASC") { c, withSub ->
            val list = ArrayList<Sms>()
            while (c.moveToNext()) list.add(row(c, withSub))
            list
        } ?: return emptyList()
        if (rows.isEmpty()) return rows
        val parts = partsFor(context, rows.map { it.id })
        return rows.map { it.withParts(parts[it.id].orEmpty(), fallbackAddress) }
    }

    fun unreadOf(context: Context, threadId: Long, limit: Int): List<Sms> {
        val rows = query(context, "thread_id = ? AND msg_box = 1 AND read = 0", arrayOf(threadId.toString()), "date DESC") { c, withSub ->
            val list = ArrayList<Sms>()
            while (c.moveToNext() && list.size < limit) list.add(row(c, withSub))
            list
        } ?: return emptyList()
        if (rows.isEmpty()) return rows
        val parts = partsFor(context, rows.map { it.id })
        return rows.map { it.withParts(parts[it.id].orEmpty(), "") }
    }

    /** Adds address and parts to one message that was loaded without them. */
    fun fill(context: Context, m: Sms): Sms {
        val parts = partsFor(context, listOf(m.id))[m.id].orEmpty()
        val a = addresses(context, m.id)
        val address = (if (m.incoming) a.first else a.second.firstOrNull()) ?: a.first ?: a.second.firstOrNull() ?: "Unknown"
        return m.withParts(parts, address).copy(address = address)
    }

    private fun Sms.withParts(parts: List<MmsPart>, fallbackAddress: String): Sms {
        val text = parts.filter { it.isText }.joinToString("\n") { it.text.orEmpty() }.trim()
        return copy(body = text, parts = parts, address = if (address.isBlank()) fallbackAddress else address)
    }

    private fun partsFor(context: Context, ids: List<Long>): Map<Long, List<MmsPart>> {
        if (ids.isEmpty()) return emptyMap()
        val result = HashMap<Long, MutableList<MmsPart>>()
        try {
            context.contentResolver.query(
                PART_URI,
                arrayOf("_id", "mid", "ct", "name", "cl", "text", "_data"),
                "mid IN (${ids.joinToString(",")})", null, "_id ASC",
            )?.use { c ->
                while (c.moveToNext()) {
                    val partId = c.getLong(0)
                    val mid = c.getLong(1)
                    val type = c.getString(2).orEmpty()
                    val name = c.getString(3)?.takeIf { it.isNotBlank() } ?: c.getString(4)?.takeIf { it.isNotBlank() }
                    var text = c.getString(5)
                    if (type.startsWith("text/plain", true) && text == null && !c.getString(6).isNullOrEmpty()) {
                        text = try {
                            context.contentResolver.openInputStream(Uri.parse("content://mms/part/$partId"))?.use { String(it.readBytes(), Charsets.UTF_8) }
                        } catch (e: Exception) {
                            null
                        }
                    }
                    result.getOrPut(mid) { mutableListOf() }.add(MmsPart(partId, type, name, text))
                }
            }
        } catch (e: Exception) {
            // Parts could not be read: the message shows without them.
        }
        return result
    }

    /** (sender, recipients) of one picture message. */
    fun addresses(context: Context, id: Long): Pair<String?, List<String>> {
        var from: String? = null
        val to = ArrayList<String>()
        try {
            context.contentResolver.query(Uri.parse("content://mms/$id/addr"), arrayOf("address", "type"), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val a = c.getString(0)?.takeIf { it.isNotBlank() && !it.contains("insert-address-token") } ?: continue
                    when (c.getInt(1)) {
                        ADDR_FROM -> if (from == null) from = a
                        ADDR_TO -> to.add(a)
                    }
                }
            }
        } catch (e: Exception) {
            // ignore
        }
        return Pair(from, to)
    }

    fun findByTransaction(context: Context, transactionId: String?): Long? {
        if (transactionId.isNullOrBlank()) return null
        return try {
            context.contentResolver.query(MMS_URI, arrayOf("_id"), "tr_id = ?", arrayOf(transactionId), null)?.use { c ->
                if (c.moveToFirst()) c.getLong(0) else null
            }
        } catch (e: Exception) {
            null
        }
    }

    fun contentLocation(context: Context, id: Long): String? = try {
        context.contentResolver.query(Uri.parse("content://mms/$id"), arrayOf("ct_l"), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (e: Exception) {
        null
    }

    fun transactionOf(context: Context, id: Long): String? = try {
        context.contentResolver.query(Uri.parse("content://mms/$id"), arrayOf("tr_id"), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (e: Exception) {
        null
    }

    fun subIdOf(context: Context, id: Long): Int = try {
        context.contentResolver.query(Uri.parse("content://mms/$id"), arrayOf("sub_id"), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getInt(0) else -1
        } ?: -1
    } catch (e: Exception) {
        -1
    }

    private fun insertAddr(context: Context, mmsId: Long, address: String, type: Int) {
        val v = ContentValues()
        v.put("msg_id", mmsId)
        v.put("address", address)
        v.put("type", type)
        v.put("charset", 106)
        try {
            context.contentResolver.insert(Uri.parse("content://mms/$mmsId/addr"), v)
        } catch (e: Exception) {
            // ignore
        }
    }

    private fun insertParts(context: Context, mmsId: Long, parts: List<MmsCodec.Part>) {
        val partsUri = Uri.parse("content://mms/$mmsId/part")
        for ((i, p) in parts.withIndex()) {
            val v = ContentValues()
            v.put("mid", mmsId)
            v.put("seq", if (p.isSmil) -1 else i)
            v.put("ct", p.contentType)
            v.put("name", p.name ?: "part$i")
            v.put("cid", "<" + (p.contentId ?: "part$i") + ">")
            v.put("cl", p.name ?: "part$i")
            val asText = p.isText || p.isSmil
            if (asText) {
                v.put("chset", 106)
                v.put("text", String(p.data ?: ByteArray(0), Charsets.UTF_8))
            }
            try {
                val uri = context.contentResolver.insert(partsUri, v) ?: continue
                if (!asText && p.data != null) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(p.data) }
                }
            } catch (e: Exception) {
                // One part failing should not lose the rest of the message.
            }
        }
    }

    private fun insertMessage(context: Context, v: ContentValues): Long? {
        val uri = try {
            context.contentResolver.insert(MMS_URI, v)
        } catch (e: Exception) {
            if (v.containsKey("sub_id")) {
                v.remove("sub_id")
                try {
                    context.contentResolver.insert(MMS_URI, v)
                } catch (e2: Exception) {
                    null
                }
            } else null
        }
        return uri?.lastPathSegment?.toLongOrNull()
    }

    /** Stores a picture message that is about to be sent. Returns its id. */
    fun insertOutgoing(context: Context, threadId: Long, address: String, subId: Int, parts: List<MmsCodec.Part>, size: Int, transactionId: String): Long? {
        val v = ContentValues()
        v.put("thread_id", threadId)
        v.put("date", System.currentTimeMillis() / 1000L)
        v.put("msg_box", 4)
        v.put("read", 1)
        v.put("seen", 1)
        v.put("m_type", M_SEND_REQ)
        v.put("v", 18)
        v.put("m_size", size)
        v.put("pri", 129)
        v.put("rr", 129)
        v.put("d_rpt", 129)
        v.put("tr_id", transactionId)
        v.put("ct_t", "application/vnd.wap.multipart.related")
        v.put("text_only", if (parts.all { it.isText }) 1 else 0)
        if (subId >= 0) v.put("sub_id", subId)
        val id = insertMessage(context, v) ?: return null
        insertAddr(context, id, address, ADDR_TO)
        insertAddr(context, id, "insert-address-token", ADDR_FROM)
        val withSmil = ArrayList<MmsCodec.Part>()
        withSmil.add(MmsCodec.Part("application/smil", "smil.xml", "smil", MmsCodec.smilFor(parts).toByteArray(Charsets.UTF_8)))
        withSmil.addAll(parts)
        insertParts(context, id, withSmil)
        return id
    }

    /** A "picture message is waiting" notice from the network. It becomes the real message after downloading. */
    fun insertNotification(context: Context, threadId: Long, from: String, subId: Int, n: MmsCodec.Notification, alreadyRead: Boolean): Long? {
        val v = ContentValues()
        v.put("thread_id", threadId)
        v.put("date", System.currentTimeMillis() / 1000L)
        v.put("msg_box", 1)
        v.put("read", if (alreadyRead) 1 else 0)
        v.put("seen", if (alreadyRead) 1 else 0)
        v.put("m_type", M_NOTIFICATION)
        v.put("v", 18)
        v.put("m_size", n.size)
        v.put("tr_id", n.transactionId)
        v.put("ct_l", n.contentLocation)
        v.put("ct_t", "application/vnd.wap.multipart.related")
        if (subId >= 0) v.put("sub_id", subId)
        val id = insertMessage(context, v) ?: return null
        insertAddr(context, id, from, ADDR_FROM)
        return id
    }

    /** Stores a downloaded picture message and removes the waiting notice. Returns the new id. */
    fun storeRetrieved(context: Context, noticeId: Long, threadId: Long, from: String, subId: Int, m: MmsCodec.Retrieved, alreadyRead: Boolean, transactionId: String?): Long? {
        val v = ContentValues()
        v.put("thread_id", threadId)
        v.put("date", System.currentTimeMillis() / 1000L)
        if (m.dateSec > 0) v.put("date_sent", m.dateSec)
        v.put("msg_box", 1)
        v.put("read", if (alreadyRead) 1 else 0)
        v.put("seen", if (alreadyRead) 1 else 0)
        v.put("m_type", M_RETRIEVE)
        v.put("v", 18)
        v.put("m_size", m.parts.sumOf { it.data?.size ?: 0 })
        v.put("tr_id", transactionId ?: m.transactionId)
        v.put("ct_t", "application/vnd.wap.multipart.related")
        if (!m.subject.isNullOrBlank()) v.put("sub", m.subject)
        if (subId >= 0) v.put("sub_id", subId)
        val id = insertMessage(context, v) ?: return null
        insertAddr(context, id, from, ADDR_FROM)
        for (to in m.to) insertAddr(context, id, to, ADDR_TO)
        insertParts(context, id, m.parts.filter { !it.isSmil })
        if (noticeId > 0) delete(context, noticeId)
        return id
    }

    fun setBox(context: Context, id: Long, box: Int) {
        val v = ContentValues()
        v.put("msg_box", box)
        try {
            context.contentResolver.update(Uri.parse("content://mms/$id"), v, null, null)
        } catch (e: Exception) {
            // ignore
        }
    }

    fun markThreadRead(context: Context, threadId: Long) {
        val v = ContentValues()
        v.put("read", 1)
        v.put("seen", 1)
        try {
            context.contentResolver.update(MMS_URI, v, "thread_id = ? AND read = 0", arrayOf(threadId.toString()))
        } catch (e: Exception) {
            // not the default SMS app
        }
    }

    fun delete(context: Context, id: Long): Boolean = try {
        context.contentResolver.delete(Uri.parse("content://mms/$id"), null, null) > 0
    } catch (e: Exception) {
        false
    }

    /** Reads the whole content of a part. Returns null if it cannot be read. */
    fun readPart(context: Context, part: MmsPart, maxBytes: Int = 12_000_000): ByteArray? = try {
        context.contentResolver.openInputStream(part.uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > maxBytes) return null
            }
            out.toByteArray()
        }
    } catch (e: Exception) {
        null
    }
}
