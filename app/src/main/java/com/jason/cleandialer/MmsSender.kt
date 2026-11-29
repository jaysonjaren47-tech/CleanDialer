package com.jason.cleandialer

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File

/** Something the person picked to send: a photo, a GIF, a sticker or any file. */
class Attachment(val uri: Uri, val mime: String, val name: String, val sticker: Boolean = false)

class MmsException(message: String) : Exception(message)

/** Short notes about what happened to a picture message (shown in the chat). Kept in memory only. */
object MmsNotes {
    const val DOWNLOADING = "downloading"
    val notes = mutableStateMapOf<Long, String>()
}

// ---------------------------------------------------------------------------------------------
// Files shared with the phone's messaging service
// ---------------------------------------------------------------------------------------------

object MmsFiles {

    fun authority(context: Context) = context.packageName + ".mmsfiles"

    fun dir(context: Context, sub: String): File {
        val d = File(context.cacheDir, "mms/$sub")
        d.mkdirs()
        return d
    }

    fun uriFor(context: Context, file: File): Uri = FileProvider.getUriForFile(context, authority(context), file)

    /** The phone's own messaging service reads and writes the message file, so it is allowed to. */
    fun grantPhone(context: Context, uri: Uri, write: Boolean) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or (if (write) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        for (pkg in listOf("com.android.phone", "com.android.mms.service", "com.android.providers.telephony")) {
            try {
                context.grantUriPermission(pkg, uri, flags)
            } catch (e: Exception) {
                // That package does not exist on this phone.
            }
        }
    }

    /** Removes message files older than a day. */
    fun cleanup(context: Context) {
        try {
            val limit = System.currentTimeMillis() - 86_400_000L
            File(context.cacheDir, "mms").walkTopDown().filter { it.isFile && it.lastModified() < limit }.forEach { it.delete() }
        } catch (e: Exception) {
            // ignore
        }
    }

