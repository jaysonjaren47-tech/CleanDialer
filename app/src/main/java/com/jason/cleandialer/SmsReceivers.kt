package com.jason.cleandialer

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.provider.Telephony
import android.widget.Toast
import androidx.core.app.RemoteInput

/** Stores a received text and shows its notification. */
object IncomingSms {
    fun handle(context: Context, address: String, body: String, dateSent: Long, subId: Int) {
        MessagePrefs.init(context)
        val blocked = MessagePrefs.blocked.contains(addrKey(address))
        SmsRepo.insertIncoming(context, address, body, dateSent, subId, alreadyRead = blocked)
        if (!blocked) MessageNotifications.notifyIncoming(context, address, subId)
    }
}

/** Android delivers every received text here while this app is the default SMS app. */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "android.provider.Telephony.SMS_DELIVER") return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return
        val subId = intent.getIntExtra("subscription", intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1))
        val address = messages[0].displayOriginatingAddress ?: messages[0].originatingAddress ?: "Unknown"
        val body = messages.joinToString("") { it.displayMessageBody ?: "" }
        val sentAt = messages[0].timestampMillis
        val app = context.applicationContext
        val pending = goAsync()
        Thread {
            try {
                IncomingSms.handle(app, address, body, sentAt, subId)
            } catch (e: Exception) {
                // never crash the receiver
            } finally {
                pending.finish()
            }
        }.start()
    }
}

/**
 * Picture messages (MMS). The phone tells us a picture message is waiting at the carrier; we save a
 * "waiting" notice and download it through the phone's messaging service.
 */
class MmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val data = intent.getByteArrayExtra("data") ?: return
        val subId = intent.getIntExtra("subscription", intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1))
        val app = context.applicationContext
        val pending = goAsync()
        Thread {
            try {
                IncomingMms.handle(app, data, subId)
            } catch (e: Exception) {
                // never crash the receiver
            } finally {
                pending.finish()
            }
        }.start()
    }
}

/** "Reply with message" from the incoming call screen. */
class RespondViaMessageService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val number = intent?.data?.schemeSpecificPart?.substringBefore('?')
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)
        if (!number.isNullOrBlank() && !text.isNullOrBlank()) {
            val app = applicationContext
            Thread {
                try {
                    MessagePrefs.init(app)
                    SmsSender.send(app, number, text, -1)
                } finally {
                    stopSelf(startId)
                }
            }.start()
        } else {
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }
}

/** Buttons on the message notification: Reply, Mark as read and Copy code. */
class MessageActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val address = intent.getStringExtra(MsgExtra.ADDRESS) ?: return
        val threadId = intent.getLongExtra(MsgExtra.THREAD_ID, -1L)
        val subId = intent.getIntExtra(MsgExtra.SUB_ID, -1)
        val app = context.applicationContext

        when (intent.action) {
            MessageNotifications.ACTION_REPLY -> {
                val text = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(MessageNotifications.KEY_REPLY)?.toString()?.trim()
                if (!text.isNullOrEmpty()) {
                    val pending = goAsync()
                    Thread {
                        try {
                            MessagePrefs.init(app)
                            SmsSender.send(app, address, text, subId)
                            if (threadId >= 0) SmsRepo.markThreadRead(app, threadId)
                        } catch (e: Exception) {
                            // ignore
                        } finally {
                            MessageNotifications.cancel(app, address)
                            pending.finish()
                        }
                    }.start()
                } else {
                    MessageNotifications.cancel(app, address)
                }
            }
            MessageNotifications.ACTION_READ -> {
                if (threadId >= 0) SmsRepo.markThreadRead(app, threadId)
                MessageNotifications.cancel(app, address)
            }
            MessageNotifications.ACTION_COPY -> {
                val code = intent.getStringExtra(MsgExtra.CODE)
                if (!code.isNullOrBlank()) {
                    val clipboard = app.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText("code", code))
                    Toast.makeText(app, "Code copied", Toast.LENGTH_SHORT).show()
                }
                if (threadId >= 0) SmsRepo.markThreadRead(app, threadId)
                MessageNotifications.cancel(app, address)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Scheduled sending
// ---------------------------------------------------------------------------------------------

object Scheduler {
    const val ACTION = "com.jason.cleandialer.SEND_SCHEDULED"
    const val EXTRA_ID = "scheduled_id"

    private fun pendingFor(context: Context, id: Long): PendingIntent {
        val i = Intent(context, ScheduledSendReceiver::class.java)
        i.action = ACTION
        i.data = Uri.parse("scheduled://$id")
        i.putExtra(EXTRA_ID, id)
        return PendingIntent.getBroadcast(
            context, (id % 1_000_000L).toInt(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun schedule(context: Context, item: ScheduledSms) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.time, pendingFor(context, item.id))
    }

    fun cancel(context: Context, id: Long) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        alarms.cancel(pendingFor(context, id))
    }
}

/** Fires at the chosen time and sends the saved text. */
class ScheduledSendReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(Scheduler.EXTRA_ID, -1L)
        if (id < 0) return
        val app = context.applicationContext
        MessagePrefs.init(app)
        val item = MessagePrefs.removeScheduled(id) ?: return
        val pending = goAsync()
        Thread {
            try {
                SmsSender.send(app, item.address, item.body, item.subId)
            } finally {
                pending.finish()
            }
        }.start()
    }
}

/** After a restart the phone forgets alarms, so scheduled texts are set up again. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext
        MessagePrefs.init(app)
        val now = System.currentTimeMillis()
        val due = ArrayList<ScheduledSms>()
        for (item in MessagePrefs.scheduled) {
            if (item.time <= now + 2000) {
                due.add(item)
            } else {
                Scheduler.schedule(app, item)
            }
        }
        if (due.isEmpty()) return
        val pending = goAsync()
        Thread {
            try {
                for (item in due) {
                    MessagePrefs.removeScheduled(item.id)
                    SmsSender.send(app, item.address, item.body, item.subId)
                }
            } finally {
                pending.finish()
            }
        }.start()
    }
}
