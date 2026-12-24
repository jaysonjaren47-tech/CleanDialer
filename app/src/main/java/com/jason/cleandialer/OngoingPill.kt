package com.jason.cleandialer

import android.telecom.CallAudioState
import kotlinx.coroutines.flow.combine
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.telecom.Call
import android.transition.TransitionManager
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The "call in progress" pill. Shown over other apps while a call is going on and the full call screen is not
 * in front. Compact: green phone, timer and a moving sound wave. Tap it to expand into Speaker, Mute, Phone
 * (back to the full call screen) and End. Tap the top row again to shrink it.
 */
class OngoingPill(private val context: Context, private val scope: CoroutineScope) {

    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var view: View? = null
    private var shownCall: Call? = null
    private val jobs = mutableListOf<Job>()
    private var expanded = false
    private var windowParams: WindowManager.LayoutParams? = null

    val isShowing get() = view != null

    fun show(call: Call, name: String, photoUri: String?, onOpenCallScreen: () -> Unit) {
        if (!IncomingPill.canShow(context)) return
        if (view != null && shownCall === call) return
        hide()

        val root = LayoutInflater.from(context).inflate(R.layout.ongoing_pill, null)
        val density = context.resources.displayMetrics.density
        shownCall = call
        expanded = false

        // Sit level with the status bar, in the middle, like the iPhone's island.
        val statusId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusHeight = if (statusId > 0) context.resources.getDimensionPixelSize(statusId) else (24 * density).toInt()

        val body = root.findViewById<ViewGroup>(R.id.ongoing_body)
        val compact = root.findViewById<View>(R.id.ongoing_compact)
        val expandedGroup = root.findViewById<View>(R.id.ongoing_expanded)
        val timer = root.findViewById<TextView>(R.id.ongoing_timer)
        val icon = root.findViewById<ImageView>(R.id.ongoing_icon)
        val wave = root.findViewById<WaveView>(R.id.ongoing_wave)
        val nameView = root.findViewById<TextView>(R.id.ongoing_name)
        val statusView = root.findViewById<TextView>(R.id.ongoing_status)
        val speaker = root.findViewById<ImageView>(R.id.ob_speaker)
        val mute = root.findViewById<ImageView>(R.id.ob_mute)

        icon.setColorFilter(0xFF34C759.toInt(), PorterDuff.Mode.SRC_IN)
        nameView.text = name
        root.findViewById<ImageView>(R.id.ongoing_avatar)
            .setImageBitmap(circleAvatarBitmap(context, name, photoUri, (48 * density).toInt()))

        // Tap the top row to expand or shrink.
        // The window has an exact width (small when folded, wider when open) so no phone can stretch it
        // across the whole screen.
        val compactWidth = (158 * density).toInt()
        val expandedWidth = minOf((320 * density).toInt(), context.resources.displayMetrics.widthPixels - (24 * density).toInt())
        wave.bars = 9
        val toggle = View.OnClickListener {
            expanded = !expanded
            TransitionManager.beginDelayedTransition(body)
            expandedGroup.visibility = if (expanded) View.VISIBLE else View.GONE
            val p = windowParams
            val v = view
            if (p != null && v != null) {
                p.width = if (expanded) expandedWidth else compactWidth
                try { windowManager.updateViewLayout(v, p) } catch (e: Exception) { /* window gone */ }
            }
        }
        compact.setOnClickListener(toggle)
        root.findViewById<View>(R.id.ongoing_header).setOnClickListener { onOpenCallScreen() }

        val speakerIcon = speaker.drawable
        speaker.setOnClickListener {
            CallManager.cycleAudio()
        }
        mute.setOnClickListener {
            CallManager.toggleMute()
            styleToggle(mute, CallManager.muted.value)
        }
        root.findViewById<View>(R.id.ob_open).setOnClickListener { onOpenCallScreen() }
        root.findViewById<View>(R.id.ob_end).setOnClickListener { CallManager.end(call) }

        val params = WindowManager.LayoutParams(
            compactWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = maxOf(0, statusHeight / 2 - (12 * density).toInt())
        }
        windowParams = params

        try {
            windowManager.addView(root, params)
            view = root
            root.alpha = 0f
            root.post {
                root.translationY = -(root.height + 40 * density)
                root.alpha = 1f
                root.animate().translationY(0f).setDuration(320).setInterpolator(DecelerateInterpolator()).start()
            }
        } catch (e: Exception) {
            view = null
            shownCall = null
            return
        }

        // Keep the timer, status line and toggle buttons up to date while the pill is on screen.
        jobs += scope.launch {
            while (isActive) {
                val connected = call.details.connectTimeMillis
                val secs = if (connected > 0) ((System.currentTimeMillis() - connected) / 1000).coerceAtLeast(0) else 0
                when (call.state) {
                    Call.STATE_ACTIVE -> {
                        timer.text = formatDuration(secs)
                        val who = if (name == "Unknown number") call.details.handle?.schemeSpecificPart.orEmpty() else "Connected"
                        statusView.text = "$who  ·  ${formatDuration(secs)}"
                        wave.animating = true
                    }
                    Call.STATE_HOLDING -> {
                        timer.text = "On hold"
                        statusView.text = "On hold"
                        wave.animating = false
                    }
                    else -> {
                        timer.text = "Calling…"
                        statusView.text = "Calling…"
                        wave.animating = false
                    }
                }
                delay(500)
            }
        }
        jobs += scope.launch {
            combine(CallManager.route, CallManager.speakerOn) { route, on -> route to on }.collect { (route, on) ->
                val bluetooth = route == CallAudioState.ROUTE_BLUETOOTH
                if (bluetooth) speaker.setImageResource(R.drawable.ic_bluetooth_white) else speaker.setImageDrawable(speakerIcon)
                styleToggle(speaker, on || bluetooth)
            }
        }
        jobs += scope.launch {
            CallManager.muted.collect { on ->
                mute.setImageResource(if (on) R.drawable.ic_mic_off_white else R.drawable.ic_mic_white)
                styleToggle(mute, on)
            }
        }
    }

    /** White circle with a dark icon when switched on, glass circle with a white icon when off. */
    private fun styleToggle(button: ImageView, on: Boolean) {
        button.isSelected = on
        if (on) button.setColorFilter(0xFF111111.toInt(), PorterDuff.Mode.SRC_IN) else button.clearColorFilter()
    }

    fun hide() {
        jobs.forEach { it.cancel() }
        jobs.clear()
        shownCall = null
        windowParams = null
        val v = view ?: return
        view = null
        try {
            v.animate().cancel()
            windowManager.removeView(v)
        } catch (e: Exception) {
            // already removed
        }
    }
}
