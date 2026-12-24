package com.jason.cleandialer

import kotlinx.coroutines.flow.distinctUntilChanged
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.InCallService
import android.telecom.TelecomManager
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Android's telecom system binds to this service once the app is the default Phone app.
 * It receives every call (incoming and outgoing) and decides how to show it:
 *
 *  - Incoming, phone in use  -> animated pill at the top (or a heads-up notification if the overlay is not allowed)
 *  - Incoming, locked / asleep -> full call screen with slide-to-answer, so a pocket cannot answer by accident
 *  - Call in progress while you are in another app -> the green call pill, tap to expand
 */
class CallService : InCallService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var incomingPill: IncomingPill
    private lateinit var ongoingPill: OngoingPill

    private var ringer: Ringer? = null
    private lateinit var proximity: ProximityController

    /** Removes the incoming pill as soon as the ringing call is answered, declined or hung up by the caller. */
    private val ringingWatcher = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            if (state != Call.STATE_RINGING) {
                incomingPill.hide()
                getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppSettings.init(this)
        incomingPill = IncomingPill(this)
        ongoingPill = OngoingPill(this, scope)
        CallManager.service = this
        createChannels(this)

        ringer = Ringer(this)
        scope.launch {
            CallManager.snapshot.collect { snap ->
                val incoming = snap.calls.firstOrNull { it.state == Call.STATE_RINGING }
                ringer?.update(incoming?.let { it.details.handle?.schemeSpecificPart.orEmpty() })
                val ongoing = CallManager.ongoingCall()
                if (ongoing == null) CallAudio.stop()
                else if (ongoing.state == Call.STATE_ACTIVE) CallAudio.start(applicationContext)
            }
        }

        proximity = ProximityController(this) {
            if (!CallManager.screenVisible.value) startActivity(callScreenIntent(this, false))
        }
        scope.launch {
            combine(CallManager.snapshot, CallManager.speakerOn, CallManager.earpiece) { _, speaker, earpiece ->
                val call = CallManager.ongoingCall()
                call != null && earpiece && !speaker &&
                    !isServiceCode(call.details.handle?.schemeSpecificPart.orEmpty())
            }.distinctUntilChanged().collect { proximity.setEnabled(it) }
        }

        // Whenever calls change, or the call screen comes or goes, refresh the call-in-progress pill + notification.
        scope.launch {
            combine(CallManager.snapshot, CallManager.screenVisible) { _, visible -> visible }
                .collect { visible -> refreshOngoing(visible) }
        }
    }

    override fun onDestroy() {
        incomingPill.hide()
        ongoingPill.hide()
        proximity.setEnabled(false)
        ringer?.update(null)
        CallAudio.stop()
        scope.cancel()
        if (CallManager.service === this) CallManager.service = null
        super.onDestroy()
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        CallManager.addCall(call)
        @Suppress("DEPRECATION")
        CallManager.onAudioStateChanged(callAudioState)

        val number = call.details.handle?.schemeSpecificPart.orEmpty()

        if (call.state != Call.STATE_RINGING) {
            // Outgoing call. USSD / service codes (*123#) get the system's own result dialog, so no call screen.
            if (!isServiceCode(number)) startActivity(callScreenIntent(this, false))
            return
        }

        call.registerCallback(ringingWatcher)
        val info = ContactLookup.infoFor(this, number)
        val name = if (call.details.hasProperty(Call.Details.PROPERTY_CONFERENCE)) "Conference" else info.name ?: "Unknown number"

        val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val screenOn = getSystemService(PowerManager::class.java).isInteractive
        val inUse = screenOn && !locked
        // Phone asleep or locked (for example in a pocket): use the slider so it cannot be answered by accident.
        val slide = !inUse

        when {
            inUse && AppSettings.incomingStyle == IncomingStyle.Banner && IncomingPill.canShow(this) -> {
                incomingPill.show(
                    name = name,
                    label = if (info.name != null) "Mobile" else number,
                    photoUri = info.photoUri,
                    // Answering from the pill keeps you in whatever app you were using. The green call pill takes over.
                    onAnswer = { CallManager.answer(call) },
                    onDecline = { CallManager.decline(call) },
                    onOpen = { startActivity(callScreenIntent(this, false)) },
                    onSwipedAway = {
                        // Put away: stop the ringing, keep a notification so you can still pick up.
                        try {
                            getSystemService(TelecomManager::class.java).silenceRinger()
                        } catch (e: Exception) {
                            // not allowed on this device: it just keeps ringing
                        }
                        if (call.state == Call.STATE_RINGING) showIncomingNotification(name, fullScreen = false, slide = false)
                    },
                )
            }

            // Unlocked, banner chosen, but "Display over other apps" is not allowed yet: heads-up notification.
            inUse && AppSettings.incomingStyle == IncomingStyle.Banner ->
                showIncomingNotification(name, fullScreen = false, slide = false)

            // Locked, asleep, or the user chose Full Screen: open the full call screen.
            else -> {
                showIncomingNotification(name, fullScreen = true, slide = slide)
                startActivity(callScreenIntent(this, slide))
            }
        }
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        call.unregisterCallback(ringingWatcher)
        CallManager.removeCall(call)
        val started = call.details.connectTimeMillis
        if (started > 0 && CallManager.snapshot.value.calls.isEmpty()) {
            val number = call.details.handle?.schemeSpecificPart.orEmpty()
            startActivity(
                android.content.Intent(this, AfterCallActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("number", number)
                    .putExtra("name", ContactLookup.infoFor(this, number).name ?: "Unknown number")
                    .putExtra("length", formatDuration((System.currentTimeMillis() - started) / 1000))
            )
        }
        incomingPill.hide()
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    // ---- audio device callbacks -------------------------------------------------------------------

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onCallAudioStateChanged(audioState: CallAudioState?) {
        super.onCallAudioStateChanged(audioState)
        CallManager.onAudioStateChanged(audioState)
    }

    override fun onCallEndpointChanged(callEndpoint: CallEndpoint) {
        super.onCallEndpointChanged(callEndpoint)
        CallManager.onEndpointChanged(callEndpoint)
    }

    override fun onAvailableCallEndpointsChanged(availableEndpoints: List<CallEndpoint>) {
        super.onAvailableCallEndpointsChanged(availableEndpoints)
        CallManager.onEndpointsAvailable(availableEndpoints)
    }

    override fun onMuteStateChanged(isMuted: Boolean) {
        super.onMuteStateChanged(isMuted)
        CallManager.onMuteChanged(isMuted)
    }

    // ---- call in progress: pill + notification ----------------------------------------------------

    private fun refreshOngoing(screenVisible: Boolean) {
        val call = CallManager.ongoingCall()
        val manager = getSystemService(NotificationManager::class.java)
        if (call == null) {
            ongoingPill.hide()
            manager.cancel(ONGOING_NOTIFICATION_ID)
            return
        }

        val number = call.details.handle?.schemeSpecificPart.orEmpty()
        // USSD codes never show a call UI.
        if (isServiceCode(number)) return
        val info = ContactLookup.infoFor(this, number)
        val name = if (call.details.hasProperty(Call.Details.PROPERTY_CONFERENCE)) "Conference" else info.name ?: "Unknown number"

        postOngoingNotification(call, name)

        if (!screenVisible && IncomingPill.canShow(this)) {
            ongoingPill.show(call, name, info.photoUri) {
                ongoingPill.hide()
                startActivity(callScreenIntent(this, false))
            }
        } else {
            ongoingPill.hide()
        }
    }

    private fun postOngoingNotification(call: Call, name: String) {
        val open = PendingIntent.getActivity(
            this, 5, callScreenIntent(this, false),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val hangUp = actionIntent(this, CallActionReceiver.ACTION_HANGUP, 3)
        val active = call.state == Call.STATE_ACTIVE
        val connected = call.details.connectTimeMillis

        val notification = NotificationCompat.Builder(this, ONGOING_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle(name)
            .setContentText(if (active) "Call in progress" else "Calling…")
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setUsesChronometer(active && connected > 0)
            .setWhen(if (connected > 0) connected else System.currentTimeMillis())
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Hang up", hangUp)
            .build()
        getSystemService(NotificationManager::class.java).notify(ONGOING_NOTIFICATION_ID, notification)
    }

    // ---- incoming call notification ---------------------------------------------------------------

    private fun showIncomingNotification(name: String, fullScreen: Boolean, slide: Boolean) {
        val open = PendingIntent.getActivity(
            this, 0, callScreenIntent(this, slide),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val answer = actionIntent(this, CallActionReceiver.ACTION_ANSWER, 1)
        val decline = actionIntent(this, CallActionReceiver.ACTION_DECLINE, 2)

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle(name)
            .setContentText("Incoming call")
            .setCategory(Notification.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setContentIntent(open)

        if (fullScreen) {
            // Android only accepts the call-style layout together with a full-screen intent.
            val person = Person.Builder().setName(name).setImportant(true).build()
            builder
                .setStyle(NotificationCompat.CallStyle.forIncomingCall(person, decline, answer))
                .setFullScreenIntent(open, true)
        } else {
            builder
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Decline", decline)
                .addAction(android.R.drawable.sym_action_call, "Answer", answer)
        }

        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, builder.build())
    }

    companion object {
        const val CHANNEL_ID = "incoming_calls"
        const val ONGOING_CHANNEL_ID = "ongoing_calls"
        const val NOTIFICATION_ID = 4242
        const val ONGOING_NOTIFICATION_ID = 4243

        fun createChannels(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Shows incoming calls"
                    setSound(null, null) // ringtone is played by the system telecom service
                }
            )
            manager.createNotificationChannel(
                NotificationChannel(ONGOING_CHANNEL_ID, "Calls in progress", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shows the call you are on"
                    setSound(null, null)
                }
            )
        }

        /** Used by older code paths that only create the incoming channel. */
        fun createChannel(context: Context) = createChannels(context)

        fun callScreenIntent(context: Context, slide: Boolean = false): Intent =
            Intent(context, InCallActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
                putExtra(InCallActivity.EXTRA_SLIDE, slide)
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
