/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.abs

@Composable
actual fun rememberGyroTilt(enabled: Boolean): GyroTiltState {
    val state = remember { GyroTiltState() }
    if (!enabled) return state
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(context, lifecycleOwner, enabled) {
        val mgr = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = mgr?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        if (mgr == null || sensor == null) {
            return@DisposableEffect onDispose {}
        }
        val rot = FloatArray(9)
        val ori = FloatArray(3)
        var basePitch = 0f
        var baseRoll = 0f
        var hasBase = false

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(rot, event.values)
                SensorManager.getOrientation(rot, ori)
                val pitch = ori[1]
                val roll = ori[2]
                if (!hasBase) {
                    basePitch = pitch
                    baseRoll = roll
                    hasBase = true
                } else {
                    // Gently auto-recenter baseline so held angles relax back to neutral.
                    basePitch += (pitch - basePitch) * 0.02f
                    baseRoll += (roll - baseRoll) * 0.02f
                }
                val dx = ((roll - baseRoll) / 0.35f).coerceIn(-1f, 1f)
                val dy = ((pitch - basePitch) / 0.35f).coerceIn(-1f, 1f)
                if (abs(dx - state.xState.floatValue) > 0.004f) state.xState.floatValue = dx
                if (abs(dy - state.yState.floatValue) > 0.004f) state.yState.floatValue = dy
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }

        fun register() {
            hasBase = false
            mgr.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        }

        fun unregister() {
            mgr.unregisterListener(listener)
            state.xState.floatValue = 0f
            state.yState.floatValue = 0f
        }

        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            register()
        }
        val observer = LifecycleEventObserver { _, ev ->
            when (ev) {
                Lifecycle.Event.ON_RESUME -> register()
                Lifecycle.Event.ON_PAUSE -> unregister()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            unregister()
        }
    }
    return state
}
