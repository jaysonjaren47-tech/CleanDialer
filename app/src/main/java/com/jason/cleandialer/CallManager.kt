package com.jason.cleandialer

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.OutcomeReceiver
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.CallEndpointException
import android.telecom.InCallService
import android.telecom.VideoProfile
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Snapshot of all live calls. A new snapshot is emitted on every call change so the UI recomposes. */
data class CallsSnapshot(val calls: List<Call>, val version: Long)

/**
 * Single place that holds the live calls handed to us by [CallService]
 * and exposes simple actions (answer, end, hold, mute, speaker, DTMF).
 */
object CallManager {

    private val _snapshot = MutableStateFlow(CallsSnapshot(emptyList(), 0L))
    val snapshot: StateFlow<CallsSnapshot> = _snapshot.asStateFlow()

    // Buttons read these two flows. They flip immediately when tapped and are then corrected
    // by whatever the system reports back, so the buttons always feel responsive.
    private val _speakerOn = MutableStateFlow(false)
    val speakerOn: StateFlow<Boolean> = _speakerOn.asStateFlow()

    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted.asStateFlow()

    private val _route = MutableStateFlow(CallAudioState.ROUTE_EARPIECE)
    val route: StateFlow<Int> = _route.asStateFlow()

    @Suppress("DEPRECATION")
    fun bluetoothAvailable() =
        ((service?.callAudioState?.supportedRouteMask ?: 0) and CallAudioState.ROUTE_BLUETOOTH) != 0

    @Suppress("DEPRECATION")
    fun setRoute(route: Int) { service?.setAudioRoute(route) }

    /** For the pill: phone -> speaker -> Bluetooth, or plain speaker on/off without Bluetooth. */
    fun cycleAudio() {
        if (!bluetoothAvailable()) toggleSpeaker() else setRoute(
            when (_route.value) {
                CallAudioState.ROUTE_SPEAKER -> CallAudioState.ROUTE_BLUETOOTH
                CallAudioState.ROUTE_BLUETOOTH -> CallAudioState.ROUTE_WIRED_OR_EARPIECE
                else -> CallAudioState.ROUTE_SPEAKER
            }
        )
    }

    fun merge(active: Call, held: Call) {
        if (held in active.conferenceableCalls) active.conference(held) else active.mergeConference()
    }

    /** True while call audio is on the earpiece (not speaker, Bluetooth or a wired headset). */
    private val _earpiece = MutableStateFlow(true)
    val earpiece: StateFlow<Boolean> = _earpiece.asStateFlow()

    /** True while the full call screen is on the display. The floating call pill shows when it is not. */
    private val _screenVisible = MutableStateFlow(false)
    val screenVisible: StateFlow<Boolean> = _screenVisible.asStateFlow()

    fun setScreenVisible(visible: Boolean) {
        _screenVisible.value = visible
    }

    var service: InCallService? = null

    // Android 14+ reports audio devices as "endpoints" (earpiece, speaker, bluetooth, wired headset).
    private var endpoints: List<CallEndpoint> = emptyList()

