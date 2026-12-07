package com.blockcolc.preview

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.blockcolc.preview.ui.NORMAL_WORLD_FRACTION
import com.blockcolc.preview.ui.NativeBackdrop
import com.blockcolc.preview.ui.NativeModeFrame
import com.blockcolc.preview.ui.NativePresentedWindow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

@Stable internal class ModeTransitionState(
    initialMinimal: Boolean,
    initialImmersive: Boolean,
) {
    var displayedMinimal by mutableStateOf(initialMinimal)
    var displayedImmersive by mutableStateOf(initialImmersive)
    var modeMotion by mutableStateOf(false)
    var modeFrame by mutableStateOf<NativeModeFrame?>(null)
    val panelAlpha = Animatable(1f)
    val modeFrameAlpha = Animatable(0f)
}

@Composable internal fun rememberModeTransition(
    minimal: Boolean,
    immersive: Boolean,
    worldVisible: Boolean,
    worldReady: Boolean,
    reduceMotion: Boolean,
    lifecycle: Lifecycle?,
    backdrop: NativeBackdrop?,
    viewportWidth: Int,
    viewportHeight: Int,
    navigationHeight: Int,
    normalReferenceHeight: Int,
    wideTimer: Boolean,
    currentNormalWidth: Int,
): ModeTransitionState {
    val state = remember { ModeTransitionState(minimal, immersive) }
    var motionForeground by remember { mutableStateOf(true) }
    var lastModeSize by remember { mutableStateOf(IntSize.Zero) }
    val currentViewport by rememberUpdatedState(IntSize(viewportWidth, viewportHeight))
    val currentNavigationHeight by rememberUpdatedState(navigationHeight)
    val latestNormalWidth by rememberUpdatedState(currentNormalWidth)

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) motionForeground = false
            else if (event == Lifecycle.Event.ON_START) motionForeground = true
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    LaunchedEffect(minimal, immersive, worldVisible, worldReady, motionForeground, reduceMotion, viewportWidth) {
        val size = IntSize(viewportWidth, viewportHeight)
        val resized = lastModeSize != IntSize.Zero && lastModeSize.width != size.width
        lastModeSize = size
        suspend fun settle() {
            state.displayedMinimal = minimal
            state.displayedImmersive = immersive
            state.panelAlpha.snapTo(1f)
            state.modeFrameAlpha.snapTo(0f)
            state.modeFrame = null
            state.modeMotion = false
        }
        if (!worldVisible || !worldReady || !motionForeground || reduceMotion || resized || state.displayedImmersive == immersive) {
            settle()
        } else {
            state.modeMotion = true
            val modeStarted = SystemClock.uptimeMillis()
            fun modeTrace(phase: String) {
                if (BuildConfig.NATIVE_DIAGNOSTICS) {
                    android.util.Log.i("BlockcolcMode", "phase=$phase entering=$immersive elapsedMs=${SystemClock.uptimeMillis() - modeStarted}")
                }
            }
            try {
                val bounds = backdrop?.bounds
                val bottom = if (state.displayedImmersive) viewportHeight else normalReferenceHeight
                val frozen = coroutineScope {
                    val capture = async { withTimeoutOrNull(180) { backdrop?.snapshot() } }
                    state.panelAlpha.animateTo(0f, tween(130, easing = FastOutSlowInEasing))
                    capture.await()
                }
                if (frozen != null && bounds != null) {
                    state.modeFrame = NativeModeFrame(frozen.asImageBitmap(), IntSize(bounds.width.roundToInt(), bounds.height.roundToInt()), bottom)
                    state.modeFrameAlpha.snapTo(1f)
                } else {
                    state.modeFrameAlpha.animateTo(1f, tween(80, easing = FastOutSlowInEasing))
                }
                modeTrace(if (frozen == null) "scene-copy-unavailable" else "source-captured")
                state.displayedMinimal = minimal
                state.displayedImmersive = immersive
                withFrameNanos {}
                val presented = withTimeoutOrNull(750) {
                    snapshotFlow {
                        val height = currentViewport.height
                        val wanted = if (immersive) height else ((height - currentNavigationHeight) * (if (wideTimer) 1f else NORMAL_WORLD_FRACTION)).toInt()
                        val width = if (immersive) currentViewport.width else latestNormalWidth
                        wanted > 0 && backdrop?.presentedWindow == NativePresentedWindow(width, wanted, 0)
                    }.first { it }
                }
                modeTrace(if (presented == true) "projection-presented" else "projection-timeout")
                coroutineScope {
                    val fade = launch { state.modeFrameAlpha.animateTo(0f, tween(330, easing = FastOutSlowInEasing)) }
                    state.panelAlpha.animateTo(1f, tween(360, easing = FastOutSlowInEasing))
                    fade.join()
                }
                modeTrace("motion-complete")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                modeTrace("fallback-${error.javaClass.simpleName}")
                if (BuildConfig.NATIVE_DIAGNOSTICS) android.util.Log.w("BlockcolcMode", "Frame capture failed", error)
                settle()
            } finally {
                state.modeMotion = false
                state.modeFrame = null
            }
        }
    }
    return state
}
