package com.jason.cleandialer

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SmsMessage
import android.telephony.SubscriptionManager

object SmsSender {

    const val ACTION_SENT = "com.jason.cleandialer.SMS_SENT"
    const val ACTION_DELIVERED = "com.jason.cleandialer.SMS_DELIVERED"

    /** The SIM that sends by default (the phone's "SMS" SIM setting), or -1 if unknown. */
    fun defaultSubId(): Int = try {
        SubscriptionManager.getDefaultSmsSubscriptionId()
    } catch (e: Exception) {
        -1
    }

    private fun smsManagerFor(context: Context, subId: Int): SmsManager {
        val id = if (subId >= 0) subId else defaultSubId()
        return if (Build.VERSION.SDK_INT >= 31) {
            val base = context.getSystemService(SmsManager::class.java)
            if (id >= 0) base.createForSubscriptionId(id) else base
        } else {
            @Suppress("DEPRECATION")
            val legacy = if (id >= 0) SmsManager.getSmsManagerForSubscriptionId(id) else SmsManager.getDefault()
            legacy
        }
    }

    private fun statusIntent(context: Context, action: String, uri: Uri?, part: Int, parts: Int): PendingIntent {
        val i = Intent(context, SmsStatusReceiver::class.java)
        i.action = action
        if (uri != null) i.data = uri
        i.putExtra("part", part)
        i.putExtra("parts", parts)
        return PendingIntent.getBroadcast(
            context, part, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Saves the text in the phone's message database and hands it to the radio.
     * Long texts are split into parts automatically. Returns false when sending could not even start.
     */
    fun send(context: Context, address: String, body: String, subId: Int): Boolean {
        val app = context.applicationContext
        val sub = if (subId >= 0) subId else defaultSubId()
        val uri = SmsRepo.insertOutgoing(app, address, body, sub)
        return try {
            val manager = smsManagerFor(app, sub)
            val parts = manager.divideMessage(body)
            if (parts.size <= 1) {
                manager.sendTextMessage(
                    address, null, body,
                    statusIntent(app, ACTION_SENT, uri, 0, 1),
                    statusIntent(app, ACTION_DELIVERED, uri, 0, 1),
                )
            } else {
                val sent = ArrayList<PendingIntent>()
                val delivered = ArrayList<PendingIntent>()
                for (i in parts.indices) {
                    sent.add(statusIntent(app, ACTION_SENT, uri, i, parts.size))
                    delivered.add(statusIntent(app, ACTION_DELIVERED, uri, i, parts.size))
                }
                manager.sendMultipartTextMessage(address, null, parts, sent, delivered)
            }
            true
        } catch (e: Exception) {
            if (uri != null) SmsRepo.updateOutgoing(app, uri, SmsType.FAILED)
            false
        }
    }

    /** Sends a failed text again: removes the failed copy and sends it as a new one. */
    fun retry(context: Context, failed: Sms): Boolean {
        SmsRepo.deleteMessage(context, failed.id)
        return send(context, failed.address, failed.body, failed.subId)
    }
}

/** Receives "sent" and "delivered" results from the phone's SMS service and updates the stored text. */
class SmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val uri = intent.data ?: return
        when (intent.action) {
            SmsSender.ACTION_SENT -> {
                if (resultCode == Activity.RESULT_OK) {
                    val part = intent.getIntExtra("part", 0)
                    val parts = intent.getIntExtra("parts", 1)
                    if (part >= parts - 1) SmsRepo.updateOutgoing(context, uri, SmsType.SENT)
                } else {
                    SmsRepo.updateOutgoing(context, uri, SmsType.FAILED)
                }
            }
            SmsSender.ACTION_DELIVERED -> {
                val pdu = intent.getByteArrayExtra("pdu")
                val format = intent.getStringExtra("format")
                val status = try {
                    SmsMessage.createFromPdu(pdu, format).status
                } catch (e: Exception) {
                    0
                }
                if (status == 0) SmsRepo.updateOutgoing(context, uri, SmsType.SENT, SmsStatus.COMPLETE)
                else if (status >= 64) SmsRepo.updateOutgoing(context, uri, SmsType.SENT, SmsStatus.FAILED)
            }
        }
    }
}
