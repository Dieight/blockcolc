package com.blockcolc.preview.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.ClockSelection
import com.blockcolc.presentation.EndTimeSchedule
import com.blockcolc.presentation.RoundDetent
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.sign

/** The timer's glass can switch to light ink at night while the app keeps
 * its light theme. Both the snapped time and the caption share this green. */
internal fun ColorScheme.clockDetentInk(glassLightInk: Boolean?): Color =
    if (glassLightInk == null || glassLightInk == (background.luminance() < .5f)) primary else inversePrimary

/** Shared five-minute clock gesture, not another ticking plan or native picker.
 * Horizontal motion is left unconsumed for the surrounding minimal pager. */
@Composable fun NativeClockPicker(value:Long?,now:Long,focusMinutes:Int,breakMinutes:Int,enabled:Boolean=true,doubleConfirm:Boolean=false,timeOfDay:Boolean=false,clockStyle:androidx.compose.ui.text.TextStyle=MaterialTheme.typography.displayMedium,goalRemaining:Int?=null,goalCompleted:Boolean=false,onChange:(Long?)->Unit,onConfirm:(Long)->Unit={}){
    val ui=LocalNativeUi.current;val view=LocalView.current;val context=LocalContext.current
    val colors=MaterialTheme.colorScheme
    val dark=colors.background.luminance()<.5f
    val glassLightInk=LocalNativeGlassLightInk.current
    val onGlass=glassLightInk!=null
    val liveGlass=onGlass&&LocalNativeGlassLive.current
    val gilded=goalCompleted&&!timeOfDay
    val gildedPhase=rememberGildedPhase(gilded)
    val current by rememberUpdatedState(value);val change by rememberUpdatedState(onChange);val confirm by rememberUpdatedState(onConfirm)
    val zone=remember{ZoneId.systemDefault()};val format=remember{DateTimeFormatter.ofPattern("HH:mm")}
    val clock=Instant.ofEpochMilli(value?:now).atZone(zone).format(format)
    val day=ui.text(if(Instant.ofEpochMilli(value?:now).atZone(zone).toLocalDate()==Instant.ofEpochMilli(now).atZone(zone).toLocalDate())"今天" else "明天")
    val label=ui.text(if(timeOfDay)"世界调试时间"else"结束时间，上下滑动或按方向键调整")
    val reference by rememberUpdatedState(now)
    val goalTarget by rememberUpdatedState(goalRemaining)
    fun shifted(base:Long?,steps:Int)=if(timeOfDay)ClockSelection.shiftTimeOfDay(base,steps,reference,zone.id)else ClockSelection.shift(base,steps,System.currentTimeMillis())
    val local=Instant.ofEpochMilli(value?:now).atZone(zone)
    var held by remember{mutableStateOf<Int?>(null)}
    var snappedRound by remember{mutableStateOf<Int?>(null)}
    var sparkSerial by remember{mutableIntStateOf(0)}
    val clockScale=remember{Animatable(1f)}
    LaunchedEffect(held,goalRemaining){if(held!=null){
        delay(if(held==goalRemaining)ClockSelection.GOAL_DWELL_MS else ClockSelection.DWELL_MS)
        held=null
    }}
    LaunchedEffect(sparkSerial,ui.reduceMotion){
        if(sparkSerial>0&&!ui.reduceMotion){
            clockScale.snapTo(1f)
            clockScale.animateTo(1.06f,tween(110,easing=FastOutSlowInEasing))
            clockScale.animateTo(1f,spring(dampingRatio=0.55f,stiffness=520f))
        }
    }
    LaunchedEffect(value){if(value==null)snappedRound=null}
    val matchedDetent=if(timeOfDay||value==null)null else held?:snappedRound?:ClockSelection.matchingDetentRound(value,now,focusMinutes,breakMinutes)
    val detentActive=matchedDetent!=null
    val atGoal=goalRemaining!=null&&matchedDetent==goalRemaining
    val gildedInk=if(onGlass)gildedLiveGlassInk(glassLightInk?:dark,liveGlass)else NativePalette.goalText(dark)
    val captionColor=when{
        gilded->gildedInk
        detentActive->colors.clockDetentInk(glassLightInk)
        else->LocalContentColor.current
    }
    val scheduledRounds=if(value!=null&&!timeOfDay)
        matchedDetent?:EndTimeSchedule.forDuration(value-now,focusMinutes,breakMinutes,25)?.rounds?.takeIf{it<=24}
        else null
    val roundCaption=if(atGoal)ui.text("达成今日目标")else scheduledRounds?.let{ui.text("共 {0} 轮",it)}
    Column(Modifier.fillMaxWidth().heightIn(min=112.dp).semantics{
        contentDescription=label;if(doubleConfirm)role=Role.Button
        if(!enabled)disabled()
        progressBarRangeInfo=if(timeOfDay)ProgressBarRangeInfo((local.hour*60+local.minute)/5f,0f..287f,286)
            else ProgressBarRangeInfo(((value?:now)-now).coerceAtLeast(0)/300000f,0f..288f,287)
        setProgress{next->if(!enabled||!next.isFinite())false else{snappedRound=null;change(if(timeOfDay)ClockSelection.timeOfDay(next.toInt().coerceIn(0,287)*5,reference,zone.id)
            else ClockSelection.shift(null,next.toInt(),System.currentTimeMillis()));true}}
    }.onKeyEvent{event->if(!enabled||event.type!=KeyEventType.KeyDown)false else when(event.key){
        Key.DirectionUp->{snappedRound=null;change(shifted(current,1));true}
        Key.DirectionDown->{snappedRound=null;change(shifted(current,-1));true}
        Key.Escape->{held=null;snappedRound=null;change(null);true}
        Key.Enter,Key.Spacebar->if(doubleConfirm&&current!=null){confirm(current!!);true}else false
        else->false
    }}.focusable(enabled).pointerInput(enabled,doubleConfirm,timeOfDay){
        detectTapGestures(onDoubleTap={if(enabled&&doubleConfirm)current?.let(confirm)})
    }.pointerInput(enabled,focusMinutes,breakMinutes,timeOfDay){
        if(!enabled)return@pointerInput
        val density=density
        awaitEachGesture{
            val down=awaitFirstDown(requireUnconsumed=false);val x=down.position.x
            var y=down.position.y;var lastY=y;var base=current;var selected=current;var direction=0;var axis=0;var until=0L
            val anchor=Math.floorDiv(System.currentTimeMillis(),60000)*60000
            try{
                while(true){
                    val pointer=awaitPointerEvent().changes.find{it.id==down.id}?:break
                    if(!pointer.pressed)break
                    var delta=(y-pointer.position.y)/density;val dx=(pointer.position.x-x)/density
                    if(axis==0&&maxOf(abs(dx),abs(delta))>=12)axis=if(abs(dx)>abs(delta)*1.25)1 else 2
                    if(axis!=2)continue
                    pointer.consume();val previous=lastY;val nextDirection=sign(previous-pointer.position.y).toInt();lastY=pointer.position.y
                    if(nextDirection==0)continue
                    val stamp=android.os.SystemClock.uptimeMillis()
                    if(direction!=0&&nextDirection!=direction){until=0;held=null;base=selected;y=previous;delta=(y-pointer.position.y)/density}
                    direction=nextDirection
                    if(stamp<until){y=pointer.position.y;base=selected;continue}
                    var next=shifted(base,ClockSelection.steps(delta.toDouble()))
                    val detent=if(timeOfDay)null else ClockSelection.detent(selected?:anchor,next?:anchor,anchor,focusMinutes,breakMinutes,goalTarget)
                    if(detent!=null){next=detent.endMs;until=stamp+detent.dwellMs;y=pointer.position.y;base=next;held=detent.round;snappedRound=detent.round;sparkSerial++
                        nativeClockDetentFeedback(view,context,detent)}
                    else if(next!=selected){
                        snappedRound=next?.let{ClockSelection.matchingDetentRound(it,anchor,focusMinutes,breakMinutes)}
                        NativeTactileAudio.tick(context,1040f)
                    }
                    selected=next;change(next)
                }
            }finally{held=null}
        }
    },horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
        Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
            if(gilded){
                GildedClockPickerText(
                    clock=clock,
                    clockStyle=clockStyle,
                    scale={clockScale.value},
                    gildedPhase=gildedPhase,
                    animated=!ui.reduceMotion,
                    dark=dark,
                    onGlass=onGlass,
                    lightInk=glassLightInk?:dark,
                    liveGlass=liveGlass,
                )
            }else{
                Text(
                    clock,
                    modifier=Modifier.graphicsLayer{scaleX=clockScale.value;scaleY=clockScale.value},
                    style=clockStyle,
                    color=captionColor,
                )
            }
            if(doubleConfirm&&value!=null){
                val endLabel = ui.text("{0}结束 · 双击确认",day)
                val caption=roundCaption?.let{it+" · "+endLabel}?:endLabel
                NativeEndTimeCaption(caption,atGoal||gilded,captionColor,Modifier.align(Alignment.BottomCenter).offset(y=25.dp),sparkle=gilded&&!atGoal)
            }
        }
        if(!doubleConfirm){
            val endLabel=if(timeOfDay||value==null)ui.text("上下滑动调整")else ui.text("{0}结束 · 上下滑动调整",day)
            NativeEndTimeCaption(roundCaption?.let{it+" · "+endLabel}?:endLabel,atGoal||gilded,captionColor,sparkle=gilded&&!atGoal)
        }

    }
}

