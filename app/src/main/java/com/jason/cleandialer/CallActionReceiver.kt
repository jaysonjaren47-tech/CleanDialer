package com.jason.cleandialer

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telecom.Call

/** Handles the Answer / Decline / Hang up buttons on the call notifications. */
class CallActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val call: Call = CallManager.primaryCall() ?: return
        val manager = context.getSystemService(NotificationManager::class.java)
        when (intent.action) {
            // Answering does not pull you out of the app you are in; the call pill / notification takes over.
            ACTION_ANSWER -> {
                CallManager.answer(call)
                manager.cancel(CallService.NOTIFICATION_ID)
            }
            ACTION_DECLINE -> {
                CallManager.decline(call)
                manager.cancel(CallService.NOTIFICATION_ID)
            }
            ACTION_HANGUP -> CallManager.end(call)
        }
    }

    companion object {
        const val ACTION_ANSWER = "com.jason.cleandialer.ANSWER"
        const val ACTION_DECLINE = "com.jason.cleandialer.DECLINE"
        const val ACTION_HANGUP = "com.jason.cleandialer.HANGUP"
    }
}
