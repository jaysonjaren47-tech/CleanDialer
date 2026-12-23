package com.jason.cleandialer

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager

/** Turns the display off while the phone is at the ear, and brings up the call screen for when it comes back. */
class ProximityController(context: Context, private val showCallScreen: () -> Unit) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val lock = if (power.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
        power.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "cleandialer:proximity")
    } else null
    private var wasNear = false

    fun setEnabled(enabled: Boolean) {
        val l = lock ?: return
        if (enabled && !l.isHeld) {
            l.acquire()
            sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let {
                sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
        } else if (!enabled && l.isHeld) {
            sensors.unregisterListener(this)
            wasNear = false
            // Do not light the screen against the cheek: wait until the phone is moved away.
            l.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val near = event.values[0] < minOf(event.sensor.maximumRange, 5f)
        // Near: open the call screen behind the dark display. Near to far: make sure it is there.
        if (near || wasNear) showCallScreen()
        wasNear = near
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