internal fun nativeClockDetentFeedback(view:android.view.View,context:android.content.Context,detent:RoundDetent){
    val feedback=if(detent.reachesDailyGoal)android.view.HapticFeedbackConstants.LONG_PRESS else android.view.HapticFeedbackConstants.CLOCK_TICK
    view.performHapticFeedback(feedback)
    NativeTactileAudio.tick(context,if(detent.reachesDailyGoal)1520f else 1360f)
}

@Composable internal fun NativeEndTimeCaption(text:String,atGoal:Boolean,color:Color,modifier:Modifier=Modifier,sparkle:Boolean=false){
    Row(modifier,verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
        if(sparkle)PixelSparkleGlyph(Modifier.size(13.dp),color)
        else if(atGoal)PixelGlyph("target",Modifier.size(14.dp),color)
        NativeText(text,NativeTextRole.CAPTION,color=color,maxLines=1)
    }
}

@Composable private fun GildedClockPickerText(
    clock:String,
    clockStyle:androidx.compose.ui.text.TextStyle,
    scale:()->Float,
    gildedPhase:State<Float>,
    animated:Boolean,
    dark:Boolean,
    onGlass:Boolean,
    lightInk:Boolean,
    liveGlass:Boolean,
){
    val activePhase by remember(gildedPhase,animated){derivedStateOf{if(animated&&gildedSweepFraction(gildedPhase.value)!=null)gildedPhase.value else 0.5f}}
    val brush=remember(activePhase,dark,onGlass,lightInk,animated,liveGlass){
        gildedTextBrush(activePhase,dark,onGlass,lightInk,animated,widthPx=520f,liveGlass=liveGlass)
    }
    Text(
        clock,
        modifier=Modifier.graphicsLayer{val s=scale();scaleX=s;scaleY=s},
        style=clockStyle.copy(brush=brush,shadow=gildedTextShadow(onGlass,lightInk,liveGlass)),
    )
}