    private val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) = publish()
        override fun onParentChanged(call: Call, parent: Call?) = publish()
        override fun onDetailsChanged(call: Call, details: Call.Details) = publish()
    }

    private fun publish() {
        val current = _snapshot.value
        _snapshot.value = CallsSnapshot(current.calls, current.version + 1)
    }

    fun addCall(call: Call) {
        call.registerCallback(callback)
        val current = _snapshot.value
        _snapshot.value = CallsSnapshot(current.calls + call, current.version + 1)
    }

    fun removeCall(call: Call) {
        call.unregisterCallback(callback)
        val current = _snapshot.value
        _snapshot.value = CallsSnapshot(current.calls - call, current.version + 1)
    }

    // ---- audio state coming back from the system ------------------------------------------------

    /** Older audio callback (all Android versions). */
    fun onAudioStateChanged(state: CallAudioState?) {
        if (state == null) return
        _speakerOn.value = state.route == CallAudioState.ROUTE_SPEAKER
        _muted.value = state.isMuted
        _route.value = state.route
        _earpiece.value = state.route == CallAudioState.ROUTE_EARPIECE
    }

    /** Android 14+: the active audio device changed. */
    fun onEndpointChanged(endpoint: CallEndpoint) {
        _speakerOn.value = endpoint.endpointType == CallEndpoint.TYPE_SPEAKER
        _earpiece.value = endpoint.endpointType == CallEndpoint.TYPE_EARPIECE
    }

    /** Android 14+: the list of audio devices changed. */
    fun onEndpointsAvailable(list: List<CallEndpoint>) {
        endpoints = list
    }

    fun onMuteChanged(muted: Boolean) {
        _muted.value = muted
    }

    // ---- picking calls --------------------------------------------------------------------------

    /** The call the user should be looking at: ringing first, then active, then anything else. */
    fun primaryCall(): Call? {
        val calls = _snapshot.value.calls.filter { it.parent == null }
        return calls.firstOrNull { it.state == Call.STATE_RINGING }
            ?: calls.firstOrNull { it.state == Call.STATE_ACTIVE }
            ?: calls.firstOrNull { it.state == Call.STATE_DIALING || it.state == Call.STATE_CONNECTING }
            ?: calls.firstOrNull { it.state == Call.STATE_HOLDING }
            ?: calls.firstOrNull()
    }

    /** A call that is connected, being dialed or on hold (not ringing, not choosing a SIM, not ended). */
    fun ongoingCall(): Call? = _snapshot.value.calls.filter { it.parent == null }.firstOrNull {
        it.state == Call.STATE_ACTIVE ||
            it.state == Call.STATE_DIALING ||
            it.state == Call.STATE_CONNECTING ||
            it.state == Call.STATE_HOLDING ||
            it.state == Call.STATE_PULLING_CALL
    }

    // ---- actions --------------------------------------------------------------------------------

    fun answer(call: Call) = call.answer(VideoProfile.STATE_AUDIO_ONLY)

    fun decline(call: Call) = call.reject(false, null)

    fun end(call: Call) {
        if (call.state == Call.STATE_RINGING) decline(call) else call.disconnect()
    }

    fun toggleHold(call: Call) {
        if (call.state == Call.STATE_HOLDING) call.unhold() else call.hold()
    }

    fun toggleMute() {
        val svc = service ?: return
        val wantMuted = !_muted.value
        _muted.value = wantMuted
        svc.setMuted(wantMuted)
    }

    /** What the system says right now, falling back to the last known value. */
    @Suppress("DEPRECATION")
    private fun speakerNow(svc: InCallService): Boolean {
        val state = try { svc.callAudioState } catch (e: Exception) { null }
        return if (state != null) state.route == CallAudioState.ROUTE_SPEAKER else _speakerOn.value
    }

    /** Re-reads the real audio route a moment after a change, so a button can never stay out of step. */
    private fun resyncSoon(svc: InCallService) {
        Handler(Looper.getMainLooper()).postDelayed({
            if (service === svc) _speakerOn.value = speakerNow(svc)
        }, 700)
    }

    fun toggleSpeaker() {
        val svc = service ?: return
        // Decide from the real route (not from a remembered flag) so every button, here or in the pill, agrees.
        val wantSpeaker = !speakerNow(svc)
        _speakerOn.value = wantSpeaker
        resyncSoon(svc)

        if (Build.VERSION.SDK_INT >= 34 && endpoints.isNotEmpty()) {
            val target = if (wantSpeaker) {
                endpoints.firstOrNull { it.endpointType == CallEndpoint.TYPE_SPEAKER }
            } else {
                // Speaker off: prefer a Bluetooth or wired headset if one is connected, otherwise the earpiece.
                endpoints.firstOrNull { it.endpointType == CallEndpoint.TYPE_BLUETOOTH }
                    ?: endpoints.firstOrNull { it.endpointType == CallEndpoint.TYPE_WIRED_HEADSET }
                    ?: endpoints.firstOrNull { it.endpointType == CallEndpoint.TYPE_EARPIECE }
            }
            if (target != null) {
                svc.requestCallEndpointChange(
                    target,
                    ContextCompat.getMainExecutor(svc),
                    object : OutcomeReceiver<Void, CallEndpointException> {
                        override fun onResult(result: Void?) {}
                        override fun onError(error: CallEndpointException) {
                            legacyRoute(svc, wantSpeaker)
                        }
                    },
                )
                return
            }
        }
        legacyRoute(svc, wantSpeaker)
    }

    @Suppress("DEPRECATION")
    private fun legacyRoute(svc: InCallService, wantSpeaker: Boolean) {
        svc.setAudioRoute(
            if (wantSpeaker) CallAudioState.ROUTE_SPEAKER else CallAudioState.ROUTE_WIRED_OR_EARPIECE
        )
    }

    fun sendDigit(call: Call, digit: Char) {
        call.playDtmfTone(digit)
        call.stopDtmfTone()
    }
}
