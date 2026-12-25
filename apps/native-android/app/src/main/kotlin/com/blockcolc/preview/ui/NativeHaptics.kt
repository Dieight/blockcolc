package com.blockcolc.preview.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View

/** Centralized, API-guarded haptic cues so celebratory milestones, easter eggs,
 * and subtle clicks feel crisp on Android 11+ while degrading safely to minSdk 23. */
internal object NativeHaptics {
    fun confirm(view: View) {
        val constant = if (Build.VERSION.SDK_INT >= 30) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        view.performHapticFeedback(constant)
    }

    fun clockTick(view: View) {
        val constant = if (Build.VERSION.SDK_INT >= 21) {
            HapticFeedbackConstants.CLOCK_TICK
        } else {
            HapticFeedbackConstants.KEYBOARD_TAP
        }
        view.performHapticFeedback(constant)
    }

    fun softTap(view: View) {
        val constant = if (Build.VERSION.SDK_INT >= 27) {
            HapticFeedbackConstants.TEXT_HANDLE_MOVE
        } else {
            HapticFeedbackConstants.KEYBOARD_TAP
        }
        view.performHapticFeedback(constant)
    }
}
