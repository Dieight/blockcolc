package com.blockcolc.preview.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

/** Shared Gallery Gilded Aura primitives for fulfilled daily-goal states.
 * All motion unmounts completely when inactive, offscreen, or under reduceMotion
 * so settled pages schedule zero unnecessary redraws. */

@Composable internal fun rememberGildedPhase(active:Boolean):State<Float> {
    val animate=active&&LocalNativePageActive.current&&!LocalNativeUi.current.reduceMotion
    if(!animate)return remember{mutableFloatStateOf(0.5f)}
    val transition=rememberInfiniteTransition(label="gilded-aura")
    return transition.animateFloat(
        initialValue=0f,
        targetValue=1f,
        animationSpec=infiniteRepeatable(tween(4800,easing=LinearEasing),RepeatMode.Restart),
        label="gilded-phase",
    )
}

/** Maps the continuous 0..1 cycle to an active 0..1 sheen sweep during the
 * sunlit window and null during the calm resting pause between sweeps. */
internal fun gildedSweepFraction(phase:Float):Float? {
    val start=0.14f
    val end=0.46f
    if(phase !in start..end)return null
    val raw=(phase-start)/(end-start)
    return raw*raw*(3f-2f*raw)
}

internal fun gildedPulse(phase:Float):Float=(0.5f+0.5f*sin(2.0*PI*phase)).toFloat()

internal fun gildedTextBrush(
    phase:Float,
    dark:Boolean,
    onGlass:Boolean=false,
    lightGlassInk:Boolean=false,
    animated:Boolean=true,
    widthPx:Float=620f,
    liveGlass:Boolean=false,
):Brush {
    val base:Color
    val mid:Color
    val peak:Color
    if(onGlass){
        if(lightGlassInk){
            base=Color(0xffd8c79e)
            mid=Color(0xffeadec0)
            peak=Color(0xfffaf5e6)
        }else if(liveGlass){
            // Live daytime glass sits over mid/dark 3D terrain & dusk skies: use
            // luminous matte champagne gold paired with a soft shadow for all-sky clarity.
            base=Color(0xffd4be86)
            mid=Color(0xffebdcb1)
            peak=Color(0xfffaf4e2)
        }else{
            base=Color(0xff665530)
            mid=Color(0xff836e3f)
            peak=Color(0xffb59f68)
        }
    }else if(dark){
        base=Color(0xffccb98e)
        mid=Color(0xffe4d6b4)
        peak=Color(0xfff9f3e2)
    }else{
        base=Color(0xff79663b)
        mid=Color(0xff947e4c)
        peak=Color(0xffbfa972)
    }
    val sweep=if(animated)gildedSweepFraction(phase)else null
    if(sweep==null){
        return Brush.linearGradient(
            colors=listOf(base,mid,base),
            start=Offset(0f,0f),
            end=Offset(widthPx,widthPx*0.28f),
        )
    }
    val span=widthPx*0.42f
    val center=-span+(widthPx+span*2f)*sweep
    return Brush.linearGradient(
        colors=listOf(base,mid,peak,mid,base),
        start=Offset(center-span,0f),
        end=Offset(center+span,widthPx*0.24f),
    )
}

internal fun gildedTextShadow(onGlass:Boolean,lightGlassInk:Boolean,liveGlass:Boolean=false):Shadow=when{
    !onGlass->Shadow.None
    lightGlassInk->Shadow(Color(0x661a1000),Offset(0f,1.5f),8f)
    liveGlass->Shadow(Color(0xc41a1003),Offset(0f,1.5f),8f)
    else->Shadow(Color(0x52fff7de),Offset(0f,1f),5f)
}

internal fun gildedLiveGlassInk(lightGlassInk:Boolean,liveGlass:Boolean):Color=when{
    lightGlassInk->NativePalette.goalGlassInk(true)
    liveGlass->Color(0xffebdcb1)
    else->NativePalette.goalGlassInk(false)
}

/** Crisp 12x12 integer-snapped 4-point architectural pixel star matching PixelGlyph. */
@Composable internal fun PixelSparkleGlyph(
    modifier:Modifier=Modifier,
    color:Color=MaterialTheme.colorScheme.primary,
    phase:Float=0.5f,
    animated:Boolean=false,
){
    PixelSparkleGlyph(modifier=modifier,color=color,phaseProvider={phase},animated=animated)
}

