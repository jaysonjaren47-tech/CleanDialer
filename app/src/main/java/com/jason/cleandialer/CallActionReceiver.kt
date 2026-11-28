package com.jason.cleandialer

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telecom.Call

/** Handles the Answer / Decline buttons on the incoming-call notification. */
class CallActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val call: Call = CallManager.primaryCall() ?: return
        when (intent.action) {
            ACTION_ANSWER -> {
                CallManager.answer(call)
                context.startActivity(CallService.callScreenIntent(context))
            }
            ACTION_DECLINE -> CallManager.decline(call)
        }
        context.getSystemService(NotificationManager::class.java).cancel(CallService.NOTIFICATION_ID)
    }

    companion object {
        const val ACTION_ANSWER = "com.jason.cleandialer.ANSWER"
        const val ACTION_DECLINE = "com.jason.cleandialer.DECLINE"
    }
}
