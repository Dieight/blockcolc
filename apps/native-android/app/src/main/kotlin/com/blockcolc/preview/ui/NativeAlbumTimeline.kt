package com.blockcolc.preview.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlin.math.roundToLong

/** The cursor denotes a real day, not a playback frame: dates with no new
 * construction stay selectable between the small milestone ticks. */
@Composable internal fun NativeAlbumTimeline(
    first:Long, last:Long, visible:Long, date:String, milestones:List<Long>, seek:(Long)->Unit,
) {
    val colors=MaterialTheme.colorScheme
    val label=LocalNativeUi.current.text("回看日期")
    val days=(last-first).coerceAtLeast(0)
    val span=days.coerceAtLeast(1)
    val value=(visible-first).coerceIn(0,days)
    val onSeek by rememberUpdatedState(seek)
    var focused by remember { mutableStateOf(false) }
    fun setRatio(raw:Float) {
        if(raw.isFinite() && days>0) onSeek(first+(raw.coerceIn(0f,1f)*days).roundToLong())
    }
    fun at(x:Float,width:Int,pad:Float)=setRatio((x-pad)/(width-2*pad).coerceAtLeast(1f))
    Canvas(Modifier.fillMaxWidth().height(44.dp).testTag("time-machine-date")
        .semantics {
            contentDescription=label
            stateDescription=date
            progressBarRangeInfo=ProgressBarRangeInfo(value.toFloat()/span,0f..1f,
                (days-1).coerceIn(0,Int.MAX_VALUE.toLong()).toInt())
            if(days==0L) disabled()
            else setProgress { fraction ->
                if(!fraction.isFinite()) false else { setRatio(fraction); true }
            }
        }.onFocusChanged { focused=it.isFocused }
        .onKeyEvent { e->
            if(e.type!=KeyEventType.KeyDown) false else when(e.key) {
                Key.DirectionLeft,Key.DirectionDown -> { onSeek((visible-1).coerceAtLeast(first));true }
                Key.DirectionRight,Key.DirectionUp -> { onSeek((visible+1).coerceAtMost(last));true }
                else -> false
            }
        }.focusable(days>0)
        .pointerInput(first,last) {
            detectTapGestures { at(it.x,size.width,8.dp.toPx()) }
        }.pointerInput(first,last) {
            detectHorizontalDragGestures(onDragStart={ at(it.x,size.width,8.dp.toPx()) }) { change,_ ->
                change.consume()
                at(change.position.x,size.width,8.dp.toPx())
            }
        }) {
        val pad=8.dp.toPx()
        val width=(size.width-2*pad).coerceAtLeast(1f)
        fun x(day:Long)=pad+width*((day-first).toFloat()/span).coerceIn(0f,1f)
        val cursor=x(visible)
        val y=center.y+2.dp.toPx()
        val bar=8.dp.toPx()
        drawRect(colors.outlineVariant,Offset(pad,y-bar/2),Size(width,bar))
        drawRect(colors.primary,Offset(pad,y-bar/2),Size(cursor-pad,bar))
        val tick=1.dp.toPx()
        var previous=Float.NEGATIVE_INFINITY
        for(day in milestones) {
            val position=x(day)
            if(position-previous<tick*2) continue
            drawRect(colors.onSurfaceVariant,Offset(position-tick/2,y-12.dp.toPx()),Size(tick,4.dp.toPx()))
            previous=position
        }
        drawRect(colors.surface,Offset(cursor-6.dp.toPx(),y-12.dp.toPx()),Size(12.dp.toPx(),24.dp.toPx()))
        drawRect(colors.primary,Offset(cursor-4.dp.toPx(),y-10.dp.toPx()),Size(8.dp.toPx(),20.dp.toPx()))
        if(focused) drawRect(colors.primary,Offset(0f,size.height-2.dp.toPx()),Size(size.width,2.dp.toPx()))
    }
}
