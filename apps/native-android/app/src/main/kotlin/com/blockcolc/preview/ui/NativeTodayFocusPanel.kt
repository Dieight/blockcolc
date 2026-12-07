package com.blockcolc.preview.ui

import android.graphics.Paint
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.TodayFocusTimeline

@Composable internal fun NativeMinimalPanelLabel(title:String,icon:String,modifier:Modifier=Modifier){
    Row(modifier.heightIn(min=24.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
        PixelGlyph(icon,Modifier.size(16.dp),LocalContentColor.current)
        NativeText(title,NativeTextRole.CAPTION)
    }
}

/** Geometry and motion from MinimalTodayPanel.tsx / minimal-today.css, with
 * a dedicated full-height vertical rail composition in landscape (wide). */
@Composable fun NativeTodayFocusPanel(data:TodayFocusTimeline,wide:Boolean=false){
    val ui=LocalNativeUi.current;val ink=MaterialTheme.colorScheme.onSurface
    val dark=MaterialTheme.colorScheme.background.luminance()<.5f
    val glassLightInk=LocalNativeGlassLightInk.current
    val onGlass=glassLightInk!=null
    val liveGlass=onGlass&&LocalNativeGlassLive.current
    val lightInk=glassLightInk?:dark
    val target=data.targetRounds
    val goalReached=target!=null&&target>0&&data.completedRounds>=target
    val gildedPhase=rememberGildedPhase(goalReached)
    val goalInk=if(onGlass)gildedLiveGlassInk(lightInk,liveGlass)else NativePalette.goalText(dark)
    fun duration(ms:Long):String {val minutes=ms/60000;return when{ms in 1..59999->ui.text("不足 1 分钟");minutes<60->ui.text("{0} 分钟",minutes);minutes%60==0L->ui.text("{0} 小时",minutes/60);else->ui.text("{0} 小时 {1} 分钟",minutes/60,minutes%60)}}
    val rows=remember(data){data.series.filter{!it.unallocated}.sortedWith(compareByDescending<com.blockcolc.presentation.TodayFocusSeries>{it.totalMs}.thenBy{it.key})+data.series.filter{it.unallocated}}
    val pixels=remember(rows){List(24){hour->(0..3).mapNotNull{quarter->rows.indices.maxByOrNull{rows[it].milliseconds[hour*4+quarter]}?.takeIf{rows[it].milliseconds[hour*4+quarter]>0}}}}
    val baseColors=if(dark)listOf(0xff9fc1ad,0xff8eab99,0xff7f9789,0xff6f8376).map(::Color)else listOf(0xff557262,0xff6d8378,0xff87978d,0xff9eaca3).map(::Color)
    val chartColors=if(goalReached)gildedTodayChartColors(dark,lightInk||liveGlass)else baseColors
    fun color(index:Int)=if(rows[index].unallocated)if(goalReached)goalInk else ink else chartColors[index%chartColors.size]
    val reveal=remember{Animatable(if(ui.reduceMotion)1f else 0f)}
    LaunchedEffect(Unit){reveal.animateTo(1f,tween(if(ui.reduceMotion)0 else 1044,easing=LinearEasing))}
    val peakHour=remember(pixels){pixels.indices.maxByOrNull{pixels[it].size}?.takeIf{pixels[it].isNotEmpty()}}
    val chartDescription=ui.text("今日实际专注 {0}，横轴零点至二十四点，每小时最多堆叠四格，每格代表该小时内一段实际专注的十五分钟，颜色代表小任务或习惯。",duration(data.totalMs))

    @Composable fun TimelineCanvas(modifier:Modifier){
        val axisTypeface=remember{android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL)}
        val axisPaint=remember(axisTypeface){Paint(Paint.ANTI_ALIAS_FLAG).apply{typeface=axisTypeface}}
        Canvas(modifier.semantics{contentDescription=chartDescription}){
            val sx=size.width/400f
            val sy=size.height/120f
            val left=12f;val width=376f/24;val base=94f;val step=17f
            fun point(x:Float,y:Float)=Offset(x*sx,y*sy)
            val strokeScale=minOf(sx,sy)
            val outlineInk=if(goalReached)goalInk else ink
            for(hour in listOf(6,12,18))drawLine(ink.copy(alpha=if(dark).32f else .25f),point(left+hour*width,18f),point(left+hour*width,base),.9f*strokeScale,pathEffect=PathEffect.dashPathEffect(floatArrayOf(3*strokeScale,4*strokeScale)))
            pixels.forEachIndexed{hour,occupied->val opacity=((reveal.value*1044-hour*28)/400).coerceIn(0f,1f)
                occupied.forEachIndexed{level,owner->
                    val position=point(left+hour*width+.5f,base-(level+1)*step+.5f);val cell=Size((width-1)*sx,(step-1)*sy)
                    val blockColor=color(owner)
                    drawRect(blockColor.copy(alpha=(if(goalReached).84f else .76f)*opacity),position,cell)
                    if(goalReached){
                        drawRect(NativePalette.goalGoldBright(dark).copy(alpha=0.38f*opacity),position,Size(cell.width,minOf(cell.height*0.26f,2.2f*sy)))
                    }
                    drawRect(outlineInk.copy(alpha=(if(goalReached).34f else .2f)*opacity),position,cell,style=Stroke(.5f*strokeScale))
                }
            }
            if(goalReached&&peakHour!=null){
                val count=pixels[peakHour].size
                val pulse=gildedPulse(gildedPhase.value)
                val cx=(left+(peakHour+0.5f)*width)*sx
                val cy=(base-count*step-7.5f)*sy
                val u=1.8f*strokeScale
                val starBase=if(dark||lightInk||liveGlass)NativePalette.goalGoldBright(true)else NativePalette.goalGoldDeep(false)
                val glintColor=starBase.copy(alpha=0.68f+0.32f*pulse)
                drawRect(glintColor,Offset(cx-u*0.5f,cy-u*2f),Size(u,u*4f))
                drawRect(glintColor,Offset(cx-u*2f,cy-u*0.5f),Size(u*4f,u))
            }
            if(pixels.any{it.isNotEmpty()}){
                val outline=Path();pixels.forEachIndexed{hour,occupied->val x=(left+hour*width)*sx;val y=(base-occupied.size*step)*sy;if(hour==0)outline.moveTo(x,y)else outline.lineTo(x,y);outline.lineTo(x+width*sx,y)}
                drawPath(outline,outlineInk.copy(alpha=.76f*.85f),style=Stroke(if(goalReached)1.1f*strokeScale else .8f*strokeScale))
            }
            drawLine((if(goalReached)goalInk else ink).copy(alpha=.76f*.65f),point(left,base),point(388f,base),.7f*strokeScale)
            for(hour in 0..24)drawLine(ink.copy(alpha=.76f*.65f),point(left+hour*width,base),point(left+hour*width,base+if(hour%6==0)5f else 2f),.7f*strokeScale)
            axisPaint.color=ink.toArgb()
            axisPaint.textSize=(12f*strokeScale).coerceIn(10f*density,13f*density)
            for(hour in listOf(0,6,12,18,24)){axisPaint.textAlign=if(hour==0)Paint.Align.LEFT else if(hour==24)Paint.Align.RIGHT else Paint.Align.CENTER;drawContext.canvas.nativeCanvas.drawText(hour.toString().padStart(2,'0'),(left+hour*width)*sx,115*sy,axisPaint)}
        }
    }

    if(wide){
        val dividerColor=ink.copy(alpha=if(dark)0.18f else 0.14f)
        val totalMs=rows.sumOf{it.totalMs}.coerceAtLeast(1L)
        BoxWithConstraints(Modifier.fillMaxSize().testTag("minimal-today-timeline")){
            val availableHeight=maxHeight
            val chartHeight=when{
                availableHeight>=520.dp->132.dp
                availableHeight>=380.dp->108.dp
                else->88.dp
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .heightIn(min=availableHeight),
                verticalArrangement=Arrangement.SpaceBetween,
            ){
                Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    // 1. Header & Goal Seal
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
                        NativeMinimalPanelLabel(ui.text("今日专注"),"chart")
                        if(goalReached){
                            GildedGoalSeal(ui.text("今日已达标"),dark,onGlass,lightInk,{gildedPhase.value},!ui.reduceMotion)
                        }
                    }

                    // 2. Architectural Split KPI Block (Duration | Rounds)
                    Row(
                        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        verticalAlignment=Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(12.dp),
                    ){
                        Column(Modifier.weight(1.55f),verticalArrangement=Arrangement.spacedBy(2.dp)){
                            NativeText(duration(data.totalMs),NativeTextRole.SECTION,accent=true,gilded=goalReached,maxLines=1)
                            NativeText(ui.text("今日投入"),NativeTextRole.CAPTION,color=ink.copy(alpha=0.72f),maxLines=1)
                        }
                        Box(Modifier.width(1.dp).fillMaxHeight().padding(vertical=4.dp).background(dividerColor))
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
                            Row(horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically){
                                if(goalReached)PixelSparkleGlyph(Modifier.size(13.dp),goalInk,{gildedPhase.value},!ui.reduceMotion)
                                else PixelGlyph("flag",Modifier.size(13.dp),ink)
                                NativeText(data.completedRounds.toString(),NativeTextRole.SECTION,color=if(goalReached)goalInk else ink,accent=true,gilded=goalReached,maxLines=1)
                                NativeText(if(data.targetRounds==null)ui.text("轮")else ui.text(" / {0} 轮",data.targetRounds),NativeTextRole.CAPTION,color=if(goalReached)goalInk.copy(alpha=0.90f)else ink.copy(alpha=0.80f),maxLines=1)
                            }
                            NativeText(
                                ui.text("完成轮次"),
                                NativeTextRole.CAPTION,
                                color=if(goalReached)goalInk.copy(alpha=0.86f)else ink.copy(alpha=0.72f),
                                maxLines=1,
                            )
                        }
                    }

                    Box(Modifier.fillMaxWidth().height(1.dp).background(dividerColor))

                    // 3. 24-Hour Pixel Timeline with Peak Readout
                    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)){
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
                            NativeText("00:00 — 24:00",NativeTextRole.CAPTION,color=ink.copy(alpha=0.68f),accent=true)
                            if(peakHour!=null){
                                NativeText(
                                    ui.text("高峰 {0}",String.format(java.util.Locale.ROOT,"%02d:00",peakHour)),
                                    NativeTextRole.CAPTION,
                                    color=if(goalReached)goalInk else ink.copy(alpha=0.78f),
                                    accent=true,
                                )
                            }
                        }
                        TimelineCanvas(Modifier.fillMaxWidth().height(chartHeight))
                    }

                    Box(Modifier.fillMaxWidth().height(1.dp).background(dividerColor))

                    // 4. Clean Single-Column Task Breakdown Ledger
                    if(rows.isEmpty()){
                        Column(
                            Modifier.fillMaxWidth().padding(vertical=18.dp),
                            horizontalAlignment=Alignment.CenterHorizontally,
                            verticalArrangement=Arrangement.spacedBy(6.dp),
                        ){
                            PixelGlyph("clock",Modifier.size(18.dp),ink.copy(alpha=0.52f))
                            NativeText(ui.text("今天的专注会留在这里"),NativeTextRole.CAPTION,color=ink.copy(alpha=0.72f))
                        }
                    }else{
                        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
                            for(index in rows.indices){
                                val item=rows[index]
                                val itemColor=color(index)
                                val frac=(item.totalMs.toFloat()/totalMs.toFloat()).coerceIn(0.04f,1f)
                                Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)){
                                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)){
                                        Box(Modifier.size(7.dp).background(itemColor))
                                        NativeText(
                                            if(item.unallocated)ui.text(item.title)else item.title,
                                            NativeTextRole.CAPTION,
                                            Modifier.weight(1f),
                                            maxLines=1,
                                        )
                                        NativeText(duration(item.totalMs),NativeTextRole.CAPTION,color=ink.copy(alpha=0.84f),accent=true,maxLines=1)
                                    }
                                    Box(Modifier.fillMaxWidth().height(2.dp).background(dividerColor)){
                                        Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(itemColor.copy(alpha=0.86f)))
                                    }
                                }
                            }
                        }
                    }
                }

                // 5. Bottom-Anchored Quiet Footnote
                NativeText(
                    ui.text("时长按今日实际区间 · 轮次按完成日"),
                    NativeTextRole.CAPTION,
                    Modifier.padding(top=12.dp),
                    color=ink.copy(alpha=0.66f),
                )
            }
        }
        return
    }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("minimal-today-timeline")){
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.Bottom){
            Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    NativeMinimalPanelLabel(ui.text("今日专注"),"chart")
                    if(goalReached){
                        GildedGoalSeal(ui.text("今日已达标"),dark,onGlass,lightInk,{gildedPhase.value},!ui.reduceMotion)
                    }
                }
                NativeText(duration(data.totalMs),NativeTextRole.TITLE,accent=true,gilded=goalReached)
            }
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically){
                if(goalReached)PixelSparkleGlyph(Modifier.size(14.dp),goalInk,{gildedPhase.value},!ui.reduceMotion)
                else PixelGlyph("flag",Modifier.size(14.dp),ink)
                NativeText(data.completedRounds.toString(),NativeTextRole.TITLE,color=if(goalReached)goalInk else ink,accent=true,gilded=goalReached)
                NativeText(if(data.targetRounds==null)ui.text("轮")else ui.text(" / {0} 轮",data.targetRounds),NativeTextRole.CAPTION,color=if(goalReached)goalInk.copy(alpha=0.92f)else ink)
            }
        }
        Spacer(Modifier.height(8.dp))
        TimelineCanvas(Modifier.fillMaxWidth().aspectRatio(400f/120f).heightIn(max=136.dp))
        if(rows.isEmpty()){Spacer(Modifier.height(6.dp));NativeText(ui.text("今天的专注会留在这里"),NativeTextRole.CAPTION)}
        else Column(Modifier.padding(top=4.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            for(pair in rows.indices.chunked(2))Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                for(index in pair)Row(Modifier.weight(1f),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
                    Box(Modifier.size(6.dp).background(color(index)))
                    NativeText(if(rows[index].unallocated)ui.text(rows[index].title)else rows[index].title,NativeTextRole.CAPTION,Modifier.weight(1f),maxLines=1)
                    NativeText(duration(rows[index].totalMs),NativeTextRole.CAPTION)
                }
                if(pair.size==1)Spacer(Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(6.dp));NativeText(ui.text("时长按今日实际区间 · 轮次按完成日"),NativeTextRole.CAPTION)
    }
}
