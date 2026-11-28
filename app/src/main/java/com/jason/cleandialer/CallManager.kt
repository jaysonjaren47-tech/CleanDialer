package com.jason.cleandialer

import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.VideoProfile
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

    private val _audio = MutableStateFlow<CallAudioState?>(null)
    val audio: StateFlow<CallAudioState?> = _audio.asStateFlow()

    var service: InCallService? = null

    private val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) = publish()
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

    fun onAudioStateChanged(state: CallAudioState?) {
        _audio.value = state
    }

    /** The call the user should be looking at: ringing first, then active, then anything else. */
    fun primaryCall(): Call? {
        val calls = _snapshot.value.calls
        return calls.firstOrNull { it.state == Call.STATE_RINGING }
            ?: calls.firstOrNull { it.state == Call.STATE_ACTIVE }
            ?: calls.firstOrNull { it.state == Call.STATE_DIALING || it.state == Call.STATE_CONNECTING }
            ?: calls.firstOrNull { it.state == Call.STATE_HOLDING }
            ?: calls.firstOrNull()
    }

    fun answer(call: Call) = call.answer(VideoProfile.STATE_AUDIO_ONLY)

    fun decline(call: Call) = call.reject(false, null)

    fun end(call: Call) {
        if (call.state == Call.STATE_RINGING) decline(call) else call.disconnect()
    }

    fun toggleHold(call: Call) {
        if (call.state == Call.STATE_HOLDING) call.unhold() else call.hold()
    }

    fun toggleMute() {
        val muted = _audio.value?.isMuted ?: false
        service?.setMuted(!muted)
    }

    fun toggleSpeaker() {
        val route = _audio.value?.route ?: CallAudioState.ROUTE_EARPIECE
        val next = if (route == CallAudioState.ROUTE_SPEAKER) {
            CallAudioState.ROUTE_EARPIECE
        } else {
            CallAudioState.ROUTE_SPEAKER
        }
        service?.setAudioRoute(next)
    }

    fun sendDigit(call: Call, digit: Char) {
        call.playDtmfTone(digit)
        call.stopDtmfTone()
    }
}
