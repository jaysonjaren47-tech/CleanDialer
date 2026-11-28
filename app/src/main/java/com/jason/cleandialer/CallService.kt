package com.jason.cleandialer

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import androidx.core.app.NotificationCompat
import androidx.core.app.Person

/**
 * Android's telecom system binds to this service once the app is the default Phone app.
 * It receives every call (incoming and outgoing) and decides how to show it.
 */
class CallService : InCallService() {

    private lateinit var pill: IncomingPill

    /** Removes the pill as soon as the ringing call is answered, declined or hung up by the caller. */
    private val ringingWatcher = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            if (state != Call.STATE_RINGING) {
                pill.hide()
                getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppSettings.init(this)
        pill = IncomingPill(this)
        CallManager.service = this
        createChannel(this)
    }

    override fun onDestroy() {
        pill.hide()
        if (CallManager.service === this) CallManager.service = null
        super.onDestroy()
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        CallManager.addCall(call)

        if (call.state != Call.STATE_RINGING) {
            startActivity(callScreenIntent(this))
            return
        }

        call.registerCallback(ringingWatcher)
        val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val number = call.details.handle?.schemeSpecificPart.orEmpty()
        val info = ContactLookup.infoFor(this, number)
        val name = info.name ?: number.ifBlank { "Unknown" }

        when {
            // Phone is locked: the notification's full-screen intent opens the call screen over the lock screen.
            locked -> showIncomingNotification(call, name, fullScreen = true)

            // Unlocked + Banner: iPhone-style pill over whatever app is open (needs overlay permission).
            AppSettings.incomingStyle == IncomingStyle.Banner && IncomingPill.canShow(this) -> {
                pill.show(
                    name = name,
                    label = if (info.name != null) "Mobile" else "Phone",
                    photoUri = info.photoUri,
                    onAnswer = {
                        CallManager.answer(call)
                        startActivity(callScreenIntent(this))
                    },
                    onDecline = { CallManager.decline(call) },
                    onOpen = { startActivity(callScreenIntent(this)) },
                )
            }

            // Unlocked + Banner without overlay permission: normal heads-up call notification.
            AppSettings.incomingStyle == IncomingStyle.Banner -> showIncomingNotification(call, name, fullScreen = false)

            // Unlocked + Full Screen: go straight to the call screen.
            else -> {
                showIncomingNotification(call, name, fullScreen = true)
                startActivity(callScreenIntent(this))
            }
        }
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        call.unregisterCallback(ringingWatcher)
        CallManager.removeCall(call)
        pill.hide()
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    override fun onCallAudioStateChanged(audioState: CallAudioState?) {
        super.onCallAudioStateChanged(audioState)
        CallManager.onAudioStateChanged(audioState)
    }

    private fun showIncomingNotification(call: Call, name: String, fullScreen: Boolean) {
        val open = PendingIntent.getActivity(
            this, 0, callScreenIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val answer = actionIntent(this, CallActionReceiver.ACTION_ANSWER, 1)
        val decline = actionIntent(this, CallActionReceiver.ACTION_DECLINE, 2)

        val person = Person.Builder().setName(name).setImportant(true).build()
        val style = NotificationCompat.CallStyle.forIncomingCall(person, decline, answer)

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle(name)
            .setContentText("Incoming call")
            .setCategory(Notification.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setContentIntent(open)
            .setStyle(style)
        if (fullScreen) builder.setFullScreenIntent(open, true)

        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, builder.build())
    }

    companion object {
        const val CHANNEL_ID = "incoming_calls"
        const val NOTIFICATION_ID = 4242

        fun createChannel(context: Context) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Incoming calls", NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Shows incoming calls"
                setSound(null, null) // ringtone is played by the system telecom service
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        fun callScreenIntent(context: Context): Intent =
            Intent(context, InCallActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
            }

        private fun actionIntent(context: Context, action: String, code: Int): PendingIntent {
            val intent = Intent(context, CallActionReceiver::class.java).setAction(action)
            return PendingIntent.getBroadcast(
                context, code, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
