/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

@Composable
internal actual fun rememberPlatformHaptics(): ValenHaptics {
    val context = LocalContext.current.applicationContext
    val view = LocalView.current
    return remember(context, view) { AndroidValenHaptics(context, view) }
}

private object HapticWorker {
    val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "valen-haptics").apply { isDaemon = true }
    }
    val pending = AtomicReference<(() -> Unit)?>(null)

    fun postLatest(task: () -> Unit) {
        val hadPending = pending.getAndSet(task) != null
        if (!hadPending) {
            executor.execute {
                val run = pending.getAndSet(null) ?: return@execute
                runCatching { run() }
            }
        }
    }
}

private class AndroidValenHaptics(
    context: Context,
    private val view: View,
) : ValenHaptics {
    private val hasVibratePermission: Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.VIBRATE) == PackageManager.PERMISSION_GRANTED

    private val vibrator: Vibrator? = if (!hasVibratePermission) {
        null
    } else {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        }.getOrNull()?.takeIf { it.hasVibrator() }
    }

    private val supportedPrimitives: Set<Int> = vibrator?.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.R }?.let { v ->
        val candidates = buildList {
            add(VibrationEffect.Composition.PRIMITIVE_CLICK)
            add(VibrationEffect.Composition.PRIMITIVE_TICK)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(VibrationEffect.Composition.PRIMITIVE_THUD)
                add(VibrationEffect.Composition.PRIMITIVE_LOW_TICK)
            }
        }
        runCatching {
            val flags = v.arePrimitivesSupported(*candidates.toIntArray())
            candidates.filterIndexed { i, _ -> flags.getOrNull(i) == true }.toSet()
        }.getOrDefault(emptySet())
    } ?: emptySet()

    private val effects: Map<HapticCue, VibrationEffect> = if (vibrator == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
        emptyMap()
    } else {
        HapticCue.entries.associateWith { cue ->
            buildPrimitiveEffect(cue) ?: buildWaveformEffect(cue)
        }
    }

    private val touchAttributes: VibrationAttributes? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
        } else {
            null
        }

    private var lastTickAt = 0L
    private var lastCueAt = 0L

    override fun play(cue: HapticCue) {
        val now = SystemClock.uptimeMillis()
        val isLightTick = cue == HapticCue.GlassTap || cue == HapticCue.PaperTick
        if (isLightTick) {
            if (now - lastTickAt < 10L) return
            lastTickAt = now
        } else {
            if (now - lastCueAt < 22L) return
            lastCueAt = now
        }
        val v = vibrator
        val effect = effects[cue]
        if (v == null || effect == null) {
            fallbackView(cue)
            return
        }
        emitAsync(v, effect)
    }

    private fun buildPrimitiveEffect(cue: HapticCue): VibrationEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val hasClick = VibrationEffect.Composition.PRIMITIVE_CLICK in supportedPrimitives
        val hasTick = VibrationEffect.Composition.PRIMITIVE_TICK in supportedPrimitives
        val hasThud = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            VibrationEffect.Composition.PRIMITIVE_THUD in supportedPrimitives
        val hasLowTick = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            VibrationEffect.Composition.PRIMITIVE_LOW_TICK in supportedPrimitives
        if (!hasClick && !hasTick) return null

        val comp = VibrationEffect.startComposition()
        val tick = if (hasTick) VibrationEffect.Composition.PRIMITIVE_TICK else VibrationEffect.Composition.PRIMITIVE_CLICK
        val click = if (hasClick) VibrationEffect.Composition.PRIMITIVE_CLICK else tick
        val thud = if (hasThud && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibrationEffect.Composition.PRIMITIVE_THUD
        } else {
            click
        }
        val lowTick = if (hasLowTick && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibrationEffect.Composition.PRIMITIVE_LOW_TICK
        } else {
            tick
        }

        when (cue) {
            HapticCue.GlassTap -> comp.addPrimitive(tick, 0.42f)
            HapticCue.GlassSnap -> {
                comp.addPrimitive(tick, 0.35f)
                comp.addPrimitive(click, 0.72f, 14)
            }
            HapticCue.GlassGulp -> {
                comp.addPrimitive(thud, 0.55f)
                comp.addPrimitive(tick, 0.50f, 26)
            }
            HapticCue.PaintDip -> comp.addPrimitive(lowTick, 0.62f)
            HapticCue.PaintHeart -> {
                comp.addPrimitive(tick, 0.45f)
                comp.addPrimitive(thud, 0.78f, 48)
            }
            HapticCue.PaintDrain -> comp.addPrimitive(lowTick, 0.38f)
            HapticCue.PaperTick -> comp.addPrimitive(tick, 0.28f)
            HapticCue.PaperLift -> comp.addPrimitive(click, 0.65f)
            HapticCue.PaperSlap -> {
                comp.addPrimitive(click, 0.55f)
                comp.addPrimitive(lowTick, 0.45f, 18)
            }
            HapticCue.Bump -> {
                comp.addPrimitive(thud, 0.52f)
                comp.addPrimitive(thud, 0.36f, 42)
            }
        }
        return runCatching { comp.compose() }.getOrNull()
    }

    private fun buildWaveformEffect(cue: HapticCue): VibrationEffect = when (cue) {
        HapticCue.GlassTap -> VibrationEffect.createOneShot(8L, 70)
        HapticCue.GlassSnap -> VibrationEffect.createWaveform(longArrayOf(0, 7, 14, 12), intArrayOf(0, 70, 0, 145), -1)
        HapticCue.GlassGulp -> VibrationEffect.createWaveform(longArrayOf(0, 14, 24, 9), intArrayOf(0, 125, 0, 85), -1)
        HapticCue.PaintDip -> VibrationEffect.createOneShot(11L, 95)
        HapticCue.PaintHeart -> VibrationEffect.createWaveform(longArrayOf(0, 9, 46, 16), intArrayOf(0, 90, 0, 160), -1)
        HapticCue.PaintDrain -> VibrationEffect.createOneShot(8L, 55)
        HapticCue.PaperTick -> VibrationEffect.createOneShot(5L, 48)
        HapticCue.PaperLift -> VibrationEffect.createOneShot(14L, 125)
        HapticCue.PaperSlap -> VibrationEffect.createWaveform(longArrayOf(0, 10, 16, 8), intArrayOf(0, 115, 0, 75), -1)
        HapticCue.Bump -> VibrationEffect.createWaveform(longArrayOf(0, 12, 38, 12), intArrayOf(0, 115, 0, 85), -1)
    }

    private fun emitAsync(v: Vibrator, effect: VibrationEffect) {
        val attrs = touchAttributes
        HapticWorker.postLatest {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && attrs != null) {
                v.vibrate(effect, attrs)
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(effect)
            }
        }
    }

    private fun fallbackView(cue: HapticCue) {
        val code = when (cue) {
            HapticCue.PaperLift -> HapticFeedbackConstants.LONG_PRESS
            HapticCue.PaperTick, HapticCue.GlassTap -> HapticFeedbackConstants.CLOCK_TICK
            else -> HapticFeedbackConstants.VIRTUAL_KEY
        }
        runCatching { view.performHapticFeedback(code) }
    }
}
