package com.blockcolc.preview.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.blockcolc.preview.BuildConfig
import com.blockcolc.preview.NativeStartupTrace
import kotlinx.coroutines.delay

internal enum class FocusExitVisibility { HIDDEN, HINT, ACTION }

@Stable internal class FocusExitControls {
    var visibility by mutableStateOf(FocusExitVisibility.HINT)
        private set
    var hintRequests by mutableIntStateOf(0)
        private set

    fun showHint() {
        if (visibility != FocusExitVisibility.ACTION) {
            hintRequests++
            visibility = FocusExitVisibility.HINT
        }
    }

    fun toggleAction() {
        visibility = if (visibility == FocusExitVisibility.ACTION) FocusExitVisibility.HIDDEN else FocusExitVisibility.ACTION
    }

    fun hide() { visibility = FocusExitVisibility.HIDDEN }
}

@Composable internal fun rememberFocusExitControls(): FocusExitControls {
    val controls = remember { FocusExitControls() }
    LaunchedEffect(controls.visibility, controls.hintRequests) {
        val timeout = when (controls.visibility) {
            FocusExitVisibility.HIDDEN -> return@LaunchedEffect
            FocusExitVisibility.HINT -> if (controls.hintRequests == 0) 3800L else 3000L
            FocusExitVisibility.ACTION -> 5000L
        }
        delay(timeout)
        controls.hide()
    }
    return controls
}

internal fun Modifier.focusExitGestures(controls: FocusExitControls, enabled: Boolean): Modifier =
    pointerInput(controls, enabled) {
        if (enabled) detectTapGestures(onDoubleTap = { controls.toggleAction() }, onTap = { controls.showHint() })
    }

@Composable fun NativeFocusExitControl(enabled: Boolean, onEnd: () -> Unit) {
    val controls = rememberFocusExitControls()
    NativeFocusExitControl(controls, enabled, onEnd, Modifier.focusExitGestures(controls, enabled))
}

/** The panel owns the blank-area gestures. The button consumes its own
 * taps and uses the same visibility state for its double-tap action. */
@Composable internal fun NativeFocusExitControl(controls:FocusExitControls,enabled:Boolean,onEnd:()->Unit,modifier:Modifier=Modifier){
    val ui=LocalNativeUi.current
    val revealed = controls.visibility == FocusExitVisibility.ACTION
    val drawReceipt=if(BuildConfig.BUILD_TYPE=="benchmark"&&enabled){
        val reported=remember{booleanArrayOf(false)}
        Modifier.drawWithContent{
            drawContent()
            if(!reported[0]){
                reported[0]=true
                NativeStartupTrace.point("focus-controls-drawn")
            }
        }
    }else Modifier
    Box(modifier.fillMaxWidth().heightIn(min=48.dp)
        .then(drawReceipt)
        .onKeyEvent{event->if(enabled&&event.type==KeyEventType.KeyDown&&event.key in listOf(Key.Enter,Key.Spacebar)){controls.toggleAction();true}else false}
        .semantics{
            contentDescription=ui.text("专注操作区")
            customActions=listOf(CustomAccessibilityAction(ui.text(if(revealed)"隐藏结束操作"else"显示结束操作")){if(enabled){controls.toggleAction();true}else false})
        }.focusable(enabled),contentAlignment=Alignment.Center){
        if(revealed)FormalGlassAction(ui.text("结束本次专注"),{controls.hide();onEnd()},enabled=enabled,danger=true,onDoubleClick=controls::toggleAction)
        else if(controls.visibility == FocusExitVisibility.HINT){
            val colors=MaterialTheme.colorScheme
            NativeText(ui.text("双击下方空白处唤出结束按钮"),NativeTextRole.CAPTION,
                Modifier.padding(horizontal=8.dp).background(colors.surface.copy(alpha=0.80f)).border(1.dp,colors.outlineVariant).padding(horizontal=10.dp,vertical=5.dp),
                color=colors.onSurfaceVariant)
        }
    }
}
