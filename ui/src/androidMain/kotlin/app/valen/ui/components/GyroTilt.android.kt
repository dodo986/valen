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
        var lastEmitNs = 0L

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                // Cap gyro updates to ~30 Hz and smooth in-place so graphicsLayer parallax stays
                // fluid without hammering Compose snapshots or needing Compose-side animations.
                if (event.timestamp - lastEmitNs < 30_000_000L) return
                lastEmitNs = event.timestamp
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
                    basePitch += (pitch - basePitch) * 0.03f
                    baseRoll += (roll - baseRoll) * 0.03f
                }
                val dx = ((roll - baseRoll) / 0.35f).coerceIn(-1f, 1f)
                val dy = ((pitch - basePitch) / 0.35f).coerceIn(-1f, 1f)
                val nextX = state.xState.floatValue + (dx - state.xState.floatValue) * 0.25f
                val nextY = state.yState.floatValue + (dy - state.yState.floatValue) * 0.25f
                if (abs(nextX - state.xState.floatValue) > 0.008f) state.xState.floatValue = nextX
                if (abs(nextY - state.yState.floatValue) > 0.008f) state.yState.floatValue = nextY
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
