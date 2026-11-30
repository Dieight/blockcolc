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

/** Roles share one hierarchy in all font modes. Mixed mode reserves pixel
 * glyphs for numbers and short labels; task names and prose remain system text. */
internal enum class NativeTextRole { CAPTION, BODY, SECTION, TITLE, NUMBER, CLOCK, IMMERSIVE_CLOCK }
@Composable internal fun NativeText(text:String,role:NativeTextRole=NativeTextRole.BODY,modifier:Modifier=Modifier,color:Color=LocalContentColor.current,maxLines:Int=Int.MAX_VALUE,accent:Boolean=false){
    val type=MaterialTheme.typography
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
        BoxWithConstraints(modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
            val width=with(density){maxWidth.toPx()};val measured=measure.measure(text,style,softWrap=false,maxLines=1).size.width
            val ratio=if(measured>0)(width/measured).coerceAtMost(1f)else 1f
            Text(text,color=color,style=style.copy(fontSize=style.fontSize*ratio,lineHeight=style.lineHeight*ratio),maxLines=1)
        }
    }else Text(text,modifier,color=color,style=style,maxLines=maxLines,overflow=TextOverflow.Ellipsis)
}
@Composable internal fun FormalCard(modifier:Modifier=Modifier,padding:Dp=16.dp,divider:Boolean=true,content:@Composable ColumnScope.()->Unit){
    val floating = LocalImmersiveMaterial.current != null
    Column(modifier.fillMaxWidth().immersivePanel(ImmersivePanelRole.CARD)){
        if(divider&&!floating)HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.fillMaxWidth().padding(horizontal=if(floating)12.dp else 0.dp, vertical=padding),content=content)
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
    val colors=MaterialTheme.colorScheme;val dark=colors.background.luminance()<.5f
    val ink=if(reading)LocalContentColor.current else if(danger)colors.error else if(dark)Color(0xff7fd6a1)else Color(0xff276749)
    val tint=if(dark)Color(0xff1b2d23)else Color(0xffdeebe2)
    val interaction=remember{MutableInteractionSource()}
    val touch=if(onDoubleClick!=null)Modifier.combinedClickable(enabled=enabled&&!pending,role=Role.Button,
        interactionSource=interaction,indication=null,onClick=onClick,onDoubleClick=onDoubleClick)
    else Modifier.clickable(enabled=enabled&&!pending,role=Role.Button,interactionSource=interaction,indication=null,onClick=onClick)
    Row(modifier.fillMaxWidth().heightIn(min=if(reading)44.dp else 48.dp).then(touch).nativePressMotion(interaction,enabled&&!pending)
        .border(1.dp,ink.copy(alpha=if(selected)1f else if(reading).12f else .35f)).background(if(reading)Color.Transparent else tint.copy(alpha=.96f))
        .semantics{if(reading)this.selected=selected}.padding(if(reading)10.dp else 12.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp,Alignment.CenterHorizontally)){
        CompositionLocalProvider(LocalContentColor provides ink){if(pending)NativeBusy();NativeText(label,NativeTextRole.BODY,color=ink)}
    }
}
@Composable internal fun FormalProgress(value:Int,max:Int=10000,segments:Int=16,modifier:Modifier=Modifier,height:Dp=4.dp){
    val colors=MaterialTheme.colorScheme
    Canvas(modifier.fillMaxWidth().height(height).semantics{progressBarRangeInfo=ProgressBarRangeInfo(value.toFloat(),0f..max.coerceAtLeast(1).toFloat())}){
        val gap=2.dp.toPx();val width=((size.width-gap*(segments-1))/segments).coerceAtLeast(1f)
        val filled=if(max<=0)0f else (value.toFloat()/max*segments).coerceIn(0f,segments.toFloat())
        repeat(segments){
            val origin=Offset(it*(width+gap),0f);drawRect(colors.outlineVariant,origin,Size(width,size.height))
            val fraction=(filled-it).coerceIn(0f,1f);if(fraction>0)drawRect(colors.primary,origin,Size(width*fraction,size.height))
        }
    }
}

@Composable internal fun FormalStatisticDuration(ms:Long,modifier:Modifier=Modifier){
    val value=formatDuration(ms);val type=MaterialTheme.typography;val color=LocalContentColor.current
    val text=androidx.compose.ui.text.buildAnnotatedString{
        append(value)
        addStyle(type.bodyLarge.toSpanStyle(),0,length)
        for(match in Regex("[0-9]+").findAll(value))addStyle(type.displaySmall.toSpanStyle(),match.range.first,match.range.last+1)
    }
    Text(text,modifier,color=color,style=type.displaySmall)
}

/** Rounds as small squares beside their text; completed rounds are solid.
 * Long plans keep the number alone. Decorative: the text carries the count. */
@Composable internal fun FormalRoundPips(total:Int,filled:Int,modifier:Modifier=Modifier,cell:Dp=8.dp){
    if(total !in 1..12)return
    val ink=MaterialTheme.colorScheme.primary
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