@Composable internal fun PixelSparkleGlyph(
    modifier:Modifier=Modifier,
    color:Color=MaterialTheme.colorScheme.primary,
    phaseProvider:()->Float,
    animated:Boolean=false,
){
    Canvas(modifier.size(14.dp)){
        val pulse=if(animated)gildedPulse(phaseProvider())else 0.6f
        val unit=nativePixelCell(minOf(size.width,size.height)/12f)
        val left=nativePixelOrigin(size.width,unit*12f)
        val top=nativePixelOrigin(size.height,unit*12f)
        fun px(x:Int,y:Int,w:Int=1,h:Int=1,alpha:Float=1f){
            drawRect(color.copy(alpha=(color.alpha*alpha).coerceIn(0f,1f)),Offset(left+x*unit,top+y*unit),Size(w*unit,h*unit))
        }
        // Core 4-point star cross
        px(5,1,2,10,0.92f+0.08f*pulse)
        px(1,5,10,2,0.92f+0.08f*pulse)
        px(4,4,4,4,1f)
        // Bright center jewel
        px(5,5,2,2,1f)
        // Subtle corner pixel glints that breathe gently
        val cornerAlpha=0.28f+0.52f*pulse
        px(2,2,1,1,cornerAlpha)
        px(9,2,1,1,cornerAlpha)
        px(2,9,1,1,cornerAlpha)
        px(9,9,1,1,cornerAlpha)
    }
}

/** Refined razor-edged gallery seal indicating daily goal fulfillment. */
@Composable internal fun GildedGoalSeal(
    label:String,
    dark:Boolean,
    onGlass:Boolean=false,
    lightGlassInk:Boolean=false,
    phase:Float=0.5f,
    animated:Boolean=false,
    modifier:Modifier=Modifier,
){
    GildedGoalSeal(label=label,dark=dark,onGlass=onGlass,lightGlassInk=lightGlassInk,phaseProvider={phase},animated=animated,modifier=modifier)
}

@Composable internal fun GildedGoalSeal(
    label:String,
    dark:Boolean,
    onGlass:Boolean=false,
    lightGlassInk:Boolean=false,
    phaseProvider:()->Float,
    animated:Boolean=false,
    modifier:Modifier=Modifier,
){
    val liveGlass=onGlass&&LocalNativeGlassLive.current
    val frostedLight=liveGlass&&!lightGlassInk
    val ink=when{
        frostedLight->Color(0xff665530)
        onGlass->NativePalette.goalGlassInk(lightGlassInk)
        else->NativePalette.goalText(dark)
    }
    val border=when{
        frostedLight->Color(0xc0a99259)
        onGlass->NativePalette.goalGlassBorder(lightGlassInk)
        else->NativePalette.goalBorder(dark)
    }
    val fill=when{
        frostedLight->Color(0xcbf6f2e7)
        onGlass->NativePalette.goalGlassTint(lightGlassInk)
        else->NativePalette.goalTint(dark)
    }
    val sheenColor=if(frostedLight)Color(0x66faf6e8)else if(onGlass&&!lightGlassInk)Color(0x38faf6e8)else NativePalette.goalGoldBright(dark).copy(alpha=0.26f)
    Box(
        modifier
            .border(1.dp,border)
            .background(fill),
    ){
        if(animated){
            Canvas(Modifier.matchParentSize()){
                val sweep=gildedSweepFraction(phaseProvider())?:return@Canvas
                val band=size.width*0.42f
                val cx=-band+(size.width+band*2f)*sweep
                drawRect(
                    Brush.linearGradient(
                        listOf(Color.Transparent,sheenColor,Color.Transparent),
                        start=Offset(cx-band,0f),
                        end=Offset(cx+band,size.height),
                    ),
                )
            }
        }
        Row(
            Modifier.padding(horizontal=7.dp,vertical=2.dp),
            verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(5.dp),
        ){
            PixelSparkleGlyph(Modifier.size(11.dp),ink,phaseProvider,animated)
            NativeText(label,NativeTextRole.CAPTION,color=ink,maxLines=1,accent=true)
        }
    }
}

/** Palette for the 24-hour stacked minimal Today chart when daily goal is reached. */
internal fun gildedTodayChartColors(dark:Boolean,lightGlassInk:Boolean):List<Color> = when{
    dark||lightGlassInk->listOf(Color(0xffdfd0a8),Color(0xffc7b486),Color(0xffae9b6e),Color(0xffd5c59b))
    else->listOf(Color(0xffa99259),Color(0xffbca66e),Color(0xff8e7743),Color(0xffcbb882))
}

/** Accent tint helper blending toward warm gold when daily goal is complete. */
internal fun gildedAccentTint(defaultColor:Color,dark:Boolean,onGlass:Boolean=false,lightGlassInk:Boolean=false):Color=
    if(onGlass)NativePalette.goalGlassInk(lightGlassInk)
    else lerp(NativePalette.goalText(dark),NativePalette.goalGold(dark),if(dark)0.25f else 0.15f)
