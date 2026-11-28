package com.jason.cleandialer

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput

/** Intent extra names shared by the Messages screen, notifications and receivers. */
object MsgExtra {
    const val ADDRESS = "msg_address"
    const val THREAD_ID = "msg_thread_id"
    const val SUB_ID = "msg_sub_id"
    const val CODE = "msg_code"
}

/** Remembers which chat is on screen so a new text in that chat does not make a notification. */
object ActiveChat {
    @Volatile var visible = false
    @Volatile var key: String? = null

    fun isOpen(chatKey: String) = visible && key == chatKey
}

object MessageNotifications {

    const val CHANNEL_MESSAGES = "sms_messages"
    const val CHANNEL_PROMO = "sms_promotions"
    const val KEY_REPLY = "key_text_reply"
    const val ACTION_REPLY = "com.jason.cleandialer.SMS_REPLY"
    const val ACTION_READ = "com.jason.cleandialer.SMS_MARK_READ"
    const val ACTION_COPY = "com.jason.cleandialer.SMS_COPY_CODE"

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_MESSAGES, "Messages", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                setShowBadge(true)
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_PROMO, "Promotions", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            }
        )
    }

    fun notifId(address: String): Int = 7000 + (addrKey(address).hashCode() and 0xFFFFF)

    fun cancel(context: Context, address: String) {
        try {
            NotificationManagerCompat.from(context).cancel(notifId(address))
        } catch (e: Exception) {
            // ignore
        }
    }

    private fun broadcast(context: Context, action: String, address: String, threadId: Long, subId: Int, code: String?, mutable: Boolean): PendingIntent {
        val i = Intent(context, MessageActionReceiver::class.java)
        i.action = action
        i.putExtra(MsgExtra.ADDRESS, address)
        i.putExtra(MsgExtra.THREAD_ID, threadId)
        i.putExtra(MsgExtra.SUB_ID, subId)
        if (code != null) i.putExtra(MsgExtra.CODE, code)
        // Reply needs a mutable PendingIntent so Android can add the typed text to it.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)
        val request = notifId(address) * 3 + (if (action == ACTION_REPLY) 0 else if (action == ACTION_READ) 1 else 2)
        return PendingIntent.getBroadcast(context, request, i, flags)
    }

    /** Shows (or updates) the notification for a chat with unread texts. */
    fun notifyIncoming(context: Context, address: String, subId: Int) {
        MessagePrefs.init(context)
        val key = addrKey(address)
        if (MessagePrefs.muted.contains(key)) return
        val threadId = SmsRepo.threadIdFor(context, address) ?: return
        if (ActiveChat.isOpen(key)) {
            SmsRepo.markThreadRead(context, threadId)
            return
        }
        val unread = SmsRepo.unreadOf(context, threadId)
        if (unread.isEmpty()) return

        val info = ContactLookup.infoFor(context, address)
        val name = info.name ?: address
        val latest = unread.last()
        val promo = isPromoChat(address, unread.map { it.body }, info.name != null)
        val code = extractOtp(latest.body)
        val id = notifId(address)

        createChannels(context)

        val me = Person.Builder().setName("Me").build()
        val sender = Person.Builder().setName(name).build()
        val style = NotificationCompat.MessagingStyle(me)
        for (m in unread) style.addMessage(m.body, m.date, sender)

        val openIntent = Intent(context, MessagesActivity::class.java)
        openIntent.putExtra(MsgExtra.ADDRESS, address)
        openIntent.putExtra(MsgExtra.THREAD_ID, threadId)
        openIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        val openPi = PendingIntent.getActivity(
            context, id, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val remoteInput = RemoteInput.Builder(KEY_REPLY).setLabel("Reply").build()
        val replyAction = NotificationCompat.Action.Builder(
            R.drawable.ic_notif_message, "Reply",
            broadcast(context, ACTION_REPLY, address, threadId, latest.subId.takeIf { it >= 0 } ?: subId, null, true),
        )
            .addRemoteInput(remoteInput)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .build()

        val readAction = NotificationCompat.Action.Builder(
            R.drawable.ic_notif_message, "Mark as read",
            broadcast(context, ACTION_READ, address, threadId, subId, null, false),
        )
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()

        val builder = NotificationCompat.Builder(context, if (promo) CHANNEL_PROMO else CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notif_message)
            .setStyle(style)
            .setContentTitle(name)
            .setContentText(latest.body)
            .setContentIntent(openPi)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(if (promo) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setWhen(latest.date)
            .setShowWhen(true)
            .addAction(replyAction)
            .addAction(readAction)

        if (code != null) {
            builder.addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_notif_message, "Copy code $code",
                    broadcast(context, ACTION_COPY, address, threadId, subId, code, false),
                ).setShowsUserInterface(false).build()
            )
        }

        try {
            builder.setLargeIcon(circleAvatarBitmap(context, name, info.photoUri, 128))
        } catch (e: Exception) {
            // The notification works without a picture.
        }

        try {
            NotificationManagerCompat.from(context).notify(id, builder.build())
        } catch (e: SecurityException) {
            // Notification permission not granted yet.
        }
    }

    /** A notification for a picture message this version cannot open yet. */
    fun notifyPictureMessage(context: Context) {
        createChannels(context)
        val openIntent = Intent(context, MessagesActivity::class.java)
        val pi = PendingIntent.getActivity(context, 6999, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notif_message)
            .setContentTitle("Picture message received")
            .setContentText("This version of Messages cannot open picture messages (MMS) yet.")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(6999, n)
        } catch (e: SecurityException) {
            // ignore
        }
    }
}
