package com.lanprint.manager.ui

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
import androidx.compose.ui.platform.LocalView
import com.lanprint.manager.data.AppPrefs

class MochiHaptics(private val view: View) {
    private val context: Context = view.context
    private val vibrator: Vibrator? = resolveVibrator(context)
    private val canUsePrimitives: Boolean
    private val hasClick: Boolean
    private val hasTick: Boolean
    private val hasLowTick: Boolean
    private var lastTickUptimeMs: Long = 0L

    init {
        val permGranted = context.checkSelfPermission(Manifest.permission.VIBRATE) == PackageManager.PERMISSION_GRANTED
        canUsePrimitives = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            vibrator != null &&
            vibrator.hasVibrator() &&
            permGranted
        hasClick = canUsePrimitives && supportsPrimitive(vibrator, VibrationEffect.Composition.PRIMITIVE_CLICK)
        hasTick = canUsePrimitives && supportsPrimitive(vibrator, VibrationEffect.Composition.PRIMITIVE_TICK)
        hasLowTick = canUsePrimitives && supportsPrimitive(vibrator, VibrationEffect.Composition.PRIMITIVE_LOW_TICK)
    }

    private fun isEnabled(): Boolean = AppPrefs.isHapticsEnabled(context)

    private fun playPrimitive(primitiveId: Int, scale: Float, supported: Boolean): Boolean {
        if (!supported || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val vib = vibrator ?: return false
        return try {
            val effect = VibrationEffect.startComposition()
                .addPrimitive(primitiveId, scale)
                .compose()
            val attrs = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
            vib.vibrate(effect, attrs)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    fun confirm() {
        if (!isEnabled()) return
        if (playPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.55f, hasClick)) return
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
        view.performHapticFeedback(code, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
    }

    fun toggle() {
        if (!isEnabled()) return
        if (playPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.60f, hasClick)) return
        val code = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> HapticFeedbackConstants.TOGGLE_ON
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> HapticFeedbackConstants.CONFIRM
            else -> HapticFeedbackConstants.VIRTUAL_KEY
        }
        view.performHapticFeedback(code, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
    }

    fun tick() {
        if (!isEnabled()) return
        val now = SystemClock.uptimeMillis()
        if (now - lastTickUptimeMs < 24L) return
        lastTickUptimeMs = now
        if (playPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.70f, hasTick)) return
        if (playPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 1.0f, hasLowTick)) return
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            HapticFeedbackConstants.SEGMENT_TICK
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        view.performHapticFeedback(code, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
    }

    fun reject() {
        if (!isEnabled()) return
        if (hasClick && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && vibrator != null) {
            try {
                val effect = VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.65f)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.42f, 45)
                    .compose()
                val attrs = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
                vibrator.vibrate(effect, attrs)
                return
            } catch (_: RuntimeException) {
            }
        }
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        view.performHapticFeedback(code, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
    }

    companion object {
        private fun resolveVibrator(context: Context): Vibrator? {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        }

        private fun supportsPrimitive(vibrator: Vibrator?, primitiveId: Int): Boolean {
            if (vibrator == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
            return try {
                vibrator.areAllPrimitivesSupported(primitiveId)
            } catch (_: RuntimeException) {
                false
            }
        }
    }
}

@Composable
fun rememberMochiHaptics(): MochiHaptics {
    val view = LocalView.current
    return remember(view) { MochiHaptics(view) }
}
