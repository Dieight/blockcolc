package com.blockcolc.preview.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

private val DIGITS_REGEX = Regex("[0-9]+")

/** Roles share one hierarchy in all font modes. Mixed mode reserves pixel
 * glyphs for numbers and short labels; task names and prose remain system text. */
internal enum class NativeTextRole { CAPTION, BODY, SECTION, TITLE, NUMBER, CLOCK, IMMERSIVE_CLOCK }
@Composable internal fun NativeText(text:String,role:NativeTextRole=NativeTextRole.BODY,modifier:Modifier=Modifier,color:Color=LocalContentColor.current,maxLines:Int=Int.MAX_VALUE,accent:Boolean=false,gilded:Boolean=false){
    val type=MaterialTheme.typography
    val dark=MaterialTheme.colorScheme.background.luminance()<.5f
    val glassLightInk=LocalNativeGlassLightInk.current
    val onGlass=glassLightInk!=null
    val liveGlass=onGlass&&LocalNativeGlassLive.current
    val style=when(role){
        NativeTextRole.CAPTION->if(accent)type.labelMedium else type.bodySmall
        NativeTextRole.BODY->if(accent)type.labelLarge else type.bodyLarge
        NativeTextRole.SECTION->type.titleMedium
        NativeTextRole.TITLE->type.titleLarge
        NativeTextRole.NUMBER->type.displaySmall
        NativeTextRole.CLOCK->type.displayMedium
        NativeTextRole.IMMERSIVE_CLOCK->type.displayLarge
    }
    if(role==NativeTextRole.CLOCK||role==NativeTextRole.IMMERSIVE_CLOCK){
        val measure=androidx.compose.ui.text.rememberTextMeasurer();val density=androidx.compose.ui.platform.LocalDensity.current
        val measured=remember(measure,text,style){measure.measure(text,style,softWrap=false,maxLines=1).size.width}
        BoxWithConstraints(modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
            val width=with(density){maxWidth.toPx()}
            val ratio=if(measured>0)(width/measured).coerceAtMost(1f)else 1f
            val sizedStyle=style.copy(fontSize=style.fontSize*ratio,lineHeight=style.lineHeight*ratio)
            if(gilded){
                GildedTextLeaf(text,Modifier,sizedStyle,dark,onGlass,glassLightInk?:dark,liveGlass,width.coerceAtLeast(240f),1,TextOverflow.Clip)
            }else Text(text,color=color,style=sizedStyle,maxLines=1)
        }
    }else if(gilded){
        GildedTextLeaf(text,modifier,style,dark,onGlass,glassLightInk?:dark,liveGlass,620f,maxLines,TextOverflow.Ellipsis)
    }else Text(text,modifier,color=color,style=style,maxLines=maxLines,overflow=TextOverflow.Ellipsis)
}
@Composable private fun GildedTextLeaf(
    text:String,
    modifier:Modifier,
    style:androidx.compose.ui.text.TextStyle,
    dark:Boolean,
    onGlass:Boolean,
    lightGlassInk:Boolean,
    liveGlass:Boolean,
    widthPx:Float,
    maxLines:Int,
    overflow:TextOverflow,
){
    val animated=!LocalNativeUi.current.reduceMotion
    val phase=rememberGildedPhase(animated)
    val activePhase by remember(phase,animated){derivedStateOf{if(animated&&gildedSweepFraction(phase.value)!=null)phase.value else 0.5f}}
    val brush=remember(activePhase,dark,onGlass,lightGlassInk,animated,widthPx,liveGlass){
        gildedTextBrush(activePhase,dark,onGlass,lightGlassInk,animated,widthPx=widthPx,liveGlass=liveGlass)
    }
    Text(text,modifier,style=style.copy(brush=brush,shadow=gildedTextShadow(onGlass,lightGlassInk,liveGlass)),maxLines=maxLines,overflow=overflow)
}
@Composable internal fun FormalCard(modifier:Modifier=Modifier,padding:Dp=16.dp,divider:Boolean=true,content:@Composable ColumnScope.()->Unit){
    Column(modifier.fillMaxWidth()){
        if(divider)HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.fillMaxWidth().padding(vertical=padding),content=content)
    }
}
@Composable internal fun FormalTextAction(label:String,icon:String,onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,
    maxLines:Int=Int.MAX_VALUE,pending:Boolean=false,disabledColor:Color=MaterialTheme.colorScheme.onSurfaceVariant){
    var motion by remember{mutableIntStateOf(0)}
    val interaction=remember{MutableInteractionSource()}
    val actionable=enabled&&!pending
    val ink=if(actionable||pending)LocalContentColor.current else disabledColor
    Row(modifier.sizeIn(minWidth=44.dp,minHeight=44.dp).clickable(enabled=actionable,role=Role.Button,interactionSource=interaction,indication=null){motion++;onClick()}
        .nativePressMotion(interaction,actionable).semantics{if(pending)stateDescription=label},
        horizontalArrangement=Arrangement.spacedBy(8.dp,Alignment.CenterHorizontally),verticalAlignment=Alignment.CenterVertically){
        if(pending&&icon=="reset")NativeRefreshingGlyph()
        else if(icon.isNotEmpty())NativeMotionGlyph(icon,motion,Modifier.size(20.dp),ink)
        NativeText(label,NativeTextRole.BODY,Modifier.weight(1f,fill=false),color=ink,maxLines=maxLines,accent=true)
    }
}
/** The source uses this quieter glass action for immersed settlement/end. */
@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun FormalGlassAction(label:String,onClick:()->Unit,modifier:Modifier=Modifier,pending:Boolean=false,enabled:Boolean=true,danger:Boolean=false,reading:Boolean=false,selected:Boolean=false,onDoubleClick:(()->Unit)?=null){
    val lightInk=LocalNativeGlassLightInk.current
    val colors=MaterialTheme.colorScheme.readingSurface(lightInk)
    val dark=lightInk?:(colors.background.luminance()<.5f)
    val active=enabled||pending
    val baseInk=if(reading)LocalContentColor.current else if(danger)colors.error else if(dark)Color(0xff7fd6a1)else Color(0xff276749)
    val ink=if(active)baseInk else baseInk.copy(alpha=0.42f)
    val tint=if(dark)Color(0xff1b2d23)else Color(0xffdeebe2)
    val bg=when{
        reading->Color.Transparent
        active->tint.copy(alpha=.96f)
        else->tint.copy(alpha=.46f)
    }
    val interaction=remember{MutableInteractionSource()}
    val touch=if(onDoubleClick!=null)Modifier.combinedClickable(enabled=enabled&&!pending,role=Role.Button,
        interactionSource=interaction,indication=null,onClick=onClick,onDoubleClick=onDoubleClick)
    else Modifier.clickable(enabled=enabled&&!pending,role=Role.Button,interactionSource=interaction,indication=null,onClick=onClick)
    Row(modifier.fillMaxWidth().heightIn(min=if(reading)44.dp else 48.dp).then(touch).nativePressMotion(interaction,enabled&&!pending)
        .border(1.dp,baseInk.copy(alpha=if(!active).18f else if(selected)1f else if(reading).12f else .35f)).background(bg)
        .semantics{if(reading)this.selected=selected}.padding(if(reading)10.dp else 12.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp,Alignment.CenterHorizontally)){
        CompositionLocalProvider(LocalContentColor provides ink){if(pending)NativeBusy();NativeText(label,NativeTextRole.BODY,color=ink)}
    }
}
@Composable internal fun FormalProgress(value:Int,max:Int=10000,segments:Int=16,modifier:Modifier=Modifier,height:Dp=4.dp,fill:Color=MaterialTheme.colorScheme.primary,gilded:Boolean=false,spacing:Dp=2.dp,track:Color?=null){
    val colors=MaterialTheme.colorScheme
    val dark=colors.background.luminance()<.5f
    val gildedPhase=rememberGildedPhase(gilded)
    val trackColor=track?:if(gilded)NativePalette.goalBorder(dark).copy(alpha=0.28f)else colors.outlineVariant
    Canvas(modifier.fillMaxWidth().height(height).semantics{progressBarRangeInfo=ProgressBarRangeInfo(value.toFloat(),0f..max.coerceAtLeast(1).toFloat())}){
        val gap=spacing.toPx();val width=((size.width-gap*(segments-1))/segments).coerceAtLeast(1f)
        val filled=if(max<=0)0f else (value.toFloat()/max*segments).coerceIn(0f,segments.toFloat())
        val sheen=if(gilded)gildedSweepFraction(gildedPhase.value)else null
        val sheenCenter=sheen?.let{-size.width*0.25f+size.width*1.5f*sheen}
        val sheenHalf=size.width*0.20f
        repeat(segments){
            val origin=Offset(it*(width+gap),0f);drawRect(trackColor,origin,Size(width,size.height))
            val fraction=(filled-it).coerceIn(0f,1f)
            if(fraction>0){
                val segW=width*fraction
                drawRect(fill,origin,Size(segW,size.height))
                if(gilded){
                    val highlight=NativePalette.goalGoldBright(dark)
                    drawRect(highlight.copy(alpha=0.45f),origin,Size(segW,minOf(size.height*0.42f,1.2.dp.toPx())))
                    if(sheenCenter!=null){
                        val dist=kotlin.math.abs((origin.x+segW*0.5f)-sheenCenter)
                        if(dist<sheenHalf){
                            val strength=1f-dist/sheenHalf
                            drawRect(highlight.copy(alpha=0.72f*strength),origin,Size(segW,size.height))
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun FormalStatisticDuration(ms:Long,modifier:Modifier=Modifier,gilded:Boolean=false){
    val value=formatDuration(ms);val type=MaterialTheme.typography;val color=LocalContentColor.current
    val dark=MaterialTheme.colorScheme.background.luminance()<.5f
    val text=remember(value,type.bodyLarge,type.displaySmall){
        androidx.compose.ui.text.buildAnnotatedString{
            append(value)
            addStyle(type.bodyLarge.toSpanStyle(),0,length)
            for(match in DIGITS_REGEX.findAll(value))addStyle(type.displaySmall.toSpanStyle(),match.range.first,match.range.last+1)
        }
    }
    if(gilded){
        val animated=!LocalNativeUi.current.reduceMotion
        val gildedPhase=rememberGildedPhase(animated)
        val activePhase by remember(gildedPhase,animated){derivedStateOf{if(animated&&gildedSweepFraction(gildedPhase.value)!=null)gildedPhase.value else 0.5f}}
        val brush=remember(activePhase,dark,animated){gildedTextBrush(activePhase,dark,animated=animated,widthPx=560f)}
        Text(text,modifier,style=type.displaySmall.copy(brush=brush))
    }else Text(text,modifier,color=color,style=type.displaySmall)
}

/** Rounds as small squares beside their text; completed rounds are solid.
 * Long plans keep the number alone. Decorative: the text carries the count. */
@Composable internal fun FormalRoundPips(total:Int,filled:Int,modifier:Modifier=Modifier,cell:Dp=8.dp){
    if(total !in 1..12)return
    val ink=MaterialTheme.colorScheme.readingSurface(LocalNativeGlassLightInk.current).primary
    val width=cell*total+3.dp*(total-1)
    Canvas(modifier.size(width=width,height=cell).clearAndSetSemantics{}){
        val scale=minOf(1f,size.width/width.toPx(),size.height/cell.toPx())
        val edge=cell.toPx()*scale;val gap=3.dp.toPx()*scale;val stroke=1.5.dp.toPx()*scale
        repeat(total){index->
            val x=index*(edge+gap)
            if(index<filled)drawRect(ink,Offset(x,0f),Size(edge,edge))
            else drawRect(ink,Offset(x+stroke/2,stroke/2),Size(edge-stroke,edge-stroke),style=androidx.compose.ui.graphics.drawscope.Stroke(stroke))
        }
    }
}