    /** Copies a stored part into a shareable file and opens it with another app. */
    fun open(context: Context, part: MmsPart): Boolean {
        return try {
            val bytes = MmsRepo.readPart(context, part) ?: return false
            val name = (part.name ?: "file").replace(Regex("[^A-Za-z0-9._ -]"), "_")
            val file = File(dir(context, "open"), name)
            file.writeBytes(bytes)
            val uri = uriFor(context, file)
            val intent = Intent(Intent.ACTION_VIEW)
            intent.setDataAndType(uri, part.contentType)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Preparing pictures and files so they fit the carrier's size limit
// ---------------------------------------------------------------------------------------------

object MmsMedia {

    private const val DEFAULT_LIMIT = 300 * 1024
    private const val MAX_LIMIT = 1_000_000

    /** The biggest message the carrier accepts, in bytes. */
    fun carrierLimit(context: Context, subId: Int): Int {
        try {
            val values = SmsSender.smsManagerFor(context, subId).carrierConfigValues
            val v = values?.getInt("maxMessageSize", 0) ?: 0
            if (v > 20_000) return minOf(v, MAX_LIMIT)
        } catch (e: Exception) {
            // use the usual default
        }
        return DEFAULT_LIMIT
    }

    fun describe(context: Context, uri: Uri): Pair<String, Long> {
        var name = "file"
        var size = -1L
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.takeIf { it.isNotBlank() }?.let { name = it }
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        } catch (e: Exception) {
            uri.lastPathSegment?.let { name = it.substringAfterLast('/') }
        }
        return Pair(name, size)
    }

    private fun safeName(name: String, used: MutableSet<String>): String {
        var clean = name.replace(Regex("[^A-Za-z0-9._ -]"), "_").take(60).ifBlank { "file" }
        var candidate = clean
        var n = 1
        while (!used.add(candidate.lowercase())) {
            val dot = clean.lastIndexOf('.')
            candidate = if (dot > 0) clean.substring(0, dot) + "_$n" + clean.substring(dot) else clean + "_$n"
            n++
        }
        return candidate
    }

    /** Turns the picked items into message parts whose total size stays within [budget] bytes. */
    fun prepare(context: Context, items: List<Attachment>, budget: Int): List<MmsCodec.Part> {
        val parts = ArrayList<MmsCodec.Part>()
        val used = HashSet<String>()
        val share = if (items.isEmpty()) budget else budget / items.size
        var index = 0
        for (item in items) {
            index++
            val mime = (context.contentResolver.getType(item.uri) ?: item.mime).lowercase()
            val isImage = mime.startsWith("image/")
            if (isImage && mime != "image/gif") {
                val keepAlpha = item.sticker
                val bytes = compressImage(context, item.uri, share, keepAlpha)
                    ?: throw MmsException("“${item.name}” could not be read as a picture.")
                val ext = if (keepAlpha) "png" else "jpg"
                val base = item.name.substringBeforeLast('.', item.name)
                val name = safeName("$base.$ext", used)
                parts.add(MmsCodec.Part(if (keepAlpha) "image/png" else "image/jpeg", name, "part$index", bytes))
            } else {
                val bytes = readCapped(context, item.uri, budget)
                    ?: throw MmsException("“${item.name}” is too large for a picture message (this SIM allows about ${budget / 1024} KB in total).")
                val type = if (mime == "*/*" || mime.isBlank()) "application/octet-stream" else mime
                parts.add(MmsCodec.Part(type, safeName(item.name, used), "part$index", bytes))
            }
        }
        val total = parts.sumOf { it.data?.size ?: 0 }
        if (total > budget) {
            throw MmsException("These items are ${total / 1024} KB but this SIM only allows about ${budget / 1024} KB per picture message. Send fewer or smaller items.")
        }
        return parts
    }

    private fun readCapped(context: Context, uri: Uri, cap: Int): ByteArray? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > cap) return null
                }
                out.toByteArray()
            }
        } catch (e: Exception) {
            null
        }
    }

    fun orientationDegrees(context: Context, uri: Uri): Int {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                when (ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        } catch (e: Exception) {
            0
        }
    }

    /** Shrinks a picture step by step until it fits [maxBytes]. Stickers stay PNG so they keep their transparency. */
    fun compressImage(context: Context, uri: Uri, maxBytes: Int, keepAlpha: Boolean): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        } catch (e: Exception) {
            return null
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val degrees = if (keepAlpha) 0 else orientationDegrees(context, uri)

        var maxSide = if (keepAlpha) 512 else 1280
        var best: ByteArray? = null
        for (attempt in 0 until 8) {
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded: Bitmap? = try {
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            } catch (e: OutOfMemoryError) {
                null
            } catch (e: Exception) {
                null
            }
            var bitmap: Bitmap = decoded ?: return best

            val scale = maxSide.toFloat() / maxOf(bitmap.width, bitmap.height)
            if (scale < 1f || degrees != 0) {
                val m = Matrix()
                if (scale < 1f) m.postScale(scale, scale)
                if (degrees != 0) m.postRotate(degrees.toFloat())
                val scaled = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
                if (scaled !== bitmap) bitmap.recycle()
                bitmap = scaled
            }

            val out = ByteArrayOutputStream()
            if (keepAlpha) {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                if (out.size() <= maxBytes) {
                    bitmap.recycle()
                    return out.toByteArray()
                }
                best = out.toByteArray()
            } else {
                // Transparent areas would turn black in a JPEG: put the picture on white first.
                val flat = if (bitmap.hasAlpha()) {
                    val b = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(b)
                    canvas.drawColor(Color.WHITE)
                    canvas.drawBitmap(bitmap, 0f, 0f, null)
                    b
                } else bitmap
                for (quality in intArrayOf(85, 75, 65, 55, 45)) {
                    out.reset()
                    flat.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    if (out.size() <= maxBytes) {
                        if (flat !== bitmap) flat.recycle()
                        bitmap.recycle()
                        return out.toByteArray()
                    }
                }
                best = out.toByteArray()
                if (flat !== bitmap) flat.recycle()
            }
            bitmap.recycle()
            maxSide = (maxSide * 0.72f).toInt().coerceAtLeast(96)
        }
        return best?.takeIf { it.size <= maxBytes }
    }

    /** Draws an emoji as a transparent picture, so it can be sent like a sticker. */
    fun renderSticker(context: Context, emoji: String): Uri? {
        return try {
            val size = 512
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.textSize = size * 0.78f
            paint.textAlign = Paint.Align.CENTER
            val metrics = paint.fontMetrics
            canvas.drawText(emoji, size / 2f, size / 2f - (metrics.ascent + metrics.descent) / 2f, paint)
            val file = File(MmsFiles.dir(context, "stickers"), "sticker_${System.currentTimeMillis()}.png")
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            Uri.fromFile(file)
        } catch (e: Exception) {
            null
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Sending
// ---------------------------------------------------------------------------------------------

object MmsSender {

    const val ACTION_SENT = "com.jason.cleandialer.MMS_SENT"
    const val ACTION_DOWNLOADED = "com.jason.cleandialer.MMS_DOWNLOADED"

    /** Plain-language reasons for the error numbers the phone's messaging service reports. */
    fun explain(code: Int, http: Int): String = when (code) {
        2 -> "The SIM's picture-message settings (APN) look wrong or are missing."
        3 -> "Could not connect to the picture-message network. Check that Mobile data is on."
        4 -> "The carrier rejected the request" + if (http > 0) " (HTTP $http)." else "."
        5 -> "The connection dropped. Try again with a stronger signal."
        6 -> "The network asked to try again later."
        7 -> "The phone has no picture-message configuration for this SIM."
        8 -> "No mobile data connection. Turn on Mobile data and try again."
        else -> "The phone could not send it (code $code). Check Mobile data and the SIM's picture-message settings."
    }

    /**
     * Saves a picture message and hands it to the phone's messaging service.
     * Returns null on success, or a short reason the person can read.
     */
    fun send(context: Context, address: String, text: String, items: List<Attachment>, subId: Int): String? {
        val app = context.applicationContext
        val sub = if (subId >= 0) subId else SmsSender.defaultSubId()
        try {
            MmsFiles.cleanup(app)
            val limit = MmsMedia.carrierLimit(app, sub)
            val textBytes = text.toByteArray(Charsets.UTF_8).size
            val parts = ArrayList<MmsCodec.Part>()
            if (text.isNotBlank()) {
                val t = MmsCodec.Part("text/plain", "text.txt", "text", text.toByteArray(Charsets.UTF_8))
                t.charset = "utf-8"
                parts.add(t)
            }
            parts.addAll(MmsMedia.prepare(app, items, limit - 8_000 - textBytes))

            val thread = SmsRepo.threadIdFor(app, address) ?: return "Could not open this chat."
            val tr = "T" + java.lang.Long.toHexString(System.nanoTime())
            val size = parts.sumOf { it.data?.size ?: 0 }
            val id = MmsRepo.insertOutgoing(app, thread, address, sub, parts, size, tr)
                ?: return "Could not save the message. Make sure Messages is your default SMS app."
            return dispatch(app, id, address, parts, sub, tr)
        } catch (e: MmsException) {
            return e.message ?: "Could not prepare the message."
        } catch (e: Exception) {
            return "Could not send: ${e.message ?: "unknown problem"}"
        }
    }

    /** Sends a failed picture message again using what is stored in the phone's database. */
    fun resend(context: Context, mmsId: Long): String? {
        val app = context.applicationContext
        try {
            val sub = MmsRepo.subIdOf(app, mmsId).let { if (it >= 0) it else SmsSender.defaultSubId() }
            val to = MmsRepo.addresses(app, mmsId).second.firstOrNull() ?: return "This message has no recipient."
            val parts = ArrayList<MmsCodec.Part>()
            val message = SmsRepo.loadThread(app, threadOf(app, mmsId)).firstOrNull { it.mms && it.id == mmsId }
                ?: return "This message no longer exists."
            for (p in message.parts) {
                if (p.isSmil) continue
                val bytes = if (p.isText) (p.text ?: "").toByteArray(Charsets.UTF_8) else MmsRepo.readPart(app, p)
                    ?: return "A picture of this message could not be read."
                val part = MmsCodec.Part(p.contentType, p.name ?: "part${p.id}", "p${p.id}", bytes)
                if (p.isText) part.charset = "utf-8"
                parts.add(part)
            }
            MmsRepo.setBox(app, mmsId, 4)
            MmsNotes.notes.remove(mmsId)
            val tr = MmsRepo.transactionOf(app, mmsId) ?: ("T" + java.lang.Long.toHexString(System.nanoTime()))
            return dispatch(app, mmsId, to, parts, sub, tr)
        } catch (e: Exception) {
            return "Could not send: ${e.message ?: "unknown problem"}"
        }
    }

    private fun threadOf(context: Context, mmsId: Long): Long = try {
        context.contentResolver.query(Uri.parse("content://mms/$mmsId"), arrayOf("thread_id"), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getLong(0) else -1L
        } ?: -1L
    } catch (e: Exception) {
        -1L
    }

    private fun dispatch(context: Context, mmsId: Long, address: String, parts: List<MmsCodec.Part>, subId: Int, transactionId: String): String? {
        return try {
            val pdu = MmsCodec.buildSendReq(transactionId, address, System.currentTimeMillis() / 1000L, parts)
            val file = File(MmsFiles.dir(context, "send"), "send_$mmsId.pdu")
            file.writeBytes(pdu)
            val uri = MmsFiles.uriFor(context, file)
            MmsFiles.grantPhone(context, uri, write = false)

            val i = Intent(context, MmsStatusReceiver::class.java)
            i.action = ACTION_SENT
            i.data = Uri.parse("content://mms/$mmsId")
            i.putExtra("file", file.path)
            // Mutable so the phone can add the network's answer to the result.
            val pi = PendingIntent.getBroadcast(
                context, (mmsId % 100_000L).toInt(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            SmsSender.smsManagerFor(context, subId).sendMultimediaMessage(context, uri, null, Bundle(), pi)
            null
        } catch (e: Exception) {
            MmsRepo.setBox(context, mmsId, 5)
            val reason = "The phone refused to send it: ${e.message ?: "unknown problem"}"
            MmsNotes.notes[mmsId] = reason
            reason
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Receiving
// ---------------------------------------------------------------------------------------------

object MmsDownloader {

    /** Asks the phone's messaging service to fetch a waiting picture message from the carrier. */
    fun start(context: Context, noticeId: Long, contentLocation: String, subId: Int) {
        val app = context.applicationContext
        MmsNotes.notes[noticeId] = MmsNotes.DOWNLOADING
        try {
            val file = File(MmsFiles.dir(app, "download"), "dl_$noticeId.pdu")
            file.delete()
            file.createNewFile()
            val uri = MmsFiles.uriFor(app, file)
            MmsFiles.grantPhone(app, uri, write = true)

            val i = Intent(app, MmsStatusReceiver::class.java)
            i.action = MmsSender.ACTION_DOWNLOADED
            i.data = Uri.parse("content://mms/$noticeId")
            i.putExtra("file", file.path)
            i.putExtra("sub", subId)
            val pi = PendingIntent.getBroadcast(
                app, (noticeId % 100_000L).toInt() + 100_000, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            SmsSender.smsManagerFor(app, subId).downloadMultimediaMessage(app, contentLocation, uri, Bundle(), pi)
        } catch (e: Exception) {
            MmsNotes.notes[noticeId] = "Could not start the download: ${e.message ?: "unknown problem"}"
        }
    }

    /** Tries again for a picture message that is still waiting on the network. */
    fun retry(context: Context, noticeId: Long): Boolean {
        val location = MmsRepo.contentLocation(context, noticeId) ?: return false
        val sub = MmsRepo.subIdOf(context, noticeId).let { if (it >= 0) it else SmsSender.defaultSubId() }
        start(context, noticeId, location, sub)
        return true
    }

    /** Tells the carrier the message arrived, so it stops sending the notice again. */
    fun acknowledge(context: Context, transactionId: String?, subId: Int) {
        if (transactionId.isNullOrBlank()) return
        try {
            val file = File(MmsFiles.dir(context, "send"), "ack_${System.nanoTime()}.pdu")
            file.writeBytes(MmsCodec.buildNotifyResp(transactionId, true))
            val uri = MmsFiles.uriFor(context, file)
            MmsFiles.grantPhone(context, uri, write = false)
            SmsSender.smsManagerFor(context, subId).sendMultimediaMessage(context, uri, null, Bundle(), null)
        } catch (e: Exception) {
            // The picture is already saved; a missing acknowledgement only means the carrier may notify again.
        }
    }
}

/** Handles a new picture-message notice from the network (the WAP push). */
object IncomingMms {
    fun handle(context: Context, data: ByteArray, subId: Int) {
        MessagePrefs.init(context)
        val n = MmsCodec.parseNotification(data) ?: return
        if (MmsRepo.findByTransaction(context, n.transactionId) != null) return
        val from = n.from ?: "Unknown"
        val sub = if (subId >= 0) subId else SmsSender.defaultSubId()
        val blocked = MessagePrefs.blocked.contains(addrKey(from))
        val thread = SmsRepo.threadIdFor(context, from) ?: return
        val id = MmsRepo.insertNotification(context, thread, from, sub, n, alreadyRead = blocked) ?: return
        MmsDownloader.start(context, id, n.contentLocation, sub)
    }
}

/** Receives the result of sending or downloading a picture message. */
class MmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val uri = intent.data ?: return
        val id = uri.lastPathSegment?.toLongOrNull() ?: return
        val app = context.applicationContext
        val code = resultCode
        val http = intent.getIntExtra("android.telephony.extra.MMS_HTTP_STATUS", 0)
        val response = intent.getByteArrayExtra("android.telephony.extra.MMS_DATA")
        val action = intent.action
        val file = intent.getStringExtra("file")
        val sub = intent.getIntExtra("sub", -1)
        val pending = goAsync()
        Thread {
            try {
                MessagePrefs.init(app)
                when (action) {
                    MmsSender.ACTION_SENT -> onSent(app, id, code, http, response)
                    MmsSender.ACTION_DOWNLOADED -> onDownloaded(app, id, code, http, file, sub)
                }
            } catch (e: Exception) {
                // never crash the receiver
            } finally {
                try {
                    if (file != null) File(file).delete()
                } catch (e: Exception) {
                    // ignore
                }
                pending.finish()
            }
        }.start()
    }

    private fun onSent(context: Context, id: Long, code: Int, http: Int, response: ByteArray?) {
        if (code == Activity.RESULT_OK) {
            val status = if (response != null) MmsCodec.parseSendConfStatus(response) else -1
            if (status == -1 || status == 0x80) {
                MmsRepo.setBox(context, id, 2)
                MmsNotes.notes.remove(id)
            } else {
                MmsRepo.setBox(context, id, 5)
                MmsNotes.notes[id] = "The carrier did not accept it (status ${Integer.toHexString(status)})."
            }
        } else {
            MmsRepo.setBox(context, id, 5)
            val reason = intentReason(code, http)
            MmsNotes.notes[id] = reason
        }
    }

    private fun intentReason(code: Int, http: Int): String = MmsSender.explain(code, http)

    private fun onDownloaded(context: Context, noticeId: Long, code: Int, http: Int, filePath: String?, subFromIntent: Int) {
        val (from, _) = MmsRepo.addresses(context, noticeId)
        val address = from ?: "Unknown"
        val sub = if (subFromIntent >= 0) subFromIntent else MmsRepo.subIdOf(context, noticeId)

        if (code != Activity.RESULT_OK || filePath == null) {
            MmsNotes.notes[noticeId] = MmsSender.explain(code, http)
            MessageNotifications.notifyIncoming(context, address, sub)
            return
        }
        val bytes = try {
            File(filePath).readBytes()
        } catch (e: Exception) {
            null
        }
        val message = if (bytes != null && bytes.isNotEmpty()) MmsCodec.parseRetrieveConf(bytes) else null
        if (message == null) {
            MmsNotes.notes[noticeId] = "The picture message arrived but could not be read."
            MessageNotifications.notifyIncoming(context, address, sub)
            return
        }

        val transaction = MmsRepo.transactionOf(context, noticeId)
        val thread = SmsRepo.threadIdFor(context, address)
        if (thread == null) {
            MmsNotes.notes[noticeId] = "Could not open the chat for this message."
            return
        }
        val blocked = MessagePrefs.blocked.contains(addrKey(address))
        val stored = MmsRepo.storeRetrieved(context, noticeId, thread, address, sub, message, blocked, transaction)
        MmsNotes.notes.remove(noticeId)
        if (stored == null) {
            MmsNotes.notes[noticeId] = "Could not save the picture message. Is Messages your default SMS app?"
            return
        }
        MmsDownloader.acknowledge(context, transaction, sub)
        if (!blocked) MessageNotifications.notifyIncoming(context, address, sub)
    }
}
